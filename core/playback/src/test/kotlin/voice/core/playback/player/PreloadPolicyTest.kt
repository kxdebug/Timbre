package voice.core.playback.player

import voice.core.online.OnlinePreloadSettings
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PreloadPolicyTest {

  private val settings = OnlinePreloadSettings(
    enabled = true,
    triggerPercent = 80,
    chapterCount = 1,
    intervalSeconds = 120,
  )

  /** A 20 minute chapter: 80% is 16 minutes, leaving four inside the horizon. */
  private fun input(
    playing: Boolean = true,
    playedMs: Long = 17 * 60_000L,
    chapterDurationMs: Long = 20 * 60_000L,
    preloadedAheadCount: Int = 0,
    chainRunning: Boolean = false,
    preset: OnlinePreloadSettings = settings,
  ) = PreloadPolicy.Input(
    settings = preset,
    playing = playing,
    playedMs = playedMs,
    chapterDurationMs = chapterDurationMs,
    preloadedAheadCount = preloadedAheadCount,
    chainRunning = chainRunning,
  )

  @Test
  fun `starts once the progress passed the trigger`() {
    assertTrue(PreloadPolicy.shouldStartNextPreload(input(playedMs = 16 * 60_000L)))
  }

  @Test
  fun `does not start before the trigger progress`() {
    assertFalse(PreloadPolicy.shouldStartNextPreload(input(playedMs = 15 * 60_000L)))
  }

  @Test
  fun `does not start outside the preload horizon`() {
    // a three hour chapter reaches 80% with 36 minutes to go: caching then
    // would buy data that is not needed for half an hour
    assertFalse(
      PreloadPolicy.shouldStartNextPreload(
        input(playedMs = (180 * 60 * 1000L * 80) / 100, chapterDurationMs = 180 * 60_000L),
      ),
    )
  }

  @Test
  fun `a short chapter starts at the trigger, not at the horizon`() {
    // 80% of 40 minutes is 32 minutes, still eight minutes before the end, so
    // the progress decides and just before it is not enough
    assertTrue(
      PreloadPolicy.shouldStartNextPreload(input(playedMs = 33 * 60_000L, chapterDurationMs = 40 * 60_000L)),
    )
    assertFalse(
      PreloadPolicy.shouldStartNextPreload(input(playedMs = 31 * 60_000L, chapterDurationMs = 40 * 60_000L)),
    )
  }

  @Test
  fun `does not start while paused`() {
    assertFalse(PreloadPolicy.shouldStartNextPreload(input(playing = false)))
  }

  @Test
  fun `does not start while a chain is already running`() {
    assertFalse(PreloadPolicy.shouldStartNextPreload(input(chainRunning = true)))
  }

  @Test
  fun `does not start when the cap is reached`() {
    assertFalse(PreloadPolicy.shouldStartNextPreload(input(preloadedAheadCount = 1)))
  }

  @Test
  fun `starts below the cap`() {
    assertTrue(
      PreloadPolicy.shouldStartNextPreload(
        input(preloadedAheadCount = 1, preset = settings.copy(chapterCount = 2)),
      ),
    )
  }

  @Test
  fun `an unknown chapter duration never preloads`() {
    assertFalse(PreloadPolicy.shouldStartNextPreload(input(chapterDurationMs = 0)))
    assertFalse(PreloadPolicy.shouldStartNextPreload(input(chapterDurationMs = -1)))
  }

  @Test
  fun `disabled settings never preload`() {
    assertFalse(
      PreloadPolicy.shouldStartNextPreload(
        input(preset = settings.copy(enabled = false)),
      ),
    )
  }

  @Test
  fun `a chain may start right before the chapter ends`() {
    // the chain keeps running after the switch to the next chapter of the same
    // book, so a short window before the end is enough to start it
    val twoChapters = settings.copy(chapterCount = 2, intervalSeconds = 60)

    assertTrue(
      PreloadPolicy.shouldStartNextPreload(
        input(
          playedMs = 20 * 60_000L - 50_000L,
          chapterDurationMs = 20 * 60_000L,
          preset = twoChapters,
        ),
      ),
    )
  }

  @Test
  fun `a position past the end still counts as reached`() {
    assertTrue(PreloadPolicy.shouldStartNextPreload(input(playedMs = 30 * 60_000L)))
  }
}
