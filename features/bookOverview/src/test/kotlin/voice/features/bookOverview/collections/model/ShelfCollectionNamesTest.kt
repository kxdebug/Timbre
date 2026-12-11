package voice.features.bookOverview.collections.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShelfCollectionNamesTest {
  @Test
  fun `names allow surrounding spaces and at most sixty trimmed characters`() {
    assertEquals(60, SHELF_COLLECTION_NAME_MAX_LENGTH)
    assertTrue(isValidShelfCollectionName("  History  "))
    assertTrue(isValidShelfCollectionName("  ${"书".repeat(60)}  "))
    assertFalse(isValidShelfCollectionName("书".repeat(61)))
    assertFalse(isValidShelfCollectionName("   "))
    assertFalse(isValidShelfCollectionName(""))
  }

  @Test
  fun `names reject control characters and all line separators before trimming`() {
    val forbidden = listOf('\u0000', '\t', '\n', '\r', '\u007f', '\u0085', '\u2028', '\u2029')
    for (character in forbidden) {
      assertFalse(isValidShelfCollectionName("His${character}tory"))
      assertFalse(isValidShelfCollectionName("${character}History"))
      assertFalse(isValidShelfCollectionName("History$character"))
    }
  }
}
