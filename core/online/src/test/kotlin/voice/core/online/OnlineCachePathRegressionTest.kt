package voice.core.online

import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OnlineCachePathRegressionTest {
  @Test
  fun dotDotBookCannotDeleteAnotherBookFromTheSameSource() {
    val root = createTempDirectory("online-dot-book-").toFile()
    val cache = OnlineChapterFileCache(root)
    val sibling = cache.fileFor(OnlineChapterRef("source", "normal", "chapter"))
    sibling.parentFile?.mkdirs()
    sibling.writeText("sibling sentinel")

    val _ = cache.clearBook("source", "..")

    assertTrue(sibling.isFile, "OL-02: removing a dot-segment book deleted the same-source sibling")
    assertEquals("sibling sentinel", sibling.readText())
  }

  @Test
  fun dotSourceAndBookAreMappedInsideTheirOwnCacheDirectory() {
    val root = createTempDirectory("online-dot-source-").toFile()
    val cache = OnlineChapterFileCache(root)
    val file = cache.fileFor(OnlineChapterRef("..", ".", "chapter"))

    assertTrue(
      file.canonicalFile.toPath().startsWith(root.canonicalFile.toPath()),
      "OL-02: a restored dot-segment record maps an audio file outside the cache root: ${file.canonicalPath}",
    )
    assertEquals(root.canonicalFile, file.parentFile?.parentFile?.parentFile?.canonicalFile)
  }

  @Test
  fun validIdsKeepTheirExistingPathAndBookDeletionStaysScoped() {
    val root = createTempDirectory("online-normal-path-").toFile()
    val cache = OnlineChapterFileCache(root)
    val own = cache.fileFor(OnlineChapterRef("source", "book", "chapter"))
    val sibling = cache.fileFor(OnlineChapterRef("source", "sibling", "chapter"))
    for (file in listOf(own, sibling)) {
      file.parentFile?.mkdirs()
      file.writeText("audio")
    }
    assertEquals(File(root, "source/book/chapter.audio"), own)

    assertTrue(cache.clearBook("source", "book"))

    assertFalse(own.exists())
    assertTrue(sibling.isFile)
  }

  @Test
  fun emptySegmentsCannotAliasAnExistingSourceDirectory() {
    val root = createTempDirectory("online-empty-path-").toFile()
    val cache = OnlineChapterFileCache(root)
    val sibling = cache.fileFor(OnlineChapterRef("source", "book", "chapter"))
    sibling.parentFile?.mkdirs()
    sibling.writeText("audio")

    val _ = cache.clearBook("", "source")

    assertTrue(sibling.isFile, "An empty source must not turn the book id into an existing source directory")
  }
}
