package voice.features.bookOverview.collections.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coVerify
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
class ShelfAddBooksDialogRestorationTest {

  @get:Rule
  val composeRule = createComposeRule()

  @Test
  fun `restored batch selection survives empty candidates until books finish loading`() {
    val folder = ShelfCollection("history", "History")
    val selectedBookId = BookId("remembered")
    val collectionsSnapshot = MutableStateFlow(
      ShelfCollectionsState(collections = listOf(folder), createFolderHintShown = true),
    )
    val store = mockk<ShelfCollectionsStore>(relaxed = true) {
      every { state } returns collectionsSnapshot
    }
    val books = mutableStateOf(listOf(candidate(selectedBookId, "Remembered book")))
    val booksLoaded = mutableStateOf(true)
    val restorationTester = StateRestorationTester(composeRule)

    restorationTester.setContent {
      MaterialTheme {
        RestorableCollectionDialogs(
          store = store,
          folder = folder,
          books = books.value,
          booksLoaded = booksLoaded.value,
        )
      }
    }

    composeRule.onNodeWithText("Remembered book").performTouchInput { click() }
    composeRule.onNodeWithText("1 selected").assertExists()

    composeRule.runOnIdle {
      books.value = emptyList()
      booksLoaded.value = false
    }
    restorationTester.emulateSavedInstanceStateRestore()
    composeRule.onNodeWithText("Add books to folder").assertExists()

    composeRule.runOnIdle {
      books.value = listOf(candidate(selectedBookId, "Remembered book"))
      booksLoaded.value = true
    }
    composeRule.onNodeWithText("1 selected").assertExists()
    composeRule.onNodeWithText("Add 1 book here").performClick()

    coVerify(exactly = 1) { store.moveAll(setOf(selectedBookId), folder.id) }
  }

  private fun candidate(
    bookId: BookId,
    name: String,
  ): Map<BookId, State<BookOverviewItemViewState>> = mapOf(
    bookId to mutableStateOf(
      BookOverviewItemViewState(
        name = name,
        author = null,
        cover = null,
        progress = 0F,
        id = bookId,
        remainingTime = "0:00",
      ),
    ),
  )
}

@Composable
private fun RestorableCollectionDialogs(
  store: ShelfCollectionsStore,
  folder: ShelfCollection,
  books: Collection<Map<BookId, State<BookOverviewItemViewState>>>,
  booksLoaded: Boolean,
) {
  val ui = rememberShelfCollectionsUi(store)
  // Saved state: after a restore the dialog comes back from the dialog saver
  // and must not be opened a second time.
  var openOnce by rememberSaveable { mutableStateOf(true) }
  LaunchedEffect(ui) {
    snapshotFlow { ui.loading }.first { !it }
    if (openOnce) {
      openOnce = false
      ui.addBooks(folder)
    }
  }
  ShelfCollectionDialogs(ui, books, booksLoaded)
}
