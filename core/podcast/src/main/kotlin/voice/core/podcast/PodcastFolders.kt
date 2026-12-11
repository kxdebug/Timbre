package voice.core.podcast

import kotlinx.serialization.Serializable
import java.text.Normalizer
import java.util.Locale

public const val PODCAST_FOLDER_NAME_MAX_LENGTH: Int = 60

/**
 * A user-created group of RSS subscriptions, so an aggregated import of a few
 * hundred feeds does not land in one flat list.
 *
 * A feed belongs to at most one folder: [PodcastFoldersState.feedFolders] maps a
 * feed id to it, and a feed missing from the map is simply "uncategorised".
 * That keeps the folder an optional label instead of a second copy of the
 * subscription list.
 */
@Serializable
public data class PodcastFolder(
  public val id: String,
  public val name: String,
  public val createdAt: Long = 0L,
)

@Serializable
public data class PodcastFoldersState(
  public val folders: List<PodcastFolder> = emptyList(),
  public val feedFolders: Map<String, String> = emptyMap(),
)

public fun isValidPodcastFolderName(name: String): Boolean =
  name.trim().let { it.isNotEmpty() && it.length <= PODCAST_FOLDER_NAME_MAX_LENGTH } &&
    name.none { it.isISOControl() || it == '\u2028' || it == '\u2029' }

/** Name as it is compared: trimmed, NFC normalized and case folded. */
public fun normalizedPodcastFolderName(name: String): String =
  Normalizer.normalize(name.trim(), Normalizer.Form.NFC).lowercase(Locale.ROOT)

/** Whether two folder names mean the same folder to a user. */
public fun isSamePodcastFolderName(
  first: String,
  second: String,
): Boolean = normalizedPodcastFolderName(first) == normalizedPodcastFolderName(second)

/**
 * The feeds of [folderId], or every feed when it is null.
 *
 * Membership is resolved against [PodcastFoldersState.feedFolders], and a feed
 * pointing at a folder that no longer exists counts as uncategorised: a stale
 * membership must not hide a subscription from every list.
 */
public fun List<PodcastFeed>.inPodcastFolder(
  state: PodcastFoldersState,
  folderId: String?,
): List<PodcastFeed> {
  if (folderId == null) return this
  return filter { state.feedFolders[it.feedId] == folderId }
}

/** Feeds with no folder, including those whose folder was deleted. */
public fun List<PodcastFeed>.uncategorised(
  state: PodcastFoldersState,
): List<PodcastFeed> {
  val liveIds = state.folders.mapTo(HashSet()) { it.id }
  return filter { feed ->
    val folderId = state.feedFolders[feed.feedId]
    folderId == null || folderId !in liveIds
  }
}
