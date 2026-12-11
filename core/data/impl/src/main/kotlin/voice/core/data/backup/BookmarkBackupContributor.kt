package voice.core.data.backup

import androidx.core.net.toUri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import voice.core.data.Book
import voice.core.data.BookId
import voice.core.data.Bookmark
import voice.core.data.ChapterId
import voice.core.data.repo.BookRepository
import voice.core.data.repo.BookmarkRepo
import voice.core.logging.api.Logger
import java.time.Instant

/**
 * Bookmarks of the shelf. They live in their own table, so a backup that only
 * walks the book table would drop them.
 *
 * Restore merges instead of replacing: a bookmark the device already has (same
 * chapter, same position) is kept as it is, a missing one is inserted with a
 * fresh id. Nothing on this device is deleted - bookmarks are user created and
 * a backup must not remove one that was added after it was written.
 */
internal class BookmarkBackupContributor(
  private val bookmarkRepo: BookmarkRepo,
  private val bookRepository: BookRepository,
) : ShelfBackupContributor {

  private val json: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
  }

  override val id: String = "bookmarks"
  override val restoreAfterBooks: Boolean = true

  override suspend fun save(selection: BackupBookSelection): ShelfBackupContribution {
    val bookmarks = bookmarkRepo.all().filter { selection.includes(it.bookId.value) }
      .sortedWith(compareBy({ it.bookId.value }, { it.chapterId.value }, { it.time }, { it.id.toString() }))
    val entries = bookmarks.map { bookmark ->
      BackupBookmark(
        bookId = bookmark.bookId.value,
        chapterId = bookmark.chapterId.value,
        title = bookmark.title,
        time = bookmark.time,
        addedAt = bookmark.addedAt.toString(),
        setBySleepTimer = bookmark.setBySleepTimer,
      )
    }
    return ShelfBackupContribution(
      count = entries.size,
      payload = json.encodeToJsonElement(ListSerializer(BackupBookmark.serializer()), entries),
      countsAsBook = false,
    )
  }

  override suspend fun restore(
    payload: JsonElement,
    selection: BackupBookSelection,
  ): ShelfBackupRestore = restoreBookmarks(payload, selection, null)

  override suspend fun restore(
    payload: JsonElement,
    selection: BackupBookSelection,
    bookIdMapping: Map<String, String>,
  ): ShelfBackupRestore = restoreBookmarks(payload, selection, bookIdMapping)

  private suspend fun restoreBookmarks(
    payload: JsonElement,
    selection: BackupBookSelection,
    bookIdMapping: Map<String, String>?,
  ): ShelfBackupRestore {
    val decoded = try {
      json.decodeFromJsonElement(ListSerializer(BackupBookmark.serializer()), payload)
    } catch (e: Exception) {
      Logger.w(e, "Could not read the bookmark section of the backup")
      return ShelfBackupRestore(restored = 0, total = 0, countsAsBook = false, warnings = listOf(id))
    }
    // the ids are the ones of the device that wrote the backup, which are the
    // ids a restore selection is made of
    val entries = decoded.filter { selection.includes(it.bookId) }
    if (entries.isEmpty()) {
      return ShelfBackupRestore(restored = 0, total = 0, countsAsBook = false)
    }

    val index = LibraryIndex(bookRepository.all())
    val existingByBook = mutableMapOf<BookId, MutableSet<BookmarkKey>>()
    var onlineBookmarks: List<Bookmark>? = null
    var restored = 0
    val warnings = mutableListOf<String>()

    for (entry in entries) {
      val mappedId = bookIdMapping?.get(entry.bookId)
      if (bookIdMapping != null && mappedId == null) {
        warnings += entry.bookId
        continue
      }
      val online = entry.bookId.toUri().scheme == "online" || entry.chapterId.toUri().scheme == "online"
      val chapter = if (online) null else index.chapter(entry.bookId, entry.chapterId, mappedId)
      val onlineChapter = if (online) onlineChapter(entry.bookId, entry.chapterId, mappedId) else null
      if (chapter == null && onlineChapter == null) {
        warnings += entry.bookId
        continue
      }
      val bookId = chapter?.book?.id ?: BookId(mappedId ?: entry.bookId)
      val chapterId = chapter?.id ?: checkNotNull(onlineChapter)
      val existing = existingByBook.getOrPut(bookId) {
        val bookmarks = if (chapter != null) {
          bookmarkRepo.bookmarks(chapter.book.content)
        } else {
          val all = onlineBookmarks ?: bookmarkRepo.all().also { onlineBookmarks = it }
          all.filter { it.bookId == bookId }
        }
        bookmarks.mapTo(mutableSetOf()) { BookmarkKey(it.chapterId, it.time) }
      }
      val key = BookmarkKey(chapterId, entry.time.coerceAtLeast(0L))
      if (key in existing) {
        // already there: the merge is idempotent, so this counts as restored
        restored++
        continue
      }
      try {
        bookmarkRepo.addBookmark(
          Bookmark(
            bookId = bookId,
            chapterId = chapterId,
            title = entry.title,
            time = key.time,
            addedAt = runCatching { Instant.parse(entry.addedAt) }.getOrNull() ?: Instant.now(),
            setBySleepTimer = entry.setBySleepTimer,
            id = Bookmark.Id.random(),
          ),
        )
        existing += key
        restored++
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        warnings += entry.bookId
        // a single broken entry must not stop the rest of the section
        Logger.w(e, "Could not restore the bookmark of ${entry.bookId} at ${entry.time}")
      }
    }
    return ShelfBackupRestore(restored = restored, total = entries.size, countsAsBook = false, warnings = warnings)
  }

  // Online books are synthesized outside Room, but their bookmarks use stable URIs.
  private fun onlineChapter(
    bookId: String,
    chapterId: String,
    mappedBookId: String?,
  ): ChapterId? {
    val book = bookId.toUri()
    val chapter = chapterId.toUri()
    if (book.scheme != "online" || book.authority != "book" ||
      book.query != null || book.fragment != null || book.pathSegments.size != 2
    ) {
      return null
    }
    val (source, onlineBookId) = book.pathSegments
    if (source.isBlank() || onlineBookId.isBlank()) return null
    if (chapter.scheme != "online" || chapter.authority != "play" ||
      !chapter.path.isNullOrEmpty() || chapter.fragment != null ||
      chapter.queryParameterNames != setOf("s", "b", "c")
    ) {
      return null
    }
    if (listOf("s", "b", "c").any { chapter.getQueryParameters(it).size != 1 }) return null
    if (chapter.getQueryParameter("s") != source || chapter.getQueryParameter("b") != onlineBookId ||
      chapter.getQueryParameter("c").isNullOrBlank()
    ) {
      return null
    }
    if (mappedBookId == null || mappedBookId == bookId) return ChapterId(chapterId)
    val mapped = mappedBookId.toUri()
    if (mapped.scheme != "online" || mapped.authority != "book" || mapped.pathSegments.size != 2 ||
      mapped.query != null || mapped.fragment != null || mapped.pathSegments.any { it.isBlank() }
    ) {
      return null
    }
    return ChapterId(
      chapter.buildUpon().clearQuery()
        .appendQueryParameter("s", mapped.pathSegments[0])
        .appendQueryParameter("b", mapped.pathSegments[1])
        .appendQueryParameter("c", chapter.getQueryParameter("c"))
        .build(),
    )
  }

  private data class BookmarkKey(
    val chapterId: ChapterId,
    val time: Long,
  )

  private data class ChapterRef(
    val book: Book,
    val id: ChapterId,
  )

  /**
   * Resolves the ids of the device that wrote the backup against this device.
   *
   * A book is matched by id first, then by its folder path and finally by the
   * path of the bookmark's chapter: the same nas is often addressed through
   * different host:port pairs, and the path is the part that stays equal.
   */
  private class LibraryIndex(books: List<Book>) {

    private val byBookId = books.associateBy { it.id.value }
    private val byFolderPath = mutableMapOf<String, MutableSet<Book>>()
    private val byChapterId = mutableMapOf<String, MutableSet<ChapterRef>>()
    private val byChapterPath = mutableMapOf<String, MutableSet<ChapterRef>>()

    init {
      for (book in books) {
        if (book.id.toUri().scheme == "cloud") continue
        book.id.value.toUri().path?.trimEnd('/')?.takeIf { it.isNotEmpty() }?.let { path ->
          byFolderPath.getOrPut(path) { mutableSetOf() } += book
        }
        for (chapterId in book.content.chapters) {
          val chapter = ChapterRef(book = book, id = chapterId)
          byChapterId.getOrPut(chapterId.value) { mutableSetOf() } += chapter
          chapterId.value.toUri().path?.takeIf { it.isNotEmpty() }?.let { path ->
            byChapterPath.getOrPut(path) { mutableSetOf() } += chapter
          }
        }
      }
    }

    fun chapter(
      bookId: String,
      chapterId: String,
      mappedBookId: String?,
    ): ChapterRef? {
      if (mappedBookId != null) return byBookId[mappedBookId]?.let { chapterIn(it, chapterId) }
      byBookId[bookId]?.let { return chapterIn(it, chapterId) }
      if (bookId.toUri().scheme == "cloud" || chapterId.toUri().scheme == "cloud") return null
      byChapterId[chapterId]?.singleOrNull()?.let { return it }
      val folderBooks = bookId.toUri().path?.trimEnd('/')?.let { byFolderPath[it] }
      val chapterBooks = chapterId.toUri().path?.let { path ->
        byChapterPath[path]?.mapTo(mutableSetOf()) { it.book }
      }
      val candidates = when {
        folderBooks != null && chapterBooks != null -> folderBooks.intersect(chapterBooks)
        else -> folderBooks ?: chapterBooks ?: return null
      }
      val book = candidates.singleOrNull() ?: return null
      return chapterIn(book, chapterId)
    }

    private fun chapterIn(
      book: Book,
      chapterId: String,
    ): ChapterRef? {
      val chapterPath = chapterId.toUri().path?.takeIf {
        it.isNotEmpty() && chapterId.toUri().scheme != "cloud" && book.id.toUri().scheme != "cloud"
      }
      val matchedChapter = book.content.chapters.singleOrNull { it.value == chapterId }
        ?: book.content.chapters.singleOrNull {
          chapterPath != null && it.value.toUri().path == chapterPath
        }
        ?: return null
      return ChapterRef(book = book, id = matchedChapter)
    }
  }
}

@Serializable
private data class BackupBookmark(
  val bookId: String,
  val chapterId: String,
  val title: String? = null,
  /** Position inside the chapter, in milliseconds. */
  val time: Long,
  /** ISO-8601; a value that cannot be parsed falls back to "now" on restore. */
  val addedAt: String,
  val setBySleepTimer: Boolean = false,
)

@ContributesTo(AppScope::class)
public interface BookmarkBackupGraph {

  @Provides
  @IntoSet
  public fun bookmarkBackupContributor(
    bookmarkRepo: BookmarkRepo,
    bookRepository: BookRepository,
  ): ShelfBackupContributor {
    return BookmarkBackupContributor(bookmarkRepo = bookmarkRepo, bookRepository = bookRepository)
  }
}
