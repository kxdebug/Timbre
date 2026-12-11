package voice.features.bookOverview.collections.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.junit.Rule
import org.junit.runner.RunWith
import voice.core.data.BookId
import voice.features.bookOverview.collections.model.ShelfCollection
import voice.features.bookOverview.collections.model.ShelfCollectionsState
import voice.features.bookOverview.collections.model.ShelfCollectionsStore
import voice.features.bookOverview.overview.BookOverviewItemViewState
import kotlin.test.Test

@Suppress("DEPRECATION")
@RunWith(AndroidJUnit4::class)
class ShelfAddBooksPendingTest {
  @get:Rule
  val composeRule = createComposeRule()

  @Test
  fun `a book that is still being imported is not offered for filing`() {
    val folder = ShelfCollection("history", "History")
    val stored = BookId("stored")
    val importing = BookId("importing")
    val snapshots = MutableStateFlow(
      ShelfCollectionsState(collections = listOf(folder), createFolderHintShown = true),
    )
    val store = mockk<ShelfCollectionsStore>(relaxed = true) {
      every { state } returns snapshots
      every { coverFile(any()) } returns null
    }
    val books: Map<BookId, State<BookOverviewItemViewState>> = linkedMapOf(
      stored to item(stored, "Stored book"),
      importing to item(importing, "Importing book"),
    )

    composeRule.setContent {
      val ui = rememberShelfCollectionsUi(store)
      MaterialTheme {
        LaunchedEffect(ui) {
          snapshotFlow { ui.loading }.first { !it }
          ui.addBooks(folder)
        }
        ShelfCollectionDialogs(ui, listOf(books), booksLoaded = true, pendingBookIds = setOf(importing))
      }
    }

    composeRule.onNodeWithText("Add books to folder").assertExists()
    composeRule.onNodeWithText("Stored book").assertExists()
    // filing an unstored book would leave a membership for a book that may
    // never exist
    composeRule.onNodeWithText("Importing book").assertDoesNotExist()
  }

  private fun item(
    id: BookId,
    title: String,
  ): State<BookOverviewItemViewState> = mutableStateOf(
    BookOverviewItemViewState(
      name = title,
      author = null,
      cover = null,
      progress = 0f,
      id = id,
      remainingTime = "0:00",
    ),
  )
}
