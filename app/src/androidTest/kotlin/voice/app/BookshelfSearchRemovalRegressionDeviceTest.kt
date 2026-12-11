package voice.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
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
import voice.core.online.OnlineBook
import voice.core.online.OnlineUri
import voice.core.ui.VoiceTheme
import voice.features.bookOverview.search.LocalOnlineShelfRemoval
import voice.features.bookOverview.search.OnlineShelfRemoval
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import voice.core.strings.R as StringsR

/** The archived fixture and its original folder store are bound to the production removal coordinator. */
@RunWith(AndroidJUnit4::class)
class BookshelfSearchRemovalRegressionDeviceTest {
  @get:Rule
  val compose = createComposeRule()

  private lateinit var fixture: BookshelfSearchDeviceFixtures
  private var visible by mutableStateOf(true)
  private var contentShown = false
  private val controlId = BookId(OnlineUri.buildBookUri(BOOKSHELF_SEARCH_SOURCE, "removal-control"))
  private lateinit var folderId: String

  @Before
  fun prepare() {
    fixture = BookshelfSearchDeviceFixtures("BSH04-coordinator")
    runBlocking {
      fixture.seed()
      fixture.service.addToShelf(
        OnlineBook(BOOKSHELF_SEARCH_SOURCE, "removal-control", "BSH removal control", chapters = searchDeviceChapters()),
      )
      fixture.collections.importBooks("BSH History", listOf(fixture.bookId, controlId))
      val before = fixture.collections.state.first()
      folderId = before.collections.single().id
      assertEquals(folderId, before.bookFolders[fixture.bookId.value])
      assertEquals(folderId, before.bookFolders[controlId.value])
    }
    val originalJson = File(fixture.root, "folders/datastore/shelfCollections.json")
    assertTrue(originalJson.isFile)
    fixture.note(
      "BSH04 production coordinator uses same collections instance; original JSON=$originalJson; target=${fixture.bookId.value}; control=${controlId.value}",
    )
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
  fun actualDetailsRemovalForgetsOnlyTheSelectedBooksMembership() {
    showDetails()
    removeFromDetails()
    assertFolderAndControlSurvive()
  }

  @Test
  fun addingAgainAfterTheSameDetailsRemovalReturnsTheBookToTheMainShelf() {
    showDetails()
    removeFromDetails()
    compose.onNodeWithText(text(StringsR.string.online_shelf_add)).performClick()
    awaitText(text(StringsR.string.online_shelf_remove))
    assertNotNull(runBlocking { fixture.service.shelfBook("$BOOKSHELF_SEARCH_SOURCE::book") })
    assertFolderAndControlSurvive()
  }

  private fun showDetails() {
    val removal = OnlineShelfRemoval(fixture.service, fixture.collections)
    compose.setContent {
      VoiceTheme {
        CompositionLocalProvider(LocalOnlineShelfRemoval provides removal) {
          if (visible) fixture.Details()
        }
      }
    }
    contentShown = true
    awaitText("BSH second chapter")
    awaitText(text(StringsR.string.online_shelf_remove))
  }

  private fun removeFromDetails() {
    compose.onNodeWithText(text(StringsR.string.online_shelf_remove)).assertIsEnabled().performClick()
    awaitText(text(StringsR.string.online_shelf_add))
    assertNull(runBlocking { fixture.service.shelfBook("$BOOKSHELF_SEARCH_SOURCE::book") })
  }

  private fun assertFolderAndControlSurvive() {
    val after = runBlocking { fixture.collections.state.first() }
    assertNull(after.bookFolders[fixture.bookId.value])
    assertEquals(folderId, after.bookFolders[controlId.value])
    assertEquals(listOf(folderId), after.collections.map { it.id })
    assertNotNull(runBlocking { fixture.service.shelfBook("$BOOKSHELF_SEARCH_SOURCE::removal-control") })
    fixture.note(
      "BSH04 after real button steps, same original JSON: memberships=${after.bookFolders}, folder=${after.collections.single().id}",
    )
  }

  private fun awaitText(value: String) {
    compose.waitUntil(5_000) { compose.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty() }
  }

  private fun text(id: Int): String = fixture.application.getString(id)
}
