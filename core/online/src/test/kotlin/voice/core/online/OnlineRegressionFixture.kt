package voice.core.online

import androidx.datastore.core.DataStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import voice.core.common.DispatcherProvider
import voice.core.common.PlaybackIoGate
import voice.core.data.BookId
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlin.io.path.createTempDirectory

internal class OnlineRegressionStore<T>(initial: T) : DataStore<T> {
  private val mutex = Mutex()
  private val state = MutableStateFlow(initial)
  val value: T get() = state.value
  override val data: Flow<T> = state

  override suspend fun updateData(transform: suspend (T) -> T): T = mutex.withLock {
    transform(state.value).also { state.value = it }
  }
}

internal class OnlineRegressionBackend : ExtensionOnlineSource {
  val audioCalls = AtomicInteger()
  var chapterHandler: suspend (String) -> List<OnlineChapter> = { regressionChapters() }
  var audioHandler: suspend (OnlineChapterRef) -> ResolvedStream? = { null }
  var groups: List<OnlineRecommendGroup> = emptyList()

  override fun handles(source: String): Boolean = source == REGRESSION_SOURCE
  override suspend fun hasEnabledSources(): Boolean = true
  override suspend fun enabledSourceInfos(): List<OnlineSourceInfo> = listOf(OnlineSourceInfo(REGRESSION_SOURCE))
  override suspend fun recommendGroups(): List<OnlineRecommendGroup> = groups
  override suspend fun search(
    source: String,
    keyword: String,
  ): List<OnlineSearchResult> = emptyList()
  override suspend fun chapters(
    source: String,
    bookId: String,
  ): List<OnlineChapter> = chapterHandler(bookId)

  override suspend fun resolveDirectUrl(
    source: String,
    bookId: String,
    chapterId: String,
    order: Int?,
  ): ResolvedStream? {
    audioCalls.incrementAndGet()
    return audioHandler(OnlineChapterRef(source, bookId, chapterId))
  }
}

internal const val REGRESSION_SOURCE = "jdr:validation-online"

internal fun regressionChapters(): List<OnlineChapter> = (1..3).map {
  OnlineChapter(id = "c$it", title = "Chapter $it", durationSeconds = 60, order = it)
}

internal class OnlineRegressionFixture(ioContext: CoroutineContext = Dispatchers.IO) : AutoCloseable {
  private val fixtureJob: Job = SupervisorJob()
  val root: File = createTempDirectory("online-regression-").toFile()
  val enabled = OnlineRegressionStore(false)
  val base = OnlineRegressionStore("")
  val token = OnlineRegressionStore("")
  val books = OnlineRegressionStore<List<OnlineBook>>(emptyList())
  val jobs = OnlineRegressionStore<List<OnlineCacheJob>>(emptyList())
  val sourceOrder = OnlineRegressionStore<List<String>>(emptyList())
  val groupOrder = OnlineRegressionStore<List<String>>(emptyList())
  val settings = OnlineRegressionStore(OnlinePreloadSettings.Default)
  val chapterStore = OnlineChapterStore(File(root, "lists"))
  val coverStore = OnlineCoverStore(File(root, "covers"))
  val fileCache = OnlineChapterFileCache(File(root, "audio"))
  val backend = OnlineRegressionBackend()
  val http = OkHttpClient()
  val dispatchers = DispatcherProvider(
    main = ioContext + fixtureJob,
    io = ioContext + fixtureJob,
    mainImmediate = ioContext + fixtureJob,
  )
  val service = OnlineSourceService(
    enabled, base, OnlineRegressionStore(""), token, books, chapterStore, coverStore,
    http, OnlineSourceClient.create(http), dispatchers, setOf(backend), sourceOrder, groupOrder,
  )
  val catalog = OnlinePlaybackCatalog(service, books, chapterStore)
  val guard = OnlineChapterWriteGuard()

  @Volatile var metered: Boolean = false
  val manager = OnlineBookCacheManager(
    catalog, service, chapterStore, fileCache, http, base, token, jobs,
    MeteredNetworkChecker { metered }, PlaybackIoGate(), guard, dispatchers,
  )
  val prefetcher = OnlineAutoPrefetcher(
    catalog, chapterStore, fileCache, http, base, token,
    MeteredNetworkChecker { metered }, PlaybackIoGate(), guard, settings,
  )
  val contributor = OnlineShelfBackupContributor(service, coverStore)

  fun bookId(id: String = "book"): BookId = BookId(OnlineUri.buildBookUri(REGRESSION_SOURCE, id))
  fun ref(
    chapter: String,
    id: String = "book",
  ): OnlineChapterRef = OnlineChapterRef(REGRESSION_SOURCE, id, chapter)

  suspend fun seed(
    id: String = "book",
    current: String = "c1",
    position: Long = 0L,
  ) {
    service.addToShelf(
      OnlineBook(
        source = REGRESSION_SOURCE,
        bookId = id,
        title = "Regression $id",
        chapters = regressionChapters(),
        currentChapterId = current,
        positionMs = position,
      ),
    )
  }

  fun putAudio(ref: OnlineChapterRef): File = fileCache.fileFor(ref).apply {
    parentFile?.mkdirs()
    writeBytes(ByteArray(128) { 0x55 })
  }

  override fun close() {
    for (book in books.value) manager.cancel(BookId(OnlineUri.buildBookUri(book.source, book.bookId)))
    fixtureJob.cancel()
    http.dispatcher.cancelAll()
    http.connectionPool.evictAll()
  }
}

internal suspend fun awaitOnlineRegression(
  description: String,
  condition: () -> Boolean,
) {
  withContext(Dispatchers.IO) {
    withTimeout(5_000L) {
      while (!condition()) delay(5)
    }
  }
  check(condition()) { description }
}

/** Only an arrangement barrier: business assertions use the public shelf/content/backup. */
internal suspend fun awaitOnlinePositionCommit(
  catalog: OnlinePlaybackCatalog,
  key: String,
  chapter: String,
  position: Long,
) {
  val lock = requireNotNull(catalog.javaClass.getDeclaredField("stateLock").apply { isAccessible = true }.get(catalog))
  val field = catalog.javaClass.getDeclaredField("persistedPositions").apply { isAccessible = true }
  awaitOnlineRegression("position persistence did not finish") {
    synchronized(lock) {
      val entry = (field.get(catalog) as Map<*, *>)[key] ?: return@synchronized false
      val chapterField = entry.javaClass.getDeclaredField("chapterId").apply { isAccessible = true }
      val positionField = entry.javaClass.getDeclaredField("positionMs").apply { isAccessible = true }
      chapterField.get(entry) == chapter && positionField.getLong(entry) == position
    }
  }
}
