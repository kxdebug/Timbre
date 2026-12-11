package voice.features.settings.discover

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.datastore.core.DataStore
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import voice.core.common.DispatcherProvider
import voice.core.common.MainScope
import voice.core.data.store.DiscoverPageStore
import voice.core.online.OnlineRecommendGroup
import voice.core.online.OnlineSourceInfo
import voice.core.online.OnlineSourceService
import voice.navigation.Navigator

data class DiscoverSettingsViewState(
  val discoverPageEnabled: Boolean,
  val sources: List<OnlineSourceInfo>,
  val sourcesLoaded: Boolean,
  val sourceGroups: List<OnlineRecommendGroup> = emptyList(),
  val groupOrder: Map<String, List<String>> = emptyMap(),
  val groupOrderingSources: Set<String> = emptySet(),
)

@Inject
class DiscoverSettingsViewModel(
  @DiscoverPageStore
  private val discoverPageStore: DataStore<Boolean>,
  private val onlineSourceService: OnlineSourceService,
  private val navigator: Navigator,
  dispatcherProvider: DispatcherProvider,
) {

  private val mainScope = MainScope(dispatcherProvider)

  @Composable
  fun viewState(): DiscoverSettingsViewState {
    val discoverPageEnabled by remember { discoverPageStore.data }.collectAsState(initial = true)
    val sourceOrder by remember { onlineSourceService.discoverSourceOrder() }.collectAsState(initial = emptyList())
    var rawSources by remember { mutableStateOf<List<OnlineSourceInfo>>(emptyList()) }
    var sourceGroups by remember { mutableStateOf<List<OnlineRecommendGroup>>(emptyList()) }
    var groupOrderingSources by remember { mutableStateOf<Set<String>>(emptySet()) }
    var sourcesLoaded by remember { mutableStateOf(false) }

    LaunchedEffect(onlineSourceService) {
      rawSources = try {
        onlineSourceService.sources()
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        emptyList()
      }
      sourceGroups = onlineSourceService.recommendGroups()
      groupOrderingSources = sourceGroups.map { it.source }.distinct().filter { source ->
        onlineSourceService.supportsDiscoverGroupOrdering(source)
      }.toSet()
      sourcesLoaded = true
    }

    var groupOrderMap by remember { mutableStateOf<Map<String, List<String>>>(emptyMap()) }

    LaunchedEffect(onlineSourceService, sourceGroups) {
      sourceGroups.map { it.source }.distinct().forEach { source ->
        launch {
          onlineSourceService.discoverGroupOrder(source).collect { order ->
            groupOrderMap = groupOrderMap + (source to order)
          }
        }
      }
    }

    val orderedSources = remember(rawSources, sourceOrder) {
      OnlineSourceService.sortBySourceOrder(rawSources, sourceOrder) { it.name }
    }

    return DiscoverSettingsViewState(
      discoverPageEnabled = discoverPageEnabled,
      sources = orderedSources,
      sourcesLoaded = sourcesLoaded,
      sourceGroups = sourceGroups,
      groupOrder = groupOrderMap,
      groupOrderingSources = groupOrderingSources,
    )
  }

  fun toggleDiscoverPage() {
    mainScope.launch {
      discoverPageStore.updateData { enabled -> !enabled }
    }
  }

  fun reorderSources(order: List<String>) {
    mainScope.launch {
      onlineSourceService.setDiscoverSourceOrder(order)
    }
  }

  fun reorderGroups(
    source: String,
    order: List<String>,
  ) {
    mainScope.launch {
      onlineSourceService.setDiscoverGroupOrder(source, order)
    }
  }

  fun back() {
    navigator.goBack()
  }
}
