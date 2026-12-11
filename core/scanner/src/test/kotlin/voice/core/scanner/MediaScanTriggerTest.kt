package voice.core.scanner

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import voice.core.data.folders.DocumentFileWithUri
import voice.core.data.folders.FolderType
import voice.core.data.folders.RemoteBookSources
import voice.core.documentfile.CachedDocumentFile
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class MediaScanTriggerTest {
  private val localBook = mockk<CachedDocumentFile>()
  private val localFolders = mapOf(FolderType.SingleFolder to listOf(localBook))
  private val remoteSources = mockk<RemoteBookSources>()

  @Test
  fun failedRemoteListingKeepsLocalScanningWithoutDeactivatingAnyBooks() = runTest {
    every { remoteSources.books() } returns flow { throw IOException("Source unavailable") }

    val result = resolveScanFolders(localFolders, remoteSources)

    assertEquals(localFolders, result.folders)
    assertFalse(result.deactivateMissingBooks)
  }

  @Test
  fun failureBeforeCreatingTheFlowAlsoPreservesExistingBooks() = runTest {
    every { remoteSources.books() } throws IOException("Source unavailable")

    val result = resolveScanFolders(localFolders, remoteSources)

    assertEquals(localFolders, result.folders)
    assertFalse(result.deactivateMissingBooks)
  }

  @Test
  fun successfullyEmptyRemoteListingAllowsRemovingUnregisteredBooks() = runTest {
    every { remoteSources.books() } returns flowOf(emptyList())

    val result = resolveScanFolders(localFolders, remoteSources)

    assertEquals(localFolders, result.folders)
    assertTrue(result.deactivateMissingBooks)
  }

  @Test
  fun successfulRemoteListingIncludesBothLocalAndRemoteBooks() = runTest {
    val remoteBook = mockk<CachedDocumentFile>()
    every { remoteSources.books() } returns flowOf(
      listOf(DocumentFileWithUri(remoteBook, Uri.parse("https://nas/book"))),
    )

    val result = resolveScanFolders(localFolders, remoteSources)

    assertEquals(listOf(localBook, remoteBook), result.folders[FolderType.SingleFolder])
    assertTrue(result.deactivateMissingBooks)
  }

  @Test
  fun cancellationStopsTheScanInsteadOfContinuingWithLocalFiles() = runTest {
    val cancellation = CancellationException("Scan replaced")
    every { remoteSources.books() } returns flow { throw cancellation }

    val thrown = assertFailsWith<CancellationException> {
      resolveScanFolders(localFolders, remoteSources)
    }

    assertEquals("Scan replaced", thrown.message)
  }
}
