package voice.app

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.common.PlaybackIoGate
import voice.core.data.Book
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.MarkData
import voice.core.data.repo.BookContentRepoImpl
import voice.core.data.repo.BookRepositoryImpl
import voice.core.data.repo.ChapterRepoImpl
import voice.core.data.repo.internals.AppDb
import voice.core.scanner.CoverSaver
import voice.core.webdav.KeystoreWebDavSecrets
import voice.core.webdav.MemoryDataStore
import voice.core.webdav.WebDavClient
import voice.core.webdav.WebDavCredentialResolver
import voice.core.webdav.WebDavDataSourceFactory
import voice.core.webdav.WebDavServer
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.net.InetAddress
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn

@RunWith(AndroidJUnit4::class)
class ScannerCoverRetryRegressionDeviceTest {
  @Test
  fun SCN12_transientEmbeddedFailureRetriesSameBookWithoutMetadataChange() {
    runBlocking(Dispatchers.IO) {
      runCase("retry", "mka_with_cover.mka", 12_934, COVER_SHA) { env ->
        val expected = env.localCover()
        assertTrue(expected.isNotEmpty())
        val initial = env.seed(env.startRemote(failFirst = true))
        env.scan(initial)
        assertEquals(1, env.requests.size)
        assertEquals(503, env.requests.single().code)
        val failed = env.current()
        env.assertMetadata(initial, failed)
        assertNull(failed.content.cover)
        assertTrue(env.noArtMarkers().isEmpty())
        assertFalse(env.saver.hasGeneratedCover(env.id))
        env.record("first-failure", "received503=true; cover=null; noArtMarkers=0; chapters=${failed.chapters}")
        val beforeRetry = env.requests.size
        env.scan(failed)
        assertTrue("the same chapter URI must be fetched again", env.requests.size > beforeRetry)
        assertTrue(env.requests.drop(beforeRetry).all { it.code == 200 || it.code == 206 })
        val recovered = env.current()
        env.assertMetadata(initial, recovered)
        val cover = requireNotNull(recovered.content.cover)
        val actual = env.image(cover)
        assertArrayEquals("real embedded image bytes replace the missing cover", expected, actual)
        assertFalse(env.saver.hasGeneratedCover(env.id))
        assertFalse(env.saver.hasUserChosenCover(env.id))
        assertTrue(env.noArtMarkers().isEmpty())
        env.assertWire()
        env.record("recovered", "cover=${cover.path}; bytes=${actual.size}; sha256=${sha(actual)}; chapterMetadataUnchanged=true")
      }
    }
  }

  @Test
  fun SCN12_healthyNoEmbeddedArtIsCachedWithoutFetchingAgain() {
    runBlocking(Dispatchers.IO) {
      runCase("healthy-no-art", "mka_simple_chapters.mka", 74_600, NO_ART_SHA) { env ->
        env.healthyNoArt()
        val initial = env.seed(env.startRemote(failFirst = false))
        env.scan(initial)
        assertTrue("healthy first scan must read the real media", env.requests.isNotEmpty())
        val first = env.current()
        env.assertMetadata(initial, first)
        val generated = env.image(requireNotNull(first.content.cover))
        assertTrue(env.saver.hasGeneratedCover(env.id))
        assertFalse(env.saver.hasUserChosenCover(env.id))
        val markers = env.noArtMarkers()
        assertEquals("one book owns one definitive no-art marker", 1, markers.size)
        val firstRequestCount = env.requests.size
        env.record(
          "healthy-no-art",
          "requests=$firstRequestCount; marker=$markers; generatedBytes=${generated.size}; generatedSha=${sha(generated)}",
        )
        env.scan(first)
        assertEquals("cached healthy no-art must avoid another embedded read", firstRequestCount, env.requests.size)
        val second = env.current()
        env.assertMetadata(initial, second)
        assertEquals(first.content, second.content)
        assertArrayEquals(generated, env.image(requireNotNull(second.content.cover)))
        assertTrue(env.saver.hasGeneratedCover(env.id))
        assertEquals(markers, env.noArtMarkers())
        env.assertWire()
        env.record("cached-no-art", "requestsUnchanged=$firstRequestCount; markerUnchanged=true; generatedCoverUnchanged=true")
      }
    }
  }

  @Test
  fun remoteBooksNeverRequestArtworkOrReplaceUserChosenCovers(): Unit = runBlocking(Dispatchers.IO) {
    runCase("remote-no-scan", "mka_with_cover.mka", 12_934, COVER_SHA) { env ->
      val initial = env.seed(env.startRemote(failFirst = false), remoteBook = true)
      env.scan(initial)
      assertTrue("remote cover scans must not issue requests", env.requests.isEmpty())
      assertNull(env.current().content.cover)
      assertTrue(env.noArtMarkers().isEmpty())

      val bytes = env.localCover()
      val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
      try {
        env.saver.save(env.id, bitmap, fromUser = true)
      } finally {
        bitmap.recycle()
      }
      val chosen = env.current()
      val cover = requireNotNull(chosen.content.cover)
      val chosenBytes = env.image(cover)
      env.scan(chosen)
      env.scan(env.current())

      assertTrue("repeated scans must not fetch remote artwork", env.requests.isEmpty())
      assertEquals(chosen, env.current())
      assertArrayEquals(chosenBytes, env.image(cover))
      assertTrue(env.saver.hasUserChosenCover(env.id))
      assertTrue(env.noArtMarkers().isEmpty())
      env.record("remote-skipped", "requests=0; userChosenCoverPreserved=true; noArtMarkers=0")
    }
  }

  private suspend fun runCase(
    name: String,
    asset: String,
    length: Int,
    hash: String,
    body: suspend (Case) -> Unit,
  ) {
    val env = Case(name)
    var failure: Throwable? = null
    try {
      env.prepare(asset, length, hash)
      body(env)
    } catch (error: Throwable) {
      failure = error
    }
    env.finish(failure)
  }

  private class Case(private val caseName: String) {
    private val application: Application = ApplicationProvider.getApplicationContext()
    private val uuid = UUID.randomUUID().toString()
    private val label = InstrumentationRegistry.getArguments().getString("setRunLabel").orEmpty()
    private val root: File
    private val files: File
    private val context: Context
    private val jobs = linkedMapOf<String, Job>()
    private val unknown = linkedSetOf<String>()
    private var db: AppDb? = null
    private var server: MockWebServer? = null
    private var http: OkHttpClient? = null
    private lateinit var scanScope: CoroutineScope
    private lateinit var books: BookRepositoryImpl
    private lateinit var chapters: ChapterRepoImpl
    private lateinit var contents: BookContentRepoImpl
    lateinit var saver: CoverSaver
      private set
    private lateinit var scanner: Any
    private lateinit var matroska: Any
    private lateinit var factory: WebDavDataSourceFactory
    private lateinit var sample: File
    private lateinit var payload: ByteArray
    private var localReaders = 0
    private var scanNumber = 0
    private val failNext = AtomicBoolean(false)
    val requests = CopyOnWriteArrayList<Wire>()
    var id: BookId
      private set
    private val stores = MemoryDataStore<List<WebDavServer>>(emptyList())
    private val client = WebDavClient()
    private val secrets = KeystoreWebDavSecrets()
    private lateinit var resolver: WebDavCredentialResolver
    private val user = "synthetic-scn12-user"
    private val password = "synthetic-scn12-password"
    private val authorization = client.basicAuth(user, password)

    init {
      check(application.packageName == "app.timbre.audiobook.validation")
      require(label.matches(Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,95}"))) { "setRunLabel is required" }
      val base = application.filesDir.canonicalFile
      val evidence = File(base, "validation-evidence").canonicalFile
      check(evidence.parentFile == base)
      val parent = File(evidence, "scanner-cover-retry").canonicalFile
      check(parent.parentFile == evidence && (parent.isDirectory || parent.mkdirs()))
      root = File(parent, uuid).canonicalFile
      check(root.parentFile == parent && root.mkdir())
      files = File(root, "component-files").canonicalFile
      check(files.parentFile == root && files.mkdir())
      context = object : ContextWrapper(application) {
        override fun getFilesDir(): File = files
      }
      val localBook = File(root, "local-book").canonicalFile
      check(localBook.parentFile == root && localBook.mkdir())
      id = BookId(Uri.fromFile(localBook).toString())
      record(
        "begin",
        "root=${root.path}; filesDir=${base.path}; componentFiles=${files.path}; bookId=${id.value}; scope=mixed-local-book-loopback-chapter-component",
      )
    }

    fun record(
      event: String,
      detail: String,
    ) {
      val row = JSONObject().put("setRunLabel", label).put("uuid", uuid).put("case", caseName)
        .put("package", application.packageName).put("epochMillis", System.currentTimeMillis())
        .put("elapsedMillis", SystemClock.elapsedRealtime()).put("event", event).put("detail", detail).toString()
      synchronized(this) { File(root, "events.jsonl").appendText("$row\n") }
      val _ = Log.i("ScannerCoverRetry", row)
    }

    fun prepare(
      asset: String,
      length: Int,
      hash: String,
    ) {
      payload = InstrumentationRegistry.getInstrumentation().context.assets.open("scanner-matroska/$asset").use { it.readBytes() }
      assertEquals(length, payload.size)
      assertEquals(hash, sha(payload))
      sample = File(root, "sample.mka")
      check(sample.createNewFile())
      sample.writeBytes(payload)
      val roomJob = ownJob("room-context")
      val dbFile = File(root, "fixture.db").canonicalFile
      assertOwned(dbFile)
      val opened = constructOwner("room-build") {
        Room.databaseBuilder(context, AppDb::class.java, dbFile.path).setQueryCoroutineContext(roomJob + Dispatchers.IO).build()
      }
      db = opened
      chapters = ChapterRepoImpl(opened.chapterDao())
      contents = BookContentRepoImpl(opened.bookContentDao())
      books = BookRepositoryImpl(chapters, contents)
      resolver =
        constructOwner("resolver-build") { WebDavCredentialResolver(stores, secrets, CoroutineScope(ownJob("resolver") + Dispatchers.IO)) }
      factory = constructOwner("data-source-factory") {
        construct(WebDavDataSourceFactory::class.java, resolver, client, application) as WebDavDataSourceFactory
      }
      saver = construct(CoverSaver::class.java, books, context) as CoverSaver
      matroska = component("matroska.MatroskaCoverExtractor", context, factory)
      val extractor = component("CoverExtractor", context, matroska, factory)
      val generator = component("CoverGenerator")
      scanner = component("CoverScanner", context, saver, extractor, generator, PlaybackIoGate(), Semaphore(4))
      scanScope = CoroutineScope(ownJob("scan-owner") + Dispatchers.IO)
      record("prepared", "asset=$asset; bytes=${payload.size}; sha256=${sha(payload)}; db=${dbFile.path}; noSharedCache=true")
    }

    fun localCover(): ByteArray {
      val output = File(root, "expected-cover.img")
      check(!output.exists())
      constructOwner("local-cover-owner") { assertEquals(true, call(matroska, "extract", Uri.fromFile(sample), output)) }
      return image(output).also { record("local-healthy", "embeddedBytes=${it.size}; sha256=${sha(it)}; decoded=true") }
    }

    fun healthyNoArt() {
      val metadataFactory = component("matroska.MatroskaMetaDataExtractor\$Factory", context, factory)
      val reader = constructOwner("local-metadata-open") { requireNotNull(call(metadataFactory, "create", Uri.fromFile(sample))) }
      localReaders++
      try {
        val info = requireNotNull(call(reader, "readMediaInfo"))
        assertEquals("Your Album Name", call(info, "getAlbum"))
        assertEquals("Your Artist Name", call(info, "getArtist"))
        assertEquals("Your Album Title", call(info, "getTitle"))
        assertEquals(
          listOf(MarkData(0, "Intro"), MarkData(150_000, "Baby prepares to rock"), MarkData(162_300, "Baby rocks the house")),
          call(info, "getChapters"),
        )
        record("local-healthy-metadata", info.toString())
      } finally {
        try {
          (reader as AutoCloseable).close()
          localReaders--
        } catch (
          error: Throwable,
        ) {
          val _ = unknown.add("local-reader-close")
          throw error
        }
      }
      val noImage = File(root, "expected-no-cover.img")
      constructOwner("local-no-art-owner") { assertEquals(false, call(matroska, "extract", Uri.fromFile(sample), noImage)) }
      assertTrue(!noImage.exists() || noImage.length() == 0L)
      record("local-healthy-no-art", "validChapterMetadata=true; extractReturnedFalse=true")
    }

    suspend fun startRemote(failFirst: Boolean): Uri {
      check(server == null && requests.isEmpty())
      val loopback = constructOwner("server-build") { MockWebServer() }
      server = loopback
      failNext.set(failFirst)
      loopback.dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          val reply = respond(request)
          val wire =
            Wire(
              request.method,
              request.url.encodedPath,
              request.headers.values("Authorization"),
              request.headers.values("Range"),
              reply.code,
              reply.headers["Content-Range"],
            )
          val _ = requests.add(wire)
          record("request", wire.toString())
          return reply
        }
      }
      constructOwner("server-start") { loopback.start(InetAddress.getByName("127.0.0.1"), 0) }
      val base = loopback.url("/").newBuilder().host("127.0.0.1").build().toString().trimEnd('/')
      val encrypted = secrets.encrypt(password)
      assertEquals(password, secrets.decrypt(encrypted))
      val config = WebDavServer("scn12-$uuid", "SCN12 synthetic", base, user, encrypted)
      http = constructOwner("owned-http") { client.clientFor(config, password) }
      val _ = stores.updateData { listOf(config) }
      resolver.invalidate()
      val uri = Uri.parse("$base/chapter.mka")
      assertEquals(config, requireNotNull(resolver.byUri(uri)).server)
      record("remote-start", "uri=$uri; failFirst=$failFirst; contentBytes=${payload.size}; lastModified=Sat, 01 Jan 2000 00:00:00 GMT")
      return uri
    }

    suspend fun seed(
      uri: Uri,
      remoteBook: Boolean = false,
    ): Book {
      if (remoteBook) id = BookId(uri.toString())
      val chapter =
        Chapter(ChapterId(uri.toString()), "Chapter", 1_000, Instant.parse("2000-01-01T00:00:00Z"), payload.size.toLong(), emptyList())
      chapters.put(chapter)
      contents.put(
        BookContent(
          id, 1F, false, true, Instant.EPOCH, null, "SCN12 fixture", Instant.EPOCH,
          listOf(
            chapter.id,
          ),
          chapter.id, 0, null, 0F, null, null, null, null,
        ),
      )
      val opened = requireNotNull(db)
      assertEquals(File(root, "fixture.db").canonicalFile, File(checkNotNull(opened.openHelper.writableDatabase.path)).canonicalFile)
      constructOwner("room-scope-parent-check") {
        val getter = opened.javaClass.methods.single {
          it.name.substringBefore('$') == "getCoroutineScope" && it.parameterCount == 0
        }.apply {
          isAccessible =
            true
        }
        val roomScope = requireNotNull(getter.invoke(opened)) as CoroutineScope
        val actualJob = requireNotNull(roomScope.coroutineContext[Job])
        jobs["room-internal"] = actualJob
        val roomJob = requireNotNull(jobs["room-context"])
        check(actualJob === roomJob || roomJob.children.any { it === actualJob })
      }
      return current().also {
        record("seed", "id=${it.id}; chapters=${it.chapters}; daoCover=${opened.bookContentDao().all().single().cover}")
      }
    }

    suspend fun current(): Book = requireNotNull(books.get(id))

    suspend fun scan(book: Book) {
      scanNumber++
      val work = scanScope.async { val _ = invokeSuspend(scanner, "scan", listOf(book)) }
      jobs["scan-$scanNumber"] = work
      withTimeout(30_000) { work.await() }
      check(work.isCompleted && !work.isCancelled)
      record("scan-returned", "number=$scanNumber; requests=${requests.size}; noArt=${noArtMarkers()}")
    }

    suspend fun assertMetadata(
      before: Book,
      after: Book,
    ) {
      assertEquals(before.id, after.id)
      assertEquals(before.chapters, after.chapters)
      assertEquals(before.content.copy(cover = after.content.cover), after.content)
      val opened = requireNotNull(db)
      assertEquals(after.content, opened.bookContentDao().all().single())
      assertEquals(before.chapters.single(), opened.chapterDao().chapter(before.chapters.single().id))
    }

    fun image(file: File): ByteArray {
      assertOwned(file)
      assertTrue(file.isFile && file.length() > 0)
      val bytes = file.readBytes()
      val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
      try {
        assertTrue(bitmap.width > 0 && bitmap.height > 0)
      } finally {
        bitmap.recycle()
      }
      return bytes
    }

    fun noArtMarkers(): Map<String, String> {
      val folder = File(files, "bookCoversNoArt")
      assertOwned(folder)
      if (!folder.exists()) return emptyMap()
      assertTrue(folder.isDirectory)
      return folder.listFiles().orEmpty().associate { file ->
        assertOwned(file)
        assertTrue(file.isFile)
        file.name to "${file.length()}:${sha(file.readBytes())}"
      }.toSortedMap()
    }

    fun assertOwned(file: File) {
      check(file.canonicalPath.startsWith(root.canonicalPath + File.separator)) { "Not owned by this UUID: $file" }
    }

    fun assertWire() {
      assertTrue(requests.isNotEmpty())
      requests.forEach { wire ->
        assertEquals("GET", wire.method)
        assertEquals("/chapter.mka", wire.path)
        assertEquals(listOf(authorization), wire.authorization)
        assertTrue(wire.ranges.size <= 1)
        if (wire.code == 503) {
          assertTrue(wire.ranges.isEmpty())
        } else if (wire.ranges.isEmpty()) {
          assertEquals(200, wire.code)
          assertNull(wire.contentRange)
        } else {
          val match = requireNotNull(RANGE.matchEntire(wire.ranges.single()))
          val start = match.groupValues[1].toLong()
          val end =
            match.groupValues[2].takeIf { it.isNotEmpty() }?.toLong()?.coerceAtMost(payload.lastIndex.toLong())
              ?: payload.lastIndex.toLong()
          assertTrue(start in 0..end && end < payload.size)
          assertEquals(206, wire.code)
          assertEquals("bytes $start-$end/${payload.size}", wire.contentRange)
        }
      }
    }

    private fun respond(request: RecordedRequest): MockResponse {
      if (request.headers.values("Authorization") != listOf(authorization)) return MockResponse.Builder().code(401).build()
      if (request.method != "GET" || request.url.encodedPath != "/chapter.mka") return MockResponse.Builder().code(404).build()
      if (failNext.compareAndSet(
          true,
          false,
        )
      ) {
        return MockResponse.Builder().code(
          503,
        ).addHeader("Last-Modified", "Sat, 01 Jan 2000 00:00:00 GMT").body("synthetic transient embedded I/O failure").build()
      }
      val ranges = request.headers.values("Range")
      if (ranges.isEmpty()) return media(200, 0, payload.lastIndex, null)
      val match = if (ranges.size == 1) RANGE.matchEntire(ranges.single()) else null
      val start = match?.groupValues?.get(1)?.toLongOrNull()
      val requestedEnd = match?.groupValues?.get(2)?.takeIf { it.isNotEmpty() }
      val end = if (requestedEnd == null) payload.lastIndex.toLong() else requestedEnd.toLongOrNull()
      if (match == null || start == null || end == null || start >= payload.size ||
        start > end
      ) {
        return MockResponse.Builder().code(416).addHeader("Content-Range", "bytes */${payload.size}").build()
      }
      val last = minOf(end, payload.lastIndex.toLong()).toInt()
      return media(206, start.toInt(), last, "bytes $start-$last/${payload.size}")
    }

    private fun media(
      code: Int,
      start: Int,
      end: Int,
      range: String?,
    ): MockResponse {
      val reply = MockResponse.Builder().code(code).addHeader("Accept-Ranges", "bytes")
        .addHeader("Last-Modified", "Sat, 01 Jan 2000 00:00:00 GMT").addHeader("Content-Type", "audio/x-matroska")
        .body(Buffer().write(payload, start, end - start + 1))
      if (range != null) {
        val _ = reply.addHeader("Content-Range", range)
      }
      return reply.build()
    }

    private fun ownJob(name: String): Job = SupervisorJob().also {
      check(name !in jobs)
      jobs[name] = it
    }
    private fun <T> constructOwner(
      name: String,
      block: () -> T,
    ): T = try {
      block()
    } catch (error: Throwable) {
      val _ = unknown.add(name)
      throw error
    }

    suspend fun finish(bodyFailure: Throwable?): Unit = withContext(NonCancellable) {
      var failure = bodyFailure
      fun remember(error: Throwable) {
        val first = failure
        if (first ==
          null
        ) {
          failure = error
        } else if (first !== error) {
          first.addSuppressed(error)
        }
      }
      var stopped = true
      jobs.values.forEach { job ->
        try {
          job.cancel()
        } catch (error: Throwable) {
          stopped = false
          remember(error)
        }
      }
      try {
        withTimeout(10_000) { jobs.values.forEach { it.join() } }
        check(jobs.values.all { it.isCompleted })
        check(unknown.isEmpty()) { "Unknown owners=$unknown" }
        check(localReaders == 0)
        http?.let { check(it.dispatcher.runningCallsCount() == 0 && it.dispatcher.queuedCallsCount() == 0) }
      } catch (error: Throwable) {
        stopped = false
        remember(error)
      }
      var state = "RETAINED_UNSAFE"
      if (stopped) {
        state = "RELEASE_FAILED"
        try {
          http?.let { owned ->
            owned.dispatcher.cancelAll()
            owned.connectionPool.evictAll()
            owned.dispatcher.executorService.shutdown()
            check(owned.dispatcher.executorService.awaitTermination(3, TimeUnit.SECONDS))
          }
          db?.let {
            it.close()
            check(!it.isOpen)
          }
          server?.close()
          state = "RELEASED"
        } catch (error: Throwable) {
          remember(error)
        }
      }
      try {
        record(
          "closing",
          "result=${if (failure == null) "ASSERTIONS_SATISFIED" else "FAILED"}; lifecycle=$state; jobs=${jobs.mapValues { (_, job) ->
            "cancelled=${job.isCancelled},completed=${job.isCompleted}"
          }}; unknown=$unknown; localReaders=$localReaders; requests=${requests.size}; error=${failure?.stackTraceToString()}; evidenceRetained=true",
        )
      } catch (
        error: Throwable,
      ) {
        remember(error)
      }
      failure?.let { throw it }
    }
  }

  private data class Wire(
    val method: String,
    val path: String,
    val authorization: List<String>,
    val ranges: List<String>,
    val code: Int,
    val contentRange: String?,
  )

  companion object {
    private const val COVER_SHA = "fb892d1eb292a2e179c7d62e3d5ef8ce56b56937a8f89a30e2d5f525fff52fc0"
    private const val NO_ART_SHA = "20d393da62b08fac2dafadd411e0a8c90f1487d05cb44a5a5b815b1b10c3d17d"
    private val RANGE = Regex("bytes=(\\d+)-(\\d*)")
    private fun sha(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun component(
      name: String,
      vararg args: Any,
    ): Any = construct(Class.forName("voice.core.scanner.$name"), *args)
    private fun construct(
      type: Class<*>,
      vararg args: Any,
    ): Any = unwrap {
      type.declaredConstructors.single { ctor ->
        !ctor.isSynthetic && ctor.parameterCount == args.size &&
          ctor.parameterTypes.zip(args).all { (parameter, value) -> parameter.isInstance(value) }
      }.apply { isAccessible = true }.newInstance(*args)
    }
    private fun call(
      target: Any,
      name: String,
      vararg args: Any,
    ): Any? = unwrap {
      target.javaClass.declaredMethods.single { !it.isSynthetic && it.name == name && it.parameterCount == args.size }.apply {
        isAccessible =
          true
      }.invoke(target, *args)
    }
    private suspend fun invokeSuspend(
      target: Any,
      name: String,
      vararg args: Any,
    ): Any? = suspendCoroutineUninterceptedOrReturn { continuation ->
      unwrap {
        target.javaClass.declaredMethods.single { !it.isSynthetic && it.name == name && it.parameterCount == args.size + 1 }.apply {
          isAccessible =
            true
        }.invoke(target, *args, continuation)
      }
    }
    private fun <T> unwrap(block: () -> T): T = try {
      block()
    } catch (error: InvocationTargetException) {
      throw requireNotNull(error.cause)
    }
  }
}
