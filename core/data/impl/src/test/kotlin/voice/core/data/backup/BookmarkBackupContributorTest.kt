package voice.core.data.backup

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Bookmark
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.repo.BookContentRepoImpl
import voice.core.data.repo.BookRepositoryImpl
import voice.core.data.repo.BookmarkRepoImpl
import voice.core.data.repo.ChapterRepoImpl
import voice.core.data.repo.internals.AppDb
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class BookmarkBackupContributorTest {

  @Test
  fun `save and restore move every bookmark to another library`() = runTest {
    val source = Environment()
    val target = Environment()
    try {
      source.putBook(bookUrl = "http://old:5000/books/novel", chapterCount = 2)
      target.putBook(bookUrl = "http://old:5000/books/novel", chapterCount = 2)
      source.addBookmark(chapterIndex = 0, time = 5_000, title = "first")
      source.addBookmark(chapterIndex = 1, time = 9_000, title = "second")

      val contribution = source.contributor.save()
      assertEquals(expected = 2, actual = contribution.count)

      val result = target.contributor.restore(contribution.payload)

      assertEquals(expected = 2, actual = result.restored)
      assertEquals(expected = 2, actual = result.total)
      val book = target.bookRepository.all().single()
      val restored = target.bookmarkRepo.bookmarks(book.content).sortedBy { it.time }
      assertEquals(expected = listOf("first", "second"), actual = restored.map { it.title })
      assertEquals(expected = listOf(5_000L, 9_000L), actual = restored.map { it.time })
    } finally {
      source.close()
      target.close()
    }
  }

  @Test
  fun `restore matches the book and chapter by path when the host changed`() = runTest {
    val source = Environment()
    val target = Environment()
    try {
      source.putBook(bookUrl = "http://old:5000/books/novel", chapterCount = 2)
      target.putBook(bookUrl = "http://new:5000/books/novel", chapterCount = 2)
      source.addBookmark(chapterIndex = 1, time = 7_000, title = "same file")

      val contribution = source.contributor.save()
      val result = target.contributor.restore(contribution.payload)

      assertEquals(expected = 1, actual = result.restored)
      val targetBook = target.bookRepository.all().single()
      val bookmark = target.bookmarkRepo.bookmarks(targetBook.content).single()
      assertEquals(expected = targetBook.content.chapters[1], actual = bookmark.chapterId)
      assertEquals(expected = targetBook.id, actual = bookmark.bookId)
      assertEquals(expected = 7_000L, actual = bookmark.time)
    } finally {
      source.close()
      target.close()
    }
  }

  @Test
  fun `restore keeps an existing bookmark instead of duplicating it`() = runTest {
    val source = Environment()
    val target = Environment()
    try {
      source.putBook(bookUrl = "http://old:5000/books/novel", chapterCount = 1)
      target.putBook(bookUrl = "http://old:5000/books/novel", chapterCount = 1)
      source.addBookmark(chapterIndex = 0, time = 3_000, title = "one")
      target.addBookmark(chapterIndex = 0, time = 3_000, title = "one")

      val result = target.contributor.restore(source.contributor.save().payload)

      assertEquals(expected = 1, actual = result.restored)
      val book = target.bookRepository.all().single()
      assertEquals(expected = 1, actual = target.bookmarkRepo.bookmarks(book.content).size)
    } finally {
      source.close()
      target.close()
    }
  }

  @Test
  fun `restore skips a bookmark whose book is not on this device`() = runTest {
    val source = Environment()
    val target = Environment()
    try {
      source.putBook(bookUrl = "http://old:5000/books/novel", chapterCount = 1)
      source.addBookmark(chapterIndex = 0, time = 3_000, title = "one")

      val result = target.contributor.restore(source.contributor.save().payload)

      assertEquals(expected = 0, actual = result.restored)
      assertEquals(expected = 1, actual = result.total)
      assertTrue(target.bookmarkRepo.all().isEmpty())
    } finally {
      source.close()
      target.close()
    }
  }

  @Test
  fun `an empty library saves nothing`() = runTest {
    val environment = Environment()
    try {
      val contribution = environment.contributor.save()

      assertEquals(expected = 0, actual = contribution.count)
      assertEquals(expected = false, actual = contribution.countsAsBook)
    } finally {
      environment.close()
    }
  }

  private class Environment {

    private val db = Room.inMemoryDatabaseBuilder(
      ApplicationProvider.getApplicationContext(),
      AppDb::class.java,
    )
      .allowMainThreadQueries()
      .build()

    private val chapterRepo = ChapterRepoImpl(db.chapterDao())
    private val contentRepo = BookContentRepoImpl(db.bookContentDao())
    val bookRepository = BookRepositoryImpl(chapterRepo, contentRepo)
    val bookmarkRepo = BookmarkRepoImpl(db.bookmarkDao(), db)
    val contributor = BookmarkBackupContributor(bookmarkRepo, bookRepository)

    suspend fun putBook(
      bookUrl: String,
      chapterCount: Int,
    ) {
      val chapters = (1..chapterCount).map { index ->
        Chapter(
          id = ChapterId("$bookUrl/$index.mp3"),
          name = "Chapter $index",
          duration = 60_000,
          fileLastModified = Instant.EPOCH,
          fileSize = 1,
          markData = emptyList(),
        )
      }
      chapterRepo.putAll(chapters)
      val content = BookContent(
        id = BookId(bookUrl),
        playbackSpeed = 1F,
        skipSilence = false,
        isActive = true,
        lastPlayedAt = Instant.EPOCH,
        author = null,
        name = "novel",
        addedAt = Instant.EPOCH,
        chapters = chapters.map { it.id },
        currentChapter = chapters.first().id,
        positionInChapter = 0,
        cover = null,
        gain = 0F,
        genre = null,
        narrator = null,
        series = null,
        part = null,
      )
      contentRepo.put(content)
    }

    suspend fun addBookmark(
      chapterIndex: Int,
      time: Long,
      title: String,
    ) {
      val book = bookRepository.all().single()
      bookmarkRepo.addBookmark(
        Bookmark(
          bookId = book.id,
          chapterId = book.content.chapters[chapterIndex],
          title = title,
          time = time,
          addedAt = Instant.EPOCH,
          setBySleepTimer = false,
          id = Bookmark.Id.random(),
        ),
      )
    }

    suspend fun allBookmarks(): List<Bookmark> = bookmarkRepo.all()

    fun close() {
      db.close()
    }
  }
}
