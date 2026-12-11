package voice.features.bookOverview.views

import voice.features.bookOverview.overview.BookOverviewViewState.PlayButtonState
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShelfActionVisibilityTest {
  @Test
  fun `playback hides the shelf action and pausing restores it`() {
    assertTrue(shouldShowShelfAction(false, 0, PlayButtonState.Paused))
    assertFalse(shouldShowShelfAction(false, 0, PlayButtonState.Playing))
    assertTrue(shouldShowShelfAction(false, 0, PlayButtonState.Paused))
  }

  @Test
  fun `shelf without a current book shows the shelf action`() {
    assertTrue(shouldShowShelfAction(false, 0, null))
  }

  @Test
  fun `search and discover always hide the shelf action`() {
    for (state in listOf(null, PlayButtonState.Playing, PlayButtonState.Paused)) {
      assertFalse(shouldShowShelfAction(true, 0, state))
      assertFalse(shouldShowShelfAction(false, 1, state))
      assertFalse(shouldShowShelfAction(true, 1, state))
    }
  }
}
