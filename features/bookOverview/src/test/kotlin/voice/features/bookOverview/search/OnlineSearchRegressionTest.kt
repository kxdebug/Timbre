package voice.features.bookOverview.search

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.datastore.core.DataStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import voice.core.common.DispatcherProvider
import voice.core.data.Book
import voice.core.data.BookId
import voice.core.data.ChapterId
import voice.core.data.GridMode
import voice.core.featureflag.MemoryFeatureFlag
import voice.core.online.OnlineBook
import voice.core.online.OnlineChapter
import voice.core.online.OnlineChapterStore
import voice.core.online.OnlinePlaybackCatalog
import voice.core.online.OnlineSearchResult
import voice.core.online.OnlineSourceInfo
import voice.core.online.OnlineSourceService
import voice.core.online.OnlineUri
import voice.core.playback.PlayerController
import voice.core.playback.playstate.PlayStateManager
import voice.features.bookOverview.collections.model.ShelfCollectionsStore
import voice.features.bookOverview.overview.BookOverviewViewModel
import voice.navigation.Destination
import voice.navigation.Navigator
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import voice.core.strings.R as StringsR

/** Exercises the production composables and view-model callback with source/controller doubles. */
@RunWith(AndroidJUnit4::class)
class OnlineSearchRegressionTest {
  @get:Rule
  val compose = createComposeRule()

  private lateinit var fixture: SearchRegressionFixture

  @Before
  fun prepare() {
    fixture = SearchRegressionFixture()
  }

  @After
  fun close() {
    if (::fixture.isInitialized) fixture.close()
  }

  @Test
  fun bsh04RemovingInTheActualDetailsDialogDropsFolderMembership() {
    runBlocking { fixture.collections.importBooks("History", listOf(fixture.bookId)) }
    showDetails()
    removeFromDetails()
    coVerify(exactly = 1) { fixture.service.removeFromShelf(SEARCH_REGRESSION_KEY) }
    assertNull(runBlocking { fixture.collections.state.first() }.bookFolders[fixture.bookId.value])
  }

  @Test
  fun bsh04ReAddingAfterDetailsRemovalKeepsTheBookOnTheMainShelf() {
    runBlocking { fixture.collections.importBooks("History", listOf(fixture.bookId)) }
    showDetails()
    removeFromDetails()
    compose.onNodeWithText(text(StringsR.string.online_shelf_add)).performClick()
    awaitText(text(StringsR.string.online_shelf_remove))
    assertNotNull(fixture.books.value.singleOrNull())
    assertNull(runBlocking { fixture.collections.state.first() }.bookFolders[fixture.bookId.value])
  }

  @Test
  fun bsh05ExactDuplicateSearchIdentitiesRenderOnceWithoutALazyKeyCrash() {
    val result = fixture.result.copy(title = "Duplicate search result")
    fixture.results = listOf(result, result)
    showResults()
    awaitText(result.title)
    compose.onAllNodesWithText(result.title).assertCountEquals(1)
  }

  @Test
  fun bsh05DifferentBookIdsWithCollidingConcatenatedKeysBothRender() {
    val first = fixture.result.copy(bookId = "ab", title = "CollisionSuffix")
    val second = fixture.result.copy(bookId = "a", title = "bCollisionSuffix")
    fixture.results = listOf(first, second)
    showResults()
    awaitText(first.title)
    compose.onAllNodesWithText(first.title).assertCountEquals(1)
    compose.onAllNodesWithText(second.title).assertCountEquals(1)
  }

  @Test
  fun bsh05AnIdentityRepeatedWithNewMetadataStillRendersOneBook() {
    val first = fixture.result.copy(title = "Earlier metadata")
    val second = first.copy(title = "Updated metadata")
    fixture.results = listOf(first, second)
    showResults()
    compose.waitUntil(5_000) {
      compose.onAllNodes(hasText(first.title) or hasText(second.title)).fetchSemanticsNodes().isNotEmpty()
    }
    compose.onAllNodes(hasText(first.title) or hasText(second.title)).assertCountEquals(1)
  }

  @Test
  fun controlDifferentIdentitiesMayShareTheSameDisplayedTitle() {
    fixture.results = listOf(fixture.result.copy(bookId = "a"), fixture.result.copy(bookId = "b"))
    showResults()
    awaitText(fixture.result.title)
    compose.onAllNodesWithText(fixture.result.title).assertCountEquals(2)
  }

  @Test
  fun bsh07DetailsChoiceReachesTheControllerThroughTheRealViewModelCallback() {
    val viewModel = fixture.viewModel()
    showDetails(viewModel::onSearchBookClick)
    compose.onNodeWithText("Second search chapter").performClick()
    awaitPlaybackStep("The selected chapter must reach navigation") { fixture.navigation.isNotEmpty() }
    assertEquals(listOf(Destination.Playback(fixture.bookId)), fixture.navigation.toList())
    assertEquals(
      "c2",
      OnlineUri.parse(
        runBlocking {
          assertNotNull(fixture.catalog.content(fixture.bookId))
        }.currentChapter.value,
      )?.chapterId,
    )
    assertEquals(
      fixture.chapterId("c2"),
      fixture.loadedChapter,
      "BSH-07: the UI and real navigation callback left the loaded controller at c1",
    )
  }

  @Test
  fun bsh07APreviousChapterTickDoesNotEraseTheExplicitDetailsChoice() {
    val clicked = CopyOnWriteArrayList<BookId>()
    showDetails { clicked += it }
    compose.onNodeWithText("Second search chapter").performClick()
    compose.waitUntil(5_000) { clicked.isNotEmpty() }
    assertEquals(listOf(fixture.bookId), clicked.toList())
    fixture.catalog.updatePosition(fixture.bookId, fixture.chapterId("c1"), 12_001)
    val actual = runBlocking { assertNotNull(fixture.catalog.content(fixture.bookId)) }
    assertEquals("c2", OnlineUri.parse(actual.currentChapter.value)?.chapterId)
  }

  @Test
  fun bsh07SelectingTheCurrentChapterStartsAtZeroDespiteItsOldTick() {
    fixture.beforePrepare = {
      fixture.catalog.updatePosition(fixture.bookId, fixture.chapterId("c1"), 60_001)
    }
    val viewModel = fixture.viewModel()
    showDetails(viewModel::onSearchBookClick)
    compose.onNodeWithText("First search chapter").performClick()
    awaitPlaybackStep("The selected chapter must reach navigation") { fixture.navigation.isNotEmpty() }
    assertEquals(fixture.chapterId("c1"), fixture.loadedChapter)
    assertEquals(0L, fixture.loadedPosition)
    assertEquals(0L, runBlocking { assertNotNull(fixture.catalog.content(fixture.bookId)) }.positionInChapter)
    assertNull(fixture.catalog.pendingStartToken(fixture.bookId))
  }

  @Test
  fun bsh07AControllerFailureWithdrawsOnlyItsOwnChoiceAndDoesNotNavigate() {
    fixture.beforePrepare = { throw IllegalStateException("Synthetic preparation failure") }
    val viewModel = fixture.viewModel()
    showDetails(viewModel::onSearchBookClick)
    compose.onNodeWithText("Second search chapter").performClick()
    awaitPlaybackStep("The failed controller attempt must withdraw its token") {
      fixture.prepareAttempts.get() == 1 &&
        !fixture.catalog.hasPendingStart(fixture.bookId)
    }
    assertEquals(emptyList(), fixture.navigation.toList())
    assertEquals(fixture.chapterId("c1"), fixture.loadedChapter)
    fixture.catalog.updatePosition(fixture.bookId, fixture.chapterId("c1"), 12_500)
    assertEquals(12_500L, runBlocking { assertNotNull(fixture.catalog.content(fixture.bookId)) }.positionInChapter)
  }

  @Test
  fun bsh07ANewerClickCancelsTheOlderPreparationWithoutClearingTheNewChoice() {
    val firstStarted = CompletableDeferred<Unit>()
    val firstRelease = CompletableDeferred<Unit>()
    fixture.beforePrepare = { selected ->
      if (selected.content.currentChapter == fixture.chapterId("c2")) {
        val _ = firstStarted.complete(Unit)
        firstRelease.await()
      }
    }
    val viewModel = fixture.viewModel()
    showDetails(viewModel::onSearchBookClick)
    compose.onNodeWithText("Second search chapter").performClick()
    awaitPlaybackStep("The first controller attempt must enter its preparation barrier") { firstStarted.isCompleted }
    compose.onNodeWithText("First search chapter").performClick()
    awaitPlaybackStep("The selected chapter must reach navigation") { fixture.navigation.isNotEmpty() }
    val _ = firstRelease.complete(Unit)
    assertEquals(listOf(Destination.Playback(fixture.bookId)), fixture.navigation.toList())
    assertEquals(fixture.chapterId("c1"), fixture.loadedChapter)
    assertEquals(0L, fixture.loadedPosition)
    assertNull(fixture.catalog.pendingStartToken(fixture.bookId))
  }

  private fun awaitPlaybackStep(
    description: String,
    condition: () -> Boolean,
  ) {
    try {
      compose.waitUntil(5_000, condition)
    } catch (error: androidx.compose.ui.test.ComposeTimeoutException) {
      throw AssertionError("$description; ${fixture.playbackDiagnostics()}", error)
    }
  }

  private fun showDetails(onBookClick: (BookId) -> Unit = {}) {
    compose.setContent {
      MaterialTheme {
        CompositionLocalProvider(LocalOnlineShelfRemoval provides OnlineShelfRemoval(fixture.service, fixture.collections)) {
          OnlineChaptersDialog(fixture.service, fixture.catalog, fixture.result, onDismiss = {}, onBookClick = onBookClick)
        }
      }
    }
    awaitText("Second search chapter")
    awaitText(text(StringsR.string.online_shelf_remove))
  }

  private fun removeFromDetails() {
    compose.onNodeWithText(text(StringsR.string.online_shelf_remove)).performClick()
    awaitText(text(StringsR.string.online_shelf_add))
    assertNull(fixture.books.value.singleOrNull())
  }

  private fun showResults() {
    compose.setContent {
      MaterialTheme {
        OnlineSearchResults(
          "controlled",
          SEARCH_REGRESSION_SOURCE,
          OnlineSearchState(fixture.service, fixture.catalog, true, true, true, false, listOf(OnlineSourceInfo(SEARCH_REGRESSION_SOURCE))),
          Modifier.fillMaxSize(),
        )
      }
    }
  }

  private fun awaitText(value: String) {
    compose.waitUntil(5_000) { compose.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty() }
  }

  private fun text(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)
}

private const val SEARCH_REGRESSION_SOURCE = "jdr:bsh-search-unit"
private const val SEARCH_REGRESSION_KEY = "$SEARCH_REGRESSION_SOURCE::book"

private class SearchRegressionStore<T>(initial: T) : DataStore<T> {
  private val mutex = Mutex()
  private val state = MutableStateFlow(initial)
  val value: T get() = state.value
  override val data: Flow<T> = state
  override suspend fun updateData(transform: suspend (T) -> T): T = mutex.withLock { transform(state.value).also { state.value = it } }
}

private class SearchRegressionFixture : AutoCloseable {
  private val root = createTempDirectory("bookshelf-search-unit-").toFile()
  private val chapters = listOf(OnlineChapter("c1", "First search chapter", 60, 1), OnlineChapter("c2", "Second search chapter", 60, 2))
  val result = OnlineSearchResult(SEARCH_REGRESSION_SOURCE, "book", "Controlled search book", trackCount = 2)
  val bookId = BookId(OnlineUri.buildBookUri(SEARCH_REGRESSION_SOURCE, "book"))
  val books =
    SearchRegressionStore(
      listOf(OnlineBook(SEARCH_REGRESSION_SOURCE, "book", result.title, chapters = chapters, currentChapterId = "c1", positionMs = 12_000)),
    )
  val service = mockk<OnlineSourceService>()
  private val chapterStore = OnlineChapterStore(File(root, "chapters"))
  val catalog = OnlinePlaybackCatalog(service, books, chapterStore)

  @Volatile var results: List<OnlineSearchResult> = emptyList()

  @Volatile var loadedChapter: ChapterId = chapterId("c1")

  @Volatile var loadedPosition: Long = 12_000L
  var beforePrepare: suspend (Book) -> Unit = {}
  val prepareAttempts = AtomicInteger()
  val navigation = CopyOnWriteArrayList<Destination>()
  private val controller = mockk<PlayerController>(relaxed = true)
  private var playbackModel: BookOverviewViewModel? = null
  val collections: ShelfCollectionsStore

  init {
    val actual = ApplicationProvider.getApplicationContext<Application>()
    collections = ShelfCollectionsStore(
      mockk<Application> {
        every { filesDir } returns root
        every { contentResolver } returns actual.contentResolver
      },
    )
    coEvery { service.shelfBook(any()) } coAnswers { books.value.firstOrNull { it.key == firstArg<String>() } }
    coEvery { service.chapters(any(), any()) } returns chapters
    // These sources keep one natural order, so the sort toggle stays hidden.
    coEvery { service.supportsChapterSort(any(), any()) } returns false
    coEvery { service.chapterSortNewestFirst(any(), any()) } returns null
    coEvery { service.search(any(), any()) } coAnswers { results }
    coEvery { service.removeFromShelf(any()) } coAnswers {
      val key = firstArg<String>()
      val _ = books.updateData { current -> current.filterNot { it.key == key } }
    }
    coEvery { service.addToShelf(any()) } coAnswers {
      val selected = firstArg<OnlineBook>()
      val _ = books.updateData { current -> current.filterNot { it.key == selected.key } + selected }
    }
    every { controller.setPosition(any(), any(), any()) } answers { loadedChapter = secondArg() }
    coEvery { controller.playBook(any(), any()) } coAnswers {
      val selected = firstArg<Book>()
      val _ = prepareAttempts.incrementAndGet()
      beforePrepare(selected)
      loadedChapter = selected.content.currentChapter
      loadedPosition = selected.content.positionInChapter
    }
  }

  fun chapterId(chapter: String): ChapterId = ChapterId(OnlineUri.build(SEARCH_REGRESSION_SOURCE, "book", chapter))

  fun viewModel(): BookOverviewViewModel = BookOverviewViewModel(
    webDavLibrary = mockk { every { bookSources() } returns MutableStateFlow(emptyList()) },
    repo = mockk(relaxed = true), cloudDriveLibrary = mockk(relaxed = true), mediaScanner = mockk(relaxed = true),
    playStateManager = PlayStateManager(), playerController = controller, appInfoProvider = mockk(relaxed = true),
    playButtonLongPressHintStore = SearchRegressionStore("test"), currentBookStoreDataStore = SearchRegressionStore(bookId),
    gridModeStore = SearchRegressionStore(GridMode.LIST), discoverPageStore = SearchRegressionStore(true),
    gridCount = mockk(relaxed = true),
    navigator = mockk<Navigator> {
      every { goTo(any()) } answers { navigation += firstArg<Destination>() }
    },
    recentBookSearchDao = mockk(relaxed = true), search = mockk(relaxed = true), deviceHasStoragePermissionBug = mockk(relaxed = true),
    experimentalPlaybackPersistenceFeatureFlag = MemoryFeatureFlag(false), kioskModeFeatureFlag = MemoryFeatureFlag(false),
    updateNotifier = mockk(relaxed = true), announcementNotifier = mockk(relaxed = true), onlineBooksStore = books,
    discoverHintShownStore = SearchRegressionStore(false), onlineChapterStore = chapterStore, onlinePlaybackCatalog = catalog,
    // Compose's paused Robolectric main queue does not drive this separately created VM.
    dispatcherProvider = DispatcherProvider(Dispatchers.Unconfined, Dispatchers.IO, Dispatchers.Unconfined),
  ).also { playbackModel = it }

  fun playbackDiagnostics(): String {
    val scope = playbackScope()
    val jobs = scope?.coroutineContext?.get(kotlinx.coroutines.Job)?.children?.map { it.toString() }?.toList()
    return "attempts=${prepareAttempts.get()}, pending=${catalog.pendingStartToken(
      bookId,
    )}, loaded=$loadedChapter/$loadedPosition, navigation=$navigation, jobs=$jobs"
  }

  private fun playbackScope(): CoroutineScope? = playbackModel?.let { model ->
    model.javaClass.getDeclaredField("scope").apply { isAccessible = true }.get(model) as CoroutineScope
  }

  override fun close() {
    playbackScope()?.cancel()
    val _ = runCatching {
      (catalog.javaClass.getDeclaredField("persistenceScope").apply { isAccessible = true }.get(catalog) as CoroutineScope).cancel()
    }
  }
}
