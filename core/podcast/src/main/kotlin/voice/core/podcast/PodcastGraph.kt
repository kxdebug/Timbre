package voice.core.podcast

import android.app.Application
import androidx.datastore.core.DataStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import voice.core.common.DispatcherProvider
import voice.core.data.backup.ShelfBackupContributor
import voice.core.initializer.AppInitializer
import voice.core.logging.api.Logger
import voice.core.online.ExtensionOnlineSource
import voice.core.online.OnlineSourceService
import java.io.File

@ContributesTo(AppScope::class)
public interface PodcastGraph {

  @Provides
  @SingleIn(AppScope::class)
  public fun podcastFeedsStore(factory: PodcastStoreFactory): DataStore<List<PodcastFeed>> {
    return factory.feeds()
  }

  @Provides
  @SingleIn(AppScope::class)
  public fun podcastFoldersStore(factory: PodcastStoreFactory): DataStore<PodcastFoldersState> {
    return factory.folders()
  }

  @Provides
  @SingleIn(AppScope::class)
  public fun podcastEpisodeStore(application: Application): PodcastEpisodeStore {
    return PodcastEpisodeStore(File(application.filesDir, PodcastEpisodeStore.EPISODES_DIR))
  }

  @Provides
  @SingleIn(AppScope::class)
  public fun podcastHttpClient(): PodcastHttpClient {
    return PodcastHttpClient(PodcastHttpClient.defaultOkHttpClient())
  }

  @Provides
  @SingleIn(AppScope::class)
  @IntoSet
  public fun podcastExtensionOnlineSource(source: PodcastOnlineSource): ExtensionOnlineSource = source

  @Provides
  @SingleIn(AppScope::class)
  @IntoSet
  public fun podcastShelfBackupContributor(repository: PodcastRepository): ShelfBackupContributor {
    return PodcastShelfBackupContributor(repository)
  }
}

@ContributesIntoSet(AppScope::class)
@Inject
public class PodcastStartupInitializer(
  private val repository: PodcastRepository,
  private val onlineSourceService: OnlineSourceService,
  dispatcherProvider: DispatcherProvider,
) : AppInitializer {

  private val scope = CoroutineScope(SupervisorJob() + dispatcherProvider.io)

  override fun onAppStart(application: Application) {
    scope.launch {
      runCatching { repository.warmEpisodes() }
        .onFailure { Logger.w("Warming podcast episodes failed: $it") }
    }
    scope.launch {
      // A subscription removed outside the normal path would otherwise leave a
      // membership behind, and its id would pull the show back into a folder on
      // the next subscribe.
      runCatching { repository.pruneFolders() }
        .onFailure { Logger.w("Pruning podcast folder memberships failed: $it") }
    }
    scope.launch {
      onlineSourceService.shelf().collect { books ->
        for (book in books) {
          if (book.source == PODCAST_SOURCE) {
            runCatching { repository.ensurePendingFeedSubscribed(book) }
              .onFailure { Logger.w(it, "Could not persist pending podcast feed ${book.bookId}") }
          }
        }
      }
    }
  }
}
