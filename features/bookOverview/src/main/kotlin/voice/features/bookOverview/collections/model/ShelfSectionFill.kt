package voice.features.bookOverview.collections.model

import voice.core.data.BookId

/**
 * Fills [target] up to [minimumSize] with books taken from [donors] in the
 * order they already have. Promoted books leave their donor section, so every
 * book still appears exactly once and the remaining sections keep their own
 * order.
 *
 * The main shelf projects only unfiled books, so this is what keeps the
 * "currently playing" section from starting a screen with one or two tiles:
 * unstarted books are promoted into it until the region is filled.
 *
 * An absent [target] section is appended; callers that order sections
 * themselves (the shelf sorts by category) get it in the right place.
 */
internal fun <Category, Book> Map<Category, Map<BookId, Book>>.filledSection(
  target: Category,
  donors: List<Category>,
  minimumSize: Int,
): Map<Category, Map<BookId, Book>> {
  if (minimumSize <= 0) return this
  val section = getOrElse(target) { emptyMap() }
  var missing = minimumSize - section.size
  if (missing <= 0) return this

  val promoted = LinkedHashMap<BookId, Book>(section)
  val result = LinkedHashMap(this)
  donors.forEach { donor ->
    if (missing <= 0) return@forEach
    val pool = result[donor]?.takeIf { it.isNotEmpty() } ?: return@forEach
    val taken = pool.keys.filterNot { it in promoted }.take(missing)
    if (taken.isEmpty()) return@forEach
    promoted.putAll(taken.associateWith { pool.getValue(it) })
    val remaining = pool.filterKeys { it !in taken }
    if (remaining.isEmpty()) result.remove(donor) else result[donor] = remaining
    missing -= taken.size
  }
  if (promoted.isNotEmpty() || containsKey(target)) result[target] = promoted
  return result
}
