package voice.core.autobackup

internal enum class AutoBackupTrigger {
  AppBackground,
  PlaybackPaused,
  SettingsChanged,
}

internal enum class AutoBackupAction {
  Ignore,
  Cancel,
  EnqueueKeep,
  EnqueueReplace,
}

internal data class AutoBackupDecision(
  val action: AutoBackupAction,
  val initialDelayMillis: Long = 0L,
)

/** Pure lifecycle decisions kept separate from Android lifecycle and WorkManager APIs. */
internal object AutoBackupPolicy {
  const val STOP_DEBOUNCE_MS = 1_500L
  const val PAUSE_DEBOUNCE_MS = 1_000L

  fun decide(
    enabled: Boolean,
    appInForeground: Boolean,
    trigger: AutoBackupTrigger,
    initialSettingsEmission: Boolean = false,
  ): AutoBackupDecision {
    if (!enabled) return AutoBackupDecision(AutoBackupAction.Cancel)
    if (initialSettingsEmission) return AutoBackupDecision(AutoBackupAction.Ignore)
    if (appInForeground && trigger == AutoBackupTrigger.SettingsChanged) {
      return AutoBackupDecision(AutoBackupAction.Cancel)
    }
    if (appInForeground) return AutoBackupDecision(AutoBackupAction.Ignore)
    return when (trigger) {
      AutoBackupTrigger.AppBackground ->
        AutoBackupDecision(AutoBackupAction.EnqueueKeep, STOP_DEBOUNCE_MS)
      AutoBackupTrigger.PlaybackPaused ->
        AutoBackupDecision(AutoBackupAction.EnqueueReplace, PAUSE_DEBOUNCE_MS)
      AutoBackupTrigger.SettingsChanged ->
        AutoBackupDecision(AutoBackupAction.EnqueueReplace)
    }
  }

  fun shouldSchedule(
    enabled: Boolean,
    appInForeground: Boolean,
    trigger: AutoBackupTrigger,
  ): Boolean = decide(enabled, appInForeground, trigger).action.let {
    it == AutoBackupAction.EnqueueKeep || it == AutoBackupAction.EnqueueReplace
  }

  fun shouldCancel(enabled: Boolean): Boolean = decide(
    enabled = enabled,
    appInForeground = false,
    trigger = AutoBackupTrigger.SettingsChanged,
  ).action == AutoBackupAction.Cancel
}
