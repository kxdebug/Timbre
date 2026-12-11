package voice.app

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.cloudDrive.CloudDriveAuthenticationException
import voice.core.cloudDrive.CloudDriveEntry
import voice.core.cloudDrive.CloudDriveRequestException
import voice.core.cloudDrive.CloudDriveUri
import voice.core.common.DispatcherProvider
import voice.features.cloudDrive.CloudDriveSettingsViewModel
import voice.navigation.Navigator
import voice.navigation.Origin
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class CloudRegressionDeviceTest {
  private lateinit var context: Context
  private lateinit var fixtures: CloudDeviceFixtures

  @Before
  fun prepare() {
    context = InstrumentationRegistry.getInstrumentation().targetContext
    assertEquals(CLOUD_VALIDATION_PACKAGE, context.packageName)
    fixtures = CloudDeviceFixtures(context)
  }

  @After
  fun cleanup() = runBlocking<Unit> {
    if (::fixtures.isInitialized) fixtures.close()
  }

  @Test
  fun CLOUD01_reusedPathCannotChangeFolderIdentity() = runBlocking<Unit> {
    val library = fixtures.library(fixtures.baidu())
    val account = library.login("baidu", "BDUSS=validation-only")
    val folder = library.browse(account.id, "root").single { it.id == "100" }
    library.mapFolder(account.id, folder)
    val before = library.bookId(account.id, folder.id)
    fixtures.baiduRelocated.set(true)

    val entries = library.browse(account.id, folder.id)

    fixtures.record(
      "CLOUD-01",
      "folder-reused-path",
      mapOf(
        "expectedIds" to "111",
        "actualIds" to entries.joinToString { it.id },
        "identityStable" to (before == library.bookId(account.id, folder.id)).toString(),
      ),
    )
    assertEquals(listOf("111"), entries.map { it.id })
    assertEquals(before, library.bookId(account.id, folder.id))
  }

  @Test
  fun CLOUD01_downloadFallbackUsesFreshIdentityPath() = runBlocking<Unit> {
    val provider = fixtures.baidu()
    val _ = provider.list("BDUSS=validation-only", "root")
    fixtures.baiduRelocated.set(true)

    val stream = provider.resolve("BDUSS=validation-only", "888")

    fixtures.record(
      "CLOUD-01",
      "download-reused-path",
      mapOf(
        "expectedPath" to "/Books/renamed.mp3",
        "downloadedPaths" to fixtures.downloadedPaths.joinToString(),
        "stalePathInStream" to stream.url.contains("old.mp3").toString(),
      ),
    )
    assertEquals(listOf("/Books/renamed.mp3"), fixtures.downloadedPaths.toList())
  }

  @Test
  fun CLOUD01_missingFileCannotDownloadCachedPathReplacement() = runBlocking<Unit> {
    val provider = fixtures.baidu()
    val _ = provider.list("BDUSS=validation-only", "root")
    fixtures.baiduMissing.set(true)

    val result = runCatching { provider.resolve("BDUSS=validation-only", "888") }

    fixtures.record(
      "CLOUD-01",
      "missing-file",
      mapOf(
        "exception" to result.exceptionOrNull()?.javaClass?.simpleName.orEmpty(),
        "downloadedPaths" to fixtures.downloadedPaths.joinToString(),
      ),
    )
    assertTrue(result.exceptionOrNull() is CloudDriveRequestException)
    assertTrue(fixtures.downloadedPaths.isEmpty())
  }

  @Test
  fun CLOUD02_badFolderArrayPreservesCachedIndex() = runBlocking<Unit> {
    assertMalformedListingRejected("bad-folders")
  }

  @Test
  fun CLOUD02_badFileArrayPreservesCachedIndex() = runBlocking<Unit> {
    assertMalformedListingRejected("bad-files")
  }

  @Test
  fun CLOUD02_shortPageCompletesOrExplicitlyRejectsAdvertisedTotal() = runBlocking<Unit> {
    fixtures.tianyiPageMode = "short-page"
    val result = runCatching { fixtures.tianyi().list("COOKIE_LOGIN_USER=validation-only", "-11") }
    val error = result.exceptionOrNull()
    val count = result.getOrNull()?.entries?.size
    fixtures.record(
      "CLOUD-02",
      "short-page-contract",
      mapOf(
        "advertisedCount" to "101",
        "actualCount" to count.toString(),
        "exception" to error?.javaClass?.simpleName.orEmpty(),
        "limit" to "Controlled response contract; not a verified live-provider count specification",
      ),
    )
    val explicitlyRejected = error is CloudDriveRequestException && !error.retryable && error.message == "Invalid Tianyi response"
    assertTrue(explicitlyRejected || count == 101, "A controlled total of 101 must not become a successful one-entry listing")
  }

  @Test
  fun CLOUD03_family503PreservesMappedRootTree() = runBlocking<Unit> {
    assertFamilyFailurePreservesTree(503)
  }

  @Test
  fun CLOUD03_family429PreservesMappedRootTree() = runBlocking<Unit> {
    assertFamilyFailurePreservesTree(429)
  }

  @Test
  fun CLOUD04_acceptedLogoutSurvivesBackDuringRealResolution() = runBlocking<Unit> {
    assertLogoutSurvives("back") { it.back() }
  }

  @Test
  fun CLOUD04_acceptedLogoutSurvivesDisposalDuringRealResolution() = runBlocking<Unit> {
    assertLogoutSurvives("dispose") { it.stop() }
  }

  @Test
  fun CLOUD05_emptyFolderRefreshHonorsThrottle() = runBlocking<Unit> {
    assertRefreshThrottled(audioOnly = false)
  }

  @Test
  fun CLOUD05_audioOnlyFolderRefreshHonorsThrottle() = runBlocking<Unit> {
    assertRefreshThrottled(audioOnly = true)
  }

  @Test
  fun CLOUD05_failedRefreshRemainsImmediatelyRetryable() = runBlocking<Unit> {
    val library = fixtures.library(fixtures.quark())
    val account = library.login("quark", "sid=validation-only")
    library.mapFolder(account.id, CloudDriveEntry("mapped", "Validation", true))
    fixtures.quarkFailure.set(503)
    library.refreshMappedFolders()
    fixtures.quarkFailure.set(200)
    library.refreshMappedFolders()

    fixtures.record("CLOUD-05", "failed-then-recovery", mapOf("listCalls" to fixtures.quarkListCalls.get().toString()))
    assertEquals(2, fixtures.quarkListCalls.get())
  }

  private suspend fun assertMalformedListingRejected(mode: String) {
    val library = fixtures.library(fixtures.tianyi())
    val account = library.login("tianyi", "COOKIE_LOGIN_USER=validation-only")
    library.mapFolder(account.id, CloudDriveEntry("-11", "Validation personal", true))
    val _ = library.browse(account.id, "-11")
    val before = library.indexedFolders().first().map { it.entry.id }
    fixtures.tianyiPageMode = mode

    val result = runCatching { library.browse(account.id, "-11") }
    val after = library.indexedFolders().first().map { it.entry.id }
    fixtures.record(
      "CLOUD-02",
      mode,
      mapOf(
        "beforeIds" to before.joinToString(),
        "afterIds" to after.joinToString(),
        "exception" to result.exceptionOrNull()?.javaClass?.simpleName.orEmpty(),
      ),
    )
    assertTrue(result.exceptionOrNull() is CloudDriveRequestException)
    assertEquals(before, after)
  }

  private suspend fun assertFamilyFailurePreservesTree(status: Int) {
    val library = fixtures.library(fixtures.tianyi())
    val account = library.login("tianyi", "COOKIE_LOGIN_USER=validation-only")
    library.mapFolder(account.id, CloudDriveEntry("root", "Validation root", true))
    library.refreshMappedFolders(force = true)
    val _ = library.browse(account.id, "family:7788")
    val before = library.indexedFolders().first().map { it.entry.id }
    assertTrue("family:7788:111" in before)
    fixtures.familyStatus.set(status)

    library.refreshMappedFolders(force = true)

    val after = library.indexedFolders().first().map { it.entry.id }
    fixtures.record(
      "CLOUD-03",
      "family-$status",
      mapOf(
        "status" to status.toString(),
        "beforeIds" to before.joinToString(),
        "afterIds" to after.joinToString(),
      ),
    )
    assertEquals(before, after)
  }

  private suspend fun assertLogoutSurvives(
    name: String,
    leave: (CloudDriveSettingsViewModel) -> Unit,
  ): Unit = coroutineScope {
    val library = fixtures.library(fixtures.quark())
    val account = library.login("quark", "sid=validation-only")
    val uri = CloudDriveUri.create("quark", account.id, "file")
    val model = CloudDriveSettingsViewModel(
      library,
      Navigator(),
      DispatcherProvider(Dispatchers.Main.immediate, Dispatchers.IO, Dispatchers.Main.immediate),
      Origin.Default,
    )
    fixtures.holdDownload = true
    val resolving = async(Dispatchers.Default) { library.resolve(uri) }
    try {
      withTimeout(5_000) { fixtures.downloadStarted.await() }
      withContext(Dispatchers.Main.immediate) {
        model.logout(account.id)
        leave(model)
      }
      fixtures.releaseDownload()
      withTimeout(5_000) { resolving.await() }
      val revoked = withTimeoutOrNull(5_000) { library.accounts().first { it.isEmpty() } }
      val laterResolve = runCatching { library.resolve(uri) }
      fixtures.record(
        "CLOUD-04",
        name,
        mapOf(
          "revoked" to (revoked != null).toString(),
          "laterResolveSucceeded" to laterResolve.isSuccess.toString(),
          "laterResolveException" to laterResolve.exceptionOrNull()?.javaClass?.simpleName.orEmpty(),
        ),
      )
      assertNotNull(revoked)
      assertTrue(laterResolve.exceptionOrNull() is CloudDriveAuthenticationException)
    } finally {
      fixtures.releaseDownload()
      resolving.cancelAndJoin()
      withContext(Dispatchers.Main.immediate) { model.stop() }
    }
  }

  private suspend fun assertRefreshThrottled(audioOnly: Boolean) {
    fixtures.quarkAudioOnly.set(audioOnly)
    val library = fixtures.library(fixtures.quark())
    val account = library.login("quark", "sid=validation-only")
    library.mapFolder(account.id, CloudDriveEntry("mapped", "Validation", true))
    library.refreshMappedFolders()
    val first = fixtures.quarkListCalls.get()
    library.refreshMappedFolders()
    val second = fixtures.quarkListCalls.get()
    library.refreshMappedFolders(force = true)
    val forced = fixtures.quarkListCalls.get()

    fixtures.record(
      "CLOUD-05",
      if (audioOnly) "audio-only" else "empty",
      mapOf(
        "afterFirst" to first.toString(),
        "afterSecond" to second.toString(),
        "afterForce" to forced.toString(),
      ),
    )
    assertEquals(first, second)
    assertEquals(first + 1, forced)
  }
}
