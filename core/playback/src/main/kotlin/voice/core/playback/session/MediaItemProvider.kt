package voice.core.playback.session

import android.app.Application
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import voice.core.data.Book
import voice.core.data.BookComparator
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.repo.BookContentRepo
import voice.core.data.repo.BookRepository
import voice.core.data.repo.ChapterRepo
import voice.core.data.store.CurrentBookStore
import voice.core.data.toUri
import java.io.File
import voice.core.strings.R as StringsR

@Inject
class MediaItemProvider(
  private val bookRepository: BookRepository,
  private val application: Application,
  private val chapterRepo: ChapterRepo,
  private val contentRepo: BookContentRepo,
  private val imageFileProvider: ImageFileProvider,
  @CurrentBookStore
  private val currentBookStoreId: DataStore<BookId?>,
) {

  fun root(): MediaItem = MediaItem(
    title = application.getString(StringsR.string.media_session_library_root),
    browsable = true,
    isPlayable = false,
    mediaId = MediaId.Root,
    mediaType = MediaType.AudioBookRoot,
  )

  private fun recentMediaItem(): MediaItem = MediaItem(
    title = application.getString(StringsR.string.media_session_library_recent),
    browsable = true,
    isPlayable = false,
    mediaId = MediaId.Recent,
    mediaType = MediaType.AudioBook,
  )

  /**
   * Recent root when a current book is known. Suspends so callers on a media
   * session callback never block a thread with runBlocking.
   */
  suspend fun recent(): MediaItem? {
    return recentMediaItem().takeIf { currentBookStoreId.data.first() != null }
  }

  suspend fun item(id: String): MediaItem? {
    val mediaId = id.toMediaIdOrNull() ?: return null
    return when (mediaId) {
      MediaId.Root -> root()
      is MediaId.Book -> {
        bookRepository.get(mediaId.id)?.let(::mediaItem)
      }
      is MediaId.Chapter -> {
        val content = contentRepo.get(mediaId.bookId) ?: return null
        chapterRepo.get(mediaId.chapterId)?.let {
          mediaItem(it, content)
        }
      }
      is MediaId.ChapterMark -> {
        val content = contentRepo.get(mediaId.bookId) ?: return null
        val chapter = chapterRepo.get(mediaId.chapterId) ?: return null
        val mark = chapter.chapterMarks.getOrNull(mediaId.markIndex) ?: return null
        mediaItem(
          playbackItem = PlaybackItem(
            index = 0,
            bookId = mediaId.bookId,
            chapter = chapter,
            markIndex = mediaId.markIndex,
            mark = mark,
          ),
          content = content,
        )
      }
      MediaId.Recent -> recent()
    }
  }

  fun mediaItemsWithStartPosition(book: Book): MediaItemsWithStartPosition {
    return mediaItemsWithStartPosition(book.content)
  }

  /**
   * Builds the start point of a whole book. It only needs the content: the
   * player resolves the chapters when it sets the items. Assembling the whole
   * book here would delay the start of a big book.
   */
  fun mediaItemsWithStartPosition(content: BookContent): MediaItemsWithStartPosition {
    return MediaItemsWithStartPosition(
      listOf(mediaItem(content)),
      C.INDEX_UNSET,
      C.TIME_UNSET,
    )
  }

  suspend fun mediaItemsWithStartPosition(id: String): MediaItemsWithStartPosition? {
    return when (val mediaId = id.toMediaIdOrNull()) {
      is MediaId.Book -> {
        val content = contentRepo.get(mediaId.id) ?: return null
        mediaItemsWithStartPosition(content)
      }
      is MediaId.Chapter, is MediaId.ChapterMark, MediaId.Root, MediaId.Recent, null -> null
    }
  }

  suspend fun chapters(bookId: BookId): List<MediaItem>? {
    val book = bookRepository.get(bookId) ?: return null
    return playbackItems(book)
  }

  internal fun playbackItems(book: Book): List<MediaItem> {
    return book.playbackItems().map { playbackItem ->
      mediaItem(playbackItem, book.content)
    }
  }

  /**
   * Appends every chapter of [book] the player is still missing, in batches.
   *
   * Appending a whole long book in one call holds the main thread for a quarter
   * of a second: Media3 rebuilds its timeline and notifies every listener, so
   * the transition into the playback screen visibly freezes. A small batch per
   * turn lets the next frame render in between.
   *
   * Each batch starts from the current item count, read and written without a
   * suspension point, so a second caller appends the following range instead of
   * appending over the same one.
   */
  internal suspend fun appendPlaylistTail(
    player: Player,
    book: Book,
  ) {
    val total = book.chapters.sumOf { it.chapterMarks.size }
    while (player.mediaItemCount < total) {
      val from = player.mediaItemCount
      val until = (from + PLAYLIST_APPEND_CHUNK).coerceAtMost(total)
      val batch = book.playbackItems(fromItemIndex = from, untilItemIndex = until)
        .map { playbackItem -> mediaItem(playbackItem, book.content) }
      if (batch.isEmpty()) return
      player.addMediaItems(from, batch)
      // Wait for the next vsync instead of yielding: a yield only moves the
      // coroutine to the back of the message queue, so every batch would still
      // run inside one frame and the transition would freeze anyway.
      delay(PLAYLIST_APPEND_FRAME_MS)
    }
  }

  /**
   * The playback items of [book] starting at the global item index
   * [fromItemIndex]. Appending a partially imported book only needs its new
   * tail; building every item again would multiply with the chapter count.
   */
  internal fun playbackItems(
    book: Book,
    fromItemIndex: Int,
  ): List<MediaItem> {
    return book.playbackItems(fromItemIndex).map { playbackItem ->
      mediaItem(playbackItem, book.content)
    }
  }

  /**
   * A leading playlist prefix through [resumeItemIndex] plus a small ahead
   * buffer. Indexes match the final full playlist (item 0 is always chapter 0),
   * so seeks and [BookPlaylistSynchronizer] appends stay correct while the tail
   * is still being built. Prefer this over a mid-book window: replacing a
   * non-prefix timeline mid-playback is what made long-book resume feel broken.
   */
  internal fun playbackItemsPrefix(
    book: Book,
    resumeItemIndex: Int,
    ahead: Int = PLAYLIST_PREFIX_AHEAD,
  ): PlaybackPrefix {
    val total = book.chapters.sumOf { it.chapterMarks.size }
    if (total == 0) {
      return PlaybackPrefix(
        items = emptyList(),
        resumeIndex = 0,
        totalItemCount = 0,
      )
    }
    val resume = resumeItemIndex.coerceIn(0, total - 1)
    val until = (resume + 1 + ahead).coerceAtMost(total)
    if (until >= total) {
      val items = playbackItems(book)
      return PlaybackPrefix(
        items = items,
        resumeIndex = resume,
        totalItemCount = total,
      )
    }
    val items = book.playbackItems(fromItemIndex = 0, untilItemIndex = until)
      .map { mediaItem(it, book.content) }
    return PlaybackPrefix(
      items = items,
      resumeIndex = resume,
      totalItemCount = total,
    )
  }

  internal data class PlaybackPrefix(
    val items: List<MediaItem>,
    /** Global playlist index of the resume chapter (same as final full list). */
    val resumeIndex: Int,
    val totalItemCount: Int,
  ) {
    val isPartial: Boolean
      get() = items.size < totalItemCount
  }

  private companion object {
    /** Chapters kept after the resume point so next/skip work before the tail lands. */
    const val PLAYLIST_PREFIX_AHEAD = 16

    /**
     * Items appended per turn while filling in a long playlist. Small enough to
     * stay well under one frame, large enough to finish in a few dozen turns.
     */
    internal const val PLAYLIST_APPEND_CHUNK = 100

    /** One frame at 60 Hz: the gap a batch leaves for the screen to catch up. */
    internal const val PLAYLIST_APPEND_FRAME_MS = 16L
  }

  /**
   * The media ids of the first [limit] playback items of [book], in playlist
   * order. Used to check that an existing playlist is still a prefix of the
   * book without assembling every item of a big book.
   */
  internal fun playbackItemIds(
    book: Book,
    limit: Int,
  ): List<String> {
    if (limit <= 0) return emptyList()
    val ids = ArrayList<String>(limit)
    var index = 0
    bookChapters@ for (chapter in book.chapters) {
      for (markIndex in chapter.chapterMarks.indices) {
        if (index >= limit) {
          break@bookChapters
        }
        val mark = chapter.chapterMarks[markIndex]
        val mediaId = MediaId.ChapterMark(
          bookId = book.id,
          chapterId = chapter.id,
          markIndex = markIndex,
          startMs = mark.startMs,
          endMs = mark.endMs,
        )
        ids += Json.encodeToString(MediaId.serializer(), mediaId)
        index++
      }
    }
    return ids
  }

  suspend fun children(id: String): List<MediaItem>? {
    val mediaId = id.toMediaIdOrNull() ?: return null
    return when (mediaId) {
      MediaId.Root -> {
        bookRepository.all()
          .sortedWith(BookComparator.ByLastPlayed)
          .map { book ->
            mediaItem(book)
          }
      }
      is MediaId.Book -> chapters(mediaId.id)
      is MediaId.Chapter, is MediaId.ChapterMark -> null
      MediaId.Recent -> {
        val bookId = currentBookStoreId.data.first() ?: return null
        val book = bookRepository.get(bookId) ?: return null
        listOf(mediaItem(book))
      }
    }
  }

  fun mediaItem(book: Book): MediaItem = mediaItem(book.content)

  /**
   * Builds the item of a whole book. It only needs the content, so callers that
   * just want to start a book don't have to resolve all of its chapters.
   */
  fun mediaItem(content: BookContent): MediaItem = MediaItem(
    title = content.name,
    mediaId = MediaId.Book(content.id),
    browsable = false,
    isPlayable = true,
    imageUri = content.cover?.toProvidedUri(),
    mediaType = MediaType.AudioBook,
  )

  private fun mediaItem(
    chapter: Chapter,
    content: BookContent,
  ) = MediaItem(
    title = chapter.name ?: chapter.id.value,
    mediaId = MediaId.Chapter(bookId = content.id, chapterId = chapter.id),
    browsable = false,
    isPlayable = true,
    sourceUri = chapter.id.toUri(),
    imageUri = content.cover?.toProvidedUri(),
    artist = content.author,
    mediaType = MediaType.AudioBookChapter,
  )

  private fun mediaItem(
    playbackItem: PlaybackItem,
    content: BookContent,
  ) = MediaItem(
    title = playbackItem.mark.name
      ?: playbackItem.chapter.name
      ?: playbackItem.chapter.id.value,
    mediaId = playbackItem.mediaId,
    browsable = false,
    isPlayable = true,
    sourceUri = playbackItem.chapter.id.toUri(),
    imageUri = content.cover?.toProvidedUri(),
    artist = content.author,
    // An open-ended mark (unknown chapter duration) has no duration hint to
    // offer - let the player resolve the real duration from the media.
    durationMs = playbackItem.mark.mediaDurationHintMs(),
    clippingConfiguration = playbackItem.mark.toClippingConfiguration(),
    mediaType = MediaType.AudioBookChapter,
  )

  private fun File.toProvidedUri(): Uri = imageFileProvider.uri(this)
}
