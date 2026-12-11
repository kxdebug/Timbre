package voice.core.webdav

import voice.core.data.backup.BackupBookBlocker
import voice.core.data.backup.BackupBookOrigin

/**
 * What a restore of one backup would do to each book, computed without
 * writing anything.
 *
 * The matching is the same one [WebDavBackupService.restore] uses, so a book
 * reported as [WebDavRestoreBookState.Ready] here is a book the restore will
 * merge. Everything else is attributed to the module that owns the id, which
 * is the only place that can tell what is still missing on this device.
 */
public data class WebDavRestoreAnalysis(
  public val books: Map<String, WebDavRestoreBookState>,
  /**
   * Books whose folder the restore mounts and rebuilds on its own.
   *
   * A blocked WebDAV or cloud book is prepared as long as its account or server
   * is reachable; a record that outlived its mapping is prepared as well, or the
   * restore would merge its progress and leave the shelf without the folder.
   */
  public val autoMountIds: Set<String> = emptySet(),
) {

  /** Books whose progress, settings and bookmarks would be merged. */
  public val readyCount: Int
    get() = books.values.count { it is WebDavRestoreBookState.Ready }

  /** Online books that would be written back to the shelf. */
  public val onlineCount: Int
    get() = books.values.count { it is WebDavRestoreBookState.Online }

  /** Books this device cannot merge yet. */
  public val blockedCount: Int
    get() = books.values.count { it is WebDavRestoreBookState.Blocked }

  /** Folders the restore mounts without asking, see [autoMountIds]. */
  public val autoMountCount: Int
    get() = autoMountIds.size

  public fun stateOf(bookId: String): WebDavRestoreBookState? = books[bookId]
}

/** The outcome a restore would have for one book of the backup. */
public sealed interface WebDavRestoreBookState {

  /** The book is on this device: its progress, settings and bookmarks are merged. */
  public data object Ready : WebDavRestoreBookState

  /** An online book: its contributor writes it back to the shelf instead of merging into Room. */
  public data class Online(
    public val source: String,
    /** False when the source is disabled: the book returns but cannot be played. */
    public val sourceAvailable: Boolean,
  ) : WebDavRestoreBookState

  /** The book is not on this device and its source still needs a step. */
  public data class Blocked(
    public val origin: BackupBookOrigin,
    public val blocker: BackupBookBlocker,
  ) : WebDavRestoreBookState
}
