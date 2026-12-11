@file:Suppress("ktlint:standard:max-line-length")

package voice.app

import android.app.Application
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import voice.core.common.DispatcherProvider
import voice.core.common.PlaybackIoGate
import voice.core.data.BookId
import voice.core.online.ExtensionOnlineSource
import voice.core.online.MeteredNetworkChecker
import voice.core.online.OnlineAutoPrefetcher
import voice.core.online.OnlineBook
import voice.core.online.OnlineBookCacheManager
import voice.core.online.OnlineCacheJob
import voice.core.online.OnlineChapter
import voice.core.online.OnlineChapterFileCache
import voice.core.online.OnlineChapterRef
import voice.core.online.OnlineChapterStore
import voice.core.online.OnlineCoverStore
import voice.core.online.OnlinePlaybackCatalog
import voice.core.online.OnlinePreloadSettings
import voice.core.online.OnlineSearchResult
import voice.core.online.OnlineSourceClient
import voice.core.online.OnlineSourceInfo
import voice.core.online.OnlineSourceService
import voice.core.online.OnlineUri
import voice.core.online.ResolvedStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals

internal const val ONLINE_DEVICE_SOURCE = "jdr:validation-online"
internal const val ONLINE_DEVICE_TAG = "OnlineDeviceRegression"

internal fun requireOnlineValidationPackage(): Application {
  val context = InstrumentationRegistry.getInstrumentation().targetContext
  assertEquals("app.timbre.audiobook.validation", context.packageName, "Online component tests require the isolated validation application")
  return context.applicationContext as Application
}

internal class OnlineDeviceBackend : ExtensionOnlineSource {
  val audioCalls = AtomicInteger()

  @Volatile var chapterHandler: suspend (String) -> List<OnlineChapter> = { onlineDeviceChapters() }

  @Volatile var audioHandler: suspend (OnlineChapterRef) -> ResolvedStream? = { null }
  override fun handles(source: String): Boolean = source == ONLINE_DEVICE_SOURCE
  override suspend fun hasEnabledSources(): Boolean = true
  override suspend fun enabledSourceInfos(): List<OnlineSourceInfo> = listOf(OnlineSourceInfo(ONLINE_DEVICE_SOURCE))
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

internal fun onlineDeviceChapters(): List<OnlineChapter> = (1..3).map {
  OnlineChapter("c$it", "Device chapter $it", 60, it)
}

internal class OnlineDeviceFixture(
  private val caseId: String,
  private val deletionLifecycle: BookshelfDeletionDeviceLifecycle? = null,
) : AutoCloseable {
  val application = requireOnlineValidationPackage()
  val root = File(application.cacheDir, "online-device-$caseId-${UUID.randomUUID()}").apply {
    deletionLifecycle?.retainPath("online-root", canonicalPath)
    check(mkdirs())
  }
  private val storesJob = SupervisorJob().also { deletionLifecycle?.ownJob("online-stores", it) }
  private val storesScope = CoroutineScope(Dispatchers.IO + storesJob)
  private val componentJob = SupervisorJob().also { deletionLifecycle?.ownJob("online-components", it) }
  private val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
  }
  val dispatchers = DispatcherProvider(
    main = Dispatchers.IO + componentJob,
    io = Dispatchers.IO + componentJob,
    mainImmediate = Dispatchers.IO + componentJob,
  )
  val enabled = store("enabled", false, Boolean.serializer())
  val base = store("base", "", String.serializer())
  val token = store("token", "", String.serializer())
  val books = store("books", emptyList<OnlineBook>(), ListSerializer(OnlineBook.serializer()))
  val jobs = store("jobs", emptyList<OnlineCacheJob>(), ListSerializer(OnlineCacheJob.serializer()))
  val settings = store("settings", OnlinePreloadSettings.Default, OnlinePreloadSettings.serializer())
  val chapters = OnlineChapterStore(File(root, "lists"))
  val covers = OnlineCoverStore(File(root, "covers"))
  val cache: OnlineChapterFileCache = constructOnlineComponent(OnlineChapterFileCache::class.java, File(root, "audio"))
  val backend = OnlineDeviceBackend()
  val http = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build().also { client ->
    deletionLifecycle?.onStop("online-http") { client.dispatcher.cancelAll() }
    deletionLifecycle?.releaseAfterStop("online-http") { client.connectionPool.evictAll() }
  }
  val service: OnlineSourceService = constructOnlineComponent(
    OnlineSourceService::class.java,
    enabled, base, store("credential", "", String.serializer()), token, books, chapters, covers,
    http, OnlineSourceClient.create(http), dispatchers, setOf(backend),
  ).also { val _ = deletionLifecycle?.ownScope("online-covers", it, "coverScope") }
  val catalog = OnlinePlaybackCatalog(service, books, chapters).also {
    val _ = deletionLifecycle?.ownScope("online-persistence", it, "persistenceScope")
  }

  @Volatile var metered = false
  val guard = voice.core.online.OnlineChapterWriteGuard()
  val manager = OnlineBookCacheManager(
    catalog, service, chapters, cache, http, base, token, jobs,
    MeteredNetworkChecker { metered }, PlaybackIoGate(), guard, dispatchers,
  ).also { val _ = deletionLifecycle?.ownScope("online-manager", it) }
  val prefetcher: OnlineAutoPrefetcher = constructOnlineComponent(
    OnlineAutoPrefetcher::class.java,
    catalog, chapters, cache, http, base, token, MeteredNetworkChecker { metered }, PlaybackIoGate(), guard, settings,
  )
  val contributor = constructOnlineComponent(
    Class.forName("voice.core.online.OnlineShelfBackupContributor"),
    service,
    covers,
  ) as voice.core.data.backup.ShelfBackupContributor

  init {
    note("created isolated data root=$root; Android component integration, not UI end-to-end")
  }

  private fun <T> store(
    name: String,
    initial: T,
    serializer: KSerializer<T>,
  ): DataStore<T> {
    return DataStoreFactory.create(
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
      scope = storesScope,
      produceFile = { File(root, "stores/$name.json") },
    )
  }

  fun bookId(id: String = "book"): BookId = BookId(OnlineUri.buildBookUri(ONLINE_DEVICE_SOURCE, id))
  fun ref(
    chapter: String,
    id: String = "book",
  ): OnlineChapterRef = OnlineChapterRef(ONLINE_DEVICE_SOURCE, id, chapter)

  suspend fun seed(
    id: String = "book",
    current: String = "c1",
    position: Long = 0,
  ) {
    service.addToShelf(
      OnlineBook(
        ONLINE_DEVICE_SOURCE,
        id,
        "Device $id",
        chapters = onlineDeviceChapters(),
        currentChapterId = current,
        positionMs = position,
      ),
    )
  }

  fun putAudio(ref: OnlineChapterRef): File = cache.fileFor(ref).apply {
    parentFile?.mkdirs()
    writeBytes(ByteArray(128) { 0x55 })
  }

  fun note(message: String) {
    Log.i(ONLINE_DEVICE_TAG, "$caseId: $message")
    File(root, "observations.txt").appendText("$caseId: $message\n")
  }

  override fun close() {
    check(deletionLifecycle == null) { "Close this deletion fixture through its lifecycle" }
    http.dispatcher.cancelAll()
    componentJob.cancel()
    for ((component, name) in listOf(catalog to "persistenceScope", service to "coverScope", manager to "scope")) {
      val _ =
        runCatching { (component.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(component) as CoroutineScope).cancel() }
    }
    storesJob.cancel()
    http.connectionPool.evictAll()
  }
}

internal fun <T> constructOnlineComponent(
  type: Class<T>,
  vararg arguments: Any,
): T {
  val constructor = type.declaredConstructors.single { it.parameterCount == arguments.size }
  constructor.isAccessible = true
  @Suppress("UNCHECKED_CAST")
  return constructor.newInstance(*arguments) as T
}

internal suspend fun awaitOnlineDevice(
  description: String,
  timeoutMs: Long = 5_000,
  condition: () -> Boolean,
) {
  withTimeout(timeoutMs) {
    while (!condition()) delay(10)
  }
  check(condition()) { description }
}

internal suspend fun awaitOnlineDevicePosition(
  catalog: OnlinePlaybackCatalog,
  key: String,
  chapter: String,
  position: Long,
) {
  val lock = requireNotNull(catalog.javaClass.getDeclaredField("stateLock").apply { isAccessible = true }.get(catalog))
  val mapField = catalog.javaClass.getDeclaredField("persistedPositions").apply { isAccessible = true }
  awaitOnlineDevice("Position arrangement did not finish") {
    synchronized(lock) {
      val entry = (mapField.get(catalog) as Map<*, *>)[key] ?: return@synchronized false
      val chapterField = entry.javaClass.getDeclaredField("chapterId").apply { isAccessible = true }
      val positionField = entry.javaClass.getDeclaredField("positionMs").apply { isAccessible = true }
      chapterField.get(entry) == chapter && positionField.getLong(entry) == position
    }
  }
}

internal data class OnlineDeviceRequest(
  val path: String,
  val headers: Map<String, String>,
)
internal data class OnlineDeviceResponse(
  val body: ByteArray = "audio".toByteArray(),
  val beforeHeaders: CountDownLatch? = null,
  val afterFirstByte: CountDownLatch? = null,
  val firstByteSent: CountDownLatch? = null,
)

/** Bounded, loopback-only HTTP fixture; every accepted socket belongs to this test. */
internal class OnlineDeviceHttpServer(private val respond: (OnlineDeviceRequest) -> OnlineDeviceResponse) : AutoCloseable {
  private val listener = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
  private val executor = Executors.newCachedThreadPool()
  private val sockets = ConcurrentHashMap.newKeySet<Socket>()
  val requests = LinkedBlockingQueue<OnlineDeviceRequest>()

  @Volatile private var closed = false

  init {
    executor.execute {
      while (!closed) {
        val socket = runCatching { listener.accept() }.getOrNull() ?: break
        sockets.add(socket)
        executor.execute client@{
          try {
            socket.soTimeout = 5_000
            val reader = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
            val first = reader.readLine() ?: return@client
            val headers = linkedMapOf<String, String>()
            while (true) {
              val line = reader.readLine() ?: break
              if (line.isEmpty()) break
              val colon = line.indexOf(':')
              if (colon > 0) headers[line.substring(0, colon).lowercase()] = line.substring(colon + 1).trim()
            }
            val request = OnlineDeviceRequest(first.split(' ').getOrElse(1) { "/" }, headers)
            requests.offer(request)
            val response = respond(request)
            val _ = response.beforeHeaders?.await(20, TimeUnit.SECONDS)
            val output = socket.getOutputStream()
            output.write(
              "HTTP/1.1 200 OK\r\nContent-Length: ${response.body.size}\r\nContent-Type: application/octet-stream\r\nConnection: close\r\n\r\n".toByteArray(
                Charsets.US_ASCII,
              ),
            )
            if (response.afterFirstByte != null && response.body.isNotEmpty()) {
              output.write(response.body, 0, 1)
              output.flush()
              response.firstByteSent?.countDown()
              val _ = response.afterFirstByte.await(20, TimeUnit.SECONDS)
              output.write(response.body, 1, response.body.size - 1)
            } else {
              output.write(response.body)
            }
            output.flush()
          } catch (_: Exception) {
            // A cancellation is observed here as a socket close; tests assert the client outcome.
          } finally {
            sockets.remove(socket)
            val _ = runCatching { socket.close() }
          }
        }
      }
    }
  }

  fun url(path: String = "/audio"): String = "http://127.0.0.1:${listener.localPort}$path"

  override fun close() {
    closed = true
    listener.close()
    sockets.forEach { val _ = runCatching { it.close() } }
    executor.shutdownNow()
  }
}
