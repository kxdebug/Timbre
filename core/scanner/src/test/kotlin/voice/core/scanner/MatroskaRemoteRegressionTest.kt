package voice.core.scanner

import android.app.Application
import android.net.Uri
import androidx.media3.datasource.DataSpec
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import voice.core.scanner.matroska.MatroskaCoverExtractor
import voice.core.scanner.matroska.MatroskaMetaDataExtractor
import voice.core.webdav.MemoryDataStore
import voice.core.webdav.WebDavClient
import voice.core.webdav.WebDavCredentialResolver
import voice.core.webdav.WebDavDataSourceFactory
import voice.core.webdav.WebDavServer
import voice.core.webdav.testWebDavSecrets
import java.io.Closeable
import java.io.File
import java.net.InetSocketAddress
import java.util.Base64
import java.util.Collections
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class MatroskaRemoteRegressionTest {
  @get:Rule
  val temporaryFolder = TemporaryFolder()

  @Test
  fun SCN11_authenticatedRemoteMatroskaRetainsLocalChaptersAndTags() {
    val sample = File(javaClass.classLoader!!.getResource("mka_simple_chapters.mka")!!.file)
    RangeFixture(sample.readBytes()).use { fixture ->
      val application = ApplicationProvider.getApplicationContext<Application>()
      val factory = fixture.dataSourceFactory(application)
      fixture.verifyAuthenticatedRange(factory)
      val extractor = MatroskaMetaDataExtractor.Factory(application, factory)
      val expected = extractor.create(Uri.parse(sample.toURI().toString())).use { it.readMediaInfo() }
      assertTrue(expected.chapters.isNotEmpty())
      assertNotNull(expected.album)

      val remote = extractor.create(fixture.uri).use { it.readMediaInfo() }

      assertEquals(expected, remote, "SCN-11: remote seekable transport must preserve Matroska chapters and tags")
      fixture.assertOnlyAuthenticatedRequests()
    }
  }

  @Test
  fun SCN11_authenticatedRemoteMatroskaRetainsLocalEmbeddedCover() {
    val sample = File(javaClass.classLoader!!.getResource("mka_with_cover.mka")!!.file)
    RangeFixture(sample.readBytes()).use { fixture ->
      val application = ApplicationProvider.getApplicationContext<Application>()
      val factory = fixture.dataSourceFactory(application)
      fixture.verifyAuthenticatedRange(factory)
      val extractor = MatroskaCoverExtractor(application, factory)
      val expected = temporaryFolder.newFile("local-cover.jpg")
      assertTrue(extractor.extract(Uri.parse(sample.toURI().toString()), expected))
      assertTrue(expected.length() > 0)
      val actual = temporaryFolder.newFile("remote-cover.jpg")

      assertTrue(extractor.extract(fixture.uri, actual), "SCN-11: remote embedded cover must be readable")

      assertContentEquals(expected.readBytes(), actual.readBytes())
      fixture.assertOnlyAuthenticatedRequests()
    }
  }

  private class RangeFixture(private val bytes: ByteArray) : Closeable {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val expectedAuthorization = "Basic " + Base64.getEncoder().encodeToString("audit-user:audit-password".toByteArray())
    private val requests = Collections.synchronizedList(mutableListOf<Pair<String?, String?>>())
    val uri: Uri

    init {
      server.createContext("/book.mka") { exchange ->
        exchange.use {
          val authorization = exchange.requestHeaders.getFirst("Authorization")
          val range = exchange.requestHeaders.getFirst("Range")
          requests += authorization to range
          if (authorization != expectedAuthorization) {
            exchange.responseHeaders.add("WWW-Authenticate", "Basic realm=\"scanner-regression\"")
            exchange.sendResponseHeaders(401, -1)
            return@createContext
          }
          val match = range?.let { Regex("bytes=(\\d+)-(\\d*)").matchEntire(it) }
          val start = match?.groupValues?.get(1)?.toInt() ?: 0
          val end = match?.groupValues?.get(2)?.takeIf(String::isNotEmpty)?.toInt()?.coerceAtMost(bytes.lastIndex) ?: bytes.lastIndex
          if (start > end || start >= bytes.size) {
            exchange.responseHeaders.add("Content-Range", "bytes */${bytes.size}")
            exchange.sendResponseHeaders(416, -1)
            return@createContext
          }
          val length = end - start + 1
          exchange.responseHeaders.add("Accept-Ranges", "bytes")
          exchange.responseHeaders.add("Content-Type", "audio/x-matroska")
          if (range != null) exchange.responseHeaders.add("Content-Range", "bytes $start-$end/${bytes.size}")
          exchange.sendResponseHeaders(if (range == null) 200 else 206, length.toLong())
          exchange.responseBody.write(bytes, start, length)
        }
      }
      server.start()
      uri = Uri.parse("http://127.0.0.1:${server.address.port}/book.mka")
    }

    fun dataSourceFactory(application: Application): WebDavDataSourceFactory {
      val secrets = testWebDavSecrets()
      val resolver = WebDavCredentialResolver(
        MemoryDataStore(
          listOf(
            WebDavServer(
              id = "scanner-regression",
              name = "Scanner fixture",
              baseUrl = "http://127.0.0.1:${server.address.port}",
              username = "audit-user",
              encryptedPassword = secrets.encrypt("audit-password"),
            ),
          ),
        ),
        secrets,
        scope,
      )
      assertNotNull(resolver.byUri(uri), "configured URI must resolve before testing authenticated transport")
      val constructor = WebDavDataSourceFactory::class.java.getDeclaredConstructor(
        WebDavCredentialResolver::class.java,
        WebDavClient::class.java,
        Application::class.java,
      )
      return constructor.newInstance(resolver, WebDavClient(), application)
    }

    fun verifyAuthenticatedRange(factory: WebDavDataSourceFactory) {
      val source = factory.createDataSource()
      val actual = ByteArray(16)
      try {
        assertEquals(16L, source.open(DataSpec.Builder().setUri(uri).setPosition(64).setLength(16).build()))
        var read = 0
        while (read < actual.size) {
          val count = source.read(actual, read, actual.size - read)
          require(count > 0)
          read += count
        }
      } finally {
        source.close()
      }
      assertContentEquals(bytes.copyOfRange(64, 80), actual)
      assertEquals(expectedAuthorization to "bytes=64-79", requests.single())
    }

    fun assertOnlyAuthenticatedRequests() {
      assertTrue(requests.isNotEmpty())
      assertTrue(requests.all { it.first == expectedAuthorization })
    }

    override fun close() {
      server.stop(0)
      scope.cancel()
    }
  }
}
