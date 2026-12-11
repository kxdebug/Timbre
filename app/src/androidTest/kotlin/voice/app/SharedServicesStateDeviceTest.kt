@file:Suppress("UnstableApiUsage")

package voice.app

import android.app.Application
import android.content.Context
import androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import voice.app.SharedServicesStateDeviceFixtures.AutoTimer
import voice.app.SharedServicesStateDeviceFixtures.Components
import voice.app.SharedServicesStateDeviceFixtures.OffloadPlayer
import voice.app.SharedServicesStateDeviceFixtures.SensorRegistrations
import voice.app.SharedServicesStateDeviceFixtures.record
import voice.core.analytics.api.Analytics
import voice.core.common.rootGraphAs
import voice.core.data.repo.BookContentRepo
import voice.core.data.repo.BookRepository
import voice.core.data.repo.BookmarkRepo
import voice.core.data.repo.ChapterRepo
import voice.core.online.OnlinePlaybackCatalog
import voice.core.playback.CurrentBookResolver
import voice.core.playback.session.MediaItemProvider
import java.time.ZoneId
import java.util.TimeZone
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class SharedServicesStateDeviceTest {
  @Inject lateinit var bookRepository: BookRepository

  @Inject lateinit var contentRepo: BookContentRepo

  @Inject lateinit var chapterRepo: ChapterRepo

  @Inject lateinit var catalog: OnlinePlaybackCatalog

  @Inject lateinit var mediaItemProvider: MediaItemProvider

  @Inject lateinit var bookmarkRepo: BookmarkRepo

  @Inject lateinit var currentBookResolver: CurrentBookResolver

  @Inject lateinit var analytics: Analytics

  private val context: Context get() = ApplicationProvider.getApplicationContext()

  @Before
  fun requireIsolatedPackage() {
    SharedServicesStateDeviceFixtures.assertIsolated(context)
  }

  @Test
  fun SHUI01_delayedPersistedTrueReconfiguresTheSameActualExoPlayer(): Unit = runBlocking {
    withOffload(persisted = true, remote = false, eager = false) { fixture ->
      assertFalse(fixture.flag.get(), "SHUI01 gate must withhold the stored override during actual player construction")
      val before = fixture.mode()
      assertEquals(AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED, before, "SHUI01 prerequisite: actual provider used fallback false")
      fixture.openGateAndAwaitOverride(true)
      val after = fixture.awaitModeOrCurrent(AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED)
      record(
        "SHUI01-delayed-true",
        "samePlayer=${System.identityHashCode(
          fixture.player,
        )} factory=${fixture.flag.get()} actualMode=$before->$after expected=${AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED}; real provider and ExoPlayer config, no hardware offload claim",
      )
      assertEquals(
        AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED,
        after,
        "SHUI01 persisted true must reach the actual one-time player consumer after its first read completes",
      )
    }
  }

  @Test
  fun SHUI01_delayedPersistedFalseRevokesRemoteTrueOnTheSameActualExoPlayer(): Unit = runBlocking {
    withOffload(persisted = false, remote = true, eager = false) { fixture ->
      assertTrue(fixture.flag.get(), "SHUI01 reverse gate prerequisite: remote true before stored false")
      val before = fixture.mode()
      assertEquals(AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED, before)
      fixture.openGateAndAwaitOverride(false)
      val after = fixture.awaitModeOrCurrent(AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED)
      record(
        "SHUI01-delayed-false",
        "samePlayer=${System.identityHashCode(
          fixture.player,
        )} factory=${fixture.flag.get()} actualMode=$before->$after expected=${AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED}",
      )
      assertEquals(
        AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED,
        after,
        "SHUI01 a stored false override must revoke the fallback-enabled configuration",
      )
    }
  }

  @Test
  fun controlSHUI01_loadedPersistedTrueConfiguresActualExoPlayer(): Unit = runBlocking {
    withOffload(persisted = true, remote = false, eager = true) { fixture ->
      assertTrue(fixture.flag.get())
      val actual = fixture.mode()
      record("SHUI01-eager-control", "factory=${fixture.flag.get()} actualMode=$actual")
      assertEquals(AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED, actual)
    }
  }

  @Test
  fun controlSHUI01_noOverrideKeepsActualExoPlayerOffloadDisabled(): Unit = runBlocking {
    withOffload(persisted = null, remote = false, eager = false) { fixture ->
      fixture.gate.released.complete(Unit)
      withTimeout(5_000) { fixture.flag.flow.first { !it.isOverridden && !it.value } }
      val actual = fixture.mode()
      record("SHUI01-default-control", "factory=${fixture.flag.get()} actualMode=$actual")
      assertEquals(AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED, actual)
    }
  }

  @Test
  fun SV01_successfulControlledShakeUnregistersTheRealSensorListener(): Unit = runBlocking {
    withSensors { fixture ->
      val (request, detector) = fixture.start(context)
      assertEquals(1, fixture.addedCount(), "SV01 actual registration prerequisite")
      fixture.hearShake(detector)
      withTimeout(5_000) { request.await() }
      val afterSuccess = fixture.addedCount()
      request.cancel()
      val afterCompletedCancel = fixture.addedCount()
      record(
        "SV01-success",
        "afterSuccess=$afterSuccess afterCancelCompleted=$afterCompletedCancel expected=0; controlled listener callback, not physical motion or power measurement",
      )
      assertEquals(0, afterSuccess, "SV01 successful detect must release its actual SensorManager registration")
      assertEquals(0, afterCompletedCancel)
    }
  }

  @Test
  fun SV01_threeSuccessfulDetectionsDoNotAccumulateRealSensorRegistrations(): Unit = runBlocking {
    withSensors { fixture ->
      val observed = mutableListOf<Int>()
      repeat(3) {
        val (request, detector) = fixture.start(context)
        fixture.hearShake(detector)
        withTimeout(5_000) { request.await() }
        observed += fixture.addedCount()
      }
      record("SV01-repeated-success", "registrationDeltas=$observed expected=[0,0,0]")
      assertEquals(listOf(0, 0, 0), observed, "SV01 successive successful reset windows must not retain Seismic listeners")
    }
  }

  @Test
  fun controlSV01_repeatedCancellationUnregistersTheRealSensorListener(): Unit = runBlocking {
    withSensors { fixture ->
      val observed = mutableListOf<Int>()
      repeat(3) {
        val (request, _) = fixture.start(context)
        request.cancelAndJoin()
        observed += fixture.addedCount()
      }
      record("SV01-cancel-control", "registrationDeltas=$observed")
      assertEquals(listOf(0, 0, 0), observed)
    }
  }

  @Test
  fun controlSV01_timeoutUnregistersTheRealSensorListener(): Unit = runBlocking {
    withSensors { fixture ->
      val (request, _) = fixture.start(context, timeoutMs = 1_000)
      val failure = runCatching { withTimeout(5_000) { request.await() } }.exceptionOrNull()
      record("SV01-timeout-control", "failure=${failure?.javaClass?.name} registrationDelta=${fixture.addedCount()}")
      assertTrue(failure is TimeoutCancellationException, "SV01 real detect must have reached its bounded timeout")
      assertEquals(0, fixture.addedCount())
    }
  }

  @Test
  fun SV02_sameInitializerEnablesAfterProcessZoneChangesFromDayToNight(): Unit = runBlocking {
    zoneChange("UTC", "Asia/Shanghai", firstEnabled = false, secondEnabled = true)
  }

  @Test
  fun SV02_sameInitializerDoesNotEnableAfterProcessZoneChangesFromNightToDay(): Unit = runBlocking {
    zoneChange("Asia/Shanghai", "UTC", firstEnabled = true, secondEnabled = false)
  }

  @Test
  fun controlSV02_sameNightZoneEnablesActualTimerAfterLifecycleAndPlay(): Unit = runBlocking {
    withAutoTimer("Asia/Shanghai", autoEnabled = true) { fixture ->
      assertFalse(fixture.sleepTimer.state.value.enabled, "onAppStart while paused must not enable the timer")
      assertEquals(0, fixture.enabledEvents.get())
      val actual = fixture.playAndObserve()
      assertTrue(actual.enabled)
      assertEquals(1, fixture.enabledEvents.get())
    }
  }

  @Test
  fun controlSV02_sameDayZoneDoesNotEnableActualTimer(): Unit = runBlocking {
    withAutoTimer("UTC", autoEnabled = true) { fixture ->
      assertFalse(fixture.playAndObserve().enabled)
      assertEquals(0, fixture.enabledEvents.get())
    }
  }

  @Test
  fun controlSV02_disabledAutoPreferenceDoesNotEnableActualTimerAtNight(): Unit = runBlocking {
    withAutoTimer("Asia/Shanghai", autoEnabled = false) { fixture ->
      assertFalse(fixture.playAndObserve().enabled)
      assertEquals(0, fixture.enabledEvents.get())
    }
  }

  private suspend fun zoneChange(
    initial: String,
    next: String,
    firstEnabled: Boolean,
    secondEnabled: Boolean,
  ) {
    withAutoTimer(initial, autoEnabled = true) { fixture ->
      assertEquals(ZoneId.of(initial), fixture.clock.zone, "Clock.fixed captures the old zone and fixes only the instant")
      assertEquals(firstEnabled, fixture.playAndObserve().enabled, "SV02 before-change healthy prerequisite")
      assertEquals(if (firstEnabled) 1 else 0, fixture.enabledEvents.get())
      fixture.pauseAndDisable()
      val enabledBefore = fixture.enabledEvents.get()
      TimeZone.setDefault(TimeZone.getTimeZone(next))
      assertEquals(ZoneId.of(next), ZoneId.systemDefault(), "SV02 process-zone change prerequisite")
      val actual = fixture.playAndObserve()
      val additionalEnable = fixture.enabledEvents.get() - enabledBefore
      record(
        "SV02-zone-change",
        "initializerKept=true initial=$initial next=$next clockZone=${fixture.clock.zone} expectedEnabled=$secondEnabled actualState=$actual additionalActualEnableEvents=$additionalEnable; process TimeZone only, not Android timezone broadcast end-to-end",
      )
      assertEquals(
        secondEnabled,
        actual.enabled,
        "SV02 the same real initializer and timer must use the current process local time on the next play",
      )
      assertEquals(if (secondEnabled) 1 else 0, additionalEnable)
    }
  }

  private suspend fun withOffload(
    persisted: Boolean?,
    remote: Boolean,
    eager: Boolean,
    block: suspend (OffloadPlayer) -> Unit,
  ) {
    val fixture = OffloadPlayer.create(context, components(), persisted, remote, eager)
    try {
      block(fixture)
    } finally {
      fixture.close()
    }
  }

  private suspend fun withSensors(block: suspend (SensorRegistrations) -> Unit) {
    val fixture = SensorRegistrations(context)
    try {
      block(fixture)
    } finally {
      fixture.close()
    }
  }

  private suspend fun withAutoTimer(
    zone: String,
    autoEnabled: Boolean,
    block: suspend (AutoTimer) -> Unit,
  ) {
    val original = TimeZone.getDefault()
    var fixture: AutoTimer? = null
    try {
      TimeZone.setDefault(TimeZone.getTimeZone(zone))
      val created = AutoTimer.create(context, components(), autoEnabled)
      fixture = created
      created.start(context as Application)
      block(created)
    } finally {
      try {
        withContext(NonCancellable) { fixture?.close() }
      } finally {
        TimeZone.setDefault(original)
        record("SV02-timezone-restored", "processZone=${ZoneId.systemDefault()} original=${original.id}")
      }
    }
  }

  private fun components(): Components {
    if (!this::bookRepository.isInitialized) rootGraphAs<TestGraph>().inject(this)
    assertTrue(
      contentRepo.javaClass.name.contains("BookContentRepoImpl"),
      "SHUI01 requires the actual production repository, got ${contentRepo.javaClass.name}",
    )
    return Components(bookRepository, contentRepo, chapterRepo, catalog, mediaItemProvider, bookmarkRepo, currentBookResolver, analytics)
  }
}
