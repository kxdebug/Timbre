@file:Suppress("ktlint:standard:max-line-length")

package voice.app

import android.content.Context
import android.provider.DocumentsContract
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.documentfile.RealCachedDocumentFileFactory
import voice.core.documentfile.walk
import java.io.File

@RunWith(AndroidJUnit4::class)
class ScannerRegressionDeviceTest {
  private lateinit var context: Context
  private lateinit var fixtures: ScannerDeviceFixtures

  @Before
  fun prepare() {
    context = ApplicationProvider.getApplicationContext()
    assertEquals(ScannerDeviceFixtures.VALIDATION_PACKAGE, context.packageName)
    InstrumentationRegistry.getInstrumentation().uiAutomation.dropShellPermissionIdentity()
    fixtures = ScannerDeviceFixtures(context)
    fixtures.configure()
    fixtures.grantRead()
    assertTrue(context.contentResolver.persistedUriPermissions.any { it.uri == fixtures.treeUri && it.isReadPermission })
    runBlocking {
      val root = RealCachedDocumentFileFactory(context).create(fixtures.documentUri)
      assertTrue(root.isDirectory())
      assertEquals(listOf("CD 1", "CD 2"), root.children().map { it.name() })
    }
    val healthy = fixtures.status()
    assertEquals(0, healthy.getInt("injectedFailures"))
    assertEquals(1, healthy.getInt("metadataQueries"))
    assertEquals(1, healthy.getInt("childQueries"))
    record(
      "SCN-provider-bootstrap",
      "authority=${fixtures.authority}; persistedRead=true; controlPackage=${healthy.getString(
        "controlPackage",
      )}; controlUid=${healthy.getInt("controlUid")}; callerUid=${android.os.Process.myUid()}; ${status()}",
    )
    fixtures.configure()
  }

  @After
  fun resetFixture() {
    if (::fixtures.isInitialized) {
      try {
        fixtures.configure()
      } finally {
        fixtures.revokeRead()
      }
    }
  }

  @Test
  fun SCN03_providerChildFailureRemainsObservable() = runBlocking {
    fixtures.configure(failChildren = "root")
    val root = RealCachedDocumentFileFactory(context).create(fixtures.documentUri)

    val outcome = runCatching { root.children() }
    val observation = "children=${outcome.getOrNull()?.size}; exception=${outcome.exceptionOrNull()?.javaClass?.simpleName}; error=${root.error}; ${status()}"
    record("SCN-03-provider-children", observation)

    assertEquals(observation, 1, fixtures.status().getInt("injectedFailures"))
    assertTrue(observation, outcome.isFailure || root.error != null)
  }

  @Test
  fun SCN03_providerMetadataFailureRemainsObservable() = runBlocking {
    fixtures.configure(failMetadata = "root")
    val root = RealCachedDocumentFileFactory(context).create(fixtures.documentUri)

    val outcome = runCatching { root.isDirectory() }
    val observation = "isDirectory=${outcome.getOrNull()}; exception=${outcome.exceptionOrNull()?.javaClass?.simpleName}; error=${root.error}; ${status()}"
    record("SCN-03-provider-metadata", observation)

    assertEquals(observation, 1, fixtures.status().getInt("injectedFailures"))
    assertTrue(observation, outcome.isFailure || root.error != null)
  }

  @Test
  fun SCN03_metadataRecoveryRetriesTheSameAdapter() = runBlocking {
    fixtures.configure(failMetadata = "root")
    val root = RealCachedDocumentFileFactory(context).create(fixtures.documentUri)
    val initial = runCatching { root.isDirectory() }
    assertEquals(1, fixtures.status().getInt("injectedFailures"))
    assertEquals(1, fixtures.status().getInt("metadataQueries"))
    assertTrue(initial.isFailure || !initial.getOrThrow())
    val before = status()
    fixtures.configure()

    val recovered = root.isDirectory()
    val observation = "before={$before}; recovered=$recovered; after={${status()}}"
    record("SCN-03-provider-retry", observation)

    assertTrue(observation, recovered)
    assertEquals(observation, 1, fixtures.status().getInt("metadataQueries"))
  }

  @Test
  fun SCN05_nestedProviderFailureCannotLookLikeACompleteWalk() = runBlocking {
    fixtures.configure(failChildren = "100")
    val root = RealCachedDocumentFileFactory(context).create(fixtures.documentUri)

    val result = runCatching { root.walk().toList() }
    val names = result.getOrNull()?.map { it.name() }
    val observation = "walkNames=$names; exception=${result.exceptionOrNull()?.javaClass?.simpleName}; rootError=${root.error}; ${status()}"
    record("SCN-05-provider-subtree", observation)

    assertEquals(observation, 1, fixtures.status().getInt("injectedFailures"))
    assertTrue(observation, result.isFailure || root.error != null)
  }

  @Test
  fun fixtureExposesOpaqueIdsAndRealReadableAudio() = runBlocking {
    fixtures.configure(flat = true)
    val root = RealCachedDocumentFileFactory(context).create(fixtures.documentUri)
    val files = root.children()
    val names = files.map { it.name() }
    val ids = files.map { DocumentsContract.getDocumentId(it.uri) }
    val header = context.contentResolver.openInputStream(files.first().uri)!!.use { input ->
      ByteArray(12).also { assertEquals(12, input.read(it)) }
    }
    val observation = "names=$names; opaqueIds=$ids; header=${header.toString(Charsets.US_ASCII)}; ${status()}"
    record("SCN-08-provider-fixture", observation)

    assertEquals(listOf("Chapter 1.wav", "Chapter 2.wav"), names)
    assertEquals(listOf("99", "10"), ids)
    assertEquals("RIFF", header.copyOfRange(0, 4).toString(Charsets.US_ASCII))
    assertEquals(1, fixtures.status().getInt("openQueries"))
  }

  @Test
  fun fixtureCanGrantAndRevokeOnlyTheValidationTree() {
    try {
      fixtures.grantRead()
      val granted = context.contentResolver.persistedUriPermissions.any { it.uri == fixtures.treeUri && it.isReadPermission }
      fixtures.revokeRead()
      val revoked = context.contentResolver.persistedUriPermissions.none { it.uri == fixtures.treeUri }
      val observation = "tree=${fixtures.treeUri}; persistedBeforeRevoke=$granted; absentAfterRevoke=$revoked; ${status()}"
      record("SCN-04-provider-grant-fixture", observation)

      assertTrue(observation, granted)
      assertTrue(observation, revoked)
    } finally {
      fixtures.revokeRead()
    }
  }

  private fun status(): String = fixtures.status().let {
    "metadataQueries=${it.getInt(
      "metadataQueries",
    )}; childQueries=${it.getInt(
      "childQueries",
    )}; openQueries=${it.getInt("openQueries")}; injectedFailures=${it.getInt("injectedFailures")}"
  }

  private fun record(
    name: String,
    observation: String,
  ) {
    assertEquals(ScannerDeviceFixtures.VALIDATION_PACKAGE, context.packageName)
    Log.i("AuditScanner", "$name: $observation")
    val directory = File(context.filesDir, "audit-evidence").apply { mkdirs() }
    assertEquals(context.filesDir.canonicalFile, directory.canonicalFile.parentFile)
    File(directory, "$name.txt").writeText(observation)
  }
}
