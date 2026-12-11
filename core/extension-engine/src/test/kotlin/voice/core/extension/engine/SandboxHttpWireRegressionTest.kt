package voice.core.extension.engine

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class SandboxHttpWireRegressionTest {
  private lateinit var server: MockWebServer
  private lateinit var client: OkHttpClient

  @Before
  fun setUp() {
    server = MockWebServer().also { it.start() }
    client = OkHttpClient()
  }

  @After
  fun tearDown() {
    server.close()
    client.dispatcher.executorService.shutdown()
    client.connectionPool.evictAll()
  }

  @Test
  fun EXT03_explicitTextContentTypeReachesTheReceiver() = runTest {
    rawBodyRoundTrip("Content-Type", "text/plain; charset=utf-8")
  }

  @Test
  fun EXT03_mixedCaseCustomContentTypeReachesTheReceiver() = runTest {
    rawBodyRoundTrip("cOnTeNt-TyPe", "application/xml; charset=utf-8")
  }

  @Test
  fun jsonFormAndUndeclaredRawBodyRetainTheirDefaultMediaTypes() = runTest {
    val options = listOf(
      """{"json":{"name":"fixture"},"timeoutMs":5000}""" to "application/json",
      """{"form":{"name":"fixture"},"timeoutMs":5000}""" to "application/x-www-form-urlencoded",
      """{"body":"fixture","timeoutMs":5000}""" to "application/octet-stream",
    )
    options.forEach { (requestOptions, expectedType) ->
      server.enqueue(MockResponse.Builder().body("ok").build())
      val response = request("POST", "/control", requestOptions)
      val received = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
      assertEquals(200, response["status"]!!.jsonPrimitive.int)
      assertEquals(expectedType, received.headers["Content-Type"]?.substringBefore(';'))
    }
  }

  @Test
  fun singleSessionCookieRemainsConsumable() = runTest {
    cookieRoundTrip(listOf("session=ext04-token; HttpOnly; Path=/"))
  }

  @Test
  fun EXT04_secondSetCookieCanAuthenticateTheLegacyConsumer() = runTest {
    cookieRoundTrip(listOf("prefs=1; Path=/", "session=ext04-token; HttpOnly; Path=/"))
  }

  @Test
  fun EXT04_expiresCommaDoesNotHideTheSecondSessionCookie() = runTest {
    cookieRoundTrip(
      listOf(
        "prefs=1; Expires=Wed, 09 Jun 2027 10:18:14 GMT; Path=/",
        "session=ext04-token; HttpOnly; Path=/",
      ),
    )
  }

  @Test
  fun cookiePathContainingSessionDoesNotHideTheRealSession() = runTest {
    cookieRoundTrip(listOf("prefs=1; Path=/session", "session=ext04-token; HttpOnly; Path=/"))
  }

  @Test
  fun sessionNamedAttributeCannotOverrideTheSessionCookie() = runTest {
    cookieRoundTrip(listOf("prefs=1; session=attribute-only; Path=/", "session=ext04-token; HttpOnly; Path=/"))
  }

  @Test
  fun malformedCookieLinesDoNotHideAValidCookie() = runTest {
    cookieRoundTrip(listOf("", "not-a-cookie; session=attribute-only", "session=ext04-token; Path=/"))
  }

  @Test
  fun malformedCookieAttributesCannotCreateAnAuthenticatedSession() = runTest {
    val original = listOf("", "not-a-cookie; session=ext04-token")
    server.enqueue(
      MockResponse.Builder().body("auth").apply {
        original.forEach { addHeader("Set-Cookie", it) }
      }.build(),
    )
    val auth = request("GET", "/auth", "{}")
    assertEquals("", auth["headers"]!!.jsonObject["set-cookie"]!!.jsonPrimitive.content)
    assertEquals(original, (auth["setCookies"] as? kotlinx.serialization.json.JsonArray)?.map { it.jsonPrimitive.content })
  }

  private suspend fun rawBodyRoundTrip(
    headerName: String,
    contentType: String,
  ) {
    val body = "EXT03-原始正文"
    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse {
        val correctType = request.headers["Content-Type"]?.substringBefore(';') == contentType.substringBefore(';')
        val correctBody = request.body?.utf8() == body
        return MockResponse.Builder().code(if (correctType && correctBody) 200 else 415)
          .body("observed-type=${request.headers["Content-Type"]}; observed-body=${request.body?.utf8()}").build()
      }
    }
    val options = buildJsonObject {
      putJsonObject("headers") { put(headerName, contentType) }
      put("body", body)
      put("timeoutMs", 5000)
    }
    val response = request("POST", "/require-type", options.toString())
    val received = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
    println("EXT03 JVM wire: headers=${received.headers}; body=${received.body?.utf8()}; response=$response")
    assertEquals(body, received.body?.utf8())
    assertEquals(200, response["status"]!!.jsonPrimitive.int, "The receiver rejected the script's explicit media type")
    assertEquals(contentType, received.headers["Content-Type"])
  }

  private suspend fun cookieRoundTrip(setCookies: List<String>) {
    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
        "/auth" -> MockResponse.Builder().body("auth").apply {
          setCookies.forEach { addHeader("Set-Cookie", it) }
        }.build()
        "/protected" -> {
          val authenticated = request.headers["Cookie"]?.split(';')?.any { it.trim() == "session=ext04-token" } == true
          MockResponse.Builder().code(if (authenticated) 200 else 401).body("protected").build()
        }
        else -> MockResponse.Builder().code(404).build()
      }
    }
    val auth = request("GET", "/auth", "{}")
    val rawCookie = auth["headers"]!!.jsonObject["set-cookie"]?.jsonPrimitive?.content.orEmpty()
    // The existing tingyoufm sample splits this scalar on semicolons, not commas.
    val session = rawCookie.split(Regex("; *")).firstOrNull { it.startsWith("session=") }
      ?.removePrefix("session=").orEmpty()
    val options = buildJsonObject {
      putJsonObject("headers") { put("Cookie", "session=$session") }
      put("timeoutMs", 5000)
    }
    val protected = request("GET", "/protected", options.toString())
    val authRequest = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
    val protectedRequest = assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
    println(
      "EXT04 JVM consumer model: original=$setCookies; bridge=$auth; session=$session; wire=${protectedRequest.headers}; response=$protected",
    )
    assertEquals("/auth", authRequest.url.encodedPath)
    assertEquals(200, protected["status"]!!.jsonPrimitive.int, "The second session Cookie became unusable after bridge serialization")
    assertEquals("session=ext04-token", protectedRequest.headers["Cookie"])
    assertEquals(setCookies, (auth["setCookies"] as? kotlinx.serialization.json.JsonArray)?.map { it.jsonPrimitive.content })
  }

  private suspend fun request(
    method: String,
    path: String,
    options: String,
  ) = Json.parseToJsonElement(
    OkHttpSandboxHttp(client).request(method, server.url(path).toString(), options),
  ).jsonObject
}
