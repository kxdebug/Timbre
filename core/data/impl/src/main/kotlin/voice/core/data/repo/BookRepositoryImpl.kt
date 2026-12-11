package voice.core.data.repo

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import voice.core.data.Book
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.PlaybackPosition
import voice.core.logging.api.Logger
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
public class BookRepositoryImpl(
  private val chapterRepo: ChapterRepo,
  private val contentRepo: BookContentRepo,
) : BookRepository {

  private val mutex = Mutex()

  /**
   * Assembling a book resolves every chapter and validates the result, which
   * for a book with hundreds of chapters is expensive. Positions are updated
   * several times per second while playing, so the result is cached and reused
   * as long as neither the content nor any of its chapters changed.
   */
  private val bookCache = ConcurrentHashMap<BookId, CachedBook>()

  /** Active books, refreshed when their content or chapter metadata changes. */
  override fun flow(): Flow<List<Book>> = collectionFlow(localOnly = false)

  override fun localFlow(): Flow<List<Book>> = collectionFlow(localOnly = true)

  private fun collectionFlow(localOnly: Boolean): Flow<List<Book>> {
    return contentRepo.flow()
      .map { contents -> contents.filter { it.isActive && (!localOnly || it.id.isLocalBook()) } }
      .distinctUntilChanged()
      .flatMapLatest { active ->
        val chapterIds = active.flatMapTo(mutableSetOf()) { it.chapters }
        chapterRefreshes(chapterIds)
          .map {
            chapterRepo.prefetch(chapterIds)
            active.mapNotNull { it.book() }
          }
      }
      .distinctUntilChanged()
  }

  override suspend fun all(): List<Book> = collection(localOnly = false)

  override suspend fun localBooks(): List<Book> = collection(localOnly = true)

  private suspend fun collection(localOnly: Boolean): List<Book> {
    val contents = contentRepo.all().filter { it.isActive && (!localOnly || it.id.isLocalBook()) }
    chapterRepo.prefetch(contents.flatMap { it.chapters })
    return contents.mapNotNull { it.book() }
  }

  override suspend fun incompleteCount(): Int {
    return contentRepo.all()
      .filter { it.isActive }
      .count { content ->
        val chapters = content.chapters
        chapterRepo.prefetch(chapters)
        chapters.any { chapterRepo.get(it) == null }
      }
  }

  override fun flow(id: BookId): Flow<Book?> {
    return contentRepo.flow(id)
      .flatMapLatest { content ->
        if (content == null) {
          return@flatMapLatest flowOf(null)
        }
        // The content flow does not observe chapter rows, so a chapter that
        // changes on its own - a healed duration, a rescan - would not refresh
        // the assembled book. Emit the current book for the chapter changes of
        // this book and stay silent for every other book of the library.
        val chapterIds = content.chapters.toSet()
        chapterRefreshes(chapterIds)
          .map { content.book() }
          .distinctUntilChanged()
      }
  }

  private fun chapterRefreshes(chapterIds: Set<ChapterId>): Flow<Unit> = channelFlow {
    // Keep chapter signals subscribed while the initial book is being assembled.
    val _ = launch(start = CoroutineStart.UNDISPATCHED) {
      chapterRepo.changes
        .filter { it in chapterIds }
        .collect { send(Unit) }
    }
    send(Unit)
  }.conflate()

  override fun positionFlow(id: BookId): Flow<PlaybackPosition?> {
    return contentRepo.positionFlow(id)
  }

  override suspend fun get(id: BookId): Book? {
    return contentRepo.get(id)?.book()
  }

  override suspend fun updateBook(
    id: BookId,
    update: (BookContent) -> BookContent,
  ) {
    mutex.withLock {
      val _ = contentRepo.update(id, transform = update)
    }
  }

  override suspend fun restoreBook(
    id: BookId,
    update: (BookContent) -> BookContent,
  ) {
    mutex.withLock {
      withContext(NonCancellable) {
        val restored = contentRepo.update(id) { content ->
          update(content).also {
            require(it.currentChapter in it.chapters) { "The restored chapter must belong to the book" }
          }
        } ?: return@withContext
        contentRepo.publishPosition(id, restored.currentChapter, restored.positionInChapter)
      }
    }
  }

  override suspend fun updatePlaybackPosition(
    id: BookId,
    currentChapter: ChapterId,
    positionInChapter: Long,
    persist: Boolean,
  ) {
    mutex.withLock {
      if (!persist) {
        val content = contentRepo.get(id) ?: return
        if (currentChapter != content.currentChapter && currentChapter !in content.chapters) return
        contentRepo.publishPosition(id, currentChapter, positionInChapter)
        return
      }
      withContext(NonCancellable) {
        val updated = contentRepo.update(id) { content ->
          if (currentChapter != content.currentChapter && currentChapter !in content.chapters) {
            Logger.w("Ignoring the position of $currentChapter because it is not part of $id")
            content
          } else {
            content.copy(
              currentChapter = currentChapter,
              positionInChapter = positionInChapter,
              lastPlayedAt = Instant.now(),
            )
          }
        } ?: return@withContext
        contentRepo.publishPosition(id, updated.currentChapter, updated.positionInChapter)
      }
    }
  }

  override suspend fun invalidateCaches() {
    mutex.withLock {
      contentRepo.refreshFromDatabase()
      chapterRepo.invalidateCache()
      bookCache.clear()
    }
  }

  private suspend fun BookContent.book(): Book? {
    // a single bulk query per unknown chapter instead of one select per chapter
    chapterRepo.prefetch(chapters)
    val chapters = this.chapters.map { chapterId ->
      val chapter = chapterRepo.get(chapterId)
      if (chapter == null) {
        Logger.w("Missing chapter with id=$chapterId for $this")
        return null
      }
      chapter
    }
    bookCache[id]
      ?.takeIf { it.isUpToDate(this, chapters) }
      ?.let { return it.book }
    return Book(content = this, chapters = chapters)
      .also { bookCache[id] = CachedBook(content = this, chapters = chapters, book = it) }
  }

  private class CachedBook(
    private val content: BookContent,
    private val chapters: List<Chapter>,
    val book: Book,
  ) {

    fun isUpToDate(
      content: BookContent,
      chapters: List<Chapter>,
    ): Boolean {
      if (this.content !== content) return false
      if (this.chapters.size != chapters.size) return false
      for (index in this.chapters.indices) {
        if (chapters[index] !== this.chapters[index]) return false
      }
      return true
    }
  }
}
