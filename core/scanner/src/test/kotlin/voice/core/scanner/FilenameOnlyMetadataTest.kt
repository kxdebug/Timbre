package voice.core.scanner

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import voice.core.documentfile.FileBasedDocumentFile
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class FilenameOnlyMetadataTest {

  @get:Rule
  val testFolder = TemporaryFolder()

  @Test
  fun `the name comes from the file and the duration starts unknown`() = runTest {
    val file = testFolder.newFile("Chapter 1.mp3")

    val metadata = filenameOnlyMetadata(FileBasedDocumentFile(file), knownDurationMs = 0L)

    assertEquals(expected = "Chapter 1", actual = metadata.title)
    assertEquals(expected = "Chapter 1", actual = metadata.fileName)
    assertEquals(expected = 0L, actual = metadata.duration)
    assertTrue(metadata.chapters.isEmpty())
    assertTrue(metadata.artist == null)
    assertTrue(metadata.album == null)
  }

  @Test
  fun `a rescan keeps a duration that is already known`() = runTest {
    // The file changed, so the chapter row gets rewritten, but a filename-only
    // import cannot measure the duration again: keeping the known value is
    // the only way to avoid downgrading the chapter to "unknown".
    val file = testFolder.newFile("Chapter 2.mp3")

    val metadata = filenameOnlyMetadata(FileBasedDocumentFile(file), knownDurationMs = 137_200L)

    assertEquals(expected = 137_200L, actual = metadata.duration)
    assertEquals(expected = "Chapter 2", actual = metadata.title)
  }

  @Test
  fun `a negative known duration is treated as unknown`() = runTest {
    val file: File = testFolder.newFile("Chapter 3.mp3")

    val metadata = filenameOnlyMetadata(FileBasedDocumentFile(file), knownDurationMs = -5L)

    assertEquals(expected = 0L, actual = metadata.duration)
  }
}
