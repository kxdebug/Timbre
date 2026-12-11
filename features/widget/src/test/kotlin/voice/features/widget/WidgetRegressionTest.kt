package voice.features.widget

import android.app.Application
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.RemoteViews
import android.widget.TextView
import androidx.datastore.core.DataStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import voice.app.features.widget.BaseWidgetProvider
import voice.core.common.rootGraph
import voice.core.data.Book
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.PlaybackPosition
import voice.core.data.repo.BookRepository
import voice.core.online.OnlineBook
import voice.core.online.OnlineChapterStore
import voice.core.online.OnlinePlaybackCatalog
import voice.core.playback.notification.MainActivityIntentProvider
import voice.core.playback.playstate.PlayStateManager
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Real updater/trigger/receiver and RemoteViews; only the host transport, repository input and clock are controlled. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
@LooperMode(LooperMode.Mode.PAUSED)
class WidgetRegressionTest {

  @Test
  fun pui03_regularReapplyRestoresPlaybackControls() = runTest {
    Fixture(this, compact = false, present = false).use { fixture ->
      fixture.assertAbsentThenPresentReapply()
    }
  }

  @Test
  fun pui03_compactReapplyRestoresPlaybackControls() = runTest {
    Fixture(this, compact = true, present = false).use { fixture ->
      fixture.assertAbsentThenPresentReapply()
    }
  }

  @Test
  fun pui04_pausedSameChapterSeekRefreshesRenderedProgress() = runTest {
    Fixture(this).use { fixture ->
      fixture.startTrigger()
      assertEquals(100, fixture.renderedProgress())
      val before = fixture.books.value!!
      fixture.publish(before.update { it.copy(positionInChapter = 300_000L) })
      testScheduler.runCurrent()
      testScheduler.advanceTimeBy(4_500L)
      testScheduler.runCurrent()

      assertEquals(before.id, fixture.books.value!!.id)
      assertEquals(before.content.currentChapter, fixture.books.value!!.content.currentChapter)
      assertEquals(300_000L, fixture.books.value!!.content.positionInChapter)
      assertEquals(PlayStateManager.PlayState.Paused, fixture.playState.playState)
      assertEquals("A persisted seek in the same paused chapter must render 50% progress", 500, fixture.renderedProgress())
      assertEquals("05:00", fixture.renderedElapsed())
    }
  }

  @Test
  fun pui05_updateBroadcastOwnsRenderingUntilSubmitted() = runTest {
    Fixture(this).use { it.assertBroadcastOwnsRendering(optionsChanged = false) }
  }

  @Test
  fun pui05_optionsBroadcastOwnsRenderingUntilSubmitted() = runTest {
    Fixture(this).use { it.assertBroadcastOwnsRendering(optionsChanged = true) }
  }

  @Test
  fun control_presentRegularFirstApplyShowsPlaybackControls() = runTest {
    Fixture(this).use { fixture ->
      fixture.update()
      fixture.assertVisible(fixture.applyLatest())
      assertEquals(100, fixture.renderedProgress())
    }
  }

  @Test
  fun control_presentCompactFirstApplyShowsPlaybackControls() = runTest {
    Fixture(this, compact = true).use { fixture ->
      fixture.update()
      fixture.assertVisible(fixture.applyLatest())
      assertEquals(100, fixture.renderedProgress())
    }
  }

  @Test
  fun control_pausedChapterChangeRefreshesRenderedProgress() = runTest {
    Fixture(this).use { fixture ->
      fixture.startTrigger()
      assertEquals(100, fixture.renderedProgress())
      val book = fixture.books.value!!
      fixture.publish(book.update { it.copy(currentChapter = book.chapters[1].id, positionInChapter = 300_000L) })
      testScheduler.runCurrent()
      assertEquals(PlayStateManager.PlayState.Paused, fixture.playState.playState)
      assertEquals(500, fixture.renderedProgress())
      assertEquals("05:00", fixture.renderedElapsed())
    }
  }

  @Test
  fun control_playStateChangeRefreshesRenderedProgress() = runTest {
    Fixture(this).use { fixture ->
      fixture.startTrigger()
      assertEquals(100, fixture.renderedProgress())
      fixture.publish(fixture.books.value!!.update { it.copy(positionInChapter = 300_000L) })
      fixture.playState.playState = PlayStateManager.PlayState.Playing
      testScheduler.runCurrent()
      assertEquals(500, fixture.renderedProgress())
    }
  }

  @Test
  fun control_updateBroadcastEventuallyRenders() = runTest {
    Fixture(this).use { fixture ->
      fixture.assertBroadcastOwnsRendering(optionsChanged = false, hold = false)
    }
  }

  private class Fixture(
    private val testScope: TestScope,
    private val compact: Boolean = false,
    present: Boolean = true,
  ) : AutoCloseable {
    val application: Application = ApplicationProvider.getApplicationContext()
    val books = MutableStateFlow<Book?>(book())
    private val positions = MutableStateFlow<PlaybackPosition?>(PlaybackPosition(books.value!!.content.currentChapter, 60_000L))
    private val current = GateStore(if (present) books.value!!.id else null)
    val playState = PlayStateManager()
    private val manager = mockk<AppWidgetManager>()
    private val submissions = mutableListOf<RemoteViews>()
    private val previousGraph = runCatching { rootGraph }.getOrNull()
    private val receiver = BaseWidgetProvider()
    private var receiverRegistered = false
    private val updater: WidgetUpdater
    private val trigger: TriggerWidgetOnChange

    init {
      // The updater owns a private IO scope; route its real work onto the same
      // scheduler as the real trigger instead of racing threads or sleeping.
      mockkStatic(Dispatchers::class)
      every { Dispatchers.IO } returns StandardTestDispatcher(testScope.testScheduler)
      mockkStatic(AppWidgetManager::class)
      every { AppWidgetManager.getInstance(any()) } returns manager
      every { manager.getAppWidgetIds(any<ComponentName>()) } returns intArrayOf(WIDGET_ID)
      every { manager.getAppWidgetOptions(WIDGET_ID) } returns options()
      every { manager.updateAppWidget(WIDGET_ID, any<RemoteViews>()) } answers {
        @Suppress("DEPRECATION")
        val submitted = secondArg<RemoteViews>().clone()
        submissions += submitted
      }
      val repository = mockk<BookRepository>()
      coEvery { repository.get(any()) } answers { books.value }
      every { repository.flow(any()) } returns books
      every { repository.positionFlow(any()) } returns positions
      updater = WidgetUpdater(
        context = application,
        repo = repository,
        currentBookStore = current,
        onlineBooksStore = GateStore(emptyList<OnlineBook>()),
        onlineChapterStore = mockk<OnlineChapterStore>(),
        onlinePlaybackCatalog = mockk<OnlinePlaybackCatalog>(),
        playStateManager = playState,
        mainActivityIntentProvider = object : MainActivityIntentProvider {
          override fun toCurrentBook(): PendingIntent = PendingIntent.getActivity(
            application,
            947,
            Intent("voice.widget.validation.OPEN").setPackage(application.packageName),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
          )
        },
      )
      rootGraph = object : WidgetGraph {
        override fun inject(target: BaseWidgetProvider) {
          target.widgetUpdater = updater
        }
      }
      trigger = TriggerWidgetOnChange(current, repository, playState, updater, testScope.backgroundScope)
    }

    fun publish(book: Book) {
      books.value = book
      positions.value = PlaybackPosition(book.content.currentChapter, book.content.positionInChapter)
    }

    fun startTrigger() {
      trigger.onAppStart(application)
      testScope.testScheduler.runCurrent()
      assertTrue("The real trigger must submit an initial RemoteViews", submissions.isNotEmpty())
      assertTrue("The real trigger must consume the repository book flow", books.subscriptionCount.value > 0)
    }

    fun update() {
      updater.update()
      testScope.testScheduler.runCurrent()
      assertTrue("The real updater must submit RemoteViews", submissions.isNotEmpty())
    }

    fun assertAbsentThenPresentReapply() {
      update()
      val absent = submissions.last()
      val reused = absent.apply(application, FrameLayout(application))
      controls().forEach { id -> assertEquals(View.GONE, reused.findViewById<View>(id).visibility) }
      current.value.value = books.value!!.id
      update()
      val present = submissions.last()
      assertEquals("This regression requires reuse of the same layout", absent.layoutId, present.layoutId)
      present.reapply(application, reused)
      assertEquals(books.value!!.content.name, reused.findViewById<TextView>(R.id.title).text.toString())
      assertVisible(reused)
    }

    fun applyLatest(): View = submissions.last().apply(application, FrameLayout(application))

    fun renderedProgress(): Int = applyLatest().findViewById<ProgressBar>(R.id.progress).progress

    fun renderedElapsed(): String = applyLatest().findViewById<TextView>(R.id.elapsed).text.toString()

    fun assertVisible(view: View) {
      controls().forEach { id ->
        assertEquals(
          "Present RemoteViews must restore ${application.resources.getResourceEntryName(id)}",
          View.VISIBLE,
          view.findViewById<View>(id).visibility,
        )
      }
    }

    fun assertBroadcastOwnsRendering(
      optionsChanged: Boolean,
      hold: Boolean = true,
    ) {
      if (hold) current.holdReads()
      val completed = AtomicBoolean()
      val submissionsAtCompletion = AtomicInteger(-1)
      val action = if (optionsChanged) AppWidgetManager.ACTION_APPWIDGET_OPTIONS_CHANGED else AppWidgetManager.ACTION_APPWIDGET_UPDATE
      application.registerReceiver(receiver, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
      receiverRegistered = true
      val intent = Intent(action).setPackage(application.packageName).addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY)
      if (optionsChanged) {
        intent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, WIDGET_ID)
        intent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_OPTIONS, options())
      } else {
        intent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, intArrayOf(WIDGET_ID))
      }
      application.sendOrderedBroadcast(
        intent,
        null,
        object : BroadcastReceiver() {
          override fun onReceive(
            context: Context,
            intent: Intent,
          ) {
            submissionsAtCompletion.set(submissions.size)
            completed.set(true)
          }
        },
        Handler(Looper.getMainLooper()),
        0,
        null,
        null,
      )
      shadowOf(Looper.getMainLooper()).idle()
      testScope.testScheduler.runCurrent()
      shadowOf(Looper.getMainLooper()).idle()
      if (hold) {
        assertTrue("The actual updater must reach the controlled Store read", current.entered.isCompleted)
      }
      val wentAsyncAtGate = shadowOf(receiver).wentAsync()
      val completedWhileBlocked = completed.get()
      val submittedWhileBlocked = submissions.size
      current.release()
      testScope.testScheduler.runCurrent()
      shadowOf(Looper.getMainLooper()).idle()

      assertTrue("The released update must submit real RemoteViews", submissions.isNotEmpty())
      assertEquals(100, renderedProgress())
      assertTrue("The ordered broadcast must finish after its work is released", completed.get())
      if (hold) {
        assertEquals("The Store gate must prevent premature submission", 0, submittedWhileBlocked)
        assertTrue("The real receiver must call goAsync while its render is unfinished", wentAsyncAtGate)
        assertFalse("The ordered broadcast must remain owned while rendering is gated", completedWhileBlocked)
        assertTrue("PendingResult must finish only after actual RemoteViews submission", submissionsAtCompletion.get() > 0)
      }
    }

    override fun close() {
      current.release()
      testScope.testScheduler.runCurrent()
      if (receiverRegistered) application.unregisterReceiver(receiver)
      if (previousGraph != null) rootGraph = previousGraph else rootGraph = Any()
      unmockkStatic(AppWidgetManager::class)
      unmockkStatic(Dispatchers::class)
    }

    private fun options() = Bundle().apply {
      putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, if (compact) 48 else 110)
    }

    private fun controls(): List<Int> = if (compact) {
      listOf(R.id.playPause, R.id.progress)
    } else {
      listOf(R.id.playPause, R.id.progress, R.id.elapsed, R.id.total, R.id.rewind, R.id.fastForward)
    }
  }

  private class GateStore<T>(initial: T) : DataStore<T> {
    val value = MutableStateFlow(initial)
    val entered = CompletableDeferred<Unit>()
    private var gate: CompletableDeferred<Unit>? = null

    override val data: Flow<T> = flow {
      gate?.let {
        entered.complete(Unit)
        it.await()
      }
      emitAll(value)
    }

    override suspend fun updateData(transform: suspend (t: T) -> T): T {
      val next = transform(value.value)
      value.value = next
      return next
    }

    fun holdReads() {
      gate = CompletableDeferred()
    }

    fun release() {
      gate?.complete(Unit)
    }
  }

  private companion object {
    const val WIDGET_ID = 947

    fun book(): Book {
      val chapters = (0..1).map { index ->
        Chapter(ChapterId("file:///widget-validation/chapter-$index.wav"), "Chapter $index", 600_000L, Instant.EPOCH, 0L, emptyList())
      }
      return Book(
        BookContent(
          id = BookId("file:///widget-validation/book"),
          playbackSpeed = 1f,
          skipSilence = false,
          isActive = true,
          lastPlayedAt = Instant.EPOCH,
          author = "Widget validation",
          name = "Widget regression book",
          addedAt = Instant.EPOCH,
          chapters = chapters.map { it.id },
          currentChapter = chapters.first().id,
          positionInChapter = 60_000L,
          cover = null,
          gain = 0f,
          genre = null,
          narrator = null,
          series = null,
          part = null,
        ),
        chapters,
      )
    }
  }
}
