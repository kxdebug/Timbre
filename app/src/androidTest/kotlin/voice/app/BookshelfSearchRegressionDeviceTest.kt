package voice.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.data.BookId
import voice.core.data.ChapterId
import voice.core.online.OnlineSearchResult
import voice.core.online.OnlineUri
import voice.core.playback.session.MediaId
import voice.core.playback.session.toMediaIdOrNull
import voice.core.ui.VoiceTheme
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import voice.core.strings.R as StringsR

/** Actual search composables with isolated stores; playback uses an independent real MediaSession. */
@RunWith(AndroidJUnit4::class)
class BookshelfSearchRegressionDeviceTest {
  @get:Rule
  val compose = createComposeRule()

  private lateinit var fixture: BookshelfSearchDeviceFixtures
  private var visible by mutableStateOf(true)
  private var contentShown = false
  private val opened = CopyOnWriteArrayList<BookId>()

  @Before
  fun prepare() {
    fixture = BookshelfSearchDeviceFixtures("BSH-search")
  }

  @After
  fun cleanup() {
    try {
      if (contentShown) {
        compose.runOnIdle { visible = false }
        compose.waitForIdle()
      }
    } finally {
      if (::fixture.isInitialized) fixture.close()
    }
  }

  @Test
  fun bsh04TheRealDetailsRemoveButtonForgetsFolderMembership() {
    arrangeFiledBook()
    showDetails()
    removeFromDetails()
    val actual = runBlocking { fixture.collections.state.first() }
    fixture.note(
      "BSH04 after actual remove click: shelfMissing=${runBlocking {
        fixture.service.shelfBook("$BOOKSHELF_SEARCH_SOURCE::book") == null
      }} folders=${actual.bookFolders}",
    )
    assertNull(actual.bookFolders[fixture.bookId.value], "BSH-04: search details removal retained the stable book ID's folder membership")
    assertEquals(listOf("BSH History"), actual.collections.map { it.name })
  }

  @Test
  fun bsh04AddingTheBookAgainAfterDetailsRemovalReturnsItToTheMainShelf() {
    arrangeFiledBook()
    showDetails()
    removeFromDetails()
    compose.onNodeWithText(text(StringsR.string.online_shelf_add)).performClick()
    awaitText(text(StringsR.string.online_shelf_remove))
    assertNotNull(runBlocking { fixture.service.shelfBook("$BOOKSHELF_SEARCH_SOURCE::book") })
    val actual = runBlocking { fixture.collections.state.first() }
    fixture.note("BSH04 actual remove/add UI round trip: membership=${actual.bookFolders[fixture.bookId.value]}")
    assertNull(actual.bookFolders[fixture.bookId.value], "BSH-04: re-adding silently returned the book to its old folder")
  }

  @Test
  fun bsh05ExactDuplicateResultsRenderOneBookWithoutDuplicateLazyKeys() {
    val result = OnlineSearchResult(BOOKSHELF_SEARCH_SOURCE, "same", "BSH duplicate result")
    fixture.backend.results = listOf(result, result)
    fixture.note("BSH05 exact duplicates passed to actual OnlineSearchResults; expected one visible row")
    showResults()
    awaitText(result.title)
    compose.onAllNodesWithText(result.title).assertCountEquals(1)
  }

  @Test
  fun bsh05DistinctIdentitiesWhoseOldConcatenatedKeysCollideBothRemainVisible() {
    val first = OnlineSearchResult(BOOKSHELF_SEARCH_SOURCE, "ab", "CollisionSuffix")
    val second = OnlineSearchResult(BOOKSHELF_SEARCH_SOURCE, "a", "bCollisionSuffix")
    fixture.backend.results = listOf(first, second)
    fixture.note("BSH05 distinct IDs ab/a with colliding old source+bookId+title strings; expected two rows")
    showResults()
    awaitText(first.title)
    compose.onAllNodesWithText(first.title).assertCountEquals(1)
    compose.onAllNodesWithText(second.title).assertCountEquals(1)
  }

  @Test
  fun bsh05RepeatedIdentityWithUpdatedMetadataStillRendersOnlyOneBook() {
    val first = OnlineSearchResult(BOOKSHELF_SEARCH_SOURCE, "same", "BSH earlier title")
    val second = first.copy(title = "BSH updated title")
    fixture.backend.results = listOf(first, second)
    showResults()
    compose.waitUntil(5_000) {
      compose.onAllNodes(hasText(first.title) or hasText(second.title)).fetchSemanticsNodes().isNotEmpty()
    }
    compose.onAllNodes(hasText(first.title) or hasText(second.title)).assertCountEquals(1)
  }

  @Test
  fun controlDifferentBookIdsWithTheSameTitleBothRender() {
    fixture.backend.results = listOf(
      OnlineSearchResult(BOOKSHELF_SEARCH_SOURCE, "first", "BSH shared title"),
      OnlineSearchResult(BOOKSHELF_SEARCH_SOURCE, "second", "BSH shared title"),
    )
    showResults()
    awaitText("BSH shared title")
    compose.onAllNodesWithText("BSH shared title").assertCountEquals(2)
  }

  @Test
  fun bsh07ChoosingChapterTwoInDetailsMovesTheAlreadyReadySession() {
    runBlocking {
      fixture.seed()
      fixture.prepareReadyQueue()
    }
    val before = runBlocking { fixture.snapshot() }
    assertEquals("c1", chapterOf(before.mediaId), "Arrangement: an actual paused READY queue must hold c1")
    showDetails()
    compose.onNodeWithText("BSH second chapter").performClick()
    compose.waitUntil(5_000) { opened.isNotEmpty() }
    assertEquals(listOf(fixture.bookId), opened.toList())
    val actual = runBlocking { fixture.playAndSnapshot() }
    fixture.note(
      "BSH07 real detail click c2, navigation-only callback=$opened, before=$before actualSession=$actual; independent session/controller integration, not app navigation E2E",
    )
    assertEquals("c2", chapterOf(actual.mediaId), "BSH-07: the loaded same-book queue ignored the explicit chapter choice")
    assertTrue(actual.positionMs < 2_000, "The explicit choice starts c2 from zero")
  }

  @Test
  fun bsh07AnOldChapterPositionTickCannotEraseTheDetailsChapterChoice() {
    runBlocking {
      fixture.seed()
      assertNotNull(fixture.catalog.content(fixture.bookId))
    }
    showDetails()
    compose.onNodeWithText("BSH second chapter").performClick()
    compose.waitUntil(5_000) { opened.isNotEmpty() }
    val selected = runBlocking { assertNotNull(fixture.catalog.content(fixture.bookId)) }
    assertEquals(
      "c2",
      OnlineUri.parse(selected.currentChapter.value)?.chapterId,
      "Arrangement: the real click installed the c2 start marker",
    )
    fixture.catalog.updatePosition(fixture.bookId, ChapterId(OnlineUri.build(BOOKSHELF_SEARCH_SOURCE, "book", "c1")), 12_001)
    val actual = runBlocking { assertNotNull(fixture.catalog.content(fixture.bookId)) }
    fixture.note(
      "BSH07 click c2 then controlled old-c1 position callback: actual=${actual.currentChapter.value}/${actual.positionInChapter}; catalog component scheduling, not real PositionUpdater",
    )
    assertEquals("c2", OnlineUri.parse(actual.currentChapter.value)?.chapterId)
  }

  private fun arrangeFiledBook() {
    runBlocking {
      fixture.seed()
      fixture.collections.importBooks("BSH History", listOf(fixture.bookId))
      val state = fixture.collections.state.first()
      assertEquals(state.collections.single().id, state.bookFolders[fixture.bookId.value])
    }
  }

  private fun removeFromDetails() {
    awaitText(text(StringsR.string.online_shelf_remove))
    compose.onNodeWithText(text(StringsR.string.online_shelf_remove)).assertIsEnabled().performClick()
    awaitText(text(StringsR.string.online_shelf_add))
    assertNull(runBlocking { fixture.service.shelfBook("$BOOKSHELF_SEARCH_SOURCE::book") })
  }

  private fun showDetails() {
    compose.setContent { VoiceTheme { if (visible) fixture.Details { opened += it } } }
    contentShown = true
    awaitText("BSH second chapter")
  }

  private fun showResults() {
    compose.setContent { VoiceTheme { if (visible) fixture.Results() } }
    contentShown = true
  }

  private fun awaitText(value: String) {
    compose.waitUntil(5_000) { compose.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty() }
  }

  private fun text(id: Int): String = fixture.application.getString(id)

  private fun chapterOf(raw: String?): String? = when (val id = raw?.toMediaIdOrNull()) {
    is MediaId.Chapter -> OnlineUri.parse(id.chapterId.value)?.chapterId
    is MediaId.ChapterMark -> OnlineUri.parse(id.chapterId.value)?.chapterId
    else -> null
  }
}
