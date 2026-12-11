package voice.app

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.ui.VoiceTheme
import voice.features.webdav.WebDavServersScreen
import voice.navigation.Origin
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import voice.core.strings.R as StringsR

@RunWith(AndroidJUnit4::class)
class WebDavUiRegressionDeviceTest {
  // Keep baseline coroutine scheduling for the unchanged red/fixed UI replay.
  @Suppress("DEPRECATION")
  @get:Rule
  val compose = createComposeRule()

  private lateinit var context: Context
  private lateinit var fixture: WebDavUiDeviceFixtures
  private var screenShown = false
  private var saveRequested = false

  @Before
  fun prepare() {
    context = ApplicationProvider.getApplicationContext()
    assertEquals(WEBDAV_UI_VALIDATION_PACKAGE, context.packageName)
    fixture = WebDavUiDeviceFixtures(context)
  }

  @After
  fun cleanup() {
    try {
      if (screenShown) {
        val cancel = text(StringsR.string.common_dialog_cancel)
        if (exists(hasText(cancel))) compose.onNodeWithText(cancel).performClick()
        if (saveRequested && exists(hasText(fixture.serverName))) {
          compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(fixture.serverName))
          compose.onNode(
            hasContentDescription(text(StringsR.string.webdav_server_delete)) and hasAnyAncestor(hasText(fixture.serverName)),
          ).performClick()
          compose.onNodeWithText(text(StringsR.string.webdav_delete)).performClick()
          compose.waitUntil(10_000L) { !exists(hasText(fixture.serverName)) }
        }
      }
    } finally {
      if (::fixture.isInitialized) fixture.close()
    }
  }

  @Test
  fun ui01_passwordHasSensitiveSemantics() {
    openNewServer()
    enter(StringsR.string.webdav_server_password, fixture.password)
    val config = compose.onNode(field(StringsR.string.webdav_server_password)).fetchSemanticsNode().config
    val sensitive = config.contains(SemanticsProperties.Password)
    val displayed = config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()
    fixture.record(
      "WEBDAV-UI-01-semantics",
      mapOf(
        "passwordSemantics" to sensitive,
        "displayEqualsSyntheticPassword" to (displayed == fixture.password),
        "displayCharacterCount" to displayed.length,
      ),
    )

    assertTrue(sensitive, "The real WebDAV password field is missing password semantics")
  }

  @Test
  fun ui01_passwordIsMaskedByDefault() {
    openNewServer()
    enter(StringsR.string.webdav_server_password, fixture.password)
    val config = compose.onNode(field(StringsR.string.webdav_server_password)).fetchSemanticsNode().config
    val displayed = config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()
    fixture.record(
      "WEBDAV-UI-01-mask",
      mapOf(
        "passwordSemantics" to config.contains(SemanticsProperties.Password),
        "displayEqualsSyntheticPassword" to (displayed == fixture.password),
        "displayCharacterCount" to displayed.length,
      ),
    )

    assertTrue(displayed.isNotEmpty(), "The password fixture must be entered before checking masking")
    assertNotEquals(fixture.password, displayed, "The real password field displays the complete password by default")
  }

  @Test
  fun ui04_editWithBlankPasswordTestsTheSavedCredentials() {
    fixture.verifyServerWithExplicitPassword()
    openNewServer()
    fillConfiguration()
    saveRequested = true
    compose.onNodeWithText(text(StringsR.string.webdav_save)).performClick()
    compose.waitUntil(10_000L) { !exists(field(StringsR.string.webdav_server_name)) && exists(hasScrollToNodeAction()) }
    compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(fixture.serverName))
    compose.onNodeWithText(fixture.serverName).performClick()
    val password = compose.onNode(field(StringsR.string.webdav_server_password_keep))
      .fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()
    assertEquals("", password, "Editing must not return the saved plaintext password to UI state")

    fixture.phase = "edit-with-blank-password"
    compose.onNodeWithText(text(StringsR.string.webdav_test_connection)).performClick()
    val outcome = awaitConnectionOutcome()
    fixture.record(
      "WEBDAV-UI-04",
      mapOf(
        "explicitPasswordControlPassed" to true,
        "passwordFieldWasEmpty" to password.isEmpty(),
        "outcome" to outcome,
        "expectedOutcome" to text(StringsR.string.webdav_test_ok),
      ),
    )

    assertEquals(
      text(StringsR.string.webdav_test_ok),
      outcome,
      "Leaving the edit password blank must test the retained server credential",
    )
  }

  @Test
  fun control_explicitPasswordConnectionSucceeds() {
    fixture.verifyServerWithExplicitPassword()
    openNewServer()
    fillConfiguration()
    fixture.phase = "new-dialog-explicit-password"
    compose.onNodeWithText(text(StringsR.string.webdav_test_connection)).performClick()
    val outcome = awaitConnectionOutcome()
    fixture.record("control-explicit-password", mapOf("outcome" to outcome))

    assertEquals(text(StringsR.string.webdav_test_ok), outcome)
  }

  private fun showScreen() {
    compose.setContent { VoiceTheme { WebDavServersScreen(Origin.Default) } }
    screenShown = true
  }

  private fun openNewServer() {
    showScreen()
    compose.onNodeWithContentDescription(text(StringsR.string.webdav_server_add)).performClick()
  }

  private fun fillConfiguration() {
    enter(StringsR.string.webdav_server_name, fixture.serverName)
    enter(StringsR.string.webdav_server_url, fixture.baseUrl)
    enter(StringsR.string.webdav_server_username, fixture.username)
    enter(StringsR.string.webdav_server_password, fixture.password)
  }

  private fun enter(
    label: Int,
    value: String,
  ) {
    compose.onNode(field(label)).performTextInput(value)
  }

  private fun field(label: Int): SemanticsMatcher = hasSetTextAction() and hasText(text(label))

  private fun text(resource: Int): String = context.getString(resource)

  private fun exists(matcher: SemanticsMatcher): Boolean = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

  private fun awaitConnectionOutcome(): String {
    val outcomes = listOf(
      StringsR.string.webdav_test_ok,
      StringsR.string.webdav_test_range_missing,
      StringsR.string.webdav_test_auth_failed,
      StringsR.string.webdav_test_cert_failed,
      StringsR.string.webdav_test_network_failed,
      StringsR.string.webdav_test_invalid_address,
      StringsR.string.webdav_error,
    ).map(::text)
    compose.waitUntil(15_000L) { outcomes.any { exists(hasText(it)) } }
    return outcomes.single { compose.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() }
  }
}
