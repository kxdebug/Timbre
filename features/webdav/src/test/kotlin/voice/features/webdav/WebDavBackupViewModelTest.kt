package voice.features.webdav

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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import voice.core.common.DispatcherProvider
import voice.core.data.BookId
import voice.core.data.backup.BackupBookBlocker
import voice.core.data.backup.BackupBookOrigin
import voice.core.data.backup.BackupBookSelection
import voice.core.data.backup.ShelfBackupBook
import voice.core.data.backup.ShelfBackupFolderConflict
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
import voice.core.webdav.WebDavBackupResult
import voice.core.webdav.WebDavBackupScope
import voice.core.webdav.WebDavBackupService
import voice.core.webdav.WebDavBackupSnapshot
import voice.core.webdav.WebDavBackupTargetStatus
import voice.core.webdav.WebDavRestoreAnalysis
import voice.core.webdav.WebDavRestoreBookState
import voice.core.webdav.WebDavRestoreResult
import voice.navigation.Destination
import voice.navigation.Navigator
import voice.navigation.Origin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebDavBackupViewModelTest {

  private val settings = MutableStateFlow(WebDavAutoBackupSettings())
  private val autoState = MutableStateFlow(WebDavAutoBackupState())
  private val location = WebDavBackupLocation(
    serverId = "nas",
    serverName = "NAS",
    serverBaseUrl = "https://nas.example",
    folderUrl = "https://nas.example/backups",
  )
  private val locationFlow = MutableStateFlow<WebDavBackupLocation?>(location)
  private val backupService = mockk<WebDavBackupService> {
    // No folder conflict unless a test says so.
    coEvery { restoreConflicts(any(), any()) } returns emptyList()
  }
  private val autoRunner = mockk<WebDavAutoBackupRunner>()
  private val navigator = mockk<Navigator>(relaxed = true)
  private val currentBookStore = TestCurrentBookStore()
  private val playerController = mockk<PlayerController>(relaxed = true)
  private val book = ShelfBackupBook(id = "book-1", name = "Book 1")
  private val snapshot = WebDavBackupSnapshot(
    label = "nightly",
    serverName = "NAS",
    createdAt = "2026-01-01T00:00:00Z",
    device = "Phone",
    automatic = false,
    books = listOf(book),
    hasSettings = true,
    payload = WebDavBackup(createdAt = "2026-01-01T00:00:00Z", books = emptyList()),
    sourceLocation = location,
  )
  private val nightlyItem = WebDavBackupItem(
    label = "nightly",
    fileName = WebDavBackup.fileName("nightly"),
    lastModified = 1L,
    size = 100L,
  )
  private val unnamedItem = WebDavBackupItem(
    label = null,
    fileName = WebDavBackup.FILE_NAME,
    lastModified = 0L,
    size = 80L,
  )

  init {
    every { backupService.location() } returns locationFlow
    every { autoRunner.settings() } returns settings
    every { autoRunner.state() } returns autoState
    coEvery { backupService.targetStatus() } returns WebDavBackupTargetStatus.Ready
    coEvery { backupService.currentLocation() } returns location
    coEvery { backupService.localBooks() } returns listOf(book)
    coEvery { backupService.origins(any()) } returns emptyMap()
    coEvery { backupService.lastLabel() } returns null
    coEvery { backupService.backups() } returns WebDavBackupListResult.Success(listOf(nightlyItem), "NAS")
    coEvery { autoRunner.currentSettings() } coAnswers { settings.value }
    coEvery { autoRunner.updateSettings(any()) } coAnswers {
      val update = firstArg<(WebDavAutoBackupSettings) -> WebDavAutoBackupSettings>()
      settings.value = update(settings.value)
    }
    coEvery { autoRunner.takeOver(any(), location) } coAnswers {
      val fileName = firstArg<String>()
      val outcome = WebDavAutoBackupOutcome.Uploaded
      if (outcome == WebDavAutoBackupOutcome.Uploaded) persistTakeoverSettings(fileName)
      outcome
    }
  }

  @Test
  fun `automatic filename changes preserve unrelated preferences`() = runTest {
    val initial = WebDavAutoBackupSettings(
      enabled = true,
      configured = true,
      label = "daily",
      allBooks = false,
      bookIds = setOf(book.id),
      includeSettings = true,
    )
    settings.value = initial
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      assertEquals(initial, awaitState { it.autoSettings == initial }.autoSettings)

      viewModel.autoLabelChanged("nightly")
      val renamed = awaitState { it.autoLabel == "nightly" }
      assertEquals("nightly", renamed.autoLabel)
      assertEquals(initial.copy(label = "nightly"), renamed.autoSettings)
      assertTrue(renamed.autoSettings.enabled)
      assertEquals(setOf(book.id), renamed.autoSettings.bookIds)
    }
  }

  @Test
  fun `rapid automatic filename input stays raw while older settings are persisted`() = runTest {
    settings.value = WebDavAutoBackupSettings(label = "saved", configured = true)
    val writes = delayAutoSettingsWrites()
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))
    val label = "ADB-Auto-20261202-0910 中文 备份 "
    val edits = label.indices.map { label.take(it + 1) }

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      val _ = awaitState { it.autoLabel == "saved" }

      edits.forEach(viewModel::autoLabelChanged)
      testScheduler.runCurrent()
      val typed = expectMostRecentItem()
      assertEquals(label, typed.autoLabel)
      assertEquals("saved", typed.autoSettings.label)

      var previousLabel: String? = "saved"
      edits.forEach { edit ->
        writes.receive().complete(Unit)
        testScheduler.runCurrent()
        val persistedLabel = WebDavBackup.normalizedLabel(edit)
        if (persistedLabel != previousLabel) {
          val persisted = awaitState { it.autoSettings.label == persistedLabel }
          assertEquals(label, persisted.autoLabel)
        } else {
          expectNoEvents()
        }
        previousLabel = persistedLabel
      }
      assertEquals(label.trimEnd(), settings.value.label)

      viewModel.autoLabelChanged("")
      val cleared = awaitState { it.autoLabel.isEmpty() }
      assertEquals(label.trimEnd(), cleared.autoSettings.label)
      writes.receive().complete(Unit)
      val savedClear = awaitState { it.autoSettings.label == null }
      assertEquals("", savedClear.autoLabel)
      assertTrue(writes.tryReceive().isFailure)
    }
  }

  @Test
  fun `automatic filename draft survives reopening and persists for a new view model`() = runTest {
    settings.value = WebDavAutoBackupSettings(label = "saved", configured = true)
    val writes = delayAutoSettingsWrites()
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))
    val label = "中文 夜间备份 "

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.openAutoSettings()
      val _ = awaitState { it.autoDialog && !it.booksLoading && it.books == listOf(book) }
      viewModel.autoLabelChanged(label)
      val _ = awaitState { it.autoLabel == label }
      val pendingWrite = writes.receive()

      viewModel.dismissAutoSettings()
      val _ = awaitState { !it.autoDialog }
      viewModel.openAutoSettings()
      val reopened = awaitState { it.autoDialog && !it.booksLoading && it.books == listOf(book) }
      assertEquals(label, reopened.autoLabel)
      assertEquals("saved", reopened.autoSettings.label)

      pendingWrite.complete(Unit)
      val persisted = awaitState { it.autoSettings.label == label.trimEnd() }
      assertEquals(label, persisted.autoLabel)
    }

    val recreatedViewModel = viewModel(UnconfinedTestDispatcher(testScheduler))
    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      recreatedViewModel.viewState()
    }.test {
      val restored = awaitState { it.autoLabel == label.trimEnd() }
      assertEquals(label.trimEnd(), restored.autoSettings.label)
    }
  }

  @Test
  fun `enabling automatic backup waits for the latest filename and preference writes`() = runTest {
    val writes = delayAutoSettingsWrites()
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))
    val label = "自动 备份 "

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.autoLabelChanged(label)
      viewModel.autoBooksChanged(allBooks = false, bookIds = setOf(book.id))
      viewModel.autoEnabledChanged(true)
      val _ = awaitState { it.autoLabel == label }

      writes.receive().complete(Unit)
      val named = awaitState { it.autoSettings.label == label.trimEnd() }
      assertEquals(label, named.autoLabel)
      assertFalse(named.autoSettings.enabled)

      writes.receive().complete(Unit)
      val booksSelected = awaitState { !it.autoSettings.allBooks && it.autoSettings.bookIds == setOf(book.id) }
      assertFalse(booksSelected.autoSettings.enabled)

      writes.receive().complete(Unit)
      val enabled = awaitState { it.autoSettings.enabled }
      assertEquals(label, enabled.autoLabel)
      assertEquals(label.trimEnd(), enabled.autoSettings.label)
      assertTrue(enabled.autoSettings.configured)
      assertEquals(setOf(book.id), enabled.autoSettings.bookIds)
    }
  }

  @Test
  fun `explicitly clearing the filename keeps the unnamed backup on first enable`() = runTest {
    val writes = delayAutoSettingsWrites()
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.autoLabelChanged("")
      viewModel.autoEnabledChanged(true)
      writes.receive().complete(Unit)
      writes.receive().complete(Unit)

      val enabled = awaitState { it.autoSettings.enabled }
      assertEquals("", enabled.autoLabel)
      assertEquals(null, enabled.autoSettings.label)
      assertTrue(enabled.autoSettings.configured)
    }
  }

  @Test
  fun `taking over a backup replaces the draft after older writes and ignores busy input`() = runTest {
    settings.value = WebDavAutoBackupSettings(label = "original", configured = true)
    val writes = delayAutoSettingsWrites()
    coEvery { backupService.backups() } returns WebDavBackupListResult.Success(listOf(nightlyItem, unnamedItem), "NAS")
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))
    val uploadedLabels = mutableListOf<String?>()
    val firstTakeoverStarted = CompletableDeferred<Unit>()
    val firstTakeoverOutcome = CompletableDeferred<WebDavAutoBackupOutcome>()
    val secondTakeoverOutcome = CompletableDeferred<WebDavAutoBackupOutcome>()
    coEvery { autoRunner.takeOver(any(), location) } coAnswers {
      val invocation = uploadedLabels.size + 1
      uploadedLabels += settings.value.label
      if (invocation == 1) firstTakeoverStarted.complete(Unit)
      val fileName = firstArg<String>()
      val outcome = if (invocation == 1) firstTakeoverOutcome.await() else secondTakeoverOutcome.await()
      if (outcome == WebDavAutoBackupOutcome.Uploaded) persistTakeoverSettings(fileName)
      outcome
    }

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.openAutoSettings()
      viewModel.openAutoBackupPicker()
      val _ = awaitState { it.autoBackupsLoaded }
      viewModel.autoLabelChanged("未保存 draft ")
      val _ = awaitState { it.autoLabel == "未保存 draft " }
      val draftWrite = writes.receive()

      viewModel.selectAutoBackup(nightlyItem.fileName)
      val selected = awaitState { it.autoTakeoverConfirmation }
      assertEquals("未保存 draft ", selected.autoLabel)
      viewModel.dismissAutoTakeoverConfirmation()
      val cancelled = awaitState { !it.autoTakeoverConfirmation && it.pendingAutoLabel == null }
      assertEquals("未保存 draft ", cancelled.autoLabel)

      viewModel.selectAutoBackup(nightlyItem.fileName)
      val _ = awaitState { it.autoTakeoverConfirmation }
      viewModel.confirmAutoTakeover()
      val _ = awaitState { it.autoTakeoverBusy }
      viewModel.autoLabelChanged("stale keyboard event")
      draftWrite.complete(Unit)
      val olderWrite = awaitState { it.autoSettings.label == "未保存 draft" }
      assertEquals("未保存 draft ", olderWrite.autoLabel)
      firstTakeoverStarted.await()
      assertEquals(listOf<String?>("未保存 draft"), uploadedLabels)
      assertTrue(olderWrite.autoTakeoverBusy)
      firstTakeoverOutcome.complete(WebDavAutoBackupOutcome.Uploaded)

      val takenOver = awaitState { it.autoTakeoverSucceeded == true && !it.autoTakeoverBusy }
      assertEquals("nightly", takenOver.autoLabel)
      assertEquals("nightly", takenOver.autoSettings.label)
      assertTrue(writes.tryReceive().isFailure)

      viewModel.dismissAutoSettings()
      val _ = awaitState { !it.autoDialog }
      viewModel.openAutoSettings()
      val reopened = awaitState { it.autoDialog && !it.booksLoading && it.books == listOf(book) }
      assertEquals("nightly", reopened.autoLabel)
      viewModel.openAutoBackupPicker()
      val _ = awaitState { it.autoBackupsLoaded }

      viewModel.selectAutoBackup(unnamedItem.fileName)
      val _ = awaitState { it.autoTakeoverConfirmation }
      viewModel.confirmAutoTakeover()
      val _ = awaitState { it.autoTakeoverBusy }
      secondTakeoverOutcome.complete(WebDavAutoBackupOutcome.Uploaded)
      val unnamed = awaitState { it.autoTakeoverSucceeded == true && !it.autoTakeoverBusy }
      assertEquals("", unnamed.autoLabel)
      assertEquals(null, unnamed.autoSettings.label)
    }

    assertEquals(listOf<String?>("未保存 draft", "nightly"), uploadedLabels)
  }

  @Test
  fun `opening automatic settings loads local books without requesting remote files`() = runTest {
    coEvery { backupService.backups() } throws IllegalStateException("remote access must be explicit")
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.openAutoSettings()

      val opened = awaitState { it.autoDialog && !it.booksLoading && it.books == listOf(book) }
      assertFalse(opened.autoFilePicker)
      assertFalse(opened.booksError)
      assertFalse(opened.autoBackupsLoading)
      assertFalse(opened.autoBackupsLoaded)
      assertFalse(opened.autoBackupsError)
      assertFalse(opened.autoValidationError)
    }

    coVerify(exactly = 1) { val _ = backupService.localBooks() }
    coVerify(exactly = 0) { val _ = backupService.backups() }
    coVerify(exactly = 0) { val _ = autoRunner.takeOver(any(), location) }
  }

  @Test
  fun `remote file listing failure does not block local automatic settings`() = runTest {
    val initial = WebDavAutoBackupSettings(label = "daily", configured = true)
    settings.value = initial
    coEvery { backupService.backups() } returns WebDavBackupListResult.Failure("offline")
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.openAutoSettings()
      viewModel.openAutoBackupPicker()
      val failed = awaitState { it.autoBackupsError && !it.autoBackupsLoading }
      assertTrue(failed.autoFilePicker)
      assertFalse(failed.booksError)
      assertFalse(failed.autoValidationError)

      viewModel.dismissAutoBackupPicker()
      val _ = awaitState { !it.autoFilePicker }
      viewModel.autoBooksChanged(allBooks = false, bookIds = setOf(book.id))
      viewModel.autoLabelChanged("offline settings")
      viewModel.autoEnabledChanged(true)

      val saved = awaitState { it.autoSettings.enabled && it.autoSettings.label == "offline settings" }
      assertEquals(
        initial.copy(
          enabled = true,
          label = "offline settings",
          allBooks = false,
          bookIds = setOf(book.id),
        ),
        saved.autoSettings,
      )
      assertTrue(saved.autoDialog)
      assertFalse(saved.autoFilePicker)
      assertFalse(saved.autoValidationError)
    }

    coVerify(exactly = 1) { val _ = backupService.backups() }
    coVerify(exactly = 0) { val _ = autoRunner.takeOver(any(), location) }
  }

  @Test
  fun `local books errors and retry are independent of remote listing errors`() = runTest {
    val retriedBooks = CompletableDeferred<List<ShelfBackupBook>>()
    var bookLoads = 0
    coEvery { backupService.localBooks() } coAnswers {
      coEvery { backupService.origins(any()) } returns emptyMap()
      if (bookLoads++ == 0) throw IllegalStateException("local book store unavailable")
      retriedBooks.await()
    }
    coEvery { backupService.backups() } returns WebDavBackupListResult.Failure("offline")
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.retryAutoBooks()
      coVerify(exactly = 0) { val _ = backupService.localBooks() }
      viewModel.openAutoSettings()
      val failedBooks = awaitState { it.booksError && !it.booksLoading }
      assertTrue(failedBooks.autoDialog)
      assertFalse(failedBooks.autoBackupsError)
      assertFalse(failedBooks.autoValidationError)

      viewModel.openAutoBackupPicker()
      val _ = awaitState { it.autoBackupsError && !it.autoBackupsLoading }
      viewModel.retryAutoBooks()
      viewModel.retryAutoBooks()
      val loading = awaitState { it.booksLoading && !it.booksError }
      assertTrue(loading.autoBackupsError)
      coVerify(exactly = 2) { val _ = backupService.localBooks() }

      retriedBooks.complete(listOf(book))
      val recovered = awaitState { !it.booksLoading && it.books == listOf(book) }
      assertFalse(recovered.booksError)
      assertTrue(recovered.autoBackupsError)
      assertFalse(recovered.autoValidationError)
    }
  }

  @Test
  fun `automatic file list retry requires an open picker and prevents duplicate requests`() = runTest {
    val first = CompletableDeferred<WebDavBackupListResult>()
    val retry = CompletableDeferred<WebDavBackupListResult>()
    var requests = 0
    coEvery { backupService.backups() } coAnswers {
      if (requests++ == 0) first.await() else retry.await()
    }
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.openAutoBackupPicker()
      viewModel.retryAutoBackupList()
      viewModel.openAutoSettings()
      viewModel.retryAutoBackupList()
      coVerify(exactly = 0) { val _ = backupService.backups() }

      viewModel.openAutoBackupPicker()
      viewModel.openAutoBackupPicker()
      viewModel.retryAutoBackupList()
      viewModel.retryAutoBackupList()
      val _ = awaitState { it.autoFilePicker && it.autoBackupsLoading }
      coVerify(exactly = 1) { val _ = backupService.backups() }

      first.complete(WebDavBackupListResult.Failure("offline"))
      val _ = awaitState { it.autoBackupsError && !it.autoBackupsLoading }
      viewModel.retryAutoBackupList()
      viewModel.retryAutoBackupList()
      val reloading = awaitState { it.autoBackupsLoading && !it.autoBackupsError }
      assertFalse(reloading.autoBackupsLoaded)
      coVerify(exactly = 2) { val _ = backupService.backups() }

      retry.complete(WebDavBackupListResult.Success(listOf(nightlyItem), "NAS"))
      val loaded = awaitState { it.autoBackupsLoaded && !it.autoBackupsLoading }
      assertEquals(listOf(nightlyItem), loaded.autoBackups)
      assertFalse(loaded.autoBackupsError)
    }
  }

  @Test
  fun `closing and reopening the automatic file picker ignores its old response`() = runTest {
    val oldRequest = CompletableDeferred<WebDavBackupListResult>()
    val newRequest = CompletableDeferred<WebDavBackupListResult>()
    var requests = 0
    coEvery { backupService.backups() } coAnswers {
      if (requests++ == 0) oldRequest.await() else newRequest.await()
    }
    val freshItem = nightlyItem.copy(label = "fresh", fileName = WebDavBackup.fileName("fresh"))
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.openAutoSettings()
      viewModel.openAutoBackupPicker()
      val _ = awaitState { it.autoBackupsLoading }
      viewModel.dismissAutoBackupPicker()
      val closed = awaitState { !it.autoFilePicker && !it.autoBackupsLoading }
      assertTrue(closed.autoDialog)
      assertEquals(WebDavAutoBackupSettings(), closed.autoSettings)

      viewModel.openAutoBackupPicker()
      val _ = awaitState { it.autoFilePicker && it.autoBackupsLoading }
      oldRequest.complete(WebDavBackupListResult.Success(listOf(nightlyItem), "NAS"))
      testScheduler.runCurrent()
      viewModel.autoLabelChanged("still editing")
      val stillLoading = awaitState { it.autoSettings.label == "still editing" }
      assertTrue(stillLoading.autoBackupsLoading)
      assertTrue(stillLoading.autoBackups.isEmpty())
      assertFalse(stillLoading.autoBackupsLoaded)
      assertFalse(stillLoading.autoBackupsError)

      newRequest.complete(WebDavBackupListResult.Success(listOf(freshItem), "NAS"))
      val loaded = awaitState { it.autoBackupsLoaded && !it.autoBackupsLoading }
      assertEquals(listOf(freshItem), loaded.autoBackups)
    }

    coVerify(exactly = 2) { val _ = backupService.backups() }
  }

  @Test
  fun `closing automatic settings closes the picker and ignores a late listing failure`() = runTest {
    val response = CompletableDeferred<WebDavBackupListResult>()
    coEvery { backupService.backups() } coAnswers { response.await() }
    val initial = WebDavAutoBackupSettings(label = "daily", configured = true)
    settings.value = initial
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.openAutoSettings()
      viewModel.openAutoBackupPicker()
      val _ = awaitState { it.autoBackupsLoading }
      viewModel.dismissAutoSettings()
      val closed = awaitState { !it.autoDialog && !it.autoFilePicker && !it.autoBackupsLoading }
      assertEquals(initial, closed.autoSettings)

      response.complete(WebDavBackupListResult.Failure("late failure"))
      testScheduler.runCurrent()
      viewModel.autoLabelChanged("closed draft")
      val settled = awaitState { it.autoSettings.label == "closed draft" }
      assertFalse(settled.autoDialog)
      assertFalse(settled.autoFilePicker)
      assertFalse(settled.autoBackupsLoading)
      assertFalse(settled.autoBackupsError)
      assertFalse(settled.autoBackupsLoaded)
      assertEquals(initial.copy(label = "closed draft"), settled.autoSettings)
    }
  }

  @Test
  fun `closing automatic settings invalidates an older local books load`() = runTest {
    val oldBooks = CompletableDeferred<List<ShelfBackupBook>>()
    val newBooks = CompletableDeferred<List<ShelfBackupBook>>()
    var requests = 0
    coEvery { backupService.localBooks() } coAnswers {
      coEvery { backupService.origins(any()) } returns emptyMap()
      if (requests++ == 0) oldBooks.await() else newBooks.await()
    }
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.openAutoSettings()
      val _ = awaitState { it.booksLoading }
      viewModel.dismissAutoSettings()
      val _ = awaitState { !it.autoDialog && !it.booksLoading }
      viewModel.openAutoSettings()
      val _ = awaitState { it.autoDialog && it.booksLoading }

      oldBooks.complete(listOf(book.copy(id = "old", name = "Old book")))
      testScheduler.runCurrent()
      viewModel.autoLabelChanged("books loading")
      val stillLoading = awaitState { it.autoSettings.label == "books loading" }
      assertTrue(stillLoading.booksLoading)
      assertTrue(stillLoading.books.isEmpty())
      assertFalse(stillLoading.booksError)

      newBooks.complete(listOf(book))
      val loaded = awaitState { it.books == listOf(book) && !it.booksLoading }
      assertFalse(loaded.booksError)
    }

    coVerify(exactly = 2) { val _ = backupService.localBooks() }
    coVerify(exactly = 0) { val _ = backupService.backups() }
  }

  @Test
  fun `legacy settings-only configuration cannot enable automatic backup`() = runTest {
    val initial = WebDavAutoBackupSettings(
      enabled = false,
      configured = false,
      label = "settings",
      allBooks = false,
      bookIds = emptySet(),
      includeSettings = true,
    )
    settings.value = initial
    coEvery { backupService.localBooks() } throws IllegalStateException("book store unavailable")
    coEvery { backupService.origins(any()) } returns emptyMap()
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      val initialState = awaitItem()
      assertFalse(initialState.autoSettings.enabled)
      assertTrue(initial.scope.isEmpty)

      viewModel.autoEnabledChanged(true)
      val rejected = awaitState { it.autoValidationError && !it.booksLoading }
      assertFalse(rejected.autoSettings.enabled)
      assertEquals(initial, rejected.autoSettings)
    }

    coVerify(exactly = 1) { val _ = backupService.localBooks() }
    coVerify(exactly = 0) { autoRunner.updateSettings(any()) }
  }

  @Test
  fun `legacy enabled settings-only configuration can be disabled`() = runTest {
    val initial = WebDavAutoBackupSettings(
      enabled = true,
      configured = true,
      label = "settings",
      allBooks = false,
      bookIds = emptySet(),
      includeSettings = true,
    )
    settings.value = initial
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.autoEnabledChanged(false)
      val disabled = awaitState { !it.autoSettings.enabled }
      assertEquals(initial.copy(enabled = false), disabled.autoSettings)
      assertTrue(disabled.autoSettings.includeSettings)
    }

    coVerify(exactly = 1) { autoRunner.updateSettings(any()) }
    coVerify(exactly = 0) { val _ = backupService.localBooks() }
  }

  @Test
  fun `manual backup list failure blocks the upload`() = runTest {
    coEvery { backupService.backups() } returns WebDavBackupListResult.Failure("offline")
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.backup()

      val failedList = awaitState { it.backupDialog?.existingError == true }
      assertFalse(checkNotNull(failedList.backupDialog).existingLoaded)

      viewModel.confirmBackup()

      val rejected = awaitState { it.backupDialog?.error == WebDavBackupDialogError.ExistingListUnavailable }
      assertEquals(WebDavBackupDialogError.ExistingListUnavailable, rejected.backupDialog?.error)
    }

    coVerify(exactly = 0) { val _ = backupService.backup(any(), any(), location, any()) }
  }

  @Test
  fun `manual backup rejects an empty book selection`() = runTest {
    coEvery { backupService.backups() } returns WebDavBackupListResult.Success(emptyList(), "NAS")
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.backup()
      val _ = awaitState { it.backupDialog?.existingLoaded == true }

      viewModel.backupClearBooks()
      val cleared = awaitState {
        it.backupDialog?.let { dialog -> !dialog.allBooks && dialog.selectedBookIds.isEmpty() } == true
      }
      assertEquals(null, cleared.backupDialog?.error)

      viewModel.confirmBackup()
      val rejected = awaitState { it.backupDialog?.error == WebDavBackupDialogError.NothingSelected }
      assertEquals(WebDavBackupDialogError.NothingSelected, rejected.backupDialog?.error)
      assertEquals(WebDavBackupUiState.Idle, rejected.backupState)
    }

    coVerify(exactly = 0) { val _ = backupService.backup(any(), any(), location, any()) }
  }

  @Test
  fun `manual backup defaults to all books without settings`() = runTest {
    coEvery { backupService.backups() } returns WebDavBackupListResult.Success(emptyList(), "NAS")
    coEvery { backupService.backup(null, WebDavBackupScope(BackupBookSelection.All, settings = false), location, false) } returns
      WebDavBackupResult.Success(1, "NAS", null, settingsCount = 0)
    coEvery { backupService.rememberLabel(null) } returns Unit
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.backup()
      val ready = awaitState { it.backupDialog?.existingLoaded == true }
      assertTrue(ready.backupDialog!!.allBooks)
      assertEquals(setOf(book.id), ready.backupDialog.selectedBookIds)

      viewModel.confirmBackup()
      val done = awaitState { it.backupState is WebDavBackupUiState.BackupDone }
      val result = done.backupState as WebDavBackupUiState.BackupDone
      assertEquals(1, result.books)
      assertEquals(0, result.settings)
    }

    coVerify(exactly = 1) {
      val _ = backupService.backup(
        null,
        WebDavBackupScope(BackupBookSelection.All, settings = false),
        location,
        false,
      )
    }
  }

  @Test
  fun `manual backup of an individual book excludes settings`() = runTest {
    val second = book.copy(id = "book-2", name = "Book 2")
    coEvery { backupService.localBooks() } returns listOf(book, second)
    coEvery { backupService.origins(any()) } returns emptyMap()
    coEvery { backupService.backups() } returns WebDavBackupListResult.Success(emptyList(), "NAS")
    val scope = WebDavBackupScope(BackupBookSelection.Only(setOf(book.id)), settings = false)
    coEvery { backupService.backup(null, scope, location, false) } returns
      WebDavBackupResult.Success(1, "NAS", null, settingsCount = 0)
    coEvery { backupService.rememberLabel(null) } returns Unit
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.backup()
      val ready = awaitState { it.backupDialog?.existingLoaded == true }
      assertTrue(ready.backupDialog!!.allBooks)
      assertEquals(setOf(book.id, second.id), ready.backupDialog.selectedBookIds)

      viewModel.backupBookChanged(second.id, false)
      val selected = awaitState { it.backupDialog?.let { dialog -> !dialog.allBooks && dialog.selectedBookIds == setOf(book.id) } == true }
      assertEquals(null, selected.backupDialog?.error)

      viewModel.confirmBackup()
      val done = awaitState { it.backupState is WebDavBackupUiState.BackupDone }
      val result = done.backupState as WebDavBackupUiState.BackupDone
      assertEquals(1, result.books)
      assertEquals(0, result.settings)
    }

    coVerify(exactly = 1) { val _ = backupService.backup(null, scope, location, false) }
  }

  @Test
  fun `overwrite confirmation requires books and resets when book scope changes`() = runTest {
    val scope = WebDavBackupScope(BackupBookSelection.Only(setOf(book.id)), settings = false)
    coEvery { backupService.backup("nightly", scope, location, true) } returns
      WebDavBackupResult.Success(1, "NAS", "nightly", settingsCount = 0)
    coEvery { backupService.rememberLabel("nightly") } returns Unit
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.backup()
      val _ = awaitState { it.backupDialog?.existingLoaded == true }
      viewModel.backupBookChanged(book.id, true)
      val selected = awaitState { it.backupDialog?.let { dialog -> !dialog.allBooks && dialog.selectedBookIds == setOf(book.id) } == true }
      assertEquals(null, selected.backupDialog?.error)
      viewModel.backupLabelChanged("nightly")
      val _ = awaitState { it.backupDialog?.label == "nightly" }

      viewModel.confirmBackup()
      val overwritePrompt = awaitState { it.backupDialog?.overwritePending == true }
      assertEquals(location, overwritePrompt.backupDialog?.location)

      viewModel.backupClearBooks()
      val cleared = awaitState { it.backupDialog?.overwritePending == false }
      assertEquals(null, cleared.backupDialog?.error)
      viewModel.confirmBackup()
      val rejected = awaitState { it.backupDialog?.error == WebDavBackupDialogError.NothingSelected }
      assertFalse(rejected.backupDialog!!.overwritePending)
      coVerify(exactly = 0) { val _ = backupService.backup(any(), any(), location, any()) }

      viewModel.backupBookChanged(book.id, true)
      val reselected = awaitState {
        it.backupDialog?.let { dialog -> !dialog.allBooks && dialog.selectedBookIds == setOf(book.id) && dialog.error == null } == true
      }
      assertFalse(reselected.backupDialog!!.overwritePending)
      viewModel.confirmBackup()
      val renewedPrompt = awaitState { it.backupDialog?.overwritePending == true }
      assertEquals(null, renewedPrompt.backupDialog?.error)
      viewModel.confirmBackup()

      val complete = awaitState { it.backupState is WebDavBackupUiState.BackupDone }
      assertEquals("nightly", (complete.backupState as WebDavBackupUiState.BackupDone).label)
    }

    coVerify(exactly = 1) { val _ = backupService.backup("nightly", scope, location, true) }
  }

  @Test
  fun `taking over an existing automatic backup requires confirmation and forces upload`() = runTest {
    coEvery { backupService.backups() } returns WebDavBackupListResult.Success(listOf(nightlyItem), "NAS")
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.openAutoSettings()
      viewModel.openAutoBackupPicker()
      val loaded = awaitState { it.autoBackupsLoaded }
      assertEquals(listOf(nightlyItem), loaded.autoBackups)

      viewModel.selectAutoBackup(nightlyItem.fileName)
      assertTrue(awaitState { it.autoTakeoverConfirmation }.autoTakeoverConfirmation)
      coVerify(exactly = 0) { val _ = autoRunner.takeOver(any(), location) }

      viewModel.confirmAutoTakeover()
      val completed = awaitState { it.autoTakeoverSucceeded == true && !it.autoTakeoverBusy }
      assertTrue(completed.autoTakeoverSucceeded == true)
    }

    assertEquals("nightly", settings.value.label)
    assertTrue(settings.value.enabled)
    assertTrue(settings.value.configured)
    coVerify(exactly = 1) { val _ = autoRunner.takeOver(any(), location) }
  }

  @Test
  fun `restore reads a preview and waits for explicit confirmation`() = runTest {
    coEvery { backupService.backups() } returns WebDavBackupListResult.Success(listOf(nightlyItem), "NAS")
    coEvery { backupService.readFile(nightlyItem.fileName, location) } returns WebDavBackupReadResult.Success(snapshot)
    coEvery { backupService.restore(snapshot, WebDavBackupScope.Everything, any()) } returns
      WebDavRestoreResult.Success(restored = 1, total = 1, serverName = "NAS", label = "nightly")
    val restoredBookId = BookId(book.id)
    currentBookStore.updateData { restoredBookId }
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.restore()
      val picker = awaitState { it.restorePicker is WebDavBackupViewState.RestorePicker.Loaded }
      assertEquals(listOf(nightlyItem), (picker.restorePicker as WebDavBackupViewState.RestorePicker.Loaded).items)

      viewModel.restoreBackup(nightlyItem.fileName)
      val preview = awaitState { it.restoreDialog != null }
      assertEquals(snapshot, preview.restoreDialog?.snapshot)
      coVerify(exactly = 0) { val _ = backupService.restore(any(), any(), any()) }

      viewModel.confirmRestore()
      val restored = awaitState { it.backupState is WebDavBackupUiState.RestoreDone }
      assertEquals(1, (restored.backupState as WebDavBackupUiState.RestoreDone).restored)
    }

    coVerify(exactly = 1) { val _ = backupService.readFile(nightlyItem.fileName, location) }
    coVerifyOrder {
      playerController.stopIfCurrent(restoredBookId)
      val _ = backupService.restore(snapshot, WebDavBackupScope.Everything, any())
    }
  }

  @Test
  fun `a fix destination parks the dialog and rebuilds it on the way back`() = runTest {
    coEvery { backupService.backups() } returns WebDavBackupListResult.Success(listOf(nightlyItem), "NAS")
    coEvery { backupService.readFile(nightlyItem.fileName, location) } returns WebDavBackupReadResult.Success(snapshot)
    coEvery { backupService.analyze(snapshot) } returns WebDavRestoreAnalysis(
      mapOf(
        book.id to WebDavRestoreBookState.Blocked(
          origin = BackupBookOrigin.Cloud(
            providerId = "quark",
            providerName = "夸克",
            accountName = null,
            accountId = "quark:u1",
            entryId = "folder-1",
            entryName = "Audio",
          ),
          blocker = BackupBookBlocker.CloudBookNotOpened,
        ),
      ),
    )
    val pending = PendingRestoreStore()
    val dispatcher = UnconfinedTestDispatcher(testScheduler)
    val first = viewModel(dispatcher, pending)

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      first.viewState()
    }.test {
      awaitItem()
      first.restore()
      val _ = awaitState { it.restorePicker is WebDavBackupViewState.RestorePicker.Loaded }
      first.restoreBackup(nightlyItem.fileName)
      val _ = awaitState { it.restoreDialog?.analysis != null }

      first.openRestoreBlocker(book.id)
    }

    verify { navigator.goTo(Destination.CloudDriveBrowse("quark:u1", Origin.Default, "folder-1", "Audio")) }
    assertEquals(snapshot, pending.current()?.snapshot)

    // The screen was disposed; a new view model rebuilds the dialog from the store.
    val recreated = viewModel(dispatcher, pending)
    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      recreated.viewState()
    }.test {
      awaitItem()
      recreated.onScreenEntered()
      val dialog = awaitState { it.restoreDialog != null }
      assertEquals(snapshot, dialog.restoreDialog?.snapshot)
    }
  }

  @Test
  fun `restore asks about twin folders before writing and merges the chosen ones`() = runTest {
    val conflict = ShelfBackupFolderConflict(
      backupFolderId = "old-id",
      backupFolderName = "Old name",
      localFolderId = "local-id",
      localFolderName = "New name",
      sharedBooks = 2,
      totalBooks = 2,
    )
    coEvery { backupService.readFile(nightlyItem.fileName, location) } returns WebDavBackupReadResult.Success(snapshot)
    coEvery { backupService.restoreConflicts(snapshot, WebDavBackupScope.Everything) } returns listOf(conflict)
    coEvery { backupService.restore(snapshot, WebDavBackupScope.Everything, mapOf("old-id" to "local-id")) } returns
      WebDavRestoreResult.Success(restored = 1, total = 1, serverName = "NAS", label = "nightly")
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.restore()
      val _ = awaitState { it.restorePicker is WebDavBackupViewState.RestorePicker.Loaded }
      viewModel.restoreBackup(nightlyItem.fileName)
      val _ = awaitState { it.restoreDialog != null }

      viewModel.confirmRestore()
      val asked = awaitState { it.restoreConflictDialog != null }
      assertEquals(listOf(conflict), asked.restoreConflictDialog?.conflicts)
      // nothing is merged until the user ticks it
      assertTrue(asked.restoreConflictDialog!!.merged.isEmpty())
      assertEquals(WebDavBackupUiState.Idle, asked.backupState)
      coVerify(exactly = 0) { val _ = backupService.restore(any(), any(), any()) }

      viewModel.restoreConflictMergeChanged("old-id", true)
      val ticked = awaitState { it.restoreConflictDialog?.merged == setOf("old-id") }
      assertTrue(ticked.restoreConflictDialog!!.merged.contains("old-id"))

      viewModel.confirmRestoreConflicts()
      val restored = awaitState { it.backupState is WebDavBackupUiState.RestoreDone }
      assertNull(restored.restoreConflictDialog)
      assertEquals(1, (restored.backupState as WebDavBackupUiState.RestoreDone).restored)
    }

    coVerify(exactly = 1) { val _ = backupService.restoreConflicts(snapshot, WebDavBackupScope.Everything) }
    coVerify(exactly = 1) { val _ = backupService.restore(snapshot, WebDavBackupScope.Everything, mapOf("old-id" to "local-id")) }
  }

  @Test
  fun `confirming a conflict with nothing ticked restores without merging`() = runTest {
    val conflict = ShelfBackupFolderConflict("old-id", "Old name", "local-id", "New name", 2, 2)
    coEvery { backupService.readFile(nightlyItem.fileName, location) } returns WebDavBackupReadResult.Success(snapshot)
    coEvery { backupService.restoreConflicts(snapshot, WebDavBackupScope.Everything) } returns listOf(conflict)
    coEvery { backupService.restore(snapshot, WebDavBackupScope.Everything, emptyMap()) } returns
      WebDavRestoreResult.Success(restored = 1, total = 1, serverName = "NAS", label = "nightly")
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.restore()
      val _ = awaitState { it.restorePicker is WebDavBackupViewState.RestorePicker.Loaded }
      viewModel.restoreBackup(nightlyItem.fileName)
      val _ = awaitState { it.restoreDialog != null }
      viewModel.confirmRestore()
      val _ = awaitState { it.restoreConflictDialog != null }

      viewModel.confirmRestoreConflicts()
      val restored = awaitState { it.backupState is WebDavBackupUiState.RestoreDone }
      assertEquals(1, (restored.backupState as WebDavBackupUiState.RestoreDone).restored)
    }

    coVerify(exactly = 1) { val _ = backupService.restore(snapshot, WebDavBackupScope.Everything, emptyMap()) }
  }

  @Test
  fun `dismissing the conflict prompt writes nothing`() = runTest {
    val conflict = ShelfBackupFolderConflict("old-id", "Old name", "local-id", "New name", 2, 2)
    coEvery { backupService.readFile(nightlyItem.fileName, location) } returns WebDavBackupReadResult.Success(snapshot)
    coEvery { backupService.restoreConflicts(snapshot, WebDavBackupScope.Everything) } returns listOf(conflict)
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.restore()
      val _ = awaitState { it.restorePicker is WebDavBackupViewState.RestorePicker.Loaded }
      viewModel.restoreBackup(nightlyItem.fileName)
      val _ = awaitState { it.restoreDialog != null }
      viewModel.confirmRestore()
      val _ = awaitState { it.restoreConflictDialog != null }

      viewModel.dismissRestoreConflictDialog()
      val dismissed = awaitState { it.restoreConflictDialog == null }
      assertEquals(WebDavBackupUiState.Idle, dismissed.backupState)
    }

    coVerify(exactly = 0) { val _ = backupService.restore(any(), any(), any()) }
  }

  @Test
  fun `restore selection count only includes books present in the snapshot`() {
    val source = restoreSnapshot(books = listOf(book, book.copy(id = "book-2")), hasSettings = false)
    val all = WebDavBackupViewState.RestoreDialog(snapshot = source)
    assertEquals(2, all.selectedBookCount)
    assertTrue(all.canRestore)

    val selected = all.copy(allBooks = false, selectedBookIds = setOf(book.id, "missing"))
    assertEquals(1, selected.selectedBookCount)
    assertTrue(selected.canRestore)

    val missing = selected.copy(selectedBookIds = setOf("missing"))
    assertEquals(0, missing.selectedBookCount)
    assertFalse(missing.canRestore)
  }

  @Test
  fun `empty restore preview requires settings that actually exist`() {
    val empty = WebDavBackupViewState.RestoreDialog(snapshot = restoreSnapshot(emptyList(), hasSettings = false))
    assertEquals(0, empty.selectedBookCount)
    assertFalse(empty.canRestore)

    val settingsOnly = empty.copy(snapshot = restoreSnapshot(emptyList(), hasSettings = true))
    assertTrue(settingsOnly.canRestore)
    assertFalse(settingsOnly.copy(includeSettings = false).canRestore)
  }

  @Test
  fun `dismissing a restore draft writes nothing and reopening resets its selection`() = runTest {
    coEvery { backupService.readFile(nightlyItem.fileName, location) } returns WebDavBackupReadResult.Success(snapshot)
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.restore()
      val _ = awaitState { it.restorePicker is WebDavBackupViewState.RestorePicker.Loaded }
      viewModel.restoreBackup(nightlyItem.fileName)
      val _ = awaitState { it.restoreDialog != null }
      viewModel.restoreBookChanged(book.id, false)
      viewModel.restoreIncludeSettingsChanged(false)
      val _ = awaitState { it.restoreDialog?.canRestore == false }

      viewModel.dismissRestoreDialog()
      val dismissed = awaitState { it.restoreDialog == null }
      assertEquals(WebDavBackupUiState.Idle, dismissed.backupState)
      viewModel.confirmRestore()
      expectNoEvents()

      viewModel.restore()
      val _ = awaitState { it.restorePicker is WebDavBackupViewState.RestorePicker.Loaded }
      viewModel.restoreBackup(nightlyItem.fileName)
      val reopened = awaitState { it.restoreDialog != null }
      assertTrue(reopened.restoreDialog!!.allBooks)
      assertEquals(1, reopened.restoreDialog.selectedBookCount)
      assertTrue(reopened.restoreDialog.includeSettings)
      assertTrue(reopened.restoreDialog.canRestore)
    }

    coVerify(exactly = 0) { val _ = backupService.restore(any(), any(), any()) }
    coVerify(exactly = 0) { autoRunner.updateSettings(any()) }
  }

  @Test
  fun `restore select all clear and individual selection keep counts and validation aligned`() = runTest {
    val second = book.copy(id = "book-2", name = "Book 2")
    val source = restoreSnapshot(listOf(book, second), hasSettings = false)
    coEvery { backupService.readFile(nightlyItem.fileName, location) } returns WebDavBackupReadResult.Success(source)
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.restore()
      val _ = awaitState { it.restorePicker is WebDavBackupViewState.RestorePicker.Loaded }
      viewModel.restoreBackup(nightlyItem.fileName)
      val initial = awaitState { it.restoreDialog != null }
      assertEquals(2, initial.restoreDialog!!.selectedBookCount)

      viewModel.restoreBookChanged(second.id, false)
      val single = awaitState { it.restoreDialog?.selectedBookCount == 1 }
      assertFalse(single.restoreDialog!!.allBooks)
      assertEquals(setOf(book.id), single.restoreDialog.selectedBookIds)

      viewModel.restoreClearBooks()
      val cleared = awaitState { it.restoreDialog?.selectedBookCount == 0 }
      assertFalse(cleared.restoreDialog!!.canRestore)
      viewModel.confirmRestore()
      val invalid = awaitState { it.restoreDialog?.error == WebDavBackupDialogError.NothingSelected }
      assertEquals(WebDavBackupUiState.Idle, invalid.backupState)

      viewModel.restoreSelectAllBooks()
      val selected = awaitState { it.restoreDialog?.selectedBookCount == 2 }
      assertEquals(setOf(book.id, second.id), selected.restoreDialog!!.selectedBookIds)
      assertTrue(selected.restoreDialog.canRestore)
      assertTrue(selected.restoreDialog.allBooks)
      assertEquals(null, selected.restoreDialog.error)
    }

    coVerify(exactly = 0) { val _ = backupService.restore(any(), any(), any()) }
  }

  @Test
  fun `restore submits only selected books and ignores settings absent from the backup`() = runTest {
    val second = book.copy(id = "book-2", name = "Book 2")
    val source = restoreSnapshot(listOf(book, second), hasSettings = false)
    val selectedScope = WebDavBackupScope(BackupBookSelection.Only(setOf(book.id)), settings = false)
    coEvery { backupService.readFile(nightlyItem.fileName, location) } returns WebDavBackupReadResult.Success(source)
    coEvery { backupService.restore(source, selectedScope, any()) } returns
      WebDavRestoreResult.Success(restored = 1, total = 1, serverName = "NAS", label = "nightly")
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.restore()
      val _ = awaitState { it.restorePicker is WebDavBackupViewState.RestorePicker.Loaded }
      viewModel.restoreBackup(nightlyItem.fileName)
      val _ = awaitState { it.restoreDialog != null }
      viewModel.restoreBookChanged(second.id, false)
      viewModel.restoreIncludeSettingsChanged(true)
      val _ = awaitState { it.restoreDialog?.includeSettings == true && it.restoreDialog.selectedBookCount == 1 }
      viewModel.confirmRestore()
      val restored = awaitState { it.backupState is WebDavBackupUiState.RestoreDone }
      assertEquals(null, restored.restoreDialog)
    }

    coVerify(exactly = 1) { val _ = backupService.restore(source, selectedScope, any()) }
  }

  @Test
  fun `restore supports settings only without restoring any books`() = runTest {
    val settingsScope = WebDavBackupScope(BackupBookSelection.Only(emptySet()), settings = true)
    coEvery { backupService.readFile(nightlyItem.fileName, location) } returns WebDavBackupReadResult.Success(snapshot)
    coEvery { backupService.restore(snapshot, settingsScope, any()) } returns
      WebDavRestoreResult.Success(restored = 0, total = 0, serverName = "NAS", label = "nightly", settingsRestored = 3)
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.restore()
      val _ = awaitState { it.restorePicker is WebDavBackupViewState.RestorePicker.Loaded }
      viewModel.restoreBackup(nightlyItem.fileName)
      val _ = awaitState { it.restoreDialog != null }
      viewModel.restoreClearBooks()
      val settingsOnly = awaitState { it.restoreDialog?.selectedBookCount == 0 }
      assertTrue(settingsOnly.restoreDialog!!.canRestore)
      viewModel.confirmRestore()
      val restored = awaitState { it.backupState is WebDavBackupUiState.RestoreDone }
      assertEquals(3, (restored.backupState as WebDavBackupUiState.RestoreDone).settings)
    }

    coVerify(exactly = 1) { val _ = backupService.restore(snapshot, settingsScope, any()) }
  }

  @Test
  fun `empty backup cannot be restored by enabling nonexistent settings`() = runTest {
    val source = restoreSnapshot(emptyList(), hasSettings = false)
    coEvery { backupService.readFile(nightlyItem.fileName, location) } returns WebDavBackupReadResult.Success(source)
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.restore()
      val _ = awaitState { it.restorePicker is WebDavBackupViewState.RestorePicker.Loaded }
      viewModel.restoreBackup(nightlyItem.fileName)
      val initial = awaitState { it.restoreDialog != null }
      assertFalse(initial.restoreDialog!!.canRestore)
      viewModel.restoreIncludeSettingsChanged(true)
      val _ = awaitState { it.restoreDialog?.includeSettings == true }
      viewModel.confirmRestore()
      val rejected = awaitState { it.restoreDialog?.error == WebDavBackupDialogError.NothingSelected }
      assertFalse(rejected.restoreDialog!!.canRestore)
      assertEquals(WebDavBackupUiState.Idle, rejected.backupState)
    }

    coVerify(exactly = 0) { val _ = backupService.restore(any(), any(), any()) }
  }

  @Test
  fun `unknown book id cannot turn an empty restore selection into a valid one`() = runTest {
    val source = restoreSnapshot(listOf(book), hasSettings = false)
    coEvery { backupService.readFile(nightlyItem.fileName, location) } returns WebDavBackupReadResult.Success(source)
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.restore()
      val _ = awaitState { it.restorePicker is WebDavBackupViewState.RestorePicker.Loaded }
      viewModel.restoreBackup(nightlyItem.fileName)
      val _ = awaitState { it.restoreDialog != null }
      viewModel.restoreClearBooks()
      val _ = awaitState { it.restoreDialog?.selectedBookCount == 0 }
      viewModel.restoreBookChanged("missing", true)
      val invalid = awaitState { it.restoreDialog?.selectedBookIds == setOf("missing") }
      assertEquals(0, invalid.restoreDialog!!.selectedBookCount)
      assertFalse(invalid.restoreDialog.canRestore)
      viewModel.confirmRestore()
      val _ = awaitState { it.restoreDialog?.error == WebDavBackupDialogError.NothingSelected }
    }

    coVerify(exactly = 0) { val _ = backupService.restore(any(), any(), any()) }
  }

  private fun restoreSnapshot(
    books: List<ShelfBackupBook>,
    hasSettings: Boolean,
  ) = WebDavBackupSnapshot(
    label = "nightly",
    serverName = "NAS",
    createdAt = "2026-01-01T00:00:00Z",
    device = null,
    automatic = false,
    books = books,
    hasSettings = hasSettings,
    payload = WebDavBackup(createdAt = "2026-01-01T00:00:00Z", books = emptyList()),
    sourceLocation = location,
  )

  @Test
  fun `cancelling restore clears busy and never reports success`() = runTest {
    coEvery { backupService.readFile(nightlyItem.fileName, location) } returns WebDavBackupReadResult.Success(snapshot)
    coEvery { backupService.restore(snapshot, any(), any()) } throws CancellationException("restore cancelled")
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.restore()
      val _ = awaitState { it.restorePicker is WebDavBackupViewState.RestorePicker.Loaded }
      viewModel.restoreBackup(nightlyItem.fileName)
      val _ = awaitState { it.restoreDialog != null }

      viewModel.confirmRestore()
      val cancelled = awaitState { it.backupState == WebDavBackupUiState.Idle && it.restoreDialog == null }
      assertEquals(WebDavBackupUiState.Idle, cancelled.backupState)

      viewModel.restore()
      val reopened = awaitState { it.restorePicker is WebDavBackupViewState.RestorePicker.Loaded }
      assertIs<WebDavBackupViewState.RestorePicker.Loaded>(reopened.restorePicker)
      assertFalse(reopened.backupState is WebDavBackupUiState.RestoreDone)
    }

    coVerify(exactly = 1) { val _ = backupService.restore(snapshot, any(), any()) }
    coVerify(exactly = 2) { val _ = backupService.backups() }
  }

  @Test
  fun `cancelling preview read clears busy and allows another restore`() = runTest {
    coEvery { backupService.readFile(nightlyItem.fileName, location) } throws CancellationException("read cancelled")
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.restore()
      val _ = awaitState { it.restorePicker is WebDavBackupViewState.RestorePicker.Loaded }
      viewModel.restoreBackup(nightlyItem.fileName)
      viewModel.restore()

      val reopened = awaitState { it.restorePicker is WebDavBackupViewState.RestorePicker.Loaded }
      assertIs<WebDavBackupViewState.RestorePicker.Loaded>(reopened.restorePicker)
      assertEquals(WebDavBackupUiState.Idle, reopened.backupState)
    }

    coVerify(exactly = 1) { val _ = backupService.readFile(nightlyItem.fileName, location) }
    coVerify(exactly = 2) { val _ = backupService.backups() }
  }

  @Test
  fun `cancelling manual backup clears busy and allows restore`() = runTest {
    coEvery { backupService.backups() } returns WebDavBackupListResult.Success(emptyList(), "NAS")
    coEvery { backupService.backup(any(), any(), location, any()) } throws CancellationException("upload cancelled")
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.backup()
      val _ = awaitState { it.backupDialog?.existingLoaded == true }

      viewModel.confirmBackup()
      val cancelled = awaitState { it.backupState == WebDavBackupUiState.Idle && it.backupDialog == null }
      assertEquals(WebDavBackupUiState.Idle, cancelled.backupState)

      viewModel.restore()
      val reopened = awaitState { it.restorePicker is WebDavBackupViewState.RestorePicker.Loaded }
      assertIs<WebDavBackupViewState.RestorePicker.Loaded>(reopened.restorePicker)
      assertFalse(reopened.backupState is WebDavBackupUiState.BackupDone)
    }

    coVerify(exactly = 1) { val _ = backupService.backup(any(), any(), location, any()) }
    coVerify(exactly = 2) { val _ = backupService.backups() }
  }

  @Test
  fun `automatic book selection saves atomically after queued switch and filename writes`() = runTest {
    val initial = WebDavAutoBackupSettings(
      enabled = true,
      configured = true,
      label = "daily",
      allBooks = true,
      bookIds = setOf("previous"),
      includeSettings = false,
    )
    settings.value = initial
    val writes = delayAutoSettingsWrites()
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      val _ = awaitState { it.autoSettings == initial }
      viewModel.autoEnabledChanged(false)
      viewModel.autoLabelChanged("chosen filename ")
      viewModel.autoBooksChanged(allBooks = false, bookIds = setOf(book.id))
      val _ = awaitState { it.autoLabel == "chosen filename " }

      writes.receive().complete(Unit)
      val disabled = awaitState { !it.autoSettings.enabled }
      assertEquals(initial.copy(enabled = false), disabled.autoSettings)

      writes.receive().complete(Unit)
      val renamed = awaitState { it.autoSettings.label == "chosen filename" }
      assertEquals(initial.copy(enabled = false, label = "chosen filename"), renamed.autoSettings)

      writes.receive().complete(Unit)
      val selected = awaitState { !it.autoSettings.allBooks && it.autoSettings.bookIds == setOf(book.id) }
      assertEquals(
        initial.copy(enabled = false, label = "chosen filename", allBooks = false, bookIds = setOf(book.id)),
        selected.autoSettings,
      )
      assertEquals("chosen filename ", selected.autoLabel)
      assertFalse(selected.autoValidationError)
      assertTrue(writes.tryReceive().isFailure)
    }

    coVerify(exactly = 3) { autoRunner.updateSettings(any()) }
  }

  @Test
  fun `automatic book selection rejects an empty scope even with legacy settings enabled`() = runTest {
    val initial = WebDavAutoBackupSettings(
      label = "books",
      configured = true,
      allBooks = false,
      bookIds = emptySet(),
      includeSettings = true,
    )
    settings.value = initial
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      val initialState = awaitState { it.autoSettings == initial }
      assertTrue(initialState.autoSettings.scope.isEmpty)

      viewModel.autoBooksChanged(allBooks = false, bookIds = emptySet())
      val rejectedSave = awaitState { it.autoValidationError }
      assertEquals(initial, rejectedSave.autoSettings)

      viewModel.autoEnabledChanged(true)
      val rejectedEnable = awaitState {
        it.autoValidationError && !it.autoSettings.enabled && !it.booksLoading
      }
      assertEquals(initial, rejectedEnable.autoSettings)
      assertTrue(rejectedEnable.autoSettings.includeSettings)
    }

    coVerify(exactly = 1) { val _ = backupService.localBooks() }
    coVerify(exactly = 1) { autoRunner.updateSettings(any()) }
  }

  @Test
  fun `cancelling automatic file selection or its confirmation never changes settings`() = runTest {
    val initial = WebDavAutoBackupSettings(
      label = "current",
      configured = true,
      allBooks = false,
      bookIds = setOf(book.id),
      includeSettings = false,
      wifiOnly = true,
    )
    settings.value = initial
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.openAutoSettings()
      viewModel.openAutoBackupPicker()
      val _ = awaitState { it.autoBackupsLoaded && !it.autoBackupsLoading }
      viewModel.confirmAutoTakeover()
      viewModel.selectAutoBackup(nightlyItem.fileName)
      val pending = awaitState { it.autoTakeoverConfirmation }
      assertEquals(initial, pending.autoSettings)
      assertEquals("current", pending.autoLabel)
      assertEquals("nightly", pending.pendingAutoLabel)

      viewModel.dismissAutoTakeoverConfirmation()
      val cancelled = awaitState { !it.autoTakeoverConfirmation && it.pendingAutoLabel == null }
      assertTrue(cancelled.autoFilePicker)
      assertEquals(null, cancelled.pendingAutoLabel)
      assertEquals(initial, cancelled.autoSettings)
      viewModel.confirmAutoTakeover()
      expectNoEvents()

      viewModel.selectAutoBackup(nightlyItem.fileName)
      val _ = awaitState { it.autoTakeoverConfirmation }
      viewModel.dismissAutoBackupPicker()
      val closed = awaitState { !it.autoFilePicker && !it.autoTakeoverConfirmation }
      assertTrue(closed.autoDialog)
      assertEquals(initial, closed.autoSettings)
      assertEquals("current", closed.autoLabel)
      viewModel.confirmAutoTakeover()
      expectNoEvents()
    }

    assertEquals(initial, settings.value)
    coVerify(exactly = 0) { autoRunner.updateSettings(any()) }
    coVerify(exactly = 0) { val _ = autoRunner.takeOver(any(), location) }
  }

  @Test
  fun `busy automatic takeover keeps its pending file and protected failure allows explicit retry`() = runTest {
    settings.value = WebDavAutoBackupSettings(label = "current", configured = true)
    val outcome = CompletableDeferred<WebDavAutoBackupOutcome>()
    coEvery { autoRunner.takeOver(any(), location) } coAnswers { outcome.await() }
    val viewModel = viewModel(UnconfinedTestDispatcher(testScheduler))

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.openAutoSettings()
      viewModel.openAutoBackupPicker()
      val _ = awaitState { it.autoBackupsLoaded && !it.autoBackupsLoading }
      viewModel.selectAutoBackup(nightlyItem.fileName)
      val _ = awaitState { it.autoTakeoverConfirmation }
      viewModel.confirmAutoTakeover()
      val busy = awaitState { it.autoTakeoverBusy && it.autoTakeoverConfirmation && it.autoLabel == "current" }
      assertEquals("nightly", busy.pendingAutoLabel)

      viewModel.selectAutoBackup("another file")
      viewModel.selectAutoBackup(unnamedItem.fileName)
      viewModel.dismissAutoTakeoverConfirmation()
      viewModel.dismissAutoBackupPicker()
      viewModel.dismissAutoSettings()
      viewModel.confirmAutoTakeover()
      expectNoEvents()
      coVerify(exactly = 1) { val _ = autoRunner.takeOver(any(), location) }

      outcome.complete(WebDavAutoBackupOutcome.Protected)
      val failed = awaitState { it.autoTakeoverSucceeded == false && !it.autoTakeoverBusy }
      assertTrue(failed.autoDialog)
      assertTrue(failed.autoFilePicker)
      assertTrue(failed.autoBackupsLoaded)
      assertTrue(failed.autoValidationError)
      assertEquals("nightly", failed.pendingAutoLabel)
      assertEquals("current", failed.autoSettings.label)

      coEvery { autoRunner.takeOver(any(), location) } coAnswers {
        val fileName = firstArg<String>()
        persistTakeoverSettings(fileName)
        WebDavAutoBackupOutcome.Uploaded
      }
      viewModel.selectAutoBackup(nightlyItem.fileName)
      val _ = awaitState { it.autoTakeoverConfirmation }
      viewModel.confirmAutoTakeover()
      val succeeded = awaitState { it.autoTakeoverSucceeded == true && !it.autoTakeoverBusy }
      assertTrue(succeeded.autoDialog)
      assertFalse(succeeded.autoFilePicker)
      assertFalse(succeeded.autoTakeoverConfirmation)
      assertEquals(null, succeeded.pendingAutoLabel)
      assertFalse(succeeded.autoValidationError)
    }

    coVerify(exactly = 2) { val _ = autoRunner.takeOver(any(), location) }
    coVerify(exactly = 0) { autoRunner.updateSettings(any()) }
  }

  private fun persistTakeoverSettings(fileName: String) {
    settings.value = settings.value.copy(
      enabled = true,
      configured = true,
      label = WebDavBackup.labelOf(fileName),
    )
  }

  private fun delayAutoSettingsWrites(): Channel<CompletableDeferred<Unit>> {
    val writes = Channel<CompletableDeferred<Unit>>(Channel.UNLIMITED)
    coEvery { autoRunner.updateSettings(any()) } coAnswers {
      val update = firstArg<(WebDavAutoBackupSettings) -> WebDavAutoBackupSettings>()
      val resume = CompletableDeferred<Unit>()
      writes.send(resume)
      resume.await()
      settings.value = update(settings.value)
    }
    return writes
  }

  private fun viewModel(
    dispatcher: CoroutineDispatcher,
    pendingRestore: PendingRestoreStore = PendingRestoreStore(),
  ): WebDavBackupViewModel {
    return WebDavBackupViewModel(
      backupService = backupService,
      autoRunner = autoRunner,
      playerController = playerController,
      currentBookStore = currentBookStore,
      dispatcherProvider = DispatcherProvider(dispatcher, dispatcher, dispatcher),
      navigator = navigator,
      pendingRestore = pendingRestore,
      origin = Origin.Default,
    )
  }

  private suspend fun TurbineTestContext<WebDavBackupViewState>.awaitState(
    predicate: (WebDavBackupViewState) -> Boolean,
  ): WebDavBackupViewState {
    var state = awaitItem()
    while (!predicate(state)) state = awaitItem()
    return state
  }
}
