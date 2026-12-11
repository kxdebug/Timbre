package voice.core.sleeptimer

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import voice.core.data.sleeptimer.SleepTimerPreference
import voice.core.playback.playstate.PlayStateManager
import voice.core.sleeptimer.impl.MemoryDataStore
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.TimeZone
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AutoEnableSleepTimerZoneRegressionTest {
  @Test
  fun SV02_sameInitializerUsesNewNightTimeZoneOnTheNextPlay() = withProcessZone("UTC") {
    runTest {
      val state = PlayStateManager()
      val timer = RecordingSleepTimer()
      val capturedClock = Clock.fixed(INSTANT, ZoneId.systemDefault())
      val subject = AutoEnableSleepTimer(
        MemoryDataStore(SleepTimerPreference.Default.copy(autoSleepTimerEnabled = true)),
        state,
        timer,
        capturedClock,
        mockk(relaxed = true),
        backgroundScope,
      )
      subject.onAppStart(ApplicationProvider.getApplicationContext<Application>())
      runCurrent()
      state.playState = PlayStateManager.PlayState.Playing
      runCurrent()
      assertTrue(timer.enabledModes.isEmpty(), "UTC 15:00 is outside the local night window")
      state.playState = PlayStateManager.PlayState.Paused
      runCurrent()
      TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))
      state.playState = PlayStateManager.PlayState.Playing
      runCurrent()
      println(
        "SV02 real initializer oldClockZone=${capturedClock.zone} processZone=${ZoneId.systemDefault()} instant=${capturedClock.instant()} calls=${timer.enabledModes}",
      )
      assertEquals(
        listOf<SleepTimerMode>(SleepTimerMode.TimedWithDefault),
        timer.enabledModes,
        "the same initializer must use current local 23:00 after a process-zone change",
      )
      assertTrue(timer.state.value.enabled)
    }
  }

  @Test
  fun SV02_sameInitializerDoesNotEnableAtNewDayTimeZone() = withProcessZone("Asia/Shanghai") {
    runTest {
      val state = PlayStateManager()
      val timer = RecordingSleepTimer()
      val capturedClock = Clock.fixed(INSTANT, ZoneId.systemDefault())
      val subject = AutoEnableSleepTimer(
        MemoryDataStore(SleepTimerPreference.Default.copy(autoSleepTimerEnabled = true)),
        state,
        timer,
        capturedClock,
        mockk(relaxed = true),
        backgroundScope,
      )
      subject.onAppStart(ApplicationProvider.getApplicationContext<Application>())
      runCurrent()
      state.playState = PlayStateManager.PlayState.Playing
      runCurrent()
      assertEquals(1, timer.enabledModes.size, "Shanghai 23:00 must enable before changing zones")
      timer.disable()
      state.playState = PlayStateManager.PlayState.Paused
      runCurrent()
      TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
      state.playState = PlayStateManager.PlayState.Playing
      runCurrent()
      println(
        "SV02 real initializer oldClockZone=${capturedClock.zone} processZone=${ZoneId.systemDefault()} instant=${capturedClock.instant()} calls=${timer.enabledModes}",
      )
      assertEquals(1, timer.enabledModes.size, "no second enable is allowed at current local 15:00")
      assertFalse(timer.state.value.enabled)
    }
  }

  @Test
  fun controlSV02_sameNightZoneEnablesOnlyAfterLifecycleAndPlay() = withProcessZone("Asia/Shanghai") {
    runTest {
      val state = PlayStateManager()
      val timer = RecordingSleepTimer()
      val subject = AutoEnableSleepTimer(
        MemoryDataStore(SleepTimerPreference.Default.copy(autoSleepTimerEnabled = true)),
        state,
        timer,
        Clock.fixed(INSTANT, ZoneId.systemDefault()),
        mockk(relaxed = true),
        backgroundScope,
      )
      runCurrent()
      assertTrue(timer.enabledModes.isEmpty())
      subject.onAppStart(ApplicationProvider.getApplicationContext<Application>())
      runCurrent()
      assertTrue(timer.enabledModes.isEmpty(), "paused lifecycle startup must not enable a timer")
      state.playState = PlayStateManager.PlayState.Playing
      runCurrent()
      assertEquals(listOf<SleepTimerMode>(SleepTimerMode.TimedWithDefault), timer.enabledModes)
    }
  }

  @Test
  fun controlSV02_disabledPreferenceDoesNotEnableAtNight() = withProcessZone("Asia/Shanghai") {
    runTest {
      val state = PlayStateManager()
      val timer = RecordingSleepTimer()
      val subject = AutoEnableSleepTimer(
        MemoryDataStore(SleepTimerPreference.Default),
        state,
        timer,
        Clock.fixed(INSTANT, ZoneId.systemDefault()),
        mockk(relaxed = true),
        backgroundScope,
      )
      subject.onAppStart(ApplicationProvider.getApplicationContext<Application>())
      runCurrent()
      state.playState = PlayStateManager.PlayState.Playing
      runCurrent()
      assertTrue(timer.enabledModes.isEmpty())
    }
  }

  private class RecordingSleepTimer : SleepTimer {
    val enabledModes = mutableListOf<SleepTimerMode>()
    override val state = MutableStateFlow<SleepTimerState>(SleepTimerState.Disabled)

    override fun enable(mode: SleepTimerMode) {
      enabledModes += mode
      state.value = SleepTimerState.Enabled.WithEndOfChapter
    }

    override fun disable() {
      state.value = SleepTimerState.Disabled
    }
  }

  private fun withProcessZone(
    zone: String,
    block: () -> Unit,
  ) {
    val original = TimeZone.getDefault()
    try {
      TimeZone.setDefault(TimeZone.getTimeZone(zone))
      block()
    } finally {
      TimeZone.setDefault(original)
    }
  }

  private companion object {
    val INSTANT: Instant = Instant.parse("2026-12-07T15:00:00Z")
  }
}
