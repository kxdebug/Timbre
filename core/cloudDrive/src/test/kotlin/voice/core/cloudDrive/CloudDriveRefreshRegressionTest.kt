package voice.core.cloudDrive

import androidx.datastore.core.DataStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
class CloudDriveRefreshRegressionTest {
  private val provider = CountingProvider()
  private val store = MemoryStore()
  private val library = CloudDriveLibrary(setOf(provider), store, PlainSecrets)
  private val folder = CloudDriveEntry("mapped", "Validation", true)

  @Test
  fun successfulEmptyFolderRefreshHonorsThrottle() = runBlocking<Unit> {
    assertSuccessfulRefreshIsThrottled(emptyList())
  }

  @Test
  fun successfulAudioOnlyFolderRefreshHonorsThrottle() = runBlocking<Unit> {
    assertSuccessfulRefreshIsThrottled(listOf(CloudDriveEntry("audio", "01.mp3", false)))
  }

  @Test
  fun failedRefreshDoesNotThrottleTheNextRecoveryAttempt() = runBlocking<Unit> {
    val account = library.login("quark", "validation-only")
    library.mapFolder(account.id, folder)
    provider.failNext.set(true)

    library.refreshMappedFolders()
    library.refreshMappedFolders()

    assertEquals(2, provider.listCalls.get())
  }

  private suspend fun assertSuccessfulRefreshIsThrottled(entries: List<CloudDriveEntry>) {
    provider.entries = entries
    val account = library.login("quark", "validation-only")
    library.mapFolder(account.id, folder)

    library.refreshMappedFolders()
    library.refreshMappedFolders()

    assertEquals(1, provider.listCalls.get(), "A successful listing without subdirectories must still arm the refresh TTL")
    library.refreshMappedFolders(force = true)
    assertEquals(2, provider.listCalls.get())
  }

  private class CountingProvider : CloudDriveProvider {
    override val id = "quark"
    override val loginUrl = "https://pan.quark.cn/"
    override val userAgent = "validation"
    val listCalls = AtomicInteger()
    val failNext = AtomicBoolean()
    var entries = emptyList<CloudDriveEntry>()
    override suspend fun login(cookie: String) = CloudDriveLoginResult("validation", "Validation", cookie)
    override suspend fun list(
      cookie: String,
      folderId: String,
    ): CloudDriveListing {
      listCalls.incrementAndGet()
      if (failNext.getAndSet(false)) throw CloudDriveRequestException("Controlled listing failure", true)
      return CloudDriveListing(entries)
    }
    override suspend fun resolve(
      cookie: String,
      fileId: String,
    ): CloudDriveStream = error("Playback is not part of this test")
  }

  private class MemoryStore : DataStore<CloudDriveState> {
    private val mutex = Mutex()
    private val value = MutableStateFlow(CloudDriveState())
    override val data = value
    override suspend fun updateData(transform: suspend (CloudDriveState) -> CloudDriveState): CloudDriveState = mutex.withLock {
      transform(value.value).also { value.value = it }
    }
  }

  private object PlainSecrets : CloudDriveSecrets {
    override fun encrypt(value: String) = "encrypted:$value"
    override fun decrypt(value: String) = value.removePrefix("encrypted:")
  }
}
