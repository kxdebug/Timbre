package voice.core.online

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Canonical uri for an online chapter: `online://play?s=<source>&b=<bookId>&c=<chapterId>`.
 * The media pipeline hands these to [OnlineStreamingDataSource], which turns
 * them into the direct audio stream links the sources hand out.
 *
 * An online book itself is addressed by `online://book/<source>/<bookId>`,
 * which serves as its [voice.core.data.BookId] without ever touching Room.
 */
public object OnlineUri {

  public const val SCHEME: String = "online"
  public const val PLAY_HOST: String = "play"
  public const val BOOK_HOST: String = "book"

  /** Uri of the whole online book, usable as a [voice.core.data.BookId] value. */
  public fun buildBookUri(
    source: String,
    bookId: String,
  ): String {
    return "$SCHEME://$BOOK_HOST/${enc(source)}/${enc(bookId)}"
  }

  /** Returns null for uris that are not online book uris. */
  public fun parseBookUri(uri: String): OnlineBookRef? {
    val prefix = "$SCHEME://$BOOK_HOST/"
    if (!uri.startsWith(prefix)) return null
    val parts = uri.removePrefix(prefix).split('/')
    if (parts.size != 2) return null
    return OnlineBookRef(source = dec(parts[0]), bookId = dec(parts[1]))
  }

  public fun build(
    source: String,
    bookId: String,
    chapterId: String,
  ): String = playPrefix(source, bookId) + enc(chapterId)

  /**
   * The already encoded `s=` / `b=` part of a play uri. Building a book with
   * thousands of chapters used to encode the same source and book id twice per
   * chapter; the prefix is computed once and shared by all of them.
   */
  internal fun playPrefix(
    source: String,
    bookId: String,
  ): String = "$SCHEME://$PLAY_HOST?s=${enc(source)}&b=${enc(bookId)}&c="

  /** Returns null for uris that are not online play uris. */
  public fun parse(uri: String): OnlineChapterRef? {
    if (!uri.startsWith("$SCHEME://$PLAY_HOST?")) return null
    val params = uri.substringAfter('?')
      .split('&')
      .mapNotNull { part ->
        val idx = part.indexOf('=')
        if (idx <= 0) null else part.substring(0, idx) to dec(part.substring(idx + 1))
      }
      .toMap()
    val source = params["s"] ?: return null
    val bookId = params["b"] ?: return null
    val chapterId = params["c"] ?: return null
    return OnlineChapterRef(source, bookId, chapterId)
  }

  public fun isOnlineUri(uri: String): Boolean = uri.startsWith("$SCHEME://")

  /**
   * Chapter ids are usually plain digits and [URLEncoder] allocates a buffer
   * per call. Anything that only consists of characters the encoder leaves
   * untouched is returned as is, which keeps a shelf rebuild from encoding
   * thousands of ids that never needed it.
   */
  internal fun enc(value: String): String {
    if (isUrlSafe(value)) return value
    return URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")
  }

  private fun isUrlSafe(value: String): Boolean {
    if (value.isEmpty()) return true
    for (c in value) {
      val safe = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '-' || c == '_' || c == '.' || c == '*'
      if (!safe) return false
    }
    return true
  }

  private fun dec(value: String): String = URLDecoder.decode(value, Charsets.UTF_8.name())
}

/** Reference to one online chapter, independent of any uri encoding. */
public data class OnlineChapterRef(
  val source: String,
  val bookId: String,
  val chapterId: String,
)

/** Reference to one online book, independent of any uri encoding. */
public data class OnlineBookRef(
  val source: String,
  val bookId: String,
) {
  /** Same key [OnlineSourceService] uses for shelf entries. */
  public val key: String
    get() = "$source::$bookId"
}
