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
import voice.core.data.backup.ShelfBackupBook
import voice.core.playback.PlayerController
import voice.core.webdav.WebDavAutoBackupOutcome
import voice.core.webdav.WebDavAutoBackupRunner
import voice.core.webdav.WebDavAutoBackupSettings
import voice.core.webdav.WebDavAutoBackupState
import voice.core.webdav.WebDavBackup
import voice.core.webdav.WebDavBackupItem
import voice.core.webdav.WebDavBackupListResult
import voice.core.webdav.WebDavBackupLocation
import voice.core.webdav.WebDavBackupReadResult
import voice.core.webdav.WebDavBackupService
import voice.core.webdav.WebDavBackupSnapshot
import voice.core.webdav.WebDavBackupTargetStatus
import voice.navigation.Navigator
import voice.navigation.Origin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WebDavBackupSafetyTest {
  private val settings = MutableStateFlow(WebDavAutoBackupSettings())
  private val autoState = MutableStateFlow(WebDavAutoBackupState())
  private val location = WebDavBackupLocation(
    serverId = "nas",
    serverName = "NAS",
    serverBaseUrl = "https://nas.example",
    folderUrl = "https://nas.example/backups",
  )
  private val otherLocation = location.copy(folderUrl = "https://nas.example/other")
  private val locationFlow = MutableStateFlow<WebDavBackupLocation?>(location)
  private val service = mockk<WebDavBackupService>()
  private val runner = mockk<WebDavAutoBackupRunner>()
  private val navigator = mockk<Navigator>(relaxed = true)
  private val currentBookStore = TestCurrentBookStore()
  private val playerController = mockk<PlayerController>(relaxed = true)
  private val book = ShelfBackupBook(id = "book-1", name = "Book 1")
  private val legacyItem = WebDavBackupItem(
    label = null,
    fileName = WebDavBackup.FILE_NAME,
    lastModified = 1L,
    size = 80L,
  )
  private val snapshot = WebDavBackupSnapshot(
    label = null,
    serverName = "NAS",
    createdAt = "2026-01-01T00:00:00Z",
    device = null,
    automatic = false,
    books = listOf(book),
    hasSettings = true,
    payload = WebDavBackup(createdAt = "2026-01-01T00:00:00Z", books = emptyList()),
    sourceLocation = location,
  )

  init {
    every { service.location() } returns locationFlow
    every { runner.settings() } returns settings
    every { runner.state() } returns autoState
    coEvery { service.targetStatus() } returns WebDavBackupTargetStatus.Ready
    coEvery { service.currentLocation() } coAnswers { locationFlow.value }
    coEvery { service.localBooks() } returns listOf(book)
    coEvery { service.origins(any()) } returns emptyMap()
    coEvery { service.lastLabel() } returns null
    coEvery { service.backups() } returns WebDavBackupListResult.Success(listOf(legacyItem), "NAS")
    coEvery { runner.currentSettings() } coAnswers { settings.value }
    coEvery { runner.updateSettings(any()) } coAnswers {
      val transform = firstArg<(WebDavAutoBackupSettings) -> WebDavAutoBackupSettings>()
      settings.value = transform(settings.value)
    }
    coEvery { runner.takeOver(any(), any()) } returns WebDavAutoBackupOutcome.Failed
  }

  @Test
  fun `manual backup refuses to write when the shelf cannot be read`() = runTest {
    coEvery { service.localBooks() } throws IllegalStateException("shelf unavailable")
    coEvery { service.origins(any()) } returns emptyMap()
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))
    backgroundScope.launchMolecule(RecompositionMode.Immediate) { viewModel.viewState() }.test {
      awaitItem()
      viewModel.backup()
      val opened = awaitState { it.backupDialog?.existingLoaded == true }
      assertTrue(opened.backupDialog?.booksError == true, "an unreadable shelf must be reported")
      assertTrue(opened.backupDialog.books.isEmpty(), "an unreadable shelf must not look like a filled one")

      viewModel.confirmBackup()
      val blocked = awaitState { it.backupDialog?.error == WebDavBackupDialogError.ShelfUnavailable }
      assertTrue(blocked.backupDialog?.booksError == true)
    }
    coVerify(exactly = 0) { val _ = service.backup(any(), any(), any(), any()) }
  }

  @Test
  fun `manual backup does not upload when destination changes after listing`() = runTest {
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))
    backgroundScope.launchMolecule(RecompositionMode.Immediate) { viewModel.viewState() }.test {
      awaitItem()
      viewModel.backup()
      val opened = awaitState { it.backupDialog?.existingLoaded == true }
      assertEquals(location, opened.backupDialog?.location)
      viewModel.backupLabelChanged("manual-snapshot")
      val renamed = awaitState { it.backupDialog?.label == "manual-snapshot" }
      assertEquals("manual-snapshot", renamed.backupDialog?.label)

      locationFlow.value = otherLocation
      viewModel.confirmBackup()
      val changed = awaitState { it.backupState == WebDavBackupUiState.TargetChanged }
      assertEquals(null, changed.backupDialog)
    }
    coVerify(exactly = 0) { val _ = service.backup(any(), any(), any(), any()) }
    coVerify(exactly = 0) { service.rememberLabel(any()) }
  }

  @Test
  fun `restore list response is discarded after destination changes during loading`() = runTest {
    val response = CompletableDeferred<WebDavBackupListResult>()
    coEvery { service.backups() } coAnswers { response.await() }
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) { viewModel.viewState() }.test {
      awaitItem()
      viewModel.restore()
      val loading = awaitState { it.restorePicker == WebDavBackupViewState.RestorePicker.Loading }
      assertEquals(WebDavBackupUiState.Idle, loading.backupState)

      locationFlow.value = otherLocation
      response.complete(WebDavBackupListResult.Success(listOf(legacyItem), "NAS"))
      val changed = awaitState { it.backupState == WebDavBackupUiState.TargetChanged }
      assertEquals(null, changed.restorePicker)
    }
    coVerify(exactly = 0) { val _ = service.readFile(any(), any()) }
  }

  @Test
  fun `restore accepts the exact legacy filename from the loaded list`() = runTest {
    coEvery { service.readFile(legacyItem.fileName, location) } returns WebDavBackupReadResult.Success(snapshot)
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) { viewModel.viewState() }.test {
      awaitItem()
      viewModel.restore()
      val picker = awaitState { it.restorePicker is WebDavBackupViewState.RestorePicker.Loaded }
      assertEquals(listOf(legacyItem), (picker.restorePicker as WebDavBackupViewState.RestorePicker.Loaded).items)

      viewModel.restoreBackup("legacy")
      viewModel.restoreBackup(legacyItem.fileName)
      val preview = awaitState { it.restoreDialog != null }
      assertEquals(snapshot, preview.restoreDialog?.snapshot)
    }
    coVerify(exactly = 1) { val _ = service.readFile(legacyItem.fileName, location) }
  }

  @Test
  fun `restore does not read a selected file after the picker destination changes`() = runTest {
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) { viewModel.viewState() }.test {
      awaitItem()
      viewModel.restore()
      val _ = awaitState { it.restorePicker is WebDavBackupViewState.RestorePicker.Loaded }

      locationFlow.value = otherLocation
      viewModel.restoreBackup(legacyItem.fileName)
      val changed = awaitState { it.backupState == WebDavBackupUiState.TargetChanged }
      assertEquals(null, changed.restoreDialog)
    }
    coVerify(exactly = 0) { val _ = service.readFile(any(), any()) }
  }

  @Test
  fun `restore confirmation is blocked when its source destination changes`() = runTest {
    coEvery { service.readFile(legacyItem.fileName, location) } returns WebDavBackupReadResult.Success(snapshot)
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) { viewModel.viewState() }.test {
      awaitItem()
      viewModel.restore()
      val _ = awaitState { it.restorePicker is WebDavBackupViewState.RestorePicker.Loaded }
      viewModel.restoreBackup(legacyItem.fileName)
      val _ = awaitState { it.restoreDialog != null }

      locationFlow.value = otherLocation
      viewModel.confirmRestore()
      val changed = awaitState { it.backupState == WebDavBackupUiState.TargetChanged }
      assertEquals(null, changed.restoreDialog)
    }
    coVerify(exactly = 0) { val _ = service.restore(any(), any()) }
  }

  @Test
  fun `takeover confirmation is blocked after its listed destination changes`() = runTest {
    val initial = WebDavAutoBackupSettings(
      configured = true,
      label = "current",
      allBooks = false,
      bookIds = setOf(book.id),
    )
    settings.value = initial
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) { viewModel.viewState() }.test {
      awaitItem()
      viewModel.openAutoSettings()
      viewModel.openAutoBackupPicker()
      val _ = awaitState { it.autoBackupsLoaded && !it.autoBackupsLoading }
      viewModel.selectAutoBackup(legacyItem.fileName)
      val confirmation = awaitState { it.autoTakeoverConfirmation }
      assertEquals(initial, confirmation.autoSettings)
      assertEquals(null, confirmation.pendingAutoLabel)

      locationFlow.value = otherLocation
      viewModel.confirmAutoTakeover()
      val rejected = awaitState { it.autoBackupsError && !it.autoTakeoverBusy }
      assertFalse(rejected.autoSettings.enabled)
      assertEquals(initial, rejected.autoSettings)
      assertEquals(false, rejected.autoTakeoverSucceeded)
    }
    coVerify(exactly = 0) { val _ = runner.takeOver(any(), any()) }
    coVerify(exactly = 0) { runner.updateSettings(any()) }
  }

  @Test
  fun `enabling with mixed valid and stale book ids opens settings without saving`() = runTest {
    val initial = WebDavAutoBackupSettings(
      enabled = false,
      configured = true,
      label = "books",
      allBooks = false,
      bookIds = setOf(book.id, "stale-book"),
    )
    settings.value = initial
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) { viewModel.viewState() }.test {
      awaitItem()
      viewModel.autoEnabledChanged(true)
      val rejected = awaitState { it.autoValidationError && !it.booksLoading }
      assertTrue(rejected.autoDialog)
      assertFalse(rejected.autoSettings.enabled)
      assertEquals(initial, rejected.autoSettings)
      assertEquals(listOf(book), rejected.books)
    }
    coVerify(exactly = 1) { val _ = service.localBooks() }
    coVerify(exactly = 0) { runner.updateSettings(any()) }
  }

  private fun viewModel(dispatcher: CoroutineDispatcher): WebDavBackupViewModel = WebDavBackupViewModel(
    backupService = service,
    autoRunner = runner,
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
