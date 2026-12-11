package voice.core.data.repo

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import voice.core.data.Book
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.ChapterId
import voice.core.data.PlaybackPosition

public interface BookRepository {

  public fun flow(): Flow<List<Book>>

  public suspend fun all(): List<Book>

  /** Active local books. Persistent implementations filter before loading chapters. */
  public fun localFlow(): Flow<List<Book>> = flow().map { books -> books.filter { it.id.isLocalBook() } }

  /** Local counterpart of [all], for scanning and cover lookup. */
  public suspend fun localBooks(): List<Book> = all().filter { it.id.isLocalBook() }

  /**
   * How many shelf books [all] cannot build because one of their chapters is
   * not stored yet - typically a WebDAV folder whose chapter list is still
   * being scanned. [all] silently skips those, so anything that has to be
   * complete (a backup) must check this first instead of trusting the count.
   */
  public suspend fun incompleteCount(): Int

  public fun flow(id: BookId): Flow<Book?>

  public suspend fun get(id: BookId): Book?

  public suspend fun updateBook(
    id: BookId,
    update: (BookContent) -> BookContent,
  )

  /** Commits restored content once and publishes its position only after success. */
  public suspend fun restoreBook(
    id: BookId,
    update: (BookContent) -> BookContent,
  )

  /**
   * The live playback position of [id], or null while none was published.
   *
   * Updated several times per second while playing without re-emitting [flow]
   * or [flow] of a single book: observers that only need the position (the
   * player screen, the shelf card of the running book) read this instead of
   * rebuilding a [Book] per update.
   */
  public fun positionFlow(id: BookId): Flow<PlaybackPosition?>

  /**
   * Stores the playback position of [id].
   *
   * Without [persist] the position is only published through [positionFlow]:
   * the stored content stays untouched, so no [Book] is rebuilt and no book
   * flow re-emits for an update that arrives several times per second. With
   * it the content (and the database) catch up as well.
   */
  public suspend fun updatePlaybackPosition(
    id: BookId,
    currentChapter: ChapterId,
    positionInChapter: Long,
    persist: Boolean,
  )

  /** Refreshes repository caches after remote ids were rewritten in Room. */
  public suspend fun invalidateCaches()
}

/** Whether a book belongs to the local scanner rather than a remote playback catalog. */
public fun BookId.isLocalBook(): Boolean = !value.startsWith("http://", ignoreCase = true) &&
  !value.startsWith("https://", ignoreCase = true) &&
  !value.startsWith("cloud://", ignoreCase = true) &&
  !value.startsWith("online://", ignoreCase = true)
