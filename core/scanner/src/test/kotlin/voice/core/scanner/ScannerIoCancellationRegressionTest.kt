package voice.core.scanner

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Test
import voice.core.common.PlaybackIoGate
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScannerIoCancellationRegressionTest {

  @Test
  fun cancellationDuringPartialAcquisitionReturnsEveryPermit() = runBlocking {
    val gate = PlaybackIoGate()
    val semaphore = Semaphore(7)
    val holder = launch(start = CoroutineStart.UNDISPATCHED) {
      gate.withScannerIoSlot(semaphore, permits = 6) { awaitCancellation() }
    }
    val waiter = launch(start = CoroutineStart.UNDISPATCHED) {
      gate.withScannerIoSlot(semaphore, permits = 6) { error("holder still owns six permits") }
    }
    assertEquals(0, semaphore.availablePermits, "waiter must have acquired the one free permit")
    waiter.cancelAndJoin()
    holder.cancelAndJoin()

    assertEquals(7, semaphore.availablePermits, "SCN-01: cancellation leaked a partially acquired permit")
  }

  @Test
  fun repeatedCancelledWaitersDoNotBlockTheNextAnalysis() = runBlocking {
    val gate = PlaybackIoGate()
    val semaphore = Semaphore(7)
    repeat(2) {
      val heldPermits = if (it == 0) 6 else 1
      val holder = launch(start = CoroutineStart.UNDISPATCHED) {
        gate.withScannerIoSlot(semaphore, permits = heldPermits) { awaitCancellation() }
      }
      val requestedPermits = if (it == 0) 6 else 7
      val waiter = launch(start = CoroutineStart.UNDISPATCHED) {
        gate.withScannerIoSlot(semaphore, permits = requestedPermits) { error("not enough permits yet") }
      }
      assertEquals(0, semaphore.availablePermits)
      waiter.cancelAndJoin()
      holder.cancelAndJoin()
    }

    val completed = withTimeoutOrNull(1_000) {
      gate.withScannerIoSlot(semaphore, permits = 6) { true }
    } ?: false
    assertTrue(completed, "SCN-01: six-permit analysis cannot resume after cancellations")
    assertEquals(7, semaphore.availablePermits)
  }
}
