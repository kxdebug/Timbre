package voice.features.playbackScreen

import app.cash.molecule.RecompositionMode
import app.cash.molecule.launchMolecule
import app.cash.turbine.test
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import voice.core.common.DispatcherProvider
import voice.core.data.Book
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Bookmark
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.PlaybackPosition
import voice.core.data.repo.BookRepository
import voice.core.data.repo.BookmarkRepo
import voice.core.data.sleeptimer.SleepTimerPreference
import voice.core.featureflag.MemoryFeatureFlag
import voice.core.online.OnlinePlaybackCatalog
import voice.core.online.OnlineUri
import voice.core.playback.CurrentBookResolver
import voice.core.playback.LivePlaybackState
import voice.core.playback.PlayerController
import voice.core.playback.playstate.PlayStateManager
import voice.core.sleeptimer.SleepTimer
import voice.core.sleeptimer.SleepTimerState
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class PlayerUiViewModelRegressionTest {
  @Test
  fun `PUI02 buffering with a nonempty live snapshot keeps the pause action available`(): Unit = runTest {
    val fixture = fixture(online = true)
    val states = backgroundScope.launchMolecule(RecompositionMode.Immediate) { fixture.viewModel.viewState() }
    states.test {
      while (awaitItem() == null) { }
      runCurrent()
      cancelAndIgnoreRemainingEvents()
      assertEquals(false, fixture.live.value?.isPlaying, "prerequisite: actual audio is stalled")
      assertEquals(PlayStateManager.PlayState.Playing, fixture.manager.playState, "prerequisite: playback is still requested")
      assertEquals(true, states.value?.playing, "PUI02 the main button must offer pause while requested playback buffers")
    }
  }

  @Test
  fun `PUI02 resolved online buffering shows the waiting ring after its grace period`(): Unit = runTest {
    val fixture = fixture(online = true)
    val states = backgroundScope.launchMolecule(RecompositionMode.Immediate) { fixture.viewModel.viewState() }
    states.test {
      while (awaitItem() == null) { }
      advanceTimeBy(800)
      runCurrent()
      cancelAndIgnoreRemainingEvents()
      assertTrue(fixture.manager.buffering, "prerequisite: buffering remains active")
      assertEquals(true, states.value?.loading, "PUI02 a nonempty stalled live snapshot must not suppress the 700ms waiting ring")
    }
  }

  @Test
  fun `PUI02 a paused online book remains a healthy no loading control`(): Unit = runTest {
    val fixture = fixture(online = true)
    fixture.manager.playState = PlayStateManager.PlayState.Paused
    val states = backgroundScope.launchMolecule(RecompositionMode.Immediate) { fixture.viewModel.viewState() }
    states.test {
      while (awaitItem() == null) { }
      advanceTimeBy(800)
      runCurrent()
      cancelAndIgnoreRemainingEvents()
      assertEquals(false, states.value?.playing)
      assertEquals(false, states.value?.loading)
    }
  }

  @Test
  fun `PUI07 quick bookmark uses the position already shown by the real view model`(): Unit = runTest {
    assertBookmarkSnapshot(experimental = false)
  }

  @Test
  fun `PUI07 experimental live overlay is a healthy bookmark position control`(): Unit = runTest {
    assertBookmarkSnapshot(experimental = true)
  }

  private suspend fun TestScope.assertBookmarkSnapshot(experimental: Boolean) {
    val fixture = fixture(online = false, experimental = experimental)
    val states = backgroundScope.launchMolecule(RecompositionMode.Immediate) { fixture.viewModel.viewState() }
    states.test {
      var initial = awaitItem()
      while (initial?.playedTime != 12.seconds) initial = awaitItem()
      cancelAndIgnoreRemainingEvents()
      assertEquals(10_000L, fixture.book.content.positionInChapter, "prerequisite: the persisted book has not caught up")
      fixture.viewModel.onBookmarkLongClick()
      runCurrent()
      assertEquals(1, fixture.saved.size, "prerequisite: the actual quick bookmark consumer reached the repository")
      assertEquals(
        12_000L,
        fixture.saved.single().time,
        "PUI07 the bookmark snapshot must match the 12 seconds already displayed, independently of the persistence experiment",
      )
    }
  }

  private fun TestScope.fixture(
    online: Boolean,
    experimental: Boolean = false,
  ): Fixture {
    val id = BookId(if (online) OnlineUri.buildBookUri("PUIValidation", "buffer") else "file:///pui-regression/book")
    val chapter = Chapter(
      id = ChapterId(if (online) OnlineUri.build("PUIValidation", "buffer", "one") else "file:///pui-regression/one.wav"),
      name = "One",
      duration = 180_000,
      fileLastModified = Instant.EPOCH,
      fileSize = 0,
      markData = emptyList(),
    )
    val book = Book(
      BookContent(
        id, 1f, false, true, Instant.EPOCH, "PUI", "PUI regression", Instant.EPOCH,
        listOf(
          chapter.id,
        ),
        chapter.id, 10_000, null, 0f, null, null, null, null,
      ),
      listOf(chapter),
    )
    val live = MutableStateFlow<LivePlaybackState?>(LivePlaybackState(id, chapter.id, 12_000, isPlaying = !online, playbackSpeed = 1f))
    val player = mockk<PlayerController>(relaxed = true) {
      every { livePlaybackStateFlow(id) } returns live
      coEvery { livePlaybackState(id) } answers { live.value }
    }
    val repository = mockk<BookRepository> {
      every { flow(id) } returns MutableStateFlow(book)
      every { positionFlow(id) } returns MutableStateFlow<PlaybackPosition?>(PlaybackPosition(chapter.id, 12_000))
      coEvery { get(id) } returns book
    }
    val catalog = mockk<OnlinePlaybackCatalog> {
      every { isOnlineBookId(any()) } returns online
      every { playbackErrors } returns MutableSharedFlow()
      every { durationsVersion } returns MutableStateFlow(0)
      every { settingsVersion } returns MutableStateFlow(0)
      every { resolvingBooks } returns MutableStateFlow(emptySet())
      coEvery { book(id) } returns book
      coEvery { onlineCover(id) } returns null
    }
    val manager = PlayStateManager().apply {
      playState = PlayStateManager.PlayState.Playing
      buffering = online
    }
    val currentBook = MemoryDataStore<BookId?>(id)
    val flag = MemoryFeatureFlag(experimental)
    val resolver = CurrentBookResolver(repository, player, catalog, currentBook, flag)
    val saved = mutableListOf<Bookmark>()
    val bookmarks = mockk<BookmarkRepo> {
      coEvery { addBookmarkAtBookPosition(any(), any(), any()) } answers {
        val snapshot = firstArg<Book>()
        Bookmark(
          id = Bookmark.Id.random(),
          bookId = snapshot.id,
          chapterId = snapshot.content.currentChapter,
          time = snapshot.content.positionInChapter,
          title = secondArg(),
          setBySleepTimer = thirdArg(),
          addedAt = Instant.EPOCH,
        ).also { saved += it }
      }
    }
    val timer = mockk<SleepTimer> {
      every { state } returns MutableStateFlow<SleepTimerState>(SleepTimerState.Disabled)
    }
    val context = backgroundScope.coroutineContext
    val subject = BookPlayViewModel(
      bookRepository = repository,
      currentBookResolver = resolver,
      player = player,
      sleepTimer = timer,
      playStateManager = manager,
      onlinePlaybackCatalog = catalog,
      currentBookStoreId = currentBook,
      navigator = mockk(relaxed = true),
      bookmarkRepository = bookmarks,
      volumeGainFormatter = mockk(),
      batteryOptimization = mockk(),
      dispatcherProvider = DispatcherProvider(context, context, context),
      sleepTimerPreferenceStore = MemoryDataStore(SleepTimerPreference.Default),
      experimentalPlaybackPersistenceFeatureFlag = flag,
      kioskModeFeatureFlag = MemoryFeatureFlag(false),
      bookId = id,
    )
    return Fixture(subject, book, live, manager, saved)
  }

  private data class Fixture(
    val viewModel: BookPlayViewModel,
    val book: Book,
    val live: MutableStateFlow<LivePlaybackState?>,
    val manager: PlayStateManager,
    val saved: List<Bookmark>,
  )
}
