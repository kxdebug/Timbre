package voice.features.podcast

import androidx.navigation3.runtime.NavEntry
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import voice.navigation.Destination
import voice.navigation.NavEntryProvider

@ContributesTo(AppScope::class)
interface PodcastGraph {
  val podcastSourcesViewModel: PodcastSourcesViewModel
}

@ContributesTo(AppScope::class)
interface PodcastBindings {

  @Binds
  fun bindPodcastGateway(real: RealPodcastGateway): PodcastGateway
}

@ContributesTo(AppScope::class)
interface PodcastNavProvider {

  @Provides
  @IntoSet
  fun podcastSourcesNavEntryProvider(): NavEntryProvider<*> = NavEntryProvider<Destination.PodcastSources> { key ->
    NavEntry(key) {
      PodcastSourcesScreen()
    }
  }
}
