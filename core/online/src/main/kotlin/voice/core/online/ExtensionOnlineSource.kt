package voice.core.online

/**
 * A locally executed source backend (imported .jdr extension packages).
 * [OnlineSourceService] dispatches to the first backend whose
 * [handles] returns true for a source name before ever touching the
 * remote download server, so extension sources work without any
 * server configuration and run entirely on the user's device.
 */
public interface ExtensionOnlineSource {

  /** Whether this backend claims the given source name (e.g. `jdr:` prefixed). */
  public fun handles(source: String): Boolean

  /** Whether at least one source of this backend is enabled. */
  public suspend fun hasEnabledSources(): Boolean

  /** Enabled sources as search chips, with their `jdr:` prefixed names. */
  public suspend fun enabledSourceInfos(): List<OnlineSourceInfo>

  /**
   * Whether [source] can play back restored shelf books on this device right now.
   * Built-in backends (e.g. podcast/RSS) can return true even before any feeds
   * are restored, whereas extension scripts require the extension to be installed.
   */
  public suspend fun isSourceAvailable(source: String): Boolean {
    return enabledSourceInfos().any { it.name == source && it.enabled }
  }

  /** Recommendation slots contributed by this backend. Default keeps
   *  server-only backends and fakes source-compatible. */
  public suspend fun recommendGroups(): List<OnlineRecommendGroup> = emptyList()

  /** Loads books for one recommendation slot. */
  public suspend fun browse(
    source: String,
    groupId: String,
    page: Int,
  ): List<OnlineSearchResult> = emptyList()

  public suspend fun search(
    source: String,
    keyword: String,
  ): List<OnlineSearchResult>

  public suspend fun chapters(
    source: String,
    bookId: String,
  ): List<OnlineChapter>

  /**
   * Explicitly refreshes the chapter list from remote storage when the user
   * requests updated chapters. Defaults to [chapters] for backends that already fetch fresh state.
   */
  public suspend fun refreshChapters(
    source: String,
    bookId: String,
  ): List<OnlineChapter> = chapters(source, bookId)

  /**
   * Resolves a playable url for one chapter.
   *
   * [order] is the chapter's position in the album as persisted in
   * [OnlineChapter.order]. Sources whose audio stage only accepts an episode
   * number (instead of the chapter id) would otherwise have to page through
   * their own chapter list to find it, because the extras collected during
   * [chapters] live in an in-memory cache that a cold start loses. Passing it
   * costs nothing for sources that do not read it.
   */
  public suspend fun resolveDirectUrl(
    source: String,
    bookId: String,
    chapterId: String,
    order: Int? = null,
  ): ResolvedStream?

  /** Whether this backend lets users reorder its recommendation slots. */
  public suspend fun supportsDiscoverGroupOrdering(source: String): Boolean = false

  /**
   * Whether this backend lets the user choose the chapter order of [bookId].
   *
   * Default false, so the download server and every extension source keep their
   * single natural order and their dialogs stay unchanged. Only a source that
   * really stores both orders opts in.
   */
  public suspend fun supportsChapterSort(bookId: String): Boolean = false

  /**
   * Current order of [bookId]: true for newest first, false for oldest first.
   * Null means "not applicable", which keeps the toggle hidden.
   */
  public suspend fun chapterSortNewestFirst(bookId: String): Boolean? = null

  /** Flips the stored chapter order of [bookId]; returns the new value. */
  public suspend fun setChapterSortNewestFirst(
    bookId: String,
    newestFirst: Boolean,
  ): Boolean = newestFirst
}
