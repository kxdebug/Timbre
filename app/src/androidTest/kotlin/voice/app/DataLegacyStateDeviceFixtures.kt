package voice.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import dev.zacsweers.metro.createGraph
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.ChapterId
import voice.core.data.repo.BookContentRepo
import voice.core.data.repo.BookContentRepoImpl
import voice.core.data.repo.ChapterRepo
import voice.core.data.repo.ChapterRepoImpl
import voice.core.data.repo.internals.AppDb
import voice.core.data.repo.internals.dao.BookContentDao
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.util.concurrent.Executor
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

internal class DataLegacyStateDeviceFixtures {
  val context: Context = InstrumentationRegistry.getInstrumentation().targetContext.also {
    assertEquals(DataMigrationFixtures.VALIDATION_PACKAGE, it.packageName)
  }
  val databaseName = "data-legacy-media-validation-${Uuid.random()}.db"
  val databasePath: String = context.getDatabasePath(databaseName).absolutePath

  @Suppress("DEPRECATION")
  private val mediaBase = checkNotNull(context.externalMediaDirs.firstOrNull())
  val root = File(mediaBase, "data-legacy-media-validation-${Uuid.random()}").also {
    check(it.isDirectory || it.mkdirs())
  }
  val files = listOf(File(root, "01.wav"), File(root, "02.wav")).also {
    writeWave(it[0], 60)
    writeWave(it[1], 120)
  }
  val sourceId = BookId(Uri.fromFile(root))
  val sourceChapters = files.map { ChapterId(Uri.fromFile(it).toString()) }
  private val volumeRoot = checkNotNull(
    context.getSystemService(StorageManager::class.java).storageVolumes.single { it.isPrimary }.directory,
  ).canonicalFile
  private val tree = DocumentsContract.buildTreeDocumentUri(AUTHORITY, documentId(root))
  val targetId = BookId(documentUri(root))
  val targetChapters = files.map { ChapterId(documentUri(it).toString()) }
  private val legacyId = Uuid.random().toString()
  private val bookmarkId = Uuid.random().toString()
  private val directExecutor = Executor { it.run() }

  fun seed(db: SupportSQLiteDatabase) {
    val _ = db.insert(
      "bookMetaData",
      SQLiteDatabase.CONFLICT_ABORT,
      ContentValues().apply {
        put("id", legacyId)
        put("type", "SINGLE_FOLDER")
        put("author", "Real legacy author")
        put("name", BOOK_NAME)
        put("root", root.absolutePath)
        put("addedAtMillis", ADDED_AT)
      },
    )
    val _ = db.insert(
      "bookSettings",
      SQLiteDatabase.CONFLICT_ABORT,
      ContentValues().apply {
        put("id", legacyId)
        put("currentFile", files[1].absolutePath)
        put("positionInChapter", 42_000L)
        put("playbackSpeed", 1.5F)
        put("loudnessGain", 3)
        put("skipSilence", 1)
        put("active", 1)
        put("lastPlayedAtMillis", LAST_PLAYED_AT)
      },
    )
    files.forEachIndexed { index, file ->
      val _ = db.insert(
        "chapters",
        SQLiteDatabase.CONFLICT_ABORT,
        ContentValues().apply {
          put("file", file.absolutePath)
          put("name", "Real legacy chapter ${index + 1}")
          put("duration", if (index == 0) 60_000L else 120_000L)
          put("fileLastModified", file.lastModified())
          put("marks", "[]")
          put("bookId", legacyId)
        },
      )
    }
    val _ = db.insert(
      "bookmark",
      SQLiteDatabase.CONFLICT_ABORT,
      ContentValues().apply {
        put("id", bookmarkId)
        put("file", files[1].absolutePath)
        put("title", "Real legacy bookmark")
        put("time", 12_345L)
        put("addedAt", Instant.ofEpochMilli(BOOKMARK_AT).toString())
        put("setBySleepTimer", 1)
      },
    )
  }

  fun openCurrent(): AppDb = Room.databaseBuilder(context, AppDb::class.java, databaseName)
    .allowMainThreadQueries()
    .setQueryExecutor(directExecutor)
    .setTransactionExecutor(directExecutor)
    .addMigrations(*createGraph<DataMigrationFixtureGraph>().migrations.toTypedArray())
    .build()

  fun repository(
    db: AppDb,
    chapters: ChapterRepo = ChapterRepoImpl(db.chapterDao()),
  ): BookContentRepo {
    val claimerType = Class.forName("voice.core.data.repo.LegacyStateClaimer")
    val claimer = claimerType.getDeclaredConstructor(Context::class.java, AppDb::class.java, ChapterRepo::class.java)
      .newInstance(context, db, chapters)
    return BookContentRepoImpl::class.java.getDeclaredConstructor(BookContentDao::class.java, claimerType)
      .newInstance(db.bookContentDao(), claimer)
  }

  suspend fun assertState(
    db: AppDb,
    id: BookId,
    chapters: List<ChapterId>,
  ): BookContent {
    val content = db.bookContentDao().all().single { it.id == id }
    assertEquals("Real legacy author", content.author)
    assertEquals(42_000L, content.positionInChapter)
    assertEquals(1.5F, content.playbackSpeed)
    assertEquals(3F, content.gain)
    assertTrue(content.skipSilence)
    assertTrue(content.isActive)
    assertEquals(Instant.ofEpochMilli(ADDED_AT), content.addedAt)
    assertEquals(Instant.ofEpochMilli(LAST_PLAYED_AT), content.lastPlayedAt)
    assertEquals(chapters, content.chapters)
    assertEquals(chapters[1], content.currentChapter)
    assertEquals(listOf(60_000L, 120_000L), chapters.map { assertNotNull(db.chapterDao().chapter(it)).duration })
    val bookmark = db.bookmarkDao().all().single()
    assertEquals(id, bookmark.bookId)
    assertEquals(chapters[1], bookmark.chapterId)
    assertEquals(12_345L, bookmark.time)
    assertEquals(Instant.ofEpochMilli(BOOKMARK_AT), bookmark.addedAt)
    assertTrue(bookmark.setBySleepTimer)
    return content
  }

  fun documentUri(file: File): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, documentId(file))

  private fun documentId(file: File): String {
    val path = file.canonicalFile.relativeTo(volumeRoot).invariantSeparatorsPath
    check(path != ".." && !path.startsWith("../"))
    return "primary:$path"
  }

  private fun writeWave(
    file: File,
    seconds: Int,
  ) {
    val length = seconds * 8_000
    val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
      val _ = put("RIFF".toByteArray(Charsets.US_ASCII))
      val _ = putInt(length + 36)
      val _ = put("WAVEfmt ".toByteArray(Charsets.US_ASCII))
      val _ = putInt(16)
      val _ = putShort(1)
      val _ = putShort(1)
      val _ = putInt(8_000)
      val _ = putInt(8_000)
      val _ = putShort(1)
      val _ = putShort(8)
      val _ = put("data".toByteArray(Charsets.US_ASCII))
      val _ = putInt(length)
    }.array()
    file.outputStream().use {
      it.write(header)
      it.write(ByteArray(length) { 0x80.toByte() })
    }
  }

  companion object {
    const val BOOK_NAME = "Real legacy migration media"
    private const val AUTHORITY = "com.android.externalstorage.documents"
    private const val ADDED_AT = 1_600_000_000_000L
    private const val LAST_PLAYED_AT = 1_700_000_000_000L
    private const val BOOKMARK_AT = 1_660_000_000_000L
  }
}
