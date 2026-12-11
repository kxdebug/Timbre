package voice.app

import android.app.Application
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.common.PlaybackIoGate
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Modifier
import java.util.UUID
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import kotlin.time.Duration.Companion.seconds

@RunWith(AndroidJUnit4::class)
class ScannerIoCancellationRegressionDeviceTest {
  private lateinit var evidenceDirectory: File
  private val runId = UUID.randomUUID().toString()

  @Before
  fun prepare() {
    val application = ApplicationProvider.getApplicationContext<Application>()
    assertEquals(VALIDATION_PACKAGE, application.packageName)
    val evidenceRoot = File(application.filesDir, "validation-evidence").canonicalFile
    assertEquals(application.filesDir.canonicalFile, evidenceRoot.parentFile)
    val parent = File(evidenceRoot, "scanner-io").canonicalFile
    assertEquals(evidenceRoot, parent.parentFile)
    assertTrue(parent.isDirectory || parent.mkdirs())
    evidenceDirectory = File(parent, runId).canonicalFile
    assertEquals(parent, evidenceDirectory.parentFile)
    assertTrue("each test owns a fresh directory", evidenceDirectory.mkdir())
    assertTrue("production seam must be static", Modifier.isStatic(scannerSlotMethod.modifiers))
  }

  @Test
  fun SCN01_partialAcquisitionCancellationReturnsEveryPermit() {
    runTest(timeout = 10.seconds) {
      val gate = PlaybackIoGate()
      val semaphore = Semaphore(7)
      val balances = cancelledRound(gate, semaphore, held = 6, requested = 6)
      assertEquals(listOf(1, 0, 1, 7), balances)
      assertEquals(7, semaphore.availablePermits)
      evidence("SCN01-partial", "held=6; requested=6; balances=$balances; waiterBodyEntries=0; holderCancelled=true; waiterCancelled=true")
    }
  }

  @Test
  fun SCN01_repeatedCancelledWaitersAllowNextSixPermitAnalysis() {
    runTest(timeout = 10.seconds) {
      val gate = PlaybackIoGate()
      val semaphore = Semaphore(7)
      val first = cancelledRound(gate, semaphore, held = 6, requested = 6)
      assertEquals(listOf(1, 0, 1, 7), first)
      val second = cancelledRound(gate, semaphore, held = 1, requested = 7)
      assertEquals(listOf(6, 0, 6, 7), second)
      assertEquals("both rounds must restore all permits before the next call", 7, semaphore.availablePermits)

      var nextAnalysisEntries = 0
      scannerSlot(gate, semaphore, permits = 6) {
        nextAnalysisEntries++
        assertEquals("next body must hold six permits", 1, semaphore.availablePermits)
      }
      assertEquals("next production slot body must finish exactly once", 1, nextAnalysisEntries)
      assertEquals("next analysis must return every permit", 7, semaphore.availablePermits)
      evidence("SCN01-repeated", "first=$first; second=$second; nextAnalysisEntries=$nextAnalysisEntries; nextHeld=6; finalPermits=7")
    }
  }

  @Test
  fun control_SCN01_healthySixPermitAnalysisReturnsEveryPermit() {
    runTest(timeout = 10.seconds) {
      val gate = PlaybackIoGate()
      val semaphore = Semaphore(7)
      var entries = 0
      assertEquals(7, semaphore.availablePermits)
      scannerSlot(gate, semaphore, permits = 6) {
        entries++
        assertEquals(1, semaphore.availablePermits)
      }
      assertEquals(1, entries)
      assertEquals(7, semaphore.availablePermits)
      evidence("SCN01-healthy", "initialPermits=7; heldPermits=6; inBodyPermits=1; bodyEntries=$entries; finalPermits=7")
    }
  }

  private suspend fun TestScope.cancelledRound(
    gate: PlaybackIoGate,
    semaphore: Semaphore,
    held: Int,
    requested: Int,
  ): List<Int> {
    assertEquals("round must start with every permit", 7, semaphore.availablePermits)
    var holderEntries = 0
    var waiterEntries = 0
    val holder = launch(start = CoroutineStart.UNDISPATCHED) {
      scannerSlot(gate, semaphore, held) {
        holderEntries++
        awaitCancellation()
      }
    }
    var waiter: Job? = null
    try {
      assertEquals(1, holderEntries)
      assertFalse(holder.isCompleted)
      val afterHolder = semaphore.availablePermits
      assertEquals(7 - held, afterHolder)

      val pending = launch(start = CoroutineStart.UNDISPATCHED) {
        scannerSlot(gate, semaphore, requested) {
          waiterEntries++
          error("waiter body must never run while holder owns its permits")
        }
      }
      waiter = pending
      val afterPartialAcquisition = semaphore.availablePermits
      assertEquals("waiter must consume all remaining permits and suspend", 0, afterPartialAcquisition)
      assertEquals(0, waiterEntries)
      assertFalse(pending.isCompleted)

      pending.cancelAndJoin()
      assertTrue(pending.isCancelled)
      assertTrue(pending.isCompleted)
      assertEquals(0, waiterEntries)
      assertFalse("holder must still own its permits", holder.isCompleted)
      val afterWaiterCancellation = semaphore.availablePermits
      assertEquals("cancelled waiter must return only its partial acquisition", 7 - held, afterWaiterCancellation)

      holder.cancelAndJoin()
      assertTrue(holder.isCancelled)
      assertTrue(holder.isCompleted)
      assertEquals(1, holderEntries)
      val afterHolderCancellation = semaphore.availablePermits
      assertEquals("both cancelled jobs must return every permit", 7, afterHolderCancellation)
      return listOf(afterHolder, afterPartialAcquisition, afterWaiterCancellation, afterHolderCancellation)
    } finally {
      withContext(NonCancellable) {
        waiter?.cancelAndJoin()
        holder.cancelAndJoin()
      }
    }
  }

  private suspend fun scannerSlot(
    gate: PlaybackIoGate,
    semaphore: Semaphore,
    permits: Int,
    block: suspend () -> Unit,
  ): Unit = suspendCoroutineUninterceptedOrReturn<Unit> { continuation ->
    try {
      // Preserve COROUTINE_SUSPENDED and the caller's cancellation continuation.
      scannerSlotMethod.invoke(null, gate, semaphore, permits, block, continuation)
    } catch (failure: InvocationTargetException) {
      throw requireNotNull(failure.cause)
    }
  }

  private fun evidence(
    label: String,
    observation: String,
  ) {
    val target = File(evidenceDirectory, "$label.txt").canonicalFile
    assertEquals(evidenceDirectory, target.parentFile)
    assertTrue(target.createNewFile())
    val batchLabel = InstrumentationRegistry.getArguments().getString("setRunLabel").orEmpty()
    target.writeText(
      "label=$batchLabel; atEpochMillis=${System.currentTimeMillis()}; run=$runId; package=$VALIDATION_PACKAGE; case=$label; scheduler=runTest-owned; $observation\n",
    )
    val _ = Log.i("AuditScannerIo", "run=$runId; case=$label; $observation")
  }

  companion object {
    private const val VALIDATION_PACKAGE = "app.timbre.audiobook.validation"
    private val scannerSlotMethod by lazy {
      Class.forName("voice.core.scanner.PlaybackAwareIoKt").declaredMethods.single {
        !it.isSynthetic && it.name == "withScannerIoSlot" && it.parameterCount == 5
      }.apply { isAccessible = true }
    }
  }
}
