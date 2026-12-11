package voice.features.bookOverview.overview

import voice.core.data.Book
import voice.features.bookOverview.book
import voice.features.bookOverview.chapter
import kotlin.test.Test
import kotlin.test.assertEquals

class BookOverviewUnknownDurationRegressionTest {
  @Test
  fun knownDurationsKeepNotStartedCurrentAndFinishedCategories() {
    assertKnownDurationControl()
  }

  @Test
  fun unknownLaterChapterDurationsDoNotFinishTheBook() {
    assertKnownDurationControl()
    val book = sample(listOf(10_000L, 0L, 0L), currentIndex = 0, position = 5_000L)

    assertEquals(BookOverviewCategory.CURRENT, book.category, "BSH-01: two later chapters remain despite the partial total duration")
  }

  @Test
  fun reachingALaterUnknownDurationChapterCountsAsStarted() {
    assertKnownDurationControl()
    val book = sample(listOf(0L, 0L, 0L), currentIndex = 2, position = 0L)

    assertEquals(BookOverviewCategory.CURRENT, book.category, "BSH-01: reaching chapter three must not appear as an unstarted book")
  }

  private fun assertKnownDurationControl() {
    val durations = listOf(60_000L, 60_000L, 60_000L)
    assertEquals(BookOverviewCategory.NOT_STARTED, sample(durations, currentIndex = 0, position = 0L).category)
    assertEquals(BookOverviewCategory.CURRENT, sample(durations, currentIndex = 1, position = 5_000L).category)
    assertEquals(BookOverviewCategory.FINISHED, sample(durations, currentIndex = 2, position = 60_000L).category)
  }

  private fun sample(
    durations: List<Long>,
    currentIndex: Int,
    position: Long,
  ): Book {
    val chapters = durations.map { chapter(duration = it) }
    return book(chapters = chapters, currentChapter = chapters[currentIndex].id, time = position)
  }
}
