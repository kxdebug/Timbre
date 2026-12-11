package voice.core.data.backup

/**
 * Where a book of a backup came from, and what still has to happen on this
 * device before its progress can be merged.
 *
 * A backup stores book ids only. The id scheme is the one stable piece of
 * provenance: `cloud://` ids belong to the cloud drive module, `online://` ids
 * to the online module and `http(s)://` ids to WebDAV. Each module answers for
 * the ids it owns through [BackupBookOriginResolver], so the backup module
 * never has to depend on them.
 */
public sealed interface BackupBookOrigin {

  /** A local file the scanner imported, or an id no module claimed. */
  public data object Local : BackupBookOrigin

  /** A WebDAV folder book. [serverName] is null once its server is gone. */
  public data class WebDav(
    public val serverName: String?,
    /** Server that owns the id here, null when no configured source covers it. */
    public val serverId: String? = null,
    /** The folder the book lives in, so the ui can open it directly. */
    public val folderUrl: String? = null,
  ) : BackupBookOrigin

  /** A cloud drive folder book. [providerName] is null when its module is not installed. */
  public data class Cloud(
    public val providerId: String,
    public val providerName: String?,
    public val accountName: String?,
    /** Account and folder of the book here, null when they are not configured. */
    public val accountId: String? = null,
    public val entryId: String? = null,
    public val entryName: String? = null,
  ) : BackupBookOrigin

  /** An online source book, identified by the source interface name. */
  public data class Online(public val source: String) : BackupBookOrigin
}

/** What keeps a book of a backup off this device's shelf. */
public enum class BackupBookBlocker {

  /** A local book whose files were not imported again. */
  LocalNotImported,

  /** The WebDAV folder was never opened here, so no book record exists. */
  WebDavBookNotOpened,

  /** The cloud drive account of the backup is not signed in on this device. */
  CloudAccountSignedOut,

  /** The account is signed in, but the backed up folder is not mapped. */
  CloudFolderNotMapped,

  /** The folder is mapped, but it was never opened, so no book record exists. */
  CloudBookNotOpened,

  /** The online source of the book is disabled, or its extension is gone. */
  OnlineSourceUnavailable,
}

/** What one resolver knows about one backed up book id. */
public data class BackupBookOriginState(
  public val origin: BackupBookOrigin,
  /** Null when the source is ready; the book record itself may still be missing. */
  public val blocker: BackupBookBlocker?,
)

/**
 * Answers for the book ids of one module.
 *
 * Implementations are contributed into the app graph as a set, the same way
 * [ShelfBackupContributor] is. They must stay read-only: no login, no network
 * and no store writes, because a restore analysis runs while the user is only
 * looking at the list.
 */
public interface BackupBookOriginResolver {

  /** Returns only the ids this resolver owns; ids of other modules stay absent. */
  public suspend fun resolve(bookIds: List<String>): Map<String, BackupBookOriginState>
}

/**
 * Answers whether the source behind a book id is still mounted on this device.
 *
 * A remote book record outlives the mapping that created it: removing a WebDAV
 * or cloud drive folder from the shelf only drops the shortcut, while the book
 * row stays active so its progress survives a later remount. A backup must not
 * carry such a book, because nothing on this device can reach it anymore.
 *
 * Implementations are contributed into the app graph as a set and must stay
 * read-only, like [BackupBookOriginResolver].
 */
public interface BackupBookMountFilter {

  /**
   * Returns only the ids this filter owns, mapped to whether their source is
   * still mounted. Ids of other modules stay absent and must be kept by the
   * caller.
   */
  public suspend fun mountState(bookIds: List<String>): Map<String, Boolean>
}

/**
 * Makes a remote book of a backup usable on this device again.
 *
 * A backup stores ids and progress only, so a WebDAV or cloud drive book that
 * was never opened here has no book record to merge into. Mapping its folder is
 * not enough either: the record is written when the folder is opened and one of
 * its audio files is selected. An implementation therefore maps the folder and
 * builds the record, which needs network access.
 *
 * Implementations are contributed into the app graph as a set. Unlike
 * [BackupBookOriginResolver] and [BackupBookMountFilter] they do write, so a
 * caller must only run them for books the user asked to restore.
 */
public interface BackupBookPreparer {

  /**
   * Maps the source of [bookId] and creates its book record.
   *
   * Returns true once the book can be restored on this device, false when this
   * preparer does not own the id or its source cannot be reached (no account, no
   * server, no audio in the folder, network failure).
   */
  public suspend fun prepare(
    bookId: String,
    name: String,
  ): Boolean
}
