package voice.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class BookshelfDeletionLifecycleDeviceTest {
  @Test
  fun everyJobIsCancelledBeforeStopActionsAndEveryReleaseSeesCompletedUsers() = runTest {
    val model = Job()
    val trigger = Job()
    val measurement = Job()
    val events = mutableListOf<String>()
    val reports = mutableListOf<BookshelfDeletionDeviceLifecycle.Report>()
    val lifecycle = BookshelfDeletionDeviceLifecycle(record = { reports.add(it) })
    lifecycle.ownJob("model", model)
    lifecycle.ownJob("trigger", trigger)
    lifecycle.ownJob("measurement", measurement)
    lifecycle.onStop("release-gate") {
      assertTrue(listOf(model, trigger, measurement).all { it.isCancelled })
      events.add("stop")
    }
    lifecycle.retainPath("shelf", "unique-shelf-path")
    for (name in listOf("room", "online", "documents", "remote")) {
      lifecycle.releaseAfterStop(name) {
        assertTrue(listOf(model, trigger, measurement).all { it.isCompleted })
        events.add(name)
      }
    }
    lifecycle.checkBeforeRelease("isolation") { events.add("check") }

    lifecycle.close()
    lifecycle.close()

    assertEquals(listOf("stop", "check", "remote", "documents", "online", "room"), events)
    assertEquals(BookshelfDeletionDeviceLifecycle.State.Released, lifecycle.state)
    assertEquals(1, reports.size)
    assertEquals("unique-shelf-path", reports.single().paths["shelf"])
    assertEquals(setOf("RELEASED"), reports.single().releases.values.toSet())
    assertFailsWith<IllegalStateException> { lifecycle.requireOpen() }
  }

  @Test
  fun concurrentCloseCannotReportSuccessWhileReleaseIsStillRunning() = runTest {
    val entered = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    val lifecycle = BookshelfDeletionDeviceLifecycle()
    lifecycle.releaseAfterStop("room") {
      entered.complete(Unit)
      release.await()
    }
    val firstClose = launch { lifecycle.close() }
    entered.await()
    try {
      assertEquals(BookshelfDeletionDeviceLifecycle.State.Stopping, lifecycle.state)
      assertIs<IllegalStateException>(runCatching { lifecycle.close() }.exceptionOrNull())
      assertEquals("NOT_ATTEMPTED", lifecycle.snapshot().releases["room"])
    } finally {
      release.complete(Unit)
      firstClose.join()
    }
    assertEquals(BookshelfDeletionDeviceLifecycle.State.Released, lifecycle.state)
    assertEquals("RELEASED", lifecycle.snapshot().releases["room"])
  }

  @Test
  fun modelTimeoutStillCancelsTriggerAndRetainsAllAssociatedResources() = runTest {
    assertBlockedOwnerRetainsResources("model")
  }

  @Test
  fun triggerTimeoutRetainsAllAssociatedResources() = runTest {
    assertBlockedOwnerRetainsResources("trigger")
  }

  @Test
  fun measurementTimeoutRetainsAllAssociatedResources() = runTest {
    assertBlockedOwnerRetainsResources("measurement")
  }

  @Test
  fun resolverTimeoutRetainsAllAssociatedResources() = runTest {
    assertBlockedOwnerRetainsResources("remote-resolver")
  }

  @Test
  fun remoteComponentsTimeoutRetainsAllAssociatedResources() = runTest {
    assertBlockedOwnerRetainsResources("remote-components")
  }

  @Test
  fun onlinePersistenceTimeoutRetainsAllAssociatedResources() = runTest {
    assertBlockedOwnerRetainsResources("online-persistence")
  }

  @Test
  fun partialConstructionStopsAlreadyRegisteredJobsAndPreservesTheOriginalError() = runTest {
    for (stage in listOf("room", "online-store", "online-catalog", "remote-root", "resolver", "cache", "template", "trigger", "model")) {
      val job = SupervisorJob()
      val entered = CompletableDeferred<Unit>()
      val stopped = CompletableDeferred<Unit>()
      CoroutineScope(job + StandardTestDispatcher(testScheduler)).launch {
        try {
          entered.complete(Unit)
          awaitCancellation()
        } finally {
          stopped.complete(Unit)
        }
      }
      entered.await()
      val released = mutableListOf<String>()
      val lifecycle = BookshelfDeletionDeviceLifecycle()
      val original = IllegalStateException("construction-$stage")
      val constructionError = runCatching {
        lifecycle.construct(stage) {
          lifecycle.ownJob("acquired", job)
          lifecycle.retainPath("root", "unique-$stage")
          lifecycle.releaseAfterStop("root") { released.add("root") }
          throw original
        }
      }.exceptionOrNull()
      assertSame(original, constructionError)

      val closeError = runCatching { lifecycle.close(constructionError) }.exceptionOrNull()

      assertSame(original, closeError)
      assertTrue(job.isCompleted)
      assertTrue(stopped.isCompleted)
      assertTrue(released.isEmpty())
      assertEquals(BookshelfDeletionDeviceLifecycle.State.RetainedUnsafe, lifecycle.state)
      assertEquals(listOf(stage), lifecycle.snapshot().unknownOwners)
      assertEquals("NOT_ATTEMPTED", lifecycle.snapshot().releases["root"])
      assertTrue(original.suppressed.any { it.message?.contains(stage) == true })
    }
  }

  @Test
  fun missingReflectedScopeCannotGrantAReleasePermit() = runTest {
    val job = Job()
    val lifecycle = BookshelfDeletionDeviceLifecycle()
    lifecycle.ownJob("known", job)
    var released = false
    lifecycle.releaseAfterStop("room") { released = true }
    val original = runCatching { lifecycle.ownScope("missing-scope", Any()) }.exceptionOrNull()
    assertIs<NoSuchFieldException>(original)

    assertSame(original, runCatching { lifecycle.close(original) }.exceptionOrNull())

    assertTrue(job.isCompleted)
    assertFalse(released)
    assertEquals(listOf("missing-scope"), lifecycle.snapshot().unknownOwners)
  }

  @Test
  fun stopAndEvidenceErrorsAreSuppressedWithoutReplacingTheBodyFailure() = runTest {
    val original = IllegalArgumentException("body")
    val releaseGateError = IllegalStateException("release-gate")
    val evidenceError = UnsupportedOperationException("evidence")
    val lifecycle = BookshelfDeletionDeviceLifecycle { throw evidenceError }
    val job = Job()
    lifecycle.ownJob("model", job)
    lifecycle.onStop("release-gate") { throw releaseGateError }
    var cleaned = false
    lifecycle.releaseAfterStop("room") { cleaned = true }

    assertSame(original, runCatching { lifecycle.close(original) }.exceptionOrNull())
    assertSame(original, runCatching { lifecycle.close() }.exceptionOrNull())

    assertTrue(job.isCompleted)
    assertFalse(cleaned)
    assertEquals(listOf(releaseGateError, evidenceError), original.suppressed.toList())
    assertEquals(BookshelfDeletionDeviceLifecycle.State.RetainedUnsafe, lifecycle.state)
  }

  @Test
  fun failedIsolationCheckRetainsEveryResourceAndIsNotReportedAsSuccess() = runTest {
    val original = AssertionError("cache was opened")
    val lifecycle = BookshelfDeletionDeviceLifecycle()
    val released = mutableListOf<String>()
    lifecycle.ownJob("cache", Job())
    lifecycle.checkBeforeRelease("cache-isolation") { throw original }
    lifecycle.releaseAfterStop("remote-root") { released.add("remote-root") }
    lifecycle.releaseAfterStop("room") { released.add("room") }

    assertSame(original, runCatching { lifecycle.close() }.exceptionOrNull())
    assertSame(original, runCatching { lifecycle.close() }.exceptionOrNull())

    assertTrue(released.isEmpty())
    assertEquals(BookshelfDeletionDeviceLifecycle.State.RetainedUnsafe, lifecycle.state)
    assertEquals(setOf("NOT_ATTEMPTED"), lifecycle.snapshot().releases.values.toSet())
  }

  @Test
  fun releaseFailureRemainsVisibleAndDoesNotSkipOtherSafeReleases() = runTest {
    val original = IllegalStateException("delete failed")
    val lifecycle = BookshelfDeletionDeviceLifecycle()
    var roomClosed = false
    var deleteAttempts = 0
    lifecycle.releaseAfterStop("room") { roomClosed = true }
    lifecycle.releaseAfterStop("remote-root") {
      deleteAttempts++
      throw original
    }

    assertSame(original, runCatching { lifecycle.close() }.exceptionOrNull())
    assertSame(original, runCatching { lifecycle.close() }.exceptionOrNull())

    assertTrue(roomClosed)
    assertEquals(1, deleteAttempts)
    assertEquals(BookshelfDeletionDeviceLifecycle.State.ReleaseFailed, lifecycle.state)
    assertEquals(mapOf("room" to "RELEASED", "remote-root" to "FAILED"), lifecycle.snapshot().releases)
  }

  @Test
  fun bodyFailureIsRethrownAfterSafeRelease() = runTest {
    val original = IllegalArgumentException("business assertion")
    val lifecycle = BookshelfDeletionDeviceLifecycle()
    var closed = false
    lifecycle.ownJob("model", Job())
    lifecycle.releaseAfterStop("room") { closed = true }

    assertSame(original, runCatching { lifecycle.close(original) }.exceptionOrNull())

    assertTrue(closed)
    assertEquals(BookshelfDeletionDeviceLifecycle.State.Released, lifecycle.state)
  }

  @Test
  fun reportFailureAfterReleaseCannotMakeASecondCloseReturnSuccess() = runTest {
    val original = IllegalStateException("evidence write")
    val lifecycle = BookshelfDeletionDeviceLifecycle { throw original }
    var releases = 0
    lifecycle.releaseAfterStop("room") { releases++ }

    assertSame(original, runCatching { lifecycle.close() }.exceptionOrNull())
    assertSame(original, runCatching { lifecycle.close() }.exceptionOrNull())

    assertEquals(1, releases)
    assertEquals(BookshelfDeletionDeviceLifecycle.State.ReleaseFailed, lifecycle.state)
  }

  private suspend fun TestScope.assertBlockedOwnerRetainsResources(name: String) {
    val root = SupervisorJob()
    val entered = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    CoroutineScope(root + StandardTestDispatcher(testScheduler)).launch {
      withContext(NonCancellable) {
        entered.complete(Unit)
        release.await()
      }
    }
    entered.await()
    val other = Job()
    val released = mutableListOf<String>()
    val reports = mutableListOf<BookshelfDeletionDeviceLifecycle.Report>()
    val lifecycle = BookshelfDeletionDeviceLifecycle(joinTimeoutMs = 10, record = { reports.add(it) })
    lifecycle.ownJob(name, root)
    lifecycle.ownJob("other", other)
    lifecycle.onStop("release-gate") {
      assertTrue(root.isCancelled)
      assertTrue(other.isCancelled)
    }
    for (resource in listOf("room", "online", "documents", "remote-root")) {
      lifecycle.releaseAfterStop(resource) { released.add(resource) }
    }
    lifecycle.retainPath("shelf", "unique-shelf-path")
    val startedAt = testScheduler.currentTime
    try {
      val original = runCatching { lifecycle.close() }.exceptionOrNull()

      assertIs<TimeoutCancellationException>(original)
      assertEquals(10L, testScheduler.currentTime - startedAt)
      assertTrue(other.isCompleted)
      assertFalse(root.isCompleted)
      assertTrue(released.isEmpty())
      assertEquals(BookshelfDeletionDeviceLifecycle.State.RetainedUnsafe, lifecycle.state)
      assertEquals(setOf("NOT_ATTEMPTED"), reports.single().releases.values.toSet())
      assertTrue(reports.single().jobs.getValue(name).contains("completed=false"))
      assertSame(original, runCatching { lifecycle.close() }.exceptionOrNull())
      assertTrue(released.isEmpty())
    } finally {
      root.cancel()
      release.complete(Unit)
      root.join()
    }
  }
}
