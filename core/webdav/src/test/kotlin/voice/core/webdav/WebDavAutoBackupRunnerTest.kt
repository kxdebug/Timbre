package voice.core.webdav

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import voice.core.data.backup.BackupBookSelection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebDavAutoBackupRunnerTest {

  private val service = mockk<WebDavBackupService>()
  private val settings = MemoryDataStore(WebDavAutoBackupSettings(enabled = true, configured = true))
  private val state = MemoryDataStore(WebDavAutoBackupState())
  private val target = MemoryDataStore(WebDavBackupTarget("nas", "https://nas.test/backups", deviceId = "this-install"))
  private val runner = WebDavAutoBackupRunner(service, settings, state, target)
  private val draft = draft("shelf-v1")

  private fun ready() {
    coEvery { service.targetStatus() } returns WebDavBackupTargetStatus.Ready
    coEvery { service.currentLocation() } coAnswers { locationFor(target.data.first()) }
    coEvery { service.prepare(any(), automatic = true) } returns WebDavBackupDraftResult.Ready(draft)
    coEvery { service.upload(any(), any(), any(), any(), any(), any()) } coAnswers {
      val beforeCommit = arg<suspend () -> Boolean>(5)
      if (beforeCommit()) {
        WebDavBackupResult.Success(2, "NAS", null, 0)
      } else {
        WebDavBackupResult.Failure("Request changed before commit")
      }
    }
  }

  private fun locationFor(target: WebDavBackupTarget): WebDavBackupLocation = WebDavBackupLocation(
    serverId = checkNotNull(target.serverId),
    serverName = "NAS",
    serverBaseUrl = "https://${target.serverId}.test",
    folderUrl = checkNotNull(target.folderUrl),
  )

  @Test
  fun `unchanged successful backup skips upload and retains upload metadata`() = runTest {
    ready()
    assertEquals(WebDavAutoBackupOutcome.Uploaded, runner.run())
    val uploaded = state.data.first()

    assertEquals(WebDavAutoBackupOutcome.Unchanged, runner.run())
    val unchanged = state.data.first()

    coVerify(exactly = 1) {
      val _ = service.upload(draft, null, protectForeign = true, expectedLocation = any(), expectedFileName = any(), beforeCommit = any())
    }
    assertEquals(uploaded.lastFingerprint, unchanged.lastFingerprint)
    assertEquals(uploaded.lastUploadAt, unchanged.lastUploadAt)
    assertEquals(2, unchanged.lastBookCount)
    assertEquals(0, unchanged.lastSettingsCount)
    assertEquals(WebDavAutoBackupOutcome.Unchanged, unchanged.lastOutcome)
    assertNull(unchanged.lastError)
    assertTrue(unchanged.lastRunAt >= uploaded.lastRunAt)
  }

  @Test
  fun `changed content uploads again and stores only the new successful fingerprint`() = runTest {
    ready()
    assertEquals(WebDavAutoBackupOutcome.Uploaded, runner.run())
    val previous = state.data.first().lastFingerprint
    val changed = draft("shelf-v2")
    coEvery { service.prepare(any(), automatic = true) } returns WebDavBackupDraftResult.Ready(changed)

    assertEquals(WebDavAutoBackupOutcome.Uploaded, runner.run())

    coVerify(exactly = 1) {
      val _ = service.upload(changed, null, protectForeign = true, expectedLocation = any(), expectedFileName = any(), beforeCommit = any())
    }
    assertNotEquals(previous, state.data.first().lastFingerprint)
  }

  @Test
  fun `changed target folder or server or label reuploads identical content`() = runTest {
    ready()
    assertEquals(WebDavAutoBackupOutcome.Uploaded, runner.run())
    val fingerprints = mutableListOf(state.data.first().lastFingerprint)
    val _ = target.updateData { it.copy(folderUrl = "https://nas.test/another-folder") }
    assertEquals(WebDavAutoBackupOutcome.Uploaded, runner.run())
    fingerprints += state.data.first().lastFingerprint
    val _ = target.updateData { it.copy(serverId = "second-nas") }
    assertEquals(WebDavAutoBackupOutcome.Uploaded, runner.run())
    fingerprints += state.data.first().lastFingerprint
    runner.updateSettings { it.copy(label = "nightly") }
    assertEquals(WebDavAutoBackupOutcome.Uploaded, runner.run())
    fingerprints += state.data.first().lastFingerprint

    assertEquals(4, fingerprints.distinct().size)
    coVerify(exactly = 4) {
      val _ = service.upload(draft, any(), protectForeign = true, expectedLocation = any(), expectedFileName = any(), beforeCommit = any())
    }
    coVerify(exactly = 1) {
      val _ = service.upload(
        draft,
        "nightly",
        protectForeign = true,
        expectedLocation = any(),
        expectedFileName = any(),
        beforeCommit = any(),
      )
    }
  }

  @Test
  fun `changed scope rebuilds and uploads selected books without settings`() = runTest {
    ready()
    assertEquals(WebDavAutoBackupOutcome.Uploaded, runner.run())
    val selectedScope = WebDavBackupScope(BackupBookSelection.Only(setOf("chosen")), settings = false)
    val selectedDraft = draft("selected-chosen", books = 1, settings = 0)
    coEvery { service.prepare(selectedScope, automatic = true) } returns WebDavBackupDraftResult.Ready(selectedDraft)
    coEvery { service.upload(selectedDraft, null, true, any(), any(), any()) } returns WebDavBackupResult.Success(1, "NAS", null, 0)
    runner.updateSettings { it.copy(allBooks = false, bookIds = setOf("chosen"), includeSettings = true) }

    assertEquals(WebDavAutoBackupOutcome.Uploaded, runner.run())

    coVerify(exactly = 1) { val _ = service.prepare(selectedScope, automatic = true) }
    coVerify(exactly = 1) {
      val _ = service.upload(
        selectedDraft,
        null,
        protectForeign = true,
        expectedLocation = any(),
        expectedFileName = any(),
        beforeCommit = any(),
      )
    }
    assertEquals(1, runner.state().first().lastBookCount)
    assertEquals(0, runner.state().first().lastSettingsCount)
  }

  @Test
  fun `network upload failure remains retryable without advancing fingerprint or upload metadata`() = runTest {
    ready()
    assertEquals(WebDavAutoBackupOutcome.Uploaded, runner.run())
    val previous = state.data.first()
    val changed = draft("changed-content")
    coEvery { service.prepare(any(), automatic = true) } returns WebDavBackupDraftResult.Ready(changed)
    coEvery { service.upload(changed, null, true, any(), any(), any()) } returns WebDavBackupResult.Failure("HTTP 503")

    val outcome = runner.run()
    val failed = state.data.first()

    assertEquals(WebDavAutoBackupOutcome.Failed, outcome)
    assertTrue(outcome.retryable)
    assertEquals("HTTP 503", failed.lastError)
    assertEquals(WebDavAutoBackupOutcome.Failed, failed.lastOutcome)
    assertEquals(previous.lastFingerprint, failed.lastFingerprint)
    assertEquals(previous.lastUploadAt, failed.lastUploadAt)
    assertEquals(previous.lastBookCount, failed.lastBookCount)
    coEvery { service.upload(changed, null, true, any(), any(), any()) } returns WebDavBackupResult.Success(2, "NAS", null, 3)

    assertEquals(WebDavAutoBackupOutcome.Uploaded, runner.run())
    assertNotEquals(previous.lastFingerprint, state.data.first().lastFingerprint)
    assertNull(state.data.first().lastError)
    coVerify(exactly = 2) {
      val _ = service.upload(changed, null, protectForeign = true, expectedLocation = any(), expectedFileName = any(), beforeCommit = any())
    }
  }

  @Test
  fun `draft failure is retryable and never uploads or records a successful fingerprint`() = runTest {
    ready()
    coEvery { service.prepare(any(), automatic = true) } returns WebDavBackupDraftResult.Failure("store unavailable")

    assertEquals(WebDavAutoBackupOutcome.Failed, runner.run())
    assertTrue(checkNotNull(state.data.first().lastOutcome).retryable)
    assertEquals("store unavailable", state.data.first().lastError)
    assertNull(state.data.first().lastFingerprint)
    assertEquals(0L, state.data.first().lastUploadAt)
    coVerify(exactly = 0) { val _ = service.upload(any(), any(), any(), any(), any(), any()) }
  }

  @Test
  fun `disabled automatic backup leaves state and network untouched`() = runTest {
    runner.updateSettings { it.copy(enabled = false) }
    val previous = state.data.first()

    assertEquals(WebDavAutoBackupOutcome.NothingSelected, runner.run())

    assertEquals(previous, state.data.first())
    assertFalse(runner.currentSettings().enabled)
    coVerify(exactly = 0) { val _ = service.targetStatus() }
    coVerify(exactly = 0) { val _ = service.prepare(any(), any()) }
    coVerify(exactly = 0) { val _ = service.upload(any(), any(), any(), any(), any(), any()) }
  }

  @Test
  fun `empty selected ids never mean all books when no settings selected`() = runTest {
    val _ = settings.updateData { it.copy(allBooks = false, bookIds = emptySet(), includeSettings = false) }

    assertEquals(WebDavAutoBackupOutcome.NothingSelected, runner.run())
    assertEquals(WebDavAutoBackupOutcome.NothingSelected, state.data.first().lastOutcome)
    assertTrue(runner.currentSettings().scope.isEmpty)
    coVerify(exactly = 0) { val _ = service.prepare(any(), any()) }
    coVerify(exactly = 0) { val _ = service.upload(any(), any(), any(), any(), any(), any()) }
  }

  @Test
  fun `legacy settings-only configuration remains readable but cannot back up settings and can be disabled`() = runTest {
    val legacy = Json.decodeFromString<WebDavAutoBackupSettings>(
      """{"enabled":true,"configured":true,"allBooks":false,"includeSettings":true}""",
    )
    val _ = settings.updateData { legacy }

    assertTrue(runner.currentSettings().includeSettings)
    assertFalse(runner.currentSettings().scope.settings)
    assertTrue(runner.currentSettings().scope.isEmpty)
    assertEquals(WebDavAutoBackupOutcome.NothingSelected, runner.run())
    coVerify(exactly = 0) { val _ = service.targetStatus() }
    coVerify(exactly = 0) { val _ = service.prepare(any(), any()) }
    coVerify(exactly = 0) { val _ = service.upload(any(), any(), any(), any(), any(), any()) }

    runner.updateSettings { it.copy(enabled = false) }
    assertFalse(runner.currentSettings().enabled)
  }

  @Test
  fun `default backup file can be explicitly taken over and enables automatic backup after upload`() = runTest {
    ready()
    val location = locationFor(target.data.first())

    assertEquals(WebDavAutoBackupOutcome.Uploaded, runner.takeOver(WebDavBackup.FILE_NAME, location))

    assertEquals(true, runner.currentSettings().enabled)
    assertEquals(true, runner.currentSettings().configured)
    assertNull(runner.currentSettings().label)
    coVerify(exactly = 1) {
      val _ = service.upload(
        draft,
        null,
        protectForeign = false,
        expectedLocation = location,
        expectedFileName = WebDavBackup.FILE_NAME,
        beforeCommit = any(),
      )
    }
  }

  @Test
  fun `takeover upload failure does not change automatic settings`() = runTest {
    ready()
    val original = runner.currentSettings()
    coEvery { service.upload(any(), any(), any(), any(), any(), any()) } returns
      WebDavBackupResult.Failure("HTTP 503")

    assertEquals(WebDavAutoBackupOutcome.Failed, runner.takeOver(WebDavBackup.FILE_NAME, locationFor(target.data.first())))
    assertEquals(original, runner.currentSettings())
  }

  @Test
  fun `takeover target change while preparing does not upload or change settings`() = runTest {
    ready()
    val original = runner.currentSettings()
    val location = locationFor(target.data.first())
    coEvery { service.prepare(any(), automatic = true) } coAnswers {
      target.updateData { it.copy(folderUrl = "https://nas.test/other") }
      WebDavBackupDraftResult.Ready(draft)
    }

    assertEquals(WebDavAutoBackupOutcome.NothingSelected, runner.takeOver(WebDavBackup.FILE_NAME, location))
    assertEquals(original, runner.currentSettings())
    coVerify(exactly = 0) { val _ = service.upload(any(), any(), any(), any(), any(), any()) }
  }

  @Test
  fun `takeover target change at commit hook does not save settings`() = runTest {
    ready()
    val original = runner.currentSettings()
    val location = locationFor(target.data.first())
    coEvery { service.upload(any(), any(), any(), any(), any(), any()) } coAnswers {
      target.updateData { it.copy(folderUrl = "https://nas.test/other") }
      val beforeCommit = arg<suspend () -> Boolean>(5)
      if (beforeCommit()) {
        WebDavBackupResult.Success(2, "NAS", null, 0)
      } else {
        WebDavBackupResult.Failure("Request changed before commit")
      }
    }

    assertEquals(WebDavAutoBackupOutcome.NothingSelected, runner.takeOver(WebDavBackup.FILE_NAME, location))
    assertEquals(original, runner.currentSettings())
  }

  @Test
  fun `unrecognized takeover file name is rejected without changing settings or uploading`() = runTest {
    ready()
    val original = runner.currentSettings()

    assertEquals(
      WebDavAutoBackupOutcome.Failed,
      runner.takeOver(".timbre-backup-raw..json", locationFor(target.data.first())),
    )

    assertEquals(original, runner.currentSettings())
    coVerify(exactly = 0) { val _ = service.upload(any(), any(), any(), any(), any(), any()) }
  }

  @Test
  fun `literal percent takeover file name is accepted`() = runTest {
    ready()
    val location = locationFor(target.data.first())
    val fileName = ".timbre-backup-raw%name.json"

    assertEquals(WebDavAutoBackupOutcome.Uploaded, runner.takeOver(fileName, location))
    assertEquals("raw%name", runner.currentSettings().label)
    coVerify(exactly = 1) {
      val _ = service.upload(
        draft,
        "raw%name",
        protectForeign = false,
        expectedLocation = location,
        expectedFileName = fileName,
        beforeCommit = any(),
      )
    }
  }

  @Test
  fun `foreign protection preserves previous successful state and force explicitly overrides it`() = runTest {
    ready()
    val previous = WebDavAutoBackupState(lastUploadAt = 123L, lastBookCount = 8, lastFingerprint = "older-upload")
    val _ = state.updateData { previous }
    coEvery { service.upload(draft, null, true, any(), any(), any()) } returns WebDavBackupResult.Protected(1, 2)

    assertEquals(WebDavAutoBackupOutcome.Protected, runner.run())
    val protected = state.data.first()
    assertEquals(previous.lastFingerprint, protected.lastFingerprint)
    assertEquals(previous.lastUploadAt, protected.lastUploadAt)
    assertEquals(previous.lastBookCount, protected.lastBookCount)
    assertFalse(checkNotNull(protected.lastOutcome).retryable)
    runner.updateSettings { it.copy(enabled = false) }

    assertEquals(WebDavAutoBackupOutcome.Uploaded, runner.run(force = true))
    coVerify(exactly = 1) {
      val _ = service.upload(draft, null, protectForeign = false, expectedLocation = any(), expectedFileName = any(), beforeCommit = any())
    }
    assertNotEquals(previous.lastFingerprint, state.data.first().lastFingerprint)
  }

  @Test
  fun `unfinished import is retryable without updating fingerprint`() = runTest {
    ready()
    coEvery { service.prepare(any(), automatic = true) } returns WebDavBackupDraftResult.BooksLoading(1)

    val outcome = runner.run()

    assertEquals(WebDavAutoBackupOutcome.BooksLoading, outcome)
    assertTrue(outcome.retryable)
    assertNull(state.data.first().lastFingerprint)
    coVerify(exactly = 0) { val _ = service.upload(any(), any(), any(), any(), any(), any()) }
  }

  @Test
  fun `enabling automatic backup with an empty scope is rejected without changing settings`() = runTest {
    val previous = runner.currentSettings()

    assertFailsWith<IllegalArgumentException> {
      runner.updateSettings { it.copy(allBooks = false, bookIds = emptySet(), includeSettings = false) }
    }

    assertEquals(previous, runner.currentSettings())
  }

  @Test
  fun `an unexpected service exception becomes a retryable failure`() = runTest {
    ready()
    coEvery { service.targetStatus() } throws IllegalStateException("credentials unavailable")

    assertEquals(WebDavAutoBackupOutcome.Failed, runner.run())

    assertEquals("credentials unavailable", state.data.first().lastError)
    assertTrue(checkNotNull(state.data.first().lastOutcome).retryable)
    assertNull(state.data.first().lastFingerprint)
    coVerify(exactly = 0) { val _ = service.upload(any(), any(), any(), any(), any(), any()) }
  }

  @Test
  fun `cancellation propagates without recording a failed run`() = runTest {
    ready()
    val previous = state.data.first()
    coEvery { service.prepare(any(), automatic = true) } throws CancellationException("cancelled")

    assertFailsWith<CancellationException> { val _ = runner.run() }

    assertEquals(previous, state.data.first())
    coVerify(exactly = 0) { val _ = service.upload(any(), any(), any(), any(), any(), any()) }
  }

  @Test
  fun `target changed while preparing never uploads the stale draft`() = runTest {
    ready()
    coEvery { service.prepare(any(), automatic = true) } coAnswers {
      val _ = target.updateData { it.copy(folderUrl = "https://nas.test/changed") }
      WebDavBackupDraftResult.Ready(draft)
    }

    assertEquals(WebDavAutoBackupOutcome.NothingSelected, runner.run())

    assertNull(state.data.first().lastFingerprint)
    coVerify(exactly = 0) { val _ = service.upload(any(), any(), any(), any(), any(), any()) }
  }

  @Test
  fun `settings changed while preparing never uploads stale choices`() = runTest {
    ready()
    coEvery { service.prepare(any(), automatic = true) } coAnswers {
      runner.updateSettings { it.copy(label = "updated") }
      WebDavBackupDraftResult.Ready(draft)
    }

    assertEquals(WebDavAutoBackupOutcome.NothingSelected, runner.run())

    assertNull(state.data.first().lastFingerprint)
    coVerify(exactly = 0) { val _ = service.upload(any(), any(), any(), any(), any(), any()) }
  }

  @Test
  fun `settings changed while waiting for commit does not upload stale draft`() = runTest {
    ready()
    val changed = draft("new-content")
    coEvery { service.prepare(any(), automatic = true) } returns WebDavBackupDraftResult.Ready(changed)
    coEvery { service.upload(any(), any(), any(), any(), any(), any()) } coAnswers {
      runner.updateSettings { it.copy(label = "changed") }
      val beforeCommit = arg<suspend () -> Boolean>(5)
      if (beforeCommit()) {
        WebDavBackupResult.Success(2, "NAS", null, 0)
      } else {
        WebDavBackupResult.Failure("Request changed before commit")
      }
    }

    assertEquals(WebDavAutoBackupOutcome.NothingSelected, runner.run())
    assertEquals("changed", runner.currentSettings().label)
    assertNull(state.data.first().lastFingerprint)
  }

  @Test
  fun `unchanged content refreshes after a day to recreate a removed remote file`() = runTest {
    ready()
    assertEquals(WebDavAutoBackupOutcome.Uploaded, runner.run())
    val _ = state.updateData { it.copy(lastUploadAt = System.currentTimeMillis() - 25 * 60 * 60 * 1_000L) }

    assertEquals(WebDavAutoBackupOutcome.Uploaded, runner.run())

    coVerify(exactly = 2) {
      val _ = service.upload(draft, null, protectForeign = true, expectedLocation = any(), expectedFileName = any(), beforeCommit = any())
    }
  }

  private fun draft(
    fingerprint: String,
    books: Int = 2,
    settings: Int = 0,
  ): WebDavBackupDraft = WebDavBackupDraft(
    bytes = "complete backup bytes".toByteArray(),
    bookCount = books,
    settingsCount = settings,
    fingerprint = fingerprint,
    deviceId = "this-install",
  )
}
