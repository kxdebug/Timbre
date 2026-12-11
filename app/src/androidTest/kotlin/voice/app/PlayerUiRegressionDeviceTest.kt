package voice.app

import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.datastore.core.DataStore
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.common.rootGraphAs
import voice.core.data.Book
import voice.core.data.BookId
import voice.core.data.Bookmark
import voice.core.data.ChapterId
import voice.core.data.repo.BookContentRepo
import voice.core.data.repo.BookRepository
import voice.core.data.repo.BookmarkRepo
import voice.core.data.repo.ChapterRepo
import voice.core.data.store.AutoRewindAmountStore
import voice.core.data.store.CurrentBookStore
import voice.core.featureflag.ExperimentalPlaybackPersistenceQualifier
import voice.core.featureflag.FeatureFlag
import voice.core.featureflag.FeatureFlagValue
import voice.core.featureflag.KioskModeFeatureFlagQualifier
import voice.core.playback.PlayerController
import voice.core.playback.session.MediaId
import voice.core.playback.session.PlaybackService
import voice.core.playback.session.toMediaIdOrNull
import voice.core.ui.VoiceTheme
import voice.features.bookmark.BookmarkScreen
import voice.features.playbackScreen.BookPlayScreen
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import voice.core.strings.R as StringsR

@RunWith(AndroidJUnit4::class)
class PlayerUiRegressionDeviceTest {
  @get:Rule val compose = createComposeRule()

  @Inject lateinit var player: PlayerController

  @Inject lateinit var books: BookRepository

  @Inject lateinit var contents: BookContentRepo

  @Inject lateinit var chapters: ChapterRepo

  @Inject lateinit var bookmarks: BookmarkRepo
  @field:[Inject CurrentBookStore] lateinit var currentBook: DataStore<BookId?>
  @field:[Inject AutoRewindAmountStore] lateinit var autoRewind: DataStore<Int>
  @field:[Inject KioskModeFeatureFlagQualifier] lateinit var kioskMode: FeatureFlag<Boolean>
  @field:[Inject ExperimentalPlaybackPersistenceQualifier] lateinit var persistence: FeatureFlag<Boolean>

  private val context: Context get() = ApplicationProvider.getApplicationContext()
  private var controller: MediaController? = null
  private var shown = false
  private var visible by mutableStateOf(true)
  private var previousBook: BookId? = null
  private var previousRewind: Int? = null
  private var previousKiosk: FeatureFlagValue<Boolean>? = null
  private var previousPersistence: FeatureFlagValue<Boolean>? = null

  @Before
  fun prepare(): Unit = runBlocking {
    PlayerUiDeviceFixtures.assertIsolated(context)
    rootGraphAs<TestGraph>().inject(this@PlayerUiRegressionDeviceTest)
    assertTrue(contents.javaClass.name.contains("BookContentRepoImpl"), "PUI requires production Room, actual=${contents.javaClass.name}")
    previousBook = currentBook.data.first()
    previousRewind = autoRewind.data.first()
    previousKiosk = kioskMode.flow.first()
    previousPersistence = persistence.flow.first()
    kioskMode.overwrite(false)
    persistence.overwrite(false)
    val _ = autoRewind.updateData { 0 }
    Log.i(TAG, "BEGIN elapsed=${SystemClock.elapsedRealtime()} pid=${android.os.Process.myPid()}")
  }

  @After
  fun cleanup() {
    try {
      if (shown) {
        compose.runOnIdle { visible = false }
        compose.waitForIdle()
      }
    } finally {
      runBlocking {
        controller?.let { connection ->
          withContext(Dispatchers.Main.immediate) {
            if (connection.isConnected) {
              connection.pause()
              connection.clearMediaItems()
            }
            connection.release()
          }
        }
        previousRewind?.let { old -> val _ = autoRewind.updateData { old } }
        if (::currentBook.isInitialized) {
          val _ = currentBook.updateData { previousBook }
        }
        previousKiosk?.let { restore(kioskMode, it) }
        previousPersistence?.let { restore(persistence, it) }
      }
    }
  }

  @Test
  fun pui01HeldSliderGestureDoesNotSeekTheNextChapter(): Unit = runBlocking {
    val book = persist("pui01")
    preparePlayer(book)
    showPlayer(book.id)
    val slider = compose.onNodeWithContentDescription(text(StringsR.string.a11y_slider_playback_progress))
    withContext(Dispatchers.Main.immediate) {
      val connection = checkNotNull(controller)
      connection.seekTo(0, 57_000)
      connection.play()
    }
    val before = awaitState { it.chapter == book.chapters[0].id && it.playing && it.positionMs >= 57_000 }
    slider.performTouchInput {
      down(Offset(width * 0.95f, centerY))
      moveTo(Offset(width * 0.2f, centerY), delayMillis = 64)
    }
    var released = false
    try {
      val crossed = awaitState { it.chapter == book.chapters[1].id && it.playing }
      assertTrue(
        crossed.positionMs < 3_000,
        "PUI01 prerequisite: real auto transition entered the start of B while the same pointer was down: $crossed",
      )
      Log.i(TAG, "PUI01 pointer-held before=$before crossed=$crossed elapsed=${SystemClock.elapsedRealtime()}")
      slider.performTouchInput { up() }
      released = true
      delay(700)
      val after = snapshot()
      Log.i(TAG, "PUI01 pointer-up actual=$after oldGestureFraction=0.2 elapsed=${SystemClock.elapsedRealtime()}")
      assertTrue(
        after.chapter != book.chapters[1].id || after.positionMs < 7_000,
        "PUI01 the old A gesture must not seek B to about 12 seconds; before=$before crossed=$crossed after=$after",
      )
    } finally {
      if (!released) slider.performTouchInput { cancel() }
    }
  }

  @Test
  fun pui06ImeDoneSavesAndDismissesTheActualAddDialog(): Unit = runBlocking {
    val book = persist("pui06-ime")
    showBookmarks(book.id)
    openAndNameBookmark("PUI IME saved")
    compose.onNode(hasSetTextAction()).performImeAction()
    val saved = awaitBookmarks(book, 1)
    assertEquals("PUI IME saved", saved.single().title, "PUI06 prerequisite: the real IME callback reached the production repository")
    Log.i(
      TAG,
      "PUI06 IME inserted=${saved.map {
        it.id
      }} remainingInputs=${compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size}",
    )
    compose.onNode(hasSetTextAction()).assertDoesNotExist()
  }

  @Test
  fun pui06ImeDoneThenVisibleConfirmationDoesNotSaveTwice(): Unit = runBlocking {
    val book = persist("pui06-duplicate")
    showBookmarks(book.id)
    openAndNameBookmark("PUI IME unique")
    compose.onNode(hasSetTextAction()).performImeAction()
    val first = awaitBookmarks(book, 1)
    if (compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty()) {
      compose.onNodeWithText(text(StringsR.string.common_dialog_confirm)).performClick()
    }
    compose.waitForIdle()
    delay(300)
    val saved = bookmarks.bookmarks(book.content)
    Log.i(TAG, "PUI06 IME->confirm first=${first.map { it.id }} actual=${saved.map { it.id }}")
    assertEquals(1, saved.size, "PUI06 the same add dialog must commit at most once after IME Done")
  }

  @Test
  fun pui06ConfirmationButtonIsTheHealthyDismissControl(): Unit = runBlocking {
    val book = persist("pui06-confirm")
    showBookmarks(book.id)
    openAndNameBookmark("PUI button saved")
    compose.onNodeWithText(text(StringsR.string.common_dialog_confirm)).performClick()
    val saved = awaitBookmarks(book, 1)
    assertEquals("PUI button saved", saved.single().title)
    compose.onNode(hasSetTextAction()).assertDoesNotExist()
  }

  @Test
  fun pui07QuickBookmarkMatchesThePositionShownOnTheProductionScreen(): Unit = runBlocking {
    val book = persist("pui07")
    preparePlayer(book)
    withContext(Dispatchers.Main.immediate) { checkNotNull(controller).seekTo(0, 12_000) }
    val actualPlayer = awaitState { it.chapter == book.currentChapter.id && it.positionMs in 11_950..12_050 }
    delay(400)
    contents.put(book.content.copy(positionInChapter = 10_000))
    books.updatePlaybackPosition(book.id, book.currentChapter.id, 12_000, persist = false)
    assertEquals(10_000L, checkNotNull(contents.get(book.id)).positionInChapter, "PUI07 prerequisite: deterministic real Room save window")
    assertEquals(12_000L, books.positionFlow(book.id).first()?.positionInChapter, "PUI07 prerequisite: real position channel is newer")
    showPlayer(book.id)
    compose.waitUntil(5_000) {
      val nodes = compose.onAllNodesWithContentDescription(text(StringsR.string.a11y_slider_playback_progress)).fetchSemanticsNodes()
      nodes.isNotEmpty() && nodes.single().config[SemanticsProperties.StateDescription].contains("0:12")
    }
    val atClick = snapshot()
    assertTrue(atClick.positionMs in 11_950..12_050, "PUI07 prerequisite: controller still holds 12s at the gesture: $atClick")
    compose.onNodeWithContentDescription(text(StringsR.string.bookmark_title)).performTouchInput { longClick() }
    val saved = awaitBookmarks(book, 1)
    Log.i(
      TAG,
      "PUI07 controlled Room10s/live12s actualPlayer=$actualPlayer click=$atClick saved=${saved.single().time}; actual public screen and production resolver/repository",
    )
    assertEquals(
      12_000L,
      saved.single().time,
      "PUI07 quick bookmark must use the 12s already shown, with the persistence experiment disabled",
    )
  }

  private suspend fun persist(prefix: String): Book {
    val book = PlayerUiDeviceFixtures.localBook(context, prefix)
    chapters.putAll(book.chapters)
    contents.put(book.content)
    return checkNotNull(books.get(book.id))
  }

  private suspend fun preparePlayer(book: Book) {
    val _ = currentBook.updateData { book.id }
    val connection = withContext(Dispatchers.Main.immediate) {
      MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync()
    }.await()
    controller = connection
    withContext(Dispatchers.Main.immediate) {
      connection.pause()
      connection.clearMediaItems()
      player.playBook(book, autoPlay = false)
    }
    val _ = awaitState { it.chapter == book.currentChapter.id }
  }

  private fun showPlayer(id: BookId) {
    compose.setContent { VoiceTheme { if (visible) BookPlayScreen(id) } }
    shown = true
    compose.waitUntil(10_000) {
      compose.onAllNodesWithContentDescription(text(StringsR.string.a11y_slider_playback_progress)).fetchSemanticsNodes().isNotEmpty()
    }
  }

  private fun showBookmarks(id: BookId) {
    compose.setContent { VoiceTheme { if (visible) BookmarkScreen(id) } }
    shown = true
    compose.waitUntil(5_000) {
      compose.onAllNodesWithContentDescription(text(StringsR.string.common_action_add)).fetchSemanticsNodes().isNotEmpty()
    }
  }

  private fun openAndNameBookmark(name: String) {
    compose.onNodeWithContentDescription(text(StringsR.string.common_action_add)).performClick()
    compose.onNode(hasSetTextAction()).performTextInput(name)
  }

  private suspend fun awaitBookmarks(
    book: Book,
    count: Int,
  ): List<Bookmark> = withTimeout(5_000) {
    var result = bookmarks.bookmarks(book.content)
    while (result.size < count) {
      delay(50)
      result = bookmarks.bookmarks(book.content)
    }
    compose.waitForIdle()
    result
  }

  private suspend fun awaitState(predicate: (Snapshot) -> Boolean): Snapshot = withTimeout(10_000) {
    var state = snapshot()
    while (!predicate(state)) {
      delay(50)
      state = snapshot()
    }
    state
  }

  private suspend fun snapshot(): Snapshot = withContext(Dispatchers.Main.immediate) {
    val connection = checkNotNull(controller)
    val raw = connection.currentMediaItem?.mediaId
    val chapter = when (val id = raw?.toMediaIdOrNull()) {
      is MediaId.Chapter -> id.chapterId
      is MediaId.ChapterMark -> id.chapterId
      else -> null
    }
    Snapshot(chapter, connection.currentPosition, connection.isPlaying, SystemClock.elapsedRealtime())
  }

  private fun restore(
    flag: FeatureFlag<Boolean>,
    previous: FeatureFlagValue<Boolean>,
  ) {
    if (previous.isOverridden) flag.overwrite(previous.value) else flag.clearOverwrite()
  }

  private fun text(id: Int): String = context.getString(id)

  private data class Snapshot(
    val chapter: ChapterId?,
    val positionMs: Long,
    val playing: Boolean,
    val elapsed: Long,
  )

  private companion object {
    const val TAG = "PlayerUiRegression"
  }
}
