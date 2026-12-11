package voice.app

import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.json.Json
import voice.core.analytics.api.Analytics
import voice.core.common.DispatcherProvider
import voice.core.common.rootGraphAs
import voice.core.data.BookId
import voice.core.data.GridMode
import voice.core.data.repo.BookContentRepo
import voice.core.data.repo.BookRepository
import voice.core.data.repo.ChapterRepo
import voice.core.featureflag.MemoryFeatureFlag
import voice.core.online.OnlineBook
import voice.core.online.OnlineChapterPrefetcher
import voice.core.online.OnlineChapterRef
import voice.core.online.OnlineChapterStore
import voice.core.online.OnlinePrefetchRun
import voice.core.online.OnlinePreloadSettings
import voice.core.online.OnlineUri
import voice.core.playback.PlayerController
import voice.core.playback.misc.VolumeGain
import voice.core.playback.misc.VolumeGainSetter
import voice.core.playback.player.VoicePlayer
import voice.core.playback.playstate.PlayStateManager
import voice.core.playback.session.ImageFileProvider
import voice.core.playback.session.MediaId
import voice.core.playback.session.MediaItemProvider
import voice.core.playback.session.toMediaIdOrNull
import voice.core.sleeptimer.SleepTimer
import voice.core.sleeptimer.SleepTimerMode
import voice.core.sleeptimer.SleepTimerState
import voice.features.bookOverview.di.BookOverviewGraph
import voice.features.bookOverview.overview.BookOverviewViewModel
import voice.navigation.Destination
import voice.navigation.NavigationCommand
import voice.navigation.Navigator
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.lang.reflect.Proxy
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Only audio transport is mapped to WAV; all playlist assembly and selection use production classes. */
internal class BookshelfSearchPlaybackDeviceFixture(val search: BookshelfSearchDeviceFixtures) : AutoCloseable {
  private val job = SupervisorJob()
  private val scope = CoroutineScope(Dispatchers.Main.immediate + job)
  private val diskScope = CoroutineScope(Dispatchers.IO + job)
  private val dispatchers = DispatcherProvider(Dispatchers.Main, Dispatchers.IO, Dispatchers.Main.immediate)
  private val currentDisk = DataStoreFactory.create(
    serializer = object : Serializer<BookId?> {
      override val defaultValue: BookId? = search.bookId
      override suspend fun readFrom(input: InputStream): BookId? =
        Json.decodeFromString(BookId.serializer().nullable, input.readBytes().toString(Charsets.UTF_8))
      override suspend fun writeTo(
        t: BookId?,
        output: OutputStream,
      ) {
        output.write(Json.encodeToString(BookId.serializer().nullable, t).toByteArray(Charsets.UTF_8))
      }
    },
    scope = diskScope,
    produceFile = { File(search.root, "stores/real-playback-current.json") },
  )
  val current = SearchPlaybackCurrentStore(currentDisk)
  val navigation = CopyOnWriteArrayList<Destination>()
  val controlId = BookId(OnlineUri.buildBookUri(BOOKSHELF_SEARCH_SOURCE, "playback-control"))
  private lateinit var controlBefore: OnlineBook
  private lateinit var membershipsBefore: Map<String, String>
  private val navigator = Navigator()
  private var raw: ExoPlayer? = null
  private var voice: VoicePlayer? = null
  private var session: MediaSession? = null
  private var connected: MediaController? = null
  private var observer: MediaController? = null
  private var model: BookOverviewViewModel? = null
  private var controller: PlayerController? = null
  private var modelScope: CoroutineScope? = null
  private var controllerScope: CoroutineScope? = null

  suspend fun prepare() {
    assertEquals("app.timbre.audiobook.validation", search.application.packageName)
    search.seed()
    search.service.addToShelf(
      OnlineBook(
        BOOKSHELF_SEARCH_SOURCE,
        "playback-control",
        "BSH untouched playback control",
        chapters = searchDeviceChapters(),
        currentChapterId = "c2",
        positionMs = 24_000,
      ),
    )
    controlBefore = assertNotNull(search.service.shelfBook("$BOOKSHELF_SEARCH_SOURCE::playback-control"))
    search.collections.importBooks("BSH History", listOf(search.bookId, controlId))
    membershipsBefore = search.collections.state.first().bookFolders.toMap()
    assertEquals(membershipsBefore[search.bookId.value], membershipsBefore[controlId.value])
    assertNotNull(membershipsBefore[controlId.value])
    val wav = File(search.root, "real-playback.wav")
    writePlaybackWav(wav)
    val repo = noLocalPlaybackRepository(BookRepository::class.java)
    val content = noLocalPlaybackRepository(BookContentRepo::class.java)
    val items =
      MediaItemProvider(
        repo,
        search.application,
        noLocalPlaybackRepository(ChapterRepo::class.java),
        content,
        ImageFileProvider(search.application),
        current,
      )
    val token = withContext(Dispatchers.Main.immediate) {
      val transport = ResolvingDataSource.Factory(DefaultDataSource.Factory(search.application)) { spec ->
        val ref = OnlineUri.parse(spec.uri.toString())
        check(ref != null && ref.source == BOOKSHELF_SEARCH_SOURCE && ref.bookId in setOf("book", "playback-control")) {
          "Unexpected audio outside the isolated search fixture: ${spec.uri}"
        }
        spec.withUri(Uri.fromFile(wav))
      }
      val actual = ExoPlayer.Builder(search.application)
        .setMediaSourceFactory(DefaultMediaSourceFactory(transport))
        .build().also {
          raw = it
          it.volume = 0F
        }
      val player = VoicePlayer(
        actual, repo, current, PlaybackSettingStore(30), PlaybackSettingStore(true), PlaybackSettingStore(0),
        items, search.catalog, cachedPlaybackAudio(), PlaybackSettingStore(OnlinePreloadSettings(enabled = false)), scope,
        VolumeGain(VolumeGainSetter()), disabledPlaybackSleepTimer(),
        object : Analytics {
          override fun screenView(screenName: String): Unit = Unit
          override fun event(
            name: String,
            params: Map<String, String>,
          ): Unit = Unit
        },
        dispatchers,
      ).also { voice = it }
      MediaSession.Builder(search.application, player)
        .setId("bsh-real-${UUID.randomUUID()}")
        .setCallback(object : MediaSession.Callback {
          // The in-process session accepts the production URI-less Book placeholder.
          // VoicePlayer still resolves that Book and assembles all real chapter items.
          override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
          ): ListenableFuture<List<MediaItem>> = Futures.immediateFuture(mediaItems.toList())
        })
        .build().also { session = it }.token
    }
    connected = withContext(Dispatchers.Main.immediate) { MediaController.Builder(search.application, token).buildAsync() }.await()
    observer = withContext(Dispatchers.Main.immediate) { MediaController.Builder(search.application, token).buildAsync() }.await()
    withContext(Dispatchers.Main.immediate) {
      val subject = PlayerController(search.application, current, content, items, search.catalog)
      subject.javaClass.getDeclaredField("_controller").apply {
        isAccessible = true
      }.set(subject, CompletableDeferred(assertNotNull(connected)))
      controller = subject
      controllerScope = playbackField(subject, "scope")
      model = createViewModel(subject, repo)
      modelScope = playbackField(assertNotNull(model), "scope")
      scope.launch(start = CoroutineStart.UNDISPATCHED) {
        navigator.navigationCommands.collect { command ->
          if (command is NavigationCommand.GoTo) navigation += command.destination
        }
      }
    }
    val initial = assertNotNull(search.catalog.book(search.bookId))
    withContext(Dispatchers.Main.immediate) { assertNotNull(controller).playBook(initial, autoPlay = true) }
    awaitRawReady("c1")
    withContext(Dispatchers.Main.immediate) {
      assertNotNull(voice).pause()
      assertNotNull(raw).seekTo(0, 12_000)
    }
    awaitSnapshot {
      it.rawChapter == "c1" && it.observedChapter == "c1" && it.rawPosition == 12_000L && !it.playWhenReady &&
        it.rawState == Player.STATE_READY
    }
    search.note(
      "BSH07 actual production VoicePlayer queue precondition=${snapshot()}; isolated WAV transport, not PlaybackService or full application navigation",
    )
  }

  fun onBookClick(id: BookId) {
    assertNotNull(model).onSearchBookClick(id)
  }

  suspend fun selectionJob(): Job = withContext(Dispatchers.Main.immediate) { playbackField(assertNotNull(model), "searchPlaybackJob") }

  suspend fun awaitSelectionJob() {
    val selection = selectionJob()
    withTimeout(10_000) { selection.join() }
  }

  suspend fun assertSelectedAndPlay(chapter: String) {
    awaitSelectionJob()
    withTimeout(5_000) { while (navigation.isEmpty()) delay(25) }
    awaitSnapshot {
      it.rawChapter == chapter && it.observedChapter == chapter && it.rawPosition == 0L && it.observedPosition < 2_000L &&
        !it.playWhenReady
    }
    assertNull(search.catalog.pendingStartToken(search.bookId))
    assertEquals(listOf(Destination.Playback(search.bookId)), navigation.toList())
    withContext(Dispatchers.Main.immediate) { assertNotNull(controller).playPause() }
    awaitRawReady(chapter)
    val actual = snapshot()
    assertEquals(search.bookId, actual.rawBook)
    assertEquals(search.bookId, actual.observedBook)
    assertEquals(chapter, actual.rawChapter)
    assertEquals(chapter, actual.observedChapter)
    assertEquals(2, actual.rawCount)
    assertEquals(2, actual.observedCount)
    assertTrue(actual.rawPosition in 0L until 2_000L, "Actual ExoPlayer starts the selected chapter at zero: $actual")
    assertTrue(actual.observedPosition in 0L until 2_000L, "Independent session observer sees the selected start: $actual")
    assertTrue(actual.playWhenReady)
    assertNull(actual.error)
    assertControlSurvives()
    search.note("BSH07 actual VM→PlayerController→VoicePlayer→MediaSession after play=$actual navigation=$navigation")
  }

  suspend fun snapshot(): SearchPlaybackSnapshot = withContext(Dispatchers.Main.immediate) {
    val actual = assertNotNull(raw)
    val remote = assertNotNull(observer)
    val actualId = actual.currentMediaItem?.mediaId?.toMediaIdOrNull()
    val remoteId = remote.currentMediaItem?.mediaId?.toMediaIdOrNull()
    SearchPlaybackSnapshot(
      playbackBookId(actualId), playbackBookId(remoteId), chapterOf(actualId), chapterOf(remoteId), actual.currentPosition,
      remote.currentPosition, actual.mediaItemCount, remote.mediaItemCount, actual.playbackState,
      actual.playWhenReady, actual.playerError?.toString(),
    )
  }

  suspend fun awaitSnapshot(predicate: (SearchPlaybackSnapshot) -> Boolean) {
    withTimeout(10_000) {
      while (true) {
        val actual = snapshot()
        check(actual.error == null) { "Playback fixture error: $actual" }
        if (predicate(actual)) break
        delay(25)
      }
    }
  }

  suspend fun assertControlSurvives() {
    assertEquals(controlBefore, search.service.shelfBook("$BOOKSHELF_SEARCH_SOURCE::playback-control"))
    val control = assertNotNull(search.catalog.content(controlId))
    assertEquals("c2", OnlineUri.parse(control.currentChapter.value)?.chapterId)
    assertEquals(24_000L, control.positionInChapter)
    assertEquals(membershipsBefore, search.collections.state.first().bookFolders)
    assertEquals(
      setOf(search.bookId, controlId),
      search.books.data.first().map {
        BookId(OnlineUri.buildBookUri(it.source, it.bookId))
      }.toSet(),
    )
  }

  private suspend fun awaitRawReady(chapter: String) {
    awaitSnapshot { it.rawChapter == chapter && it.observedChapter == chapter && it.rawState == Player.STATE_READY && it.playWhenReady }
  }

  private fun createViewModel(
    subject: PlayerController,
    repo: BookRepository,
  ): BookOverviewViewModel {
    val template = rootGraphAs<BookOverviewGraph.Factory.Provider>().bookOverviewGraphProviderFactory.create().bookOverviewViewModel
    try {
      return BookOverviewViewModel(
        repo = repo,
        cloudDriveLibrary = playbackField(
          template,
          "cloudDriveLibrary",
        ),
        webDavLibrary = playbackField(template, "webDavLibrary"), mediaScanner = playbackField(template, "mediaScanner"),
        playStateManager = PlayStateManager(), playerController = subject, appInfoProvider = playbackField(template, "appInfoProvider"),
        playButtonLongPressHintStore = PlaybackSettingStore("validation"), currentBookStoreDataStore = current,
        gridModeStore = PlaybackSettingStore(GridMode.LIST), discoverPageStore = PlaybackSettingStore(true),
        gridCount = playbackField(
          template,
          "gridCount",
        ),
        navigator = navigator, recentBookSearchDao = playbackField(template, "recentBookSearchDao"),
        search = playbackField(
          template,
          "search",
        ),
        deviceHasStoragePermissionBug = playbackField(template, "deviceHasStoragePermissionBug"),
        experimentalPlaybackPersistenceFeatureFlag = MemoryFeatureFlag(false), kioskModeFeatureFlag = MemoryFeatureFlag(false),
        updateNotifier = playbackField(template, "updateNotifier"), announcementNotifier = playbackField(template, "announcementNotifier"),
        onlineBooksStore = search.books, discoverHintShownStore = PlaybackSettingStore(false),
        onlineChapterStore = playbackField<OnlineChapterStore>(
          search.catalog,
          "chapterStore",
        ),
        onlinePlaybackCatalog = search.catalog, dispatcherProvider = dispatchers,
      )
    } finally {
      playbackField<CoroutineScope>(template, "scope").cancel()
    }
  }

  override fun close() {
    current.beforeUpdate = {}
    runBlocking {
      withTimeout(10_000) {
        modelScope?.coroutineContext?.get(Job)?.cancelAndJoin()
        controllerScope?.coroutineContext?.get(Job)?.cancelAndJoin()
        withContext(Dispatchers.Main.immediate) {
          observer?.release()
          connected?.release()
          voice?.stop()
          session?.release()
          raw?.release()
        }
        job.cancelAndJoin()
        playbackField<CoroutineScope>(navigator, "scope").coroutineContext[Job]?.cancelAndJoin()
      }
    }
  }
}

internal data class SearchPlaybackSnapshot(
  val rawBook: BookId?,
  val observedBook: BookId?,
  val rawChapter: String?,
  val observedChapter: String?,
  val rawPosition: Long,
  val observedPosition: Long,
  val rawCount: Int,
  val observedCount: Int,
  val rawState: Int,
  val playWhenReady: Boolean,
  val error: String?,
)

internal class SearchPlaybackCurrentStore(private val delegate: DataStore<BookId?>) : DataStore<BookId?> {
  @Volatile var beforeUpdate: suspend () -> Unit = {}
  override val data: Flow<BookId?> get() = delegate.data
  override suspend fun updateData(transform: suspend (BookId?) -> BookId?): BookId? {
    beforeUpdate()
    return delegate.updateData(transform)
  }
}

private class PlaybackSettingStore<T>(initial: T) : DataStore<T> {
  private val mutex = Mutex()
  private val state = MutableStateFlow(initial)
  override val data: Flow<T> = state
  override suspend fun updateData(transform: suspend (T) -> T): T = mutex.withLock { transform(state.value).also { state.value = it } }
}

private fun playbackBookId(id: MediaId?): BookId? = when (id) {
  is MediaId.Book -> id.id
  is MediaId.Chapter -> id.bookId
  is MediaId.ChapterMark -> id.bookId
  else -> null
}

private fun chapterOf(id: MediaId?): String? {
  val chapter = when (id) {
    is MediaId.Chapter -> id.chapterId
    is MediaId.ChapterMark -> id.chapterId
    else -> null
  }
  return chapter?.value?.let(OnlineUri::parse)?.chapterId
}

private fun cachedPlaybackAudio(): OnlineChapterPrefetcher = object : OnlineChapterPrefetcher {
  override suspend fun cachedChaptersAhead(
    startRef: OnlineChapterRef,
    max: Int,
  ): Int = 0
  override suspend fun prefetchNext(
    startRef: OnlineChapterRef,
    count: Int,
    stillWanted: () -> Boolean,
  ): OnlinePrefetchRun = error("Prefetch is disabled in the isolated playback fixture")
  override fun autoCachedBytes(): MutableStateFlow<Long> = MutableStateFlow(0L)
  override fun isCached(ref: OnlineChapterRef): Boolean =
    ref.source == BOOKSHELF_SEARCH_SOURCE && ref.bookId in setOf("book", "playback-control")
}

private fun disabledPlaybackSleepTimer(): SleepTimer = object : SleepTimer {
  override val state = MutableStateFlow<SleepTimerState>(SleepTimerState.Disabled)
  override fun enable(mode: SleepTimerMode): Unit = error("Sleep timer is unused in the isolated playback fixture")
  override fun disable(): Unit = Unit
}

private fun <T> noLocalPlaybackRepository(type: Class<T>): T {
  @Suppress("UNCHECKED_CAST")
  return Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, arguments ->
    when (method.name) {
      "get" -> null
      "updateBook" -> {
        val id = arguments?.firstOrNull() as? BookId
        check(id?.value?.let(OnlineUri::parseBookUri)?.source == BOOKSHELF_SEARCH_SOURCE)
        Unit
      }
      "toString" -> "IsolatedOnlinePlayback-${type.simpleName}"
      else -> error("Unexpected local repository call in online playback: ${method.name}")
    }
  } as T
}

private fun <T> playbackField(
  instance: Any,
  name: String,
): T {
  @Suppress("UNCHECKED_CAST")
  return instance.javaClass.getDeclaredField(name).run {
    isAccessible = true
    get(instance) as T
  }
}

private fun writePlaybackWav(file: File) {
  val samples = 8_000 * 60
  DataOutputStream(file.outputStream().buffered()).use { output ->
    fun int(value: Int) = output.writeInt(Integer.reverseBytes(value))
    fun short(value: Int) = output.writeShort(java.lang.Short.reverseBytes(value.toShort()).toInt())
    output.writeBytes("RIFF")
    int(36 + samples)
    output.writeBytes("WAVEfmt ")
    int(16)
    short(1)
    short(1)
    int(8_000)
    int(8_000)
    short(1)
    short(8)
    output.writeBytes("data")
    int(samples)
    output.write(ByteArray(samples) { 0x80.toByte() })
  }
}
