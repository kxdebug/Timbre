package voice.features.podcast

import android.net.Uri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import voice.core.data.BookId
import voice.core.online.OnlinePlaybackCatalog
import voice.core.online.OnlineUri
import voice.core.playback.PlayerController
import voice.core.podcast.PODCAST_SOURCE
import voice.core.podcast.ParsedPodcastFeed
import voice.core.podcast.PodcastEpisode
import voice.core.podcast.PodcastFeed
import voice.core.podcast.PodcastFoldersState
import voice.core.podcast.PodcastRepository

interface PodcastGateway {
  val feedsFlow: Flow<List<PodcastFeed>>
  val foldersFlow: Flow<PodcastFoldersState>
  val episodesMapFlow: StateFlow<Map<String, List<PodcastEpisode>>>
  val shelfFeedIdsFlow: Flow<Set<String>>

  suspend fun feed(feedId: String): PodcastFeed?
  suspend fun episodes(feedId: String): List<PodcastEpisode>
  suspend fun previewFeed(url: String): ParsedPodcastFeed
  suspend fun subscribeUrl(
    url: String,
    addToShelf: Boolean = false,
    folderId: String? = null,
  ): ParsedPodcastFeed
  suspend fun importFromUrl(
    url: String,
    addToShelf: Boolean = false,
    folderId: String? = null,
  ): PodcastRepository.ImportFromFileResult
  suspend fun importFromUri(
    uri: Uri,
    addToShelf: Boolean = false,
    folderId: String? = null,
  ): PodcastRepository.ImportFromFileResult
  suspend fun refreshFeed(feedId: String): ParsedPodcastFeed
  suspend fun setFeedEnabled(
    feedId: String,
    enabled: Boolean,
  )
  suspend fun setSortNewestFirst(
    feedId: String,
    newestFirst: Boolean,
  )
  suspend fun addToShelf(feedId: String)
  suspend fun removeFromShelf(feedId: String)
  suspend fun unsubscribe(
    feedId: String,
    removeFromShelf: Boolean = true,
  )

  suspend fun createFolder(name: String): String
  suspend fun renameFolder(
    folderId: String,
    name: String,
  ): Boolean
  suspend fun deleteFolders(folderIds: Collection<String>): Int
  suspend fun moveFeedsToFolder(
    feedIds: Collection<String>,
    folderId: String?,
  ): Boolean

  suspend fun startPlayback(
    feedId: String,
    startEpisodeId: String?,
    autoPlay: Boolean = true,
  ): BookId?
}

@Inject
@SingleIn(AppScope::class)
class RealPodcastGateway(
  private val repository: PodcastRepository,
  private val onlinePlaybackCatalog: OnlinePlaybackCatalog,
  private val playerController: PlayerController,
) : PodcastGateway {

  override val feedsFlow: Flow<List<PodcastFeed>> = repository.feedsFlow

  override val foldersFlow: Flow<PodcastFoldersState> = repository.foldersFlow

  override val episodesMapFlow: StateFlow<Map<String, List<PodcastEpisode>>> = repository.episodesMapFlow

  override val shelfFeedIdsFlow: Flow<Set<String>> = repository.shelfFeedIdsFlow

  override suspend fun feed(feedId: String): PodcastFeed? = repository.feed(feedId)

  override suspend fun episodes(feedId: String): List<PodcastEpisode> = repository.episodes(feedId)

  override suspend fun previewFeed(url: String): ParsedPodcastFeed = repository.previewFeed(url)

  override suspend fun subscribeUrl(
    url: String,
    addToShelf: Boolean,
    folderId: String?,
  ): ParsedPodcastFeed = repository.subscribeUrl(url, addToShelf, folderId)

  override suspend fun importFromUrl(
    url: String,
    addToShelf: Boolean,
    folderId: String?,
  ): PodcastRepository.ImportFromFileResult = repository.importFromUrl(url, addToShelf, folderId)

  override suspend fun importFromUri(
    uri: Uri,
    addToShelf: Boolean,
    folderId: String?,
  ): PodcastRepository.ImportFromFileResult = repository.importFromUri(uri, addToShelf, folderId)

  override suspend fun refreshFeed(feedId: String): ParsedPodcastFeed = repository.refreshFeed(feedId)

  override suspend fun setFeedEnabled(
    feedId: String,
    enabled: Boolean,
  ) = repository.setFeedEnabled(feedId, enabled)

  override suspend fun setSortNewestFirst(
    feedId: String,
    newestFirst: Boolean,
  ) = repository.setSortNewestFirst(feedId, newestFirst)

  override suspend fun addToShelf(feedId: String) = repository.addToShelf(feedId)

  override suspend fun removeFromShelf(feedId: String) = repository.removeFromShelf(feedId)

  override suspend fun unsubscribe(
    feedId: String,
    removeFromShelf: Boolean,
  ) = repository.unsubscribe(feedId, removeFromShelf)

  override suspend fun createFolder(name: String): String = repository.createFolder(name)

  override suspend fun renameFolder(
    folderId: String,
    name: String,
  ): Boolean = repository.renameFolder(folderId, name)

  override suspend fun deleteFolders(folderIds: Collection<String>): Int = repository.deleteFolders(folderIds)

  override suspend fun moveFeedsToFolder(
    feedIds: Collection<String>,
    folderId: String?,
  ): Boolean = repository.moveFeedsToFolder(feedIds, folderId)

  override suspend fun startPlayback(
    feedId: String,
    startEpisodeId: String?,
    autoPlay: Boolean,
  ): BookId? {
    val bookId = BookId(OnlineUri.buildBookUri(PODCAST_SOURCE, feedId))
    val token = if (startEpisodeId != null) {
      onlinePlaybackCatalog.requestStartAt(PODCAST_SOURCE, feedId, startEpisodeId)
      onlinePlaybackCatalog.pendingStartToken(bookId)
    } else {
      null
    }
    var completed = false
    try {
      val book = onlinePlaybackCatalog.book(bookId) ?: return null
      if (token != null && onlinePlaybackCatalog.pendingStartToken(bookId) != token) {
        return null
      }
      playerController.playBook(book, autoPlay = autoPlay)
      if (token != null) {
        completed = onlinePlaybackCatalog.completePendingStart(bookId, token)
        if (!completed) return null
      }
      return book.id
    } finally {
      if (token != null && !completed) {
        onlinePlaybackCatalog.cancelPendingStart(bookId, token)
      }
    }
  }
}
