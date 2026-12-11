package voice.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.data.Book
import voice.core.data.backup.BackupBookSelection
import voice.features.bookOverview.collections.model.ShelfCollectionsStore
import voice.features.bookOverview.overview.BookOverviewCategory
import voice.features.bookOverview.overview.category
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class BookshelfStateRegressionDeviceTest {
  private lateinit var fixture: BookshelfStateDeviceFixtures

  @Before
  fun prepareIsolatedFixture() {
    fixture = BookshelfStateDeviceFixtures()
  }

  @After
  fun closeFixture() {
    if (::fixture.isInitialized) fixture.close()
  }

  @Test
  fun BSH01_knownDurationsKeepThreeCategoriesAfterRoomRoundTrip() = runBlocking<Unit> {
    DataRepositoryDeviceFixtures().use { data -> assertKnownDurationControl(data) }
  }

  @Test
  fun BSH01_unknownLaterChaptersDoNotMarkTheBookFinished() = runBlocking<Unit> {
    DataRepositoryDeviceFixtures().use { data ->
      assertKnownDurationControl(data)
      val book = fixture.roomBook(data, "partial-duration", listOf(10_000L, 0L, 0L), currentIndex = 0, position = 5_000L)
      assertCategory("partial-duration", book, BookOverviewCategory.CURRENT)
    }
  }

  @Test
  fun BSH01_laterUnknownDurationChapterCountsAsStarted() = runBlocking<Unit> {
    DataRepositoryDeviceFixtures().use { data ->
      assertKnownDurationControl(data)
      val book = fixture.roomBook(data, "all-unknown", listOf(0L, 0L, 0L), currentIndex = 2, position = 0L)
      assertCategory("all-unknown", book, BookOverviewCategory.CURRENT)
    }
  }

  @Test
  fun BSH03_defaultFolderOrderAndMembershipSurviveDiskBackup() = runBlocking<Unit> {
    val source = fixture.populatedStore("default-source")
    assertBackupRoundTrip(source, "default-destination", listOf("A", "B"))
  }

  @Test
  fun BSH03_manualTileOrderSurvivesDiskBackup() = runBlocking<Unit> {
    val source = fixture.populatedStore("reordered-source")
    assertBackupRoundTrip(source, "control-destination", listOf("A", "B"))
    val folders = source.state.first().collections
    val reorderedKeys = listOf(folders[1].id, folders[0].id)

    source.reorderTiles(reorderedKeys, folders.mapTo(mutableSetOf()) { it.id })

    assertEquals(
      listOf("B", "A"),
      fixture.displayedNames(source.state.first()),
      "Prerequisite: source shelfTiles must actually display the manual order",
    )
    assertBackupRoundTrip(source, "reordered-destination", listOf("B", "A"))
  }

  private suspend fun assertKnownDurationControl(data: DataRepositoryDeviceFixtures) {
    val durations = listOf(60_000L, 60_000L, 60_000L)
    val cases = listOf(
      Triple(0, 0L, BookOverviewCategory.NOT_STARTED),
      Triple(1, 5_000L, BookOverviewCategory.CURRENT),
      Triple(2, 60_000L, BookOverviewCategory.FINISHED),
    )
    cases.forEach { (index, position, expected) ->
      val book = fixture.roomBook(data, "known-${expected.name}", durations, currentIndex = index, position = position)
      assertCategory("known-${expected.name}", book, expected)
    }
  }

  private fun assertCategory(
    scenario: String,
    book: Book,
    expected: BookOverviewCategory,
  ) {
    val actual = book.category
    fixture.record(
      "BSH-01",
      scenario,
      mapOf(
        "layer" to "real-Room-BookContentRepo-ChapterRepo-BookRepository-category",
        "chapterIds" to book.chapters.joinToString { it.id.value },
        "durations" to book.chapters.joinToString { it.duration.toString() },
        "currentChapter" to book.content.currentChapter.value,
        "currentIndex" to book.content.currentChapterIndex.toString(),
        "positionInChapter" to book.content.positionInChapter.toString(),
        "calculatedPosition" to book.position.toString(),
        "calculatedDuration" to book.duration.toString(),
        "expected" to expected.name,
        "actual" to actual.name,
      ),
    )
    assertEquals(expected, actual, "BSH-01: classification must account for chapter progress when duration metadata is incomplete")
  }

  private suspend fun assertBackupRoundTrip(
    source: ShelfCollectionsStore,
    destinationName: String,
    expectedNames: List<String>,
  ) {
    val before = source.state.first()
    val ids = before.bookFolders.keys
    assertEquals(2, ids.size)
    val contribution = fixture.contributor(source).save(BackupBookSelection.All, ids)
    val destination = fixture.store(destinationName)
    val result = fixture.contributor(destination).restore(contribution.payload, BackupBookSelection.All, ids.associateWith { it })
    val after = destination.state.first()
    val sourceOrder = fixture.displayedNames(before)
    val destinationOrder = fixture.displayedNames(after)
    fixture.record(
      "BSH-03",
      destinationName,
      mapOf(
        "layer" to "real-disk-ShelfCollectionsStore-Contributor-shelfTiles",
        "sourceCollectionNames" to before.collections.joinToString { it.name },
        "sourceTileOrder" to before.tileOrder.joinToString(),
        "sourceDisplayedNames" to sourceOrder.joinToString(),
        "destinationDisplayedNames" to destinationOrder.joinToString(),
        "expectedDisplayedNames" to expectedNames.joinToString(),
        "sourceMembership" to before.bookFolders.toString(),
        "destinationMembership" to after.bookFolders.toString(),
        "payload" to contribution.payload.toString(),
        "restored" to result.restored.toString(),
        "warnings" to result.warnings.joinToString(),
      ),
    )
    assertEquals(2, result.restored)
    assertTrue(result.warnings.isEmpty())
    assertEquals(before.bookFolders, after.bookFolders)
    assertEquals(expectedNames, sourceOrder)
    assertEquals(expectedNames, destinationOrder, "BSH-03: restored shelfTiles must keep the user's visible folder order")
  }
}
