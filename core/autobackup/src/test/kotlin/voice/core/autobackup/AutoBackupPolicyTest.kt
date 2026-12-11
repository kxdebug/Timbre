package voice.core.autobackup

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AutoBackupPolicyTest {

  @Test
  fun initialEnabledSettingsEmissionDoesNotReplaceDurableWork() {
    assertEquals(
      AutoBackupDecision(AutoBackupAction.Ignore),
      AutoBackupPolicy.decide(
        enabled = true,
        appInForeground = false,
        trigger = AutoBackupTrigger.SettingsChanged,
        initialSettingsEmission = true,
      ),
    )
  }

  @Test
  fun initialDisabledSettingsEmissionCancelsStaleWork() {
    assertEquals(
      AutoBackupDecision(AutoBackupAction.Cancel),
      AutoBackupPolicy.decide(
        enabled = false,
        appInForeground = false,
        trigger = AutoBackupTrigger.SettingsChanged,
        initialSettingsEmission = true,
      ),
    )
  }

  @Test
  fun backgroundEntryKeepsExistingRequestAndDebouncesInsideWorkManager() {
    assertEquals(
      AutoBackupDecision(
        AutoBackupAction.EnqueueKeep,
        AutoBackupPolicy.STOP_DEBOUNCE_MS,
      ),
      AutoBackupPolicy.decide(
        enabled = true,
        appInForeground = false,
        trigger = AutoBackupTrigger.AppBackground,
      ),
    )
  }

  @Test
  fun pauseReplacesOlderRequestToCaptureFinalPosition() {
    assertEquals(
      AutoBackupDecision(
        AutoBackupAction.EnqueueReplace,
        AutoBackupPolicy.PAUSE_DEBOUNCE_MS,
      ),
      AutoBackupPolicy.decide(
        enabled = true,
        appInForeground = false,
        trigger = AutoBackupTrigger.PlaybackPaused,
      ),
    )
  }

  @Test
  fun settingsChangeReplacesBackgroundWorkAndCancelsStaleForegroundConstraints() {
    assertEquals(
      AutoBackupDecision(AutoBackupAction.EnqueueReplace),
      AutoBackupPolicy.decide(
        enabled = true,
        appInForeground = false,
        trigger = AutoBackupTrigger.SettingsChanged,
      ),
    )
    assertEquals(
      AutoBackupDecision(AutoBackupAction.Cancel),
      AutoBackupPolicy.decide(
        enabled = true,
        appInForeground = true,
        trigger = AutoBackupTrigger.SettingsChanged,
      ),
    )
  }

  @Test
  fun initialForegroundSettingsReadKeepsDurableWorkUntilAnActualEdit() {
    assertEquals(
      AutoBackupAction.Ignore,
      AutoBackupPolicy.decide(
        enabled = true,
        appInForeground = true,
        trigger = AutoBackupTrigger.SettingsChanged,
        initialSettingsEmission = true,
      ).action,
    )
    assertEquals(
      AutoBackupAction.Cancel,
      AutoBackupPolicy.decide(
        enabled = true,
        appInForeground = true,
        trigger = AutoBackupTrigger.SettingsChanged,
      ).action,
    )
  }

  @Test
  fun foregroundConfigurationEditCancelsOlderRequestBeforeBackgroundEnqueuesAgain() {
    val originalBackgroundRequest = AutoBackupPolicy.decide(
      enabled = true,
      appInForeground = false,
      trigger = AutoBackupTrigger.AppBackground,
    )
    val foregroundPreferenceEdit = AutoBackupPolicy.decide(
      enabled = true,
      appInForeground = true,
      trigger = AutoBackupTrigger.SettingsChanged,
    )
    val nextBackgroundRequest = AutoBackupPolicy.decide(
      enabled = true,
      appInForeground = false,
      trigger = AutoBackupTrigger.AppBackground,
    )

    assertEquals(AutoBackupAction.EnqueueKeep, originalBackgroundRequest.action)
    assertEquals(AutoBackupAction.Cancel, foregroundPreferenceEdit.action)
    assertEquals(AutoBackupAction.EnqueueKeep, nextBackgroundRequest.action)
    assertEquals(AutoBackupPolicy.STOP_DEBOUNCE_MS, nextBackgroundRequest.initialDelayMillis)
  }

  @Test
  fun disabledAlwaysCancelsAndForegroundSuppressesNewUploads() {
    for (trigger in AutoBackupTrigger.entries) {
      assertEquals(
        AutoBackupAction.Cancel,
        AutoBackupPolicy.decide(
          enabled = false,
          appInForeground = false,
          trigger = trigger,
        ).action,
      )
      assertEquals(
        if (trigger == AutoBackupTrigger.SettingsChanged) AutoBackupAction.Cancel else AutoBackupAction.Ignore,
        AutoBackupPolicy.decide(
          enabled = true,
          appInForeground = true,
          trigger = trigger,
        ).action,
      )
    }
    assertTrue(
      AutoBackupPolicy.shouldSchedule(
        enabled = true,
        appInForeground = false,
        trigger = AutoBackupTrigger.AppBackground,
      ),
    )
    assertFalse(
      AutoBackupPolicy.shouldSchedule(
        enabled = false,
        appInForeground = false,
        trigger = AutoBackupTrigger.AppBackground,
      ),
    )
  }
}
