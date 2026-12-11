package voice.features.bookOverview.collections.model

import voice.core.data.BookId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ShelfCollectionBooksTest {
  private val first = BookId("first")
  private val second = BookId("second")
  private val third = BookId("third")
  private val orphan = BookId("orphan")
  private val unassigned = BookId("unassigned")
  private val state = ShelfCollectionsState(
    collections = listOf(ShelfCollection("a", "A"), ShelfCollection("b", "B"), ShelfCollection("empty", "Empty")),
    bookFolders = mapOf(first.value to "a", second.value to "b", third.value to "a", orphan.value to "deleted"),
  )

  @Test
  fun `folder id resolves only existing folders`() {
    assertEquals("a", state.folderId(first))
    assertEquals("b", state.folderId(second))
    assertNull(state.folderId(orphan))
    assertNull(state.folderId(unassigned))
  }

  @Test
  fun `folder projection deduplicates across categories and preserves first occurrence order`() {
    val fourth = BookId("fourth")
    val withFourth = state.copy(bookFolders = state.bookFolders + (fourth.value to "a"))
    val books = linkedMapOf(
      "empty" to emptyMap(),
      "recent" to linkedMapOf(second to "B", third to "C", first to "A"),
      "started" to linkedMapOf(first to "duplicate A", orphan to "Orphan"),
      "later" to linkedMapOf(third to "duplicate C", fourth to "D"),
    )

    val actual = withFourth.booksInFolder(books, "a")

    assertEquals(listOf("recent", "later"), actual.keys.toList())
    assertEquals(listOf(third, first), actual.getValue("recent").keys.toList())
    assertEquals(listOf("C", "A"), actual.getValue("recent").values.toList())
    assertEquals(mapOf(fourth to "D"), actual.getValue("later"))
  }

  @Test
  fun `main shelf includes only unfiled books and dangling memberships without duplicates`() {
    val books = linkedMapOf(
      "assigned" to linkedMapOf(first to "A", second to "B"),
      "recent" to linkedMapOf(orphan to "Orphan", unassigned to "Main"),
      "duplicates" to linkedMapOf(orphan to "duplicate orphan"),
    )
    val expected = mapOf("recent" to linkedMapOf(orphan to "Orphan", unassigned to "Main"))

    assertEquals(expected, state.booksInFolder(books, null))
    assertEquals(expected, state.booksInFolder(books, "deleted"))
  }

  @Test
  fun `book counts deduplicate all categories and ignore missing books and dangling memberships`() {
    val books = listOf(
      linkedMapOf(first to "A", second to "B", orphan to "Orphan"),
      linkedMapOf(first to "duplicate A", third to "C", unassigned to "Main"),
    )
    val withMissingBook = state.copy(bookFolders = state.bookFolders + ("missing" to "b"))

    val counts = withMissingBook.bookCounts(books)

    assertEquals(mapOf("a" to 2, "b" to 1), counts)
    assertEquals(listOf("a", "b"), counts.keys.toList())
  }

  @Test
  fun `books to add exclude destination members but retain other folders and dangling memberships`() {
    val books = listOf(
      linkedMapOf(first to "A", second to "B", orphan to "Orphan"),
      linkedMapOf(second to "duplicate B", unassigned to "Main", third to "C"),
    )

    val candidates = state.booksToAdd(books, "a")

    assertEquals(listOf(second, orphan, unassigned), candidates.keys.toList())
    assertEquals(listOf("B", "Orphan", "Main"), candidates.values.toList())
    assertEquals(uniqueShelfBooks(books), state.booksToAdd(books, "deleted"))
  }

  @Test
  fun `main shelf and folder books partition the library without overlap`() {
    val books = mapOf(
      "all" to linkedMapOf(first to "A", second to "B", third to "C", orphan to "Orphan", unassigned to "Main"),
      "duplicates" to mapOf(first to "duplicate A"),
    )
    val main = uniqueShelfBooks(state.booksInFolder(books, null).values).keys
    val filed = state.collections.flatMap { folder ->
      uniqueShelfBooks(state.booksInFolder(books, folder.id).values).keys
    }.toSet()

    assertEquals(emptySet(), main.intersect(filed))
    assertEquals(uniqueShelfBooks(books.values).keys, main + filed)
    assertEquals(setOf(orphan, unassigned), main)
  }

  @Test
  fun `every book displayed on the main shelf is a candidate for every existing folder`() {
    val books = mapOf("all" to mapOf(first to "A", second to "B", orphan to "Orphan", unassigned to "Main"))
    val main = uniqueShelfBooks(state.booksInFolder(books, null).values).keys

    state.collections.forEach { folder ->
      assertEquals(main, main.intersect(state.booksToAdd(books.values, folder.id).keys))
    }
  }

  @Test
  fun `one book already in the destination is absent from both the main shelf and add candidates`() {
    val books = mapOf("all" to mapOf(first to "A"))

    assertEquals(emptyMap(), state.booksInFolder(books, null))
    assertEquals(books, state.booksInFolder(books, "a"))
    assertEquals(emptyMap(), state.booksToAdd(books.values, "a"))
  }

  @Test
  fun `unique shelf books keep the first value including null and preserve order`() {
    val books = listOf(
      linkedMapOf(first to null, second to "B"),
      linkedMapOf(first to "duplicate A", third to "C", second to "duplicate B"),
    )

    val unique = uniqueShelfBooks(books)

    assertEquals(listOf(first, second, third), unique.keys.toList())
    assertEquals(listOf(null, "B", "C"), unique.values.toList())
  }

  @Test
  fun `retaining selection drops books that disappear or stop being candidates`() {
    val selected = linkedSetOf(orphan, first, second, third)

    val retained = retainShelfBookSelection(selected, listOf(second, first, first))

    assertEquals(listOf(first, second), retained.toList())
    assertEquals(emptySet(), retainShelfBookSelection(selected, emptyList()))
    assertEquals(linkedSetOf(orphan, first, second, third), selected)
  }

  @Test
  fun `restored selection is retained until candidates finish loading`() {
    val selected = linkedSetOf(first, second)

    val restored = retainShelfBookSelection(selected, emptyList(), candidatesLoaded = false)

    assertEquals(selected, restored)
    assertEquals(linkedSetOf(second), retainShelfBookSelection(restored, listOf(second), candidatesLoaded = true))
  }

  @Test
  fun `toggle selects all shown books then clears them while preserving hidden selection`() {
    val selected = linkedSetOf(orphan, first)
    val shown = listOf(first, second, first)

    val allShownSelected = toggleShelfBookSelection(selected, shown)

    assertEquals(listOf(orphan, first, second), allShownSelected.toList())
    assertEquals(setOf(orphan), toggleShelfBookSelection(allShownSelected, shown))
    assertEquals(selected, toggleShelfBookSelection(selected, emptyList()))
    assertEquals(linkedSetOf(orphan, first), selected)
  }

  @Test
  fun `all book projections handle empty input`() {
    val empty = emptyList<Map<BookId, String>>()

    assertEquals(emptyMap(), state.booksInFolder(emptyMap<String, Map<BookId, String>>(), "a"))
    assertEquals(emptyMap(), state.bookCounts(empty))
    assertEquals(emptyMap(), state.booksToAdd(empty, "a"))
    assertEquals(emptyMap(), uniqueShelfBooks(empty))
  }
}
