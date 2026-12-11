@file:Suppress("UnstableApiUsage")

package voice.app

import android.app.Application
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaController
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import voice.core.analytics.api.Analytics
import voice.core.common.DispatcherProvider
import voice.core.common.PlaybackIoGate
import voice.core.data.BookId
import voice.core.data.BookIdSerializer
import voice.core.data.repo.BookContentRepo
import voice.core.data.repo.BookRepository
import voice.core.data.repo.BookmarkRepo
import voice.core.data.repo.ChapterRepo
import voice.core.data.sleeptimer.SleepTimerPreference
import voice.core.featureflag.FeatureFlag
import voice.core.featureflag.FeatureFlagFactory
import voice.core.featureflag.FeatureFlagOverride
import voice.core.online.OnlinePlaybackCatalog
import voice.core.playback.CurrentBookResolver
import voice.core.playback.PlayerController
import voice.core.playback.di.PlaybackModule
import voice.core.playback.misc.VolumeGain
import voice.core.playback.misc.VolumeGainSetter
import voice.core.playback.player.DurationInconsistenciesUpdater
import voice.core.playback.player.OnlyAudioRenderersFactory
import voice.core.playback.player.PlaybackIoPriorityUpdater
import voice.core.playback.player.SkipIntroOutro
import voice.core.playback.playstate.PlayStateDelegatingListener
import voice.core.playback.playstate.PlayStateManager
import voice.core.playback.playstate.PositionUpdater
import voice.core.playback.session.BookPlaylistSynchronizer
import voice.core.playback.session.MediaItemProvider
import voice.core.remoteconfig.api.RemoteConfig
import voice.core.sleeptimer.AutoEnableSleepTimer
import voice.core.sleeptimer.CreateBookmarkAtCurrentPosition
import voice.core.sleeptimer.ShakeDetectorImpl
import voice.core.sleeptimer.SleepTimer
import voice.core.sleeptimer.SleepTimerState
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

internal object SharedServicesStateDeviceFixtures {
  const val PACKAGE = "app.timbre.audiobook.validation"
  const val OFFLOAD_KEY = "media3_audio_offload"
  private const val TAG = "AuditSharedState"

  fun assertIsolated(context: Context) {
    check(context.packageName == PACKAGE) { "State validation requires $PACKAGE, got ${context.packageName}" }
  }

  fun record(
    case: String,
    value: String,
  ) {
    Log.i(TAG, "$case pid=${android.os.Process.myPid()} elapsed=${SystemClock.elapsedRealtime()} $value")
  }

  data class Components(
    val bookRepository: BookRepository,
    val contentRepo: BookContentRepo,
    val chapterRepo: ChapterRepo,
    val catalog: OnlinePlaybackCatalog,
    val mediaItemProvider: MediaItemProvider,
    val bookmarkRepo: BookmarkRepo,
    val currentBookResolver: CurrentBookResolver,
    val analytics: Analytics,
  )

  class ReadGate {
    val entered = CompletableDeferred<Unit>()
    val released = CompletableDeferred<Unit>()
    val reads = AtomicInteger()

    suspend fun beforeRead() {
      if (reads.incrementAndGet() == 1) {
        entered.complete(Unit)
        released.await()
      }
    }
  }

  class Files(context: Context) {
    private val storeJob = SupervisorJob()
    private val storeScope = CoroutineScope(storeJob + Dispatchers.IO)
    val directory = File(context.cacheDir, "audit-shared-state-${UUID.randomUUID()}").apply { mkdirs() }

    init {
      assertIsolated(context)
      check(directory.isDirectory)
    }

    suspend fun <T> store(
      name: String,
      default: T,
      serializer: KSerializer<T>,
      persisted: T = default,
      gate: ReadGate? = null,
    ): DataStore<T> {
      val file = File(directory, name)
      val production = productionSerializer(default, serializer)
      withContext(Dispatchers.IO) { file.outputStream().use { production.writeTo(persisted, it) } }
      val gated = object : Serializer<T> {
        override val defaultValue: T get() = production.defaultValue
        override suspend fun readFrom(input: InputStream): T {
          gate?.beforeRead()
          return production.readFrom(input)
        }
        override suspend fun writeTo(
          t: T,
          output: OutputStream,
        ) = production.writeTo(t, output)
      }
      return DataStoreFactory.create(serializer = gated, scope = storeScope, produceFile = { file })
    }

    suspend fun close() = storeJob.cancelAndJoin()

    @Suppress("UNCHECKED_CAST")
    private fun <T> productionSerializer(
      default: T,
      serializer: KSerializer<T>,
    ): Serializer<T> {
      val type = Class.forName("voice.core.data.store.KotlinxDataStoreSerializer")
      val constructor = type.declaredConstructors.single { it.parameterCount == 3 }.apply { isAccessible = true }
      return constructor.newInstance(default, Json { ignoreUnknownKeys = true }, serializer) as Serializer<T>
    }
  }

  class OffloadPlayer private constructor(
    val player: ExoPlayer,
    val flag: FeatureFlag<Boolean>,
    val gate: ReadGate,
    private val files: Files,
    private val scopeJob: Job,
    private val position: PositionUpdater,
    private val duration: DurationInconsistenciesUpdater,
    private val gain: VolumeGainSetter,
  ) {
    suspend fun openGateAndAwaitOverride(expected: Boolean) {
      gate.released.complete(Unit)
      withTimeout(5_000) {
        flag.flow.first { it.isOverridden && it.value == expected }
        while (flag.get() != expected) delay(10)
      }
      withContext(Dispatchers.Main.immediate) { yield() }
    }

    suspend fun mode(): Int = withContext(Dispatchers.Main.immediate) {
      player.trackSelectionParameters.audioOffloadPreferences.audioOffloadMode
    }

    suspend fun awaitModeOrCurrent(expected: Int): Int {
      val deadline = SystemClock.elapsedRealtime() + 1_000
      var actual = mode()
      while (actual != expected && SystemClock.elapsedRealtime() < deadline) {
        delay(10)
        actual = mode()
      }
      return actual
    }

    suspend fun close() = withContext(NonCancellable) {
      gate.released.complete(Unit)
      withContext(Dispatchers.Main.immediate) {
        position.release()
        player.release()
        gain.reset()
      }
      scopeJob.cancelAndJoin()
      cancelOwnedScope(duration)
      files.close()
    }

    companion object {
      suspend fun create(
        context: Context,
        components: Components,
        persistedOverride: Boolean?,
        remote: Boolean,
        loadBeforeConstruction: Boolean,
      ): OffloadPlayer {
        val files = Files(context)
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.Main.immediate)
        val gate = ReadGate()
        try {
          val values: Map<String, FeatureFlagOverride> = persistedOverride?.let {
            mapOf(OFFLOAD_KEY to FeatureFlagOverride.BooleanValue(it))
          }.orEmpty()
          val store = files.store(
            "feature-overrides.json",
            emptyMap(),
            MapSerializer(String.serializer(), FeatureFlagOverride.serializer()),
            persisted = values,
            gate = gate,
          )
          val remoteConfig = object : RemoteConfig {
            override fun boolean(
              key: String,
              defaultValue: Boolean,
            ): Boolean = if (key == OFFLOAD_KEY) remote else defaultValue
            override fun string(
              key: String,
              defaultValue: String,
            ): String = defaultValue
            override suspend fun refresh() = Unit
          }
          val factory = FeatureFlagFactory(remoteConfig, store, scope)
          val flag = factory.boolean(OFFLOAD_KEY, "Actual Media3 offload delayed-read validation")
          withTimeout(5_000) { gate.entered.await() }
          if (loadBeforeConstruction) {
            gate.released.complete(Unit)
            withTimeout(5_000) {
              store.data.first()
              while (flag.get() != (persistedOverride ?: remote)) delay(10)
            }
          }
          val manager = PlayStateManager()
          val persistence = factory.boolean("experimental_playback_persistence", "Unmodified production position updater")
          val position = PositionUpdater(components.bookRepository, components.catalog, DispatcherProvider(), scope, manager, persistence)
          val duration = DurationInconsistenciesUpdater(components.chapterRepo, components.catalog)
          val gain = VolumeGainSetter()
          val actual = withContext(Dispatchers.Main.immediate) {
            object : PlaybackModule {}.player(
              context = context,
              onlyAudioRenderersFactory = OnlyAudioRenderersFactory(context),
              mediaSourceFactory = DefaultMediaSourceFactory(context),
              playStateDelegatingListener = PlayStateDelegatingListener(manager),
              positionUpdater = position,
              bookPlaylistSynchronizer = BookPlaylistSynchronizer(
                components.bookRepository,
                components.contentRepo,
                components.catalog,
                components.mediaItemProvider,
                scope,
              ),
              skipIntroOutro = SkipIntroOutro(components.contentRepo, components.catalog, scope),
              volumeGain = VolumeGain(gain),
              durationInconsistenciesUpdater = duration,
              playbackIoPriorityUpdater = PlaybackIoPriorityUpdater(PlaybackIoGate()),
              media3AudioOffloadFeatureFlag = flag,
              scope = scope,
            ) as ExoPlayer
          }
          record(
            "SHUI01-create",
            "player=${actual.javaClass.name}@${System.identityHashCode(
              actual,
            )} persisted=$persistedOverride remote=$remote eager=$loadBeforeConstruction readStarted=${gate.reads.get()} scopeHasRealMain=true",
          )
          return OffloadPlayer(actual, flag, gate, files, job, position, duration, gain)
        } catch (failure: Throwable) {
          gate.released.complete(Unit)
          job.cancelAndJoin()
          files.close()
          throw failure
        }
      }
    }
  }

  class SensorRegistrations(context: Context) {
    private val manager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val scopeJob = SupervisorJob()
    private val scope = CoroutineScope(scopeJob + Dispatchers.Main.immediate)
    private val baseline: Set<Any>
    private val owned = mutableSetOf<Any>()
    private val requests = mutableListOf<Deferred<Unit>>()

    init {
      assertIsolated(context)
      val sensor = checkNotNull(manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)) { "SV01 prerequisite: actual accelerometer required" }
      baseline = registered()
      record(
        "SV01-sensor",
        "manager=${manager.javaClass.name} sensor=${sensor.name} vendor=${sensor.vendor} minDelay=${sensor.minDelay} baseline=${baseline.size}; controlled callback, no physical shake",
      )
    }

    suspend fun start(
      context: Context,
      timeoutMs: Long? = null,
    ): Pair<Deferred<Unit>, Any> {
      val before = registered()
      val request = scope.async {
        if (timeoutMs == null) {
          ShakeDetectorImpl(context).detect()
        } else {
          withTimeout(timeoutMs) { ShakeDetectorImpl(context).detect() }
        }
      }
      requests += request
      val detector = withTimeout(5_000) {
        var added = registered() - before
        while (added.isEmpty()) {
          delay(10)
          added = registered() - before
        }
        check(added.size == 1) { "SV01 prerequisite: expected exactly one real Seismic registration, got $added" }
        added.single()
      }
      owned += detector
      record("SV01-registered", "delta=${addedCount()} detector=${detector.javaClass.name}@${System.identityHashCode(detector)}")
      return request to detector
    }

    suspend fun hearShake(detector: Any) = withContext(Dispatchers.Main.immediate) {
      val listener = detector.javaClass.getDeclaredField("listener").apply { isAccessible = true }.get(detector)
      val listenerType = Class.forName("com.squareup.seismic.ShakeDetector\$Listener")
      listenerType.getMethod("hearShake").invoke(listener)
      record("SV01-controlled-hearShake", "detector=${System.identityHashCode(detector)}")
    }

    fun addedCount(): Int = (registered() - baseline).size

    suspend fun close() = withContext(NonCancellable) {
      requests.forEach { it.cancelAndJoin() }
      scopeJob.cancelAndJoin()
      owned.addAll(registered() - baseline)
      withContext(Dispatchers.Main.immediate) {
        owned.forEach { detector ->
          detector.javaClass.getMethod("stop").invoke(detector)
          manager.unregisterListener(detector as SensorEventListener)
        }
      }
      val remaining = registered() - baseline
      record("SV01-cleanup", "owned=${owned.size} remaining=${remaining.size}")
      check(remaining.isEmpty()) { "SV01 test cleanup must leave no real sensor registration: $remaining" }
    }

    private fun registered(): Set<Any> {
      var type: Class<*>? = manager.javaClass
      var field: java.lang.reflect.Field? = null
      while (type != null && field == null) {
        field = type.declaredFields.firstOrNull { it.name == "mSensorListeners" }
        type = type.superclass
      }
      val actual = checkNotNull(field) { "SV01 prerequisite: SystemSensorManager.mSensorListeners field unavailable" }.apply {
        isAccessible =
          true
      }.get(manager)
      check(actual is Map<*, *>) { "SV01 prerequisite: actual listener registry is not a Map: ${actual?.javaClass}" }
      return synchronized(actual) {
        actual.keys.filterNotNull().filter { it.javaClass.name == "com.squareup.seismic.ShakeDetector" }.toSet()
      }
    }
  }

  class AutoTimer private constructor(
    val sleepTimer: SleepTimer,
    val playState: PlayStateManager,
    val clock: Clock,
    val enabledEvents: AtomicInteger,
    private val initializer: AutoEnableSleepTimer,
    private val preferenceReads: AtomicInteger,
    private val files: Files,
    private val scopeJob: Job,
    private val ownedController: PlayerController,
  ) {
    suspend fun start(application: Application) = withContext(Dispatchers.Main.immediate) {
      initializer.onAppStart(application)
      yield()
    }

    suspend fun playAndObserve(): SleepTimerState {
      val beforeReads = preferenceReads.get()
      val beforeEnable = enabledEvents.get()
      withContext(Dispatchers.Main.immediate) {
        playState.playState = PlayStateManager.PlayState.Playing
        yield()
      }
      withTimeout(5_000) { while (preferenceReads.get() <= beforeReads) delay(10) }
      withContext(Dispatchers.Main.immediate) { yield() }
      if (enabledEvents.get() > beforeEnable) withTimeout(5_000) { sleepTimer.state.first { it.enabled } }
      val state = sleepTimer.state.value
      record(
        "SV02-real-initializer",
        "clockZone=${clock.zone} processZone=${ZoneId.systemDefault()} instant=${clock.instant()} prefReads=${preferenceReads.get()} actualTimer=${sleepTimer.javaClass.name} enabledEvents=${enabledEvents.get()} state=$state",
      )
      return state
    }

    suspend fun pauseAndDisable() = withContext(Dispatchers.Main.immediate) {
      playState.playState = PlayStateManager.PlayState.Paused
      sleepTimer.disable()
      yield()
    }

    suspend fun close() = withContext(NonCancellable) {
      withContext(Dispatchers.Main.immediate) { sleepTimer.disable() }
      scopeJob.cancelAndJoin()
      cancelOwnedScope(sleepTimer)
      withContext(Dispatchers.Main.immediate) {
        val field = PlayerController::class.java.getDeclaredField("_controller").apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val deferred = field.get(ownedController) as Deferred<MediaController>?
        if (deferred != null) {
          if (deferred.isCompleted && !deferred.isCancelled) {
            val _ = runCatching { deferred.getCompleted().release() }
          } else {
            deferred.cancel()
          }
        }
      }
      cancelOwnedScope(ownedController)
      files.close()
      record("SV02-cleanup", "initializerAndTimerScopesCancelled=true timerEnabled=${sleepTimer.state.value.enabled}")
    }

    companion object {
      suspend fun create(
        context: Context,
        components: Components,
        autoEnabled: Boolean,
      ): AutoTimer {
        val files = Files(context)
        val scopeJob = SupervisorJob()
        val scope = CoroutineScope(scopeJob + Dispatchers.Main.immediate)
        try {
          val prefs = files.store(
            "sleep-preference.json",
            SleepTimerPreference.Default,
            SleepTimerPreference.serializer(),
            SleepTimerPreference.Default.copy(autoSleepTimerEnabled = autoEnabled, duration = 20.minutes),
          )
          val current = files.store<BookId?>("current-book.json", null, BookIdSerializer.nullable)
          val fadeOut = files.store("fadeout.json", Duration.ZERO, Duration.serializer())
          val reads = AtomicInteger()
          val observed = object : DataStore<SleepTimerPreference> by prefs {
            override val data: Flow<SleepTimerPreference> = prefs.data.onEach { reads.incrementAndGet() }
          }
          val enables = AtomicInteger()
          val analytics = object : Analytics by components.analytics {
            override fun event(
              name: String,
              params: Map<String, String>,
            ) {
              if (name == "sleep_timer_enabled") enables.incrementAndGet()
              components.analytics.event(name, params)
            }
          }
          val trackerType = Class.forName("voice.core.sleeptimer.SleepTimerTracker")
          val tracker = trackerType.getDeclaredConstructor(Analytics::class.java).apply { isAccessible = true }.newInstance(analytics)
          val controller = PlayerController(context, current, components.contentRepo, components.mediaItemProvider, components.catalog)
          val timerType = Class.forName("voice.core.sleeptimer.SleepTimerImpl")
          val state = PlayStateManager()
          val timer = timerType.declaredConstructors.single { it.parameterCount == 7 }.apply { isAccessible = true }.newInstance(
            state,
            ShakeDetectorImpl(context),
            observed,
            controller,
            fadeOut,
            DispatcherProvider(),
            tracker,
          ) as SleepTimer
          val clock = Clock.fixed(FIXED_INSTANT, ZoneId.systemDefault())
          val bookmarks = CreateBookmarkAtCurrentPosition(components.bookmarkRepo, components.currentBookResolver, current)
          val initializer = AutoEnableSleepTimer(observed, state, timer, clock, bookmarks, scope)
          return AutoTimer(timer, state, clock, enables, initializer, reads, files, scopeJob, controller)
        } catch (failure: Throwable) {
          scopeJob.cancelAndJoin()
          files.close()
          throw failure
        }
      }
    }
  }

  private suspend fun cancelOwnedScope(instance: Any) {
    val field = instance.javaClass.getDeclaredField("scope").apply { isAccessible = true }
    val scope = field.get(instance) as CoroutineScope
    scope.coroutineContext[Job]?.cancelAndJoin()
  }

  val FIXED_INSTANT: Instant = Instant.parse("2026-12-07T15:00:00Z")
}
