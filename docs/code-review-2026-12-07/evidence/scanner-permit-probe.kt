package voice.core.scanner

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeoutOrNull
import voice.core.common.PlaybackIoGate

fun main() = runBlocking {
  val gate = PlaybackIoGate()
  val permits = Semaphore(7)
  val releaseHolder = CompletableDeferred<Unit>()
  val holder = launch(start = CoroutineStart.UNDISPATCHED) {
    gate.withScannerIoSlot(permits, 6) { releaseHolder.await() }
  }
  val waiter = launch(start = CoroutineStart.UNDISPATCHED) {
    gate.withScannerIoSlot(permits, 6) { error("Waiter must remain blocked") }
  }
  check(permits.availablePermits == 0)
  waiter.cancelAndJoin()
  releaseHolder.complete(Unit)
  holder.join()
  println("initialPermits=7")
  println("afterFirstCancelledPartialAcquire=${permits.availablePermits}")
  check(permits.availablePermits == 6)

  permits.acquire()
  val secondWaiter = launch(start = CoroutineStart.UNDISPATCHED) {
    gate.withScannerIoSlot(permits, 6) { error("Second waiter must remain blocked") }
  }
  secondWaiter.cancelAndJoin()
  permits.release()
  println("afterSecondCancelledPartialAcquire=${permits.availablePermits}")
  check(permits.availablePermits == 1)
  val completed = withTimeoutOrNull(100) {
    gate.withScannerIoSlot(permits, 6) { true }
  } ?: false
  println("nextAnalysisCompleted=$completed")
  check(!completed)
}
