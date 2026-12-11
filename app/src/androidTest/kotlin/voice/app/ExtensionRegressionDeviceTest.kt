package voice.app

import android.content.Context
import android.os.Process
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import mockwebserver3.MockResponse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.extension.ExtensionInstallException
import voice.core.extension.engine.JdrArchive
import voice.core.extension.engine.JdrFormatException
import voice.core.extension.engine.SourceContract
import java.io.File
import java.io.IOException
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class ExtensionRegressionDeviceTest {
  @Before
  fun assertIsolatedPackage() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    assertEquals(ExtensionDeviceFixtures.VALIDATION_APP_ID, context.packageName)
  }

  @Test
  fun EXT01_emptyDirectoryPackageRunsOnAndroidQuickJs() = runBlocking {
    withTimeout(20_000) {
      ExtensionDeviceFixtures("EXT01-empty-control").use { fixture ->
        val source = "extval_zip"
        val bytes = fixture.archive(
          "empty-directory",
          "validation.ext01",
          source,
          ExtensionDeviceFixtures.fixedSearch(source, "EXT01_CONTROL_OK"),
          payloads = listOf("empty/" to 0),
        )
        assertEquals(0L, fixture.inspectPayloads("empty-directory", bytes)["empty/"])
        fixture.install(bytes)
        assertEquals("EXT01_CONTROL_OK", searchTitle(fixture.invokeSource(source)))
      }
    }
  }

  @Test
  fun EXT01_oversizedDirectoryPayloadCannotBeInstalled() = runBlocking {
    withTimeout(30_000) {
      directoryBudgetCase("EXT01-single", listOf("padding/" to 33 * ExtensionDeviceFixtures.MIB))
    }
  }

  @Test
  fun EXT01_cumulativeDirectoryPayloadCannotBeInstalled() = runBlocking {
    withTimeout(30_000) {
      directoryBudgetCase("EXT01-total", (1..9).map { "padding$it/" to 4 * ExtensionDeviceFixtures.MIB })
    }
  }

  @Test
  fun EXT02_successfulUpdateExecutesTheNewScriptOnAndroid() = runBlocking {
    withTimeout(20_000) {
      ExtensionDeviceFixtures("EXT02-control").use { fixture ->
        fixture.install(updateArchive(fixture, "v1", "1.0.0", "old.js", "EXT02_V1"))
        assertEquals("EXT02_V1", searchTitle(fixture.invokeSource("extval_update")))
        fixture.install(updateArchive(fixture, "v2", "2.0.0", "new.js", "EXT02_V2"))
        assertEquals("2.0.0", fixture.manager.installed().single().manifest.version)
        assertEquals("EXT02_V2", searchTitle(fixture.invokeSource("extval_update")))
        fixture.snapshot("successful-update", "validation.ext02")
      }
    }
  }

  @Test
  fun EXT02_registryWriteDenialPreservesAnExecutableRegisteredVersion() = runBlocking {
    withTimeout(20_000) {
      ExtensionDeviceFixtures("EXT02-io-denial").use { fixture ->
        fixture.install(updateArchive(fixture, "v1", "1.0.0", "old.js", "EXT02_V1"))
        assertEquals("1.0.0", fixture.manager.installed().single().manifest.version)
        val before = fixture.registryFile.readBytes()
        fixture.snapshot("before-update", "validation.ext02")
        val update = updateArchive(fixture, "v2", "2.0.0", "new.js", "EXT02_V2")
        val registryDirectory = fixture.registryFile.parentFile!!.canonicalFile
        assertEquals(File(fixture.application.filesDir, "datastore").canonicalFile, registryDirectory)
        assertTrue(registryDirectory.toPath().startsWith(fixture.caseDirectory.canonicalFile.toPath()))
        val originalMode = Os.stat(registryDirectory.path).st_mode and 0xFFF
        val failure: Throwable?
        try {
          Os.chmod(registryDirectory.path, OsConstants.S_IRUSR or OsConstants.S_IXUSR)
          val mode = Os.stat(registryDirectory.path).st_mode and 0xFFF
          var sentinelFailure: ErrnoException? = null
          try {
            val descriptor = Os.open(
              File(registryDirectory, "denied-write-sentinel").path,
              OsConstants.O_CREAT or OsConstants.O_EXCL or OsConstants.O_WRONLY,
              OsConstants.S_IRUSR or OsConstants.S_IWUSR,
            )
            Os.close(descriptor)
          } catch (error: ErrnoException) {
            sentinelFailure = error
          }
          fixture.record(
            "io-fault-check",
            "uid=${Process.myUid()}; directory=$registryDirectory; mode=$mode; sentinelError=$sentinelFailure; errno=${sentinelFailure?.errno}",
          )
          assertTrue(
            sentinelFailure?.errno == OsConstants.EACCES || sentinelFailure?.errno == OsConstants.EPERM,
            "Fault injection is invalid unless the same UID actually cannot create a registry-directory file",
          )
          failure = runCatching { fixture.install(update) }.exceptionOrNull()
          fixture.record("update-outcome", "exception=${failure?.stackTraceToString()}")
        } finally {
          Os.chmod(registryDirectory.path, originalMode)
        }
        assertTrue(
          generateSequence(failure) { it.cause }.any { it is IOException },
          "Expected a real DataStore filesystem write failure, observed $failure",
        )
        fixture.snapshot("after-failed-update", "validation.ext02")
        val registered = fixture.manager.installed().single()
        val replay = runCatching { fixture.invokeSource("extval_update") }
        fixture.record(
          "post-failure-execution",
          "registryVersion=${registered.manifest.version}; result=${replay.getOrNull()}; error=${replay.exceptionOrNull()?.stackTraceToString()}",
        )
        assertContentEquals(before, fixture.registryFile.readBytes())
        assertEquals("1.0.0", registered.manifest.version)
        assertTrue(replay.isSuccess, "A registry write failure made the registered v1 source unusable: ${replay.exceptionOrNull()}")
        assertEquals("EXT02_V1", searchTitle(replay.getOrThrow()))
      }
    }
  }

  @Test
  fun EXT03_explicitTextContentTypeSurvivesBridgeAndAndroidQuickJs() = runBlocking {
    withTimeout(20_000) {
      contentTypeCase("EXT03-text", "Content-Type", "text/plain; charset=utf-8")
    }
  }

  @Test
  fun EXT03_mixedCaseCustomContentTypeSurvivesBridgeAndAndroidQuickJs() = runBlocking {
    withTimeout(20_000) {
      contentTypeCase("EXT03-custom", "cOnTeNt-TyPe", "application/xml; charset=utf-8")
    }
  }

  @Test
  fun EXT03_defaultJsonFormAndRawMediaTypesRemainValid() = runBlocking {
    withTimeout(20_000) {
      ExtensionDeviceFixtures("EXT03-default-control").use { fixture ->
        val server = fixture.server { request ->
          MockResponse.Builder().body(request.headers["Content-Type"].orEmpty()).build()
        }
        val cases = listOf(
          """{"json":{"name":"fixture"},"timeoutMs":5000}""" to "application/json",
          """{"form":{"name":"fixture"},"timeoutMs":5000}""" to "application/x-www-form-urlencoded",
          """{"body":"fixture","timeoutMs":5000}""" to "application/octet-stream",
        )
        cases.forEach { (options, expected) ->
          val response = Json.parseToJsonElement(fixture.bridge("POST", server.url("/control").toString(), options)).jsonObject
          assertEquals(200, response["status"]!!.jsonPrimitive.int)
          assertEquals(expected, response["body"]!!.jsonPrimitive.content.substringBefore(';'))
        }
      }
    }
  }

  @Test
  fun EXT04_singleSessionCookieAuthenticatesOnAndroidQuickJs() = runBlocking {
    withTimeout(20_000) {
      cookieCase("EXT04-single-control", listOf("session=ext04-token; HttpOnly; Path=/"))
    }
  }

  @Test
  fun EXT04_secondSessionCookieAuthenticatesOnAndroidQuickJs() = runBlocking {
    withTimeout(20_000) {
      cookieCase("EXT04-two-cookies", listOf("prefs=1; Path=/", "session=ext04-token; HttpOnly; Path=/"))
    }
  }

  @Test
  fun EXT04_expiresCommaPreservesSessionAuthenticationOnAndroidQuickJs() = runBlocking {
    withTimeout(20_000) {
      cookieCase(
        "EXT04-expires",
        listOf("prefs=1; Expires=Wed, 09 Jun 2027 10:18:14 GMT; Path=/", "session=ext04-token; HttpOnly; Path=/"),
      )
    }
  }

  private suspend fun directoryBudgetCase(
    caseId: String,
    directories: List<Pair<String, Int>>,
  ) {
    ExtensionDeviceFixtures(caseId).use { fixture ->
      val source = "extval_zip"
      val script = ExtensionDeviceFixtures.fixedSearch(source, "EXT01_ACCEPTED")
      val regular = fixture.archive(
        "regular-control",
        "validation.ext01",
        source,
        script,
        payloads = directories.map { (path, count) -> path.removeSuffix("/") + ".bin" to count },
      )
      val control = runCatching { JdrArchive.parse(regular) }
      fixture.record("regular-control", "exception=${control.exceptionOrNull()}")
      assertTrue(control.exceptionOrNull() is JdrFormatException, "Regular-file control must actually hit its existing budget")
      val archive = fixture.archive("directory-payload", "validation.ext01", source, script, payloads = directories)
      val inflated = fixture.inspectPayloads("directory-payload", archive)
      directories.forEach { (path, count) -> assertEquals(count.toLong(), inflated[path]) }
      val parsed = runCatching { JdrArchive.parse(archive) }
      val installed = runCatching { fixture.install(archive) }
      val search = if (installed.isSuccess) runCatching { fixture.invokeSource(source) } else null
      fixture.record(
        "directory-outcome",
        "payloads=$directories; parseAccepted=${parsed.isSuccess}; parseError=${parsed.exceptionOrNull()}; installed=${installed.isSuccess}; installError=${installed.exceptionOrNull()}; executed=${search?.getOrNull()}; executionError=${search?.exceptionOrNull()?.stackTraceToString()}",
      )
      assertTrue(parsed.exceptionOrNull() is JdrFormatException, "Actual Android parser accepted over-budget directory payloads")
      assertTrue(installed.exceptionOrNull() is ExtensionInstallException, "Over-budget directory payloads became an installed extension")
      assertTrue(fixture.manager.installed().isEmpty())
    }
  }

  private fun updateArchive(
    fixture: ExtensionDeviceFixtures,
    name: String,
    version: String,
    scriptName: String,
    title: String,
  ): ByteArray = fixture.archive(
    name,
    "validation.ext02",
    "extval_update",
    ExtensionDeviceFixtures.fixedSearch("extval_update", title),
    version,
    scriptName,
  )

  private suspend fun contentTypeCase(
    caseId: String,
    headerName: String,
    contentType: String,
  ) {
    ExtensionDeviceFixtures(caseId).use { fixture ->
      val body = "EXT03-原始正文"
      val server = fixture.server { request ->
        val correctType = request.headers["Content-Type"]?.substringBefore(';') == contentType.substringBefore(';')
        val correctBody = request.body?.utf8() == body
        MockResponse.Builder().code(if (correctType && correctBody) 200 else 415).body(
          buildJsonObject {
            put("receivedType", request.headers["Content-Type"])
            put("receivedBody", request.body?.utf8())
          }.toString(),
        ).build()
      }
      val url = server.url("/require-type").toString()
      val options = buildJsonObject {
        putJsonObject("headers") { put(headerName, contentType) }
        put("body", body)
        put("timeoutMs", 5000)
      }
      val direct = Json.parseToJsonElement(fixture.bridge("POST", url, options.toString())).jsonObject
      val sourceId = "extval_type"
      val script = """
        registerSource({id:'$sourceId',async search(){
          const response = await http.post(${ExtensionDeviceFixtures.quoted(url)}, $options);
          return [{id:'status',bookTitle:String(response.status),wireBody:response.body}];
        }});
      """.trimIndent()
      fixture.install(fixture.archive("source", "validation.ext03", sourceId, script))
      val actualJs = fixture.invokeSource(sourceId)
      fixture.record("type-outcome", "direct=$direct; javascript=$actualJs; expectedType=$contentType")
      assertEquals("200", searchTitle(actualJs), "The real Android QuickJS request reached the receiver with a wrong Content-Type")
      assertEquals(200, direct["status"]!!.jsonPrimitive.int)
    }
  }

  private suspend fun cookieCase(
    caseId: String,
    cookies: List<String>,
  ) {
    ExtensionDeviceFixtures(caseId).use { fixture ->
      val server = fixture.server { request ->
        when (request.url.encodedPath) {
          "/auth" -> MockResponse.Builder().body("auth").apply {
            cookies.forEach { addHeader("Set-Cookie", it) }
          }.build()
          "/protected" -> {
            val authenticated = request.headers["Cookie"]?.split(';')?.any { it.trim() == "session=ext04-token" } == true
            MockResponse.Builder().code(if (authenticated) 200 else 401)
              .body("observed-cookie=${request.headers["Cookie"]}").build()
          }
          else -> MockResponse.Builder().code(404).build()
        }
      }
      val authUrl = server.url("/auth").toString()
      val protectedUrl = server.url("/protected").toString()
      val auth = Json.parseToJsonElement(fixture.bridge("GET", authUrl, """{"timeoutMs":5000}""")).jsonObject
      val scalar = auth["headers"]!!.jsonObject["set-cookie"]?.jsonPrimitive?.content.orEmpty()
      val session = scalar.split(Regex("; *")).firstOrNull { it.startsWith("session=") }
        ?.removePrefix("session=").orEmpty()
      val options = buildJsonObject {
        putJsonObject("headers") { put("Cookie", "session=$session") }
        put("timeoutMs", 5000)
      }
      val direct = Json.parseToJsonElement(fixture.bridge("GET", protectedUrl, options.toString())).jsonObject
      val sourceId = "extval_cookie"
      val script = """
        registerSource({id:'$sourceId',async search(){
          const auth = await http.get(${ExtensionDeviceFixtures.quoted(authUrl)}, {timeoutMs:5000});
          var session = '';
          var setCookie = auth.headers['set-cookie'] || '';
          var parts = setCookie.split(/; */);
          for (var i = 0; i < parts.length; i++) {
            if (parts[i].indexOf('session=') === 0) {
              session = parts[i].substring('session='.length);
              break;
            }
          }
          const response = await http.get(${ExtensionDeviceFixtures.quoted(protectedUrl)}, {
            headers:{Cookie:'session=' + session},timeoutMs:5000
          });
          return [{id:'status',bookTitle:String(response.status),rawCookie:setCookie,session:session,wireBody:response.body}];
        }});
      """.trimIndent()
      fixture.install(fixture.archive("legacy-cookie-source", "validation.ext04", sourceId, script))
      val actualJs = fixture.invokeSource(sourceId)
      fixture.record(
        "cookie-outcome",
        "originalSetCookies=$cookies; scalar=$scalar; modelSession=$session; direct=$direct; javascript=$actualJs; consumer=unchanged-sample-semicolon-parser",
      )
      assertEquals("200", searchTitle(actualJs), "The Android source could not authenticate from the independent Set-Cookie response lines")
      assertEquals(200, direct["status"]!!.jsonPrimitive.int)
      assertEquals(cookies, (auth["setCookies"] as? kotlinx.serialization.json.JsonArray)?.map { it.jsonPrimitive.content })
    }
  }

  private fun searchTitle(result: String): String = SourceContract.parseSearchResults(result).single().title
}
