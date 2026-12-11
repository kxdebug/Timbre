package voice.app

import android.app.Application
import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Job
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.ui.VoiceTheme
import voice.features.webdav.WebDavServersScreen
import voice.features.webdav.WebDavTestOutcome
import voice.navigation.Origin
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import voice.core.strings.R as StringsR

@RunWith(AndroidJUnit4::class)
class WebDavUiTimingRegressionDeviceTest {
  // Match the current device suite's Compose rule, with production coroutine dispatchers.
  @Suppress("DEPRECATION")
  @get:Rule
  val compose = createComposeRule()
  private lateinit var fixture: WebDavUiTimingDeviceFixtures
  private lateinit var context: Context
  private val contentShown = mutableStateOf(true)
  private var screenShown = false

  @Before
  fun prepare() {
    val application: Application = ApplicationProvider.getApplicationContext()
    assertEquals(WEBDAV_TIMING_PACKAGE, application.packageName)
    context = application
    fixture = WebDavUiTimingDeviceFixtures.create(application)
    screenShown = true
    compose.setContent { if (contentShown.value) VoiceTheme { WebDavServersScreen(Origin.Default) } }
  }

  @After
  fun cleanup() {
    try {
      if (screenShown) {
        // Dispose collectors before closing their real DataStore/VM dependencies.
        compose.runOnIdle { contentShown.value = false }
        compose.waitForIdle()
      }
    } finally {
      if (::fixture.isInitialized) fixture.close()
    }
  }

  @Test
  fun ui02_repeatedSaveAcceptsOnlyOneSubmission() {
    val config = fixture.configuration("A")
    open(config)
    val save = fixture.saveGate()
    // Deliver the actual touch burst without waiting for a recomposition between taps.
    val _ = compose.onNodeWithText(text(StringsR.string.webdav_save)).performTouchInput {
      repeat(4) { click() }
    }
    compose.waitUntil(10_000) { save.entered.isCompleted }
    val _ = compose.onNodeWithText(text(StringsR.string.webdav_save)).assertIsNotEnabled()
    assertEquals(1, fixture.saves.calls.get(), "Only one persistence call may enter while the first is gated")
    assertEquals(0, fixture.saves.commits.get())
    save.release()
    awaitOperations()
    assertSaved(config, expectedNames = listOf(config.name), calls = 1, commits = 1)
    fixture.record("WEBDAV-UI-02", mapOf("touches" to 4, "rows" to fixture.persisted().size))
  }

  @Test
  fun control_singleSavePersistsAndClosesItsOwnDialog() {
    val config = fixture.configuration("A")
    open(config)
    val save = fixture.saveGate()
    click(StringsR.string.webdav_save)
    compose.waitUntil(10_000) { save.entered.isCompleted }
    save.release()
    awaitOperations()
    assertSaved(config, expectedNames = listOf(config.name), calls = 1, commits = 1)
    fixture.record("control-single-save", mapOf("rows" to fixture.persisted().size))
  }

  @Test
  fun ui03_oldConnectionSuccessCannotUpdateReopenedDialog() {
    assertOldConnectionIgnored(reopen = true, oldSuccess = true)
  }

  @Test
  fun ui03_oldConnectionFailureCannotUpdateReopenedDialog() {
    assertOldConnectionIgnored(reopen = true, oldSuccess = false)
  }

  @Test
  fun ui03_editingCredentialsInvalidatesPendingConnectionSuccess() {
    assertOldConnectionIgnored(reopen = false, oldSuccess = true)
  }

  @Test
  fun ui03_editingCredentialsInvalidatesPendingConnectionFailure() {
    assertOldConnectionIgnored(reopen = false, oldSuccess = false)
  }

  @Test
  fun ui03_oldSaveSuccessCannotCloseReopenedDialog() {
    assertOldSaveIgnored(fail = false)
  }

  @Test
  fun ui03_oldSaveFailureCannotWriteErrorIntoReopenedDialog() {
    assertOldSaveIgnored(fail = true)
  }

  @Test
  fun control_currentConnectionFailureThenSuccessIsPublished() {
    val first = fixture.configuration("A")
    open(first)
    val failure = fixture.probe(first)
    click(StringsR.string.webdav_test_connection)
    awaitProbe(failure)
    failure.release(false)
    awaitOperations()
    val _ = compose.onNodeWithText(text(StringsR.string.webdav_test_auth_failed)).assertIsDisplayed()
    assertEquals(WebDavTestOutcome.AuthError, fixture.dialog()?.testOutcome)
    val replacement = fixture.configuration("B", changedCredentials = true)
    fill(replacement)
    assertNoOutcome()
    assertCurrentProbeSucceeds(replacement)
    fixture.record("control-current-connection-failure-success", mapOf("failureRequests" to failure.requests.get()))
  }

  @Test
  fun control_currentSaveFailureRemainsOpenAndRetrySucceeds() {
    val config = fixture.configuration("A")
    open(config)
    val failure = fixture.saveGate()
    click(StringsR.string.webdav_save)
    compose.waitUntil(10_000) { failure.entered.isCompleted }
    failure.release(fail = true)
    awaitOperations()
    assertDialog(config)
    val _ = compose.onNodeWithText(text(StringsR.string.webdav_error)).assertIsDisplayed()
    val _ = compose.onNodeWithText(text(StringsR.string.webdav_save)).assertIsEnabled()
    assertEquals(WebDavTestOutcome.SaveError, fixture.dialog()?.testOutcome)
    assertEquals(0, fixture.saves.commits.get())
    fixture.assertNoPlaybackBooks()
    val retry = fixture.saveGate()
    click(StringsR.string.webdav_save)
    compose.waitUntil(10_000) { retry.entered.isCompleted }
    retry.release()
    awaitOperations()
    assertSaved(config, expectedNames = listOf(config.name), calls = 2, commits = 1)
    fixture.record("control-current-save-failure-retry", mapOf("rows" to fixture.persisted().size))
  }

  private fun assertOldConnectionIgnored(
    reopen: Boolean,
    oldSuccess: Boolean,
  ) {
    val old = fixture.configuration("A")
    val current = fixture.configuration("B", changedCredentials = true)
    open(old)
    val oldGate = fixture.probe(old)
    click(StringsR.string.webdav_test_connection)
    awaitProbe(oldGate)
    val oldOperation = fixture.pendingOperation()
    if (reopen) {
      click(StringsR.string.common_dialog_cancel)
      assertNull(fixture.dialog())
      open(current)
    } else {
      fill(current)
    }
    assertDialog(current)
    assertNoOutcome()
    // Keep B idle until A completes, so starting B cannot mask broken invalidation.
    assertTrue(oldOperation.isActive, "The old request must still be pending after reopen/credential editing")
    oldGate.release(oldSuccess)
    awaitOperation(oldOperation)
    assertFalse(oldGate.timedOut, "A timed-out fixture is not an injected stale result")
    assertFalse(oldOperation.isCancelled, "Cancellation cannot substitute for delivery of the late result")
    assertDialog(current)
    assertFalse(assertNotNull(fixture.dialog()).testing, "Late A must not publish a result into idle B")
    assertNoOutcome()
    val _ = compose.onNodeWithText(text(StringsR.string.webdav_test_connection)).assertIsEnabled()
    assertEquals(1, oldGate.requests.get())
    assertCurrentProbeSucceeds(current)
    fixture.record(
      "WEBDAV-UI-03-connection-${if (reopen) "reopen" else "credentials"}-${if (oldSuccess) "success" else "failure"}",
      mapOf(
        "oldOperationCompleted" to oldOperation.isCompleted,
        "oldOperationCancelled" to oldOperation.isCancelled,
        "oldResponseSuccess" to oldSuccess,
        "currentOutcome" to "Success",
      ),
    )
  }

  private fun assertOldSaveIgnored(fail: Boolean) {
    val old = fixture.configuration("A")
    val current = fixture.configuration("B", changedCredentials = true)
    open(old)
    val oldGate = fixture.saveGate()
    click(StringsR.string.webdav_save)
    compose.waitUntil(10_000) { oldGate.entered.isCompleted }
    val oldOperation = fixture.pendingOperation()
    click(StringsR.string.common_dialog_cancel)
    assertNull(fixture.dialog())
    open(current)
    assertTrue(oldOperation.isActive)
    oldGate.release(fail)
    awaitOperation(oldOperation)
    assertFalse(oldOperation.isCancelled)
    assertDialog(current)
    assertNoOutcome()
    val _ = compose.onNodeWithText(text(StringsR.string.webdav_save)).assertIsEnabled()
    assertFalse(assertNotNull(fixture.dialog()).saving)
    assertEquals(if (fail) 0 else 1, fixture.saves.commits.get())
    fixture.assertNoPlaybackBooks()
    // The current dialog must still complete a real save after the ignored old completion.
    val currentGate = fixture.saveGate()
    click(StringsR.string.webdav_save)
    compose.waitUntil(10_000) { currentGate.entered.isCompleted }
    currentGate.release()
    awaitOperations()
    assertSaved(
      current,
      expectedNames = if (fail) listOf(current.name) else listOf(old.name, current.name),
      calls = 2,
      commits = if (fail) 1 else 2,
    )
    fixture.record(
      "WEBDAV-UI-03-save-${if (fail) "failure" else "success"}",
      mapOf(
        "oldOperationCompleted" to oldOperation.isCompleted,
        "oldOperationCancelled" to oldOperation.isCancelled,
        "oldSaveFailed" to fail,
        "currentSavePersisted" to true,
      ),
    )
  }

  private fun assertCurrentProbeSucceeds(config: WebDavUiTimingDeviceFixtures.Configuration) {
    val gate = fixture.probe(config)
    click(StringsR.string.webdav_test_connection)
    awaitProbe(gate)
    gate.release(true)
    awaitOperations()
    assertDialog(config)
    val _ = compose.onNodeWithText(text(StringsR.string.webdav_test_ok)).assertIsDisplayed()
    assertEquals(WebDavTestOutcome.Success, fixture.dialog()?.testOutcome)
    assertFalse(gate.timedOut)
    assertEquals(1, gate.requests.get())
  }

  private fun assertSaved(
    config: WebDavUiTimingDeviceFixtures.Configuration,
    expectedNames: List<String>,
    calls: Int,
    commits: Int,
  ) {
    assertNull(fixture.dialog(), "The current save should close its own dialog")
    assertFalse(exists(field(StringsR.string.webdav_server_name)))
    assertTrue(exists(hasText(config.name)))
    assertEquals(calls, fixture.saves.calls.get())
    assertEquals(commits, fixture.saves.commits.get())
    fixture.assertNoPlaybackBooks()
    val rows = fixture.persisted()
    assertEquals(expectedNames.sorted(), rows.map { it.name }.sorted(), "Read the real server DataStore file after completion")
    val saved = rows.single { it.name == config.name }
    assertEquals(config.url.trimEnd('/'), saved.baseUrl)
    assertEquals(config.username, saved.username)
    assertTrue(saved.encryptedPassword.isNotEmpty())
  }

  private fun assertDialog(config: WebDavUiTimingDeviceFixtures.Configuration) {
    val _ = compose.onNode(field(StringsR.string.webdav_server_name)).assertIsDisplayed()
    assertTrue(exists(field(StringsR.string.webdav_server_name) and hasText(config.name)))
    assertTrue(exists(field(StringsR.string.webdav_server_url) and hasText(config.url)))
    assertTrue(exists(field(StringsR.string.webdav_server_username) and hasText(config.username)))
    val dialog = assertNotNull(fixture.dialog())
    assertEquals(config.name, dialog.name)
    assertEquals(config.url, dialog.url)
    assertEquals(config.username, dialog.username)
    assertEquals(config.password, dialog.password)
  }

  private fun assertNoOutcome() {
    assertNull(fixture.dialog()?.testOutcome)
    listOf(
      StringsR.string.webdav_test_ok,
      StringsR.string.webdav_test_range_missing,
      StringsR.string.webdav_test_auth_failed,
      StringsR.string.webdav_test_cert_failed,
      StringsR.string.webdav_test_network_failed,
      StringsR.string.webdav_test_invalid_address,
      StringsR.string.webdav_error,
    ).forEach { assertFalse(exists(hasText(text(it))), "Stale outcome text must not appear") }
  }

  private fun open(config: WebDavUiTimingDeviceFixtures.Configuration) {
    val _ = compose.onNodeWithContentDescription(text(StringsR.string.webdav_server_add)).performClick()
    fill(config)
  }

  private fun fill(config: WebDavUiTimingDeviceFixtures.Configuration) {
    replace(StringsR.string.webdav_server_name, config.name)
    replace(StringsR.string.webdav_server_url, config.url)
    replace(StringsR.string.webdav_server_username, config.username)
    replace(StringsR.string.webdav_server_password, config.password)
  }

  private fun replace(
    label: Int,
    value: String,
  ) {
    compose.onNode(field(label)).performTextReplacement(value)
  }
  private fun click(resource: Int) {
    val _ = compose.onNodeWithText(text(resource)).performClick()
  }
  private fun field(label: Int): SemanticsMatcher = hasSetTextAction() and hasText(text(label))
  private fun text(resource: Int): String = context.getString(resource)
  private fun exists(matcher: SemanticsMatcher): Boolean = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
  private fun awaitProbe(gate: WebDavUiTimingDeviceFixtures.ProbeGate) {
    compose.waitUntil(10_000) { gate.arrived.count == 0L }
    assertFalse(gate.timedOut)
  }
  private fun awaitOperation(operation: Job) {
    compose.waitUntil(10_000) { operation.isCompleted }
    compose.waitForIdle()
  }
  private fun awaitOperations() {
    compose.waitUntil(10_000) { fixture.operationsDone() }
    compose.waitForIdle()
  }
}
