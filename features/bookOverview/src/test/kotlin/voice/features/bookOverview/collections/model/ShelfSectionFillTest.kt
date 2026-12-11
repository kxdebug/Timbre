package voice.features.bookOverview.collections.model

import voice.core.data.BookId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class ShelfSectionFillTest {
  private val first = BookId("first")
  private val second = BookId("second")
  private val third = BookId("third")
  private val fourth = BookId("fourth")

  @Test
  fun `underfilled section borrows from the donor in the donor order`() {
    val books = linkedMapOf(
      "current" to linkedMapOf(first to "A"),
      "notStarted" to linkedMapOf(second to "B", third to "C", fourth to "D"),
    )

    val actual = books.filledSection(target = "current", donors = listOf("notStarted"), minimumSize = 3)

    assertEquals(listOf(first, second, third), actual.getValue("current").keys.toList())
    assertEquals(listOf(fourth), actual.getValue("notStarted").keys.toList())
  }

  @Test
  fun `promotion stops at the minimum and keeps the rest where they were`() {
    val books = linkedMapOf(
      "notStarted" to linkedMapOf(first to "A", second to "B", third to "C"),
    )

    val actual = books.filledSection(target = "current", donors = listOf("notStarted"), minimumSize = 2)

    assertEquals(listOf(first, second), actual.getValue("current").keys.toList())
    assertEquals(listOf(third), actual.getValue("notStarted").keys.toList())
  }

  @Test
  fun `a donor drained by the promotion disappears from the shelf`() {
    val books = linkedMapOf(
      "current" to linkedMapOf(first to "A"),
      "notStarted" to linkedMapOf(second to "B", third to "C"),
    )

    val actual = books.filledSection(target = "current", donors = listOf("notStarted"), minimumSize = 4)

    assertEquals(listOf(first, second, third), actual.getValue("current").keys.toList())
    assertFalse(actual.containsKey("notStarted"))
  }

  @Test
  fun `an absent section is created from the donor`() {
    val books = linkedMapOf(
      "notStarted" to linkedMapOf(first to "A", second to "B"),
      "finished" to linkedMapOf(third to "C"),
    )

    val actual = books.filledSection(target = "current", donors = listOf("notStarted"), minimumSize = 2)

    assertEquals(listOf(first, second), actual.getValue("current").keys.toList())
    assertFalse(actual.containsKey("notStarted"))
    assertEquals(linkedMapOf(third to "C"), actual.getValue("finished"))
  }

  @Test
  fun `a filled section is left untouched`() {
    val books = linkedMapOf(
      "current" to linkedMapOf(first to "A", second to "B"),
      "notStarted" to linkedMapOf(third to "C"),
    )

    assertEquals(books, books.filledSection(target = "current", donors = listOf("notStarted"), minimumSize = 2))
  }

  @Test
  fun `only the listed donors are borrowed from`() {
    val books = linkedMapOf(
      "finished" to linkedMapOf(first to "A", second to "B"),
    )

    val actual = books.filledSection(target = "current", donors = listOf("notStarted"), minimumSize = 3)

    assertEquals(books, actual)
  }

  @Test
  fun `a non positive minimum changes nothing`() {
    val books = linkedMapOf(
      "current" to linkedMapOf(first to "A"),
      "notStarted" to linkedMapOf(second to "B"),
    )

    assertEquals(books, books.filledSection(target = "current", donors = listOf("notStarted"), minimumSize = 0))
  }
}
