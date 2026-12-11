package voice.app

import android.app.Application
import android.os.SystemClock
import android.view.View
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.playback.playstate.PlayStateManager
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Device component regressions with the framework AppWidgetHost and unchanged production render/trigger/receiver paths. */
@RunWith(AndroidJUnit4::class)
class WidgetRegressionDeviceTest {

  @Test
  fun pui03_regularReapplyRestoresPlaybackControls() = runCase("PUI-03-regular", initiallyPresent = false) { fixture ->
    assertReapply(fixture)
  }

  @Test
  fun pui03_compactReapplyRestoresPlaybackControls() = runCase("PUI-03-compact", compact = true, initiallyPresent = false) { fixture ->
    assertReapply(fixture)
  }

  @Test
  fun pui04_pausedSameChapterSeekRefreshesRenderedProgress() = runCase("PUI-04-paused-seek") { fixture ->
    fixture.startTrigger()
    fixture.awaitQuiescentUpdates()
    val initial = assertNotNull(fixture.latest)
    assertEquals(100, initial.snapshot.progress)
    assertEquals("01:00", initial.snapshot.elapsed)
    withTimeout(10_000L) { fixture.observedPosition.first { it == 60_000L } }
    val original = assertNotNull(fixture.repository.get(fixture.book.id))

    fixture.pausedSeek(300_000L)
    val after = withTimeoutOrNull(4_500L) { fixture.awaitProgress(initial.sequence, 500) }
    val current = assertNotNull(fixture.repository.get(fixture.book.id))
    fixture.record(
      "pausedSameChapterSeek",
      mapOf(
        "before" to initial.snapshot.asMap(),
        "after" to after?.snapshot?.asMap(),
        "latestHost" to fixture.latest?.snapshot?.asMap(),
        "sameBook" to (original.id == current.id),
        "sameChapter" to (original.content.currentChapter == current.content.currentChapter),
        "storedPositionMs" to current.content.positionInChapter,
        "playState" to fixture.playState.playState.name,
        "level" to "real Room persisted seek and real trigger/host; no PlayerController gesture or media playback is claimed",
      ),
    )
    assertEquals(original.id, current.id)
    assertEquals(original.content.currentChapter, current.content.currentChapter)
    assertEquals(300_000L, current.content.positionInChapter)
    assertEquals(PlayStateManager.PlayState.Paused, fixture.playState.playState)
    assertNotNull(after, "The real paused same-chapter seek was persisted and emitted, but the widget did not render 50% progress")
    assertEquals("05:00", after.snapshot.elapsed)
  }

  @Test
  fun pui05_updateBroadcastOwnsRenderingUntilSubmitted() = runCase("PUI-05-update") { fixture ->
    assertBroadcastOwnership(fixture, optionsChanged = false)
  }

  @Test
  fun pui05_optionsBroadcastOwnsRenderingUntilSubmitted() = runCase("PUI-05-options") { fixture ->
    assertSystemOptionsOwnership(fixture)
  }

  @Test
  fun control_presentRegularFirstApplyShowsPlaybackControls() = runCase("PUI-control-present-regular") { fixture ->
    val present = fixture.renderFresh()
    assertVisible(fixture, present.snapshot)
    assertEquals(100, present.snapshot.progress)
    assertEquals("01:00", present.snapshot.elapsed)
  }

  @Test
  fun control_presentCompactFirstApplyShowsPlaybackControls() = runCase("PUI-control-present-compact", compact = true) { fixture ->
    val present = fixture.renderFresh()
    assertVisible(fixture, present.snapshot)
    assertEquals(100, present.snapshot.progress)
  }

  @Test
  fun control_pausedChapterChangeRefreshesRenderedProgress() = runCase("PUI-control-chapter-change") { fixture ->
    fixture.startTrigger()
    fixture.awaitQuiescentUpdates()
    val before = assertNotNull(fixture.latest)
    fixture.repository.updatePlaybackPosition(fixture.book.id, fixture.book.chapters[1].id, 300_000L, persist = true)
    val after = fixture.awaitProgress(before.sequence, 500)
    fixture.record("chapterChange", mapOf("before" to before.snapshot.asMap(), "after" to after.snapshot.asMap()))
    assertEquals(PlayStateManager.PlayState.Paused, fixture.playState.playState)
    assertEquals("05:00", after.snapshot.elapsed)
  }

  @Test
  fun control_playStateChangeRefreshesRenderedProgress() = runCase("PUI-control-play-state") { fixture ->
    fixture.startTrigger()
    fixture.awaitQuiescentUpdates()
    val before = assertNotNull(fixture.latest)
    fixture.pausedSeek(300_000L)
    fixture.playState.playState = PlayStateManager.PlayState.Playing
    val after = fixture.awaitProgress(before.sequence, 500)
    fixture.playState.playState = PlayStateManager.PlayState.Paused
    fixture.record("playStateChange", mapOf("before" to before.snapshot.asMap(), "after" to after.snapshot.asMap()))
    assertEquals("05:00", after.snapshot.elapsed)
  }

  @Test
  fun control_updateBroadcastEventuallyRenders() = runCase("PUI-control-broadcast") { fixture ->
    fixture.awaitQuiescentUpdates()
    val before = assertNotNull(fixture.latest)
    fixture.registerReceiver(optionsChanged = false)
    val completion = fixture.sendOrderedUpdate(optionsChanged = false)
    val rendered = fixture.awaitProgress(before.sequence, 100)
    val finished = withTimeout(10_000L) { completion.await() }
    fixture.record(
      "broadcastControl",
      mapOf(
        "renderedAtMs" to rendered.atMs,
        "completedAtMs" to finished.atMs,
        "snapshot" to rendered.snapshot.asMap(),
      ),
    )
    assertEquals(fixture.book.content.name, rendered.snapshot.title)
  }

  @Test
  fun control_systemOptionsBroadcastEventuallyRenders() = runCase("PUI-control-system-options") { fixture ->
    fixture.awaitQuiescentUpdates()
    val before = assertNotNull(fixture.latest)
    val broadcast = fixture.changeSystemOptions()
    val rendered = withTimeoutOrNull(4_500L) { fixture.awaitProgress(before.sequence, 100) }
    val finished = fixture.awaitSystemOptionsFinished(broadcast)
    fixture.record(
      "systemOptionsControl",
      mapOf(
        "token" to broadcast.token,
        "widgetId" to broadcast.widgetId,
        "wentAsync" to broadcast.wentAsync,
        "returnedAtMs" to broadcast.returnedAtMs,
        "finishedObservedAtMs" to finished?.atMs,
        "blockedReadersAtFinishObservation" to finished?.blockedReaders,
        "initialSequence" to before.sequence,
        "renderedSequence" to rendered?.sequence,
        "renderedAtMs" to rendered?.atMs,
        "snapshot" to rendered?.snapshot?.asMap(),
        "level" to
          "real AppWidgetManager options update to the manifest provider, with read-only framework PendingResult observation and no Store gate",
      ),
    )
    val actual = assertNotNull(rendered, "The real system options change must eventually render the widget")
    val completed = assertNotNull(finished, "The real system options PendingResult must eventually finish")
    assertEquals(fixture.book.content.name, actual.snapshot.title)
    assertEquals(100, actual.snapshot.progress)
    assertEquals(0, completed.blockedReaders)
  }

  private suspend fun assertReapply(fixture: WidgetDeviceFixtures) {
    val absent = fixture.renderFresh()
    fixture.current.updateData { fixture.book.id }
    val present = fixture.renderFresh()
    val actual = fixture.reapply(absent.remoteViews, present.remoteViews)
    assertEquals(fixture.book.content.name, actual.title, "The present content must be applied before testing control visibility")
    assertVisible(fixture, actual)
  }

  private fun assertVisible(
    fixture: WidgetDeviceFixtures,
    snapshot: WidgetDeviceFixtures.Snapshot,
  ) {
    fixture.record("visibility", snapshot.asMap())
    fixture.controls().forEach { name ->
      assertEquals(View.VISIBLE, snapshot.visibility[name], "Present RemoteViews must restore $name visibility")
    }
  }

  private suspend fun assertBroadcastOwnership(
    fixture: WidgetDeviceFixtures,
    optionsChanged: Boolean,
  ) {
    fixture.awaitQuiescentUpdates()
    val before = assertNotNull(fixture.latest)
    fixture.registerReceiver(optionsChanged)
    fixture.current.holdReads()
    val completion = fixture.sendOrderedUpdate(optionsChanged)
    withTimeout(10_000L) { fixture.current.entered.await() }
    assertTrue(fixture.current.blockedReaders.get() > 0, "The real updater must be blocked inside the controlled Store read")
    val prematurelyFinished = withTimeoutOrNull(350L) { completion.await() }
    val submittedBeforeRelease = assertNotNull(fixture.latest).sequence
    fixture.current.release()
    val rendered = fixture.awaitProgress(before.sequence, 100)
    val finished = withTimeout(10_000L) { completion.await() }
    fixture.record(
      "broadcastOwnership",
      mapOf(
        "optionsChanged" to optionsChanged,
        "initialSequence" to before.sequence,
        "submittedBeforeRelease" to submittedBeforeRelease,
        "completedBeforeStoreRelease" to (prematurelyFinished != null),
        "blockedReadersAtCompletion" to finished.blockedReaders,
        "completedAtMs" to finished.atMs,
        "renderedAtMs" to rendered.atMs,
        "renderedSequence" to rendered.sequence,
        "level" to
          "real ordered broadcast to a dynamically registered production receiver with a controlled Store gate; no cold-process/system-reclamation claim",
      ),
    )
    assertEquals(before.sequence, submittedBeforeRelease, "No target render can finish while the Store read is gated")
    assertFalse(prematurelyFinished != null, "The real ordered broadcast completed while its widget render was still blocked")
    assertEquals(0, finished.blockedReaders, "Broadcast ownership must outlast its actual gated work")
    assertEquals(100, rendered.snapshot.progress)
  }

  private suspend fun assertSystemOptionsOwnership(fixture: WidgetDeviceFixtures) {
    fixture.awaitQuiescentUpdates()
    val before = assertNotNull(fixture.latest)
    fixture.current.holdReads()
    val broadcast = fixture.changeSystemOptions()
    val gateEntered = withTimeoutOrNull(10_000L) { fixture.current.entered.await() }
    check(gateEntered != null && fixture.current.blockedReaders.get() > 0) {
      "Widget fixture not ready: the real system options updater did not enter the controlled Store gate"
    }
    delay(350L)
    val finishedBeforeRelease = broadcast.isFinished()
    val blockedBeforeRelease = fixture.current.blockedReaders.get()
    val submittedBeforeRelease = assertNotNull(fixture.latest).sequence
    val releasedAtMs = SystemClock.elapsedRealtime()
    fixture.current.release()
    val rendered = withTimeoutOrNull(4_500L) { fixture.awaitProgress(before.sequence, 100) }
    val finished = fixture.awaitSystemOptionsFinished(broadcast)
    fixture.record(
      "systemOptionsOwnership",
      mapOf(
        "token" to broadcast.token,
        "widgetId" to broadcast.widgetId,
        "wentAsync" to broadcast.wentAsync,
        "returnedAtMs" to broadcast.returnedAtMs,
        "gateWindowMs" to 350L,
        "releasedAtMs" to releasedAtMs,
        "finishedBeforeStoreRelease" to finishedBeforeRelease,
        "blockedReadersBeforeRelease" to blockedBeforeRelease,
        "initialSequence" to before.sequence,
        "submittedBeforeRelease" to submittedBeforeRelease,
        "finishedObservedAtMs" to finished?.atMs,
        "blockedReadersAtFinishObservation" to finished?.blockedReaders,
        "renderedAtMs" to rendered?.atMs,
        "renderedSequence" to rendered?.sequence,
        "snapshot" to rendered?.snapshot?.asMap(),
        "level" to
          "real AppWidgetManager options update to the manifest provider with a controlled Store gate and read-only PendingResult observation; host callback and finish observation timestamps do not establish transport ordering or cold-process reclamation",
      ),
    )
    assertEquals(before.sequence, submittedBeforeRelease, "No target render can finish while the Store read is gated")
    assertTrue(broadcast.wentAsync, "The manifest provider must retain its real PendingResult with goAsync")
    assertFalse(finishedBeforeRelease, "The real system options PendingResult finished while its widget render was still blocked")
    val actual = assertNotNull(rendered, "The real system options render must complete after the Store gate is released")
    val completed = assertNotNull(finished, "The real system options PendingResult must eventually finish")
    assertEquals(0, completed.blockedReaders, "Broadcast ownership must outlast its actual gated work")
    assertEquals(100, actual.snapshot.progress)
  }

  private fun runCase(
    name: String,
    compact: Boolean = false,
    initiallyPresent: Boolean = true,
    block: suspend (WidgetDeviceFixtures) -> Unit,
  ): Unit = runBlocking {
    withContext(Dispatchers.IO) {
      val application: Application = ApplicationProvider.getApplicationContext()
      WidgetDeviceFixtures.assertIsolated(application)
      val fixture = WidgetDeviceFixtures(application, name, compact, initiallyPresent)
      try {
        fixture.initialize()
        block(fixture)
        fixture.record("testStatus", "passed")
      } catch (failure: Throwable) {
        fixture.record("testStatus", "failed: ${failure::class.java.name}: ${failure.message}")
        throw failure
      } finally {
        fixture.close()
      }
    }
  }
}
