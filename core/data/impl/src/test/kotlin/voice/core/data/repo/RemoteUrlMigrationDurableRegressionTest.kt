package voice.core.data.repo

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Bookmark
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.MarkData
import voice.core.data.folders.ShelfFolderImporter
import voice.core.data.repo.internals.AppDb
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.concurrent.Executor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

@RunWith(AndroidJUnit4::class)
class RemoteUrlMigrationDurableRegressionTest {
  @get:Rule
  val files = TemporaryFolder()

  @Test
  fun commitChapterConflictRollsBackContentAndLeavesNoIntentAfterReopen() = runTest(timeout = 30.seconds) {
    val fixture = Fixture()
    val before = fixture.open().use { env ->
      val original = seedBook(env, "$OLD/book", 42_000)
      val chapter = assertNotNull(env.db.chapterDao().chapter(original.currentChapter))
      env.db.chapterDao().insert(chapter.copy(id = ChapterId("$NEW/book/02.mp3"), name = "Existing target"))
      val cached = assertNotNull(env.bookRepo.get(original.id))
      assertNull(env.bookRepo.get(BookId("$NEW/book")))
      val before = snapshot(env)
      val repository = RecordingRepository(env.bookRepo)
      val shelf = RecordingShelf()
      val migration = RemoteUrlMigrationImpl(env.db, repository, shelf)

      val failure = assertFailsWith<SQLiteConstraintException> { migration.commit(primaryIntent()) }

      assertTrue(failure.message.orEmpty().contains("chapters2.id"), failure.message)
      assertEquals(before, snapshot(env), "The real chapter conflict must roll back the earlier content update")
      assertPending(env, emptyList())
      assertEquals(0, repository.invalidations)
      assertTrue(shelf.calls.isEmpty())
      assertSame(cached, env.bookRepo.get(original.id), "A rejected commit must leave the warm repository cache intact")
      assertNull(env.bookRepo.get(BookId("$NEW/book")))
      before
    }
    fixture.open().use { env ->
      assertEquals(before, snapshot(env))
      assertPending(env, emptyList())
    }
  }

  @Test
  fun commitOperationIdConflictRollsBackAllThreeTablesAndPreservesOtherOwnerAfterReopen() = runTest(timeout = 30.seconds) {
    val fixture = Fixture()
    val other = otherIntent()
    val before = fixture.open().use { env ->
      val original = seedBook(env, "$OLD/book", 42_000)
      val _ = seedBook(env, "$OTHER_OLD/control", 7_000)
      val repository = RecordingRepository(env.bookRepo)
      val shelf = RecordingShelf()
      val migration = RemoteUrlMigrationImpl(env.db, repository, shelf)
      migration.commit(other)
      assertPending(env, listOf(other))
      val before = snapshot(env)
      assertNotNull(env.bookRepo.get(original.id))

      // The roots are disjoint; this reaches the real unique index at the final intent insert.
      val failure = assertFailsWith<SQLiteConstraintException> {
        migration.commit(primaryIntent().copy(opId = other.opId))
      }

      assertTrue(failure.message.orEmpty().contains("remote_url_migration_intents.opId"), failure.message)
      assertEquals(before, snapshot(env), "Content, both chapters and bookmarks must roll back together")
      assertPending(env, listOf(other))
      assertEquals(0, repository.invalidations)
      assertTrue(shelf.calls.isEmpty())
      assertEquals(original, assertNotNull(env.bookRepo.get(original.id)).content)
      assertNull(env.bookRepo.get(BookId("$NEW/book")))
      before
    }
    fixture.open().use { env ->
      assertEquals(before, snapshot(env))
      assertPending(env, listOf(other))
    }
  }

  @Test
  fun commitRejectsEachDifferentIntentForTheSameOwnerWithoutChangingThePersistedIntent() = runTest(timeout = 30.seconds) {
    val fixture = Fixture()
    val intent = primaryIntent()
    val committed = fixture.open().use { env ->
      val original = seedBook(env, "$OLD/book", 42_000)
      RemoteUrlMigrationImpl(env.db, env.bookRepo, RecordingShelf()).commit(intent)
      assertEquals(moved(original, intent), env.db.bookContentDao().all().single())
      snapshot(env)
    }
    fixture.open().use { env ->
      val repository = RecordingRepository(env.bookRepo)
      val shelf = RecordingShelf()
      val migration = RemoteUrlMigrationImpl(env.db, repository, shelf)
      forbidBookWrites(env.db.openHelper.writableDatabase)

      for (different in identityVariants(intent).filter { it.ownerId == intent.ownerId }) {
        assertFailsWith<IllegalStateException> { migration.commit(different) }
        assertEquals(committed, snapshot(env))
        assertPending(env, listOf(intent))
      }
      assertEquals(0, repository.invalidations)
      assertTrue(shelf.calls.isEmpty())
    }
    fixture.open().use { env ->
      assertEquals(committed, snapshot(env))
      assertPending(env, listOf(intent))
    }
  }

  @Test
  fun exactCommitReplayAfterReopenDoesNotRewriteEvenNewRowsUnderTheOldRoot() = runTest(timeout = 30.seconds) {
    val fixture = Fixture()
    val intent = primaryIntent()
    val committed = fixture.open().use { env ->
      val original = seedBook(env, "$OLD/book", 42_000)
      RemoteUrlMigrationImpl(env.db, env.bookRepo, RecordingShelf()).commit(intent)
      assertEquals(moved(original, intent), env.db.bookContentDao().all().single())
      val _ = seedBook(env, "$OLD/late-book", 8_000)
      snapshot(env).also { forbidBookWrites(env.db.openHelper.writableDatabase) }
    }
    fixture.open().use { env ->
      assertBookWriteGuardsAreActive(env.db.openHelper.writableDatabase)
      val repository = RecordingRepository(env.bookRepo)
      val shelf = RecordingShelf()
      val migration = RemoteUrlMigrationImpl(env.db, repository, shelf)

      migration.commit(intent)

      assertEquals(committed, snapshot(env))
      assertPending(env, listOf(intent))
      assertEquals(0, repository.invalidations)
      assertTrue(shelf.calls.isEmpty())
    }
    fixture.open().use { env ->
      assertEquals(committed, snapshot(env))
      assertPending(env, listOf(intent))
    }
  }

  @Test
  fun resumeRejectsEveryIdentityMismatchBeforeRefreshingCachesOrCallingShelf() = runTest(timeout = 30.seconds) {
    val fixture = Fixture()
    val intent = primaryIntent()
    val other = otherIntent()
    val committed = fixture.open().use { env ->
      val _ = seedBook(env, "$OLD/book", 42_000)
      val _ = seedBook(env, "$OTHER_OLD/control", 7_000)
      val migration = RemoteUrlMigrationImpl(env.db, env.bookRepo, RecordingShelf())
      migration.commit(intent)
      migration.commit(other)
      snapshot(env).also { forbidBookWrites(env.db.openHelper.writableDatabase) }
    }
    fixture.open().use { env ->
      val repository = RecordingRepository(env.bookRepo)
      val shelf = RecordingShelf()
      val migration = RemoteUrlMigrationImpl(env.db, repository, shelf)

      for (different in identityVariants(intent)) {
        assertFailsWith<IllegalStateException> { migration.resume(different) }
        assertEquals(committed, snapshot(env))
        assertPending(env, listOf(intent, other))
        assertEquals(0, repository.invalidations)
        assertTrue(shelf.calls.isEmpty())
      }
    }
    fixture.open().use { env ->
      assertEquals(committed, snapshot(env))
      assertPending(env, listOf(intent, other))
    }
  }

  @Test
  fun acknowledgeRequiresEveryIdentityFieldAndDeletesOnlyTheExactOwnerAcrossReopen() = runTest(timeout = 30.seconds) {
    val fixture = Fixture()
    val intent = primaryIntent()
    val other = otherIntent()
    val committed = fixture.open().use { env ->
      val _ = seedBook(env, "$OLD/book", 42_000)
      val _ = seedBook(env, "$OTHER_OLD/control", 7_000)
      val migration = RemoteUrlMigrationImpl(env.db, env.bookRepo, RecordingShelf())
      migration.commit(intent)
      migration.commit(other)
      snapshot(env).also { forbidBookWrites(env.db.openHelper.writableDatabase) }
    }
    fixture.open().use { env ->
      val repository = RecordingRepository(env.bookRepo)
      val shelf = RecordingShelf()
      val migration = RemoteUrlMigrationImpl(env.db, repository, shelf)

      for (different in identityVariants(intent)) {
        assertFailsWith<IllegalStateException> { migration.acknowledge(different) }
        assertPending(env, listOf(intent, other))
        assertEquals(committed, snapshot(env))
      }
      migration.acknowledge(intent)
      assertPending(env, listOf(other))
      assertEquals(committed, snapshot(env))
      // The present data-layer contract rejects a missing intent, including duplicate acknowledgement.
      assertFailsWith<IllegalStateException> { migration.acknowledge(intent) }
      assertPending(env, listOf(other))
      assertEquals(0, repository.invalidations)
      assertTrue(shelf.calls.isEmpty())
    }
    fixture.open().use { env ->
      assertEquals(committed, snapshot(env))
      assertPending(env, listOf(other))
    }
  }

  @Test
  fun staleAcknowledgementCannotDeleteAReplacementIntentForTheSameOwner() = runTest(timeout = 30.seconds) {
    val fixture = Fixture()
    val first = primaryIntent()
    val replacement = first.copy(opId = "operation-a-next", oldPrefix = NEW, newPrefix = THIRD, opaqueTargetConfig = "opaque-next")
    val committed = fixture.open().use { env ->
      val original = seedBook(env, "$OLD/book", 42_000)
      val migration = RemoteUrlMigrationImpl(env.db, env.bookRepo, RecordingShelf())
      migration.commit(first)
      migration.acknowledge(first)
      migration.commit(replacement)
      assertEquals(moved(moved(original, first), replacement), env.db.bookContentDao().all().single())
      snapshot(env).also { forbidBookWrites(env.db.openHelper.writableDatabase) }
    }
    fixture.open().use { env ->
      val repository = RecordingRepository(env.bookRepo)
      val shelf = RecordingShelf()
      val migration = RemoteUrlMigrationImpl(env.db, repository, shelf)

      assertFailsWith<IllegalStateException> { migration.acknowledge(first) }

      assertEquals(committed, snapshot(env))
      assertPending(env, listOf(replacement))
      assertEquals(0, repository.invalidations)
      assertTrue(shelf.calls.isEmpty())
    }
    fixture.open().use { env ->
      assertEquals(committed, snapshot(env))
      assertPending(env, listOf(replacement))
      RemoteUrlMigrationImpl(env.db, env.bookRepo, RecordingShelf()).acknowledge(replacement)
    }
    fixture.open().use { env ->
      assertEquals(committed, snapshot(env))
      assertPending(env, emptyList())
    }
  }

  @Test
  fun failedCacheRefreshKeepsIntentAndRebuiltMigrationResumesWithoutRewritingRoom() = runTest(timeout = 30.seconds) {
    verifyRebuildAfterFailure(failCache = true)
  }

  @Test
  fun failedShelfStageKeepsIntentAndRebuiltMigrationResumesWithoutRewritingRoom() = runTest(timeout = 30.seconds) {
    verifyRebuildAfterFailure(failCache = false)
  }

  private suspend fun verifyRebuildAfterFailure(failCache: Boolean) {
    val fixture = Fixture()
    val intent = primaryIntent()
    val failure = IOException(if (failCache) "Injected cache refresh boundary failure" else "Injected shelf boundary failure")
    val (original, committed) = fixture.open().use { env ->
      val original = seedBook(env, "$OLD/book", 42_000)
      assertNotNull(env.bookRepo.get(original.id))
      assertNull(env.bookRepo.get(BookId("$NEW/book")))
      assertNull(env.chapterRepo.get(ChapterId("$NEW/book/02.mp3")))
      val repository = RecordingRepository(env.bookRepo, if (failCache) failure else null)
      val shelf = RecordingShelf { old, new ->
        assertEquals(OLD, old)
        assertEquals(NEW, new)
        assertNull(env.bookRepo.get(original.id), "The shelf stage must follow real repository cache invalidation")
        assertEquals(moved(original, intent), assertNotNull(env.bookRepo.get(BookId("$NEW/book"))).content)
        assertPending(env, listOf(intent))
        throw failure
      }
      val migration = RemoteUrlMigrationImpl(env.db, repository, shelf)
      migration.commit(intent)
      assertEquals(moved(original, intent), env.db.bookContentDao().all().single())
      assertPending(env, listOf(intent))
      assertEquals(0, repository.invalidations, "commit must end at the durable Room boundary")
      assertTrue(shelf.calls.isEmpty())
      // These rows make an accidental second OLD-to-NEW rewrite observable, even after all original rows moved.
      val _ = seedBook(env, "$OLD/late-book", 8_000)
      val committed = snapshot(env)
      forbidBookWrites(env.db.openHelper.writableDatabase)

      assertSame(failure, assertFailsWith<IOException> { migration.resume(intent) })

      assertEquals(committed, snapshot(env))
      assertPending(env, listOf(intent))
      assertEquals(1, repository.invalidations)
      assertEquals(if (failCache) emptyList() else listOf(OLD to NEW), shelf.calls)
      original to committed
    }
    // Reopen the same disk file with new DAOs, repositories, importer and migration; retain no old object caches.
    fixture.open().use { env ->
      assertBookWriteGuardsAreActive(env.db.openHelper.writableDatabase)
      assertEquals(committed, snapshot(env))
      val repository = RecordingRepository(env.bookRepo)
      val shelf = RecordingShelf { old, new ->
        assertEquals(OLD, old)
        assertEquals(NEW, new)
        assertNull(env.bookRepo.get(original.id))
        assertEquals(moved(original, intent), assertNotNull(env.bookRepo.get(BookId("$NEW/book"))).content)
        assertNotNull(env.bookRepo.get(BookId("$OLD/late-book")), "resume must leave post-commit old-root rows alone")
        assertNull(env.bookRepo.get(BookId("$NEW/late-book")))
        assertPending(env, listOf(intent))
      }
      val migration = RemoteUrlMigrationImpl(env.db, repository, shelf)
      val restored = migration.pending(intent.ownerId).single()
      assertEquals(intent, restored)

      migration.resume(restored)

      assertEquals(committed, snapshot(env))
      assertPending(env, listOf(intent), "Successful resume alone must not acknowledge another module's remaining stages")
      assertEquals(1, repository.invalidations)
      assertEquals(listOf(OLD to NEW), shelf.calls)
      migration.acknowledge(restored)
      assertPending(env, emptyList())
    }
    fixture.open().use { env ->
      assertEquals(committed, snapshot(env))
      assertPending(env, emptyList())
    }
  }

  private suspend fun seedBook(
    env: Environment,
    id: String,
    position: Long,
  ): BookContent {
    val chapters = listOf(
      Chapter(
        id = ChapterId("$id/01.mp3"),
        name = "Opening",
        duration = 60_000L,
        fileLastModified = Instant.ofEpochMilli(1_610_000_000_123L),
        fileSize = 123_456L,
        markData = listOf(MarkData(0L, "Opening"), MarkData(32_123L, "第二节")),
      ),
      Chapter(
        id = ChapterId("$id/02.mp3"),
        name = null,
        duration = 120_000L,
        fileLastModified = Instant.ofEpochMilli(1_620_000_000_456L),
        fileSize = 987_654_321L,
        markData = emptyList(),
      ),
    )
    val content = BookContent(
      id = BookId(id),
      playbackSpeed = 1.5F,
      skipSilence = true,
      isActive = true,
      lastPlayedAt = Instant.ofEpochMilli(1_700_000_000_789L),
      author = "Retained author",
      name = "Book at $id",
      addedAt = Instant.ofEpochMilli(1_600_000_000_123L),
      chapters = chapters.map { it.id },
      currentChapter = chapters[1].id,
      positionInChapter = position,
      cover = null,
      gain = 3.5F,
      genre = "History",
      narrator = "Retained narrator",
      series = "Retained series",
      part = "Part 2",
      skipIntro = 1_234L,
      skipOutro = 4_321L,
    )
    env.db.chapterDao().insertAll(chapters)
    env.db.bookContentDao().insert(content)
    env.db.bookmarkDao().addBookmark(
      Bookmark(
        bookId = content.id,
        chapterId = content.currentChapter,
        title = "Bookmark at $position",
        time = position / 2,
        addedAt = Instant.ofEpochMilli(1_660_000_000_456L),
        setBySleepTimer = true,
        id = Bookmark.Id.random(),
      ),
    )
    return content
  }

  private fun moved(
    content: BookContent,
    intent: RemoteUrlMigrationIntent,
  ): BookContent {
    fun rewrite(value: String): String = intent.newPrefix + value.removePrefix(intent.oldPrefix)
    return content.copy(
      id = BookId(rewrite(content.id.value)),
      chapters = content.chapters.map { ChapterId(rewrite(it.value)) },
      currentChapter = ChapterId(rewrite(content.currentChapter.value)),
    )
  }

  private suspend fun snapshot(env: Environment): RoomState {
    val sql = env.db.openHelper.readableDatabase
    val raw = BOOK_TABLES.associateWith { table -> rows(sql, table, "id") }
    val chapters = raw.getValue("chapters2").map { row ->
      assertNotNull(env.db.chapterDao().chapter(ChapterId(checkNotNull(row.getValue("id")))))
    }
    return RoomState(
      raw = raw,
      contents = env.db.bookContentDao().all().toSet(),
      chapters = chapters.toSet(),
      bookmarks = env.db.bookmarkDao().all().toSet(),
    )
  }

  private suspend fun assertPending(
    env: Environment,
    expected: List<RemoteUrlMigrationIntent>,
    message: String = "",
  ) {
    val sorted = expected.sortedBy { it.ownerId }
    val migration = RemoteUrlMigrationImpl(env.db, env.bookRepo, RecordingShelf())
    assertEquals(sorted, migration.pending(), message)
    val typed = env.db.remoteUrlMigrationIntentDao().all().map { row ->
      RemoteUrlMigrationIntent(row.opId, row.ownerId, row.oldPrefix, row.newPrefix, row.opaqueTargetConfig)
    }
    assertEquals(sorted, typed, message)
    val expectedRaw = sorted.map { intent ->
      mapOf(
        "opId" to intent.opId,
        "ownerId" to intent.ownerId,
        "oldPrefix" to intent.oldPrefix,
        "newPrefix" to intent.newPrefix,
        "opaqueTargetConfig" to intent.opaqueTargetConfig,
      )
    }
    assertEquals(expectedRaw, rows(env.db.openHelper.readableDatabase, INTENT_TABLE, "ownerId"), message)
  }

  private fun rows(
    sql: SupportSQLiteDatabase,
    table: String,
    orderColumn: String,
  ): List<Map<String, String?>> {
    return sql.query("SELECT * FROM `$table` ORDER BY `$orderColumn`").use { cursor ->
      buildList {
        while (cursor.moveToNext()) {
          add(
            cursor.columnNames.mapIndexed { index, name ->
              name to if (cursor.isNull(index)) null else cursor.getString(index)
            }.toMap(),
          )
        }
      }
    }
  }

  private fun forbidBookWrites(sql: SupportSQLiteDatabase) {
    for (table in BOOK_TABLES) {
      for (operation in listOf("INSERT", "UPDATE", "DELETE")) {
        sql.execSQL(
          "CREATE TRIGGER durable_no_${table}_${operation.lowercase()} BEFORE $operation ON `$table` " +
            "BEGIN SELECT RAISE(ABORT, '$WRITE_GUARD_MESSAGE'); END",
        )
      }
    }
  }

  private fun assertBookWriteGuardsAreActive(sql: SupportSQLiteDatabase) {
    sql.query("SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'durable_no_%'").use { cursor ->
      assertTrue(cursor.moveToFirst())
      assertEquals(9, cursor.getInt(0), "All three operation guards for each business table must survive reopen")
    }
    val failure = assertFailsWith<SQLiteConstraintException> {
      sql.execSQL("UPDATE content2 SET positionInChapter = positionInChapter")
    }
    assertTrue(failure.message.orEmpty().contains(WRITE_GUARD_MESSAGE), failure.message)
  }

  private fun identityVariants(intent: RemoteUrlMigrationIntent): List<RemoteUrlMigrationIntent> = listOf(
    intent.copy(opId = "different-operation"),
    intent.copy(ownerId = "owner-b"),
    intent.copy(oldPrefix = THIRD),
    intent.copy(newPrefix = FOURTH),
    intent.copy(opaqueTargetConfig = "different opaque target config"),
  )

  private data class RoomState(
    val raw: Map<String, List<Map<String, String?>>>,
    val contents: Set<BookContent>,
    val chapters: Set<Chapter>,
    val bookmarks: Set<Bookmark>,
  )

  private inner class Fixture {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val databaseFile = File(files.root, "${Uuid.random().toHexString()}.db")
    private val directExecutor = Executor { it.run() }

    init {
      val parent = checkNotNull(databaseFile.parentFile)
      check(parent.isDirectory || parent.mkdirs()) { "Could not create durable fixture directory: $parent" }
      check(!databaseFile.exists()) { "A durable test fixture must start with a new UUID database" }
    }

    fun open(): Environment = Environment(
      Room.databaseBuilder(context, AppDb::class.java, databaseFile.absolutePath)
        .allowMainThreadQueries()
        .setQueryExecutor(directExecutor)
        .setTransactionExecutor(directExecutor)
        .build(),
    )
  }

  private class Environment(val db: AppDb) : Closeable {
    val contentRepo = BookContentRepoImpl(db.bookContentDao())
    val chapterRepo = ChapterRepoImpl(db.chapterDao())
    val bookRepo = BookRepositoryImpl(chapterRepo, contentRepo)

    override fun close() {
      db.close()
    }
  }

  private class RecordingRepository(
    private val delegate: BookRepository,
    private val refreshFailure: IOException? = null,
  ) : BookRepository by delegate {
    var invalidations = 0
      private set

    override suspend fun invalidateCaches() {
      invalidations++
      refreshFailure?.let { throw it }
      delegate.invalidateCaches()
    }
  }

  private class RecordingShelf(private val onMigration: suspend (String, String) -> Unit = { _, _ -> }) : ShelfFolderImporter {
    val calls = mutableListOf<Pair<String, String>>()

    override suspend fun importBooks(
      folderName: String,
      bookIds: Collection<BookId>,
      registerSource: suspend () -> Unit,
    ): Unit = error("Unexpected import")

    override suspend fun forgetBooks(bookIds: Collection<BookId>): Unit = error("Unexpected removal")

    override suspend fun migrateRemoteUrls(
      oldPrefix: String,
      newPrefix: String,
    ) {
      calls += oldPrefix to newPrefix
      onMigration(oldPrefix, newPrefix)
    }
  }

  private companion object {
    const val OLD = "https://old.durable.validation.test/dav"
    const val NEW = "https://new.durable.validation.test/library"
    const val THIRD = "https://third.durable.validation.test/library"
    const val FOURTH = "https://fourth.durable.validation.test/library"
    const val OTHER_OLD = "https://unrelated.durable.validation.test/old"
    const val OTHER_NEW = "https://unrelated.durable.validation.test/new"
    const val INTENT_TABLE = "remote_url_migration_intents"
    const val WRITE_GUARD_MESSAGE = "durable resume must not rewrite committed business rows"
    val BOOK_TABLES = listOf("content2", "chapters2", "bookmark2")

    fun primaryIntent(): RemoteUrlMigrationIntent = RemoteUrlMigrationIntent(
      opId = "operation-a",
      ownerId = "owner-a",
      oldPrefix = OLD,
      newPrefix = NEW,
      opaqueTargetConfig = "opaque target A: 雪\nretained second line",
    )

    fun otherIntent(): RemoteUrlMigrationIntent = RemoteUrlMigrationIntent(
      opId = "operation-b",
      ownerId = "owner-b",
      oldPrefix = OTHER_OLD,
      newPrefix = OTHER_NEW,
      opaqueTargetConfig = "opaque target B",
    )
  }
}
