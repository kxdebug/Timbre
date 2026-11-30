package voice.features.playbackScreen

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class PlaybackBarDurationTest {

  @Test
  fun `known duration is used as is`() {
    assertEquals(
      expected = 5.minutes,
      actual = playbackBarDuration(markDurationMs = 300_000, playedMs = 60_000),
    )
  }

  @Test
  fun `unknown duration stays positive without a played position`() {
    // a filename-only chapter reports 0: the view state requires a positive
    // duration and the slider divides by it, so 0 would crash the play screen
    assertEquals(
      expected = 1.seconds,
      actual = playbackBarDuration(markDurationMs = 0, playedMs = 0),
    )
  }

  @Test
  fun `unknown duration covers the played position`() {
    // resuming at 60s into a chapter of unknown duration: the bar must be
    // able to hold the position, so it shows full instead of crashing
    assertEquals(
      expected = 61.seconds,
      actual = playbackBarDuration(markDurationMs = 0, playedMs = 60_000),
    )
  }

  @Test
  fun `known duration below the played position still covers it`() {
    assertEquals(
      expected = 91.seconds,
      actual = playbackBarDuration(markDurationMs = 60_000, playedMs = 90_000),
    )
  }
}
