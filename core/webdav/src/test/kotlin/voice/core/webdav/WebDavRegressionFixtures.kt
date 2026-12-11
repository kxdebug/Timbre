package voice.core.webdav

import android.app.Application
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import java.io.ByteArrayOutputStream

internal class WebDavRegressionFixture(private val application: Application) : AutoCloseable {
  val server = MockWebServer().apply { start() }
  val config = WebDavServer(
    id = "transport-regression-server",
    name = "Regression DAV",
    baseUrl = server.url("/dav").toString(),
    username = "regression-user",
    encryptedPassword = PASSWORD.reversed(),
  )
  val servers = MemoryDataStore(listOf(config))
  val secrets = testWebDavSecrets()
  val client = WebDavClient()
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
  val resolver = WebDavCredentialResolver(servers, secrets, scope)

  fun dataSourceFactory(): WebDavDataSourceFactory = WebDavDataSourceFactory(
    resolver = resolver,
    client = client,
    context = application,
  )

  override fun close() {
    scope.cancel()
    server.close()
  }

  companion object {
    const val PASSWORD = "synthetic-regression-password"
  }
}

internal fun readRegressionBytes(
  factory: DataSource.Factory,
  dataSpec: DataSpec,
): ByteArray {
  val source = factory.createDataSource()
  try {
    source.open(dataSpec)
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(4096)
    while (true) {
      val count = source.read(buffer, 0, buffer.size)
      if (count == C.RESULT_END_OF_INPUT) break
      check(count > 0) { "The data source returned no progress" }
      output.write(buffer, 0, count)
    }
    return output.toByteArray()
  } finally {
    source.close()
  }
}

internal fun regressionDavListing(vararg paths: String): MockResponse {
  val responses = paths.joinToString("\n") { path ->
    val type = if (path.endsWith('/')) "<d:collection/>" else ""
    """
      <d:response>
        <d:href>$path</d:href>
        <d:propstat>
          <d:prop>
            <d:resourcetype>$type</d:resourcetype>
            <d:getcontentlength>4096</d:getcontentlength>
          </d:prop>
          <d:status>HTTP/1.1 200 OK</d:status>
        </d:propstat>
      </d:response>
    """.trimIndent()
  }
  return MockResponse.Builder()
    .code(207)
    .body("<d:multistatus xmlns:d=\"DAV:\">$responses</d:multistatus>")
    .build()
}

internal fun regressionDavSelfFailure(path: String): MockResponse = MockResponse.Builder()
  .code(207)
  .body(
    """
      <d:multistatus xmlns:d="DAV:">
        <d:response>
          <d:href>$path</d:href>
          <d:status>HTTP/1.1 503 Service Unavailable</d:status>
        </d:response>
      </d:multistatus>
    """.trimIndent(),
  )
  .build()
