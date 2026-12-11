package voice.core.data.regression

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.runner.RunWith
import voice.core.data.BookId
import voice.core.data.Bookmark
import voice.core.data.ChapterId
import voice.core.data.backup.BackupBookSelection
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@RunWith(AndroidJUnit4::class)
class BookmarkIdentityRegressionTest {

  @Test
  fun data05_restoreUsesTheSuccessfulBookMappingWhenBothNasPathsAreIdentical() = runTest(timeout = 10.seconds) {
    DataRegressionEnvironment().use { env ->
      val old = "https://old.test/books/42"
      val selected = "https://nas-a.test/books/42"
      val other = "https://nas-b.test/books/42"
      assertEquals(BookId(selected), env.putBook(selected, durationMs = 60_000L, name = "42").id)
      assertEquals(
        BookId(other),
        env.putBook(other, listOf("$other/1.mp3", "$other/2.mp3"), durationMs = 60_000L, name = "42").id,
      )
      val payload = bookmarkPayload(old, "$old/1.mp3")
      val selection = BackupBookSelection.Only(setOf(old))

      val result = env.bookmarkContributor.restore(payload, selection, mapOf(old to selected), emptyMap())

      assertEquals(1, result.restored, "A successful book mapping must resolve the otherwise ambiguous path")
      assertTrue(result.warnings.isEmpty())
      val bookmark = env.bookmarkRepo.all().single()
      assertEquals(BookId(selected), bookmark.bookId)
      assertEquals(ChapterId("$selected/1.mp3"), bookmark.chapterId)
      assertEquals(1_000L, bookmark.time)
      assertEquals(1, env.bookmarkContributor.restore(payload, selection, mapOf(old to selected), emptyMap()).restored)
      assertEquals(1, env.bookmarkRepo.all().size)
    }
  }

  @Test
  fun data05_anExplicitEmptySuccessMappingCannotWriteBookmarksForAnUnrestoredBook() = runTest(timeout = 10.seconds) {
    DataRegressionEnvironment().use { env ->
      val id = "https://nas.test/unrestored-book"
      assertEquals(BookId(id), env.putBook(id).id)

      val result = env.bookmarkContributor.restore(
        bookmarkPayload(id, "$id/1.mp3"),
        BackupBookSelection.All,
        emptyMap(),
        emptyMap(),
      )

      assertEquals(0, result.restored)
      assertTrue(env.bookmarkRepo.all().isEmpty())
    }
  }

  @Test
  fun data07_sharedChapterDoesNotMakeAnotherBooksBookmarkVisible() = runTest(timeout = 10.seconds) {
    DataRegressionEnvironment().use { env ->
      val parent = "https://nas.test/A"
      val child = "https://nas.test/A/B"
      val chapter = "$child/1.mp3"
      val parentContent = env.putBook(parent, listOf(chapter))
      val childContent = env.putBook(child, listOf(chapter))
      env.bookmarkRepo.addBookmark(bookmark(parent, chapter))

      assertEquals(1, env.bookmarkRepo.bookmarks(parentContent).size)
      assertTrue(env.bookmarkRepo.bookmarks(childContent).isEmpty(), "The chapter is shared; its bookmark owner is not")
      assertEquals(BookId(parent), env.bookmarkRepo.all().single().bookId)
    }
  }

  @Test
  fun data07_anotherBooksBookmarkCannotSuppressRestorationOrSelectedBackup() = runTest(timeout = 10.seconds) {
    DataRegressionEnvironment().use { env ->
      val parent = "https://nas.test/A"
      val child = "https://nas.test/A/B"
      val chapter = "$child/1.mp3"
      assertEquals(BookId(parent), env.putBook(parent, listOf(chapter)).id)
      assertEquals(BookId(child), env.putBook(child, listOf(chapter)).id)
      env.bookmarkRepo.addBookmark(bookmark(parent, chapter))
      val selection = BackupBookSelection.Only(setOf(child))

      val result = env.bookmarkContributor.restore(bookmarkPayload(child, chapter), selection)

      assertEquals(1, result.restored)
      val all = env.bookmarkRepo.all()
      assertEquals(2, all.size, "A's marker must not count as an existing B marker")
      assertEquals(setOf(BookId(parent), BookId(child)), all.map { it.bookId }.toSet())
      val saved = env.bookmarkContributor.save(selection)
      assertEquals(1, saved.count)
      assertEquals(JsonPrimitive(child), (saved.payload as JsonArray).single().let { it as JsonObject }["bookId"])
    }
  }

  private fun bookmark(
    book: String,
    chapter: String,
  ): Bookmark = Bookmark(
    bookId = BookId(book),
    chapterId = ChapterId(chapter),
    title = "existing",
    time = 1_000L,
    addedAt = Instant.EPOCH,
    setBySleepTimer = false,
    id = Bookmark.Id.random(),
  )

  private fun bookmarkPayload(
    book: String,
    chapter: String,
  ): JsonArray = JsonArray(
    listOf(
      JsonObject(
        mapOf(
          "bookId" to JsonPrimitive(book),
          "chapterId" to JsonPrimitive(chapter),
          "title" to JsonPrimitive("restore"),
          "time" to JsonPrimitive(1_000L),
          "addedAt" to JsonPrimitive(Instant.EPOCH.toString()),
          "setBySleepTimer" to JsonPrimitive(false),
        ),
      ),
    ),
  )
}
