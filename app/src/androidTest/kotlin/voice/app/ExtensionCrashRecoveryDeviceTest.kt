package voice.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExtensionCrashRecoveryDeviceTest {
  @Test
  fun EXT02_commitHealthyV1ToV2ForFreshProcessControl(): Unit = runBlocking(Dispatchers.IO) {
    withTimeout(30_000) {
      val fixture = ExtensionCrashRecoveryFixtures(ExtensionCrashRecoveryFixtures.Mode.HEALTHY, creating = true)
      fixture.installV1(checkExecution = true)
      fixture.commitHealthyV2()
    }
  }

  @Test
  fun EXT02_reopenHealthyV2InANewInstrumentationProcess(): Unit = runBlocking(Dispatchers.IO) {
    withTimeout(30_000) {
      ExtensionCrashRecoveryFixtures(ExtensionCrashRecoveryFixtures.Mode.HEALTHY, creating = false)
        .assertFreshProcessRecovery()
    }
  }

  @Test
  fun EXT02_waitBeforeV2RegistryCommitForExternalForceStop(): Unit = runBlocking(Dispatchers.IO) {
    val fixture = ExtensionCrashRecoveryFixtures(ExtensionCrashRecoveryFixtures.Mode.INTERRUPTED, creating = true)
    withTimeout(30_000) { fixture.installV1(checkExecution = false) }
    // The external controller must force-stop after the durable checkpoint. Cancellation could run rollback.
    fixture.installV2AndWaitForExternalForceStop()
  }

  @Test
  fun EXT02_reopenInterruptedUpdateInANewInstrumentationProcess(): Unit = runBlocking(Dispatchers.IO) {
    withTimeout(30_000) {
      ExtensionCrashRecoveryFixtures(ExtensionCrashRecoveryFixtures.Mode.INTERRUPTED, creating = false)
        .assertFreshProcessRecovery()
    }
  }
}
