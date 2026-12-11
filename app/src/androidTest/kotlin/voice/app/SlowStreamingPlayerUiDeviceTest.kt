package voice.app

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.datastore.core.DataStore
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.common.rootGraphAs
import voice.core.data.BookId
import voice.core.featureflag.FeatureFlag
import voice.core.featureflag.FeatureFlagValue
import voice.core.featureflag.KioskModeFeatureFlagQualifier
import voice.core.online.OnlinePlaybackCatalog
import voice.core.online.OnlinePreloadSettings
import voice.core.online.OnlinePreloadSettingsStore
import voice.core.online.OnlineSourceBaseUrlStore
import voice.core.online.OnlineSourceCredentialStore
import voice.core.online.OnlineSourceEnabledStore
import voice.core.online.OnlineSourceService
import voice.core.online.OnlineSourceTokenStore
import voice.core.online.OnlineUri
import voice.core.playback.PlayerController
import voice.core.playback.playstate.PlayStateManager
import voice.core.ui.VoiceTheme
import voice.features.playbackScreen.BookPlayScreen
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertTrue
import voice.core.strings.R as StringsR

@RunWith(AndroidJUnit4::class)
class SlowStreamingPlayerUiDeviceTest {
  @get:Rule val compose = createComposeRule()

  @Inject lateinit var player: PlayerController

  @Inject lateinit var catalog: OnlinePlaybackCatalog

  @Inject lateinit var service: OnlineSourceService

  @Inject lateinit var manager: PlayStateManager
  @field:[Inject OnlineSourceEnabledStore] lateinit var enabled: DataStore<Boolean>
  @field:[Inject OnlineSourceBaseUrlStore] lateinit var base: DataStore<String>
  @field:[Inject OnlineSourceCredentialStore] lateinit var credential: DataStore<String>
  @field:[Inject OnlineSourceTokenStore] lateinit var token: DataStore<String>
  @field:[Inject OnlinePreloadSettingsStore] lateinit var preload: DataStore<OnlinePreloadSettings>
  @field:[Inject KioskModeFeatureFlagQualifier] lateinit var kiosk: FeatureFlag<Boolean>

  private val context: Context get() = ApplicationProvider.getApplicationContext()
  private var controller: MediaController? = null
  private var visible by mutableStateOf(true)
  private var shown = false
  private var oldEnabled = false
  private var oldBase = ""
  private var oldCredential = ""
  private var oldToken = ""
  private var oldPreload: OnlinePreloadSettings? = null
  private var oldKiosk: FeatureFlagValue<Boolean>? = null

  @Before
  fun prepare(): Unit = runBlocking {
    PlaybackDeviceFixtures.assertIsolated(context)
    rootGraphAs<TestGraph>().inject(this@SlowStreamingPlayerUiDeviceTest)
    oldEnabled = enabled.data.first()
    oldBase = base.data.first()
    oldCredential = credential.data.first()
    oldToken = token.data.first()
    oldPreload = preload.data.first()
    oldKiosk = kiosk.flow.first()
    kiosk.overwrite(false)
    val _ = preload.updateData { it.copy(enabled = false) }
  }

  @After
  fun cleanup() {
    if (shown) {
      compose.runOnIdle { visible = false }
      compose.waitForIdle()
    }
    runBlocking {
      withContext(Dispatchers.Main.immediate) {
        controller?.let { connected ->
          if (connected.isConnected) {
            connected.pause()
            connected.clearMediaItems()
          }
        }
      }
      if (::enabled.isInitialized) {
        val _ = enabled.updateData { oldEnabled }
        val _ = base.updateData { oldBase }
        val _ = credential.updateData { oldCredential }
        val _ = token.updateData { oldToken }
        oldPreload?.let { previous -> val _ = preload.updateData { previous } }
        oldKiosk?.let { previous -> if (previous.isOverridden) kiosk.overwrite(previous.value) else kiosk.clearOverwrite() }
      }
    }
  }

  @Test
  fun pui02ResolvedRealNetworkBufferingKeepsPauseAndShowsTheWaitingRing(): Unit = runBlocking {
    val requested = CountDownLatch(1)
    val release = CountDownLatch(1)
    val media = File(
      android.net.Uri.parse(
        PlaybackDeviceFixtures.localBook(context, "pui02-media-${SystemClock.elapsedRealtime()}", 1).currentChapter.id.value,
      ).path!!,
    ).readBytes()
    MockWebServer().use { server ->
      server.dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          val path = request.url.encodedPath
          return when {
            path.endsWith("/audio") -> MockResponse.Builder().code(200)
              .addHeader("Content-Type", "application/json")
              .body("""{"success":true,"url":"${server.url("/held.wav")}"}""").build()
            path.endsWith("/login") -> MockResponse.Builder().code(200)
              .addHeader("Content-Type", "application/json").body("""{"success":true,"token":"pui02-device"}""").build()
            path == "/held.wav" -> {
              requested.countDown()
              val _ = release.await(20, TimeUnit.SECONDS)
              MockResponse.Builder().code(200).addHeader("Content-Type", "audio/wav").body(Buffer().write(media)).build()
            }
            else -> MockResponse.Builder().code(404).build()
          }
        }
      }
      server.start()
      try {
        val _ = enabled.updateData { true }
        val _ = base.updateData { server.url("/").toString().trimEnd('/') }
        val _ = credential.updateData { "pui02-device" }
        val _ = token.updateData { "pui02-device" }
        val online = PlaybackDeviceFixtures.onlineBook("pui02-buffer-${SystemClock.elapsedRealtime()}", listOf("held"), 180)
        service.addToShelf(online)
        val id = BookId(OnlineUri.buildBookUri(online.source, online.bookId))
        val book = checkNotNull(catalog.book(id))
        withContext(Dispatchers.Main.immediate) {
          player.playBook(book, autoPlay = true)
          controller = player.awaitConnect()
        }
        assertTrue(
          withContext(Dispatchers.IO) {
            requested.await(5, TimeUnit.SECONDS)
          },
          "PUI02 prerequisite: actual media HTTP request reached the held response",
        )
        withTimeout(5_000) {
          while (!bufferingWithIntent() || id.value in catalog.resolvingBooks.value) delay(25)
        }
        compose.setContent { VoiceTheme { if (visible) BookPlayScreen(id) } }
        shown = true
        delay(900)
        assertTrue(
          bufferingWithIntent() && id.value !in catalog.resolvingBooks.value,
          "PUI02 prerequisite: real resolved stream stays BUFFERING, nonempty and playWhenReady=true",
        )
        Log.i(
          TAG,
          "PUI02 actual network held; requested=true actualPlaying=false manager=${manager.playState} buffering=${manager.buffering} elapsed=${SystemClock.elapsedRealtime()}",
        )
        compose.onNodeWithContentDescription(context.getString(StringsR.string.playback_action_pause)).assertExists()
        compose.onNode(waitingRing()).assertExists()
        compose.onNodeWithContentDescription(context.getString(StringsR.string.playback_action_pause)).performClick()
        withTimeout(5_000) { while (withContext(Dispatchers.Main.immediate) { checkNotNull(controller).playWhenReady }) delay(25) }
        compose.waitUntil(5_000) { compose.onAllNodes(waitingRing()).fetchSemanticsNodes().isEmpty() }
        Log.i(TAG, "PUI02 real pause click cleared playback intent and waiting ring")
      } finally {
        release.countDown()
      }
    }
  }

  private suspend fun bufferingWithIntent(): Boolean = withContext(Dispatchers.Main.immediate) {
    val connected = checkNotNull(controller)
    connected.currentMediaItem != null && connected.playbackState == Player.STATE_BUFFERING && connected.playWhenReady &&
      !connected.isPlaying &&
      manager.playState == PlayStateManager.PlayState.Playing && manager.buffering
  }

  private fun waitingRing(): SemanticsMatcher =
    SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate)

  private companion object {
    const val TAG = "SlowStreamingPlayerUi"
  }
}
