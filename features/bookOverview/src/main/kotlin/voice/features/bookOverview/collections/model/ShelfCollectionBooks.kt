package voice.features.bookOverview.collections.model

import voice.core.data.BookId

internal fun ShelfCollectionsState.folderId(bookId: BookId): String? =
  bookFolders[bookId.value]?.takeIf { id -> collections.any { it.id == id } }

internal fun <Category, Book> ShelfCollectionsState.booksInFolder(
  books: Map<Category, Map<BookId, Book>>,
  folderId: String?,
): Map<Category, Map<BookId, Book>> {
  val folderIds = collections.mapTo(mutableSetOf()) { it.id }
  val targetFolderId = folderId?.takeIf { it in folderIds }
  val seen = mutableSetOf<BookId>()
  return buildMap {
    books.forEach { (category, entries) ->
      val filtered = entries.filterKeys { bookId ->
        bookFolders[bookId.value]?.takeIf { it in folderIds } == targetFolderId && seen.add(bookId)
      }
      if (filtered.isNotEmpty()) put(category, filtered)
    }
  }
}

internal fun <Book> ShelfCollectionsState.bookCounts(books: Iterable<Map<BookId, Book>>): Map<String, Int> {
  val folderIds = collections.mapTo(mutableSetOf()) { it.id }
  return uniqueShelfBooks(books).keys.mapNotNull { bookId ->
    bookFolders[bookId.value]?.takeIf { it in folderIds }
  }.groupingBy { it }.eachCount()
}

internal fun <Book> uniqueShelfBooks(books: Iterable<Map<BookId, Book>>): Map<BookId, Book> = buildMap {
  books.forEach { entries ->
    entries.forEach { (bookId, book) ->
      if (!containsKey(bookId)) put(bookId, book)
    }
  }
}

internal fun <Book> ShelfCollectionsState.booksToAdd(
  books: Iterable<Map<BookId, Book>>,
  folderId: String,
): Map<BookId, Book> {
  val uniqueBooks = uniqueShelfBooks(books)
  if (collections.none { it.id == folderId }) return uniqueBooks
  return uniqueBooks.filterKeys { bookFolders[it.value] != folderId }
}

/** Books filed in [folderId]; dangling memberships are filtered out like everywhere else. */
internal fun ShelfCollectionsState.bookIdsIn(folderId: String): Set<BookId> {
  if (collections.none { it.id == folderId }) return emptySet()
  return bookFolders.filterValues { it == folderId }.keys.mapTo(linkedSetOf(), ::BookId)
}

internal fun retainShelfBookSelection(
  selected: Set<BookId>,
  candidateIds: Collection<BookId>,
  candidatesLoaded: Boolean = true,
): Set<BookId> = if (candidatesLoaded) selected.intersect(candidateIds.toSet()) else selected

internal fun toggleShelfBookSelection(
  selected: Set<BookId>,
  shownIds: Collection<BookId>,
): Set<BookId> {
  val shown = shownIds.toSet()
  return if (selected.containsAll(shown)) selected - shown else selected + shown
}
