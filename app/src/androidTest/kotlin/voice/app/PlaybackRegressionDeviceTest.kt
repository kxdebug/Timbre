package voice.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.media3.session.MediaBrowser
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.common.rootGraphAs
import voice.core.data.Book
import voice.core.data.BookId
import voice.core.data.repo.BookContentRepo
import voice.core.data.repo.BookRepository
import voice.core.data.repo.ChapterRepo
import voice.core.data.store.AutoRewindAmountStore
import voice.core.data.store.CurrentBookStore
import voice.core.online.OnlineChapterStore
import voice.core.online.OnlinePlaybackCatalog
import voice.core.online.OnlinePreloadSettings
import voice.core.online.OnlinePreloadSettingsStore
import voice.core.online.OnlineSourceBaseUrlStore
import voice.core.online.OnlineSourceCredentialStore
import voice.core.online.OnlineSourceEnabledStore
import voice.core.online.OnlineSourceService
import voice.core.online.OnlineSourceTokenStore
import voice.core.online.OnlineUri
import voice.core.playback.PlayerController
import voice.core.playback.session.MediaId
import voice.core.playback.session.MediaItemProvider
import voice.core.playback.session.PlaybackService
import voice.core.playback.session.toMediaIdOrNull
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class PlaybackRegressionDeviceTest {
  @Inject lateinit var playerController: PlayerController

  @Inject lateinit var bookRepository: BookRepository

  @Inject lateinit var bookContentRepo: BookContentRepo

  @Inject lateinit var chapterRepo: ChapterRepo

  @Inject lateinit var catalog: OnlinePlaybackCatalog

  @Inject lateinit var onlineChapters: OnlineChapterStore

  @Inject lateinit var onlineService: OnlineSourceService

  @Inject lateinit var mediaItemProvider: MediaItemProvider
  @field:[Inject CurrentBookStore] lateinit var currentBookStore: DataStore<BookId?>
  @field:[Inject AutoRewindAmountStore] lateinit var autoRewindStore: DataStore<Int>
  @field:[Inject OnlinePreloadSettingsStore] lateinit var preloadStore: DataStore<OnlinePreloadSettings>
  @field:[Inject OnlineSourceEnabledStore] lateinit var onlineEnabled: DataStore<Boolean>
  @field:[Inject OnlineSourceBaseUrlStore] lateinit var onlineBase: DataStore<String>
  @field:[Inject OnlineSourceCredentialStore] lateinit var onlineCredential: DataStore<String>
  @field:[Inject OnlineSourceTokenStore] lateinit var onlineToken: DataStore<String>

  private val context: Context get() = ApplicationProvider.getApplicationContext()
  private var controller: MediaController? = null
  private var destructionCase = false

  @Before
  fun setUp(): Unit = runBlocking {
    PlaybackDeviceFixtures.assertIsolated(context)
    rootGraphAs<TestGraph>().inject(this@PlaybackRegressionDeviceTest)
    assertTrue(
      bookContentRepo.javaClass.name.contains("BookContentRepoImpl"),
      "device cases require the production Room repository: ${bookContentRepo.javaClass.name}",
    )
    autoRewindStore.updateData { 0 }
    preloadStore.updateData { it.copy(enabled = false) }
    Log.i(TAG, "BEGIN pid=${android.os.Process.myPid()} elapsed=${SystemClock.elapsedRealtime()} repo=${bookContentRepo.javaClass.name}")
  }

  @After
  fun tearDown() {
    if (destructionCase) return
    runBlocking {
      controller?.let { connected ->
        withContext(Dispatchers.Main.immediate) {
          if (connected.isConnected) {
            connected.pause()
            connected.clearMediaItems()
          }
        }
      }
      Unit
    }
  }

  @Test
  fun pb03EqualLengthOnlineDirectoryReplacementUpdatesActualSessionQueue(): Unit = runBlocking {
    PlaybackDeviceFixtures.OnlineServer().use { fixture ->
      configureOnline(fixture)
      val key = "pb03-${SystemClock.elapsedRealtime()}"
      val old = PlaybackDeviceFixtures.onlineBook(key, listOf("A", "B", "C"), 180)
      onlineService.addToShelf(old)
      val id = BookId(OnlineUri.buildBookUri(old.source, old.bookId))
      val book = checkNotNull(catalog.book(id))
      prepare(book, autoPlay = false)
      val _ = awaitState { bookIdOf(it.mediaId) == id && chapterName(it.mediaId) == "A" }
      val initialQueue = withTimeout(15_000) {
        var queue = actualQueue()
        while (queue.size < 3) {
          delay(100)
          queue = actualQueue()
        }
        queue
      }
      assertEquals(listOf("A", "B", "C"), initialQueue.map(::chapterName), "PB03 initial actual session queue prerequisite")
      onlineService.addToShelf(old.copy(chapters = listOf(old.chapters[0], old.chapters[1].copy(id = "D", title = "D"), old.chapters[2])))
      assertEquals(
        listOf("A", "D", "C"),
        onlineChapters.chapters(old.key).map {
          it.id
        },
        "PB03 dedicated chapter-store mutation prerequisite",
      )
      assertEquals(
        listOf("A", "D", "C"),
        checkNotNull(catalog.book(id)).chapters.map {
          OnlineUri.parse(it.id.value)?.chapterId
        },
        "PB03 catalog exposes the replaced directory prerequisite",
      )
      delay(1_000)
      val actual = actualQueue()
      Log.i(TAG, "PB03 actual queue=$actual expected=A,D,C requests=${fixture.events}")
      assertEquals(listOf("A", "D", "C"), actual.map(::chapterName), "PB03 actual production MediaSession must publish replacement D")
    }
  }

  @Test
  fun pb04PlayableBrowserChapterActuallySelectsTargetChapter(): Unit = runBlocking {
    val old = persistLocal("pb04-old-${SystemClock.elapsedRealtime()}")
    val target = persistLocal("pb04-target-${SystemClock.elapsedRealtime()}")
    prepare(old, autoPlay = false)
    val browser = withContext(Dispatchers.Main.immediate) {
      MediaBrowser.Builder(context, token()).buildAsync()
    }.await()
    try {
      val bookId = Json.encodeToString(MediaId.serializer(), MediaId.Book(target.id))
      val result = withContext(Dispatchers.Main.immediate) { browser.getChildren(bookId, 0, 100, null).await() }
      val children = checkNotNull(result.value)
      assertTrue(children.size >= 2, "browser chapter prerequisite")
      val chosen = children[1]
      assertEquals(true, chosen.mediaMetadata.isPlayable, "production browser advertises the target as playable")
      withContext(Dispatchers.Main.immediate) {
        browser.setMediaItem(chosen)
        browser.prepare()
        browser.play()
      }
      delay(1_000)
      val actual = actualQueue()
      val current = snapshot()
      Log.i(TAG, "PB04 selected=${chosen.mediaId} actual=$current queue=$actual")
      assertEquals(
        target.id,
        bookIdOf(current.mediaId),
        "PB04 a fresh observer must see the target book, not a controller's optimistic masking timeline",
      )
      assertEquals(chosen.mediaId, current.mediaId, "PB04 target chapter/mark must be current")
    } finally {
      withContext(Dispatchers.Main.immediate) { browser.release() }
    }
  }

  @Test
  fun pb07PausedChoiceOfChapter37DoesNotResolveSavedChapter1(): Unit = runBlocking {
    PlaybackDeviceFixtures.OnlineServer().use { fixture ->
      configureOnline(fixture)
      val online = PlaybackDeviceFixtures.onlineBook("pb07-${SystemClock.elapsedRealtime()}", (1..37).map { "c$it" }, 180)
      onlineService.addToShelf(online)
      val book = checkNotNull(catalog.book(BookId(OnlineUri.buildBookUri(online.source, online.bookId))))
      prepare(book, autoPlay = false)
      withContext(Dispatchers.Main.immediate) {
        playerController.setPosition(book, book.chapters[36].id, 0)
      }
      val selected = awaitState { chapterName(it.mediaId) == "c37" }
      Log.i(TAG, "PB07 paused selected=$selected resolves=${fixture.resolves}")
      val wronglyResolvedSavedChapter = fixture.resolves.filter {
        Json.parseToJsonElement(it.body).jsonObject["chapter_id"]?.jsonPrimitive?.content ==
          "c1"
      }
      assertTrue(
        wronglyResolvedSavedChapter.isEmpty(),
        "PB07 choosing c37 must not consume source audio budget on saved c1; wrong=$wronglyResolvedSavedChapter all=${fixture.resolves}",
      )
    }
  }

  @Test
  fun pb09UnknownOnlineChapterCanPlayBeyondThirtyMinutes(): Unit = runBlocking {
    PlaybackDeviceFixtures.OnlineServer(seconds = 45 * 60).use { fixture ->
      configureOnline(fixture)
      val online = PlaybackDeviceFixtures.onlineBook("pb09-${SystemClock.elapsedRealtime()}", listOf("long", "next"), 0)
      onlineService.addToShelf(online)
      val book = checkNotNull(catalog.book(BookId(OnlineUri.buildBookUri(online.source, online.bookId))))
      prepare(book, autoPlay = true)
      val before = awaitState { it.playing }
      withContext(Dispatchers.Main.immediate) { checkNotNull(controller).seekTo(0, 1_798_000) }
      val reached = awaitState { it.positionMs >= 1_798_000 || chapterName(it.mediaId) == "next" }
      delay(4_000)
      val after = snapshot()
      Log.i(
        TAG,
        "PB09 before=$before reached=$reached after=$after measured=${catalog.measuredDurationMs(
          online.source,
          online.bookId,
          "long",
        )} requests=${fixture.events}",
      )
      assertEquals("long", chapterName(after.mediaId), "PB09 the 45 minute source must not auto-transition at its placeholder clip")
      assertTrue(after.positionMs > 1_800_000, "PB09 playback must cross 30 minutes on the original item: $after")
    }
  }

  @Test
  fun pb06SameControllerRecoversAfterOneRealBindFailure(): Unit = runBlocking {
    val bridge = PlaybackDeviceFixtures.FailFirstBindContext(context)
    val subject = PlayerController(bridge, currentBookStore, bookContentRepo, mediaItemProvider, catalog)
    val first = withContext(Dispatchers.Main.immediate) { withTimeout(10_000) { subject.awaitConnect() } }
    assertEquals(null, first, "PB06 prerequisite: the first real bind attempt must fail")
    assertEquals(1, bridge.attempts.get(), "PB06 prerequisite: the bridge rejected exactly one actual service bind")
    val healthy = withContext(Dispatchers.Main.immediate) { MediaController.Builder(context, token()).buildAsync() }.await()
    withContext(Dispatchers.Main.immediate) {
      assertTrue(healthy.isConnected, "PB06 prerequisite: production service accepts an independent real connection after the rejection")
      healthy.release()
    }
    var recovered: MediaController? = null
    try {
      recovered = withContext(Dispatchers.Main.immediate) { withTimeout(10_000) { subject.awaitConnect() } }
      Log.i(TAG, "PB06 first=$first recovered=$recovered bindAttempts=${bridge.attempts.get()}")
      assertTrue(
        recovered != null,
        "PB06 the same production PlayerController must rebuild a failed connection; bindAttempts=${bridge.attempts.get()}",
      )
      val connection = checkNotNull(recovered)
      withContext(Dispatchers.Main.immediate) { assertTrue(connection.isConnected) }
      assertTrue(bridge.attempts.get() >= 2, "PB06 recovery must make a new real bind")
    } finally {
      withContext(Dispatchers.Main.immediate) { recovered?.release() }
    }
  }

  @Test
  fun pb01ServiceDestructionKeepsRealAndroidMainResponsive(): Unit = runBlocking {
    destructionCase = true
    val book = persistLocal("pb01-${SystemClock.elapsedRealtime()}")
    prepare(book, autoPlay = false)
    val connected = checkNotNull(controller)
    withContext(Dispatchers.Main.immediate) {
      connected.seekTo(0, 10_000)
      connected.stop()
      connected.release()
    }
    val heartbeat = CountDownLatch(1)
    val stopped = context.stopService(Intent(context, PlaybackService::class.java))
    Log.i(
      TAG,
      "PB01 stopService=$stopped elapsed=${SystemClock.elapsedRealtime()} currentStore=${currentBookStore.data.first()} repo=${bookContentRepo.javaClass.name}",
    )
    Handler(Looper.getMainLooper()).postDelayed({
      Log.i(TAG, "PB01 MAIN_HEARTBEAT elapsed=${SystemClock.elapsedRealtime()}")
      heartbeat.countDown()
    }, 500)
    assertTrue(stopped, "PB01 prerequisite: real service stop requested; externally verify all bindings are gone")
    val responsive = withContext(Dispatchers.IO) { heartbeat.await(5, TimeUnit.SECONDS) }
    if (!responsive) {
      val stack = Looper.getMainLooper().thread.stackTrace.joinToString("\n")
      Log.e(TAG, "PB01 MAIN_STALLED real main stack:\n$stack")
      assertTrue(
        stack.contains("PlaybackService") && stack.contains("runBlocking"),
        "PB01 no heartbeat alone is inconclusive; expected production destruction blocking stack:\n$stack",
      )
    }
    assertTrue(
      responsive,
      "PB01 real Android Main did not run heartbeat after stopping production service; external watchdog must collect stack and terminate only the validation package",
    )
  }

  private suspend fun persistLocal(key: String): Book = persist(PlaybackDeviceFixtures.localBook(context, key))

  private suspend fun persist(book: Book): Book {
    book.chapters.forEach { chapterRepo.put(it) }
    bookContentRepo.put(book.content)
    return book
  }

  private suspend fun configureOnline(fixture: PlaybackDeviceFixtures.OnlineServer) {
    onlineEnabled.updateData { true }
    onlineBase.updateData { fixture.baseUrl }
    onlineCredential.updateData { "playback-validation" }
    onlineToken.updateData { "pb-validation" }
  }

  private suspend fun prepare(
    book: Book,
    autoPlay: Boolean,
  ) {
    withTimeout(20_000) {
      withContext(Dispatchers.Main.immediate) {
        playerController.playBook(book, autoPlay)
        controller = playerController.awaitConnect()
      }
    }
  }

  private fun token() = SessionToken(context, ComponentName(context, PlaybackService::class.java))

  private data class Snapshot(
    val mediaId: String?,
    val positionMs: Long,
    val playing: Boolean,
    val state: Int,
    val clipEndMs: Long?,
  )

  private suspend fun snapshot(): Snapshot = withContext(Dispatchers.Main.immediate) {
    val connected = checkNotNull(controller)
    Snapshot(
      connected.currentMediaItem?.mediaId,
      connected.currentPosition,
      connected.isPlaying,
      connected.playbackState,
      connected.currentMediaItem?.clippingConfiguration?.endPositionMs,
    )
  }

  private suspend fun awaitState(condition: (Snapshot) -> Boolean): Snapshot = withTimeout(15_000) {
    var value = snapshot()
    while (!condition(value)) {
      delay(100)
      value = snapshot()
    }
    value
  }

  private suspend fun actualQueue(): List<String> {
    val observer = withContext(Dispatchers.Main.immediate) { MediaController.Builder(context, token()).buildAsync() }.await()
    return try {
      withContext(Dispatchers.Main.immediate) {
        List(observer.mediaItemCount) { observer.getMediaItemAt(it).mediaId }
      }
    } finally {
      withContext(Dispatchers.Main.immediate) { observer.release() }
    }
  }

  private fun bookIdOf(raw: String?): BookId? = when (val id = raw?.toMediaIdOrNull()) {
    is MediaId.Book -> id.id
    is MediaId.Chapter -> id.bookId
    is MediaId.ChapterMark -> id.bookId
    else -> null
  }

  private fun chapterName(raw: String?): String? = when (val id = raw?.toMediaIdOrNull()) {
    is MediaId.Chapter -> OnlineUri.parse(id.chapterId.value)?.chapterId
    is MediaId.ChapterMark -> OnlineUri.parse(id.chapterId.value)?.chapterId
    else -> null
  }

  private companion object {
    const val TAG = "PBDeviceValidation"
  }
}
