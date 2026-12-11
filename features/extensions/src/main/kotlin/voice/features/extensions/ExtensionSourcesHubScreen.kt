package voice.features.extensions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.retain.retain
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.navigation3.runtime.NavEntry
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import voice.core.common.rootGraphAs
import voice.core.extension.ExtensionManager
import voice.core.podcast.PodcastRepository
import voice.core.ui.icons.VoiceIcons
import voice.navigation.Destination
import voice.navigation.NavEntryProvider
import voice.navigation.Navigator
import voice.core.strings.R as StringsR

@ContributesTo(AppScope::class)
interface ExtensionSourcesHubGraph {
  val extensionSourcesHubViewModel: ExtensionSourcesHubViewModel
}

@ContributesTo(AppScope::class)
interface ExtensionSourcesHubProvider {

  @Provides
  @IntoSet
  fun extensionSourcesHubNavEntryProvider(): NavEntryProvider<*> = NavEntryProvider<Destination.ExtensionSources> { key ->
    NavEntry(key) {
      ExtensionSourcesHubScreen()
    }
  }
}

@Inject
class ExtensionSourcesHubViewModel(
  private val extensionManager: ExtensionManager,
  private val podcastRepository: PodcastRepository,
  private val navigator: Navigator,
) {

  @Composable
  fun viewState(): ExtensionSourcesHubViewState {
    val packages by remember { extensionManager.packagesStore().data }.collectAsState(initial = emptyList())
    val podcasts by remember { podcastRepository.feedsFlow }.collectAsState(initial = emptyList())
    return ExtensionSourcesHubViewState(
      jdrPackageCount = packages.size,
      podcastCount = podcasts.size,
    )
  }

  fun openJdr() {
    navigator.goTo(Destination.JdrExtensionSources)
  }

  fun openPodcasts() {
    navigator.goTo(Destination.PodcastSources)
  }

  fun back() {
    navigator.goBack()
  }
}

data class ExtensionSourcesHubViewState(
  val jdrPackageCount: Int,
  val podcastCount: Int,
)

@Composable
fun ExtensionSourcesHubScreen(modifier: Modifier = Modifier) {
  val viewModel = retain {
    rootGraphAs<ExtensionSourcesHubGraph>().extensionSourcesHubViewModel
  }
  val viewState = viewModel.viewState()
  Scaffold(
    modifier = modifier,
    topBar = {
      TopAppBar(
        title = { Text(stringResource(StringsR.string.extensions_hub_title)) },
        navigationIcon = {
          IconButton(onClick = viewModel::back) {
            Icon(
              imageVector = VoiceIcons.ArrowBack,
              contentDescription = stringResource(StringsR.string.common_action_close),
            )
          }
        },
      )
    },
  ) { contentPadding ->
    LazyColumn(contentPadding = contentPadding) {
      item {
        ListItem(
          modifier = Modifier.clickable(onClick = viewModel::openJdr),
          leadingContent = {
            Icon(
              imageVector = VoiceIcons.Download,
              contentDescription = stringResource(StringsR.string.extensions_hub_jdr_title),
            )
          },
          supportingContent = {
            Text(
              if (viewState.jdrPackageCount > 0) {
                pluralStringResource(
                  StringsR.plurals.extensions_hub_jdr_count,
                  viewState.jdrPackageCount,
                  viewState.jdrPackageCount,
                )
              } else {
                stringResource(StringsR.string.extensions_hub_jdr_summary)
              },
            )
          },
          trailingContent = {
            Icon(imageVector = VoiceIcons.ChevronRight, contentDescription = null)
          },
        ) {
          Text(stringResource(StringsR.string.extensions_hub_jdr_title))
        }
      }
      item {
        ListItem(
          modifier = Modifier.clickable(onClick = viewModel::openPodcasts),
          leadingContent = {
            Icon(
              imageVector = VoiceIcons.RssFeed,
              contentDescription = stringResource(StringsR.string.extensions_hub_podcast_title),
            )
          },
          supportingContent = {
            Text(
              if (viewState.podcastCount > 0) {
                stringResource(StringsR.string.extensions_hub_podcast_count, viewState.podcastCount)
              } else {
                stringResource(StringsR.string.extensions_hub_podcast_summary)
              },
            )
          },
          trailingContent = {
            Icon(imageVector = VoiceIcons.ChevronRight, contentDescription = null)
          },
        ) {
          Text(stringResource(StringsR.string.extensions_hub_podcast_title))
        }
      }
    }
  }
}
