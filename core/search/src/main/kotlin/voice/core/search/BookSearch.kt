package voice.core.search

import dev.zacsweers.metro.Inject
import voice.core.data.Book
import voice.core.data.repo.BookRepository
import voice.core.logging.api.Logger

@Inject
class BookSearch(private val repo: BookRepository) {
  suspend fun search(query: String): List<Book> {
    val terms = extractTerms(query)
    if (terms.isEmpty()) return emptyList()
    Logger.d("search local books with terms=$terms")
    return repo.all().filter { matchesTerms(it, terms) }
  }

  companion object {
    private val NON_ALNUM_OR_SPACE = Regex("[^\\p{L}0-9\\s]")
    private val WHITESPACE = Regex("\\s+")

    internal fun extractTerms(query: String): List<String> = query.trim()
      .replace(NON_ALNUM_OR_SPACE, " ")
      .split(WHITESPACE)
      .filter { it.isNotEmpty() }

    /**
     * Matches [books] whose active metadata fields contain every query term,
     * supporting partial CJK substrings without FTS tokenizer limitations.
     * Callers passing synthesized shelf projections (such as shelved online books
     * built with `isActive = false`) may pass [includeInactive] = true.
     */
    fun filter(
      books: Iterable<Book>,
      query: String,
      includeInactive: Boolean = false,
    ): List<Book> {
      val terms = extractTerms(query)
      if (terms.isEmpty()) return emptyList()
      return books.filter { (includeInactive || it.content.isActive) && matchesTerms(it, terms) }
    }

    /** Returns true when every query term in [query] matches at least one non-null field. */
    fun matches(
      query: String,
      vararg fields: String?,
    ): Boolean {
      val terms = extractTerms(query)
      if (terms.isEmpty()) return false
      return matchesTerms(fields.filterNotNull(), terms)
    }

    private fun matchesTerms(
      book: Book,
      terms: List<String>,
    ): Boolean {
      val content = book.content
      val fields = listOfNotNull(
        content.name,
        content.author,
        content.genre,
        content.narrator,
        content.series,
        content.part,
      )
      return matchesTerms(fields, terms)
    }

    private fun matchesTerms(
      fields: List<String>,
      terms: List<String>,
    ): Boolean {
      return terms.all { term ->
        fields.any { field -> field.contains(term, ignoreCase = true) }
      }
    }
  }
}
