package voice.core.online

import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OnlineCachePublicationRegressionTest {
  @Test
  fun clearingABookRejectsAStaleTransferEvenIfItsTemporaryFileArrivesLater() {
    val cache = OnlineChapterFileCache(createTempDirectory("online-publication-").toFile())
    val ref = OnlineChapterRef("source", "book", "c1")
    val epoch = cache.clearEpoch(ref.source, ref.bookId)
    val _ = cache.clearBook(ref.source, ref.bookId)
    cache.tmpFileFor(ref).apply {
      parentFile?.mkdirs()
      writeBytes(ByteArray(16))
    }

    assertFalse(cache.completeDownload(ref) { epoch == cache.clearEpoch(ref.source, ref.bookId) })
    assertFalse(cache.isCached(ref))
    assertFalse(cache.tmpFileFor(ref).exists())
  }

  @Test
  fun aManualClaimBeforeThePrefetchIndexCommitKeepsThePublishedFile() {
    val cache = OnlineChapterFileCache(createTempDirectory("online-publication-").toFile())
    val ref = OnlineChapterRef("source", "book", "c1")
    assertFalse(cache.retainManually(ref))
    cache.tmpFileFor(ref).apply {
      parentFile?.mkdirs()
      writeBytes(ByteArray(16))
    }
    assertTrue(cache.completeDownload(ref))

    cache.recordAuto(ref, 16, 1)
    val _ = cache.clearAuto(ref.source, ref.bookId)

    assertTrue(cache.isCached(ref))
    assertNull(cache.autoIndex.entryFor(ref))
  }

  @Test
  fun anEvictionSelectedBeforeTheManualClaimCannotDeleteThePromotedFile() {
    val cache = OnlineChapterFileCache(createTempDirectory("online-publication-").toFile())
    val ref = OnlineChapterRef("source", "book", "c1")
    cache.tmpFileFor(ref).apply {
      parentFile?.mkdirs()
      writeBytes(ByteArray(16))
    }
    assertTrue(cache.completeDownload(ref))
    cache.recordAuto(ref, 16, 1)
    val selected = cache.autoIndex.entries().single()
    assertTrue(cache.retainManually(ref))

    cache.dropAuto(OnlineChapterRef(selected.source, selected.bookId, selected.chapterId))

    assertTrue(cache.isCached(ref))
    assertNull(cache.autoIndex.entryFor(ref))
  }
}
