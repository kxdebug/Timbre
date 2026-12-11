package voice.features.webdav

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import app.cash.molecule.RecompositionMode
import app.cash.molecule.launchMolecule
import app.cash.turbine.test
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class WebDavBackupMessageTest {

  @Test
  @Config(qualifiers = "zh-rCN")
  fun `backup success describes the number of settings in Chinese`() {
    assertMessage(
      WebDavBackupUiState.BackupDone(books = 7, server = "fm", label = null, settings = 15),
      "已备份 7 本 → fm · 已备份 15 项设置",
    )
  }

  @Test
  @Config(qualifiers = "en")
  fun `backup success describes the number of settings in English`() {
    assertMessage(
      WebDavBackupUiState.BackupDone(books = 7, server = "fm", label = null, settings = 15),
      "Backed up 7 → fm · 15 settings backed up",
    )
  }

  @Test
  @Config(qualifiers = "zh-rCN")
  fun `backup success omits settings when none were backed up`() {
    assertMessage(
      WebDavBackupUiState.BackupDone(books = 7, server = "fm", label = null),
      "已备份 7 本 → fm",
    )
  }

  private fun assertMessage(
    state: WebDavBackupUiState,
    expected: String,
  ) = runTest {
    val context = RuntimeEnvironment.getApplication()
    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      var message: String? = null
      CompositionLocalProvider(
        LocalContext provides context,
        LocalConfiguration provides context.resources.configuration,
      ) {
        message = webDavBackupMessage(state)
      }
      message
    }.test {
      assertEquals(expected, awaitItem())
    }
  }
}
