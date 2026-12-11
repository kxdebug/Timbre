package voice.core.ui

import voice.core.data.BookId
import voice.core.data.isRemoteSource

/**
 * Cover shown while a book has no artwork of its own.
 *
 * Streamed books - cloud drive folders, online sources and WebDAV - never
 * carry a cover file, so they get a placeholder that says "this is streamed"
 * instead of the local album art. Local books keep the album art.
 */
public fun coverPlaceholder(bookId: BookId): Int {
  return if (bookId.isRemoteSource()) R.drawable.online_cover else R.drawable.album_art
}
