package voice.features.webdav

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.molecule.RecompositionMode
import app.cash.molecule.launchMolecule
import app.cash.turbine.TurbineTestContext
import app.cash.turbine.test
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.runner.RunWith
import voice.core.common.DispatcherProvider
import voice.core.webdav.WebDavBackupService
import voice.core.webdav.WebDavLibrary
import voice.core.webdav.WebDavResource
import voice.core.webdav.WebDavServer
import voice.navigation.Navigator
import voice.navigation.Origin
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class WebDavBackupFolderRegressionTest {
  private val server = WebDavServer(SERVER_ID, "NAS", ROOT, "reader", "encrypted")
  private val library = mockk<WebDavLibrary>()
  private val backup = mockk<WebDavBackupService>()
  private val navigator = mockk<Navigator>(relaxed = true)
  private val sub = resource("$ROOT/sub", "sub")
  private val slow = resource("$ROOT/sub/slow-child", "slow-child")

  init {
    every { library.servers() } returns flowOf(listOf(server))
    coEvery { library.server(SERVER_ID) } returns server
    coEvery { library.list(SERVER_ID, ROOT) } returns listOf(sub)
    coEvery { library.list(SERVER_ID, sub.url) } returns listOf(slow)
    coEvery { backup.currentLocation() } returns null
    coEvery { backup.setLocation(any(), any()) } returns Unit
  }

  @Test
  fun ui05_oldFolderSuccessCannotReplaceLaterParentNavigation() = runTest {
    assertParentNavigationWins(fail = false)
  }

  @Test
  fun ui05_oldFolderFailureCannotReplaceLaterParentSuccess() = runTest {
    assertParentNavigationWins(fail = true)
  }

  @Test
  fun ui07_initialLoadingCannotCommitAnUnverifiedDirectory() = runTest {
    val response = CompletableDeferred<List<WebDavResource>>()
    coEvery { library.list(SERVER_ID, ROOT) } coAnswers { response.await() }
    val viewModel = model()
    backgroundScope.launchMolecule(RecompositionMode.Immediate) { viewModel.viewState() }.test {
      val pending = awaitState { it.browsing }
      assertTrue(pending.loading)
      assertEquals(ROOT, pending.path)
      try {
        viewModel.useCurrentFolder()
        testScheduler.runCurrent()

        coVerify(exactly = 0) { backup.setLocation(any(), any()) }
        verify(exactly = 0) { navigator.goBack() }
      } finally {
        response.complete(listOf(sub))
        testScheduler.runCurrent()
        cancelAndIgnoreRemainingEvents()
      }
    }
  }

  @Test
  fun ui07_loadingChildCannotCommitThePreviousDirectory() = runTest {
    val response = CompletableDeferred<List<WebDavResource>>()
    coEvery { library.list(SERVER_ID, sub.url) } coAnswers { response.await() }
    val viewModel = model()
    backgroundScope.launchMolecule(RecompositionMode.Immediate) { viewModel.viewState() }.test {
      val root = awaitState { it.browsing && !it.loading }
      assertEquals(ROOT, root.path)
      viewModel.open(root.entries.single())
      val pending = awaitState { it.loading }
      assertEquals(ROOT, pending.path)
      try {
        viewModel.useCurrentFolder()
        testScheduler.runCurrent()

        coVerify(exactly = 0) { backup.setLocation(any(), any()) }
        verify(exactly = 0) { navigator.goBack() }
      } finally {
        response.complete(listOf(slow))
        testScheduler.runCurrent()
        cancelAndIgnoreRemainingEvents()
      }
    }
  }

  @Test
  fun ui07_failedDirectoryCannotBeCommitted() = runTest {
    coEvery { library.list(SERVER_ID, ROOT) } throws IOException("validation directory unavailable")
    val viewModel = model()
    backgroundScope.launchMolecule(RecompositionMode.Immediate) { viewModel.viewState() }.test {
      val failed = awaitState { it.browsing && !it.loading && it.error != null }
      assertEquals(WebDavBrowseError.Generic, failed.error)
      viewModel.useCurrentFolder()
      testScheduler.runCurrent()

      coVerify(exactly = 0) { backup.setLocation(any(), any()) }
      verify(exactly = 0) { navigator.goBack() }
      cancelAndIgnoreRemainingEvents()
    }
  }

  @Test
  fun ui07_repeatedFolderCommitSavesAndReturnsOnlyOnce() = runTest {
    val response = CompletableDeferred<Unit>()
    var accepted = 0
    coEvery { backup.setLocation(SERVER_ID, ROOT) } coAnswers {
      accepted++
      response.await()
    }
    val viewModel = model()
    backgroundScope.launchMolecule(RecompositionMode.Immediate) { viewModel.viewState() }.test {
      val root = awaitState { it.browsing && !it.loading }
      assertNull(root.error)
      try {
        viewModel.useCurrentFolder()
        viewModel.useCurrentFolder()
        testScheduler.runCurrent()
        val acceptedWhilePending = accepted
        response.complete(Unit)
        testScheduler.runCurrent()

        assertEquals(1, acceptedWhilePending, "The same folder selection was accepted twice while saving")
        coVerify(exactly = 1) { backup.setLocation(SERVER_ID, ROOT) }
        verify(exactly = 1) { navigator.goBack() }
      } finally {
        response.complete(Unit)
        testScheduler.runCurrent()
        cancelAndIgnoreRemainingEvents()
      }
    }
  }

  @Test
  fun control_successfullyLoadedChildCanBeCommitted() = runTest {
    val viewModel = model()
    backgroundScope.launchMolecule(RecompositionMode.Immediate) { viewModel.viewState() }.test {
      val root = awaitState { it.browsing && !it.loading }
      viewModel.open(root.entries.single())
      val child = awaitState { !it.loading && it.path == sub.url }
      assertNull(child.error)
      viewModel.useCurrentFolder()
      testScheduler.runCurrent()

      coVerify(exactly = 1) { backup.setLocation(SERVER_ID, sub.url) }
      verify(exactly = 1) { navigator.goBack() }
      cancelAndIgnoreRemainingEvents()
    }
  }

  private suspend fun TestScope.assertParentNavigationWins(fail: Boolean) {
    val response = CompletableDeferred<List<WebDavResource>>()
    var started = false
    coEvery { library.list(SERVER_ID, slow.url) } coAnswers {
      started = true
      withContext(NonCancellable) { response.await() }
    }
    val viewModel = model()
    val states = backgroundScope.launchMolecule(RecompositionMode.Immediate) { viewModel.viewState() }
    states.test {
      val root = awaitState { it.browsing && !it.loading }
      viewModel.open(root.entries.single())
      val child = awaitState { !it.loading && it.path == sub.url }
      viewModel.open(child.entries.single())
      val _ = awaitState { it.loading }
      testScheduler.runCurrent()
      assertTrue(started, "The controlled child request must be pending before navigating up")
      try {
        viewModel.up()
        val parent = awaitState { !it.loading && it.path == ROOT }
        assertNull(parent.error)
        assertEquals(listOf(sub.url), parent.entries.map { it.url })

        if (fail) {
          response.completeExceptionally(IOException("validation stale folder failed"))
        } else {
          response.complete(listOf(resource("${slow.url}/obsolete", "obsolete")))
        }
        testScheduler.runCurrent()

        val latest = states.value
        assertEquals(ROOT, latest.path, "The old folder response undid the later parent navigation")
        assertNull(latest.error, "The old folder failure replaced a newer successful parent listing")
        assertFalse(latest.loading)
        assertEquals(listOf(sub.url), latest.entries.map { it.url })
      } finally {
        response.complete(emptyList())
        testScheduler.runCurrent()
        cancelAndIgnoreRemainingEvents()
      }
    }
  }

  private fun TestScope.model(): WebDavBackupFolderViewModel {
    val dispatcher = StandardTestDispatcher(testScheduler)
    return WebDavBackupFolderViewModel(
      webDavLibrary = library,
      backupService = backup,
      dispatcherProvider = DispatcherProvider(dispatcher, dispatcher, dispatcher),
      navigator = navigator,
      origin = Origin.Default,
    )
  }

  private fun resource(
    url: String,
    name: String,
  ): WebDavResource = WebDavResource(url, name, true, 0L, 0L)

  private suspend fun TurbineTestContext<WebDavBackupFolderViewState>.awaitState(
    predicate: (WebDavBackupFolderViewState) -> Boolean,
  ): WebDavBackupFolderViewState {
    var state = awaitItem()
    while (!predicate(state)) state = awaitItem()
    return state
  }

  private companion object {
    const val SERVER_ID = "folder-regression"
    const val ROOT = "https://nas.example/dav/base"
  }
}
