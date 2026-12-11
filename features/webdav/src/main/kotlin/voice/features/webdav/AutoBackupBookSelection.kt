package voice.features.webdav

import voice.core.data.backup.ShelfBackupBook
import voice.core.webdav.WebDavAutoBackupSettings

/**
 * Returns the draft's initial IDs without depending on a later books load.
 *
 * An all-books scope derives its temporary selection from the loaded shelf.
 * Saving the all-books mode must nevertheless retain stored IDs as a fallback,
 * so switching to a specific scope later is not destructive.
 */
internal fun initialAutoBackupBookSelection(
  settings: WebDavAutoBackupSettings,
  books: List<ShelfBackupBook>,
): Set<String> = if (settings.allBooks) books.map(ShelfBackupBook::id).toSet() else settings.bookIds

/**
 * Completes an untouched all-books draft once the local shelf has loaded.
 * User-edited drafts are deliberately left alone across retries and list
 * refreshes.
 */
internal fun reconcileAutoBackupBookSelection(
  selected: Set<String>,
  initiallyAllBooks: Boolean,
  selectionEdited: Boolean,
  loading: Boolean,
  failed: Boolean,
  books: List<ShelfBackupBook>,
): Set<String> = if (initiallyAllBooks && !selectionEdited && !loading && !failed) {
  books.map(ShelfBackupBook::id).toSet()
} else {
  selected
}

internal fun canSaveAutoBackupBookSelection(
  allBooks: Boolean,
  loading: Boolean,
  failed: Boolean,
  selectedCount: Int,
): Boolean = allBooks || (!loading && !failed && selectedCount > 0)

/**
 * Keeps a saved scope lossless while the shelf list is unavailable.
 * Intersecting against an empty loading/error list would otherwise erase
 * stored IDs, even though the actual all-books scope does not need the list.
 */
internal fun autoBackupBookSelectionForSave(
  allBooks: Boolean,
  selected: Set<String>,
  books: List<ShelfBackupBook>,
  originalBookIds: Set<String>,
  loading: Boolean,
  failed: Boolean,
): Set<String> = when {
  allBooks -> originalBookIds
  loading || failed -> selected
  else -> selected.intersect(books.map(ShelfBackupBook::id).toSet())
}
