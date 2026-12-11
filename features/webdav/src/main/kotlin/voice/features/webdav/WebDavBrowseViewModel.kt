package voice.features.webdav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.net.toUri
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import voice.core.common.DispatcherProvider
import voice.core.common.MainScope
import voice.core.common.comparator.NaturalOrderComparator
import voice.core.data.isAudioFileName
import voice.core.data.normalizeRemoteUrl
import voice.core.playback.PlayerController
import voice.core.webdav.WebDavBookSource
import voice.core.webdav.WebDavException
import voice.core.webdav.WebDavLibrary
import voice.core.webdav.WebDavPlayback
import voice.core.webdav.WebDavResource
import voice.core.webdav.decodeWebDavPathSegment
import voice.navigation.Destination
import voice.navigation.Navigator
import voice.navigation.Origin
import java.net.URI

/** Why the browse screen shows an error. */
enum class WebDavBrowseError {
  /** The credentials did not work - e.g. the stored password cannot be
   *  decrypted after a reinstall, or the password changed on the server. */
  Auth,

  /** Anything else (server unreachable, malformed response, ...). */
  Generic,
}

data class WebDavBrowseViewState(
  val serverName: String,
  val path: String,
  val entries: List<WebDavEntry>,
  val loading: Boolean,
  val error: WebDavBrowseError?,
  val importing: Boolean = false,
  /** The folder is already on the shelf, so there is nothing left to add. */
  val alreadyMapped: Boolean = false,
) {
  data class WebDavEntry(
    val url: String,
    val name: String,
    val isDirectory: Boolean,
  )
}

@AssistedInject
class WebDavBrowseViewModel(
  private val webDavLibrary: WebDavLibrary,
  private val playback: WebDavPlayback,
  private val player: PlayerController,
  dispatcherProvider: DispatcherProvider,
  private val navigator: Navigator,
  @Assisted
  private val serverId: String,
  @Assisted
  private val origin: Origin,
) {

  private val scope = MainScope(dispatcherProvider)
  private var importJob: Job? = null
  private var importGeneration = 0L
  private var loadGeneration = 0L
  private var loadJob: Job? = null
  private var startJob: Job? = null
  private var rootUrl: String? = null
  private var resources: List<WebDavResource> = emptyList()
  private var started = false

  private val state = MutableStateFlow(
    WebDavBrowseViewState(
      serverName = "",
      path = "",
      entries = emptyList(),
      loading = true,
      error = null,
    ),
  )

  @Composable
  fun viewState(): WebDavBrowseViewState {
    val value by state.collectAsState()
    return value
  }

  fun start(folderUrl: String?) {
    if (started) return
    started = true
    if (state.value.path.isNotBlank()) {
      if (state.value.loading) load(state.value.path)
      return
    }
    val generation = loadGeneration
    startJob = scope.launch {
      try {
        val server = webDavLibrary.server(serverId)
        currentCoroutineContext().ensureActive()
        if (generation != loadGeneration) return@launch
        if (server == null) {
          state.update { it.copy(error = WebDavBrowseError.Generic, loading = false) }
          return@launch
        }
        rootUrl = server.baseUrl.trimEnd('/')
        state.update { it.copy(serverName = server.name) }
        val target = (folderUrl ?: server.baseUrl).trimEnd('/')
        if (!isWithinRoot(target)) {
          state.update { it.copy(loading = false, error = WebDavBrowseError.Generic) }
        } else {
          val source = webDavLibrary.bookSources().first().firstOrNull {
            it.serverId == serverId && it.url.trimEnd('/') == target
          }
          currentCoroutineContext().ensureActive()
          if (generation != loadGeneration) return@launch
          val isFile = when (source?.isDirectory) {
            true -> false
            false -> true
            null -> (source?.mode == WebDavBookSource.Mode.SingleBook || (source == null && folderUrl != null)) &&
              target.toUri().lastPathSegment.orEmpty().isAudioFileName()
          }
          load(if (isFile) target.substringBeforeLast('/') else target)
        }
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        if (generation == loadGeneration) state.update { it.copy(loading = false, error = WebDavBrowseError.Generic) }
      }
    }
  }

  fun load(
    url: String,
    refresh: Boolean = false,
  ) {
    if (state.value.importing || !isWithinRoot(url)) return
    val generation = ++loadGeneration
    loadJob?.cancel()
    resources = emptyList()
    state.update { it.copy(path = url.trimEnd('/'), entries = emptyList(), loading = true, error = null) }
    loadJob = scope.launch {
      try {
        val entries = webDavLibrary.list(serverId, url.trimEnd('/') + "/", refresh = refresh)
          .sortedWith(
            compareByDescending<WebDavResource> { it.isDirectory }.thenComparator { left, right ->
              NaturalOrderComparator.stringComparator.compare(left.name, right.name)
            },
          )
        currentCoroutineContext().ensureActive()
        if (generation != loadGeneration || state.value.importing) return@launch
        resources = entries
        // The mapping is a hint for the add button only; a failed read must
        // not take the listing down with it.
        val mapped = runCatching {
          webDavLibrary.bookSources().first().any {
            it.serverId == serverId && normalizeRemoteUrl(it.url) == normalizeRemoteUrl(url)
          }
        }.getOrDefault(false)
        state.update {
          it.copy(
            path = url.trimEnd('/'),
            entries = entries.map { resource ->
              WebDavBrowseViewState.WebDavEntry(resource.url, resource.name, resource.isDirectory)
            },
            loading = false,
            alreadyMapped = mapped,
          )
        }
      } catch (e: CancellationException) {
        throw e
      } catch (_: WebDavException.Auth) {
        if (generation == loadGeneration) state.update { it.copy(loading = false, error = WebDavBrowseError.Auth) }
      } catch (_: Exception) {
        if (generation == loadGeneration) state.update { it.copy(loading = false, error = WebDavBrowseError.Generic) }
      }
    }
  }

  fun open(entry: WebDavBrowseViewState.WebDavEntry) {
    if (state.value.importing || state.value.loading || entry !in state.value.entries) return
    if (entry.isDirectory) {
      load(entry.url)
    } else {
      play(entry)
    }
  }

  fun retry() {
    if (!state.value.importing) load(state.value.path.ifBlank { rootUrl ?: return }, refresh = true)
  }

  fun stop() {
    started = false
    loadGeneration++
    startJob?.cancel()
    startJob = null
    loadJob?.cancel()
    loadJob = null
    cancelImport()
  }

  fun up() {
    if (state.value.importing) return
    val root = rootUrl ?: return
    val current = state.value.path.trimEnd('/')
    if (current.isBlank() || current == root || !isWithinRoot(current)) return
    val parent = current.substringBeforeLast('/', missingDelimiterValue = "")
    load(if (isWithinRoot(parent)) parent else root)
  }

  private fun isWithinRoot(url: String): Boolean {
    val root = rootUrl ?: return false
    val base = runCatching { URI(root).normalize() }.getOrNull() ?: return false
    val target = runCatching { URI(url).normalize() }.getOrNull() ?: return false
    if (!base.scheme.equals(target.scheme, ignoreCase = true) ||
      !base.rawAuthority.equals(target.rawAuthority, ignoreCase = true)
    ) {
      return false
    }
    if (target.rawUserInfo != null || target.rawQuery != null || target.rawFragment != null) return false
    val basePath = base.rawPath.orEmpty().trimEnd('/')
    val targetPath = target.rawPath.orEmpty().trimEnd('/')
    return targetPath == basePath || targetPath.startsWith("$basePath/")
  }

  fun mapFolder() {
    val current = state.value
    if (current.path.isBlank() || current.loading || current.importing || current.error != null) return
    val name = displayNameOf(current.path) ?: current.serverName
    val generation = ++importGeneration
    state.update { it.copy(importing = true) }
    importJob = scope.launch {
      try {
        webDavLibrary.mapFolder(serverId, current.path, name)
        ensureCurrentImport(generation)
        navigator.setRoot(if (origin == Origin.Onboarding) Destination.OnboardingCompletion else Destination.BookOverview)
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        if (generation == importGeneration) state.update { it.copy(error = WebDavBrowseError.Generic) }
      } finally {
        if (generation == importGeneration) state.update { it.copy(importing = false) }
      }
    }
  }

  private fun play(entry: WebDavBrowseViewState.WebDavEntry) {
    val snapshot = state.value
    if (snapshot.loading || snapshot.error != null || entry !in snapshot.entries || !entry.name.isAudioFileName()) return
    val listed = resources
    val generation = ++importGeneration
    state.update { it.copy(importing = true) }
    importJob = scope.launch {
      try {
        // Navigate before the folder is assembled: the playback screen shows
        // its loading state, so a folder with thousands of chapters no longer
        // freezes the list for the length of the import.
        val target = playback.bookIdFor(snapshot.path, entry.url)
        navigator.goTo(Destination.Playback(target))
        val book = playback.prepare(serverId, snapshot.path, displayNameOf(snapshot.path) ?: snapshot.serverName, listed, entry.url)
        ensureCurrentImport(generation)
        player.playBook(book, autoPlay = false)
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        if (generation == importGeneration) {
          state.update { it.copy(error = WebDavBrowseError.Generic) }
          // the screen is already open and would stay on its loading state
          navigator.goBack()
        }
      } finally {
        if (generation == importGeneration) state.update { it.copy(importing = false) }
      }
    }
  }
  private suspend fun ensureCurrentImport(generation: Long) {
    currentCoroutineContext().ensureActive()
    if (generation != importGeneration) throw CancellationException("Import is no longer active")
  }

  /** The last path segment as a readable name; encoded segments are decoded for the shelf card. */
  private fun displayNameOf(path: String): String? {
    val segment = path.toUri().lastPathSegment ?: return null
    return decodeWebDavPathSegment(segment).ifBlank { null }
  }

  fun cancelImport() {
    importGeneration++
    importJob?.cancel()
    importJob = null
    state.update { it.copy(importing = false) }
  }

  fun back() {
    stop()
    navigator.goBack()
  }

  @AssistedFactory
  interface Factory {
    fun create(
      serverId: String,
      origin: Origin,
    ): WebDavBrowseViewModel
  }
}
