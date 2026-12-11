package voice.app

import android.app.Application
import android.content.ContentResolver
import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.InternalComposeApi
import androidx.compose.runtime.currentComposer
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import voice.core.common.DispatcherProvider
import voice.core.data.BookId
import voice.core.data.ChapterId
import voice.core.data.repo.BookContentRepo
import voice.core.data.repo.BookRepository
import voice.core.data.repo.ChapterRepo
import voice.core.online.ExtensionOnlineSource
import voice.core.online.OnlineBook
import voice.core.online.OnlineChapter
import voice.core.online.OnlineChapterStore
import voice.core.online.OnlineCoverStore
import voice.core.online.OnlinePlaybackCatalog
import voice.core.online.OnlineSearchResult
import voice.core.online.OnlineSourceClient
import voice.core.online.OnlineSourceInfo
import voice.core.online.OnlineSourceService
import voice.core.online.OnlineUri
import voice.core.playback.PlayerController
import voice.core.playback.session.ImageFileProvider
import voice.core.playback.session.MediaId
import voice.core.playback.session.MediaItemProvider
import voice.features.bookOverview.collections.model.ShelfCollectionsStore
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.lang.reflect.Proxy
import java.util.UUID
import kotlin.test.assertEquals

internal const val BOOKSHELF_SEARCH_DEVICE_TAG = "BookshelfSearchRegression"
internal const val BOOKSHELF_SEARCH_SOURCE = "jdr:bsh:search"

internal class BookshelfSearchDeviceBackend : ExtensionOnlineSource {
  @Volatile var results: List<OnlineSearchResult> = emptyList()
  override fun handles(source: String): Boolean = source == BOOKSHELF_SEARCH_SOURCE
  override suspend fun hasEnabledSources(): Boolean = true
  override suspend fun enabledSourceInfos(): List<OnlineSourceInfo> = listOf(OnlineSourceInfo(BOOKSHELF_SEARCH_SOURCE))
  override suspend fun search(
    source: String,
    keyword: String,
  ): List<OnlineSearchResult> = results
  override suspend fun chapters(
    source: String,
    bookId: String,
  ): List<OnlineChapter> = searchDeviceChapters()
  override suspend fun resolveDirectUrl(
    source: String,
    bookId: String,
    chapterId: String,
    order: Int?,
  ): voice.core.online.ResolvedStream? = null
}

private class SearchDeviceApplication(
  private val actual: Application,
  private val directory: File,
) : Application() {
  override fun getFilesDir(): File = directory
  override fun getCacheDir(): File = File(directory, "cache").apply { mkdirs() }
  override fun getContentResolver(): ContentResolver = actual.contentResolver
  override fun getPackageName(): String = actual.packageName
}

internal fun searchDeviceChapters(): List<OnlineChapter> = listOf(
  OnlineChapter("c1", "BSH first chapter", 60, 1),
  OnlineChapter("c2", "BSH second chapter", 60, 2),
)

internal class BookshelfSearchDeviceFixtures(private val caseId: String) : AutoCloseable {
  val application: Application = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
  val root: File
  private val job = SupervisorJob()
  private val scope = CoroutineScope(Dispatchers.IO + job)
  private val json = Json {
    encodeDefaults = true
    ignoreUnknownKeys = true
  }
  private val dispatchers = DispatcherProvider(Dispatchers.IO + job, Dispatchers.IO + job, Dispatchers.IO + job)
  val backend = BookshelfSearchDeviceBackend()
  val books: DataStore<List<OnlineBook>>
  val collections: ShelfCollectionsStore
  val service: OnlineSourceService
  val catalog: OnlinePlaybackCatalog
  val bookId = BookId(OnlineUri.buildBookUri(BOOKSHELF_SEARCH_SOURCE, "book"))
  val result = OnlineSearchResult(BOOKSHELF_SEARCH_SOURCE, "book", "BSH controlled book", trackCount = 2)
  private val http = OkHttpClient()
  private var player: ExoPlayer? = null
  private var session: MediaSession? = null
  private var controller: MediaController? = null
  var playerController: PlayerController? = null
    private set

  init {
    assertEquals("app.timbre.audiobook.validation", application.packageName)
    root = File(application.cacheDir, "bookshelf-search-$caseId-${UUID.randomUUID()}").apply { check(mkdirs()) }
    books = store("books", emptyList(), ListSerializer(OnlineBook.serializer()))
    val chapterStore = OnlineChapterStore(File(root, "chapters"))
    val covers = OnlineCoverStore(File(root, "covers"))
    collections = ShelfCollectionsStore(SearchDeviceApplication(application, File(root, "folders").apply { mkdirs() }))
    service = newSearchDeviceComponent(
      OnlineSourceService::class.java,
      store("enabled", false, Boolean.serializer()), store("base", "", String.serializer()),
      store("credential", "", String.serializer()), store("token", "", String.serializer()), books,
      chapterStore, covers, http, OnlineSourceClient.create(http), dispatchers, setOf(backend),
    )
    catalog = OnlinePlaybackCatalog(service, books, chapterStore)
    note("root=$root; isolated Android stores; actual Compose component interactions, not application navigation end-to-end")
  }

  private fun <T> store(
    name: String,
    initial: T,
    serializer: KSerializer<T>,
  ): DataStore<T> = DataStoreFactory.create(
    serializer = object : Serializer<T> {
      override val defaultValue: T = initial
      override suspend fun readFrom(input: InputStream): T = json.decodeFromString(serializer, input.readBytes().toString(Charsets.UTF_8))
      override suspend fun writeTo(
        t: T,
        output: OutputStream,
      ) {
        output.write(json.encodeToString(serializer, t).toByteArray(Charsets.UTF_8))
      }
    },
    scope = scope,
    produceFile = { File(root, "stores/$name.json") },
  )

  suspend fun seed() {
    service.addToShelf(
      OnlineBook(
        BOOKSHELF_SEARCH_SOURCE,
        "book",
        result.title,
        chapters = searchDeviceChapters(),
        currentChapterId = "c1",
        positionMs = 12_000,
      ),
    )
  }

  @OptIn(InternalComposeApi::class)
  @Suppress("ktlint:compose:modifier-missing-check")
  @Composable
  fun Results() {
    val entry = remember {
      Class.forName("voice.features.bookOverview.search.OnlineSearchSectionKt")
        .declaredMethods.single { it.name == "OnlineSearchResults" && it.parameterCount == 8 }
        .apply { isAccessible = true }
    }
    val state = remember(service, catalog) {
      val retrySources: () -> Unit = {}
      newSearchDeviceComponent(
        Class.forName("voice.features.bookOverview.search.OnlineSearchState"),
        service, catalog, true, true, true, false, listOf(OnlineSourceInfo(BOOKSHELF_SEARCH_SOURCE)), retrySources,
      )
    }
    val onBookClick: (BookId) -> Unit = {}
    invokeSearchComposable(entry, "controlled", BOOKSHELF_SEARCH_SOURCE, state, Modifier.fillMaxSize(), onBookClick, currentComposer, 0, 0)
  }

  @OptIn(InternalComposeApi::class)
  @Composable
  fun Details(onBookClick: (BookId) -> Unit = {}) {
    val entry = remember {
      Class.forName("voice.features.bookOverview.search.OnlineSearchSectionKt")
        .declaredMethods.single { it.name == "OnlineChaptersDialog" && it.parameterCount == 7 }
        .apply { isAccessible = true }
    }
    val onDismiss: () -> Unit = {}
    invokeSearchComposable(entry, service, catalog, result, onDismiss, onBookClick, currentComposer, 0)
  }

  suspend fun prepareReadyQueue() {
    val wav = File(root, "synthetic.wav")
    writeSearchWav(wav)
    val items = searchDeviceChapters().map { chapter ->
      MediaItem.Builder().setUri(android.net.Uri.fromFile(wav))
        .setMediaId(
          json.encodeToString(
            MediaId.serializer(),
            MediaId.Chapter(bookId, ChapterId(OnlineUri.build(BOOKSHELF_SEARCH_SOURCE, "book", chapter.id))),
          ),
        )
        .build()
    }
    val connected = withContext(Dispatchers.Main.immediate) {
      val player = ExoPlayer.Builder(application).build().also { this@BookshelfSearchDeviceFixtures.player = it }
      val session = MediaSession.Builder(application, player).setId("bsh-${UUID.randomUUID()}").build().also {
        this@BookshelfSearchDeviceFixtures.session =
          it
      }
      player.setMediaItems(items)
      player.seekTo(0, 12_000)
      player.prepare()
      MediaController.Builder(application, session.token).buildAsync()
    }.await()
    controller = connected
    withTimeout(10_000) {
      while (!withContext(Dispatchers.Main.immediate) {
          player?.playbackState == Player.STATE_READY &&
            connected.playbackState == Player.STATE_READY
        }
      ) {
        delay(25)
      }
    }
    val current: DataStore<BookId?> = store("current-book", bookId, BookId.serializer().nullable)
    val contentRepo = absentLocalRepository(BookContentRepo::class.java)
    val provider = MediaItemProvider(
      absentLocalRepository(BookRepository::class.java),
      application,
      absentLocalRepository(ChapterRepo::class.java),
      contentRepo,
      ImageFileProvider(application),
      current,
    )
    val subject = PlayerController(application, current, contentRepo, provider, catalog)
    PlayerController::class.java.getDeclaredField("_controller").apply { isAccessible = true }.set(subject, CompletableDeferred(connected))
    playerController = subject
    note("ready queue=${snapshot()} position=12000; actual ExoPlayer + MediaSession + PlayerController, synthetic local audio")
  }

  suspend fun playAndSnapshot(): SearchDeviceSnapshot {
    withContext(Dispatchers.Main.immediate) { requireNotNull(playerController).playPause() }
    withTimeout(5_000) {
      while (!withContext(Dispatchers.Main.immediate) { player?.playWhenReady == true }) delay(25)
    }
    return snapshot()
  }

  suspend fun snapshot(): SearchDeviceSnapshot = withContext(Dispatchers.Main.immediate) {
    val actual = requireNotNull(player)
    SearchDeviceSnapshot(actual.currentMediaItem?.mediaId, actual.currentPosition, actual.playbackState, actual.playWhenReady)
  }

  fun note(message: String) {
    val entry = "$caseId elapsed=${SystemClock.elapsedRealtime()}: $message"
    Log.i(BOOKSHELF_SEARCH_DEVICE_TAG, entry)
    File(root, "observations.txt").appendText("$entry\n")
  }

  override fun close() {
    runBlocking {
      withContext(Dispatchers.Main.immediate) {
        controller?.release()
        player?.pause()
        session?.release()
        player?.release()
      }
    }
    val _ = runCatching {
      (catalog.javaClass.getDeclaredField("persistenceScope").apply { isAccessible = true }.get(catalog) as CoroutineScope).cancel()
    }
    val _ = runCatching {
      (service.javaClass.getDeclaredField("coverScope").apply { isAccessible = true }.get(service) as CoroutineScope).cancel()
    }
    job.cancel()
    http.dispatcher.cancelAll()
    http.connectionPool.evictAll()
  }
}

internal data class SearchDeviceSnapshot(
  val mediaId: String?,
  val positionMs: Long,
  val state: Int,
  val playWhenReady: Boolean,
)

private fun invokeSearchComposable(
  method: java.lang.reflect.Method,
  vararg arguments: Any?,
) {
  try {
    val _ = method.invoke(null, *arguments)
  } catch (error: java.lang.reflect.InvocationTargetException) {
    throw error.targetException
  }
}

private fun <T> newSearchDeviceComponent(
  type: Class<T>,
  vararg arguments: Any,
): T {
  val constructor = type.declaredConstructors.single { it.parameterCount == arguments.size }.apply { isAccessible = true }
  @Suppress("UNCHECKED_CAST")
  return constructor.newInstance(*arguments) as T
}

private fun <T> absentLocalRepository(type: Class<T>): T {
  @Suppress("UNCHECKED_CAST")
  return Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ ->
    when (method.name) {
      "get" -> null
      "toString" -> "NoLocalBooks-${type.simpleName}"
      else -> error("Unexpected local repository call in the already prepared online queue: ${method.name}")
    }
  } as T
}

private fun writeSearchWav(file: File) {
  val sampleRate = 8_000
  val samples = sampleRate * 60
  DataOutputStream(file.outputStream().buffered()).use { output ->
    fun int(value: Int) = output.writeInt(Integer.reverseBytes(value))
    fun short(value: Int) = output.writeShort(java.lang.Short.reverseBytes(value.toShort()).toInt())
    output.writeBytes("RIFF")
    int(36 + samples)
    output.writeBytes("WAVEfmt ")
    int(16)
    short(1)
    short(1)
    int(sampleRate)
    int(sampleRate)
    short(1)
    short(8)
    output.writeBytes("data")
    int(samples)
    output.write(ByteArray(samples) { 0x80.toByte() })
  }
}
