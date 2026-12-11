package voice.core.podcast

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import voice.core.data.backup.BackupBookSelection
import voice.core.data.backup.ShelfBackupContribution
import voice.core.data.backup.ShelfBackupContributor
import voice.core.data.backup.ShelfBackupKind
import voice.core.data.backup.ShelfBackupRestore
import voice.core.logging.api.Logger
import voice.core.online.OnlineUri

@Serializable
private data class PodcastBackupEpisode(
  val id: String,
  val guid: String = "",
  val title: String,
  val audioUrl: String,
  val mimeType: String = "",
  val fileSizeBytes: Long = 0L,
  val pubDateText: String = "",
  val pubDateMillis: Long = 0L,
  val durationSeconds: Int = 0,
  val imageUrl: String = "",
  val link: String = "",
  val author: String = "",
  val order: Int = 0,
)

@Serializable
private data class PodcastBackupEntry(
  val feed: PodcastFeed,
  val episodes: List<PodcastBackupEpisode> = emptyList(),
  /** The folder the feed was filed under; null keeps older payloads readable. */
  val folderName: String? = null,
)

@Serializable
private data class PodcastBackupPayload(
  val entries: List<PodcastBackupEntry> = emptyList(),
  /**
   * Folder names in display order. Restoring by name (not id) is what lets a
   * backup move between installs: folder ids are random per install.
   */
  val folders: List<String> = emptyList(),
)

internal class PodcastShelfBackupContributor(
  private val repository: PodcastRepository,
) : ShelfBackupContributor {

  private val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
  }

  override val id: String = "podcasts"
  override val kind: ShelfBackupKind = ShelfBackupKind.Books
  override val preservesEmptyBookScope: Boolean = true

  override fun hasRestorableContent(payload: JsonElement): Boolean {
    return runCatching { decodePayload(payload).entries.isNotEmpty() }.getOrDefault(false)
  }

  /**
   * Reads both payload shapes: the object written now (folders included) and the
   * bare array written before folders existed. An older backup must keep
   * restoring instead of failing its whole section.
   */
  private fun decodePayload(payload: JsonElement): PodcastBackupPayload {
    return when {
      payload is JsonArray -> PodcastBackupPayload(
        entries = json.decodeFromJsonElement(ListSerializer(PodcastBackupEntry.serializer()), payload),
      )
      else -> json.decodeFromJsonElement(PodcastBackupPayload.serializer(), payload)
    }
  }

  override suspend fun save(selection: BackupBookSelection): ShelfBackupContribution {
    return saveEntries(selection, includeEpisodes = true)
  }

  override suspend fun saveWithoutBulkData(
    selection: BackupBookSelection,
    bookIds: Set<String>,
  ): ShelfBackupContribution = saveEntries(selection, includeEpisodes = false)

  private suspend fun saveEntries(
    selection: BackupBookSelection,
    includeEpisodes: Boolean,
  ): ShelfBackupContribution {
    val folderState = repository.folders()
    val folderNamesById = folderState.folders.associate { it.id to it.name }
    val feeds = repository.feeds()
      .filter { feed ->
        selection.includes(OnlineUri.buildBookUri(PODCAST_SOURCE, feed.feedId))
      }
      .sortedBy { it.feedId }
    val entries = feeds.map { feed ->
      val episodes = if (includeEpisodes) {
        repository.episodes(feed.feedId).map { ep ->
          PodcastBackupEpisode(
            id = ep.id,
            guid = ep.guid,
            title = ep.title,
            audioUrl = ep.audioUrl,
            mimeType = ep.mimeType,
            fileSizeBytes = ep.fileSizeBytes,
            pubDateText = ep.pubDateText,
            pubDateMillis = ep.pubDateMillis,
            durationSeconds = ep.durationSeconds,
            imageUrl = ep.imageUrl,
            link = ep.link,
            author = ep.author,
            order = ep.order,
          )
        }
      } else {
        emptyList()
      }
      PodcastBackupEntry(
        feed = feed,
        episodes = episodes,
        // A feed whose folder is gone is saved without one, matching the UI.
        folderName = folderState.feedFolders[feed.feedId]?.let { folderNamesById[it] },
      )
    }
    val payload = PodcastBackupPayload(
      entries = entries,
      folders = folderState.folders.map { it.name },
    )
    return ShelfBackupContribution(
      count = entries.size,
      payload = json.encodeToJsonElement(PodcastBackupPayload.serializer(), payload),
      countsAsBook = false,
    )
  }

  override suspend fun restore(
    payload: JsonElement,
    selection: BackupBookSelection,
  ): ShelfBackupRestore {
    val decoded = try {
      decodePayload(payload)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Logger.w(e, "Could not read the podcasts section of the backup")
      return ShelfBackupRestore(restored = 0, total = 0, countsAsBook = false, warnings = listOf(id))
    }
    val entries = decoded.entries
    val chosen = entries
      .filter { selection.includes(OnlineUri.buildBookUri(PODCAST_SOURCE, it.feed.feedId)) }
      .distinctBy { it.feed.feedId }
    if (chosen.isEmpty()) {
      return ShelfBackupRestore(restored = 0, total = 0, countsAsBook = false)
    }
    val feeds = chosen.map { it.feed }
    val episodesByFeed = chosen.associate { entry ->
      entry.feed.feedId to entry.episodes.map { ep ->
        PodcastEpisode(
          id = ep.id,
          guid = ep.guid,
          title = ep.title,
          description = "",
          audioUrl = ep.audioUrl,
          mimeType = ep.mimeType,
          fileSizeBytes = ep.fileSizeBytes,
          pubDateText = ep.pubDateText,
          pubDateMillis = ep.pubDateMillis,
          durationSeconds = ep.durationSeconds,
          imageUrl = ep.imageUrl,
          link = ep.link,
          author = ep.author,
          order = ep.order,
        )
      }
    }
    val restored = try {
      repository.restoreFromBackup(feeds, episodesByFeed)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Logger.w(e, "Failed to restore podcasts from backup")
      return ShelfBackupRestore(restored = 0, total = chosen.size, countsAsBook = false, warnings = listOf(id))
    }
    // Folders are regrouped by name, so a backup restores onto an install whose
    // folder ids are all different. A failure here must not undo the feeds.
    runFolderWrite("restore podcast folders") {
      repository.restoreFoldersFromBackup(
        folderNames = decoded.folders,
        restoredEntries = chosen.map { it.feed.feedId to it.folderName },
      )
    }
    return ShelfBackupRestore(
      restored = restored,
      total = chosen.size,
      countsAsBook = false,
    )
  }
}
