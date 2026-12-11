package voice.app

import android.content.Context
import android.content.ContextWrapper
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.repo.BookContentRepoImpl
import voice.core.data.repo.BookRepository
import voice.core.data.repo.BookRepositoryImpl
import voice.core.data.repo.ChapterRepoImpl
import voice.core.data.repo.internals.AppDb
import voice.core.scanner.CoverSaver
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.lang.reflect.InvocationTargetException
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Android component checks using real files, isolated Room and production CoverSaver. */
@RunWith(AndroidJUnit4::class)
class CoverSaveRegressionDeviceTest {
  @Test
  fun SET03_outputIoFailurePreservesOldCoverAndMarkers(): Unit = runBlocking(Dispatchers.IO) {
    withCoverSaveFixture("output-io-failure") { env ->
      val saver = env.saver()
      env.seedOldCover()
      saver.markGeneratedCover(env.id)
      val before = env.baseline(saver)
      assertFalse(saver.hasUserChosenCover(env.id), "fixture: a failed save must not create a new user marker")
      val blocker = File(env.saverFiles, "bookCovers")
      env.writeSynced(blocker, "SET03 real output-directory blocker".toByteArray(Charsets.UTF_8))
      val blockerBefore = env.fileState(blocker)
      assertTrue(blocker.isFile, "fixture: a regular file must obstruct the exact production output directory")
      env.record("output-blocker", blockerBefore)

      val outcome = runCatching {
        withCoverBitmap(Color.BLUE) { image -> saver.save(env.id, image, fromUser = true) }
      }
      env.record("save-outcome", outcome.exceptionOrNull()?.stackTraceToString() ?: "returned normally")
      env.record("output-blocker-after", env.fileState(blocker))

      env.assertPreserved(before, saver)
      assertEquals(blockerBefore, env.fileState(blocker), "the real blocking file must remain unchanged")
      assertFalse(blocker.isDirectory, "no staging child can exist below the ordinary-file blocker")
      assertTrue(outcome.exceptionOrNull() is IOException, "the real FileOutputStream failure must reach the caller")
      env.record("all-oracles-reached", "output-io-failure")
    }
  }

  @Test
  fun SET03_realSqliteCommitFailurePreservesOldCoverAndCleansStaging(): Unit = runBlocking(Dispatchers.IO) {
    withCoverSaveFixture("sqlite-commit-failure") { env ->
      val seedSaver = env.saver()
      env.seedOldCover()
      // Create the existing user marker through a real successful production save.
      withCoverBitmap(Color.RED) { image -> seedSaver.save(env.id, image, fromUser = true) }
      seedSaver.markGeneratedCover(env.id)
      assertTrue(seedSaver.hasUserChosenCover(env.id), "fixture: the previous user marker must exist")
      val before = env.baseline(seedSaver)
      val coversBefore = env.coverInventory()
      env.installCommitFailureTriggers()
      val observed = CoverPublicationObserver(env)
      val saver = env.saver(observed)

      val outcome = runCatching {
        withCoverBitmap(Color.BLUE) { image -> saver.save(env.id, image, fromUser = true) }
      }
      env.record("save-outcome", outcome.exceptionOrNull()?.stackTraceToString() ?: "returned normally")
      env.record("covers-after", env.coverInventory())

      env.assertPreserved(before, saver)
      val prepared = assertNotNull(observed.beforeCommit, "the real production transform must be reached")
      assertEquals(before.content, prepared.current)
      assertEquals(before.image, prepared.oldImage, "old image must still be complete when the commit is attempted")
      assertCoverImage(prepared.newImage, Color.BLUE)
      assertNotEquals(prepared.oldImage.path, prepared.newImage.path)
      assertFalse(File(prepared.newImage.path).exists(), "the failed new PNG must be removed from Android storage")
      assertEquals(coversBefore, env.coverInventory(), "a failed database commit must leave no staged PNG")
      assertNull(observed.afterCommit, "the real repository call must not return as a committed write")
      val failure = assertNotNull(outcome.exceptionOrNull(), "SQLite must reject the attempted cover commit")
      assertTrue(
        generateSequence(failure) { it.cause }.any {
          it is SQLiteConstraintException && it.message.orEmpty().contains(CoverSaveDeviceFixture.FAILURE_MARKER)
        },
        "a fixture setup error or unrelated exception is not the requested SQLite commit failure",
      )
      env.record("all-oracles-reached", "sqlite-commit-failure")
    }
  }

  @Test
  fun SET03_healthySaveCommitsCompleteNewImageBeforeDeletingOldCover(): Unit = runBlocking(Dispatchers.IO) {
    withCoverSaveFixture("healthy-commit-order") { env ->
      val seedSaver = env.saver()
      env.seedOldCover()
      seedSaver.markGeneratedCover(env.id)
      val before = env.baseline(seedSaver)
      assertFalse(seedSaver.hasUserChosenCover(env.id))
      val observed = CoverPublicationObserver(env)
      val saver = env.saver(observed)

      withCoverBitmap(Color.BLUE) { image -> saver.save(env.id, image, fromUser = true) }

      val prepared = assertNotNull(observed.beforeCommit, "the real repository transform must run")
      val committed = assertNotNull(observed.afterCommit, "the real repository call must return before old-image cleanup")
      assertEquals(before.content, prepared.current)
      assertCoverImage(prepared.newImage, Color.BLUE)
      assertEquals(before.image, prepared.oldImage, "the old image must exist before the database write")
      assertEquals(before.image, committed.oldImage, "the old image must still exist after commit and before returning to CoverSaver")
      assertEquals(prepared.newImage, committed.newImage)
      assertEquals(prepared.proposed, committed.daoContent, "the actual Room row must contain the new cover")
      assertEquals(
        prepared.newImage.path,
        committed.independentCoverPath,
        "a separate read-only SQLite connection must see the committed cover",
      )
      assertEquals(committed.daoContent, env.contentRow())
      assertEquals(committed.daoContent, env.contents.get(env.id))
      assertEquals(committed.daoContent, assertNotNull(env.books.get(env.id)).content)
      assertFalse(File(before.image.path).exists(), "old cover cleanup must occur after the successful write")
      val published = env.fileState(File(assertNotNull(committed.daoContent.cover).path))
      assertEquals(committed.newImage, published)
      assertCoverImage(published, Color.BLUE)
      assertTrue(saver.hasUserChosenCover(env.id), "the successful user save must write the real user marker")
      assertFalse(saver.hasGeneratedCover(env.id), "successful publication must remove the old generated marker")
      assertEquals(
        listOf(File(published.path).name),
        env.coverInventory().keys.toList(),
        "only the published new PNG may remain in bookCovers",
      )
      env.record("all-oracles-reached", "healthy-commit-order")
    }
  }
}

private data class CoverFileState(
  val path: String,
  val isFile: Boolean,
  val length: Long,
  val sha256: String?,
  val width: Int?,
  val height: Int?,
  val pixels: List<Int>,
)

private data class CoverBaseline(
  val content: BookContent,
  val image: CoverFileState,
  val markers: Map<String, String>,
)

private data class PreparedCover(
  val current: BookContent,
  val proposed: BookContent,
  val oldImage: CoverFileState,
  val newImage: CoverFileState,
)

private data class CommittedCover(
  val daoContent: BookContent,
  val independentCoverPath: String?,
  val oldImage: CoverFileState,
  val newImage: CoverFileState,
)

private class CoverPublicationObserver(private val env: CoverSaveDeviceFixture) : BookRepository by env.books {
  var beforeCommit: PreparedCover? = null
    private set
  var afterCommit: CommittedCover? = null
    private set

  override suspend fun updateBook(
    id: BookId,
    update: (BookContent) -> BookContent,
  ) {
    var prepared: PreparedCover? = null
    env.books.updateBook(id) { current ->
      val proposed = update(current)
      val observation = PreparedCover(
        current = current,
        proposed = proposed,
        oldImage = env.fileState(assertNotNull(current.cover)),
        newImage = env.fileState(assertNotNull(proposed.cover)),
      )
      prepared = observation
      beforeCommit = observation
      env.record("before-real-commit", observation)
      proposed
    }
    val previous = assertNotNull(prepared, "fixture: the existing book must invoke the transform")
    val committed = CommittedCover(
      daoContent = env.contentRow(),
      independentCoverPath = env.independentCoverPath(),
      oldImage = env.fileState(File(previous.oldImage.path)),
      newImage = env.fileState(File(previous.newImage.path)),
    )
    afterCommit = committed
    env.record("real-commit-returned-before-cover-cleanup", committed)
  }
}

private class CoverSaveDeviceFixture(caseName: String) : Closeable {
  private val target = InstrumentationRegistry.getInstrumentation().targetContext.also {
    check(it.packageName == VALIDATION_PACKAGE) { "Fixture package mismatch; never use the ordinary app" }
  }
  private val runLabel = InstrumentationRegistry.getArguments().getString("setRunLabel").orEmpty().also {
    check(it.matches(Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,95}"))) {
      "setRunLabel is required and must be a simple batch label of at most 96 characters"
    }
  }
  private val caseId = UUID.randomUUID().toString()
  private val filesRoot = target.filesDir.canonicalFile
  private val parent = File(filesRoot, "audit-evidence/set03-cover-save").also {
    check(it.canonicalFile == it.absoluteFile) {
      "Fixture parent path mismatch: filesDir=${target.filesDir}, filesRoot=$filesRoot, absolute=${it.absoluteFile}, canonical=${it.canonicalFile}"
    }
    check(it.isDirectory || it.mkdirs())
  }
  val root: File = File(parent, caseId).also {
    check(it.canonicalFile == it.absoluteFile && it.parentFile == parent)
    check(!it.exists() && it.mkdir()) { "Use a new UUID; never overwrite a previous case" }
  }
  val saverFiles: File = File(root, "saver-files").also { check(it.mkdir()) }
  private val saverContext = object : ContextWrapper(target) {
    override fun getFilesDir(): File = saverFiles
  }
  private val databaseFile = File(root, "fixture.db")
  private val db: AppDb = Room.databaseBuilder(target, AppDb::class.java, databaseFile.absolutePath).build()
  val contents = BookContentRepoImpl(db.bookContentDao())
  private val chapters = ChapterRepoImpl(db.chapterDao())
  val books = BookRepositoryImpl(chapters, contents)
  val id = BookId(File(root, "synthetic-book").toURI().toString())

  init {
    try {
      check(File(checkNotNull(db.openHelper.writableDatabase.path)).canonicalFile == databaseFile.canonicalFile) {
        "Room must open only this UUID fixture database"
      }
      record(
        "fixture-created",
        "case=$caseName uuid=$caseId pid=${Process.myPid()} package=${target.packageName} filesDir=${target.filesDir} canonicalFilesDir=$filesRoot root=$root database=$databaseFile",
      )
    } catch (failure: Throwable) {
      db.close()
      throw failure
    }
  }

  fun saver(repository: BookRepository = books): CoverSaver {
    val constructor = CoverSaver::class.java.getDeclaredConstructor(BookRepository::class.java, Context::class.java)
    constructor.isAccessible = true
    record("production-constructor", constructor.toString())
    return try {
      constructor.newInstance(repository, saverContext)
    } catch (failure: InvocationTargetException) {
      throw failure.targetException
    }
  }

  suspend fun seedOldCover() {
    val old = File(saverFiles, "old-cover.png")
    withCoverBitmap(Color.RED) { bitmap ->
      FileOutputStream(old).use { output ->
        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) { "fixture: old PNG encoding failed" }
        output.flush()
        output.fd.sync()
      }
    }
    val chapterId = ChapterId(File(root, "synthetic-chapter.wav").toURI().toString())
    chapters.put(Chapter(chapterId, "Synthetic chapter", 60_000L, Instant.EPOCH, 0L, emptyList()))
    contents.put(
      BookContent(
        id = id, playbackSpeed = 1F, skipSilence = false, isActive = true, lastPlayedAt = Instant.EPOCH,
        author = null, name = "SET03 $caseId", addedAt = Instant.EPOCH, chapters = listOf(chapterId),
        currentChapter = chapterId, positionInChapter = 42_000L, cover = old, gain = 0F,
        genre = null, narrator = null, series = null, part = null,
      ),
    )
    assertCoverImage(fileState(old), Color.RED)
    assertEquals(old.canonicalPath, independentCoverPath())
    assertEquals(contentRow(), assertNotNull(books.get(id)).content)
    record("real-old-book-installed", contentRow())
  }

  suspend fun baseline(saver: CoverSaver): CoverBaseline {
    assertTrue(saver.hasGeneratedCover(id), "fixture: production must have created a generated marker")
    val _ = saver.hasUserChosenCover(id)
    val content = contentRow()
    val snapshot = CoverBaseline(content, fileState(assertNotNull(content.cover)), markerInventory())
    assertCoverImage(snapshot.image, Color.RED)
    assertEquals(snapshot.image.path, independentCoverPath())
    assertEquals(content, contents.get(id))
    record("baseline", snapshot)
    return snapshot
  }

  suspend fun assertPreserved(
    before: CoverBaseline,
    saver: CoverSaver,
  ) {
    val afterContent = contentRow()
    val afterImage = fileState(File(before.image.path))
    val afterMarkers = markerInventory()
    record("failure-state-after", "row=$afterContent image=$afterImage markers=$afterMarkers covers=${coverInventory()}")
    assertEquals(before.image, afterImage, "a rejected save must retain the complete original PNG bytes")
    assertEquals(before.content, afterContent, "a rejected save must retain the complete Room row")
    assertEquals(before.content, contents.get(id), "a rejected save must not publish the new cover to the content cache")
    assertEquals(before.content, assertNotNull(books.get(id)).content)
    assertEquals(before.image.path, independentCoverPath())
    assertEquals(before.markers, afterMarkers, "all existing marker files, contents and absent markers must remain unchanged")
    assertTrue(saver.hasGeneratedCover(id))
    assertEquals(before.markers.keys.any { it.startsWith("bookCoversUserChosen/") }, saver.hasUserChosenCover(id))
  }

  suspend fun contentRow(): BookContent = db.bookContentDao().all().single { it.id == id }

  fun independentCoverPath(): String? {
    return SQLiteDatabase.openDatabase(databaseFile.canonicalPath, null, SQLiteDatabase.OPEN_READONLY).use { reader ->
      reader.rawQuery("SELECT cover FROM content2 WHERE id = ?", arrayOf(id.value)).use { cursor ->
        check(cursor.moveToFirst()) { "fixture: expected a real independently readable book row" }
        val path = if (cursor.isNull(0)) null else cursor.getString(0)
        check(!cursor.moveToNext())
        path
      }
    }
  }

  fun installCommitFailureTriggers() {
    val escapedId = id.value.replace("'", "''")
    val writable = db.openHelper.writableDatabase
    listOf("INSERT", "UPDATE").forEach { operation ->
      val trigger = "set03_reject_cover_${operation.lowercase()}"
      val sql = "CREATE TRIGGER $trigger BEFORE $operation ON content2 WHEN NEW.id = '$escapedId' " +
        "BEGIN SELECT RAISE(ABORT, '$FAILURE_MARKER'); END"
      writable.execSQL(sql)
      record("fixture-only-trigger-sql", sql)
      writable.query("SELECT sql FROM sqlite_master WHERE type='trigger' AND name='$trigger'").use { cursor ->
        check(cursor.moveToFirst()) { "fixture: the real SQLite failure trigger was not installed" }
        check(cursor.getString(0).contains(FAILURE_MARKER))
        check(!cursor.moveToNext())
      }
    }
  }

  fun fileState(file: File): CoverFileState {
    requireOwned(file)
    var width: Int? = null
    var height: Int? = null
    var pixels: List<Int> = emptyList()
    if (file.isFile && file.length() in 1L..MAX_FIXTURE_FILE_BYTES) {
      val decoded = BitmapFactory.decodeFile(file.path)
      if (decoded != null) {
        try {
          width = decoded.width
          height = decoded.height
          if (decoded.width == 2 && decoded.height == 2) {
            pixels = listOf(decoded.getPixel(0, 0), decoded.getPixel(1, 0), decoded.getPixel(0, 1), decoded.getPixel(1, 1))
          }
        } finally {
          decoded.recycle()
        }
      }
    }
    return CoverFileState(file.canonicalPath, file.isFile, file.length(), digestIfFile(file), width, height, pixels)
  }

  fun coverInventory(): Map<String, String> = inventory(File(saverFiles, "bookCovers"))

  private fun markerInventory(): Map<String, String> = listOf("bookCoversUserChosen", "bookCoversGenerated").flatMap { name ->
    inventory(File(saverFiles, name)).map { (path, state) -> "$name/$path" to state }
  }.toMap().toSortedMap()

  private fun inventory(directory: File): Map<String, String> {
    requireOwned(directory)
    if (!directory.exists()) return emptyMap()
    if (directory.isFile) return mapOf("." to "file:${directory.length()}:${digestIfFile(directory)}")
    return directory.walkTopDown().filter { it != directory }.associate { file ->
      requireOwned(file)
      file.relativeTo(directory).invariantSeparatorsPath to if (file.isFile) {
        "file:${file.length()}:${digestIfFile(file)}"
      } else {
        "directory"
      }
    }.toSortedMap()
  }

  fun writeSynced(
    file: File,
    bytes: ByteArray,
  ) {
    requireOwned(file)
    check(!file.exists()) { "Never overwrite an existing fixture file: $file" }
    FileOutputStream(file).use { output ->
      output.write(bytes)
      output.flush()
      output.fd.sync()
    }
  }

  private fun digestIfFile(file: File): String? {
    if (!file.isFile) return null
    check(file.length() <= MAX_FIXTURE_FILE_BYTES) { "Unexpectedly large synthetic fixture file" }
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
      val buffer = ByteArray(8 * 1024)
      while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        digest.update(buffer, 0, count)
      }
    }
    return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
  }

  private fun requireOwned(file: File) {
    check(file.canonicalFile == file.absoluteFile)
    check(file.canonicalPath.startsWith(root.canonicalPath + File.separator)) { "File escaped the UUID fixture: $file" }
  }

  @Synchronized
  fun record(
    phase: String,
    value: Any?,
  ) {
    val line = "t=${SystemClock.elapsedRealtimeNanos()} pid=${Process.myPid()} runLabel=$runLabel phase=$phase\n$value\n"
    FileOutputStream(File(root, "events.txt"), true).use { output ->
      output.write(line.toByteArray(Charsets.UTF_8))
      output.fd.sync()
    }
    val _ = Log.i("AuditSET03", "uuid=$caseId $line")
  }

  override fun close() {
    try {
      db.close()
      check(!db.isOpen) { "Room fixture remained open after close: $databaseFile" }
    } catch (failure: Throwable) {
      try {
        record("fixture-resources-close-failed", failure.stackTraceToString())
      } catch (recordFailure: Throwable) {
        failure.addSuppressed(recordFailure)
      }
      throw failure
    }
    record(
      "fixture-resources-closed",
      "Room close completed; isOpen=false; database=$databaseFile; no owned executors, scopes or sockets; retain UUID files for collection",
    )
  }

  companion object {
    const val FAILURE_MARKER = "SET03_FIXTURE_DATABASE_COMMIT_REJECTED"
    private const val VALIDATION_PACKAGE = "app.timbre.audiobook.validation"
    private const val MAX_FIXTURE_FILE_BYTES = 1024L * 1024L
  }
}

private suspend fun withCoverSaveFixture(
  caseName: String,
  block: suspend (CoverSaveDeviceFixture) -> Unit,
) {
  CoverSaveDeviceFixture(caseName).use { env ->
    try {
      block(env)
    } catch (failure: Throwable) {
      env.record("test-failed", failure.stackTraceToString())
      throw failure
    }
  }
}

private suspend fun withCoverBitmap(
  color: Int,
  block: suspend (Bitmap) -> Unit,
) {
  val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
  try {
    bitmap.eraseColor(color)
    block(bitmap)
  } finally {
    bitmap.recycle()
  }
}

private fun assertCoverImage(
  state: CoverFileState,
  color: Int,
) {
  assertTrue(state.isFile && state.length > 0L, "the real PNG must be a nonempty regular file: $state")
  val _ = assertNotNull(state.sha256)
  assertEquals(2, state.width)
  assertEquals(2, state.height)
  assertEquals(List(4) { color }, state.pixels, "the complete PNG must decode to the expected pixels")
}
