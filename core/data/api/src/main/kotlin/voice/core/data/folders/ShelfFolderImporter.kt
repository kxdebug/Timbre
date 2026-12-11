package voice.core.data.folders

import voice.core.data.BookId

/**
 * Places imported books in a named bookshelf folder without a feature dependency,
 * and drops the membership of books that leave the shelf.
 */
public interface ShelfFolderImporter {
  public suspend fun importBooks(
    folderName: String,
    bookIds: Collection<BookId>,
    registerSource: suspend () -> Unit = {},
  )

  /**
   * Forgets where the given books were filed. Books keep their id when they are
   * removed and added again, so without this the book would reappear in the
   * folder it used to be in.
   */
  public suspend fun forgetBooks(bookIds: Collection<BookId>)

  /**
   * Moves HTTP(S) memberships at [oldPrefix] or below its slash boundary to
   * [newPrefix], after trimming whitespace and trailing slashes from both roots.
   * An existing destination membership in a valid folder wins; otherwise it
   * inherits the old membership. Old keys are removed without changing folder
   * definitions, order, or unrelated memberships. Equal normalized roots are a
   * no-op; distinct roots that contain each other at a slash boundary are rejected.
   *
   * Called after the Room migration commits. Retries must be idempotent even
   * when no old Room rows remain, and persistence failures must propagate.
   */
  public suspend fun migrateRemoteUrls(
    oldPrefix: String,
    newPrefix: String,
  )
}
