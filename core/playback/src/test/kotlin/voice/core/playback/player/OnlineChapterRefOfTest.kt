package voice.core.playback.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import voice.core.data.BookId
import voice.core.data.ChapterId
import voice.core.online.OnlineChapterRef
import voice.core.online.OnlineUri
import voice.core.playback.session.MediaId

class OnlineChapterRefOfTest {

  private val bookId = BookId("online://book/jdr%3Af/9226200505")

  private val chapterId = ChapterId(OnlineUri.build(source = "jdr:f", bookId = "9226200505", chapterId = "70852255"))

  private val expected = OnlineChapterRef(source = "jdr:f", bookId = "9226200505", chapterId = "70852255")

  @Test
  fun `a marked chapter resolves to its online chapter`() {
    val mediaId = MediaId.ChapterMark(
      bookId = bookId,
      chapterId = chapterId,
      markIndex = 0,
      startMs = 0,
      endMs = 1_176_999,
    )

    assertEquals(expected, onlineChapterRefOf(mediaId))
  }

  @Test
  fun `an unmarked chapter resolves to its online chapter`() {
    assertEquals(expected, onlineChapterRefOf(MediaId.Chapter(bookId, chapterId)))
  }

  @Test
  fun `a local chapter has no online ref`() {
    assertNull(onlineChapterRefOf(MediaId.Chapter(bookId, ChapterId("content://media/external/audio/1"))))
  }

  @Test
  fun `other media ids have no online ref`() {
    assertNull(onlineChapterRefOf(MediaId.Book(bookId)))
    assertNull(onlineChapterRefOf(null))
  }
}
