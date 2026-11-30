package voice.core.playback.session

import voice.core.data.BookId
import voice.core.data.ChapterId
import voice.core.data.UNKNOWN_END_MS
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class PlaylistIdentityTest {

  private val bookId = BookId("book")
  private val chapterId = ChapterId("chapter")

  @Test
  fun `healing a chapter duration keeps the identity of its item`() {
    // Duration healing rewrites the end position inside the media id. The
    // playlist synchronizer must still find the playing item.
    val beforeHeal = MediaId.ChapterMark(
      bookId = bookId,
      chapterId = chapterId,
      markIndex = 0,
      startMs = 0L,
      endMs = UNKNOWN_END_MS,
    )
    val afterHeal = MediaId.ChapterMark(
      bookId = bookId,
      chapterId = chapterId,
      markIndex = 0,
      startMs = 0L,
      endMs = 137_200L,
    )

    assertNotEquals(illegal = beforeHeal, actual = afterHeal)
    assertEquals(expected = beforeHeal.playlistIdentity(), actual = afterHeal.playlistIdentity())
  }

  @Test
  fun `different marks of the same chapter have different identities`() {
    val first = MediaId.ChapterMark(bookId, chapterId, markIndex = 0, startMs = 0L, endMs = 100L)
    val second = MediaId.ChapterMark(bookId, chapterId, markIndex = 1, startMs = 100L, endMs = 200L)

    assertNotEquals(illegal = first.playlistIdentity(), actual = second.playlistIdentity())
  }

  @Test
  fun `browsing a chapter is not the same item as playing its first mark`() {
    val browsing = MediaId.Chapter(bookId = bookId, chapterId = chapterId)
    val playing = MediaId.ChapterMark(bookId, chapterId, markIndex = 0, startMs = 0L, endMs = 100L)

    assertNotEquals(illegal = browsing.playlistIdentity(), actual = playing.playlistIdentity())
  }

  @Test
  fun `container items have no playlist identity`() {
    assertNull(MediaId.Root.playlistIdentity())
    assertNull(MediaId.Recent.playlistIdentity())
    assertNull(MediaId.Book(bookId).playlistIdentity())
  }
}
