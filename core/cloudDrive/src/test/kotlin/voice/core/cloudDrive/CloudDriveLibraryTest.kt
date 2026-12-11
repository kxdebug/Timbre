package voice.core.cloudDrive

import androidx.datastore.core.DataStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.runner.RunWith
import voice.core.data.toUri
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class CloudDriveLibraryTest {
  private val provider = FakeProvider()
  private val store = MemoryStore()
  private val library = CloudDriveLibrary(setOf(provider), store, PlainSecrets)
  private val root = CloudDriveEntry("folder", "书库", true)

  @Test
  fun stableIdsAndSecretsStaySeparate() = runTest {
    val account = library.login("quark", "cookie")
    val first = library.bookId(account.id, "file")
    val _ = library.login("quark", "renewed")
    assertEquals(first, library.bookId(account.id, "file"))
    assertFalse(first.value.contains("cookie"))
    assertFalse(account.toString().contains("cookie"))
    assertNotEquals(first, library.bookId("quark:other", "file"))
    assertEquals("file", CloudDriveUri.parse(first.toUri())?.fileId)
  }

  @Test
  fun mappingsDoNotListAndRemovingOnePreservesMetadata() = runTest {
    val account = library.login("quark", "cookie")
    provider.fail = true
    library.mapFolder(account.id, root)
    library.mapFolder(account.id, root.copy(name = "Renamed"))
    assertEquals("Renamed", library.mappings().first().single().entry.name)
    library.removeMapping(account.id, root.id)
    assertTrue(library.mappings().first().isEmpty())
    assertEquals("Renamed", library.metadata(library.bookId(account.id, root.id).toUri())?.name)
  }

  @Test
  fun legacyDirectorySourcesBecomeMappingsWithoutListingAndStayRemoved() = runTest {
    val account = library.login("quark", "cookie")
    // a store written by a version that still registered sources
    store.value.value = store.value.value.copy(
      sources = listOf(CloudDriveSource(account.id, "quark", root)),
    )
    provider.fail = true
    assertEquals(root, library.mappings().first().single().entry)
    library.removeMapping(account.id, root.id)
    assertTrue(library.mappings().first().isEmpty())
    assertTrue(store.value.value.sources.isEmpty())
  }

  @Test
  fun logoutKeepsSourcesButRefusesCachedStreams() = runTest {
    val account = library.login("quark", "cookie")
    library.mapFolder(account.id, root)
    val uri = library.bookId(account.id, "file").toUri()
    val _ = library.resolve(uri)
    val _ = library.resolve(uri)
    assertEquals(1, provider.resolutions)
    val _ = library.resolve(uri, forceRefresh = true)
    assertEquals(2, provider.resolutions)
    library.logout(account.id)
    assertTrue(library.accounts().first().isEmpty())
    assertFailsWith<CloudDriveAuthenticationException> { library.resolve(uri) }
  }

  @Test
  fun nestedListingFailurePropagatesInsteadOfBecomingEmptyDirectory() = runTest {
    val account = library.login("quark", "cookie")
    library.mapFolder(account.id, root)
    val document = CloudDriveDocumentHandler(library).create(library.bookId(account.id, root.id).toUri())
    provider.fail = true
    assertFailsWith<IOException> { document.children() }
    assertTrue(document.error != null)
  }

  @Test
  fun switchingAccountsWaitsForInFlightResolutionAndRevokesItsCachedStream() = runTest {
    val previous = library.login("quark", "old-cookie")
    val previousUri = library.bookId(previous.id, "file").toUri()
    val resolving = CompletableDeferred<Unit>()
    val releaseResolution = CompletableDeferred<Unit>()
    provider.beforeResolve = {
      resolving.complete(Unit)
      releaseResolution.await()
    }
    val oldResolution = async(Dispatchers.Default) { library.resolve(previousUri) }
    resolving.await()
    provider.loginAccountId = "other"
    val loginValidated = CompletableDeferred<Unit>()
    provider.loginValidated = loginValidated
    val replacement = async(Dispatchers.Default) { library.login("quark", "new-cookie") }
    try {
      loginValidated.await()
      // Library operations use Dispatchers.IO; a real-clock timeout observes the
      // blocked commit without advancing runTest's virtual clock past the IO work.
      val prematurelyCommitted = withContext(Dispatchers.Default) {
        withTimeoutOrNull(300) { replacement.await() }
      }
      assertEquals(null, prematurelyCommitted)
      assertEquals(listOf(previous.id), library.accounts().first().map { it.id })
    } finally {
      releaseResolution.complete(Unit)
    }
    assertEquals("old-cookie", oldResolution.await().headers["Cookie"])
    val current = replacement.await()
    provider.beforeResolve = null
    assertEquals(listOf(current.id), library.accounts().first().map { it.id })
    assertFailsWith<CloudDriveAuthenticationException> { library.resolve(previousUri) }
    assertEquals("new-cookie", library.resolve(library.bookId(current.id, "file").toUri()).headers["Cookie"])
  }

  @Test
  fun listingCookieRotationInvalidatesPreviouslyResolvedStream() = runTest {
    val account = library.login("quark", "old-cookie")
    val uri = library.bookId(account.id, "file").toUri()
    assertEquals("old-cookie", library.resolve(uri).headers["Cookie"])
    provider.listingCookie = "rotated-cookie"
    val _ = library.browse(account.id, "0")
    assertEquals("rotated-cookie", library.resolve(uri).headers["Cookie"])
    assertEquals(2, provider.resolutions)
    assertEquals("rotated-cookie", PlainSecrets.decrypt(library.accounts().first().single().encryptedCookie))
    val _ = library.resolve(uri)
    assertEquals(2, provider.resolutions)
  }

  @Test
  fun resolvingAnotherFileWithRotatedCookieInvalidatesOlderStreams() = runTest {
    val account = library.login("quark", "old-cookie")
    val firstUri = library.bookId(account.id, "first").toUri()
    val secondUri = library.bookId(account.id, "second").toUri()
    val _ = library.resolve(firstUri)
    provider.resolutionCookie = "rotated-cookie"
    assertEquals("rotated-cookie", library.resolve(secondUri).headers["Cookie"])
    provider.resolutionCookie = null
    assertEquals("rotated-cookie", library.resolve(firstUri).headers["Cookie"])
    assertEquals(3, provider.resolutions)
    val _ = library.resolve(secondUri)
    assertEquals(3, provider.resolutions)
  }

  @Test
  fun registeredSingleFileReadsLatestMetadataAfterParentBrowse() = runTest {
    val account = library.login("quark", "cookie")
    val original = CloudDriveEntry("audio", "old.mp3", false, size = 10, modifiedAt = 100)
    // the entry is already known, as it is after browsing its parent
    store.value.value = store.value.value.copy(
      entries = mapOf(library.bookId(account.id, original.id).value to original),
    )
    val handler = CloudDriveDocumentHandler(library)
    val existingDocument = handler.create(library.bookId(account.id, original.id).toUri())
    assertEquals("old.mp3", existingDocument.name())
    val updated = original.copy(name = "renamed.mp3", size = 20, modifiedAt = 200)
    provider.entries = listOf(updated)
    val _ = library.browse(account.id, "parent")
    // A document keeps the entry it already read - re-reading the store on
    // every property access is what made a folder scan quadratic. A document
    // created after the browse sees the new metadata.
    assertEquals("old.mp3", existingDocument.name())
    val freshDocument = handler.create(library.bookId(account.id, original.id).toUri())
    for (document in listOf(freshDocument)) {
      assertEquals("renamed.mp3", document.name())
      assertEquals(20L, document.length())
      assertEquals(200L, document.lastModified())
      assertEquals(library.bookId(account.id, original.id).toUri(), document.uri)
    }
  }

  @Test
  fun aChildOfAListingNeverReadsTheStore() = runTest {
    val account = library.login("quark", "cookie")
    val folder = CloudDriveEntry("folder", "书库", true)
    library.mapFolder(account.id, folder)
    provider.entries = listOf(CloudDriveEntry("audio", "one.mp3", false, size = 10, modifiedAt = 100))
    val document = CloudDriveDocumentHandler(library).create(library.bookId(account.id, folder.id).toUri())
    val child = document.children().single()
    // the entry came with the listing, so every property is answered from it
    assertEquals("one.mp3", child.name())
    assertEquals("one.mp3", child.name())
    assertEquals(10L, child.length())
    assertFalse(child.isDirectory())
  }

  @Test
  fun indexedFoldersCollectMountedTreeAndIgnoreUnmountedAndFiles() = runTest {
    val account = library.login("quark", "cookie")
    val unmounted = CloudDriveEntry("unmounted", "电影", true)
    val childBook = CloudDriveEntry("book-1", "农门长姐有空间", true)
    val nestedBook = CloudDriveEntry("book-2", "剑来", true)
    val audio = CloudDriveEntry("ep-1", "01.mp3", false)

    provider.entries = listOf(unmounted)
    val _ = library.browse(account.id, "0")

    val mappedRoot = CloudDriveEntry("yousheng", "yousheng", true)
    library.mapFolder(account.id, mappedRoot)
    provider.entries = listOf(childBook, audio)
    library.refreshMappedFolders()
    provider.entries = listOf(nestedBook)
    val _ = library.browse(account.id, childBook.id)

    val indexed = library.indexedFolders().first()
    assertEquals(listOf("yousheng", "农门长姐有空间", "剑来"), indexed.map { it.entry.name })
    assertEquals(null, indexed[0].parentName)
    assertEquals("yousheng", indexed[1].parentName)
    assertEquals("农门长姐有空间", indexed[2].parentName)

    // Offline refresh failure leaves cached indexed folders intact.
    provider.fail = true
    library.refreshMappedFolders(force = true)
    assertEquals(indexed, library.indexedFolders().first())

    // Within TTL, already-indexed mapping does not re-hit provider unless forced.
    provider.fail = false
    val beforeLists = provider.lists
    library.refreshMappedFolders()
    assertEquals(beforeLists, provider.lists)
    library.refreshMappedFolders(force = true)
    assertEquals(beforeLists + 1, provider.lists)
  }

  private class MemoryStore : DataStore<CloudDriveState> {
    private val mutex = Mutex()
    val value = MutableStateFlow(CloudDriveState())
    override val data = value
    override suspend fun updateData(transform: suspend (CloudDriveState) -> CloudDriveState): CloudDriveState = mutex.withLock {
      transform(value.value).also { value.value = it }
    }
  }

  private object PlainSecrets : CloudDriveSecrets {
    override fun encrypt(value: String) = "encrypted:$value"
    override fun decrypt(value: String) = value.removePrefix("encrypted:")
  }

  private class FakeProvider : CloudDriveProvider {
    override val id = "quark"
    override val loginUrl = "https://pan.quark.cn/"
    override val userAgent = "test"
    var entries = emptyList<CloudDriveEntry>()
    var fail = false
    var lists = 0
    var resolutions = 0
    var loginAccountId = "user"
    var loginValidated: CompletableDeferred<Unit>? = null
    var beforeResolve: (suspend () -> Unit)? = null
    var listingCookie: String? = null
    var resolutionCookie: String? = null
    override suspend fun login(cookie: String): CloudDriveLoginResult {
      val result = CloudDriveLoginResult(loginAccountId, "Reader", cookie)
      loginValidated?.complete(Unit)
      return result
    }
    override suspend fun list(
      cookie: String,
      folderId: String,
    ): CloudDriveListing {
      lists++
      if (fail) throw IOException("offline")
      return CloudDriveListing(entries, listingCookie)
    }
    override suspend fun resolve(
      cookie: String,
      fileId: String,
    ): CloudDriveStream {
      resolutions++
      beforeResolve?.invoke()
      return CloudDriveStream(
        "https://download.quark.cn/audio.mp3",
        mapOf("Cookie" to (resolutionCookie ?: cookie)),
        refreshedCookie = resolutionCookie,
      )
    }
  }
}
