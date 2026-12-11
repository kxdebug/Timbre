package voice.app

import android.app.Application
import android.util.Base64
import android.util.Log
import androidx.media3.datasource.DataSpec
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.webdav.WebDavBookSource
import voice.core.webdav.WebDavException
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class WebDavRegressionDeviceTest {
  private lateinit var owner: Application
  private lateinit var fixture: WebDavDeviceFixture

  @Before
  fun setUp() {
    owner = ApplicationProvider.getApplicationContext()
    assertEquals(WebDavDeviceFixture.VALIDATION_PACKAGE, owner.packageName)
    val directory = File(owner.cacheDir, "audit-webdav-${UUID.randomUUID()}")
    assertTrue(directory.mkdirs())
    fixture = WebDavDeviceFixture(owner, directory)
  }

  @After
  fun tearDown() {
    if (::fixture.isInitialized) fixture.close()
  }

  @Test
  fun wdT03ActualKeystoreFailurePreservesMappingAndFailsExplicitBrowse(): Unit = runBlocking(Dispatchers.IO) {
    val remembered = listOf("${fixture.config.baseUrl}/book/")
    fixture.sources.updateData { listOf(root(remembered)) }
    val cipher = Base64.decode(fixture.config.encryptedPassword, Base64.NO_WRAP)
    cipher[cipher.lastIndex] = (cipher.last().toInt() xor 1).toByte()
    val corrupted = Base64.encodeToString(cipher, Base64.NO_WRAP)
    assertEquals(null, fixture.secrets.decrypt(corrupted))
    fixture.servers.updateData { listOf(fixture.config.copy(encryptedPassword = corrupted)) }
    fixture.resolver.invalidate()
    val library = fixture.library()
    val outcome = runCatching { library.list(fixture.config.id, fixture.config.baseUrl) }
    val mappings = library.bookSources().first()
    record("WD-T03", "androidKeystoreRejectedCorruption=true; failure=${outcome.exceptionOrNull()?.javaClass?.name}; mappings=$mappings")
    assertTrue(outcome.exceptionOrNull() is WebDavException.Auth)
    assertEquals(listOf(root(remembered)), mappings)
    assertTrue(fixture.server.requests.isEmpty())
  }

  @Test
  fun wdT04Dav503CannotErasePersistedMapping(): Unit = runBlocking(Dispatchers.IO) {
    val remembered = listOf("${fixture.config.baseUrl}/book/")
    fixture.sources.updateData { listOf(root(remembered)) }
    fixture.server.reply = {
      WebDavDeviceReply(
        207,
        "<d:multistatus xmlns:d=\"DAV:\"><d:response><d:href>/dav/</d:href><d:status>HTTP/1.1 503 Service Unavailable</d:status></d:response></d:multistatus>",
      )
    }
    val transport = runCatching { fixture.client.list(fixture.config, WebDavDeviceFixture.PASSWORD, fixture.config.baseUrl) }
    fixture.client.invalidateListingsForServer(fixture.config.id)
    val mappings = fixture.library().bookSources().first()
    record("WD-T04", "transportFailure=${transport.exceptionOrNull()?.javaClass?.name}; mappings=$mappings")
    assertTrue(transport.isFailure, "An individual DAV failure inside HTTP 207 must fail the listing")
    assertEquals(listOf(root(remembered)), mappings)
    assertEquals(1, fixture.server.requests.size, "Reading persisted mappings must not enumerate remote directories")
  }

  @Test
  fun wdT05WrongRangeCannotBeRead(): Unit = runBlocking(Dispatchers.IO) {
    val content = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz--"
    fixture.server.reply = {
      WebDavDeviceReply(206, content.take(10), mapOf("Content-Range" to "bytes 0-9/${content.length}"))
    }
    val url = "${fixture.config.baseUrl}/range.mp3"
    val outcome = runCatching {
      readWebDavDeviceBytes(
        fixture.dataSourceFactory(),
        DataSpec.Builder().setUri(url).setPosition(40).setLength(10).build(),
      )
    }
    val requests = fixture.server.requests.toList()
    record(
      "WD-T05",
      "requestedRange=${requests.singleOrNull()?.headers?.get(
        "range",
      )}; authPresent=${requests.singleOrNull()?.headers?.containsKey(
        "authorization",
      )}; failure=${outcome.exceptionOrNull()?.javaClass?.name}; returned=${outcome.getOrNull()?.decodeToString()}",
    )
    assertEquals("bytes=40-49", requests.single().headers["range"])
    assertTrue(requests.single().headers.containsKey("authorization"))
    assertTrue(outcome.exceptionOrNull() is IOException, "Wrong Content-Range must fail the read")
  }

  @Test
  fun wdT07ServerMigrationRetargetsMappingAndPreservesLegacyExclusions(): Unit = runBlocking(Dispatchers.IO) {
    val oldBase = fixture.config.baseUrl
    val newBase = "${fixture.server.origin}/moved-dav"
    fixture.sources.updateData {
      listOf(root(listOf("$oldBase/kept/")).copy(excludedUrls = listOf("$oldBase/removed")))
    }
    fixture.library().saveServer(
      name = fixture.config.name,
      baseUrl = newBase,
      username = fixture.config.username,
      password = null,
      trustAllCertificates = false,
      existingId = fixture.config.id,
    )
    val mapping = fixture.library().bookSources().first().single()
    record("WD-T07", "migrations=${fixture.migrations}; mapping=$mapping")
    assertEquals(listOf(oldBase to newBase), fixture.migrations.toList())
    assertEquals(newBase, mapping.url)
    assertEquals(listOf("$newBase/kept/"), mapping.lastExpandedUrls)
    assertEquals(listOf("$newBase/removed"), mapping.excludedUrls)
    assertTrue(fixture.server.requests.isEmpty(), "Address migration must not enumerate mapped directories")
  }

  private fun root(remembered: List<String>): WebDavBookSource = WebDavBookSource(
    serverId = fixture.config.id,
    url = fixture.config.baseUrl,
    displayName = "Device regression library",
    mode = WebDavBookSource.Mode.LibraryRoot,
    lastExpandedUrls = remembered,
  )

  private fun record(
    id: String,
    observation: String,
  ) {
    val evidence = File(owner.filesDir, "audit-evidence").apply { mkdirs() }
    val message = "caseDirectory=${fixture.directory.absolutePath}; $observation; serverErrors=${fixture.server.errors}"
    File(evidence, "$id.txt").writeText(message)
    Log.i("AuditWebDav", "$id: $message")
  }
}
