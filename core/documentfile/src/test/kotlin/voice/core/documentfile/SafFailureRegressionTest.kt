package voice.core.documentfile

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.DocumentsContract.Document
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowContentResolver
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class SafFailureRegressionTest {

  @Test
  fun failedChildQueryIsObservableFromTheRealAdapter() = runTest {
    val provider = installFaultProvider().apply { failChildren = true }
    val file = RealCachedDocumentFileFactory(ApplicationProvider.getApplicationContext()).create(documentUri)

    val result = runCatching { file.children() }

    assertEquals(1, provider.childQueries)
    assertTrue(
      result.isFailure || file.error != null,
      "SCN-03: real ContentResolver I/O failure must not look like a successful empty folder",
    )
  }

  @Test
  fun failedMetadataQueryIsObservableFromTheRealAdapter() = runTest {
    val provider = installFaultProvider().apply { failMetadata = true }
    val file = RealCachedDocumentFileFactory(ApplicationProvider.getApplicationContext()).create(documentUri)

    val result = runCatching { file.isDirectory() }

    assertEquals(1, provider.metadataQueries)
    assertTrue(result.isFailure || file.error != null, "SCN-03: permission failure must remain observable")
  }

  @Test
  fun recoveredMetadataQueryIsRetriedOnTheSameAdapter() = runTest {
    val provider = installFaultProvider().apply { failMetadata = true }
    val file = RealCachedDocumentFileFactory(ApplicationProvider.getApplicationContext()).create(documentUri)
    val initial = runCatching { file.isDirectory() }
    assertTrue(initial.isFailure || !initial.getOrThrow())
    provider.failMetadata = false

    assertTrue(file.isDirectory(), "SCN-03: a transient failure cannot memoize missing metadata forever")
    assertEquals(2, provider.metadataQueries)
  }

  @Test
  fun nullMetadataCursorFailsAndCanBeRetriedOnTheSameAdapter() = runTest {
    val provider = installFaultProvider().apply { nullMetadataCursor = true }
    val file = RealCachedDocumentFileFactory(ApplicationProvider.getApplicationContext()).create(documentUri)

    val failure = runCatching { file.isDirectory() }.exceptionOrNull()

    assertIs<IOException>(failure)
    assertEquals("No cursor returned for $documentUri", failure.message)
    assertSame(failure, file.error)
    assertEquals(1, provider.metadataQueries)
    provider.nullMetadataCursor = false

    assertTrue(file.isDirectory())
    assertNull(file.error)
    assertEquals(2, provider.metadataQueries)
  }

  @Test
  fun emptyMetadataCursorFailsAndCanBeRetriedOnTheSameAdapter() = runTest {
    val provider = installFaultProvider().apply { emptyMetadataCursor = true }
    val file = RealCachedDocumentFileFactory(ApplicationProvider.getApplicationContext()).create(documentUri)

    val failure = runCatching { file.isDirectory() }.exceptionOrNull()

    assertIs<FileNotFoundException>(failure)
    assertEquals("No metadata returned for $documentUri", failure.message)
    assertSame(failure, file.error)
    assertEquals(1, provider.metadataQueries)
    provider.emptyMetadataCursor = false

    assertTrue(file.isDirectory())
    assertNull(file.error)
    assertEquals(2, provider.metadataQueries)
  }

  private fun installFaultProvider(): FaultQueryProvider {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val provider = FaultQueryProvider()
    provider.attachInfo(context, ProviderInfo().apply { authority = AUTHORITY })
    ShadowContentResolver.registerProviderInternal(AUTHORITY, provider)
    return provider
  }

  class FaultQueryProvider : ContentProvider() {
    var failChildren = false
    var failMetadata = false
    var nullMetadataCursor = false
    var emptyMetadataCursor = false
    var childQueries = 0
    var metadataQueries = 0

    override fun onCreate(): Boolean = true

    override fun query(
      uri: Uri,
      projection: Array<out String>?,
      selection: String?,
      selectionArgs: Array<out String>?,
      sortOrder: String?,
    ): Cursor? {
      val children = uri.lastPathSegment == "children"
      if (children) {
        childQueries++
        if (failChildren) throw IOException("injected real provider child-query failure")
      } else {
        metadataQueries++
        if (failMetadata) throw SecurityException("injected real provider permission failure")
        if (nullMetadataCursor) return null
      }
      val columns = projection?.map { it }.orEmpty().ifEmpty {
        listOf(
          Document.COLUMN_DOCUMENT_ID,
          Document.COLUMN_MIME_TYPE,
          Document.COLUMN_DISPLAY_NAME,
          Document.COLUMN_SIZE,
          Document.COLUMN_LAST_MODIFIED,
        )
      }
      return MatrixCursor(columns.toTypedArray()).apply {
        if (!children && !emptyMetadataCursor) {
          val row = mapOf<String, Any>(
            Document.COLUMN_DOCUMENT_ID to "root",
            Document.COLUMN_MIME_TYPE to Document.MIME_TYPE_DIR,
            Document.COLUMN_DISPLAY_NAME to "Book",
            Document.COLUMN_SIZE to 0L,
            Document.COLUMN_LAST_MODIFIED to 1_000L,
          )
          addRow(columns.map(row::get))
        }
      }
    }

    override fun getType(uri: Uri): String = Document.MIME_TYPE_DIR
    override fun insert(
      uri: Uri,
      values: ContentValues?,
    ): Uri? = throw UnsupportedOperationException()
    override fun delete(
      uri: Uri,
      selection: String?,
      selectionArgs: Array<out String>?,
    ): Int = throw UnsupportedOperationException()
    override fun update(
      uri: Uri,
      values: ContentValues?,
      selection: String?,
      selectionArgs: Array<out String>?,
    ): Int = throw UnsupportedOperationException()
  }

  companion object {
    const val AUTHORITY = "voice.scanner.saf.regression"
    val documentUri: Uri = Uri.parse("content://$AUTHORITY/tree/root/document/root")
  }
}
