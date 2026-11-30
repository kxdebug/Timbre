package voice.core.playback.player

import org.junit.Test
import voice.core.online.OnlineChapterRef
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OnlinePlaybackChainTest {

  private val chainBook = bookKeyOf(OnlineChapterRef("A", "b1", "c1"))

  @Test
  fun `the next chapter of the same book keeps the chain`() {
    assertTrue(chainStaysValid(chainBook, OnlineChapterRef("A", "b1", "c2")))
    assertTrue(chainStaysValid(chainBook, OnlineChapterRef("A", "b1", "c99")))
  }

  @Test
  fun `another book cancels the chain`() {
    assertFalse(chainStaysValid(chainBook, OnlineChapterRef("A", "b2", "c1")))
    assertFalse(chainStaysValid(chainBook, OnlineChapterRef("B", "b1", "c1")))
  }

  @Test
  fun `leaving online playback cancels the chain`() {
    assertFalse(chainStaysValid(chainBook, null))
    assertFalse(chainStaysValid(null, OnlineChapterRef("A", "b1", "c1")))
  }
}
