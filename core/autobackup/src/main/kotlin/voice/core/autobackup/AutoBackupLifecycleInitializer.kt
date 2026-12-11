package voice.core.autobackup

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import voice.core.initializer.AppInitializer
import voice.core.playback.playstate.PlayStateManager
import voice.core.webdav.WebDavAutoBackupRunner
import voice.core.webdav.WebDavAutoBackupSettings

/**
 * Bridges process lifecycle and playback state into one durable WorkManager
 * request. Android has no reliable process-exit callback, so background entry
 * is the lifecycle boundary; a force-stop or kill before that boundary cannot
 * be observed and is intentionally not promised as an automatic backup.
 */
@ContributesIntoSet(AppScope::class)
@Inject
public class AutoBackupLifecycleInitializer(
  private val scheduler: AutoBackupWorkScheduler,
  private val runner: WebDavAutoBackupRunner,
  private val playStateManager: PlayStateManager,
  private val scope: CoroutineScope,
) : AppInitializer {

  private var lifecycle: Lifecycle? = null
  private var settingsInitialized = false

  override fun onAppStart(application: Application) {
    val processLifecycle = ProcessLifecycleOwner.get().lifecycle
    lifecycle = processLifecycle
    processLifecycle.addObserver(ProcessObserver())

    runner.settings()
      .distinctUntilChanged()
      .onEach(::settingsChanged)
      .launchIn(scope)

    playStateManager.playStateFlow
      .drop(1)
      .distinctUntilChanged()
      .filter { it == PlayStateManager.PlayState.Paused }
      .onEach { requestPauseSchedule() }
      .launchIn(scope)
  }

  private suspend fun settingsChanged(settings: WebDavAutoBackupSettings) {
    val initialEmission = !settingsInitialized
    settingsInitialized = true
    if (initialEmission && settings.enabled) {
      scheduler.migrateLegacyNetworkConstraint()
      return
    }
    val decision = AutoBackupPolicy.decide(
      enabled = settings.enabled,
      appInForeground = isForeground(),
      trigger = AutoBackupTrigger.SettingsChanged,
      initialSettingsEmission = initialEmission,
    )
    when (decision.action) {
      AutoBackupAction.Cancel -> scheduler.cancel()
      AutoBackupAction.EnqueueReplace -> scheduler.schedule(replace = true)
      AutoBackupAction.Ignore,
      AutoBackupAction.EnqueueKeep,
      -> Unit
    }
  }

  private fun requestPauseSchedule() {
    if (isForeground()) return
    val decision = AutoBackupPolicy.decide(
      enabled = true,
      appInForeground = false,
      trigger = AutoBackupTrigger.PlaybackPaused,
    )
    if (decision.action != AutoBackupAction.EnqueueReplace) return
    scope.launch {
      // The request is enqueued now; WorkManager owns the debounce window, so
      // process death cannot lose the trigger.
      scheduler.schedule(
        replace = true,
        initialDelayMillis = decision.initialDelayMillis,
      )
    }
  }

  private fun isForeground(): Boolean {
    return lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) ?: true
  }

  private inner class ProcessObserver : DefaultLifecycleObserver {
    override fun onStart(owner: LifecycleOwner) {
      // Existing WorkManager work is deliberately retained for restart recovery;
      // only the foreground check on a new trigger suppresses app-switch churn.
    }

    override fun onStop(owner: LifecycleOwner) {
      val decision = AutoBackupPolicy.decide(
        enabled = true,
        appInForeground = false,
        trigger = AutoBackupTrigger.AppBackground,
      )
      scope.launch {
        // Enqueue immediately with the short debounce represented as WorkManager
        // initial delay. This survives a process kill after onStop.
        scheduler.schedule(
          replace = false,
          initialDelayMillis = decision.initialDelayMillis,
        )
      }
    }
  }
}
