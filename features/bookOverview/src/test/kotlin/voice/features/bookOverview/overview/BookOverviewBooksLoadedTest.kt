package voice.features.bookOverview.overview

import androidx.datastore.core.DataStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.molecule.RecompositionMode
import app.cash.molecule.launchMolecule
import app.cash.turbine.test
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import voice.core.common.AppInfoProvider
import voice.core.common.DispatcherProvider
import voice.core.data.Book
import voice.core.data.GridMode
import voice.core.data.PlaybackPosition
import voice.core.data.repo.BookRepository
import voice.core.data.repo.internals.dao.RecentBookSearchDao
import voice.core.data.store.GridModeStore
import voice.core.featureflag.MemoryFeatureFlag
import voice.core.online.OnlineBook
import voice.core.online.OnlineChapterStore
import voice.core.online.OnlinePlaybackCatalog
import voice.core.playback.PlayerController
import voice.core.playback.playstate.PlayStateManager
import voice.core.scanner.DeviceHasStoragePermissionBug
import voice.core.scanner.MediaScanTrigger
import voice.core.search.BookSearch
import voice.core.ui.GridCount
import voice.core.update.AnnouncementNotifier
import voice.core.update.UpdateNotifier
import voice.navigation.Navigator
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class BookOverviewBooksLoadedTest {

  @Test
  fun `booksLoaded waits for the local shelf and online store initial values`() = runTest {
    val localBooks = MutableSharedFlow<List<Book>>()
    val onlineBooks = MutableSharedFlow<List<OnlineBook>>()
    val viewModel = viewModel(localBooks, onlineBooks)

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.state()
    }.test {
      assertFalse(awaitItem().booksLoaded)
      localBooks.subscriptionCount.first { it > 0 }
      onlineBooks.subscriptionCount.first { it > 0 }

      localBooks.emit(emptyList())
      runCurrent()
      expectNoEvents()

      onlineBooks.emit(emptyList())
      assertTrue(awaitItem().booksLoaded)
    }
  }

  @Test
  fun `booksLoaded waits when online store emits before local shelf`() = runTest {
    val localBooks = MutableSharedFlow<List<Book>>()
    val onlineBooks = MutableSharedFlow<List<OnlineBook>>()
    val viewModel = viewModel(localBooks, onlineBooks)

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.state()
    }.test {
      assertFalse(awaitItem().booksLoaded)
      localBooks.subscriptionCount.first { it > 0 }
      onlineBooks.subscriptionCount.first { it > 0 }

      onlineBooks.emit(emptyList())
      runCurrent()
      expectNoEvents()

      localBooks.emit(emptyList())
      assertTrue(awaitItem().booksLoaded)
    }
  }

  private fun viewModel(
    localBooks: Flow<List<Book>>,
    onlineBooks: Flow<List<OnlineBook>>,
  ): BookOverviewViewModel {
    val testDispatcher = UnconfinedTestDispatcher()
    val dispatcherProvider = DispatcherProvider(testDispatcher, testDispatcher, testDispatcher)
    val onlineChapterStore = OnlineChapterStore(createTempDirectory("book-overview-online-chapters").toFile())

    return BookOverviewViewModel(
      webDavLibrary = mockk { every { bookSources() } returns MutableStateFlow(emptyList()) },
      cloudDriveLibrary = mockk { every { mappings() } returns MutableStateFlow(emptyList()) },
      repo = mockk<BookRepository> {
        every { localFlow() } returns localBooks
        every { positionFlow(any()) } returns MutableStateFlow<PlaybackPosition?>(null)
      },
      mediaScanner = mockk<MediaScanTrigger> {
        every { scannerActive } returns MutableStateFlow(false)
        every { bookScanProgress } returns MutableStateFlow(emptyMap())
        every { bookScanErrors } returns MutableStateFlow(emptyMap())
        every { scan(any()) } just Runs
      },
      playStateManager = PlayStateManager(),
      playerController = mockk<PlayerController>(),
      appInfoProvider = mockk<AppInfoProvider> { every { versionName } returns "test" },
      playButtonLongPressHintStore = BooksLoadedMemoryDataStore("test"),
      currentBookStoreDataStore = BooksLoadedMemoryDataStore(null),
      gridModeStore = BooksLoadedMemoryDataStore(GridMode.FOLLOW_DEVICE),
      discoverPageStore = BooksLoadedMemoryDataStore(true),
      gridCount = mockk<GridCount> {
        every { useGridAsDefault() } returns false
      },
      navigator = mockk<Navigator>(),
      recentBookSearchDao = mockk<RecentBookSearchDao> {
        every { recentBookSearches() } returns MutableStateFlow(emptyList())
      },
      search = mockk<BookSearch> {
        coEvery { search(any()) } returns emptyList()
      },
      deviceHasStoragePermissionBug = mockk<DeviceHasStoragePermissionBug> {
        every { hasBug } returns MutableStateFlow(false)
      },
      experimentalPlaybackPersistenceFeatureFlag = MemoryFeatureFlag(false),
      kioskModeFeatureFlag = MemoryFeatureFlag(false),
      updateNotifier = mockk<UpdateNotifier> {
        every { update } returns MutableStateFlow(null)
      },
      announcementNotifier = mockk<AnnouncementNotifier> {
        every { prompt } returns MutableStateFlow(null)
      },
      onlineBooksStore = FlowDataStore(onlineBooks),
      discoverHintShownStore = BooksLoadedMemoryDataStore(true),
      onlineChapterStore = onlineChapterStore,
      onlinePlaybackCatalog = OnlinePlaybackCatalog(
        mockk(),
        BooksLoadedMemoryDataStore(emptyList<OnlineBook>()),
        onlineChapterStore,
      ),
      dispatcherProvider = dispatcherProvider,
    )
  }
}

private class BooksLoadedMemoryDataStore<T>(initial: T) : DataStore<T> {
  private val state = MutableStateFlow(initial)
  override val data: Flow<T> get() = state

  override suspend fun updateData(transform: suspend (t: T) -> T): T {
    return state.updateAndGet { transform(it) }
  }
}

private class FlowDataStore<T>(override val data: Flow<T>) : DataStore<T> {
  override suspend fun updateData(transform: suspend (t: T) -> T): T = error("Read-only test store")
}
