package voice.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Before
import org.junit.runner.RunWith
import voice.core.data.Book
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Bookmark
import voice.core.data.ChapterId
import voice.core.data.ThemeMode
import voice.core.data.backup.BackupBookSelection
import voice.core.data.repo.BookContentRepoImpl
import voice.core.data.repo.internals.dao.BookContentDao
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@RunWith(AndroidJUnit4::class)
class DataRepositoryRegressionDeviceTest {
  @Before
  fun verifyValidationPackage() {
    assertEquals(
      DataMigrationFixtures.VALIDATION_PACKAGE,
      androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.packageName,
    )
  }

  @Test
  fun data02_activityReconciliationPreservesAConcurrentPersistedPosition() = runTest(timeout = 30.seconds) {
    lateinit var gate: BatchWriteGate
    DataRepositoryDeviceFixtures { BatchWriteGate(it).also { created -> gate = created } }.use { env ->
      val content = env.putBook("https://data-validation.test/concurrent", durationMs = 120_000L, positionMs = 10_000L)
      val reconcile = launch { env.contents.setAllInactiveExcept(emptyList()) }
      gate.entered.await()
      val save = launch { env.books.updatePlaybackPosition(content.id, content.currentChapter, 90_000L, persist = true) }
      try {
        runCurrent()
      } finally {
        val _ = gate.release.complete(Unit)
      }
      joinAll(reconcile, save)
      val persisted = env.db.bookContentDao().all().single()
      val cached = assertNotNull(env.contents.get(content.id))
      assertEquals(90_000L, persisted.positionInChapter, "DATA-02: a stale activity snapshot replaced saved progress")
      assertEquals(90_000L, cached.positionInChapter)
      assertFalse(persisted.isActive)
      assertFalse(cached.isActive)
      assertEquals(90_000L, assertNotNull(BookContentRepoImpl(env.db.bookContentDao()).get(content.id)).positionInChapter)
    }
  }

  @Test
  fun data03_truncatedBooleanRecoversAndRemainsWritableOnAndroidDisk() = runTest(timeout = 30.seconds) {
    val fixture = DataStoreDeviceFixture()
    fixture.file.writeText("tru")
    val store = fixture.boolean()
    assertFalse(store.data.first())
    assertTrue(store.updateData { true })
    assertEquals(true, Json.decodeFromString(Boolean.serializer(), fixture.file.readText()))
  }

  @Test
  fun data03_unknownThemeRecoversAndRemainsWritableOnAndroidDisk() = runTest(timeout = 30.seconds) {
    val fixture = DataStoreDeviceFixture()
    fixture.file.writeText("\"removed-theme-value\"")
    val store = fixture.theme()
    assertEquals(ThemeMode.FollowSystem, store.data.first())
    assertEquals(ThemeMode.Dark, store.updateData { ThemeMode.Dark })
    assertEquals(ThemeMode.Dark, Json.decodeFromString(ThemeMode.serializer(), fixture.file.readText()))
  }

  @Test
  fun data03_validThemeOnAndroidDiskIsNotReset() = runTest(timeout = 30.seconds) {
    val fixture = DataStoreDeviceFixture()
    fixture.file.writeText("\"dark\"")
    assertEquals(ThemeMode.Dark, fixture.theme().data.first())
  }

  @Test
  fun data05_successfulMappingResolvesIdenticalNasPathsWithoutCrossWriting() = runTest(timeout = 30.seconds) {
    DataRepositoryDeviceFixtures().use { env ->
      val old = "https://old.test/books/42"
      val selected = "https://nas-a.test/books/42"
      val other = "https://nas-b.test/books/42"
      assertEquals(BookId(selected), env.putBook(selected, name = "42").id)
      assertEquals(BookId(other), env.putBook(other, listOf("$other/1.mp3", "$other/2.mp3"), name = "42").id)
      val payload = bookmarkPayload(old, "$old/1.mp3")
      val selection = BackupBookSelection.Only(setOf(old))
      val result = env.contributor.restore(payload, selection, mapOf(old to selected), emptyMap())
      assertEquals(1, result.restored)
      assertTrue(result.warnings.isEmpty())
      val restored = env.bookmarks.all().single()
      assertEquals(BookId(selected), restored.bookId)
      assertEquals(ChapterId("$selected/1.mp3"), restored.chapterId)
      assertEquals(1, env.contributor.restore(payload, selection, mapOf(old to selected), emptyMap()).restored)
      assertEquals(1, env.db.bookmarkDao().all().size)
    }
  }

  @Test
  fun data05_explicitEmptySuccessMappingCannotRestoreAnUnrestoredBooksMarkers() = runTest(timeout = 30.seconds) {
    DataRepositoryDeviceFixtures().use { env ->
      val id = "https://nas.test/unrestored"
      assertEquals(BookId(id), env.putBook(id).id)
      val result = env.contributor.restore(bookmarkPayload(id, "$id/1.mp3"), BackupBookSelection.All, emptyMap(), emptyMap())
      assertEquals(0, result.restored)
      assertTrue(env.db.bookmarkDao().all().isEmpty())
    }
  }

  @Test
  fun data06_aContinuousLibraryCollectorReceivesChapterOnlyUpdates() = runTest(timeout = 30.seconds) {
    DataRepositoryDeviceFixtures().use { env ->
      val content = env.putBook("https://nas.test/duration", durationMs = 42_000L)
      val emissions = Channel<List<Book>>(Channel.UNLIMITED)
      val observer = launch { env.books.flow().collect { emissions.send(it) } }
      try {
        assertEquals(42_000L, withTimeout(5_000L) { emissions.receive() }.single().duration)
        val chapter = assertNotNull(env.chapters.get(content.currentChapter))
        env.chapters.put(chapter.copy(duration = 50_000L))
        assertEquals(50_000L, assertNotNull(env.db.chapterDao().chapter(chapter.id)).duration)
        assertEquals(50_000L, withTimeout(5_000L) { emissions.receive() }.single().duration)
        assertEquals(content, env.contents.get(content.id))
      } finally {
        observer.cancelAndJoin()
        val _ = emissions.close()
      }
    }
  }

  @Test
  fun data07_sharedChapterBookmarksRemainOwnedByTheirBook() = runTest(timeout = 30.seconds) {
    DataRepositoryDeviceFixtures().use { env ->
      val parent = "https://nas.test/A"
      val child = "$parent/B"
      val chapter = "$child/1.mp3"
      val a = env.putBook(parent, listOf(chapter))
      val b = env.putBook(child, listOf(chapter))
      env.bookmarks.addBookmark(bookmark(parent, chapter))
      assertEquals(1, env.bookmarks.bookmarks(a).size)
      assertTrue(env.bookmarks.bookmarks(b).isEmpty(), "DATA-07: querying B exposed A's marker")
    }
  }

  @Test
  fun data07_sharedChapterCannotSuppressAnotherBooksRestoreOrSelectedBackup() = runTest(timeout = 30.seconds) {
    DataRepositoryDeviceFixtures().use { env ->
      val parent = "https://nas.test/A"
      val child = "$parent/B"
      val chapter = "$child/1.mp3"
      assertEquals(BookId(parent), env.putBook(parent, listOf(chapter)).id)
      assertEquals(BookId(child), env.putBook(child, listOf(chapter)).id)
      env.bookmarks.addBookmark(bookmark(parent, chapter))
      val selection = BackupBookSelection.Only(setOf(child))
      assertEquals(1, env.contributor.restore(bookmarkPayload(child, chapter), selection).restored)
      assertEquals(setOf(BookId(parent), BookId(child)), env.db.bookmarkDao().all().map { it.bookId }.toSet())
      assertEquals(2, env.db.bookmarkDao().all().size)
      val saved = env.contributor.save(selection)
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
          "title" to JsonPrimitive("restored"),
          "time" to JsonPrimitive(1_000L),
          "addedAt" to JsonPrimitive(Instant.EPOCH.toString()),
          "setBySleepTimer" to JsonPrimitive(false),
        ),
      ),
    ),
  )

  private class BatchWriteGate(private val delegate: BookContentDao) : BookContentDao by delegate {
    val entered = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    override suspend fun insertAll(contents: List<BookContent>) {
      val _ = entered.complete(Unit)
      release.await()
      delegate.insertAll(contents)
    }
  }
}
