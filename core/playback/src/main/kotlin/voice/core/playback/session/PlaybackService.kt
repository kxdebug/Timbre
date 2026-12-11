package voice.core.playback.session

import android.content.Intent
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import voice.core.common.rootGraphAs
import voice.core.logging.api.Logger
import voice.core.playback.di.PlaybackGraph
import voice.core.playback.player.VoicePlayer
import voice.core.playback.playstate.PositionUpdater

class PlaybackService : MediaLibraryService() {

  @Inject
  lateinit var session: MediaLibrarySession

  @Inject
  lateinit var scope: CoroutineScope

  @Inject
  lateinit var player: VoicePlayer

  @Inject
  lateinit var positionUpdater: PositionUpdater

  @Inject
  lateinit var voiceNotificationProvider: VoiceMediaNotificationProvider

  @Inject
  lateinit var notificationButtonsUpdater: NotificationButtonsUpdater

  override fun onCreate() {
    super.onCreate()
    rootGraphAs<PlaybackGraph.Provider>()
      .playbackGraphFactory
      .create(this)
      .inject(this)
    setMediaNotificationProvider(voiceNotificationProvider)
    notificationButtonsUpdater.start()
  }

  private var teardownStarted = false

  private fun release() {
    if (teardownStarted) return
    teardownStarted = true
    // Keep the playback dispatcher, but own a fresh parent Job so cancellation
    // of PlaybackScope cannot abandon the final position write.
    val releaseScope = CoroutineScope(scope.coroutineContext.minusKey(Job))
    releaseScope.launch(start = CoroutineStart.UNDISPATCHED) {
      try {
        runCatching { positionUpdater.flushPositionNow() }
          .onFailure { Logger.w(it, "Could not flush the position on release") }
      } finally {
        runCatching { positionUpdater.release() }
          .onFailure { Logger.w(it, "Could not release the position updater") }
        runCatching { player.release() }
          .onFailure { Logger.w(it, "Could not release the player") }
        runCatching { session.release() }
          .onFailure { Logger.w(it, "Could not release the media session") }
        scope.cancel()
        releaseScope.cancel()
      }
    }
  }

  override fun onDestroy() {
    super.onDestroy()
    release()
  }

  /**
   * Best-effort position save when the app is swiped away: onDestroy is not
   * guaranteed on a kill, and the periodic updater may hold minutes of
   * unpersisted progress (notably with experimental playback persistence).
   */
  override fun onTaskRemoved(rootIntent: Intent?) {
    super.onTaskRemoved(rootIntent)
    // Capture the active item before returning, then let the asynchronous
    // catalog/Room writes finish even if the playback scope is cancelled.
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
      withContext(NonCancellable) {
        runCatching { positionUpdater.flushPositionNow() }
          .onFailure { Logger.w(it, "Could not flush the position on task removal") }
      }
    }
  }

  override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
    return session.takeUnless { session ->
      session.invokeIsReleased
    }.also {
      if (it == null) {
        Logger.w("onGetSession returns null because the session is already released")
      }
    }
  }
}

private val MediaSession.invokeIsReleased: Boolean
  get() = try {
    // temporarily checked to debug
    // https://github.com/androidx/media/issues/422
    MediaSession::class.java.getDeclaredMethod("isReleased")
      .apply { isAccessible = true }
      .invoke(this) as Boolean
  } catch (e: Exception) {
    Logger.w(e, "Couldn't check if it's released")
    false
  }
