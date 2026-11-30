package voice.core.data.backup

import androidx.core.net.toUri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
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

  override suspend fun save(): ShelfBackupContribution {
    val bookmarks = bookmarkRepo.all()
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

  override suspend fun restore(payload: JsonElement): ShelfBackupRestore {
    val entries = try {
      json.decodeFromJsonElement(ListSerializer(BackupBookmark.serializer()), payload)
    } catch (e: Exception) {
      Logger.w(e, "Could not read the bookmark section of the backup")
      return ShelfBackupRestore(restored = 0, total = 0, countsAsBook = false)
    }
    if (entries.isEmpty()) {
      return ShelfBackupRestore(restored = 0, total = 0, countsAsBook = false)
    }

    val index = LibraryIndex(bookRepository.all())
    val existingByBook = mutableMapOf<BookId, MutableSet<BookmarkKey>>()
    var restored = 0

    for (entry in entries) {
      val chapter = index.chapter(entry.bookId, entry.chapterId) ?: continue
      val book = chapter.book
      val existing = existingByBook.getOrPut(book.id) {
        bookmarkRepo.bookmarks(book.content)
          .mapTo(mutableSetOf()) { BookmarkKey(it.chapterId, it.time) }
      }
      val key = BookmarkKey(chapter.id, entry.time.coerceAtLeast(0L))
      if (key in existing) {
        // already there: the merge is idempotent, so this counts as restored
        restored++
        continue
      }
      try {
        bookmarkRepo.addBookmark(
          Bookmark(
            bookId = book.id,
            chapterId = chapter.id,
            title = entry.title,
            time = key.time,
            addedAt = runCatching { Instant.parse(entry.addedAt) }.getOrNull() ?: Instant.now(),
            setBySleepTimer = entry.setBySleepTimer,
            id = Bookmark.Id.random(),
          ),
        )
        existing += key
        restored++
      } catch (e: Exception) {
        // a single broken entry must not stop the rest of the section
        Logger.w(e, "Could not restore the bookmark of ${entry.bookId} at ${entry.time}")
      }
    }
    return ShelfBackupRestore(restored = restored, total = entries.size, countsAsBook = false)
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
    private val byFolderPath = mutableMapOf<String, Book>()
    private val byChapterPath = mutableMapOf<String, ChapterRef>()

    init {
      for (book in books) {
        book.id.value.toUri().path?.trimEnd('/')?.takeIf { it.isNotEmpty() }?.let { path ->
          byFolderPath.putIfAbsent(path, book)
        }
        for (chapterId in book.content.chapters) {
          chapterId.value.toUri().path?.takeIf { it.isNotEmpty() }?.let { path ->
            byChapterPath.putIfAbsent(path, ChapterRef(book = book, id = chapterId))
          }
        }
      }
    }

    fun chapter(
      bookId: String,
      chapterId: String,
    ): ChapterRef? {
      val chapterPath = chapterId.toUri().path
      val exactChapter = byChapterPath[chapterPath]
      if (exactChapter != null && (bookId.isBlank() || exactChapter.book.id.value == bookId)) {
        return exactChapter
      }
      val book = byBookId[bookId]
        ?: bookId.toUri().path?.trimEnd('/')?.let { byFolderPath[it] }
        ?: exactChapter?.book
        ?: return null
      val matchedChapter = book.content.chapters.firstOrNull { it.value == chapterId }
        ?: book.content.chapters.firstOrNull {
          it.value.toUri().path?.let { path -> path == chapterPath } == true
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
