package voice.core.data.repo

import android.database.sqlite.SQLiteConstraintException
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Bookmark
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.folders.ShelfFolderImporter
import voice.core.data.regression.DataRegressionEnvironment
import java.io.IOException
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

@RunWith(AndroidJUnit4::class)
class RemoteUrlMigrationShelfRegressionTest {
  @Test
  fun chapterConflictRollsBackEarlierContentChangesAndNeverCallsShelfMigration() = runTest {
    DataRegressionEnvironment().use { env ->
      val original = env.putBook("$OLD/book", positionMs = 42_000)
      val originalChapter = assertNotNull(env.db.chapterDao().chapter(original.currentChapter))
      env.db.chapterDao().insert(originalChapter.copy(id = ChapterId("$NEW/book/1.mp3"), name = "Existing target"))
      addBookmark(env, original)
      assertNotNull(env.bookRepo.get(original.id))
      val before = snapshot(env)
      val shelf = RecordingImporter()

      val failure = assertFailsWith<SQLiteConstraintException> {
        RemoteUrlMigrationImpl(env.db, env.bookRepo, shelf).migrate(OLD, NEW)
      }

      assertTrue(failure.message.orEmpty().contains("chapters2.id"), "the real destination chapter key must conflict")
      assertEquals(before, snapshot(env), "Room must roll back content rewritten before the chapter conflict")
      assertTrue(shelf.calls.isEmpty(), "no bookshelf stage may run after a failed Room transaction")
      assertEquals(original, env.bookRepo.get(original.id)!!.content)
      assertNull(env.bookRepo.get(BookId("$NEW/book")))
    }
  }

  @Test
  fun shelfFailurePropagatesAfterCacheRefreshAndRetryRunsAgainWithNoOldRoomRows() = runTest {
    DataRegressionEnvironment().use { env ->
      val original = env.putBook("$OLD/book", positionMs = 42_000)
      addBookmark(env, original)
      assertNotNull(env.bookRepo.get(original.id))
      assertNull(env.bookRepo.get(BookId("$NEW/book")))
      val shelfFailure = IOException("Shelf persistence unavailable")
      var failShelf = true
      val shelf = RecordingImporter { old, new ->
        assertEquals(OLD, old)
        assertEquals(NEW, new)
        assertNull(env.bookRepo.get(original.id), "the bookshelf stage must see refreshed repository caches")
        val migrated = assertNotNull(env.bookRepo.get(BookId("$NEW/book")))
        assertEquals(42_000L, migrated.content.positionInChapter)
        assertEquals("$NEW/book/1.mp3", migrated.chapters.single().id.value)
        assertTrue(env.db.bookContentDao().all().none { it.id.value == original.id.value })
        if (failShelf) throw shelfFailure
      }
      val migration = RemoteUrlMigrationImpl(env.db, env.bookRepo, shelf)

      assertSame(shelfFailure, assertFailsWith<IOException> { migration.migrate(OLD, NEW) })
      assertEquals(listOf(OLD to NEW), shelf.calls)
      val committed = snapshot(env)
      assertEquals(setOf(BookId("$NEW/book")), committed.contents.map { it.id }.toSet())
      assertEquals(setOf(BookId("$NEW/book")), committed.bookmarks.map { it.bookId }.toSet())

      failShelf = false
      migration.migrate(OLD, NEW)

      assertEquals(listOf(OLD to NEW, OLD to NEW), shelf.calls, "retry must not depend on old Room rows existing")
      assertEquals(committed, snapshot(env))
      migration.migrate(OLD, NEW)
      assertEquals(3, shelf.calls.size)
      assertEquals(committed, snapshot(env), "completed retries must leave Room state unchanged")
    }
  }

  @Test
  fun normalizedRootsMoveOnlyTheExactHttpRootAndItsSlashDescendants() = runTest {
    DataRegressionEnvironment().use { env ->
      val untouched = listOf("${OLD}2/book", OLD.replace("https://", "http://") + "/book", "file:///books/book")
      (listOf(OLD, "$OLD/book") + untouched).forEach { id ->
        val _ = env.putBook(id, positionMs = 12_345)
      }
      val shelf = RecordingImporter()

      RemoteUrlMigrationImpl(env.db, env.bookRepo, shelf).migrate(" $OLD/// ", " $NEW/ ")

      assertEquals(listOf(OLD to NEW), shelf.calls, "the owner must receive the same normalized roots as Room")
      assertEquals(
        (listOf(NEW, "$NEW/book") + untouched).toSet(),
        env.db.bookContentDao().all().map { it.id.value }.toSet(),
      )
      assertTrue(env.db.bookContentDao().all().all { it.positionInChapter == 12_345L })
    }
  }

  @Test
  fun equalNormalizedRootsAreANoOpForBothStores() = runTest {
    DataRegressionEnvironment().use { env ->
      val _ = env.putBook("$OLD/book", positionMs = 42_000)
      val before = snapshot(env)
      val shelf = RecordingImporter()

      RemoteUrlMigrationImpl(env.db, env.bookRepo, shelf).migrate(" $OLD/ ", OLD)

      assertEquals(before, snapshot(env))
      assertTrue(shelf.calls.isEmpty())
    }
  }

  @Test
  fun movingIntoAnOldRootDescendantIsRejectedBeforeEitherStoreChanges() = runTest {
    verifyOverlapIsRejected(OLD, "$OLD/nested")
  }

  @Test
  fun movingIntoAnOldRootAncestorIsRejectedBeforeEitherStoreChanges() = runTest {
    verifyOverlapIsRejected("$OLD/nested", OLD)
  }

  @Test
  fun aNeighboringPrefixIsAllowedAndDoesNotMatchTheOldSlashBoundary() = runTest {
    DataRegressionEnvironment().use { env ->
      val _ = env.putBook("$OLD/book", positionMs = 42_000)
      val _ = env.putBook("${OLD}2/existing", positionMs = 7_000)
      val shelf = RecordingImporter()

      RemoteUrlMigrationImpl(env.db, env.bookRepo, shelf).migrate(OLD, "${OLD}2")

      assertEquals(listOf(OLD to "${OLD}2"), shelf.calls)
      assertEquals(42_000L, assertNotNull(env.bookRepo.get(BookId("${OLD}2/book"))).content.positionInChapter)
      assertEquals(7_000L, assertNotNull(env.bookRepo.get(BookId("${OLD}2/existing"))).content.positionInChapter)
    }
  }

  private suspend fun verifyOverlapIsRejected(
    old: String,
    new: String,
  ) {
    DataRegressionEnvironment().use { env ->
      val original = env.putBook("$old/book", positionMs = 42_000)
      addBookmark(env, original)
      val before = snapshot(env)
      val shelf = RecordingImporter()

      val failure = assertFailsWith<IllegalArgumentException> {
        RemoteUrlMigrationImpl(env.db, env.bookRepo, shelf).migrate(" $old/ ", " $new/// ")
      }

      assertTrue(failure.message.orEmpty().contains("overlapping prefixes"))
      assertEquals(before, snapshot(env))
      assertTrue(shelf.calls.isEmpty(), "overlap must be rejected before the bookshelf owner is called")
    }
  }

  private suspend fun addBookmark(
    env: DataRegressionEnvironment,
    content: BookContent,
  ) {
    env.db.bookmarkDao().addBookmark(
      Bookmark(
        bookId = content.id,
        chapterId = content.currentChapter,
        title = "Keep this position",
        time = 12_345,
        addedAt = Instant.EPOCH,
        setBySleepTimer = false,
        id = Bookmark.Id(Uuid.random()),
      ),
    )
  }

  private suspend fun snapshot(env: DataRegressionEnvironment): RoomState {
    val chapterIds = env.db.openHelper.readableDatabase.query("SELECT id FROM chapters2").use { cursor ->
      buildList {
        while (cursor.moveToNext()) add(ChapterId(cursor.getString(0)))
      }
    }
    return RoomState(
      contents = env.db.bookContentDao().all().toSet(),
      chapters = chapterIds.map { assertNotNull(env.db.chapterDao().chapter(it)) }.toSet(),
      bookmarks = env.db.bookmarkDao().all().toSet(),
    )
  }

  private data class RoomState(
    val contents: Set<BookContent>,
    val chapters: Set<Chapter>,
    val bookmarks: Set<Bookmark>,
  )

  private class RecordingImporter(private val onMigration: suspend (String, String) -> Unit = { _, _ -> }) : ShelfFolderImporter {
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

  companion object {
    private const val OLD = "https://old.example.test/dav"
    private const val NEW = "https://new.example.test/library"
  }
}
