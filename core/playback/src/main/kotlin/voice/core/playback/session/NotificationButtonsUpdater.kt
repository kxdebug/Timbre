@file:Suppress("UnstableApiUsage")

package voice.core.playback.session

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import voice.core.data.store.NotificationChapterButtonsStore
import voice.core.logging.api.Logger
import voice.core.playback.di.PlaybackScope

/**
 * Keeps the media notification buttons in sync with the user's choice.
 *
 * The session is built with the default (seek) pair, so a missing or default
 * setting never changes the notification for existing users. Every change -
 * including the first value read after the service starts - is applied through
 * [MediaLibrarySession.setMediaButtonPreferences], which also refreshes an
 * already visible notification.
 */
@SingleIn(PlaybackScope::class)
@Inject
class NotificationButtonsUpdater(
  private val session: MediaLibrarySession,
  private val context: Context,
  @NotificationChapterButtonsStore
  private val store: DataStore<Boolean>,
  private val scope: CoroutineScope,
) {

  @Volatile
  private var started = false

  fun start() {
    if (started) return
    started = true
    scope.launch {
      store.data
        // A read failure must not take the updater down silently: keep the
        // notification on its last known pair instead of crashing the scope.
        .catch { Logger.w(it, "Could not read the notification button preference") }
        .collect { chapterButtons ->
          // The service can release the session while this collector is still
          // alive (release runs before the scope is cancelled), so an update
          // racing the teardown must not crash the process.
          runCatching {
            session.setMediaButtonPreferences(
              notificationButtonPreferences(context = context, chapterButtons = chapterButtons),
            )
          }.onFailure { Logger.w(it, "Could not apply the notification button preference") }
        }
    }
  }
}
