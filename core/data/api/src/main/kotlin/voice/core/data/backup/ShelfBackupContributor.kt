package voice.core.data.backup

import kotlinx.serialization.json.JsonElement

/**
 * A part of the shelf that does not live in the Room book table and therefore
 * has to be saved and restored by whoever writes a backup.
 *
 * Books added from an online source are the reason this exists: they are kept
 * in their own DataStore, so a backup that only walks [voice.core.data.repo.BookRepository]
 * would silently drop them.
 */
public interface ShelfBackupContributor {

  /** Stable key of this section inside the backup file. */
  public val id: String

  /** Whether the section belongs to the books or to the app settings of a backup. */
  public val kind: ShelfBackupKind
    get() = ShelfBackupKind.Books

  /** Current contents limited to [selection], plus how many items they hold. */
  public suspend fun save(selection: BackupBookSelection = BackupBookSelection.All): ShelfBackupContribution

  /** Save with all book ids currently present in this backup scope. */
  public suspend fun save(
    selection: BackupBookSelection,
    bookIds: Set<String>,
  ): ShelfBackupContribution = save(selection)

  /**
   * Saves the same selection again with the optional bulk data dropped.
   *
   * A backup that exceeds the file size limit cannot be written at all, which
   * leaves an automatic backup permanently failing with no way for the user to
   * shrink it. Contributors that embed images return a smaller payload here so
   * the backup still lands, minus the decoration.
   */
  public suspend fun saveWithoutBulkData(
    selection: BackupBookSelection,
    bookIds: Set<String>,
  ): ShelfBackupContribution = save(selection, bookIds)

  /** Merges the part of [payload] that [selection] keeps back in and reports what happened. */
  public suspend fun restore(
    payload: JsonElement,
    selection: BackupBookSelection = BackupBookSelection.All,
  ): ShelfBackupRestore

  /** Restore after books have been resolved, with ids mapped to this device's ids. */
  public suspend fun restore(
    payload: JsonElement,
    selection: BackupBookSelection,
    bookIdMapping: Map<String, String>,
  ): ShelfBackupRestore = restore(payload, selection)

  /**
   * Restore with the user's answers to [restoreConflicts]: [folderMerges] maps
   * a [ShelfBackupFolderConflict.backupFolderId] to the
   * [ShelfBackupFolderConflict.localFolderId] its books go into instead of
   * recreating the folder.
   */
  public suspend fun restore(
    payload: JsonElement,
    selection: BackupBookSelection,
    bookIdMapping: Map<String, String>,
    folderMerges: Map<String, String>,
  ): ShelfBackupRestore = restore(payload, selection, bookIdMapping)

  /**
   * Folders a restore would bring back next to one this device already has,
   * without writing anything. Empty for sections that hold no folders.
   */
  public suspend fun restoreConflicts(
    payload: JsonElement,
    selection: BackupBookSelection,
    bookIdMapping: Map<String, String>,
  ): List<ShelfBackupFolderConflict> = emptyList()

  /** Sections that require restored book mappings are applied after other book contributors. */
  public val restoreAfterBooks: Boolean
    get() = false

  /** Whether a books-only backup may be non-empty without restoring a book record. */
  public val preservesEmptyBookScope: Boolean
    get() = false

  /** Whether [payload] contains restorable content even when it contains no selectable books. */
  public fun hasRestorableContent(payload: JsonElement): Boolean = booksIn(payload).isNotEmpty()

  /** The books of this section on this device, so the user can pick which ones to back up. */
  public suspend fun books(): List<ShelfBackupBook> = emptyList()

  /** The books [payload] holds, so the user can pick which ones to restore. */
  public fun booksIn(payload: JsonElement): List<ShelfBackupBook> = emptyList()
}

public enum class ShelfBackupKind {
  /** Books and what belongs to them (positions, bookmarks). */
  Books,

  /** App settings, restored independently of the books. */
  Settings,
}

/**
 * One book a backup can hold. [id] is the book id as the backup stores it: the
 * [voice.core.data.BookId] value, or the online book uri for online books.
 *
 * [chapterLabel] and [chapterCount] describe the progress the backup recorded.
 * They are what a user needs to find the book by hand when a restore cannot
 * merge it, so a section that knows them should fill them in.
 */
public data class ShelfBackupBook(
  val id: String,
  val name: String,
  val author: String? = null,
  /** The chapter the backup parks the book on, as the user sees it. Null when unknown. */
  val chapterLabel: String? = null,
  /** How many chapters the book had when it was backed up. Null when unknown. */
  val chapterCount: Int? = null,
)

/** Which books a backup or restore covers. */
public sealed interface BackupBookSelection {

  public fun includes(bookId: String): Boolean

  /** Every book, including books added after the selection was made. */
  public data object All : BackupBookSelection {
    override fun includes(bookId: String): Boolean = true
  }

  /** Only the books whose ids are in [ids]. */
  public data class Only(val ids: Set<String>) : BackupBookSelection {
    override fun includes(bookId: String): Boolean = bookId in ids
  }
}

/**
 * A folder in a backup that this device no longer knows by id or name, while
 * its books already sit together in one local folder: the folder was deleted
 * and recreated after the backup was written. Restoring it as a new folder
 * would leave a twin behind, so the user decides whether its books go into
 * [localFolderId] instead.
 */
public data class ShelfBackupFolderConflict(
  public val backupFolderId: String,
  public val backupFolderName: String,
  public val localFolderId: String,
  public val localFolderName: String,
  /** How many of the backup folder's books already live in the local folder. */
  public val sharedBooks: Int,
  /** How many of the backup folder's books resolve to a book on this device. */
  public val totalBooks: Int,
)

/** What [ShelfBackupContributor.save] wrote. */
public data class ShelfBackupContribution(
  /** Items written, for the "backed up N books" message. */
  val count: Int,
  val payload: JsonElement,
  /**
   * Whether [count] counts books. Sections that are not books (bookmarks)
   * still have to be written, but must not inflate the book count the user
   * sees.
   */
  val countsAsBook: Boolean = false,
)

/**
 * One book a section put back on the shelf, described the way the user sees it.
 *
 * A section that keeps its books outside the book table (an online source, for
 * example) restores them without ever touching [voice.core.data.repo.BookRepository],
 * so the restore result can only name them when the section says so here.
 */
public data class ShelfBackupRestoredBook(
  /** The id the backup used, which stays unique even if two entries map to one book. */
  val backupId: String,
  /** The id the book has on this device now. */
  val bookId: String,
  val name: String,
  /** The chapter the restored position points at, as the user sees it. Null when unknown. */
  val chapterLabel: String? = null,
)

/** What [ShelfBackupContributor.restore] merged. */
public data class ShelfBackupRestore(
  val restored: Int,
  /** Items the payload held, restored or not. */
  val total: Int,
  /** Whether [restored] and [total] count books, see [ShelfBackupContribution.countsAsBook]. */
  val countsAsBook: Boolean = false,
  /** Values that could not be restored. Unknown keys are left alone. */
  val warnings: List<String> = emptyList(),
  /** Backup-side book ids successfully restored by this contributor, mapped to local ids. */
  val restoredBookIdMapping: Map<String, String> = emptyMap(),
  /**
   * The books this section put back, so the restore result can list them next
   * to the ones the book table holds. Empty for sections that restore no books.
   */
  val restoredBooks: List<ShelfBackupRestoredBook> = emptyList(),
)
