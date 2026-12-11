package voice.core.webdav

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import voice.core.data.backup.BookImportState
import voice.core.data.backup.ShelfBackupContributor
import voice.core.data.backup.ShelfBackupKind
import voice.core.data.backup.ShelfBackupRestore
import voice.core.data.repo.BookRepository
import voice.core.data.repo.ChapterRepo
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class WebDavBackupDeleteTest {
  private lateinit var server: MockWebServer
  private lateinit var config: WebDavServer
  private lateinit var target: MemoryDataStore<WebDavBackupTarget>
  private lateinit var servers: MemoryDataStore<List<WebDavServer>>
  private lateinit var resolver: WebDavCredentialResolver
  private lateinit var client: WebDavClient
  private lateinit var service: WebDavBackupService
  private lateinit var location: WebDavBackupLocation
  private val first = WebDavBackup.FILE_NAME
  private val second = WebDavBackup.fileName("second")
  private val deletionCondition = WebDavWriteCondition.MatchingEntityTag("\"listed-revision\"")

  @Before
  fun setUp() {
    server = MockWebServer()
    server.start()
    config = WebDavServer("nas", "NAS", server.url("/dav").toString(), "user", "")
    location = WebDavBackupLocation(config.id, config.name, config.baseUrl, server.url("/dav/backups").toString())
    target = MemoryDataStore(WebDavBackupTarget(config.id, location.folderUrl))
    servers = MemoryDataStore(listOf(config))
    resolver = mockk()
    every { resolver.byId(config.id) } returns WebDavCredentialResolver.Resolved(config, "secret")
    client = mockk()
    coEvery { client.listBackupResources(any(), any(), any()) } returns emptyList()
    coEvery { client.delete(any(), any(), any(), any()) } returns Unit
    service = service(client)
  }

  @After
  fun tearDown() {
    server.close()
  }

  @Test
  fun `explicit selection deletes only the selected ordinary backup files`() = runTest {
    val legacy = ".timbre-backup-旧设备 100%:v1.json"
    coEvery { client.listBackupResources(any(), any(), any()) } returns
      listOf(resource(first), resource(second), resource(legacy), resource(WebDavBackup.fileName("unselected")))

    val outcome = service.deleteBackups(setOf(first, legacy), location)
    val result = assertIs<WebDavBackupDeleteResult.Completed>(outcome, outcome.toString())

    assertEquals(setOf(first, legacy), result.deleted)
    assertTrue(result.failed.isEmpty())
    coVerify(exactly = 1) { client.delete(config, "secret", fileUrl(first), deletionCondition) }
    coVerify(exactly = 1) { client.delete(config, "secret", fileUrl(legacy), deletionCondition) }
    coVerify(exactly = 2) { client.delete(any(), any(), any(), any()) }
    coVerify(exactly = 0) { val _ = client.list(any(), any(), any()) }
  }

  @Test
  fun `unknown resource type cannot authorize a deletion even with a strong entity tag`() = runTest {
    coEvery { client.listBackupResources(any(), any(), any()) } returns listOf(resource(first).copy(isRegularFile = false))

    val result = assertIs<WebDavBackupDeleteResult.Completed>(service.deleteBackups(setOf(first), location))

    // Not a retryable failure: the listing cannot prove what this file is.
    assertEquals(setOf(first), result.unsupported)
    assertTrue(result.failed.isEmpty())
    assertTrue(result.deleted.isEmpty())
    coVerify(exactly = 0) { client.delete(any(), any(), any(), any()) }
  }

  @Test
  fun `missing weak or malformed entity tags retain the selected ordinary file`() = runTest {
    for (tag in listOf(null, "", "W/\"revision\"", "*", "\"bad\"quote\"")) {
      coEvery { client.listBackupResources(any(), any(), any()) } returns listOf(resource(first).copy(entityTag = tag))

      val result = assertIs<WebDavBackupDeleteResult.Completed>(service.deleteBackups(setOf(first), location))

      // A conditional delete is impossible, so this is unsupported rather than failed:
      // retrying cannot help until the server reports a strong validator.
      assertEquals(setOf(first), result.unsupported, "entityTag=$tag")
      assertTrue(result.failed.isEmpty(), "entityTag=$tag")
      assertTrue(result.deleted.isEmpty(), "entityTag=$tag")
    }
    coVerify(exactly = 0) { client.delete(any(), any(), any(), any()) }
  }

  @Test
  fun `entity tag mismatch reports the selected file as failed without a retry`() = runTest {
    coEvery { client.listBackupResources(any(), any(), any()) } returns listOf(resource(first))
    coEvery { client.delete(config, "secret", fileUrl(first), deletionCondition) } throws WebDavException.Http(412, fileUrl(first))

    val result = assertIs<WebDavBackupDeleteResult.Completed>(service.deleteBackups(setOf(first), location))

    assertEquals(setOf(first), result.failed)
    assertTrue(result.deleted.isEmpty())
    coVerify(exactly = 1) { client.delete(config, "secret", fileUrl(first), deletionCondition) }
    coVerify(exactly = 1) { client.delete(any(), any(), any(), any()) }
  }

  @Test
  fun `staging files left by an interrupted upload are listed and deletable`() = runTest {
    val staging = ".timbre-0f8fad5b-d9cb-469f-a165-70867728950e.upload"
    coEvery { client.listBackupResources(any(), any(), any()) } returns listOf(
      resource(first),
      resource(staging),
    )

    val items = assertIs<WebDavBackupListResult.Success>(service.backups()).items
    // The cleanup screen sees it so its space can be reclaimed.
    assertEquals(setOf(first, staging), items.map { it.fileName }.toSet())
    assertTrue(items.single { it.fileName == staging }.isStaging)
    // A backup or restore flow must not offer it: it is not a readable backup.
    assertEquals(listOf(first), assertIs<WebDavBackupListResult.Success>(service.backups()).restorable.map { it.fileName })

    val result = assertIs<WebDavBackupDeleteResult.Completed>(service.deleteBackups(setOf(staging), location))

    assertEquals(setOf(staging), result.deleted)
    coVerify(exactly = 1) { client.delete(config, "secret", fileUrl(staging), deletionCondition) }
  }

  @Test
  fun `staging file names that are not uuid shaped are rejected`() = runTest {
    for (name in listOf(".timbre-.upload", ".timbre-x.upload", ".timbre-../.upload", ".timbre-a b.upload")) {
      assertIs<WebDavBackupDeleteResult.Failure>(service.deleteBackups(setOf(name), location), name)
    }
    coVerify(exactly = 0) { val _ = client.listBackupResources(any(), any(), any()) }
  }

  @Test
  fun `a staging file cannot be read as a backup`() = runTest {
    val staging = ".timbre-0f8fad5b-d9cb-469f-a165-70867728950e.upload"
    coEvery { client.listBackupResources(any(), any(), any()) } returns listOf(resource(staging))

    // Deletable, because the cleanup screen has to reclaim its space ...
    val deleted = assertIs<WebDavBackupDeleteResult.Completed>(service.deleteBackups(setOf(staging), location))
    assertEquals(setOf(staging), deleted.deleted)

    // ... but never readable: it holds a partial upload, not a backup document.
    val read = service.readFile(staging, location)
    assertIs<WebDavBackupReadResult.Failure>(read)
  }

  @Test
  fun `empty selection completes without a listing or deletion`() = runTest {
    val result = assertIs<WebDavBackupDeleteResult.Completed>(service.deleteBackups(emptySet(), location))

    assertTrue(result.deleted.isEmpty())
    assertTrue(result.failed.isEmpty())
    coVerify(exactly = 0) { val _ = client.listBackupResources(any(), any(), any()) }
    coVerify(exactly = 0) { client.delete(any(), any(), any(), any()) }
  }

  @Test
  fun `invalid names reject the entire selection before any network operation`() = runTest {
    val invalid = listOf(
      "*", "ordinary.json", "", ".timbre-backup-.json", "../$first", ".timbre-backup-../outside.json",
      ".timbre-backup-..\\outside.json", ".timbre-backup-%2foutside.json", ".timbre-backup-%252foutside.json",
      ".timbre-backup-%252e%252e%255coutside.json", ".timbre-backup-a\u0000.json", ".timbre-backup-a\n.json",
      ".timbre-backup-a\u007f.json",
    )
    for (fileName in invalid) {
      assertIs<WebDavBackupDeleteResult.Failure>(service.deleteBackups(setOf(first, fileName), location), fileName)
    }

    coVerify(exactly = 0) { val _ = client.listBackupResources(any(), any(), any()) }
    coVerify(exactly = 0) { client.delete(any(), any(), any(), any()) }
  }

  @Test
  fun `path validation preserves literal percents while rejecting nested path escapes`() {
    for (segment in listOf(
      "旧设备 100%:v1",
      "%",
      "%2",
      "%zz",
      "100%25%3Av1",
      "a+b",
      "old%25%zz",
    )) {
      assertTrue(isSafeBackupPathSegment(segment), segment)
    }
    for (segment in listOf(
      ".", "..", "%2e%2e", "%252e%252e", "a%2fb", "a%252fb", "100%%2f", "a%255cb",
      "%00", "%2500", "%7f", "%257f", "a\\b", "a\u0000b", "a\u007fb",
    )) {
      assertFalse(isSafeBackupPathSegment(segment), segment)
    }
  }

  @Test
  fun `unlisted names and collections are retained and reported as unsupported`() = runTest {
    coEvery { client.listBackupResources(any(), any(), any()) } returns listOf(resource(first, directory = true))

    val result = assertIs<WebDavBackupDeleteResult.Completed>(service.deleteBackups(setOf(first, second), location))

    assertTrue(result.deleted.isEmpty())
    assertEquals(setOf(first, second), result.unsupported)
    coVerify(exactly = 0) { client.delete(any(), any(), any(), any()) }
  }

  @Test
  fun `listing URL and direct parent are authoritative instead of display name`() = runTest {
    val resources = listOf(
      resource(first).copy(url = server.url("/dav/elsewhere/$first").toString()),
      resource(first).copy(url = server.url("/dav/backups-other/$first").toString()),
      resource(first).copy(url = server.url("/dav/backups/nested/$first").toString()),
      resource(first).copy(url = "https://foreign.example/dav/backups/$first"),
      resource(first).copy(url = fileUrl(first) + "?other=1"),
      resource(first).copy(url = fileUrl(first) + "#fragment"),
      resource(first).copy(url = location.folderUrl + "/../backups/$first"),
      resource(first).copy(url = location.folderUrl + "/%2e%2e/backups/$first"),
      resource(first).copy(url = location.folderUrl + "/%252e%252e/backups/$first"),
      resource(first).copy(url = location.folderUrl + "/.timbre-backup-a%2fb.json"),
      resource(first).copy(url = location.folderUrl + "/ordinary.json", name = first),
    )
    for (resource in resources) {
      coEvery { client.listBackupResources(any(), any(), any()) } returns listOf(resource)
      val result = assertIs<WebDavBackupDeleteResult.Completed>(service.deleteBackups(setOf(first), location))
      // The listing entry cannot be tied to this exact file, so no safe delete is possible.
      assertEquals(setOf(first), result.unsupported, resource.url)
      assertTrue(result.deleted.isEmpty(), resource.url)
    }

    coVerify(exactly = 0) { client.delete(any(), any(), any(), any()) }
  }

  @Test
  fun `duplicate listing entries cannot authorize deletion`() = runTest {
    for (entries in listOf(
      listOf(resource(first), resource(first)),
      listOf(resource(first), resource(first, directory = true)),
      listOf(resource(first), resource(first, directory = true).copy(url = fileUrl(first) + "/")),
    )) {
      coEvery { client.listBackupResources(any(), any(), any()) } returns entries
      val result = assertIs<WebDavBackupDeleteResult.Completed>(service.deleteBackups(setOf(first), location))
      // Ambiguous listing entries cannot authorize a delete.
      assertEquals(setOf(first), result.unsupported)
      assertTrue(assertIs<WebDavBackupListResult.Success>(service.backups()).items.isEmpty())
    }
    coVerify(exactly = 0) { client.delete(any(), any(), any(), any()) }
  }

  @Test
  fun `every deletion uses a fresh listing instead of the UI snapshot`() = runTest {
    coEvery { client.listBackupResources(any(), any(), any()) } returnsMany listOf(listOf(resource(first)), emptyList())
    assertEquals(listOf(first), assertIs<WebDavBackupListResult.Success>(service.backups()).items.map { it.fileName })

    val result = assertIs<WebDavBackupDeleteResult.Completed>(service.deleteBackups(setOf(first), location))

    // The fresh listing no longer carries the file, so it cannot be proven deletable.
    assertEquals(setOf(first), result.unsupported)
    coVerify(exactly = 2) { val _ = client.listBackupResources(any(), any(), any()) }
    coVerify(exactly = 0) { client.delete(any(), any(), any(), any()) }
  }

  @Test
  fun `individual failures keep their names and do not stop the remaining selection`() = runTest {
    val third = WebDavBackup.fileName("third")
    coEvery { client.listBackupResources(any(), any(), any()) } returns listOf(resource(first), resource(second), resource(third))
    coEvery { client.delete(config, "secret", fileUrl(second), deletionCondition) } throws IOException("offline")

    val result = assertIs<WebDavBackupDeleteResult.Completed>(service.deleteBackups(linkedSetOf(first, second, third), location))

    assertEquals(setOf(first, third), result.deleted)
    assertEquals(setOf(second), result.failed)
    coVerify(exactly = 3) { client.delete(any(), any(), any(), any()) }
  }

  @Test
  fun `listing failure performs no deletions`() = runTest {
    coEvery { client.listBackupResources(any(), any(), any()) } throws IOException("offline")

    assertIs<WebDavBackupDeleteResult.Failure>(service.deleteBackups(setOf(first), location))

    coVerify(exactly = 0) { client.delete(any(), any(), any(), any()) }
  }

  @Test
  fun `changed expected server or folder prevents any listing`() = runTest {
    for (expected in listOf(
      location.copy(serverId = "other"),
      location.copy(serverBaseUrl = "https://other.example/dav"),
      location.copy(folderUrl = server.url("/dav/other").toString()),
    )) {
      assertIs<WebDavBackupDeleteResult.TargetChanged>(service.deleteBackups(setOf(first), expected))
    }

    coVerify(exactly = 0) { val _ = client.listBackupResources(any(), any(), any()) }
    coVerify(exactly = 0) { client.delete(any(), any(), any(), any()) }
  }

  @Test
  fun `missing server folder and credentials return their explicit outcomes`() = runTest {
    servers.updateData { emptyList() }
    assertIs<WebDavBackupDeleteResult.NoServer>(service.deleteBackups(setOf(first), location))
    servers.updateData { listOf(config) }
    target.updateData { WebDavBackupTarget() }
    assertIs<WebDavBackupDeleteResult.NoFolder>(service.deleteBackups(setOf(first), location))
    target.updateData { WebDavBackupTarget(config.id, location.folderUrl) }
    every { resolver.byId(config.id) } returns null
    assertIs<WebDavBackupDeleteResult.NoServer>(service.deleteBackups(setOf(first), location))

    coVerify(exactly = 0) { val _ = client.listBackupResources(any(), any(), any()) }
    coVerify(exactly = 0) { client.delete(any(), any(), any(), any()) }
  }

  @Test
  fun `invalid configured folder never reaches the network`() = runTest {
    for (folder in listOf(
      "https://foreign.example/dav/backups", server.url("/outside").toString(),
      location.folderUrl + "/../../outside", location.folderUrl + "/%2e%2e/../outside",
      location.folderUrl + "/%252e%252e/%252e%252e/outside", location.folderUrl + "/%2foutside",
      location.folderUrl + "?outside=1", location.folderUrl + "#fragment",
      location.folderUrl.replace("://", "://user:password@"),
    )) {
      target.updateData { WebDavBackupTarget(config.id, folder) }
      assertIs<WebDavBackupDeleteResult.NoFolder>(service.deleteBackups(setOf(first), location.copy(folderUrl = folder)), folder)
    }

    coVerify(exactly = 0) { val _ = client.listBackupResources(any(), any(), any()) }
    coVerify(exactly = 0) { client.delete(any(), any(), any(), any()) }
  }

  @Test
  fun `folder change while listing prevents the first deletion`() = runTest {
    coEvery { client.listBackupResources(any(), any(), any()) } coAnswers {
      target.updateData { it.copy(folderUrl = server.url("/dav/other").toString()) }
      listOf(resource(first))
    }

    assertIs<WebDavBackupDeleteResult.TargetChanged>(service.deleteBackups(setOf(first), location))

    coVerify(exactly = 0) { client.delete(any(), any(), any(), any()) }
  }

  @Test
  fun `batch rechecks the configured folder before each deletion`() = runTest {
    coEvery { client.listBackupResources(any(), any(), any()) } returns listOf(resource(first), resource(second))
    coEvery { client.delete(config, "secret", fileUrl(first), deletionCondition) } coAnswers {
      val _ = target.updateData { it.copy(folderUrl = server.url("/dav/other").toString()) }
    }

    assertIs<WebDavBackupDeleteResult.TargetChanged>(service.deleteBackups(linkedSetOf(first, second), location))

    coVerify(exactly = 1) { client.delete(config, "secret", fileUrl(first), deletionCondition) }
    coVerify(exactly = 0) { client.delete(config, "secret", fileUrl(second), deletionCondition) }
  }

  @Test
  fun `same server ID with a changed base URL stops the rest of the batch`() = runTest {
    coEvery { client.listBackupResources(any(), any(), any()) } returns listOf(resource(first), resource(second))
    coEvery { client.delete(config, "secret", fileUrl(first), deletionCondition) } coAnswers {
      val _ = servers.updateData { listOf(config.copy(baseUrl = server.url("/different").toString())) }
    }

    assertIs<WebDavBackupDeleteResult.TargetChanged>(service.deleteBackups(linkedSetOf(first, second), location))

    coVerify(exactly = 1) { client.delete(any(), any(), any(), any()) }
  }

  @Test
  fun `cancellation is propagated and releases the operation mutex`() = runTest {
    coEvery { client.listBackupResources(any(), any(), any()) } returns listOf(resource(first))
    coEvery { client.delete(any(), any(), any(), any()) } throws CancellationException("cancelled")

    assertFailsWith<CancellationException> { service.deleteBackups(setOf(first), location) }
    assertIs<WebDavBackupDeleteResult.Completed>(service.deleteBackups(emptySet(), location))
  }

  @Test
  fun `deletion waits for an in-flight upload before listing or changing files`() = runTest {
    val uploadStarted = CompletableDeferred<Unit>()
    val releaseUpload = CompletableDeferred<Unit>()
    coEvery { client.putAtomically(any(), any(), any(), any(), any(), any(), any()) } coAnswers {
      uploadStarted.complete(Unit)
      releaseUpload.await()
    }
    every { client.invalidateBackupListingsForServer(any()) } returns Unit
    coEvery { client.listBackupResources(any(), any(), any()) } returns listOf(resource(first))
    val draft = WebDavBackupDraft(byteArrayOf(1), 1, 0, "fingerprint", "install")
    val uploading = async { service.upload(draft, null) }
    uploadStarted.await()
    val deleting = async { service.deleteBackups(setOf(first), location) }
    runCurrent()
    coVerify(exactly = 0) { val _ = client.listBackupResources(any(), any(), any()) }
    coVerify(exactly = 0) { client.delete(any(), any(), any(), any()) }

    releaseUpload.complete(Unit)

    assertIs<WebDavBackupResult.Success>(uploading.await())
    assertEquals(setOf(first), assertIs<WebDavBackupDeleteResult.Completed>(deleting.await()).deleted)
  }

  @Test
  fun `deletion waits for an in-flight restore before listing or changing files`() = runTest {
    val restoreStarted = CompletableDeferred<Unit>()
    val releaseRestore = CompletableDeferred<Unit>()
    val contributor = mockk<ShelfBackupContributor>()
    every { contributor.id } returns "settings"
    every { contributor.kind } returns ShelfBackupKind.Settings
    every { contributor.restoreAfterBooks } returns false
    coEvery { contributor.restore(any(), any(), any(), any()) } coAnswers {
      restoreStarted.complete(Unit)
      releaseRestore.await()
      ShelfBackupRestore(restored = 1, total = 1)
    }
    coEvery { client.listBackupResources(any(), any(), any()) } returns listOf(resource(first))
    val payload = WebDavBackup(createdAt = "", books = emptyList(), extras = mapOf("settings" to JsonPrimitive(true)))
    val snapshot = WebDavBackupSnapshot(null, "NAS", "", null, false, emptyList(), true, payload)
    val coordinated = WebDavBackupService(
      client,
      resolver,
      mockk<BookRepository>(),
      mockk<ChapterRepo>(),
      mockk<BookImportState>(),
      servers,
      target,
      setOf(contributor),
      emptySet(),
      emptySet(),
      emptySet(),
    )
    val restoring = async { coordinated.restore(snapshot, WebDavBackupScope(books = null, settings = true)) }
    restoreStarted.await()
    val deleting = async { coordinated.deleteBackups(setOf(first), location) }
    runCurrent()
    coVerify(exactly = 0) { val _ = client.listBackupResources(any(), any(), any()) }
    coVerify(exactly = 0) { client.delete(any(), any(), any(), any()) }

    releaseRestore.complete(Unit)

    assertIs<WebDavRestoreResult.Success>(restoring.await())
    assertEquals(setOf(first), assertIs<WebDavBackupDeleteResult.Completed>(deleting.await()).deleted)
  }

  @Test
  fun `real transport lists freshly and treats a vanished selected file as deleted`() = runTest {
    server.enqueue(listing("/dav/backups/$first"))
    server.enqueue(response(404))

    val result = assertIs<WebDavBackupDeleteResult.Completed>(service(WebDavClient()).deleteBackups(setOf(first), location))

    assertEquals(setOf(first), result.deleted)
    assertTrue(result.failed.isEmpty())
    val listing = takeRequest()
    assertEquals("PROPFIND", listing.method)
    assertEquals("/dav/backups/", listing.url.encodedPath)
    assertEquals("1", listing.headers["Depth"])
    assertEquals("no-cache", listing.headers["Cache-Control"])
    val deletion = takeRequest()
    assertEquals("DELETE", deletion.method)
    assertEquals("/dav/backups/$first", deletion.url.encodedPath)
    assertEquals("no-cache", deletion.headers["Cache-Control"])
    assertEquals(deletionCondition.value, deletion.headers["If-Match"])
    assertEquals(2, server.requestCount)
  }

  @Test
  fun `foreign absolute href host scheme port and userinfo cannot authorize a local deletion`() = runTest {
    val file = server.url("/dav/backups/$first")
    val foreign = listOf(
      "https://foreign.example/dav/backups/$first",
      file.newBuilder().scheme("https").build().toString(),
      file.newBuilder().port(if (file.port == 65535) 65534 else file.port + 1).build().toString(),
      file.newBuilder().username("other").password("synthetic").build().toString(),
    )
    val real = service(WebDavClient())
    for (href in foreign) {
      server.enqueue(listing(href))
      assertIs<WebDavBackupDeleteResult.Failure>(real.deleteBackups(setOf(first), location), href)
      assertEquals("PROPFIND", takeRequest().method)
    }
    assertEquals(foreign.size, server.requestCount)
  }

  @Test
  fun `same origin absolute relative and encoded legacy names delete their exact child URL`() = runTest {
    val names = listOf(first, second, ".timbre-backup-旧设备 100%:v1.json")
    val hrefs = listOf(fileUrl(first), second, fileUrl(names.last()).removePrefix(server.url("/").toString().trimEnd('/')))
    val real = service(WebDavClient())
    for ((name, href) in names.zip(hrefs)) {
      server.enqueue(listing(href))
      server.enqueue(response(204))
      val outcome = real.deleteBackups(setOf(name), location)
      val result = assertIs<WebDavBackupDeleteResult.Completed>(outcome, "$name: $outcome")
      assertEquals(setOf(name), result.deleted)
      assertEquals("PROPFIND", takeRequest().method)
      val deletion = takeRequest()
      assertEquals("DELETE", deletion.method)
      assertEquals(fileUrl(name), deletion.url.toString())
    }
    assertEquals(6, server.requestCount)
  }

  @Test
  fun `raw traversal protocol relative and query hrefs fail before deletion`() = runTest {
    val real = service(WebDavClient())
    val invalid = listOf(
      "//foreign.example/dav/backups/$first",
      "/dav/backups/../backups/$first",
      "/dav/backups/%2e%2e/backups/$first",
      "/dav/backups/%252e%252e/backups/$first",
      "/dav/backups/$first?other=1",
      "/dav/backups/$first#fragment",
      "/dav/backups/.timbre-backup-a%2fb.json",
    )
    for (href in invalid) {
      server.enqueue(listing(href))
      assertIs<WebDavBackupDeleteResult.Failure>(real.deleteBackups(setOf(first), location), href)
      assertEquals("PROPFIND", takeRequest().method)
    }
    assertEquals(invalid.size, server.requestCount)
  }

  @Test
  fun `listing redirects are refused without following them`() = runTest {
    server.enqueue(MockResponse.Builder().code(302).setHeader("Location", "/dav/elsewhere/").build())

    assertIs<WebDavBackupDeleteResult.Failure>(service(WebDavClient()).deleteBackups(setOf(first), location))

    assertEquals("PROPFIND", takeRequest().method)
    assertEquals(1, server.requestCount)
  }

  @Test
  fun `delete redirects and multistatus are failures without following or false success`() = runTest {
    val real = WebDavClient()
    for (code in listOf(301, 302, 307, 308, 202, 207, 500)) {
      server.enqueue(MockResponse.Builder().code(code).setHeader("Location", "/dav/other").build())

      val error = assertFailsWith<WebDavException.Http> { real.delete(config, "secret", fileUrl(first), deletionCondition) }

      assertEquals(code, error.code)
      assertEquals("DELETE", takeRequest().method)
    }
    assertEquals(7, server.requestCount)
  }

  @Test
  fun `deletion invalidates cached directory listings including on failure`() = runTest {
    val real = WebDavClient()
    for (code in listOf(204, 500)) {
      server.enqueue(listing("/dav/backups/$first"))
      server.enqueue(response(code))
      server.enqueue(listing("/dav/backups/$second"))
      real.invalidateListingsForServer(config.id)
      assertEquals(first, real.list(config, "secret", location.folderUrl).single().name)
      if (code == 204) {
        real.delete(config, "secret", fileUrl(first), deletionCondition)
      } else {
        assertFailsWith<WebDavException.Http> { real.delete(config, "secret", fileUrl(first), deletionCondition) }
      }
      assertEquals(second, real.list(config, "secret", location.folderUrl).single().name)
      assertEquals("PROPFIND", takeRequest().method)
      assertEquals("DELETE", takeRequest().method)
      assertEquals("PROPFIND", takeRequest().method)
    }
    assertEquals(6, server.requestCount)
  }

  private fun service(transport: WebDavClient): WebDavBackupService = WebDavBackupService(
    transport,
    resolver,
    mockk<BookRepository>(),
    mockk<ChapterRepo>(),
    mockk<BookImportState>(),
    servers,
    target,
    emptySet(),
    emptySet(),
    emptySet(),
    emptySet(),
  )

  private fun resource(
    fileName: String,
    directory: Boolean = false,
  ): WebDavResource = WebDavResource(
    url = fileUrl(fileName),
    name = "display name is not authoritative",
    isDirectory = directory,
    contentLength = 12,
    lastModified = 1,
    entityTag = deletionCondition.value,
    isRegularFile = !directory,
  )

  private fun fileUrl(fileName: String): String = server.url("/dav/backups/").newBuilder().addPathSegment(fileName).build().toString()

  private fun listing(href: String): MockResponse = MockResponse.Builder().code(207).body(
    """<d:multistatus xmlns:d="DAV:"><d:response><d:href>$href</d:href><d:propstat><d:prop><d:resourcetype/><d:getetag>&quot;listed-revision&quot;</d:getetag><d:getcontentlength>12</d:getcontentlength></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>""",
  ).build()

  private fun response(code: Int): MockResponse = MockResponse.Builder().code(code).build()

  private fun takeRequest(): mockwebserver3.RecordedRequest = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS))
}
