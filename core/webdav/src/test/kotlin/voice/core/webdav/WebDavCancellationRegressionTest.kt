package voice.core.webdav

import android.app.Application
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class WebDavCancellationRegressionTest {
  private lateinit var fixture: WebDavRegressionFixture

  @Before
  fun setUp() {
    val application: Application = ApplicationProvider.getApplicationContext()
    fixture = WebDavRegressionFixture(application)
  }

  @After
  fun tearDown() {
    fixture.close()
  }

  @Test
  fun closingAConfiguredRequestAbortsItsHeaderWaitAndAllowsReopening() {
    val source = verifyCancellation(CancellationGate.Headers)
    configureServer(fixture.config)
    fixture.server.enqueue(MockResponse.Builder().code(200).body("reopened").build())
    val request = DataSpec.Builder().setUri(fixture.server.url("/dav/reopened.mp3").toString()).build()
    assertEquals("reopened", readRegressionBytes(DataSource.Factory { source }, request).decodeToString())
  }

  @Test
  fun concurrentRepeatedCloseAbortsABodyReadWithoutThrowing() {
    val _ = verifyCancellation(CancellationGate.Body)
  }

  @Test
  fun closingDuringAnIgnoredRangeSeekAbortsTheUnpublishedResponse() {
    val _ = verifyCancellation(CancellationGate.Body, position = 2_048)
  }

  private fun verifyCancellation(
    gate: CancellationGate,
    position: Long = 0,
  ): DataSource {
    CancellationServer(gate).use { server ->
      configureServer(fixture.config.copy(baseUrl = "${server.origin}/dav"))
      val url = "${server.origin}/dav/cancel.mp3"
      assertNotNull(fixture.resolver.byUri(android.net.Uri.parse(url)))
      val source = fixture.dataSourceFactory().createDataSource()
      val executor = Executors.newFixedThreadPool(3)
      val completed = CountDownLatch(1)
      val bodyConsumed = CountDownLatch(1)
      val closeReady = CountDownLatch(2)
      val startClose = CountDownLatch(1)
      val closeCompleted = CountDownLatch(2)
      val readFailure = AtomicReference<Throwable?>()
      val closeFailure = AtomicReference<Throwable?>()
      val received = AtomicInteger()
      try {
        val _ = executor.submit {
          try {
            val _ = source.open(DataSpec.Builder().setUri(url).setPosition(position).build())
            val buffer = ByteArray(1_024)
            while (true) {
              val count = source.read(buffer, 0, buffer.size)
              if (count == -1) break
              if (received.addAndGet(count) >= 1_024) bodyConsumed.countDown()
            }
          } catch (error: Throwable) {
            readFailure.set(error)
          } finally {
            closeSource(source, closeFailure)
            completed.countDown()
          }
        }
        assertTrue(server.reached.await(5, TimeUnit.SECONDS))
        assertNull(server.failure.get())
        val request = assertNotNull(server.request.get())
        assertEquals("GET /dav/cancel.mp3 HTTP/1.1", request.first)
        assertEquals(
          fixture.client.basicAuth(fixture.config.username, WebDavRegressionFixture.PASSWORD),
          request.second["authorization"],
          "The test must enter the configured DAV branch",
        )
        if (position > 0) assertEquals("bytes=$position-", request.second["range"])
        if (gate == CancellationGate.Body && position == 0L) {
          assertTrue(bodyConsumed.await(5, TimeUnit.SECONDS))
        }
        assertFalse(completed.await(100, TimeUnit.MILLISECONDS), "The closed gate must keep open/read pending")
        repeat(2) {
          val _ = executor.submit {
            closeReady.countDown()
            try {
              check(startClose.await(5, TimeUnit.SECONDS))
              repeat(4) { closeSource(source, closeFailure) }
            } catch (error: Throwable) {
              closeFailure.set(error)
            } finally {
              closeCompleted.countDown()
            }
          }
        }
        assertTrue(closeReady.await(5, TimeUnit.SECONDS))
        startClose.countDown()
        val stopped = completed.await(1_500, TimeUnit.MILLISECONDS)
        val closed = closeCompleted.await(100, TimeUnit.MILLISECONDS)
        assertEquals(1L, server.release.count, "Cancellation must finish before releasing the server gate")
        assertNull(closeFailure.get(), "Concurrent and repeated close must not fail")
        assertTrue(stopped && closed, "Cancellation must stop the worker and close callers while the gate remains closed")
        assertTrue(readFailure.get() is IOException, "The pending open/read must terminate with an IOException: ${readFailure.get()}")
        assertNull(source.uri, "A canceled opening worker must not publish a late response")
        assertTrue(source.responseHeaders.isEmpty())
      } finally {
        startClose.countDown()
        server.close()
        closeSource(source, closeFailure)
        executor.shutdownNow()
        assertTrue(executor.awaitTermination(3, TimeUnit.SECONDS))
      }
      return source
    }
  }

  private fun configureServer(config: WebDavServer) = runBlocking {
    val _ = fixture.servers.updateData { listOf(config) }
    fixture.resolver.invalidate()
    withTimeout(5_000) {
      var matchingReads = 0
      while (matchingReads < 2) {
        val resolved = fixture.resolver.byId(config.id)
        matchingReads = if (resolved?.server?.baseUrl == config.baseUrl && resolved.password == WebDavRegressionFixture.PASSWORD) {
          matchingReads + 1
        } else {
          0
        }
        if (matchingReads < 2) delay(25)
      }
    }
  }

  private fun closeSource(
    source: DataSource,
    failure: AtomicReference<Throwable?>,
  ) {
    try {
      source.close()
    } catch (error: Throwable) {
      failure.set(error)
    }
  }

  private enum class CancellationGate { Headers, Body }

  private class CancellationServer(private val gate: CancellationGate) : AutoCloseable {
    private val listener = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
    val origin = "http://127.0.0.1:${listener.localPort}"
    val reached = CountDownLatch(1)
    val release = CountDownLatch(1)
    val request = AtomicReference<Pair<String, Map<String, String>>?>()
    val failure = AtomicReference<Throwable?>()
    private val activeSocket = AtomicReference<Socket?>()
    private val worker = Thread({
      try {
        listener.accept().use { socket ->
          activeSocket.set(socket)
          socket.soTimeout = 5_000
          val input = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
          val start = checkNotNull(input.readLine())
          val headers = linkedMapOf<String, String>()
          while (true) {
            val line = checkNotNull(input.readLine())
            if (line.isEmpty()) break
            val separator = line.indexOf(':')
            if (separator > 0) headers[line.substring(0, separator).lowercase()] = line.substring(separator + 1).trim()
          }
          request.set(start to headers)
          if (gate == CancellationGate.Body) {
            val output = socket.getOutputStream()
            output.write("HTTP/1.1 200 OK\r\nContent-Length: 8192\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
            output.write(ByteArray(1_024) { 42 })
            output.flush()
          }
          reached.countDown()
          check(release.await(20, TimeUnit.SECONDS))
        }
      } catch (error: Throwable) {
        failure.set(error)
        reached.countDown()
      }
    }, "webdav-cancellation-regression").apply {
      isDaemon = true
      start()
    }

    override fun close() {
      release.countDown()
      activeSocket.get()?.close()
      listener.close()
      worker.join(1_000)
    }
  }
}
