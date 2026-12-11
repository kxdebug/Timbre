package voice.core.autobackup

import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkInfo
import androidx.work.WorkManager
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import voice.core.webdav.WebDavAutoBackupRunner
import voice.core.webdav.WebDavAutoBackupSettings
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class AutoBackupWorkSchedulerTest {
  private val runner = mockk<WebDavAutoBackupRunner>()
  private val workManager = mockk<WorkManager>(relaxed = true)
  private lateinit var scheduler: AutoBackupWorkScheduler

  @BeforeTest
  fun setUp() {
    val application = RuntimeEnvironment.getApplication()
    mockkObject(WorkManager.Companion)
    every { WorkManager.getInstance(application.applicationContext) } returns workManager
    coEvery { runner.currentSettings() } returns WebDavAutoBackupSettings(enabled = true, wifiOnly = true)
    scheduler = AutoBackupWorkScheduler(application, runner)
  }

  @AfterTest
  fun tearDown() {
    unmockkObject(WorkManager.Companion)
  }

  @Test
  fun `legacy wifi preference never restricts new work`() = runTest {
    val request = slot<OneTimeWorkRequest>()
    every { workManager.enqueueUniqueWork(AUTO_BACKUP_WORK_NAME, ExistingWorkPolicy.KEEP, capture(request)) } returns mockk(relaxed = true)
    for (wifiOnly in listOf(true, false)) {
      coEvery { runner.currentSettings() } returns WebDavAutoBackupSettings(enabled = true, wifiOnly = wifiOnly)
      scheduler.schedule(initialDelayMillis = 1500)
      assertEquals(NetworkType.CONNECTED, request.captured.workSpec.constraints.requiredNetworkType)
      assertEquals(1500L, request.captured.workSpec.initialDelay)
    }
  }

  @Test
  fun `disabled backup cancels instead of enqueueing`() = runTest {
    coEvery { runner.currentSettings() } returns WebDavAutoBackupSettings(enabled = false)
    scheduler.schedule(replace = true)
    verify(exactly = 1) { workManager.cancelUniqueWork(AUTO_BACKUP_WORK_NAME) }
    verify(exactly = 0) { workManager.enqueueUniqueWork(any(), any(), any<OneTimeWorkRequest>()) }
  }

  @Test
  fun `startup replaces a queued legacy unmetered request`() = runTest {
    pending(WorkInfo.State.ENQUEUED, NetworkType.UNMETERED)
    val request = slot<OneTimeWorkRequest>()
    every { workManager.enqueueUniqueWork(AUTO_BACKUP_WORK_NAME, ExistingWorkPolicy.REPLACE, capture(request)) } returns
      mockk(relaxed = true)
    scheduler.migrateLegacyNetworkConstraint()
    verify(exactly = 1) { workManager.enqueueUniqueWork(AUTO_BACKUP_WORK_NAME, ExistingWorkPolicy.REPLACE, any<OneTimeWorkRequest>()) }
    assertEquals(NetworkType.CONNECTED, request.captured.workSpec.constraints.requiredNetworkType)
  }

  @Test
  fun `startup replaces a blocked legacy unmetered request`() = runTest {
    pending(WorkInfo.State.BLOCKED, NetworkType.UNMETERED)
    scheduler.migrateLegacyNetworkConstraint()
    verify(exactly = 1) { workManager.enqueueUniqueWork(AUTO_BACKUP_WORK_NAME, ExistingWorkPolicy.REPLACE, any<OneTimeWorkRequest>()) }
  }

  @Test
  fun `startup preserves current connected work and its retries`() = runTest {
    pending(WorkInfo.State.ENQUEUED, NetworkType.CONNECTED)
    scheduler.migrateLegacyNetworkConstraint()
    verify(exactly = 0) { workManager.enqueueUniqueWork(any(), any(), any<OneTimeWorkRequest>()) }
    verify(exactly = 0) { workManager.cancelUniqueWork(any()) }
  }

  @Test
  fun `startup does not restart running or finished legacy work`() = runTest {
    for (state in listOf(WorkInfo.State.RUNNING, WorkInfo.State.SUCCEEDED, WorkInfo.State.FAILED, WorkInfo.State.CANCELLED)) {
      pending(state, NetworkType.UNMETERED)
      scheduler.migrateLegacyNetworkConstraint()
    }
    verify(exactly = 0) { workManager.enqueueUniqueWork(any(), any(), any<OneTimeWorkRequest>()) }
  }

  @Test
  fun `startup with no pending request does not create an upload`() = runTest {
    every { workManager.getWorkInfosForUniqueWorkFlow(AUTO_BACKUP_WORK_NAME) } returns flowOf(emptyList())
    scheduler.migrateLegacyNetworkConstraint()
    verify(exactly = 0) { workManager.enqueueUniqueWork(any(), any(), any<OneTimeWorkRequest>()) }
  }

  @Test
  fun `disabled startup cancels stale work without inspecting it`() = runTest {
    coEvery { runner.currentSettings() } returns WebDavAutoBackupSettings(enabled = false)
    scheduler.migrateLegacyNetworkConstraint()
    verify(exactly = 1) { workManager.cancelUniqueWork(AUTO_BACKUP_WORK_NAME) }
    verify(exactly = 0) { workManager.getWorkInfosForUniqueWorkFlow(any()) }
  }

  @Test
  fun `disabling during legacy migration prevents replacement`() = runTest {
    pending(WorkInfo.State.ENQUEUED, NetworkType.UNMETERED)
    coEvery { runner.currentSettings() } returnsMany listOf(
      WebDavAutoBackupSettings(enabled = true, wifiOnly = true),
      WebDavAutoBackupSettings(enabled = false, wifiOnly = true),
    )
    scheduler.migrateLegacyNetworkConstraint()
    verify(exactly = 1) { workManager.cancelUniqueWork(AUTO_BACKUP_WORK_NAME) }
    verify(exactly = 0) { workManager.enqueueUniqueWork(any(), any(), any<OneTimeWorkRequest>()) }
  }

  private fun pending(
    state: WorkInfo.State,
    network: NetworkType,
  ) {
    val info = mockk<WorkInfo>()
    every { info.state } returns state
    every { info.constraints } returns Constraints.Builder().setRequiredNetworkType(network).build()
    every { workManager.getWorkInfosForUniqueWorkFlow(AUTO_BACKUP_WORK_NAME) } returns flowOf(listOf(info))
  }
}
