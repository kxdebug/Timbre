package voice.features.webdav

import app.cash.molecule.RecompositionMode
import app.cash.molecule.launchMolecule
import app.cash.turbine.TurbineTestContext
import app.cash.turbine.test
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import voice.core.common.DispatcherProvider
import voice.core.playback.PlayerController
import voice.core.webdav.WebDavAutoBackupRunner
import voice.core.webdav.WebDavAutoBackupSettings
import voice.core.webdav.WebDavAutoBackupState
import voice.core.webdav.WebDavBackup
import voice.core.webdav.WebDavBackupDeleteResult
import voice.core.webdav.WebDavBackupItem
import voice.core.webdav.WebDavBackupListResult
import voice.core.webdav.WebDavBackupLocation
import voice.core.webdav.WebDavBackupService
import voice.navigation.Navigator
import voice.navigation.Origin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebDavBackupCleanupTest {
  private val location = WebDavBackupLocation(
    serverId = "server-1",
    serverName = "NAS",
    serverBaseUrl = "https://nas.example/",
    folderUrl = "https://nas.example/backups",
  )
  private val items = listOf("one", "two", "three", "four", "five").mapIndexed { index, label ->
    WebDavBackupItem(
      label = label,
      fileName = WebDavBackup.fileName(label),
      lastModified = index.toLong(),
      size = (index + 1L) * 100L,
    )
  }
  private val settings = MutableStateFlow(WebDavAutoBackupSettings())
  private val autoState = MutableStateFlow(WebDavAutoBackupState())
  private val backupService = mockk<WebDavBackupService>()
  private val autoRunner = mockk<WebDavAutoBackupRunner>()
  private val navigator = mockk<Navigator>(relaxed = true)
  private val currentBookStore = TestCurrentBookStore()
  private val playerController = mockk<PlayerController>(relaxed = true)

  init {
    every { backupService.location() } returns MutableStateFlow(location)
    every { autoRunner.settings() } returns settings
    every { autoRunner.state() } returns autoState
    coEvery { autoRunner.currentSettings() } coAnswers { settings.value }
    coEvery { autoRunner.updateSettings(any()) } coAnswers {
      val update = firstArg<(WebDavAutoBackupSettings) -> WebDavAutoBackupSettings>()
      settings.value = update(settings.value)
    }
    coEvery { autoRunner.run(any()) } returns voice.core.webdav.WebDavAutoBackupOutcome.Uploaded
    coEvery { backupService.currentLocation() } returns location
    coEvery { backupService.backups() } returns WebDavBackupListResult.Success(items, location.serverName)
    coEvery { backupService.deleteBackups(any(), any()) } returns WebDavBackupDeleteResult.Failure("unexpected delete")
  }

  @Test
  fun `cleanup loading retry and empty states are distinct`() = runTest {
    val firstRequest = CompletableDeferred<WebDavBackupListResult>()
    val retryRequest = CompletableDeferred<WebDavBackupListResult>()
    var requests = 0
    coEvery { backupService.backups() } coAnswers {
      if (requests++ == 0) firstRequest.await() else retryRequest.await()
    }
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.openBackupCleanup()
      viewModel.retryBackupCleanup()
      viewModel.openBackupCleanup()
      val loading = awaitState { it.cleanup?.loading == true }
      assertFalse(loading.cleanup!!.loadError)
      assertTrue(loading.cleanup.items.isEmpty())
      coVerify(exactly = 1) { val _ = backupService.backups() }

      firstRequest.complete(WebDavBackupListResult.Failure("offline"))
      val failed = awaitState { it.cleanup?.loadError == true }
      assertFalse(failed.cleanup!!.loading)
      assertFalse(failed.cleanup.canDelete)

      viewModel.retryBackupCleanup()
      val retrying = awaitState { it.cleanup?.loading == true }
      assertFalse(retrying.cleanup!!.loadError)
      coVerify(exactly = 2) { val _ = backupService.backups() }

      retryRequest.complete(WebDavBackupListResult.Success(emptyList(), location.serverName))
      val empty = awaitState { it.cleanup != null && !it.cleanup.loading && !it.cleanup.loadError }
      assertTrue(empty.cleanup!!.items.isEmpty())
      assertFalse(empty.cleanup.canDelete)
    }
  }

  @Test
  fun `cleanup selection supports individual all and clear and cancellation never deletes`() = runTest {
    coEvery { backupService.backups() } returns WebDavBackupListResult.Success(items.take(3), location.serverName)
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.openBackupCleanup()
      val loaded = awaitState { state -> state.cleanup?.let { !it.loading && it.items == items.take(3) } == true }
      assertFalse(loaded.cleanup!!.canDelete)

      viewModel.cleanupSelectionChanged(items[0].fileName, true)
      val oneSelected = awaitState { it.cleanup?.selected == setOf(items[0].fileName) }
      assertTrue(oneSelected.cleanup!!.canDelete)

      viewModel.cleanupSelectAll()
      val allSelected = awaitState { it.cleanup?.selected == items.take(3).map { item -> item.fileName }.toSet() }
      assertEquals(3, allSelected.cleanup!!.selected.size)

      viewModel.cleanupClearSelection()
      val cleared = awaitState { it.cleanup?.selected?.isEmpty() == true }
      assertFalse(cleared.cleanup!!.canDelete)

      viewModel.cleanupSelectionChanged(items[1].fileName, true)
      val selected = awaitState { it.cleanup?.selected == setOf(items[1].fileName) }
      viewModel.requestBackupCleanup()
      val confirmation = awaitState { it.cleanup?.pending == setOf(items[1].fileName) }
      assertEquals(selected.cleanup!!.selected, confirmation.cleanup!!.selected)
      viewModel.dismissBackupCleanupConfirmation()
      val cancelled = awaitState { it.cleanup?.pending?.isEmpty() == true }
      assertEquals(setOf(items[1].fileName), cancelled.cleanup!!.selected)
      assertEquals(items.take(3), cancelled.cleanup.items)
    }

    coVerify(exactly = 0) { val _ = backupService.deleteBackups(any(), any()) }
  }

  @Test
  fun `cleanup sends exact individual batch and all-listed delete sets`() = runTest {
    coEvery { backupService.backups() } returns WebDavBackupListResult.Success(items, location.serverName)
    coEvery { backupService.deleteBackups(any(), location) } coAnswers {
      WebDavBackupDeleteResult.Completed(firstArg(), emptySet())
    }
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.openBackupCleanup()
      val _ = awaitState { state -> state.cleanup?.let { !it.loading && it.items == items } == true }

      val firstName = items[0].fileName
      viewModel.cleanupSelectionChanged(firstName, true)
      val _ = awaitState { it.cleanup?.selected == setOf(firstName) }
      viewModel.requestBackupCleanup()
      assertEquals(setOf(firstName), awaitState { it.cleanup?.pending?.isNotEmpty() == true }.cleanup!!.pending)
      viewModel.confirmBackupCleanup()
      val singleDone = awaitState { state -> state.cleanup?.let { it.result is WebDavBackupDeleteResult.Completed && !it.busy } == true }
      assertEquals(items.drop(1), singleDone.cleanup!!.items)
      assertTrue(singleDone.cleanup.selected.isEmpty())
      coVerify(exactly = 1) { val _ = backupService.deleteBackups(setOf(firstName), location) }

      val batch = setOf(items[1].fileName, items[2].fileName)
      viewModel.cleanupSelectionChanged(items[1].fileName, true)
      viewModel.cleanupSelectionChanged(items[2].fileName, true)
      val _ = awaitState { it.cleanup?.selected == batch }
      viewModel.requestBackupCleanup()
      val _ = awaitState { it.cleanup?.pending == batch }
      viewModel.confirmBackupCleanup()
      val batchDone = awaitState { state ->
        state.cleanup?.let { it.items == items.drop(3) && it.result is WebDavBackupDeleteResult.Completed } == true
      }
      assertTrue(batchDone.cleanup!!.selected.isEmpty())
      coVerify(exactly = 1) { val _ = backupService.deleteBackups(batch, location) }

      val selectedOnly = items[3].fileName
      viewModel.cleanupSelectionChanged(selectedOnly, true)
      val _ = awaitState { it.cleanup?.selected == setOf(selectedOnly) }
      viewModel.requestBackupCleanup(all = true)
      val allPending = awaitState { it.cleanup?.pending?.isNotEmpty() == true }
      assertEquals(setOf(items[3].fileName, items[4].fileName), allPending.cleanup!!.pending)
      viewModel.confirmBackupCleanup()
      val allDone = awaitState { state ->
        state.cleanup?.let { it.items.isEmpty() && it.result is WebDavBackupDeleteResult.Completed } == true
      }
      assertTrue(allDone.cleanup!!.selected.isEmpty())
      coVerify(exactly = 1) {
        val _ = backupService.deleteBackups(setOf(items[3].fileName, items[4].fileName), location)
      }
    }
  }

  @Test
  fun `cleanup busy state rejects duplicate delete and cannot be dismissed`() = runTest {
    coEvery { backupService.backups() } returns WebDavBackupListResult.Success(items.take(1), location.serverName)
    val deleteResult = CompletableDeferred<WebDavBackupDeleteResult>()
    coEvery { backupService.deleteBackups(any(), location) } coAnswers { deleteResult.await() }
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.openBackupCleanup()
      val _ = awaitState { state -> state.cleanup?.let { !it.loading && it.items == items.take(1) } == true }
      viewModel.cleanupSelectionChanged(items[0].fileName, true)
      val _ = awaitState { it.cleanup?.canDelete == true }
      viewModel.requestBackupCleanup()
      val _ = awaitState { it.cleanup?.pending?.isNotEmpty() == true }
      viewModel.confirmBackupCleanup()
      val busy = awaitState { it.cleanup?.busy == true }
      assertTrue(busy.cleanup!!.busy)

      viewModel.confirmBackupCleanup()
      viewModel.cleanupSelectionChanged(items[0].fileName, false)
      viewModel.requestBackupCleanup(all = true)
      viewModel.dismissBackupCleanupConfirmation()
      viewModel.dismissBackupCleanup()
      viewModel.openBackupCleanup()
      expectNoEvents()
      coVerify(exactly = 1) { val _ = backupService.deleteBackups(setOf(items[0].fileName), location) }
      coVerify(exactly = 1) { val _ = backupService.backups() }

      deleteResult.complete(WebDavBackupDeleteResult.Completed(setOf(items[0].fileName), emptySet()))
      val done = awaitState { state ->
        state.cleanup?.let { !it.busy && it.result is WebDavBackupDeleteResult.Completed } == true
      }
      assertTrue(done.cleanup!!.items.isEmpty())
    }
  }

  @Test
  fun `partial cleanup failure removes successes and keeps failed selection`() = runTest {
    coEvery { backupService.backups() } returns WebDavBackupListResult.Success(items.take(3), location.serverName)
    val deleted = items[0].fileName
    val failed = items[1].fileName
    coEvery { backupService.deleteBackups(setOf(deleted, failed), location) } returns
      WebDavBackupDeleteResult.Completed(setOf(deleted), setOf(failed))
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.openBackupCleanup()
      val _ = awaitState { state -> state.cleanup?.let { !it.loading && it.items == items.take(3) } == true }
      viewModel.cleanupSelectionChanged(deleted, true)
      viewModel.cleanupSelectionChanged(failed, true)
      val _ = awaitState { it.cleanup?.selected == setOf(deleted, failed) }
      viewModel.requestBackupCleanup()
      val _ = awaitState { it.cleanup?.pending == setOf(deleted, failed) }
      viewModel.confirmBackupCleanup()

      val partial = awaitState { state ->
        state.cleanup?.let { it.result is WebDavBackupDeleteResult.Completed && !it.busy } == true
      }
      val result = assertIs<WebDavBackupDeleteResult.Completed>(partial.cleanup!!.result)
      assertEquals(setOf(deleted), result.deleted)
      assertEquals(setOf(failed), result.failed)
      assertEquals(items.drop(1).take(2), partial.cleanup.items)
      assertEquals(setOf(failed), partial.cleanup.selected)
      assertTrue(partial.cleanup.canDelete)
    }

    coVerify(exactly = 1) { val _ = backupService.deleteBackups(setOf(deleted, failed), location) }
  }

  @Test
  fun `cleanup target change keeps files and requested selection while disabling delete`() = runTest {
    coEvery { backupService.backups() } returns WebDavBackupListResult.Success(items.take(2), location.serverName)
    val selected = items[1].fileName
    coEvery { backupService.deleteBackups(setOf(selected), location) } returns WebDavBackupDeleteResult.TargetChanged
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.openBackupCleanup()
      val _ = awaitState { state -> state.cleanup?.let { !it.loading && it.items == items.take(2) } == true }
      viewModel.cleanupSelectionChanged(selected, true)
      val _ = awaitState { it.cleanup?.selected == setOf(selected) }
      viewModel.requestBackupCleanup()
      val _ = awaitState { it.cleanup?.pending == setOf(selected) }
      viewModel.confirmBackupCleanup()

      val changed = awaitState { it.cleanup?.result == WebDavBackupDeleteResult.TargetChanged }
      assertFalse(changed.cleanup!!.busy)
      assertTrue(changed.cleanup.loadError)
      assertEquals(location, changed.cleanup.location)
      assertEquals(items.take(2), changed.cleanup.items)
      assertEquals(setOf(selected), changed.cleanup.selected)
      assertFalse(changed.cleanup.canDelete)
    }
  }

  @Test
  fun `closing and reopening cleanup discards an older listing response`() = runTest {
    val oldRequest = CompletableDeferred<WebDavBackupListResult>()
    val newRequest = CompletableDeferred<WebDavBackupListResult>()
    var requests = 0
    coEvery { backupService.backups() } coAnswers {
      if (requests++ == 0) oldRequest.await() else newRequest.await()
    }
    val oldItem = items[0].copy(label = "old", fileName = WebDavBackup.fileName("old"))
    val freshItem = items[1].copy(label = "fresh", fileName = WebDavBackup.fileName("fresh"))
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.openBackupCleanup()
      val _ = awaitState { it.cleanup?.loading == true }
      viewModel.dismissBackupCleanup()
      val closed = awaitState { it.cleanup == null }
      assertNull(closed.cleanup)

      viewModel.openBackupCleanup()
      val reopened = awaitState { it.cleanup?.loading == true }
      assertTrue(reopened.cleanup!!.items.isEmpty())
      oldRequest.complete(WebDavBackupListResult.Success(listOf(oldItem), location.serverName))
      testScheduler.runCurrent()
      expectNoEvents()

      newRequest.complete(WebDavBackupListResult.Success(listOf(freshItem), location.serverName))
      val loaded = awaitState { state -> state.cleanup?.let { !it.loading && it.items == listOf(freshItem) } == true }
      assertEquals(listOf(freshItem), loaded.cleanup!!.items)
      coVerify(exactly = 2) { val _ = backupService.backups() }
    }
  }

  private fun viewModel(dispatcher: CoroutineDispatcher): WebDavBackupViewModel = WebDavBackupViewModel(
    backupService = backupService,
    autoRunner = autoRunner,
    playerController = playerController,
    currentBookStore = currentBookStore,
    dispatcherProvider = DispatcherProvider(dispatcher, dispatcher, dispatcher),
    navigator = navigator,
    pendingRestore = PendingRestoreStore(),
    origin = Origin.Default,
  )

  private suspend fun TurbineTestContext<WebDavBackupViewState>.awaitState(
    predicate: (WebDavBackupViewState) -> Boolean,
  ): WebDavBackupViewState {
    var state = awaitItem()
    while (!predicate(state)) state = awaitItem()
    return state
  }
}
