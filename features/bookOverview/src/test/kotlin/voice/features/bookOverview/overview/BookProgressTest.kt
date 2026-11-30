package voice.features.bookOverview.overview

import voice.core.ui.UNKNOWN_TIME_LABEL
import voice.features.bookOverview.book
import voice.features.bookOverview.chapter
import kotlin.test.Test
import kotlin.test.assertEquals

class BookProgressTest {

  @Test
  fun `a book with known durations uses the real ratio`() {
    val chapters = listOf(chapter(duration = 10_000), chapter(duration = 10_000))
    val book = book(
      chapters = chapters,
      time = 5_000,
      currentChapter = chapters[1].id,
    )

    assertEquals(expected = 0.75f, actual = book.progressFraction())
    assertEquals(expected = "0:05", actual = book.remainingTimeLabel())
  }

  @Test
  fun `unknown durations do not push the progress to the end`() {
    // A filename-only import: every chapter starts without a duration. The
    // real ratio would be position / 0 and used to show 99% after a few
    // chapters of a big book.
    val chapters = List(size = 4) { chapter(duration = 0) }
    val book = book(
      chapters = chapters,
      time = 0,
      currentChapter = chapters[2].id,
    )

    assertEquals(expected = 0.5f, actual = book.progressFraction())
    assertEquals(expected = UNKNOWN_TIME_LABEL, actual = book.remainingTimeLabel())
  }

  @Test
  fun `the known part of the current chapter counts`() {
    val chapters = listOf(
      chapter(duration = 0),
      chapter(duration = 10_000),
      chapter(duration = 0),
    )
    val book = book(
      chapters = chapters,
      time = 5_000,
      currentChapter = chapters[1].id,
    )

    assertEquals(expected = 0.5f, actual = book.progressFraction())
  }

  @Test
  fun `an unknown current chapter counts as just started`() {
    val chapters = listOf(chapter(duration = 10_000), chapter(duration = 0))
    val book = book(
      chapters = chapters,
      time = 3_000,
      currentChapter = chapters[1].id,
    )

    // one full chapter before the current one, no fraction of the current
    assertEquals(expected = 0.5f, actual = book.progressFraction())
  }

  @Test
  fun `progress never exceeds one`() {
    val chapters = listOf(chapter(duration = 10_000), chapter(duration = 10_000))
    val book = book(
      chapters = chapters,
      time = 60_000,
      currentChapter = chapters[1].id,
    )

    assertEquals(expected = 1f, actual = book.progressFraction())
  }
}
