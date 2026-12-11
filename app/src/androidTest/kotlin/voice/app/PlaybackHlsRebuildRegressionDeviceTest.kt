package voice.app

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.analytics.api.Analytics
import voice.core.common.DispatcherProvider
import voice.core.common.rootGraphAs
import voice.core.data.BookId
import voice.core.data.ChapterId
import voice.core.data.repo.BookRepository
import voice.core.data.store.BtSkipToChapterStore
import voice.core.data.store.CurrentBookStore
import voice.core.data.store.SeekTimeStore
import voice.core.online.OnlineBook
import voice.core.online.OnlineChapter
import voice.core.online.OnlineChapterPrefetcher
import voice.core.online.OnlineStreamAuthProvider
import voice.core.playback.misc.VolumeGain
import voice.core.playback.misc.VolumeGainSetter
import voice.core.playback.player.VoicePlayer
import voice.core.playback.session.MediaId
import voice.core.playback.session.MediaItemProvider
import voice.core.sleeptimer.SleepTimer
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Actual HLS/Exo/Session integration with a controlled source backend and real file DataStores. */
@RunWith(AndroidJUnit4::class)
class PlaybackHlsRebuildRegressionDeviceTest {
  @Inject lateinit var books: BookRepository

  @Inject lateinit var items: MediaItemProvider

  @Inject lateinit var prefetcher: OnlineChapterPrefetcher

  @Inject lateinit var timer: SleepTimer

  @Inject lateinit var analytics: Analytics
  @field:[Inject CurrentBookStore] lateinit var currentBook: DataStore<BookId?>
  @field:[Inject SeekTimeStore] lateinit var seekTime: DataStore<Int>
  @field:[Inject BtSkipToChapterStore] lateinit var bluetoothSkip: DataStore<Boolean>

  private val context: Context get() = ApplicationProvider.getApplicationContext()
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var engine: ExoPlayer? = null
  private var voice: VoicePlayer? = null
  private var session: MediaSession? = null
  private var controller: MediaController? = null
  private var previousBook: BookId? = null

  @Before
  fun prepare(): Unit = runBlocking {
    PlaybackDeviceFixtures.assertIsolated(context)
    rootGraphAs<TestGraph>().inject(this@PlaybackHlsRebuildRegressionDeviceTest)
    previousBook = currentBook.data.first()
  }

  @After
  fun cleanup(): Unit = runBlocking {
    disconnect()
    if (::currentBook.isInitialized) {
      val _ = currentBook.updateData { previousBook }
    }
  }

  @Test
  fun pb02HttpRebuiltItemRetainsSourceHeadersOnAnActualHlsPlayer(): Unit = runBlocking {
    OnlineDeviceFixture("PB02-late-http-rebuild").use { online ->
      PlaybackHlsDeviceServer(context, holdExpiredSegment = false).use { server ->
        try {
          val ref = online.ref("c1", "pb02-rebuild-${SystemClock.elapsedRealtime()}")
          online.backend.audioHandler = { server.stream() }
          val resolved = checkNotNull(online.catalog.resolveStreamUrl(ref, reportErrors = false))
          val factory =
            productionHlsFactory(context, online.catalog, OnlineStreamAuthProvider(online.base, online.token), ref.canonicalUri())
          connect(factory)
          val original = MediaItem.Builder().setUri(ref.canonicalUri())
            .setMediaId(
              Json.encodeToString(MediaId.serializer(), MediaId.Chapter(online.bookId(ref.bookId), ChapterId(ref.canonicalUri()))),
            ).build()
          withContext(Dispatchers.Main.immediate) {
            checkNotNull(controller).setMediaItem(original)
            checkNotNull(controller).prepare()
            checkNotNull(controller).play()
          }
          val before = awaitState { it.playing && it.positionMs >= 2_000 }
          assertTrue(
            server.events.any {
              it.path.endsWith(".aac") && it.status == 200
            },
            "PB02 prerequisite: initial authenticated HLS decoded actual AAC frames",
          )
          withContext(Dispatchers.Main.immediate) { checkNotNull(controller).pause() }
          val paused = awaitState { !it.playing && it.state == Player.STATE_READY }
          val requestBoundary = server.events.size
          val rebuilt = productionHlsRebuild(original, resolved.url)
          assertEquals(original.mediaId, rebuilt.mediaId)
          withContext(Dispatchers.Main.immediate) {
            val actual = checkNotNull(engine)
            actual.setMediaSource(factory.createMediaSource(rebuilt), paused.positionMs)
            actual.prepare()
            actual.play()
          }
          val advanced = waitForResult { it.playing && it.positionMs > paused.positionMs + 500 }
          val after = state()
          val requests = server.events.drop(requestBoundary)
          Log.i(
            TAG,
            "PB02 late production hlsMediaItem->factory real-HTTP before=$before paused=$paused after=$after requests=$requests elapsed=${SystemClock.elapsedRealtime()}",
          )
          assertTrue(requests.any { it.path.endsWith("index.m3u8") }, "PB02 rebuilt source actually requested its playlist")
          assertTrue(
            requests.all {
              it.referer == server.requiredHeaders["Referer"] && it.cookie == server.requiredHeaders["Cookie"]
            },
            "PB02 a real HTTP rebuild lost source headers: $requests",
          )
          assertTrue(
            advanced && after.error == null && after.mediaId == original.mediaId,
            "PB02 rebuilt authenticated HLS must resume at the saved position: $after",
          )
        } finally {
          server.releaseExpiry.countDown()
          disconnect()
        }
      }
    }
  }

  @Test
  fun pb02ExpiredHlsUrlRefreshKeepsHeadersAndPositionThroughTheRealVoicePlayer(): Unit = runBlocking {
    OnlineDeviceFixture("PB02-expired-url").use { online ->
      PlaybackHlsDeviceServer(context, holdExpiredSegment = true).use { server ->
        try {
          val key = "pb02-expired-${SystemClock.elapsedRealtime()}"
          val ref = online.ref("c1", key)
          online.backend.audioHandler = { server.stream() }
          val _ = online.settings.updateData { it.copy(enabled = false) }
          online.service.addToShelf(
            OnlineBook(
              ONLINE_DEVICE_SOURCE,
              key,
              "PB02 expired HLS",
              currentChapterId = "c1",
              chapters = listOf(OnlineChapter("c1", "AAC chapter", 0, 1)),
            ),
          )
          val book = checkNotNull(online.catalog.book(online.bookId(key)))
          val _ = online.catalog.resolveStreamUrl(ref, reportErrors = false)
          val factory =
            productionHlsFactory(context, online.catalog, OnlineStreamAuthProvider(online.base, online.token), ref.canonicalUri())
          val _ = currentBook.updateData { book.id }
          connect(factory) { actual ->
            VoicePlayer(
              player = actual,
              repo = books,
              currentBookStoreId = currentBook,
              seekTimeStore = seekTime,
              btSkipToChapterStore = bluetoothSkip,
              autoRewindAmountStore = PlaybackImmediateStore(0),
              mediaItemProvider = items,
              onlinePlaybackCatalog = online.catalog,
              onlineChapterPrefetcher = prefetcher,
              onlinePreloadSettingsStore = online.settings,
              scope = scope,
              volumeGain = VolumeGain(VolumeGainSetter()),
              sleepTimer = timer,
              analytics = analytics,
              dispatcherProvider = DispatcherProvider(),
            ).also { voice = it }
          }
          withContext(Dispatchers.Main.immediate) {
            val connected = checkNotNull(controller)
            connected.setMediaItem(items.mediaItem(book).buildUpon().setUri(ref.canonicalUri()).build())
            connected.prepare()
            connected.play()
          }
          val before = awaitState { it.playing && it.positionMs >= 2_000 }
          assertTrue(
            withContext(Dispatchers.IO) {
              server.expiryReached.await(5, TimeUnit.SECONDS)
            },
            "PB02 prerequisite: v1 has decoded audio and reached the held later segment",
          )
          server.expired = true
          server.releaseExpiry.countDown()
          var resumed: Snapshot? = null
          val advanced = waitForResult {
            if (it.playing && it.uri?.contains("/v2/") == true) {
              if (resumed == null) resumed = it
              it.positionMs > before.positionMs + 1_000
            } else {
              false
            }
          }
          val after = state()
          val refreshed = server.events.filter { it.path.startsWith("/v2/") }
          Log.i(
            TAG,
            "PB02 actual VoicePlayer expired-refresh before=$before resumed=$resumed after=$after resolves=${online.backend.audioCalls.get()} requests=${server.events} elapsed=${SystemClock.elapsedRealtime()}",
          )
          assertTrue(server.events.any { it.path.startsWith("/v1/") && it.status == 403 }, "PB02 real expiry response prerequisite")
          assertTrue(online.backend.audioCalls.get() >= 2, "PB02 the real expiration listener must resolve a replacement stream")
          assertTrue(refreshed.isNotEmpty(), "PB02 refreshed source must reach the new URL")
          assertTrue(
            refreshed.all {
              it.referer == server.requiredHeaders["Referer"] && it.cookie == server.requiredHeaders["Cookie"]
            },
            "PB02 refresh lost chapter source headers: $refreshed",
          )
          assertTrue(
            resumed?.let {
              it.positionMs >= before.positionMs - 150
            } == true,
            "PB02 the first real v2 playback must resume without resetting to zero: before=$before resumed=$resumed",
          )
          assertTrue(
            advanced && after.error == null && after.mediaId == before.mediaId,
            "PB02 refresh must keep the real chapter and advance from its prior position: before=$before after=$after",
          )
        } finally {
          server.releaseExpiry.countDown()
          disconnect()
        }
      }
    }
  }

  private suspend fun disconnect() {
    scope.cancel()
    withContext(Dispatchers.Main.immediate) {
      controller?.release()
      controller = null
      session?.release()
      session = null
      if (voice != null) voice?.release() else engine?.release()
      voice = null
      engine = null
    }
  }

  private suspend fun connect(
    factory: MediaSource.Factory,
    wrap: ((ExoPlayer) -> Player)? = null,
  ) {
    withContext(Dispatchers.Main.immediate) {
      val actual = ExoPlayer.Builder(context).setMediaSourceFactory(factory).build()
      engine = actual
      session = MediaSession.Builder(context, wrap?.invoke(actual) ?: actual)
        .setId("pb02-${java.util.UUID.randomUUID()}").build()
    }
    controller = withContext(Dispatchers.Main.immediate) {
      MediaController.Builder(context, checkNotNull(session).token).buildAsync()
    }.await()
  }

  private data class Snapshot(
    val mediaId: String?,
    val uri: String?,
    val positionMs: Long,
    val state: Int,
    val playing: Boolean,
    val error: String?,
  )

  private suspend fun state(): Snapshot = withContext(Dispatchers.Main.immediate) {
    val actual = checkNotNull(engine)
    Snapshot(
      actual.currentMediaItem?.mediaId,
      actual.currentMediaItem?.localConfiguration?.uri?.toString(),
      actual.currentPosition,
      actual.playbackState,
      actual.isPlaying,
      actual.playerError?.message,
    )
  }

  private suspend fun awaitState(predicate: (Snapshot) -> Boolean): Snapshot = withTimeout(15_000) {
    var value = state()
    while (!predicate(value)) {
      check(value.error == null) { "PB02 initial playback prerequisite failed: $value" }
      delay(50)
      value = state()
    }
    value
  }

  private suspend fun waitForResult(predicate: (Snapshot) -> Boolean): Boolean = withTimeoutOrNull(15_000) {
    while (!predicate(state())) delay(50)
    true
  } ?: false

  private companion object {
    const val TAG = "PBHlsRebuildValidation"
  }
}

internal class PlaybackImmediateStore<T>(initial: T) : DataStore<T> {
  private val current = kotlinx.coroutines.flow.MutableStateFlow(initial)
  override val data: kotlinx.coroutines.flow.Flow<T> = current
  override suspend fun updateData(transform: suspend (T) -> T): T = transform(current.value).also { current.value = it }
}
