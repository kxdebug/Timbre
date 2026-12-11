package voice.features.webdav

import androidx.compose.runtime.mutableStateOf
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.molecule.RecompositionMode
import app.cash.molecule.launchMolecule
import app.cash.turbine.TurbineTestContext
import app.cash.turbine.test
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.runner.RunWith
import voice.core.common.DispatcherProvider
import voice.core.data.Book
import voice.core.data.BookId
import voice.core.data.normalizeRemoteUrl
import voice.core.playback.PlayerController
import voice.core.webdav.WebDavLibrary
import voice.core.webdav.WebDavPlayback
import voice.core.webdav.WebDavResource
import voice.core.webdav.WebDavServer
import voice.navigation.Destination
import voice.navigation.Navigator
import voice.navigation.Origin
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class WebDavBrowseViewModelTest {
  private val path = "https://nas.example/dav/History%20%E4%B8%AD%E6%96%87"
  private val library = mockk<WebDavLibrary> {
    every { bookSources() } returns flowOf(emptyList())
  }
  private val playback = mockk<WebDavPlayback> {
    // mirrors production: legacy chapter id wins, otherwise the folder id
    coEvery { bookIdFor(any(), any()) } answers { BookId(normalizeRemoteUrl(firstArg())) }
  }
  private val player = mockk<PlayerController>(relaxed = true)
  private val navigator = mockk<Navigator>(relaxed = true)

  init {
    every { library.bookSources() } returns flowOf(emptyList())
    coEvery { library.server("nas") } returns WebDavServer("nas", "NAS", path, "user", "secret")
    coEvery { library.list("nas", any()) } returns emptyList()
    coEvery { library.mapFolder(any(), any(), any()) } returns Unit
  }

  @Test
  fun `mapping saves only the directory without relisting or preparing playback`() = runTest {
    val model = model(UnconfinedTestDispatcher(testScheduler))
    backgroundScope.launchMolecule(RecompositionMode.Immediate) { model.viewState() }.test {
      val _ = awaitState { !it.loading }
      model.mapFolder()
      testScheduler.runCurrent()
      coVerifyOrder {
        library.mapFolder("nas", path, "History 中文")
        navigator.setRoot(Destination.BookOverview)
      }
      coVerify(exactly = 1) { val _ = library.list("nas", "$path/") }
      coVerify(exactly = 0) { val _ = playback.prepare(any(), any(), any(), any(), any()) }
      cancelAndIgnoreRemainingEvents()
    }
  }

  @Test
  fun `repeated mapping clicks and path changes are ignored during commit`() = runTest {
    val saved = CompletableDeferred<Unit>()
    coEvery { library.mapFolder(any(), any(), any()) } coAnswers { saved.await() }
    val model = model(UnconfinedTestDispatcher(testScheduler), Origin.Onboarding)
    backgroundScope.launchMolecule(RecompositionMode.Immediate) { model.viewState() }.test {
      val _ = awaitState { !it.loading }
      model.mapFolder()
      assertTrue(awaitState { it.importing }.importing)
      repeat(3) { model.mapFolder() }
      model.up()
      model.load("$path/Other")
      saved.complete(Unit)
      testScheduler.runCurrent()
      assertEquals(path, awaitState { !it.importing }.path)
      coVerify(exactly = 1) { library.mapFolder("nas", path, "History 中文") }
      coVerify(exactly = 1) { val _ = library.list(any(), any()) }
      verify(exactly = 1) { navigator.setRoot(Destination.OnboardingCompletion) }
    }
  }

  @Test
  fun `back during a non cancellable mapping commit suppresses late navigation`() = runTest {
    val saved = CompletableDeferred<Unit>()
    coEvery { library.mapFolder(any(), any(), any()) } coAnswers { withContext(NonCancellable) { saved.await() } }
    val model = model(UnconfinedTestDispatcher(testScheduler))
    backgroundScope.launchMolecule(RecompositionMode.Immediate) { model.viewState() }.test {
      val _ = awaitState { !it.loading }
      model.mapFolder()
      val _ = awaitState { it.importing }
      model.back()
      val _ = awaitState { !it.importing }
      saved.complete(Unit)
      testScheduler.runCurrent()
      expectNoEvents()
      verify(exactly = 1) { navigator.goBack() }
      verify(exactly = 0) { navigator.setRoot(any()) }
    }
  }

  @Test
  fun `disposing browse lifecycle suppresses late mapping navigation`() = runTest {
    val visible = mutableStateOf(true)
    val saved = CompletableDeferred<Unit>()
    coEvery { library.mapFolder(any(), any(), any()) } coAnswers { withContext(NonCancellable) { saved.await() } }
    val model = model(UnconfinedTestDispatcher(testScheduler))
    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      if (visible.value) WebDavBrowseImportLifecycle(model)
      model.viewState()
    }.test {
      val _ = awaitState { !it.loading }
      model.mapFolder()
      val _ = awaitState { it.importing }
      visible.value = false
      testScheduler.runCurrent()
      val _ = awaitState { !it.importing }
      saved.complete(Unit)
      testScheduler.runCurrent()
      expectNoEvents()
      verify(exactly = 0) { navigator.setRoot(any()) }
    }
  }

  @Test
  fun `mapping failure shows error without navigating`() = runTest {
    coEvery { library.mapFolder(any(), any(), any()) } throws IOException("Cannot save mapping")
    val model = model(UnconfinedTestDispatcher(testScheduler))
    backgroundScope.launchMolecule(RecompositionMode.Immediate) { model.viewState() }.test {
      val _ = awaitState { !it.loading }
      model.mapFolder()
      val _ = awaitState { it.error == WebDavBrowseError.Generic && !it.importing }
      verify(exactly = 0) { navigator.setRoot(any()) }
      coVerify(exactly = 1) { val _ = library.list(any(), any()) }
    }
  }

  @Test
  fun `loading cannot map a directory`() = runTest {
    val listing = CompletableDeferred<List<WebDavResource>>()
    coEvery { library.list("nas", "$path/") } coAnswers { listing.await() }
    val model = model(UnconfinedTestDispatcher(testScheduler))
    backgroundScope.launchMolecule(RecompositionMode.Immediate) { model.viewState() }.test {
      assertTrue(awaitItem().loading)
      model.mapFolder()
      coVerify(exactly = 0) { library.mapFolder(any(), any(), any()) }
      listing.complete(emptyList())
      val _ = awaitState { !it.loading }
    }
  }

  @Test
  fun `audio prepares displayed resources and opens paused playback without another listing`() = runTest {
    val audio = WebDavResource("$path/2.mp3", "2.mp3", false, 42L, 123L)
    val resources = listOf(WebDavResource("$path/sub", "sub", true, 0L, 0L), audio)
    coEvery { library.list("nas", "$path/") } returns resources
    val expectedId = BookId(path)
    val book = mockk<Book> { every { id } returns expectedId }
    coEvery { playback.prepare("nas", path, "History 中文", resources, audio.url) } returns book
    val model = model(UnconfinedTestDispatcher(testScheduler))
    backgroundScope.launchMolecule(RecompositionMode.Immediate) { model.viewState() }.test {
      val state = awaitState { !it.loading }
      model.open(state.entries.single { it.url == audio.url })
      testScheduler.runCurrent()
      // the playback screen is opened first and assembles under its loading state
      coVerifyOrder {
        val _ = playback.bookIdFor(any(), any())
        navigator.goTo(Destination.Playback(expectedId))
        val _ = playback.prepare("nas", path, "History 中文", resources, audio.url)
        player.playBook(book, autoPlay = false)
      }
      coVerify(exactly = 1) { val _ = library.list(any(), any()) }
      coVerify(exactly = 0) { library.mapFolder(any(), any(), any()) }
      cancelAndIgnoreRemainingEvents()
    }
  }

  @Test
  fun `back during preparation prevents late playback and navigation`() = runTest {
    val audio = WebDavResource("$path/2.mp3", "2.mp3", false, 42L, 123L)
    coEvery { library.list("nas", "$path/") } returns listOf(audio)
    val prepared = CompletableDeferred<Book>()
    coEvery { playback.prepare(any(), any(), any(), any(), any()) } coAnswers {
      withContext(NonCancellable) { prepared.await() }
    }
    val model = model(UnconfinedTestDispatcher(testScheduler))
    backgroundScope.launchMolecule(RecompositionMode.Immediate) { model.viewState() }.test {
      model.open(awaitState { !it.loading }.entries.single())
      val _ = awaitState { it.importing }
      model.back()
      val _ = awaitState { !it.importing }
      prepared.complete(mockk())
      testScheduler.runCurrent()
      expectNoEvents()
      coVerify(exactly = 0) { player.playBook(any(), any()) }
      // the screen was opened before the folder assembled, so cancelling walks
      // back to the list instead of leaving the user on a loading screen
      verify(exactly = 1) { navigator.goTo(any()) }
      verify(exactly = 1) { navigator.goBack() }
    }
  }

  @Test
  fun `non audio and stale entries cannot prepare playback`() = runTest {
    coEvery { library.list("nas", "$path/") } returns listOf(WebDavResource("$path/notes.txt", "notes.txt", false, 0L, 0L))
    val model = model(UnconfinedTestDispatcher(testScheduler))
    backgroundScope.launchMolecule(RecompositionMode.Immediate) { model.viewState() }.test {
      val state = awaitState { !it.loading }
      model.open(state.entries.single())
      model.open(WebDavBrowseViewState.WebDavEntry("$path/stale.mp3", "stale.mp3", false))
      coVerify(exactly = 0) { val _ = playback.prepare(any(), any(), any(), any(), any()) }
      coVerify(exactly = 0) { player.playBook(any(), any()) }
    }
  }

  @Test
  fun `browse title decodes non ascii folder segments`() {
    assertEquals(
      "https://nas.example/dav/History 中文",
      browseTitle("https://nas.example/dav/History%20%E4%B8%AD%E6%96%87", "NAS"),
    )
    assertEquals("NAS", browseTitle("", "NAS"))
    assertEquals("NAS", browseTitle("   ", "NAS"))
  }

  @Test
  fun `browse title keeps a literal plus instead of decoding it as a space`() {
    assertEquals(
      "https://nas.example/dav/Book+Notes",
      browseTitle("https://nas.example/dav/Book+Notes", "NAS"),
    )
  }

  private fun model(
    dispatcher: CoroutineDispatcher,
    origin: Origin = Origin.Default,
  ) = WebDavBrowseViewModel(
    webDavLibrary = library,
    playback = playback,
    player = player,
    dispatcherProvider = DispatcherProvider(dispatcher, dispatcher, dispatcher),
    navigator = navigator,
    serverId = "nas",
    origin = origin,
  ).apply { start(null) }

  private suspend fun TurbineTestContext<WebDavBrowseViewState>.awaitState(
    predicate: (WebDavBrowseViewState) -> Boolean,
  ): WebDavBrowseViewState {
    var state = awaitItem()
    while (!predicate(state)) state = awaitItem()
    return state
  }
}
