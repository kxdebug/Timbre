package voice.core.data.folders

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import voice.core.data.repo.internals.MemoryDataStore
import voice.core.documentfile.CachedDocumentFile
import voice.core.documentfile.CachedDocumentFileFactory
import voice.core.documentfile.DelegatingCachedDocumentFileFactory
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class AudiobookFolderSnapshotTest {
  @Test
  fun missingGrantKeepsRegistrationAndHealthyFoldersInTheSameSnapshot() = runTest {
    val a = tree("A")
    val b = tree("B")
    val fixture = Fixture(mapOf(FolderType.SingleFolder to setOf(a, b)))
    fixture.permissions = setOf(b)

    val snapshot = fixture.folders.snapshot().first()

    assertEquals(setOf(a, b), snapshot.registeredUris[FolderType.SingleFolder])
    assertEquals(setOf(b), snapshot.folders[FolderType.SingleFolder]!!.map { it.uri }.toSet())
    assertEquals(setOf(a), snapshot.unresolvedUris)
    assertFalse(snapshot.isComplete)
    assertEquals(1, fixture.permissionReads, "all registration types must use the same grant read")
    assertEquals(snapshot.folders, fixture.folders.all().first())
    assertEquals(2, fixture.permissionReads)
  }

  @Test
  fun aFreshCollectionSeesRestoredGrantWithoutRegistrationChanges() = runTest {
    val a = tree("A")
    val fixture = Fixture(mapOf(FolderType.SingleFolder to setOf(a)))
    assertEquals(setOf(a), fixture.folders.snapshot().first().unresolvedUris)

    fixture.permissions = setOf(a)
    val recovered = fixture.folders.snapshot().first()

    assertTrue(recovered.isComplete)
    assertEquals(setOf(a), recovered.registeredUris[FolderType.SingleFolder])
    assertEquals(listOf(a), recovered.folders[FolderType.SingleFolder]!!.map { it.uri })
  }

  @Test
  fun anAncestorGrantCoversMigratedDocumentsOnlyWithinTheSameProvider() = runTest {
    val grant = tree("library")
    val child = DocumentsContract.buildDocumentUriUsingTree(grant, "library/Book")
    val otherProvider = DocumentsContract.buildDocumentUri("other.documents", "library/Book")
    val fixture = Fixture(mapOf(FolderType.SingleFolder to setOf(child, otherProvider)))
    fixture.permissions = setOf(grant)

    val snapshot = fixture.folders.snapshot().first()

    assertEquals(listOf(child), snapshot.folders[FolderType.SingleFolder]!!.map { it.uri })
    assertEquals(setOf(otherProvider), snapshot.unresolvedUris)
    assertFalse(snapshot.isComplete)
  }

  @Test
  fun aTreePrefixCannotAuthorizeADocumentOutsideTheGrantedDirectory() = runTest {
    val grant = tree("library")
    val outside = DocumentsContract.buildDocumentUriUsingTree(grant, "elsewhere/Book")
    val prefixCollision = DocumentsContract.buildDocumentUri(AUTHORITY, "library-other/Book")
    val fixture = Fixture(mapOf(FolderType.SingleFolder to setOf(outside, prefixCollision)))
    fixture.permissions = setOf(grant)

    val snapshot = fixture.folders.snapshot().first()

    assertEquals(setOf(outside, prefixCollision), snapshot.unresolvedUris)
    assertTrue(snapshot.folders[FolderType.SingleFolder]!!.isEmpty())
    assertFalse(snapshot.isComplete)
  }

  @Test
  fun resolutionFailurePreservesTheRegistrationAndOtherFolderTypes() = runTest {
    val malformed = Uri.parse("content://$AUTHORITY/not-a-tree")
    val healthy = tree("B")
    val fixture = Fixture(
      mapOf(
        FolderType.Root to setOf(malformed),
        FolderType.SingleFolder to setOf(healthy),
      ),
    )
    fixture.permissions = setOf(malformed, healthy)

    val snapshot = fixture.folders.snapshot().first()

    assertEquals(setOf(malformed), snapshot.registeredUris[FolderType.Root])
    assertEquals(setOf(malformed), snapshot.unresolvedUris)
    assertTrue(snapshot.folders[FolderType.Root]!!.isEmpty())
    assertEquals(listOf(healthy), snapshot.folders[FolderType.SingleFolder]!!.map { it.uri })
    assertFalse(snapshot.isComplete)
  }

  @Test
  fun factoryFailureDoesNotEraseARegistrationOrHealthySibling() = runTest {
    val a = tree("A")
    val b = tree("B")
    val context = ApplicationProvider.getApplicationContext<Application>()
    val delegate = DelegatingCachedDocumentFileFactory(context, emptySet())
    val factory = object : CachedDocumentFileFactory {
      override fun create(uri: Uri): CachedDocumentFile {
        if (DocumentsContract.getDocumentId(uri) == "A") throw IOException("Provider unavailable")
        return delegate.create(uri)
      }
    }
    val fixture = Fixture(mapOf(FolderType.SingleFolder to setOf(a, b)), factory)
    fixture.permissions = setOf(a, b)

    val snapshot = fixture.folders.snapshot().first()

    assertEquals(setOf(a, b), snapshot.registeredUris[FolderType.SingleFolder])
    assertEquals(setOf(a), snapshot.unresolvedUris)
    assertEquals(listOf(b), snapshot.folders[FolderType.SingleFolder]!!.map { it.uri })
    assertFalse(snapshot.isComplete)
  }

  @Test
  fun grantReadFailureKeepsEveryRegisteredUriUnresolvedUntilRetry() = runTest {
    val a = tree("A")
    val b = tree("B")
    val fixture = Fixture(mapOf(FolderType.Root to setOf(a), FolderType.SingleFile to setOf(b)))
    fixture.permissions = setOf(a, b)
    fixture.permissionFailure = SecurityException("Grant query rejected")

    val failed = fixture.folders.snapshot().first()

    assertEquals(setOf(a, b), failed.unresolvedUris)
    assertTrue(failed.folders.values.all { it.isEmpty() })
    assertFalse(failed.isComplete)
    fixture.permissionFailure = null
    assertTrue(fixture.folders.snapshot().first().isComplete)
  }

  @Test
  fun aGenuinelyEmptyRegistrationSetIsComplete() = runTest {
    val snapshot = Fixture(emptyMap()).folders.snapshot().first()

    assertTrue(snapshot.isComplete)
    assertEquals(FolderType.entries.toSet(), snapshot.registeredUris.keys)
    assertTrue(snapshot.registeredUris.values.all { it.isEmpty() })
    assertTrue(snapshot.folders.values.all { it.isEmpty() })
  }

  @Test
  fun cancellationIsPropagatedInsteadOfPublishingAnIncompleteSnapshot() = runTest {
    val fixture = Fixture(mapOf(FolderType.SingleFolder to setOf(tree("A"))))
    fixture.permissionFailure = CancellationException("Scan cancelled")

    assertFailsWith<CancellationException> { fixture.folders.snapshot().first() }
  }

  private class Fixture(
    registrations: Map<FolderType, Set<Uri>>,
    factory: CachedDocumentFileFactory? = null,
  ) {
    var permissions: Set<Uri> = emptySet()
    var permissionFailure: Exception? = null
    var permissionReads = 0
    private val context: Context = ApplicationProvider.getApplicationContext<Application>()
    private val stores = FolderType.entries.associateWith { MemoryDataStore(registrations[it].orEmpty()) }
    val folders = AudiobookFoldersImpl(
      rootAudioBookFoldersStore = stores.getValue(FolderType.Root),
      singleFolderAudiobookFoldersStore = stores.getValue(FolderType.SingleFolder),
      singleFileAudiobookFoldersStore = stores.getValue(FolderType.SingleFile),
      authorAudiobookFoldersStore = stores.getValue(FolderType.Author),
      bookshelfMigrationDoneStore = MemoryDataStore(true),
      context = context,
      cachedDocumentFileFactory = factory ?: DelegatingCachedDocumentFileFactory(context, emptySet()),
      analytics = mockk(relaxed = true),
      persistedUriPermissions = object : PersistedUriPermissions {
        override fun persistedUris(): Set<Uri> {
          permissionReads++
          permissionFailure?.let { throw it }
          return permissions
        }
      },
      remoteBookSources = mockk(relaxed = true),
    )
  }

  companion object {
    private const val AUTHORITY = "data.snapshot.documents"
    private fun tree(id: String): Uri = DocumentsContract.buildTreeDocumentUri(AUTHORITY, id)
  }
}
