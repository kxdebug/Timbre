package voice.core.data.repo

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
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class RemoteUrlMigrationCrossOwnerRegressionTest {
  @Test
  fun anotherOwnerCannotMoveACommittedDestinationBeforeTheFirstIntentIsAcknowledged() = runTest {
    verifyConflictIsRejected(SECOND, THIRD)
  }

  @Test
  fun anotherOwnerCannotReuseAPendingOriginalRootAsItsSource() = runTest {
    verifyConflictIsRejected(ORIGINAL, THIRD)
  }

  @Test
  fun anotherOwnerCannotReuseAPendingOriginalRootAsItsDestination() = runTest {
    verifyConflictIsRejected(THIRD, ORIGINAL)
  }

  @Test
  fun anotherOwnerCannotReuseAPendingDestinationAsItsDestination() = runTest {
    verifyConflictIsRejected(THIRD, SECOND)
  }

  @Test
  fun anotherOwnerCannotMoveADescendantOfAPendingDestination() = runTest {
    verifyConflictIsRejected("$SECOND/nested", THIRD)
  }

  @Test
  fun anotherOwnerCannotMoveAnAncestorOfAPendingDestination() = runTest {
    verifyConflictIsRejected(SECOND.substringBeforeLast('/'), THIRD)
  }

  @Test
  fun neighboringPrefixesAllowAnUnrelatedOwnerToCommitWithoutAcknowledgingTheFirstIntent() = runTest {
    DataRegressionEnvironment().use { env ->
      val shelf = RecordingShelf()
      val migration = RemoteUrlMigrationImpl(env.db, env.bookRepo, shelf)
      val primary = seedBook(env, "$ORIGINAL/first", 42_000)
      val neighboring = seedBook(env, "${SECOND}2/second", 7_000)
      val primaryBefore = snapshot(env)
      val first = intent("first-owner", ORIGINAL, SECOND)
      val second = intent("second-owner", "${SECOND}2", THIRD)

      migration.commit(first)
      assertEquals(move(primaryBefore, primary, ORIGINAL, SECOND), snapshot(env))
      migration.commit(second)

      val expected = move(move(primaryBefore, primary, ORIGINAL, SECOND), neighboring, "${SECOND}2", THIRD)
      assertEquals(expected, snapshot(env), "Only each intent's exact root and slash descendants may move")
      assertEquals(listOf(first, second), migration.pending())
      assertTrue(shelf.calls.isEmpty(), "Committing Room intents must not run or acknowledge shelf recovery")
    }
  }

  @Test
  fun replayingTheExactSameCommittedIntentIsIdempotent() = runTest {
    DataRegressionEnvironment().use { env ->
      val shelf = RecordingShelf()
      val migration = RemoteUrlMigrationImpl(env.db, env.bookRepo, shelf)
      val _ = seedBook(env, "$ORIGINAL/first", 42_000)
      val first = intent("first-owner", ORIGINAL, SECOND)
      migration.commit(first)
      val committed = snapshot(env)

      migration.commit(first)

      assertEquals(committed, snapshot(env))
      assertEquals(listOf(first), migration.pending())
      assertTrue(shelf.calls.isEmpty())
    }
  }

  private suspend fun verifyConflictIsRejected(
    oldRoot: String,
    newRoot: String,
  ) {
    DataRegressionEnvironment().use { env ->
      val shelf = RecordingShelf()
      val migration = RemoteUrlMigrationImpl(env.db, env.bookRepo, shelf)
      val primary = seedBook(env, "$ORIGINAL/first", 42_000)
      val _ = seedBook(env, "$CONTROL/unrelated", 7_000)
      val before = snapshot(env)
      val first = intent("first-owner", ORIGINAL, SECOND)
      migration.commit(first)
      val committed = snapshot(env)
      assertEquals(move(before, primary, ORIGINAL, SECOND), committed, "Prerequisite: real Room moved all three tables to B")
      assertEquals(listOf(first), migration.pending())

      assertFailsWith<IllegalStateException> {
        migration.commit(intent("second-owner", oldRoot, newRoot))
      }

      assertEquals(committed, snapshot(env), "A conflicting owner must not rewrite content, chapters or bookmarks")
      assertEquals(listOf(first), migration.pending(), "The first intent must remain unchanged, with no second intent inserted")
      assertTrue(shelf.calls.isEmpty(), "The rejection must precede all external recovery stages")
    }
  }

  private suspend fun seedBook(
    env: DataRegressionEnvironment,
    id: String,
    position: Long,
  ): BookContent {
    val content = env.putBook(id, positionMs = position)
    env.db.bookmarkDao().addBookmark(
      Bookmark(
        bookId = content.id,
        chapterId = content.currentChapter,
        title = "Preserve $position",
        time = position / 2,
        addedAt = Instant.EPOCH,
        setBySleepTimer = false,
        id = Bookmark.Id.random(),
      ),
    )
    return content
  }

  private suspend fun snapshot(env: DataRegressionEnvironment): RoomState {
    val ids = env.db.openHelper.readableDatabase.query("SELECT id FROM chapters2").use { cursor ->
      buildList {
        while (cursor.moveToNext()) add(ChapterId(cursor.getString(0)))
      }
    }
    return RoomState(
      contents = env.db.bookContentDao().all().toSet(),
      chapters = ids.map { assertNotNull(env.db.chapterDao().chapter(it)) }.toSet(),
      bookmarks = env.db.bookmarkDao().all().toSet(),
    )
  }

  private fun move(
    before: RoomState,
    original: BookContent,
    oldRoot: String,
    newRoot: String,
  ): RoomState {
    fun rewritten(value: String): String = newRoot + value.removePrefix(oldRoot)
    return RoomState(
      contents = before.contents.map { content ->
        if (content.id != original.id) {
          content
        } else {
          content.copy(
            id = BookId(rewritten(content.id.value)),
            chapters = content.chapters.map { ChapterId(rewritten(it.value)) },
            currentChapter = ChapterId(rewritten(content.currentChapter.value)),
          )
        }
      }.toSet(),
      chapters = before.chapters.map { chapter ->
        if (chapter.id !in original.chapters) chapter else chapter.copy(id = ChapterId(rewritten(chapter.id.value)))
      }.toSet(),
      bookmarks = before.bookmarks.map { bookmark ->
        if (bookmark.bookId != original.id) {
          bookmark
        } else {
          bookmark.copy(
            bookId = BookId(rewritten(bookmark.bookId.value)),
            chapterId = ChapterId(rewritten(bookmark.chapterId.value)),
          )
        }
      }.toSet(),
    )
  }

  private data class RoomState(
    val contents: Set<BookContent>,
    val chapters: Set<Chapter>,
    val bookmarks: Set<Bookmark>,
  )

  private class RecordingShelf : ShelfFolderImporter {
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
    }
  }

  private companion object {
    const val ORIGINAL = "https://first.example.test/dav"
    const val SECOND = "https://second.example.test/dav"
    const val THIRD = "https://third.example.test/library"
    const val CONTROL = "https://unrelated.example.test/control"

    fun intent(
      owner: String,
      oldRoot: String,
      newRoot: String,
    ): RemoteUrlMigrationIntent = RemoteUrlMigrationIntent(
      opId = "operation-$owner",
      ownerId = owner,
      oldPrefix = oldRoot,
      newPrefix = newRoot,
      opaqueTargetConfig = "{\"neutral-owner-test\":\"$owner\"}",
    )
  }
}
