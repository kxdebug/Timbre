package voice.app

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.analytics.api.Analytics
import voice.core.common.DispatcherProvider
import voice.core.common.rootGraphAs
import voice.core.data.Book
import voice.core.data.BookId
import voice.core.data.repo.BookContentRepo
import voice.core.data.repo.BookRepository
import voice.core.data.repo.ChapterRepo
import voice.core.data.store.BtSkipToChapterStore
import voice.core.data.store.CurrentBookStore
import voice.core.data.store.SeekTimeStore
import voice.core.online.OnlineChapterPrefetcher
import voice.core.online.OnlinePlaybackCatalog
import voice.core.online.OnlinePreloadSettings
import voice.core.online.OnlinePreloadSettingsStore
import voice.core.playback.misc.VolumeGain
import voice.core.playback.misc.VolumeGainSetter
import voice.core.playback.player.VoicePlayer
import voice.core.playback.session.MediaId
import voice.core.playback.session.MediaItemProvider
import voice.core.playback.session.toMediaIdOrNull
import voice.core.sleeptimer.SleepTimer
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Controlled configuration-read gate; playback, Room, MediaSession and controllers are real. */
@RunWith(AndroidJUnit4::class)
class PlaybackPauseRewindRegressionDeviceTest {
  @Inject lateinit var books: BookRepository

  @Inject lateinit var contents: BookContentRepo

  @Inject lateinit var chapters: ChapterRepo

  @Inject lateinit var items: MediaItemProvider

  @Inject lateinit var catalog: OnlinePlaybackCatalog

  @Inject lateinit var prefetcher: OnlineChapterPrefetcher

  @Inject lateinit var timer: SleepTimer

  @Inject lateinit var analytics: Analytics
  @field:[Inject CurrentBookStore] lateinit var currentBook: DataStore<BookId?>
  @field:[Inject SeekTimeStore] lateinit var seekTime: DataStore<Int>
  @field:[Inject BtSkipToChapterStore] lateinit var bluetoothSkip: DataStore<Boolean>
  @field:[Inject OnlinePreloadSettingsStore] lateinit var preload: DataStore<OnlinePreloadSettings>

  private val context: Context get() = ApplicationProvider.getApplicationContext()
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private val rewind = GatedRewindStore()
  private var engine: ExoPlayer? = null
  private var voice: VoicePlayer? = null
  private var session: MediaSession? = null
  private var controller: MediaController? = null
  private var previousBook: BookId? = null
  private var previousPreload: OnlinePreloadSettings? = null

  @Before
  fun prepare(): Unit = runBlocking {
    PlaybackDeviceFixtures.assertIsolated(context)
    rootGraphAs<TestGraph>().inject(this@PlaybackPauseRewindRegressionDeviceTest)
    assertTrue(contents.javaClass.name.contains("BookContentRepoImpl"), "PB05 requires the production Room repository")
    previousBook = currentBook.data.first()
    previousPreload = preload.data.first()
    val _ = preload.updateData { it.copy(enabled = false) }
    withContext(Dispatchers.Main.immediate) {
      val actual = ExoPlayer.Builder(context).build()
      engine = actual
      val subject = VoicePlayer(
        player = actual,
        repo = books,
        currentBookStoreId = currentBook,
        seekTimeStore = seekTime,
        btSkipToChapterStore = bluetoothSkip,
        autoRewindAmountStore = rewind,
        mediaItemProvider = items,
        onlinePlaybackCatalog = catalog,
        onlineChapterPrefetcher = prefetcher,
        onlinePreloadSettingsStore = preload,
        scope = scope,
        volumeGain = VolumeGain(VolumeGainSetter()),
        sleepTimer = timer,
        analytics = analytics,
        dispatcherProvider = DispatcherProvider(),
      )
      voice = subject
      session = MediaSession.Builder(context, subject).setId("pb05-${java.util.UUID.randomUUID()}").build()
    }
    controller = withContext(Dispatchers.Main.immediate) {
      MediaController.Builder(context, checkNotNull(session).token).buildAsync()
    }.await()
  }

  @After
  fun cleanup(): Unit = runBlocking {
    val _ = rewind.release.complete(2)
    scope.cancel()
    withContext(Dispatchers.Main.immediate) {
      controller?.release()
      session?.release()
      voice?.release()
    }
    previousPreload?.let { old -> val _ = preload.updateData { old } }
    if (::currentBook.isInitialized) {
      val _ = currentBook.updateData { previousBook }
    }
  }

  @Test
  fun pb05LatePauseRewindCannotSeekTheNextBookInARealSession(): Unit = runBlocking {
    val first = persist("pb05-old", 60_000)
    val next = persist("pb05-next", 120_000)
    install(first, play = true)
    val before = awaitState { it.book == first.id && it.ready && it.playing && it.positionMs >= 60_000 }
    withContext(Dispatchers.Main.immediate) { checkNotNull(controller).pause() }
    withTimeout(5_000) { rewind.entered.await() }
    val paused = awaitState { it.book == first.id && !it.playing }
    assertTrue(!rewind.release.isCompleted, "PB05 prerequisite: the old pause is waiting on the real configuration consumer")

    install(next, play = false)
    val installed = awaitState { it.book == next.id && it.ready && !it.playing && it.positionMs in 119_950..120_050 }
    val _ = rewind.release.complete(2)
    delay(500)
    val actual = state()
    Log.i(
      TAG,
      "PB05 controlled-rewind-store real-Room/Exo/Session before=$before paused=$paused installed=$installed after=$actual elapsed=${SystemClock.elapsedRealtime()}",
    )
    assertEquals(next.id, actual.book)
    assertTrue(actual.positionMs in 119_950..120_050, "PB05 the old pause must not move the real next book from 120s to 118s: $actual")
    assertTrue(!actual.playing)
  }

  @Test
  fun pb05SameBookPauseStillRewindsInARealSession(): Unit = runBlocking {
    val book = persist("pb05-control", 60_000)
    install(book, play = true)
    val _ = awaitState { it.book == book.id && it.ready && it.playing && it.positionMs >= 60_000 }
    withContext(Dispatchers.Main.immediate) { checkNotNull(controller).pause() }
    withTimeout(5_000) { rewind.entered.await() }
    val paused = awaitState { it.book == book.id && !it.playing }
    val _ = rewind.release.complete(2)
    val after = awaitState { it.book == book.id && it.positionMs <= paused.positionMs - 1_950 }
    Log.i(TAG, "PB05 healthy-same-book paused=$paused after=$after elapsed=${SystemClock.elapsedRealtime()}")
    assertTrue(after.positionMs in (paused.positionMs - 2_050)..(paused.positionMs - 1_950))
  }

  private suspend fun persist(
    prefix: String,
    position: Long,
  ): Book {
    val fixture = PlaybackDeviceFixtures.localBook(context, "$prefix-${SystemClock.elapsedRealtime()}", chapters = 1)
    val book = fixture.copy(content = fixture.content.copy(positionInChapter = position))
    chapters.putAll(book.chapters)
    contents.put(book.content)
    return book
  }

  private suspend fun install(
    book: Book,
    play: Boolean,
  ) {
    val _ = currentBook.updateData { book.id }
    withContext(Dispatchers.Main.immediate) {
      val connected = checkNotNull(controller)
      connected.clearMediaItems()
      // Default MediaSession accepts localConfiguration; production VoicePlayer resolves the Book ID from Room.
      connected.setMediaItem(items.mediaItem(book).buildUpon().setUri(book.currentChapter.id.value).build())
      connected.prepare()
      if (play) connected.play()
    }
  }

  private data class Snapshot(
    val book: BookId?,
    val positionMs: Long,
    val ready: Boolean,
    val playing: Boolean,
  )

  private suspend fun state(): Snapshot = withContext(Dispatchers.Main.immediate) {
    val actual = checkNotNull(engine)
    val mediaId = actual.currentMediaItem?.mediaId?.toMediaIdOrNull()
    val bookId = when (mediaId) {
      is MediaId.Book -> mediaId.id
      is MediaId.Chapter -> mediaId.bookId
      is MediaId.ChapterMark -> mediaId.bookId
      else -> null
    }
    Snapshot(bookId, actual.currentPosition, actual.playbackState == Player.STATE_READY, actual.isPlaying)
  }

  private suspend fun awaitState(predicate: (Snapshot) -> Boolean): Snapshot = withTimeout(15_000) {
    var snapshot = state()
    while (!predicate(snapshot)) {
      delay(50)
      snapshot = state()
    }
    snapshot
  }

  private class GatedRewindStore : DataStore<Int> {
    val entered = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Int>()
    override val data: Flow<Int> = flow {
      val _ = entered.complete(Unit)
      emit(release.await())
    }
    override suspend fun updateData(transform: suspend (Int) -> Int): Int = transform(release.await())
  }

  private companion object {
    const val TAG = "PBPauseRewindValidation"
  }
}
