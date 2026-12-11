package voice.features.webdav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import voice.core.common.DispatcherProvider
import voice.core.common.MainScope
import voice.core.webdav.WebDavLibrary
import voice.core.webdav.WebDavProbeResult
import voice.core.webdav.WebDavServer
import voice.navigation.Destination
import voice.navigation.Navigator
import voice.navigation.Origin

enum class WebDavTestOutcome {
  Success,
  RangeMissing,
  AuthError,
  CertificateError,
  NetworkError,
  InvalidAddress,
  SaveError,
  MissingPassword,
}

data class WebDavServerDialog(
  val existingId: String?,
  val name: String,
  val url: String,
  val username: String,
  val password: String,
  val trustAllCertificates: Boolean,
  val testing: Boolean = false,
  val testOutcome: WebDavTestOutcome? = null,
  val saving: Boolean = false,
)

data class WebDavServersViewState(
  val servers: List<WebDavServer>,
  val needsPasswordReEntry: Set<String> = emptySet(),
  val dialog: WebDavServerDialog?,
  val deleteCandidate: WebDavServer?,
)

@AssistedInject
class WebDavServersViewModel(
  private val webDavLibrary: WebDavLibrary,
  dispatcherProvider: DispatcherProvider,
  private val navigator: Navigator,
  @Assisted
  private val origin: Origin,
) {

  private val scope = MainScope(dispatcherProvider)

  private val dialog = MutableStateFlow<WebDavServerDialog?>(null)
  private var dialogSession = 0L
  private var connectionGeneration = 0L

  private val deleteCandidate = MutableStateFlow<WebDavServer?>(null)

  @Composable
  fun viewState(): WebDavServersViewState {
    val servers by webDavLibrary.servers().collectAsState(initial = emptyList())
    val dialogState by dialog.collectAsState()
    val deleteState by deleteCandidate.collectAsState()
    // Keystore decrypt runs off the composition thread and only when the
    // server list changes — not on every keystroke in the edit dialog.
    val needsPasswordReEntry by produceState(initialValue = emptySet(), key1 = servers) {
      value = withContext(Dispatchers.Default) {
        webDavLibrary.undecryptableServerIds()
      }
    }
    return WebDavServersViewState(
      servers = servers,
      needsPasswordReEntry = needsPasswordReEntry,
      dialog = dialogState,
      deleteCandidate = deleteState,
    )
  }

  fun addServer() {
    invalidateDialog()
    dialog.value = WebDavServerDialog(
      existingId = null,
      name = "",
      url = "",
      username = "",
      password = "",
      trustAllCertificates = false,
    )
  }

  fun editServer(server: WebDavServer) {
    invalidateDialog()
    dialog.value = WebDavServerDialog(
      existingId = server.id,
      name = server.name,
      url = server.baseUrl,
      username = server.username,
      password = "",
      trustAllCertificates = server.trustAllCertificates,
    )
  }

  fun dismissDialog() {
    invalidateDialog()
    dialog.value = null
  }

  private fun invalidateDialog() {
    dialogSession++
    connectionGeneration++
  }

  fun updateDialog(update: (WebDavServerDialog) -> WebDavServerDialog) {
    val current = dialog.value ?: return
    if (current.saving) return
    val updated = update(current)
    val credentialsChanged = current.existingId != updated.existingId || current.url != updated.url ||
      current.username != updated.username || current.password != updated.password ||
      current.trustAllCertificates != updated.trustAllCertificates
    if (credentialsChanged) {
      connectionGeneration++
      dialog.value = updated.copy(testing = false, testOutcome = null)
    } else {
      dialog.value = updated
    }
  }

  fun requestDelete(server: WebDavServer) {
    deleteCandidate.value = server
  }

  fun dismissDelete() {
    deleteCandidate.value = null
  }

  fun confirmDelete() {
    val candidate = deleteCandidate.value ?: return
    deleteCandidate.value = null
    scope.launch {
      webDavLibrary.deleteServer(candidate.id)
    }
  }

  fun testConnection() {
    val current = dialog.value ?: return
    if (current.testing || current.saving) return
    val session = dialogSession
    val generation = ++connectionGeneration
    dialog.value = current.copy(testing = true, testOutcome = null)
    scope.launch {
      val outcome = try {
        val result = if (current.existingId != null && current.password.isBlank()) {
          webDavLibrary.testConnectionWithSavedPassword(
            serverId = current.existingId,
            baseUrl = current.url,
            username = current.username,
            trustAllCertificates = current.trustAllCertificates,
          )
        } else {
          webDavLibrary.testConnection(current.url, current.username, current.password, current.trustAllCertificates)
        }
        when (result) {
          is WebDavProbeResult.Success -> if (result.rangeSupported) WebDavTestOutcome.Success else WebDavTestOutcome.RangeMissing
          WebDavProbeResult.AuthError -> WebDavTestOutcome.AuthError
          WebDavProbeResult.CertificateError -> WebDavTestOutcome.CertificateError
          WebDavProbeResult.NetworkError -> WebDavTestOutcome.NetworkError
          is WebDavProbeResult.Other -> WebDavTestOutcome.InvalidAddress
        }
      } catch (e: CancellationException) {
        if (session == dialogSession && generation == connectionGeneration) {
          dialog.update { it?.copy(testing = false) }
        }
        throw e
      } catch (_: Exception) {
        WebDavTestOutcome.InvalidAddress
      }
      if (session == dialogSession && generation == connectionGeneration) {
        dialog.update { it?.copy(testing = false, testOutcome = outcome) }
      }
    }
  }

  fun save() {
    val current = dialog.value ?: return
    if (current.saving) return
    val session = dialogSession
    connectionGeneration++
    dialog.value = current.copy(saving = true, testing = false, testOutcome = null)
    scope.launch {
      val outcome = try {
        webDavLibrary.saveServer(
          name = current.name,
          baseUrl = current.url,
          username = current.username,
          password = current.password.takeIf { it.isNotBlank() },
          trustAllCertificates = current.trustAllCertificates,
          existingId = current.existingId,
        )
        null
      } catch (e: CancellationException) {
        if (session == dialogSession) dialog.update { it?.copy(saving = false) }
        throw e
      } catch (_: IllegalArgumentException) {
        if (current.password.isBlank() && current.existingId == null) {
          WebDavTestOutcome.MissingPassword
        } else {
          WebDavTestOutcome.InvalidAddress
        }
      } catch (_: Exception) {
        WebDavTestOutcome.SaveError
      }
      if (session != dialogSession) return@launch
      if (outcome == null) {
        dismissDialog()
      } else {
        dialog.update { it?.copy(saving = false, testOutcome = outcome) }
      }
    }
  }

  fun browse(server: WebDavServer) {
    navigator.goTo(Destination.WebDavBrowse(server.id, origin))
  }

  fun back() {
    dismissDialog()
    navigator.goBack()
  }

  @AssistedFactory
  interface Factory {
    fun create(origin: Origin): WebDavServersViewModel
  }
}
