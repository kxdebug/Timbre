package voice.features.bookOverview.collections.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.runner.RunWith
import voice.core.data.BookId
import voice.features.bookOverview.collections.model.ShelfCollection
import voice.features.bookOverview.collections.model.ShelfCollectionsState
import voice.features.bookOverview.collections.model.ShelfCollectionsStore
import voice.features.bookOverview.overview.BookOverviewCategory
import voice.features.bookOverview.overview.BookOverviewItemViewState
import voice.features.bookOverview.overview.BookOverviewLayoutMode
import voice.features.bookOverview.overview.BookOverviewViewState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Suppress("DEPRECATION")
@RunWith(AndroidJUnit4::class)
class ShelfFolderNavigationTest {
  @get:Rule
  val composeRule = createComposeRule()

  private val first = ShelfCollection("history", "History")
  private val second = ShelfCollection("science", "Science")
  private lateinit var ui: ShelfCollectionsUi
  private lateinit var store: ShelfCollectionsStore
  private var longClicks = 0

  @Test
  fun `folder names switch directly and the selected folder scrolls into view`() {
    val folders = listOf(first, second) + (1..12).map { ShelfCollection("folder-$it", "Folder $it") }
    showLibrary(folders)

    composeRule.onNodeWithTag("shelf-folder-tabs").performScrollToNode(hasTestTag("shelf-folder-tab-${second.id}"))
    composeRule.onNodeWithTag("shelf-folder-tab-${second.id}").performTouchInput { click() }
    composeRule.runOnIdle { assertEquals(second, ui.activeFolder) }
    composeRule.onNodeWithTag("shelf-folder-tab-${second.id}").assertIsSelected()

    composeRule.runOnIdle { ui.open(folders.last()) }
    composeRule.onNodeWithTag("shelf-folder-tab-${folders.last().id}").assertIsDisplayed().assertIsSelected()
    // the folder row carries navigation only: no actions pinned behind the
    // scrolling pills, and no back arrow
    composeRule.onNodeWithContentDescription("Add books").assertDoesNotExist()
    composeRule.onNodeWithContentDescription("Delete folder").assertDoesNotExist()
    composeRule.onNodeWithText("Organize").assertDoesNotExist()
    composeRule.onNodeWithContentDescription("Back to main shelf").assertDoesNotExist()
  }

  @Test
  fun `only a right swipe past the distance threshold returns to the main shelf`() {
    showLibrary()
    val content = composeRule.onNodeWithTag("shelf-book-content")
    content.performTouchInput {
      swipe(Offset(width * 0.1f, height * 0.7f), Offset(width * 0.15f, height * 0.7f), 160)
    }
    composeRule.runOnIdle { assertEquals(first, ui.activeFolder) }
    content.performTouchInput { swipeLeft(durationMillis = 200) }
    composeRule.runOnIdle { assertEquals(first, ui.activeFolder) }
    content.performTouchInput { swipeRight(durationMillis = 200) }
    composeRule.runOnIdle { assertNull(ui.activeFolder) }
    composeRule.onNodeWithContentDescription("More options").assertIsDisplayed()
  }

  @Test
  fun `vertical book scrolling and horizontal tab scrolling retain the active folder`() {
    showLibrary(listOf(first, second) + (1..8).map { ShelfCollection("folder-$it", "Folder $it") })
    composeRule.onNodeWithTag("shelf-book-content").performTouchInput { swipeUp(durationMillis = 200) }
    composeRule.onNodeWithText("Book 0").assertIsNotDisplayed()
    composeRule.runOnIdle { assertEquals(first, ui.activeFolder) }
    composeRule.onNodeWithTag("shelf-folder-tabs").performTouchInput { swipeLeft(durationMillis = 200) }
    composeRule.runOnIdle { assertEquals(first, ui.activeFolder) }
    composeRule.onNodeWithTag("shelf-folder-tabs").performScrollToNode(hasTestTag("shelf-folder-tab-main"))
    composeRule.onNodeWithTag("shelf-folder-tab-main").performTouchInput { click() }
    composeRule.runOnIdle { assertNull(ui.activeFolder) }
  }

  @Test
  fun `long press drag and book long press do not trigger the return swipe`() {
    showLibrary()
    composeRule.onNodeWithText("Book 0").performTouchInput {
      down(center)
      advanceEventTime(650)
      moveTo(center + Offset(100f, 0f), delayMillis = 32)
    }
    composeRule.runOnIdle {
      assertTrue(ui.drag.dragging)
      assertEquals(first, ui.activeFolder)
    }
    composeRule.onNodeWithText("Book 0").performTouchInput {
      moveTo(center + Offset(150f, 0f), delayMillis = 32)
      up()
    }
    composeRule.runOnIdle {
      assertEquals(first, ui.activeFolder)
      assertFalse(ui.drag.dragging)
      assertEquals(0, longClicks)
    }
    composeRule.onNodeWithText("Book 0").performTouchInput {
      down(center)
      advanceEventTime(650)
      up()
    }
    composeRule.runOnIdle {
      assertEquals(first, ui.activeFolder)
      assertEquals(1, longClicks)
    }
  }

  @Test
  fun `dialog and pending writes suppress the return swipe`() {
    showLibrary()
    composeRule.runOnIdle { ui.edit(first) }
    composeRule.onNodeWithTag("shelf-book-content").performTouchInput { swipeRight(durationMillis = 200) }
    composeRule.runOnIdle {
      assertEquals(first, ui.activeFolder)
      assertIs<FolderDialog.Editor>(ui.dialog)
      ui.dismiss()
    }
    val gate = CompletableDeferred<Unit>()
    coEvery { store.save(any(), any(), any(), any()) } coAnswers { gate.await() }
    composeRule.runOnIdle { ui.save(first.id, first.name, null, false) }
    composeRule.onNodeWithTag("shelf-book-content").performTouchInput { swipeRight(durationMillis = 200) }
    composeRule.runOnIdle {
      assertTrue(ui.busy)
      assertEquals(first, ui.activeFolder)
      gate.complete(Unit)
    }
  }

  @Test
  fun `the shelf hub opens the book selection of a picked folder`() {
    showLibrary()
    composeRule.runOnIdle { ui.close() }
    composeRule.onNodeWithContentDescription("More options").performTouchInput { click() }
    composeRule.onNodeWithText("Batch import").performTouchInput { click() }
    composeRule.runOnIdle {
      assertEquals(FolderPickPurpose.ImportTarget, assertIs<FolderDialog.PickFolders>(ui.dialog).purpose)
      ui.pickFolder(first.id)
    }
    composeRule.runOnIdle {
      assertEquals(first, assertIs<FolderDialog.AddBooks>(ui.dialog).folder)
    }
  }

  @Test
  fun `folder cards no longer carry their own menu`() {
    showLibrary()
    composeRule.runOnIdle { ui.close() }

    composeRule.onNodeWithText("History").assertIsDisplayed()
    composeRule.onNodeWithContentDescription("Options for History").assertDoesNotExist()
    composeRule.onNodeWithText("Import books into this folder").assertDoesNotExist()
  }

  @Test
  fun `root batch remove entry opens the tile selection`() {
    showLibrary()
    composeRule.runOnIdle { ui.close() }
    composeRule.onNodeWithContentDescription("More options").performTouchInput { click() }
    composeRule.onNodeWithText("Remove folders").performTouchInput { click() }
    composeRule.runOnIdle { assertIs<FolderDialog.DeleteMany>(ui.dialog) }
  }

  private fun showLibrary(folders: List<ShelfCollection> = listOf(first, second)) {
    val books: Map<BookId, State<BookOverviewItemViewState>> = (0..24).associate { index ->
      val id = BookId("book-$index")
      id to mutableStateOf(
        BookOverviewItemViewState(
          name = "Book $index",
          author = null,
          cover = null,
          progress = 0f,
          id = id,
          remainingTime = "0:00",
        ),
      )
    }
    val snapshots = MutableStateFlow(
      ShelfCollectionsState(
        collections = folders,
        bookFolders = books.keys.associate { it.value to first.id },
        createFolderHintShown = true,
      ),
    )
    store = mockk(relaxed = true) { every { state } returns snapshots }
    composeRule.setContent {
      ui = rememberShelfCollectionsUi(store)
      MaterialTheme {
        ShelfLibraryContent(
          viewState = BookOverviewViewState.Loading.copy(
            books = mapOf(BookOverviewCategory.NOT_STARTED to books),
            layoutMode = BookOverviewLayoutMode.List,
            booksLoaded = true,
            isLoading = false,
          ),
          collections = ui,
          onBookClick = {},
          onBookLongClick = { longClicks++ },
          onRetryImport = {},
          onPermissionBugCardClick = {},
        )
      }
    }
    composeRule.runOnIdle { ui.open(first) }
  }
}
