package voice.features.cloudDrive

import androidx.datastore.core.DataStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.runner.RunWith
import voice.core.cloudDrive.CloudDriveAuthenticationException
import voice.core.cloudDrive.CloudDriveLibrary
import voice.core.cloudDrive.CloudDriveListing
import voice.core.cloudDrive.CloudDriveLoginResult
import voice.core.cloudDrive.CloudDriveProvider
import voice.core.cloudDrive.CloudDriveSecrets
import voice.core.cloudDrive.CloudDriveState
import voice.core.cloudDrive.CloudDriveStream
import voice.core.cloudDrive.CloudDriveUri
import voice.core.common.DispatcherProvider
import voice.navigation.Navigator
import voice.navigation.Origin
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

@RunWith(AndroidJUnit4::class)
class CloudDriveLogoutRegressionTest {
  @Test
  fun acceptedLogoutSurvivesBackWhileResolutionIsPending() = runBlocking<Unit> {
    assertLogoutSurvives { it.back() }
  }

  @Test
  fun acceptedLogoutSurvivesDisposalWhileResolutionIsPending() = runBlocking<Unit> {
    assertLogoutSurvives { it.stop() }
  }

  private suspend fun assertLogoutSurvives(leave: (CloudDriveSettingsViewModel) -> Unit): Unit = coroutineScope {
    val provider = GatedProvider()
    val library = CloudDriveLibrary(setOf(provider), MemoryStore(), PlainSecrets)
    val navigator = mockk<Navigator>(relaxed = true)
    val model = CloudDriveSettingsViewModel(
      library,
      navigator,
      DispatcherProvider(Dispatchers.Unconfined, Dispatchers.IO, Dispatchers.Unconfined),
      Origin.Default,
    )
    val account = library.login("quark", "validation-only")
    val uri = CloudDriveUri.create("quark", account.id, "file")
    val resolving = async(Dispatchers.Default) { library.resolve(uri) }
    try {
      withTimeout(5_000) { provider.started.await() }
      model.logout(account.id)
      leave(model)
      provider.release.complete(Unit)
      resolving.await()

      val revoked = withTimeoutOrNull(5_000) { library.accounts().first { it.isEmpty() } }
      assertNotNull(revoked, "An accepted logout must revoke credentials even when its settings page leaves during resolution")
      assertFailsWith<CloudDriveAuthenticationException> { library.resolve(uri) }
      verify(exactly = 0) { navigator.goTo(any()) }
      verify(exactly = 0) { navigator.setRoot(any()) }
    } finally {
      provider.release.complete(Unit)
      resolving.cancelAndJoin()
      model.stop()
    }
  }

  private class GatedProvider : CloudDriveProvider {
    override val id = "quark"
    override val loginUrl = "https://pan.quark.cn/"
    override val userAgent = "validation"
    val started = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    override suspend fun login(cookie: String) = CloudDriveLoginResult("validation", "Validation", cookie)
    override suspend fun list(
      cookie: String,
      folderId: String,
    ) = CloudDriveListing(emptyList())
    override suspend fun resolve(
      cookie: String,
      fileId: String,
    ): CloudDriveStream {
      started.complete(Unit)
      release.await()
      return CloudDriveStream("https://download.quark.cn/validation.mp3")
    }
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
