package voice.features.webdav

import voice.core.data.backup.ShelfBackupBook
import voice.core.webdav.WebDavAutoBackupSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AutoBackupBookSelectionTest {
  private val first = ShelfBackupBook(id = "book-1", name = "Book 1")
  private val second = ShelfBackupBook(id = "book-2", name = "Book 2")
  private val loadedBooks = listOf(first, second)

  @Test
  fun `all books draft initializes when asynchronous load completes`() {
    val settings = WebDavAutoBackupSettings(allBooks = true, bookIds = setOf("previous"))
    var selected = initialAutoBackupBookSelection(settings, emptyList())

    assertEquals(emptySet(), selected)
    selected = reconcileAutoBackupBookSelection(
      selected = selected,
      initiallyAllBooks = true,
      selectionEdited = false,
      loading = true,
      failed = false,
      books = emptyList(),
    )
    assertEquals(emptySet(), selected)

    selected = reconcileAutoBackupBookSelection(
      selected = selected,
      initiallyAllBooks = true,
      selectionEdited = false,
      loading = false,
      failed = false,
      books = loadedBooks,
    )
    assertEquals(setOf(first.id, second.id), selected)
  }

  @Test
  fun `failed load keeps selection pending and retry fills only after success`() {
    val settings = WebDavAutoBackupSettings(allBooks = true)
    val selected = initialAutoBackupBookSelection(settings, emptyList())
    val failed = reconcileAutoBackupBookSelection(
      selected = selected,
      initiallyAllBooks = true,
      selectionEdited = false,
      loading = false,
      failed = true,
      books = emptyList(),
    )
    assertEquals(emptySet(), failed)

    val retryLoading = reconcileAutoBackupBookSelection(
      selected = failed,
      initiallyAllBooks = true,
      selectionEdited = false,
      loading = true,
      failed = false,
      books = emptyList(),
    )
    assertEquals(emptySet(), retryLoading)

    val recovered = reconcileAutoBackupBookSelection(
      selected = retryLoading,
      initiallyAllBooks = true,
      selectionEdited = false,
      loading = false,
      failed = false,
      books = loadedBooks,
    )
    assertEquals(setOf(first.id, second.id), recovered)
  }

  @Test
  fun `explicit selection survives subsequent loads and retries`() {
    val edited = setOf(first.id)
    val refreshed = reconcileAutoBackupBookSelection(
      selected = edited,
      initiallyAllBooks = true,
      selectionEdited = true,
      loading = false,
      failed = false,
      books = loadedBooks,
    )
    assertEquals(edited, refreshed)

    val retried = reconcileAutoBackupBookSelection(
      selected = refreshed,
      initiallyAllBooks = true,
      selectionEdited = true,
      loading = false,
      failed = false,
      books = listOf(second),
    )
    assertEquals(edited, retried)
  }

  @Test
  fun `specific scope retains stored ids and all-books save preserves them while list unavailable`() {
    val settings = WebDavAutoBackupSettings(allBooks = false, bookIds = setOf("previous"))
    val selected = initialAutoBackupBookSelection(settings, emptyList())
    assertEquals(settings.bookIds, selected)
    assertEquals(
      settings.bookIds,
      autoBackupBookSelectionForSave(
        allBooks = true,
        selected = emptySet(),
        books = emptyList(),
        originalBookIds = settings.bookIds,
        loading = true,
        failed = false,
      ),
    )
    assertEquals(
      settings.bookIds,
      autoBackupBookSelectionForSave(
        allBooks = true,
        selected = emptySet(),
        books = emptyList(),
        originalBookIds = settings.bookIds,
        loading = false,
        failed = true,
      ),
    )
  }

  @Test
  fun `save availability rejects an empty book scope regardless of loading state`() {
    assertTrue(canSaveAutoBackupBookSelection(allBooks = true, loading = true, failed = false, selectedCount = 0))
    assertTrue(canSaveAutoBackupBookSelection(allBooks = true, loading = false, failed = true, selectedCount = 0))
    assertFalse(canSaveAutoBackupBookSelection(allBooks = false, loading = true, failed = false, selectedCount = 0))
    assertFalse(canSaveAutoBackupBookSelection(allBooks = false, loading = false, failed = true, selectedCount = 0))
    assertFalse(canSaveAutoBackupBookSelection(allBooks = false, loading = false, failed = false, selectedCount = 0))
    assertTrue(canSaveAutoBackupBookSelection(allBooks = false, loading = false, failed = false, selectedCount = 1))
  }
}
