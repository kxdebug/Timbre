package voice.features.bookOverview.collections.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.runner.RunWith
import voice.core.data.BookId
import voice.core.online.OnlineUri
import voice.features.bookOverview.collections.model.ShelfCollection
import voice.features.bookOverview.collections.model.ShelfCollectionsState
import voice.features.bookOverview.collections.model.ShelfCollectionsStore
import voice.features.bookOverview.overview.BookOverviewCategory
import voice.features.bookOverview.overview.BookOverviewItemViewState
import voice.features.bookOverview.overview.BookOverviewLayoutMode
import voice.features.bookOverview.overview.BookOverviewViewState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

@Suppress("DEPRECATION")
@RunWith(AndroidJUnit4::class)
class ShelfLibraryWorkflowTest {
  @get:Rule
  val composeRule = createComposeRule()

  private val local = BookId("file:///audiobooks/local")
  private val online = BookId(OnlineUri.buildBookUri("source", "online"))
  private val member = BookId("file:///audiobooks/member")
  private val unselected = BookId("file:///audiobooks/unselected")
  private lateinit var store: ShelfCollectionsStore
  private lateinit var ui: ShelfCollectionsUi
  private lateinit var snapshots: MutableStateFlow<ShelfCollectionsState>
  private lateinit var target: ShelfCollection
  private lateinit var source: ShelfCollection
  private lateinit var empty: ShelfCollection
  private val openedBooks = mutableListOf<BookId>()

  @Test
  fun `main shelf hides books assigned to folders but they remain available in their folder`() {
    showShelf(allInFolder = true)

    assertOrganizedRoot()
    composeRule.onNodeWithText("History").performTouchInput { click() }
    composeRule.runOnIdle { assertEquals(target, ui.activeFolder) }
    composeRule.onNodeWithText("Local book").assertIsDisplayed()
    composeRule.onNodeWithText("Local book").performTouchInput { click() }
    composeRule.runOnIdle { assertEquals(listOf(local), openedBooks) }
  }

  @Test
  fun `main shelf grid shows the passive organized empty state when all books belong to folders`() {
    showShelf(layout = BookOverviewLayoutMode.Grid, allInFolder = true)

    assertOrganizedRoot()
  }

  @Test
  fun `a folder without books is not offered as a move source`() {
    showShelf(withEmptyFolder = true)

    composeRule.onNodeWithContentDescription("More options").performTouchInput { click() }
    composeRule.onNodeWithText("Batch move").performTouchInput { click() }
    composeRule.onNodeWithText("Move a folder").assertIsDisplayed()

    composeRule.onNode(hasText("Empty") and hasAnyAncestor(isDialog())).assertIsNotEnabled()
    composeRule.onNode(hasText("History") and hasAnyAncestor(isDialog())).assertIsEnabled()
  }

  @Test
  fun `folder menu moves only selected local and online books and hides them from the home shelf`() {
    showShelf()
    openFolderSelection()

    composeRule.onNode(hasText("Already here") and hasAnyAncestor(isDialog())).assertDoesNotExist()
    clickDialogRow("Local book")
    clickDialogRow("Online book")
    composeRule.onNodeWithText("Add 2 books here").performClick()
    composeRule.waitUntil(5_000) {
      ui.dialog == null && ui.state.bookFolders[local.value] == target.id && ui.state.bookFolders[online.value] == target.id
    }

    coVerify(exactly = 1) { store.moveAll(setOf(local, online), target.id) }
    assertEquals(
      mapOf(member.value to target.id, online.value to target.id, local.value to target.id, unselected.value to source.id),
      snapshots.value.bookFolders,
    )
    assertOrganizedRoot()
    composeRule.runOnIdle {
      assertNull(ui.activeFolder)
    }

    composeRule.onNodeWithText("History").performTouchInput { click() }
    composeRule.onNodeWithText("Local book").assertIsDisplayed()
    composeRule.onNodeWithText("Online book").assertIsDisplayed()
    composeRule.onNodeWithText("Already here").assertIsDisplayed()
    composeRule.onNodeWithText("Leave here").assertDoesNotExist()
  }

  @Test
  fun `batch export sends the picked books of a folder back to the main shelf`() {
    showShelf()
    composeRule.onNodeWithContentDescription("More options").performTouchInput { click() }
    composeRule.onNodeWithText("Batch export").performTouchInput { click() }
    composeRule.onNode(hasText("History") and hasAnyAncestor(isDialog())).performTouchInput { click() }
    composeRule.onNodeWithText("Back to the main shelf").assertIsDisplayed()
    clickDialogRow("Already here")
    composeRule.onNodeWithText("Move 1 book to the main shelf").performClick()
    composeRule.waitUntil(5_000) { ui.dialog == null && ui.state.bookFolders[member.value] == null }

    coVerify(exactly = 1) { store.moveAll(setOf(member), null) }
    composeRule.onNodeWithText("Already here").assertIsDisplayed()
  }

  @Test
  fun `canceling folder selection leaves shelf memberships unchanged`() {
    showShelf()
    val before = snapshots.value
    openFolderSelection()
    clickDialogRow("Local book")
    composeRule.onNodeWithContentDescription("Cancel").performClick()
    composeRule.runOnIdle {
      assertNull(ui.dialog)
      assertNull(ui.activeFolder)
    }
    assertEquals(before, snapshots.value)
    coVerify(exactly = 0) { store.moveAll(any(), any()) }
    assertRootShowsOnlyUnfiledBooks()
  }

  @Test
  fun `long press drag moves an unfiled book onto a folder and removes it from the root`() {
    showShelf(withParentPager = true)
    assertRootShowsOnlyUnfiledBooks()

    val sourceBounds = composeRule.onNodeWithText("Local book").fetchSemanticsNode().boundsInRoot
    val targetBounds = composeRule.onNodeWithText("History").fetchSemanticsNode().boundsInRoot
    composeRule.onNodeWithText("Local book").performTouchInput {
      down(center)
      advanceEventTime(650)
      moveTo(targetBounds.center - sourceBounds.topLeft, delayMillis = 32)
      up()
    }
    composeRule.waitUntil(5_000) {
      !ui.drag.dragging && ui.state.bookFolders[local.value] == target.id
    }

    coVerify(exactly = 1) { store.moveAll(setOf(local), target.id) }
    assertOrganizedRoot()
    composeRule.runOnIdle { assertNull(ui.activeFolder) }
    composeRule.onNodeWithText("History").performTouchInput { click() }
    composeRule.onNodeWithText("Local book").assertIsDisplayed()
    composeRule.onNodeWithText("Already here").assertIsDisplayed()
    composeRule.onNodeWithText("Online book").assertDoesNotExist()
  }

  @Test
  fun `books stay visible while the folder store is still loading`() {
    val book = BookId("file:///audiobooks/local")
    val loadingStore = mockk<ShelfCollectionsStore>(relaxed = true) {
      every { state } returns MutableSharedFlow<ShelfCollectionsState>()
      every { coverFile(any()) } returns null
    }
    lateinit var ui: ShelfCollectionsUi

    composeRule.setContent {
      ui = rememberShelfCollectionsUi(loadingStore)
      MaterialTheme {
        ShelfLibraryContent(
          viewState = BookOverviewViewState.Loading.copy(
            books = mapOf(BookOverviewCategory.NOT_STARTED to mapOf(book to item(book, "Local book"))),
            booksLoaded = true,
            isLoading = false,
          ),
          collections = ui,
          onBookClick = {},
          onBookLongClick = {},
          onRetryImport = {},
          onPermissionBugCardClick = {},
        )
      }
    }

    composeRule.runOnIdle { assertEquals(true, ui.loading) }
    composeRule.onNodeWithText("Local book").assertIsDisplayed()
  }

  private fun clickDialogRow(text: String) {
    // The list of a dialog is a lazy column: a row below the fold is not composed
    // until it is scrolled to, which a small test window makes easy to hit.
    composeRule.onNode(hasScrollToNodeAction() and hasAnyAncestor(isDialog()))
      .performScrollToNode(hasText(text))
    composeRule.onNode(hasText(text) and hasAnyAncestor(isDialog())).performTouchInput { click() }
  }

  private fun openFolderSelection() {
    composeRule.onNodeWithContentDescription("More options").performTouchInput { click() }
    composeRule.onNodeWithText("Batch import").performTouchInput { click() }
    composeRule.onNodeWithText("Import into folder").assertIsDisplayed()
    composeRule.onNode(hasText("History") and hasAnyAncestor(isDialog())).performTouchInput { click() }
    composeRule.onNodeWithText("Add books to folder").assertIsDisplayed()
    composeRule.runOnIdle {
      assertEquals(target, assertIs<FolderDialog.AddBooks>(ui.dialog).folder)
    }
  }

  private fun assertRootShowsOnlyUnfiledBooks() {
    composeRule.onNodeWithText("Your books are in folders").assertDoesNotExist()
    composeRule.onNodeWithText("Import books").assertDoesNotExist()
    composeRule.onNodeWithText("Add").assertDoesNotExist()
    val content = composeRule.onNode(hasScrollToNodeAction() and hasAnyAncestor(hasTestTag("shelf-book-content")))
    content.performScrollToNode(hasText("Local book"))
    composeRule.onNodeWithText("Local book").assertIsDisplayed()
    composeRule.onNodeWithText("Online book").assertDoesNotExist()
    composeRule.onNodeWithText("Already here").assertDoesNotExist()
    composeRule.onNodeWithText("Leave here").assertDoesNotExist()
  }

  private fun assertOrganizedRoot() {
    composeRule.onNodeWithText("Your books are in folders").assertIsDisplayed()
    composeRule.onNodeWithText("Open a folder above to view and listen to your books.").assertIsDisplayed()
    composeRule.onNodeWithText("No books outside folders").assertDoesNotExist()
    composeRule.onNodeWithText("Import books").assertDoesNotExist()
    composeRule.onNodeWithText("Add").assertDoesNotExist()
    composeRule.onNodeWithText("Local book").assertDoesNotExist()
    composeRule.onNodeWithText("Online book").assertDoesNotExist()
    composeRule.onNodeWithText("Already here").assertDoesNotExist()
    composeRule.onNodeWithText("Leave here").assertDoesNotExist()
  }

  private fun showShelf(
    layout: BookOverviewLayoutMode = BookOverviewLayoutMode.List,
    allInFolder: Boolean = false,
    withParentPager: Boolean = false,
    withEmptyFolder: Boolean = false,
  ) {
    target = ShelfCollection("history", "History")
    source = ShelfCollection("science", "Science")
    empty = ShelfCollection("empty", "Empty")
    val memberships = if (allInFolder) {
      listOf(local, online, member, unselected).associate { it.value to target.id }
    } else {
      mapOf(member.value to target.id, online.value to source.id, unselected.value to source.id)
    }
    snapshots = MutableStateFlow(
      ShelfCollectionsState(
        collections = listOf(target, source) + if (withEmptyFolder) listOf(empty) else emptyList(),
        bookFolders = memberships,
        createFolderHintShown = true,
      ),
    )
    store = mockk(relaxed = true) {
      every { state } returns snapshots
      every { coverFile(any()) } returns null
      coEvery { moveAll(any(), any()) } coAnswers {
        val ids = firstArg<Collection<BookId>>()
        val destination = secondArg<String?>()
        val current = snapshots.value
        snapshots.value = current.copy(
          bookFolders = if (destination == null) {
            current.bookFolders - ids.map { it.value }.toSet()
          } else {
            current.bookFolders + ids.associate { it.value to destination }
          },
        )
      }
    }
    val books: Map<BookId, State<BookOverviewItemViewState>> = linkedMapOf(
      local to item(local, "Local book"),
      online to item(online, "Online book"),
      member to item(member, "Already here"),
      unselected to item(unselected, "Leave here"),
    )
    composeRule.setContent {
      ui = rememberShelfCollectionsUi(store)
      MaterialTheme {
        val shelfContent: @Composable () -> Unit = {
          ShelfLibraryContent(
            viewState = BookOverviewViewState.Loading.copy(
              books = mapOf(BookOverviewCategory.NOT_STARTED to books),
              layoutMode = layout,
              booksLoaded = true,
              isLoading = false,
            ),
            collections = ui,
            onBookClick = { openedBooks += it },
            onBookLongClick = {},
            onRetryImport = {},
            onPermissionBugCardClick = {},
          )
        }
        if (withParentPager) {
          val pagerState = rememberPagerState(pageCount = { 2 })
          HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            userScrollEnabled = !ui.drag.dragging,
          ) { page ->
            if (page == 0) shelfContent()
          }
        } else {
          shelfContent()
        }
        ShelfCollectionDialogs(ui, listOf(books), booksLoaded = true)
      }
    }
    composeRule.runOnIdle { assertEquals(false, ui.loading) }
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
