package voice.core.update

import androidx.datastore.core.DataStore
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import voice.core.common.AppInfoProvider
import voice.core.common.DispatcherProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class UpdateNotifierCacheTest {
  private val known = UpdateAvailable("9.9.9", "persisted release notes")

  @Test
  fun `same day cache restores settings without another request or prompt`() = runTest {
    val fixture = fixture(installed = "1.0.0", lastChecked = today())
    try {
      fixture.notifier.onAppStarted()
      advanceUntilIdle()
      assertEquals(known, fixture.notifier.update.value)
      assertNull(fixture.notifier.prompt.value)
      coVerify(exactly = 0) { val _ = fixture.checker.latestRelease() }
    } finally {
      fixture.close()
    }
  }

  @Test
  fun `installed release clears the cached update before the daily throttle`() = runTest {
    val fixture = fixture(installed = "9.9.9", lastChecked = today())
    try {
      fixture.notifier.onAppStarted()
      advanceUntilIdle()
      assertNull(fixture.notifier.update.value)
      assertNull(fixture.notifier.prompt.value)
      assertNull(fixture.available.data.first())
      coVerify(exactly = 0) { val _ = fixture.checker.latestRelease() }
    } finally {
      fixture.close()
    }
  }

  @Test
  fun `failed next day refresh retains the known settings entry without prompting`() = runTest {
    val fixture = fixture(installed = "1.0.0", lastChecked = today() - 1)
    try {
      fixture.notifier.onAppStarted()
      advanceUntilIdle()
      assertEquals(known, fixture.notifier.update.value)
      assertEquals(known, fixture.available.data.first())
      assertNull(fixture.notifier.prompt.value)
      coVerify(exactly = 1) { val _ = fixture.checker.latestRelease() }
    } finally {
      fixture.close()
    }
  }

  private fun TestScope.fixture(
    installed: String,
    lastChecked: Int,
  ): Fixture {
    val checker = mockk<UpdateChecker> {
      coEvery { latestRelease() } returns null
    }
    val appInfo = mockk<AppInfoProvider> {
      every { versionName } returns installed
    }
    val available = MemoryDataStore<UpdateAvailable?>(known)
    val dispatcher = StandardTestDispatcher(testScheduler)
    val notifier = UpdateNotifier(
      checker,
      appInfo,
      DispatcherProvider(main = dispatcher, io = dispatcher, mainImmediate = dispatcher),
      MemoryDataStore(lastChecked),
      MemoryDataStore(""),
      available,
    )
    return Fixture(notifier, checker, available)
  }

  private class Fixture(
    val notifier: UpdateNotifier,
    val checker: UpdateChecker,
    val available: DataStore<UpdateAvailable?>,
  ) {
    suspend fun close() {
      val field = UpdateNotifier::class.java.getDeclaredField("scope").apply { isAccessible = true }
      val scope = field.get(notifier) as CoroutineScope
      scope.coroutineContext[Job]?.cancelAndJoin()
    }
  }

  private class MemoryDataStore<T>(initial: T) : DataStore<T> {
    private val value = MutableStateFlow(initial)
    private val mutex = Mutex()
    override val data: Flow<T> get() = value
    override suspend fun updateData(transform: suspend (t: T) -> T): T = mutex.withLock {
      transform(value.value).also { value.value = it }
    }
  }

  private fun today(): Int = (System.currentTimeMillis() / (24 * 60 * 60 * 1000L)).toInt()
}
