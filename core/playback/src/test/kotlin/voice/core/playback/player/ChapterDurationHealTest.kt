package voice.core.playback.player

import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.MarkData
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ChapterDurationHealTest {

  @Test
  fun `an unknown duration is filled in`() {
    val chapter = chapter(duration = 0)

    assertEquals(
      expected = 137_200L,
      actual = ChapterDurationHeal.healedDurationMs(chapter, playerDurationMs = 137_200L),
    )
  }

  @Test
  fun `a close enough duration is left alone`() {
    val chapter = chapter(duration = 137_200L)

    assertNull(ChapterDurationHeal.healedDurationMs(chapter, playerDurationMs = 137_700L))
  }

  @Test
  fun `a clearly wrong duration of a whole chapter mark is corrected`() {
    val chapter = chapter(duration = 137_200L)

    assertEquals(
      expected = 60_000L,
      actual = ChapterDurationHeal.healedDurationMs(chapter, playerDurationMs = 60_000L),
    )
  }

  @Test
  fun `a multi mark chapter keeps its duration`() {
    // The player reports the length of the current clip, not of the chapter.
    val chapter = chapter(
      duration = 600_000L,
      MarkData(startMs = 0, name = "one"),
      MarkData(startMs = 300_000, name = "two"),
    )

    assertNull(ChapterDurationHeal.healedDurationMs(chapter, playerDurationMs = 300_000L))
  }

  @Test
  fun `a player without a usable duration heals nothing`() {
    val chapter = chapter(duration = 0)

    assertNull(ChapterDurationHeal.healedDurationMs(chapter, playerDurationMs = 0L))
    assertNull(ChapterDurationHeal.healedDurationMs(chapter, playerDurationMs = -1L))
  }

  private fun chapter(
    duration: Long,
    vararg marks: MarkData,
  ): Chapter {
    return Chapter(
      id = ChapterId("chapter"),
      name = "chapter",
      duration = duration,
      fileLastModified = Instant.EPOCH,
      fileSize = 0,
      markData = marks.toList(),
    )
  }
}
