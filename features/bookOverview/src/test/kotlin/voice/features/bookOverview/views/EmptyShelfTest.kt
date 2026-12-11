package voice.features.bookOverview.views

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.runner.RunWith
import voice.features.bookOverview.collections.ui.ShelfLibraryContent
import voice.features.bookOverview.overview.BookOverviewLayoutMode
import voice.features.bookOverview.overview.BookOverviewViewState
import kotlin.test.Test

@RunWith(AndroidJUnit4::class)
class EmptyShelfTest {
  @get:Rule
  val compose = createComposeRule()

  @Test
  fun `empty list shelf shows passive instructions without an add action`() {
    showShelf(BookOverviewLayoutMode.List)
    assertInstructions()
  }

  @Test
  fun `empty grid shelf shows passive instructions without an add action`() {
    showShelf(BookOverviewLayoutMode.Grid)
    assertInstructions()
  }

  @Test
  fun `loading shelf does not claim that there are no books`() {
    showShelf(BookOverviewLayoutMode.List, booksLoaded = false)
    compose.onNodeWithText("No books on your shelf yet").assertDoesNotExist()
  }

  @Test
  fun `creating a folder hides the empty shelf instructions`() {
    val snapshots = kotlinx.coroutines.flow.MutableStateFlow(
      voice.features.bookOverview.collections.model.ShelfCollectionsState(),
    )
    val store = io.mockk.mockk<voice.features.bookOverview.collections.model.ShelfCollectionsStore>(relaxed = true)
    io.mockk.every { store.state } returns snapshots
    compose.setContent {
      val ui = voice.features.bookOverview.collections.ui.rememberShelfCollectionsUi(store)
      MaterialTheme {
        ShelfLibraryContent(
          viewState = BookOverviewViewState.Loading.copy(booksLoaded = true, isLoading = false),
          collections = ui,
          onBookClick = {},
          onBookLongClick = {},
          onRetryImport = {},
          onPermissionBugCardClick = {},
        )
      }
    }
    compose.onNodeWithText("No books on your shelf yet").assertIsDisplayed()
    compose.runOnIdle {
      snapshots.value = snapshots.value.copy(
        collections = listOf(voice.features.bookOverview.collections.model.ShelfCollection("test", "Test folder")),
      )
    }
    compose.onNodeWithText("Test folder").assertIsDisplayed()
    compose.onNodeWithText("No books on your shelf yet").assertDoesNotExist()
    compose.onNodeWithText("Open the player:", substring = true).assertDoesNotExist()
  }

  private fun showShelf(
    layout: BookOverviewLayoutMode,
    booksLoaded: Boolean = true,
  ) {
    compose.setContent {
      MaterialTheme {
        ShelfLibraryContent(
          viewState = BookOverviewViewState.Loading.copy(
            layoutMode = layout,
            booksLoaded = booksLoaded,
            isLoading = !booksLoaded,
          ),
          collections = null,
          onBookClick = {},
          onBookLongClick = {},
          onRetryImport = {},
          onPermissionBugCardClick = {},
        )
      }
    }
  }

  private fun assertInstructions() {
    compose.onNodeWithText("No books on your shelf yet").performScrollTo().assertIsDisplayed()
    compose.onNodeWithText("Open the player:", substring = true).performScrollTo().assertIsDisplayed()
    compose.onNodeWithText("Create a folder:", substring = true).performScrollTo().assertIsDisplayed()
    compose.onNodeWithText("Organize books:", substring = true).performScrollTo().assertIsDisplayed()
    compose.onNodeWithText("Add").assertDoesNotExist()
    compose.onAllNodes(hasClickAction()).assertCountEquals(0)
  }
}
