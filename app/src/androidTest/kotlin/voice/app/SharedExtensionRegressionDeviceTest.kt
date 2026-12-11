package voice.app

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.extension.ExtensionInstallException
import voice.core.online.OnlineBook
import voice.core.ui.VoiceTheme
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import voice.core.strings.R as StringsR

/** Real production dialog and uninstall action with isolated Android stores and QuickJS. */
@RunWith(AndroidJUnit4::class)
class SharedExtensionRegressionDeviceTest {
  @get:Rule
  val compose = createComposeRule()

  private lateinit var fixture: SharedExtensionDeviceFixtures
  private var visible by mutableStateOf(true)
  private var contentShown = false

  @Before
  fun assertIsolatedPackage() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    assertEquals(ExtensionDeviceFixtures.VALIDATION_APP_ID, context.packageName)
  }

  @After
  fun cleanup() {
    try {
      if (contentShown) {
        compose.runOnIdle { visible = false }
        compose.waitForIdle()
      }
    } finally {
      if (::fixture.isInitialized) fixture.close()
    }
  }

  @Test
  fun SHUI02_installedSourceResolvesAudioOnAndroidQuickJs() {
    fixture = SharedExtensionDeviceFixtures("en")
    val book = installAndResolveControl()
    val persisted = fixture.shelfOnDisk().single()
    assertEquals(book.key, persisted.key)
    assertEquals("c1", persisted.currentChapterId)
    assertEquals(12_000L, persisted.positionMs)
    assertEquals(listOf("c1", "c2"), runBlocking { fixture.chaptersOnDisk(book.key) }.map { it.id })
  }

  @Test
  fun SHUI02_chineseConfirmationWarnsThatRetainedShelfDoesNotGuaranteeOnlineResolution() {
    uninstallAndCheckWarning("zh-CN")
  }

  @Test
  fun SHUI02_englishConfirmationWarnsThatRetainedShelfDoesNotGuaranteeOnlineResolution() {
    uninstallAndCheckWarning("en")
  }

  private fun installAndResolveControl(): OnlineBook = runBlocking {
    withTimeout(20_000) {
      val book = fixture.installAndAddShelf()
      val resolved = fixture.service.resolveDirectUrl(
        SharedExtensionDeviceFixtures.SOURCE,
        book.bookId,
        "c1",
        1,
      )
      fixture.note(
        "installed-audio-control",
        "resolved=$resolved; stage=real Android QuickJS audio; chapter=c1; c2 has never been resolved; no audio network request or decoding",
      )
      assertEquals("https://audio.fixture.invalid/c1.mp3", assertNotNull(resolved).url)
      assertEquals(listOf(SharedExtensionDeviceFixtures.SOURCE), fixture.service.sources().map { it.name })
      book
    }
  }

  private fun uninstallAndCheckWarning(language: String) {
    fixture = SharedExtensionDeviceFixtures(language)
    val book = installAndResolveControl()
    val shelfBytes = fixture.booksFile.readBytes()
    val confirmation = fixture.localeContext.getString(StringsR.string.extensions_uninstall_confirm)
    fixture.listener.requestUninstall(SharedExtensionDeviceFixtures.PACKAGE_ID)
    compose.setContent {
      CompositionLocalProvider(
        LocalContext provides fixture.localeContext,
        LocalConfiguration provides fixture.localeContext.resources.configuration,
        LocalResources provides fixture.localeContext.resources,
      ) {
        VoiceTheme { if (visible) fixture.UninstallDialog() }
      }
    }
    contentShown = true
    compose.waitUntil(5_000) { compose.onAllNodesWithText(confirmation).fetchSemanticsNodes().isNotEmpty() }
    compose.onNodeWithText(confirmation).assertIsDisplayed()
    fixture.note("visible-confirmation", "locale=$language; actual production dialog text=$confirmation")
    fixture.captureDialog()
    val uninstall = fixture.localeContext.getString(StringsR.string.extensions_uninstall)
    compose.onNode(hasText(uninstall) and hasClickAction()).performClick()
    compose.waitUntil(10_000) {
      runBlocking { fixture.manager.installed().isEmpty() } &&
        !fixture.manager.packageDir(SharedExtensionDeviceFixtures.PACKAGE_ID).exists()
    }
    compose.onNodeWithText(confirmation).assertDoesNotExist()

    val unavailable = runBlocking {
      withTimeout(10_000) {
        val fresh = fixture.freshService()
        assertTrue(fresh.sources().isEmpty())
        val retained = assertNotNull(fresh.shelfBook(book.key))
        val disk = fixture.shelfOnDisk().single()
        val retainedChapters = fixture.chaptersOnDisk(book.key)
        val resolution = runCatching {
          fresh.resolveDirectUrl(SharedExtensionDeviceFixtures.SOURCE, book.bookId, "c2", 2)
        }
        fixture.note(
          "after-actual-confirm-click",
          "registry=${fixture.manager.installed()}; packageExists=${fixture.manager.packageDir(
            SharedExtensionDeviceFixtures.PACKAGE_ID,
          ).exists()}; shelf=$retained; diskShelf=$disk; diskChapters=$retainedChapters; unresolvedChapter=c2; freshProvider=true; resolution=${resolution.getOrNull()}; error=${resolution.exceptionOrNull()?.stackTraceToString()}; confirmation=$confirmation",
        )
        assertContentEquals(shelfBytes, fixture.booksFile.readBytes())
        assertEquals(book.key, retained.key)
        assertEquals(book.key, disk.key)
        assertEquals("c1", retained.currentChapterId)
        assertEquals(12_000L, retained.positionMs)
        assertEquals("c1", disk.currentChapterId)
        assertEquals(12_000L, disk.positionMs)
        assertEquals(listOf("c1", "c2"), retainedChapters.map { it.id })
        assertTrue(
          resolution.exceptionOrNull() is ExtensionInstallException,
          "A never-resolved chapter must reach the actual missing-extension guard, observed $resolution",
        )
        assertNotNull(resolution.exceptionOrNull())
      }
    }
    val lower = confirmation.lowercase()
    val warnsResolutionLoss = if (language == "zh-CN") {
      confirmation.contains("在线章节") && confirmation.contains("无法")
    } else {
      lower.contains("online") && (lower.contains("no longer") || lower.contains("unavailable"))
    }
    assertTrue(
      warnsResolutionLoss,
      "SHUI-02: the real uninstall kept the shelf and 12000ms progress, but fresh c2 resolution failed with ${unavailable.message}; the displayed confirmation must explain online resolution/playback loss: $confirmation",
    )
    val describesRetainedRecords = if (language == "zh-CN") {
      confirmation.contains("书架") && confirmation.contains("进度") && confirmation.contains("保留")
    } else {
      lower.contains("shelf") && lower.contains("progress") && lower.contains("kept")
    }
    assertTrue(
      describesRetainedRecords,
      "The confirmation must distinguish retained shelf records and progress from online playback availability: $confirmation",
    )
  }
}
