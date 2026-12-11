package voice.app

import android.app.Application
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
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
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.data.MarkData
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
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class ScannerMatroskaRegressionDeviceTest {
  @Test
  fun SCN11_authenticatedRemoteMatroskaRetainsLocalChaptersAndTags() {
    runBlocking(Dispatchers.IO) {
      runCase("chapters-tags", "mka_simple_chapters.mka", 74_600, CHAPTERS_SHA256) { fixture ->
        val factory = fixture.localFactory()
        val expected = fixture.mediaInfo(factory, Uri.fromFile(fixture.sample))
        assertEquals("Your Album Name", call(expected, "getAlbum"))
        assertEquals("Your Artist Name", call(expected, "getArtist"))
        assertEquals("Your Album Title", call(expected, "getTitle"))
        val chapters = (call(expected, "getChapters") as List<*>).map { it as MarkData }
        assertEquals(
          listOf(MarkData(0, "Intro"), MarkData(150_000, "Baby prepares to rock"), MarkData(162_300, "Baby rocks the house")),
          chapters,
        )
        assertTrue(chapters.isNotEmpty() && chapters.all { it.startMs >= 0 && it.name.isNotBlank() })
        fixture.record("local-healthy", "mediaInfo=$expected; chapters=${chapters.size}")

        val remoteUri = fixture.startRemote()
        fixture.verifyAuthenticatedSeek(factory, remoteUri)
        val before = fixture.requestCount()
        val actual = fixture.mediaInfo(factory, remoteUri)
        assertEquals("complete production MatroskaMediaInfo equality", expected, actual)
        fixture.assertRequests(before)
        fixture.record("remote-result", "mediaInfo=$actual; fullMediaInfoEqual=true")
      }
    }
  }

  @Test
  fun SCN11_authenticatedRemoteMatroskaRetainsLocalEmbeddedCover() {
    runBlocking(Dispatchers.IO) {
      runCase("embedded-cover", "mka_with_cover.mka", 12_934, COVER_SHA256) { fixture ->
        val factory = fixture.localFactory()
        val extractor = construct("MatroskaCoverExtractor", fixture.application, factory)
        val expected = fixture.cover(extractor, Uri.fromFile(fixture.sample), "local-cover.img")
        fixture.record("local-healthy", "coverBytes=${expected.size}; sha256=${sha256(expected)}; decoded=true")

        val remoteUri = fixture.startRemote()
        fixture.verifyAuthenticatedSeek(factory, remoteUri)
        val before = fixture.requestCount()
        val actual = fixture.cover(extractor, remoteUri, "remote-cover.img")
        assertArrayEquals("complete nonempty embedded cover bytes", expected, actual)
        fixture.assertRequests(before)
        fixture.record("remote-result", "coverBytes=${actual.size}; sha256=${sha256(actual)}; byteEqual=true; decoded=true")
      }
    }
  }

  private suspend fun runCase(
    name: String,
    assetName: String,
    size: Int,
    hash: String,
    body: suspend (Case) -> Unit,
  ) {
    // The constructor allocates only its unique evidence directory, never a scope or HTTP owner.
    val fixture = Case(name)
    var failure: Throwable? = null
    try {
      fixture.copyAsset(assetName, size, hash)
      body(fixture)
    } catch (error: Throwable) {
      failure = error
    }
    fixture.finish(failure)
  }

  private class Case(private val caseName: String) {
    val application: Application = ApplicationProvider.getApplicationContext()
    private val runId = UUID.randomUUID().toString()
    private val runLabel = InstrumentationRegistry.getArguments().getString("setRunLabel").orEmpty()
    private val directory: File
    lateinit var sample: File
      private set
    private lateinit var bytes: ByteArray
    private val jobs = linkedMapOf<String, Job>()
    private val unknownOwners = linkedSetOf<String>()
    private var openReaders = 0
    private val requests = CopyOnWriteArrayList<Wire>()
    private var server: MockWebServer? = null
    private var ownedHttp: OkHttpClient? = null
    private var serverConfig: WebDavServer? = null
    private val servers = MemoryDataStore<List<WebDavServer>>(emptyList())
    private val secrets = KeystoreWebDavSecrets()
    private val client = WebDavClient()
    private lateinit var resolver: WebDavCredentialResolver
    private val username = "synthetic-scn11-user"
    private val password = "synthetic-scn11-password"
    private val authorization = client.basicAuth(username, password)

    init {
      check(application.packageName == "app.timbre.audiobook.validation")
      require(runLabel.matches(Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,95}"))) { "setRunLabel is required" }
      val files = application.filesDir.canonicalFile
      val evidence = File(files, "validation-evidence").canonicalFile
      check(evidence.parentFile == files)
      val parent = File(evidence, "scanner-matroska").canonicalFile
      check(parent.parentFile == evidence)
      check(parent.isDirectory || parent.mkdirs())
      directory = File(parent, runId).canonicalFile
      check(directory.parentFile == parent && directory.mkdir())
      record("begin", "backend=device-component-loopback; filesDir=${files.path}; directory=${directory.path}")
    }

    fun record(
      event: String,
      detail: String,
    ) {
      val row = JSONObject()
        .put("setRunLabel", runLabel)
        .put("uuid", runId)
        .put("package", application.packageName)
        .put("case", caseName)
        .put("epochMillis", System.currentTimeMillis())
        .put("elapsedMillis", SystemClock.elapsedRealtime())
        .put("event", event)
        .put("detail", detail)
        .toString()
      synchronized(this) { File(directory, "events.jsonl").appendText("$row\n") }
      val _ = Log.i("ScannerMatroska", row)
    }

    fun copyAsset(
      name: String,
      expectedSize: Int,
      expectedHash: String,
    ) {
      bytes = InstrumentationRegistry.getInstrumentation().context.assets.open("scanner-matroska/$name").use { it.readBytes() }
      assertEquals(expectedSize, bytes.size)
      assertEquals(expectedHash, sha256(bytes))
      sample = child(name)
      check(sample.createNewFile())
      sample.writeBytes(bytes)
      assertArrayEquals(bytes, sample.readBytes())
      record("asset", "name=$name; bytes=${bytes.size}; sha256=${sha256(bytes)}; localPath=${sample.path}")
    }

    fun localFactory(): WebDavDataSourceFactory {
      val job = SupervisorJob()
      jobs["credential-resolver"] = job
      val scope = CoroutineScope(job + Dispatchers.IO)
      resolver = owningConstruction("credential-resolver-construction") { WebDavCredentialResolver(servers, secrets, scope) }
      return owningConstruction("data-source-factory-construction") {
        WebDavDataSourceFactory::class.java.getDeclaredConstructor(
          WebDavCredentialResolver::class.java,
          WebDavClient::class.java,
          Application::class.java,
        ).apply { isAccessible = true }.newInstance(resolver, client, application)
      }
    }

    fun mediaInfo(
      factory: WebDavDataSourceFactory,
      uri: Uri,
    ): Any {
      val extractorFactory = construct("MatroskaMetaDataExtractor\$Factory", application, factory)
      val reader = owningConstruction("metadata-reader-open") { requireNotNull(call(extractorFactory, "create", uri)) }
      openReaders++
      try {
        return requireNotNull(call(reader, "readMediaInfo"))
      } finally {
        // A failed close leaves the reader counted and prevents shared-owner release.
        try {
          (reader as AutoCloseable).close()
          openReaders--
        } catch (error: Throwable) {
          val _ = unknownOwners.add("metadata-reader-close")
          throw error
        }
      }
    }

    fun cover(
      extractor: Any,
      uri: Uri,
      name: String,
    ): ByteArray {
      val output = child(name)
      check(!output.exists())
      owningConstruction("cover-extraction-owner") {
        assertEquals(true, call(extractor, "extract", uri, output))
      }
      assertTrue("local and remote covers must be nonempty files", output.isFile && output.length() > 0)
      val result = output.readBytes()
      val bitmap = requireNotNull(BitmapFactory.decodeByteArray(result, 0, result.size)) { "embedded image must decode on Android" }
      try {
        assertTrue(bitmap.width > 0 && bitmap.height > 0)
        record("image", "file=$name; width=${bitmap.width}; height=${bitmap.height}; bytes=${result.size}; sha256=${sha256(result)}")
      } finally {
        bitmap.recycle()
      }
      return result
    }

    suspend fun startRemote(): Uri {
      check(server == null && requests.isEmpty())
      val loopback = owningConstruction("mockwebserver-construction") { MockWebServer() }
      server = loopback
      loopback.dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          val reply = response(request)
          val wire = Wire(
            request.method,
            request.url.encodedPath,
            request.headers.values("Authorization"),
            request.headers.values("Range"),
            request.headers.values("Accept-Encoding"),
            reply.code,
            reply.headers["Content-Range"],
            reply.headers["Content-Length"],
          )
          val _ = requests.add(wire)
          record("request", wire.toString())
          return reply
        }
      }
      owningConstruction("mockwebserver-start") { loopback.start(InetAddress.getByName("127.0.0.1"), 0) }
      val base = loopback.url("/").newBuilder().host("127.0.0.1").build().toString().trimEnd('/')
      val encrypted = secrets.encrypt(password)
      assertEquals(password, secrets.decrypt(encrypted))
      val config = WebDavServer("scn11-$runId", "SCN11 synthetic fixture", base, username, encrypted)
      serverConfig = config
      // This handle shares only this WebDavClient instance's real pool/dispatcher with production GETs.
      ownedHttp = owningConstruction("webdav-http-client") { client.clientFor(config, password) }
      val _ = servers.updateData { listOf(config) }
      resolver.invalidate()
      val uri = Uri.parse("$base/book.mka")
      val resolved = requireNotNull(resolver.byUri(uri))
      assertEquals(config, resolved.server)
      assertEquals(password, resolved.password)
      record("remote-start", "uri=$uri; syntheticCredentialRoundTrip=true; serverStore=independent-memory; keystore=production")
      return uri
    }

    fun verifyAuthenticatedSeek(
      factory: WebDavDataSourceFactory,
      uri: Uri,
    ) {
      assertTrue(requests.isEmpty())
      val source = owningConstruction("control-data-source") { factory.createDataSource() }
      val actual = ByteArray(16)
      openReaders++
      try {
        assertEquals(16L, source.open(DataSpec.Builder().setUri(uri).setPosition(64).setLength(16).build()))
        var offset = 0
        while (offset < actual.size) {
          val count = source.read(actual, offset, actual.size - offset)
          assertTrue("seek control must make progress", count > 0)
          offset += count
        }
        assertEquals(C.RESULT_END_OF_INPUT, source.read(ByteArray(1), 0, 1))
      } finally {
        try {
          source.close()
          openReaders--
        } catch (error: Throwable) {
          val _ = unknownOwners.add("control-data-source-close")
          throw error
        }
      }
      assertArrayEquals(bytes.copyOfRange(64, 80), actual)
      assertEquals(1, requests.size)
      assertEquals(listOf(authorization), requests.single().authorizations)
      assertEquals(listOf("bytes=64-79"), requests.single().ranges)
      assertEquals(206, requests.single().code)
      assertEquals("bytes 64-79/${bytes.size}", requests.single().contentRange)
      assertEquals("16", requests.single().contentLength)
      record("seek-control", "position=64; length=16; exactBytes=true; sha256=${sha256(actual)}; request=${requests.single()}")
    }

    fun requestCount(): Int = requests.size

    fun assertRequests(beforeRemote: Int) {
      assertTrue("remote extractor must perform real HTTP after control", requests.size > beforeRemote)
      for (wire in requests) {
        assertEquals("GET", wire.method)
        assertEquals("/book.mka", wire.path)
        assertEquals("every actual GET must authenticate preemptively", listOf(authorization), wire.authorizations)
        assertEquals(listOf("identity"), wire.encodings)
        if (wire.ranges.isEmpty()) {
          // Production's initial DataSpec(uri) requests the whole resource without Range.
          assertEquals(200, wire.code)
          assertEquals(null, wire.contentRange)
          assertEquals(bytes.size.toString(), wire.contentLength)
        } else {
          assertEquals(1, wire.ranges.size)
          val match = requireNotNull(RANGE.matchEntire(wire.ranges.single()))
          val start = match.groupValues[1].toLong()
          val end =
            match.groupValues[2].takeIf { it.isNotEmpty() }?.toLong()?.coerceAtMost(bytes.lastIndex.toLong()) ?: bytes.lastIndex.toLong()
          assertTrue(start in 0..end && end < bytes.size)
          assertEquals(206, wire.code)
          assertEquals("bytes $start-$end/${bytes.size}", wire.contentRange)
          assertEquals((end - start + 1).toString(), wire.contentLength)
        }
      }
      record(
        "requests-verified",
        "total=${requests.size}; extractorRequests=${requests.size - beforeRemote}; allAuthorizationAndRangeResponsesChecked=true",
      )
    }

    private fun response(request: RecordedRequest): MockResponse {
      if (request.headers.values("Authorization") != listOf(authorization)) {
        return MockResponse.Builder().code(401).addHeader("WWW-Authenticate", "Basic realm=\"scn11\"").build()
      }
      if (request.method != "GET" || request.url.encodedPath != "/book.mka") return MockResponse.Builder().code(404).build()
      val ranges = request.headers.values("Range")
      if (ranges.isEmpty()) return payload(200, 0, bytes.lastIndex, null)
      val match = if (ranges.size == 1) RANGE.matchEntire(ranges.single()) else null
      val start = match?.groupValues?.get(1)?.toLongOrNull()
      val requestedEnd = match?.groupValues?.get(2)?.takeIf { it.isNotEmpty() }
      val end = if (requestedEnd == null) bytes.lastIndex.toLong() else requestedEnd.toLongOrNull()
      if (match == null || start == null || end == null || start >= bytes.size || start > end) {
        return MockResponse.Builder().code(416).addHeader("Content-Range", "bytes */${bytes.size}").build()
      }
      val boundedEnd = minOf(end, bytes.lastIndex.toLong()).toInt()
      return payload(206, start.toInt(), boundedEnd, "bytes $start-$boundedEnd/${bytes.size}")
    }

    private fun payload(
      code: Int,
      start: Int,
      end: Int,
      range: String?,
    ): MockResponse {
      val builder = MockResponse.Builder().code(code)
        .addHeader("Accept-Ranges", "bytes")
        .addHeader("Content-Type", "audio/x-matroska")
        .body(Buffer().write(bytes, start, end - start + 1))
      if (range != null) {
        val _ = builder.addHeader("Content-Range", range)
      }
      return builder.build()
    }

    suspend fun finish(bodyFailure: Throwable?): Unit = withContext(NonCancellable) {
      var failure = bodyFailure
      fun remember(error: Throwable) {
        val first = failure
        if (first == null) {
          failure = error
        } else if (first !== error) {
          first.addSuppressed(error)
        }
      }
      var stopped = true
      // Cancel every known Job first; then join/check them all before releasing any HTTP/server owner.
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
        check(unknownOwners.isEmpty()) { "Unknown owners: $unknownOwners" }
        check(openReaders == 0) { "Unclosed readers=$openReaders" }
        ownedHttp?.let { check(it.dispatcher.runningCallsCount() == 0 && it.dispatcher.queuedCallsCount() == 0) }
      } catch (error: Throwable) {
        stopped = false
        remember(error)
      }
      var lifecycle = "RETAINED_UNSAFE"
      if (stopped) {
        lifecycle = "RELEASE_FAILED"
        try {
          ownedHttp?.let { http ->
            http.dispatcher.cancelAll()
            http.connectionPool.evictAll()
            http.dispatcher.executorService.shutdown()
            check(http.dispatcher.executorService.awaitTermination(3, TimeUnit.SECONDS)) { "Owned HTTP executor did not stop" }
          }
          // If HTTP stop fails, retain the server; no finally block forces it closed.
          server?.close()
          lifecycle = "RELEASED"
        } catch (error: Throwable) {
          remember(error)
        }
      }
      try {
        record(
          "closing",
          "result=${if (failure == null) "ASSERTIONS_SATISFIED" else "FAILED"}; lifecycle=$lifecycle; " +
            "jobs=${jobs.mapValues { (_, job) -> "cancelled=${job.isCancelled},completed=${job.isCompleted}" }}; " +
            "unknownOwners=$unknownOwners; openReaders=$openReaders; requests=${requests.size}; " +
            "serverId=${serverConfig?.id}; error=${failure?.stackTraceToString()}; evidenceRetained=true",
        )
      } catch (error: Throwable) {
        remember(error)
      }
      failure?.let { throw it }
    }

    private fun child(name: String): File = File(directory, name).canonicalFile.also { check(it.parentFile == directory) }

    private fun <T> owningConstruction(
      name: String,
      create: () -> T,
    ): T = try {
      create()
    } catch (error: Throwable) {
      val _ = unknownOwners.add(name)
      throw error
    }
  }

  private data class Wire(
    val method: String,
    val path: String,
    val authorizations: List<String>,
    val ranges: List<String>,
    val encodings: List<String>,
    val code: Int,
    val contentRange: String?,
    val contentLength: String?,
  )

  companion object {
    private const val CHAPTERS_SHA256 = "20d393da62b08fac2dafadd411e0a8c90f1487d05cb44a5a5b815b1b10c3d17d"
    private const val COVER_SHA256 = "fb892d1eb292a2e179c7d62e3d5ef8ce56b56937a8f89a30e2d5f525fff52fc0"
    private val RANGE = Regex("bytes=(\\d+)-(\\d*)")

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
      .joinToString("") { "%02x".format(it) }

    private fun construct(
      name: String,
      vararg arguments: Any,
    ): Any = unwrap {
      Class.forName("voice.core.scanner.matroska.$name").declaredConstructors.single { constructor ->
        !constructor.isSynthetic && constructor.parameterCount == arguments.size &&
          constructor.parameterTypes.zip(arguments).all { (type, value) -> type.isInstance(value) }
      }.apply { isAccessible = true }.newInstance(*arguments)
    }

    private fun call(
      target: Any,
      name: String,
      vararg arguments: Any,
    ): Any? = unwrap {
      target.javaClass.declaredMethods.single { !it.isSynthetic && it.name == name && it.parameterCount == arguments.size }
        .apply { isAccessible = true }.invoke(target, *arguments)
    }

    private fun <T> unwrap(block: () -> T): T = try {
      block()
    } catch (error: InvocationTargetException) {
      throw requireNotNull(error.cause)
    }
  }
}
