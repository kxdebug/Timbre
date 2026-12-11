package voice.core.data.repo

import kotlinx.coroutines.flow.Flow
import voice.core.data.Chapter
import voice.core.data.ChapterId

public interface ChapterRepo {

  /**
   * The ids of chapters whose row was written or updated.
   *
   * Books are assembled from the chapter rows, but the book flows only observe
   * the book content. Consumers that derive something from a chapter (the
   * playback screen shows its duration, the shelf shows the remaining time)
   * need this signal to refresh without waiting for the next position write.
   */
  public val changes: Flow<ChapterId>

  public suspend fun get(id: ChapterId): Chapter?

  public suspend fun put(chapter: Chapter)

  /** Updates only a still-existing chapter whose duration has not changed since it was read. */
  public suspend fun updateDurationIfPresent(
    id: ChapterId,
    expectedDuration: Long,
    duration: Long,
  ): Boolean

  public suspend fun putAll(chapters: Collection<Chapter>)

  /**
   * Loads the given chapters into the in-memory cache in bulk so that
   * subsequent [get] calls don't trigger one database query per chapter.
   */
  public suspend fun prefetch(ids: Collection<ChapterId>)

  /** Drops cached chapter ids after a database-wide id rewrite. */
  public suspend fun invalidateCache()
}
