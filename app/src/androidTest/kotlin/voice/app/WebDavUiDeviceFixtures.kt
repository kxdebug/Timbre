package voice.app

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import voice.core.webdav.WebDavClient
import voice.core.webdav.WebDavProbeResult
import voice.core.webdav.WebDavServer
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

internal const val WEBDAV_UI_VALIDATION_PACKAGE = "app.timbre.audiobook.validation"

internal class WebDavUiDeviceFixtures(private val context: Context) : AutoCloseable {
  val id = UUID.randomUUID().toString()
  val serverName = "WebDAV UI validation $id"
  val username = "ui-validation-reader"
  val password = "UiValidation_42_Password"
  val evidenceDirectory = File(context.filesDir, "validation-evidence/webdav-ui/$id")
  private val server = MockWebServer()
  private val requests = CopyOnWriteArrayList<JSONObject>()
  private val expectedAuthorization = WebDavClient().basicAuth(username, password)

  @Volatile
  var phase: String = "setup"

  val baseUrl: String

  init {
    check(context.packageName == WEBDAV_UI_VALIDATION_PACKAGE)
    check(evidenceDirectory.mkdirs())
    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse {
        val authenticated = request.headers["Authorization"] == expectedAuthorization
        val validPath = request.url.encodedPath.trimEnd('/') == "/dav/$id"
        val status = when {
          !validPath -> 404
          !authenticated -> 401
          request.method == "PROPFIND" -> 207
          else -> 405
        }
        requests += JSONObject()
          .put("phase", phase)
          .put("method", request.method)
          .put("path", request.url.encodedPath)
          .put("authorizationMatchesFixture", authenticated)
          .put("status", status)
        return when (status) {
          207 -> MockResponse.Builder().code(207).setHeader("Content-Type", "application/xml").body(
            """<d:multistatus xmlns:d="DAV:"><d:response><d:href>/dav/$id/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>""",
          ).build()
          401 -> MockResponse.Builder().code(401).setHeader("WWW-Authenticate", "Basic realm=\"UI validation\"").build()
          else -> MockResponse.Builder().code(status).build()
        }
      }
    }
    server.start()
    baseUrl = server.url("/dav/$id").toString()
  }

  fun verifyServerWithExplicitPassword() {
    phase = "explicit-password-control"
    val config = WebDavServer(id, serverName, baseUrl, username, "")
    val result = runBlocking { WebDavClient().probe(config, password, baseUrl) }
    check(result is WebDavProbeResult.Success && result.rangeSupported) {
      "Controlled DAV preparation failed: ${result.javaClass.simpleName}"
    }
  }

  fun record(
    case: String,
    values: Map<String, Any>,
  ) {
    val screenshot = File(evidenceDirectory, "$case.png")
    val captured = runCatching {
      val bitmap = checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
      screenshot.outputStream().use { output -> check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) }
      bitmap.recycle()
      true
    }.getOrDefault(false)
    val result = JSONObject()
      .put("case", case)
      .put("packageName", context.packageName)
      .put("serverName", serverName)
      .put("baseUrl", baseUrl)
      .put("values", JSONObject(values))
      .put("requests", JSONArray(requests.toList()))
      .put("screenshotCaptured", captured)
    File(evidenceDirectory, "$case.json").writeText(result.toString(2))
    Log.i("WebDavUiRegression", "$case evidence=${evidenceDirectory.absolutePath}; values=${JSONObject(values)}")
  }

  override fun close() {
    server.close()
  }
}
