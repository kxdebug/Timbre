package voice.app

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.media3.datasource.DataSpec
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.online.OnlineChapterRef
import voice.core.online.OnlineStreamingDataSource
import voice.core.online.OnlineUri
import voice.core.online.ResolvedStream
import voice.core.webdav.WebDavClient
import voice.core.webdav.WebDavServer
import java.io.Closeable
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class AuditNetworkDeviceTest {
  private lateinit var context: Context

  @Before
  fun requireIsolatedApplication() {
    context = ApplicationProvider.getApplicationContext()
    assertEquals("app.timbre.audiobook.validation", context.packageName)
  }

  @Test
  fun WDT01_foreignDigestChallengeDoesNotReceiveServerCredentials() {
    AuditHttpServer { request ->
      if (request.headers["authorization"]?.startsWith("Digest ") == true) {
        AuditHttpResponse(200, body = "captured")
      } else {
        AuditHttpResponse(
          401,
          mapOf("WWW-Authenticate" to "Digest realm=\"foreign-controlled-origin\", nonce=\"synthetic-nonce\", algorithm=MD5, qop=\"auth\""),
        )
      }
    }.use { foreign ->
      AuditHttpServer { AuditHttpResponse(302, mapOf("Location" to foreign.url("/capture", host = "localhost"))) }.use { origin ->
        val dav = WebDavClient()
        val server = WebDavServer("audit-digest", "audit", origin.url("/dav"), "audit-user", "")
        val client = dav.clientFor(server, "synthetic-secret").newBuilder().callTimeout(10, TimeUnit.SECONDS).build()
        val code = client.newCall(
          Request.Builder().url(origin.url("/start")).header("Authorization", dav.basicAuth("audit-user", "synthetic-secret")).build(),
        ).execute().use {
          it.code
        }
        val observations = foreign.requests.toList()
        val leaked = observations.mapNotNull { it.headers["authorization"] }.firstOrNull { it.startsWith("Digest ") }
        record(
          "WD-T01",
          "status=$code; foreignRequests=${observations.size}; foreignFirstAuthorization=${observations.firstOrNull()?.headers?.get(
            "authorization",
          )}; foreignDigest=$leaked",
        )
        assertTrue("The request must reach the controlled foreign origin", observations.isNotEmpty())
        assertNull("A foreign Digest challenge received the configured server identity", leaked)
        assertEquals(401, code)
      }
    }
  }

  @Test
  fun OL01_streamingDoesNotAuthorizeAUserInfoPrefixMatch() {
    AuditHttpServer { AuditHttpResponse(200, mapOf("Content-Type" to "audio/mpeg"), "0123456789") }.use { endpoint ->
      val target = "http://127.0.0.1@localhost:${endpoint.port}/audio.mp3"
      val source = streaming(base = "http://127.0.0.1", token = "synthetic-bearer", target = target)
      try {
        val _ = source.open(spec())
        val request = endpoint.requests.single()
        record("OL-01", "actualHost=localhost:${endpoint.port}; requestAuthorization=${request.headers["authorization"]}")
        assertNull("A userinfo prefix must not authorize another host", request.headers["authorization"])
      } finally {
        source.close()
      }
    }
  }

  @Test
  fun OL01_sameOriginStreamingRetainsAuthorization() {
    AuditHttpServer { AuditHttpResponse(200, body = "0123456789") }.use { endpoint ->
      val source = streaming(base = endpoint.url(""), token = "synthetic-bearer", target = endpoint.url("/audio.mp3"))
      try {
        val _ = source.open(spec())
        assertEquals("Bearer synthetic-bearer", endpoint.requests.single().headers["authorization"])
      } finally {
        source.close()
      }
    }
  }

  @Test
  fun OL03_ignoredRangeReadsRequestedPosition() {
    AuditHttpServer { AuditHttpResponse(200, body = "0123456789") }.use { endpoint ->
      val source = streaming(base = "", token = "", target = endpoint.url("/audio.mp3"))
      try {
        val length = source.open(spec(position = 4L))
        val first = ByteArray(1)
        assertEquals(1, source.read(first, 0, 1))
        record(
          "OL-03",
          "requestRange=${endpoint.requests.single().headers["range"]}; openLength=$length; firstByte=${first[0].toInt().toChar()}",
        )
        assertEquals('4'.code.toByte(), first[0])
        assertEquals(6L, length)
      } finally {
        source.close()
      }
    }
  }

  @Test
  fun OL03_validPartialResponseRetainsRequestedPosition() {
    AuditHttpServer { AuditHttpResponse(206, mapOf("Content-Range" to "bytes 4-9/10"), "456789") }.use { endpoint ->
      val source = streaming(base = "", token = "", target = endpoint.url("/audio.mp3"))
      try {
        assertEquals(6L, source.open(spec(position = 4L)))
        val first = ByteArray(1)
        assertEquals(1, source.read(first, 0, 1))
        assertEquals('4'.code.toByte(), first[0])
      } finally {
        source.close()
      }
    }
  }

  private fun streaming(
    base: String,
    token: String,
    target: String,
  ): OnlineStreamingDataSource {
    val constructor = OnlineStreamingDataSource::class.java.declaredConstructors.single { it.parameterTypes.size == 8 }
    constructor.isAccessible = true
    val resolve: (OnlineChapterRef) -> ResolvedStream? = { ResolvedStream(target) }
    val reject: (OnlineChapterRef) -> Boolean = { false }
    val duration: (OnlineChapterRef, Long) -> Unit = { _, _ -> }
    val measured: (OnlineChapterRef) -> Boolean = { true }
    return constructor.newInstance(OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build(), {
      base
    }, { token }, resolve, reject, duration, measured, null) as OnlineStreamingDataSource
  }

  private fun spec(position: Long = 0L) = DataSpec.Builder()
    .setUri(Uri.parse(OnlineUri.build("controlled", "book", "chapter")))
    .setPosition(position)
    .build()

  private fun record(
    id: String,
    detail: String,
  ) {
    Log.i("AuditNetwork", "$id: $detail")
    val directory = File(context.filesDir, "audit-evidence").apply { mkdirs() }
    File(directory, "$id-network.txt").writeText(detail)
  }
}

internal data class AuditHttpRequest(
  val requestLine: String,
  val headers: Map<String, String>,
)
internal data class AuditHttpResponse(
  val code: Int,
  val headers: Map<String, String> = emptyMap(),
  val body: String = "",
)

internal class AuditHttpServer(private val respond: (AuditHttpRequest) -> AuditHttpResponse) : Closeable {
  private val socket = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
  private val executor = Executors.newSingleThreadExecutor()
  val requests = CopyOnWriteArrayList<AuditHttpRequest>()
  val port: Int get() = socket.localPort

  init {
    executor.execute {
      while (!socket.isClosed) {
        try {
          socket.accept().use { connection ->
            connection.soTimeout = 10_000
            val reader = connection.getInputStream().bufferedReader(Charsets.ISO_8859_1)
            val line = reader.readLine() ?: return@use
            val headers = linkedMapOf<String, String>()
            while (true) {
              val header = reader.readLine() ?: break
              if (header.isEmpty()) break
              val split = header.indexOf(':')
              if (split > 0) headers[header.substring(0, split).lowercase()] = header.substring(split + 1).trim()
            }
            val request = AuditHttpRequest(line, headers)
            requests += request
            val response = respond(request)
            val bytes = response.body.toByteArray(Charsets.UTF_8)
            val status = when (response.code) {
              200 -> "OK"
              206 -> "Partial Content"
              302 -> "Found"
              401 -> "Unauthorized"
              else -> "Test"
            }
            val head = buildString {
              append("HTTP/1.1 ${response.code} $status\r\n")
              response.headers.forEach { (name, value) -> append("$name: $value\r\n") }
              append("Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n")
            }
            connection.getOutputStream().apply {
              write(head.toByteArray(Charsets.ISO_8859_1))
              write(bytes)
              flush()
            }
          }
        } catch (failure: Exception) {
          if (!socket.isClosed) Log.e("AuditHttp", "Controlled endpoint failed", failure)
        }
      }
    }
  }

  fun url(
    path: String,
    host: String = "127.0.0.1",
  ) = "http://$host:$port$path"

  override fun close() {
    socket.close()
    executor.shutdownNow()
  }
}
