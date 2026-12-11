package voice.app

import android.app.Application
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.folders.ShelfFolderImporter
import voice.core.data.repo.BookContentRepoImpl
import voice.core.data.repo.BookRepository
import voice.core.data.repo.BookRepositoryImpl
import voice.core.data.repo.ChapterRepo
import voice.core.data.repo.ChapterRepoImpl
import voice.core.data.repo.RemoteUrlMigrationImpl
import voice.core.data.repo.internals.AppDb
import voice.core.online.OnlinePlaybackCatalog
import voice.core.playback.session.MediaId
import java.time.Instant
import java.util.concurrent.Executor
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class WebDavStaleWriterRegressionTest {
  @Test
  fun control_existingBookPersistsItsPlaybackPosition() = runTest {
    Fixture().use { fixture ->
      fixture.seed()
      fixture.books.updatePlaybackPosition(BookId(OLD_BOOK), ChapterId(OLD_CHAPTER), 42_000L, persist = true)
      assertEquals(42_000L, fixture.db.bookContentDao().all().single().positionInChapter)
      assertEquals(42_000L, assertNotNull(fixture.contents.get(BookId(OLD_BOOK))).positionInChapter)
    }
  }

  @Test
  fun positionFromOldCacheAfterRoomCommitMustNotRecreateTheOriginalBook() = runTest {
    Fixture().use { fixture ->
      fixture.seed()
      val migration = launch { fixture.migration.migrate(OLD_ROOT, NEW_ROOT) }
      fixture.committed.await()
      try {
        assertEquals(NEW_BOOK, fixture.db.bookContentDao().all().single().id.value)
        assertNotNull(fixture.contents.get(BookId(OLD_BOOK)), "Prerequisite: the old cache is still warm before invalidation")
        fixture.books.updatePlaybackPosition(BookId(OLD_BOOK), ChapterId(OLD_CHAPTER), 42_000L, persist = true)
        assertEquals(
          listOf(NEW_BOOK),
          fixture.db.bookContentDao().all().map {
            it.id.value
          },
          "A stale playback save must never INSERT the old identity",
        )
        assertNull(fixture.contents.get(BookId(OLD_BOOK)), "A zero-row save must not publish the stale cached book")
        assertEquals(12_000L, fixture.db.bookContentDao().all().single().positionInChapter)
      } finally {
        fixture.allowInvalidation.complete(Unit)
        migration.join()
      }
    }
  }

  @Test
  fun control_actualDurationUpdaterHealsAnExistingChapter() = runTest {
    Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
    try {
      Fixture().use { fixture ->
        fixture.seed()
        DurationDriver(fixture.chapters).use { driver ->
          driver.start()
          driver.joinChildren()
          assertEquals(137_200L, assertNotNull(fixture.db.chapterDao().chapter(ChapterId(OLD_CHAPTER))).duration)
          assertEquals(137_200L, assertNotNull(fixture.chapters.get(ChapterId(OLD_CHAPTER))).duration)
        }
      }
    } finally {
      Dispatchers.resetMain()
    }
  }

  @Test
  fun actualDurationUpdaterWithAnOldChapterAfterRoomCommitMustNotRecreateIt() = runTest {
    Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
    try {
      Fixture().use { fixture ->
        fixture.seed()
        val read = SuspendedChapterRead(fixture.chapters)
        DurationDriver(read).use { driver ->
          driver.start()
          read.captured.await()
          val migration = launch { fixture.migration.migrate(OLD_ROOT, NEW_ROOT) }
          fixture.committed.await()
          try {
            assertNull(fixture.db.chapterDao().chapter(ChapterId(OLD_CHAPTER)))
            assertEquals(60_000L, assertNotNull(fixture.db.chapterDao().chapter(ChapterId(NEW_CHAPTER))).duration)
            read.release.complete(Unit)
            driver.joinChildren()
            assertNull(
              fixture.db.chapterDao().chapter(ChapterId(OLD_CHAPTER)),
              "The actual player duration callback must not INSERT its captured old chapter",
            )
            assertNull(fixture.chapters.get(ChapterId(OLD_CHAPTER)), "The old chapter must not be republished to the repository cache")
            assertEquals(60_000L, assertNotNull(fixture.db.chapterDao().chapter(ChapterId(NEW_CHAPTER))).duration)
          } finally {
            read.release.complete(Unit)
            fixture.allowInvalidation.complete(Unit)
            migration.join()
          }
        }
      }
    } finally {
      Dispatchers.resetMain()
    }
  }

  private class SuspendedChapterRead(private val delegate: ChapterRepo) : ChapterRepo by delegate {
    val captured = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    override suspend fun get(id: ChapterId): Chapter? {
      val chapter = delegate.get(id)
      captured.complete(Unit)
      release.await()
      return chapter
    }
  }

  private class DurationDriver(chapters: ChapterRepo) : AutoCloseable {
    private val type = Class.forName("voice.core.playback.player.DurationInconsistenciesUpdater")
    private val online = mockk<OnlinePlaybackCatalog> { every { isOnlineBookId(any()) } returns false }
    private val updater = type.declaredConstructors.single { it.parameterCount == 2 }
      .apply { isAccessible = true }.newInstance(chapters, online)
    private val listener = updater as Player.Listener
    private val scope = type.getDeclaredField("scope").apply { isAccessible = true }.get(updater) as CoroutineScope
    private val player = mockk<Player>(relaxed = true) {
      every { duration } returns 137_200L
      every { currentMediaItem } returns MediaItem.Builder()
        .setMediaId(Json.encodeToString(MediaId.serializer(), MediaId.Chapter(BookId(OLD_BOOK), ChapterId(OLD_CHAPTER))))
        .build()
    }
    init {
      type.getDeclaredMethod("attachTo", Player::class.java).invoke(updater, player)
    }
    fun start() = listener.onPlaybackStateChanged(Player.STATE_READY)
    suspend fun joinChildren() {
      scope.coroutineContext[Job]!!.children.toList().forEach { it.join() }
    }
    override fun close() = scope.cancel()
  }

  private class Fixture : AutoCloseable {
    private val directExecutor = Executor { it.run() }
    val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDb::class.java)
      .allowMainThreadQueries().setQueryExecutor(directExecutor).setTransactionExecutor(directExecutor).build()
    val contents = BookContentRepoImpl(db.bookContentDao())
    val chapters = ChapterRepoImpl(db.chapterDao())
    val books = BookRepositoryImpl(chapters, contents)
    val committed = CompletableDeferred<Unit>()
    val allowInvalidation = CompletableDeferred<Unit>()
    private val gatedBooks = object : BookRepository by books {
      override suspend fun invalidateCaches() {
        committed.complete(Unit)
        allowInvalidation.await()
        books.invalidateCaches()
      }
    }
    val migration = RemoteUrlMigrationImpl(db, gatedBooks, mockk<ShelfFolderImporter>(relaxed = true))
    suspend fun seed() {
      chapters.put(Chapter(ChapterId(OLD_CHAPTER), "Chapter", 60_000L, Instant.EPOCH, 1L, emptyList()))
      contents.put(
        BookContent(
          id = BookId(OLD_BOOK), playbackSpeed = 1F, skipSilence = false, isActive = true,
          lastPlayedAt = Instant.EPOCH, author = null, name = "Migration writer", addedAt = Instant.EPOCH,
          chapters = listOf(ChapterId(OLD_CHAPTER)), currentChapter = ChapterId(OLD_CHAPTER),
          positionInChapter = 12_000L, cover = null, gain = 0F, genre = null, narrator = null, series = null, part = null,
        ),
      )
      assertNotNull(books.get(BookId(OLD_BOOK)))
    }
    override fun close() = db.close()
  }

  private companion object {
    const val OLD_ROOT = "https://old-writer.example.test/dav"
    const val NEW_ROOT = "https://new-writer.example.test/library"
    const val OLD_BOOK = "$OLD_ROOT/book"
    const val NEW_BOOK = "$NEW_ROOT/book"
    const val OLD_CHAPTER = "$OLD_BOOK/01.mp3"
    const val NEW_CHAPTER = "$NEW_BOOK/01.mp3"
  }
}
