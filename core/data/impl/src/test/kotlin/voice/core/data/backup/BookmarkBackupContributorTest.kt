package voice.core.data.backup

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
  fun `cloud bookmarks require the complete provider and account identity`() = runTest {
    val source = Environment()
    val target = Environment()
    try {
      val sourceId = "cloud://quark/account/folder"
      source.putBook(sourceId, 1)
      target.putBook("cloud://other/account/folder", 1)
      source.addBookmark(0, 7_000, "cloud", BookId(sourceId))
      val payload = source.contributor.save().payload
      assertEquals(0, target.contributor.restore(payload).restored)
      target.putBook(sourceId, 1)
      assertEquals(1, target.contributor.restore(payload).restored)
      assertEquals(BookId(sourceId), target.allBookmarks().single().bookId)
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

  @Test
  fun `selected backup contains only bookmarks belonging to selected books`() = runTest {
    val source = Environment()
    val target = Environment()
    try {
      val first = "http://old:5000/books/first"
      val second = "http://old:5000/books/second"
      for (url in listOf(first, second)) {
        source.putBook(url, 1)
        target.putBook(url, 1)
      }
      source.addBookmark(0, 1_000, "chosen", BookId(first))
      source.addBookmark(0, 2_000, "unselected", BookId(second))

      val contribution = source.contributor.save(BackupBookSelection.Only(setOf(first)))
      val restored = target.contributor.restore(contribution.payload)

      assertEquals(1, contribution.count)
      assertEquals(false, contribution.countsAsBook)
      assertEquals(1, restored.total)
      assertEquals(1, restored.restored)
      val bookmark = target.allBookmarks().single()
      assertEquals(BookId(first), bookmark.bookId)
      assertEquals("chosen", bookmark.title)
    } finally {
      source.close()
      target.close()
    }
  }

  @Test
  fun `selected restore filters backup ids before matching books on another host`() = runTest {
    val source = Environment()
    val target = Environment()
    try {
      val selectedId = "http://old:5000/books/first"
      source.putBook(selectedId, 1)
      source.putBook("http://old:5000/books/second", 1)
      target.putBook("http://new:5000/books/first", 1)
      target.putBook("http://new:5000/books/second", 1)
      source.addBookmark(0, 1_000, "chosen", BookId(selectedId))
      source.addBookmark(0, 2_000, "unselected", BookId("http://old:5000/books/second"))

      val result = target.contributor.restore(
        source.contributor.save().payload,
        BackupBookSelection.Only(setOf(selectedId)),
      )

      assertEquals(1, result.restored)
      assertEquals(1, result.total)
      val bookmark = target.allBookmarks().single()
      assertEquals(BookId("http://new:5000/books/first"), bookmark.bookId)
      assertEquals(ChapterId("http://new:5000/books/first/1.mp3"), bookmark.chapterId)
      assertEquals("chosen", bookmark.title)
    } finally {
      source.close()
      target.close()
    }
  }

  @Test
  fun `empty selection never saves or restores another books bookmarks`() = runTest {
    val source = Environment()
    val target = Environment()
    try {
      val url = "http://old:5000/books/first"
      source.putBook(url, 1)
      target.putBook(url, 1)
      source.addBookmark(0, 1_000, "existing")
      val selection = BackupBookSelection.Only(emptySet())

      assertEquals(0, source.contributor.save(selection).count)
      val result = target.contributor.restore(source.contributor.save().payload, selection)

      assertEquals(0, result.restored)
      assertEquals(0, result.total)
      assertTrue(target.allBookmarks().isEmpty())
    } finally {
      source.close()
      target.close()
    }
  }

  @Test
  fun `online bookmark restores without a Room book or stored chapters`() = runTest {
    val target = Environment()
    try {
      val bookId = "online://book/source%20name/book%2F42"
      val chapterId = "online://play?s=source%20name&b=book%2F42&c=chapter%2F2"
      val payload = JsonArray(listOf(backupBookmark(bookId, chapterId, time = 4_200L, title = "online marker")))

      val result = target.contributor.restore(payload)

      assertEquals(1, result.restored)
      assertEquals(1, result.total)
      assertTrue(result.warnings.isEmpty())
      assertTrue(target.bookRepository.all().isEmpty())
      val bookmark = target.allBookmarks().single()
      assertEquals(BookId(bookId), bookmark.bookId)
      assertEquals(ChapterId(chapterId), bookmark.chapterId)
      assertEquals(4_200L, bookmark.time)
      assertEquals("online marker", bookmark.title)
      assertEquals(Instant.EPOCH, bookmark.addedAt)
      assertTrue(bookmark.setBySleepTimer)
    } finally {
      target.close()
    }
  }

  @Test
  fun `online restore deduplicates existing and repeated entries without losing other chapters`() = runTest {
    val target = Environment()
    try {
      val bookId = "online://book/A/42"
      val firstChapter = "online://play?s=A&b=42&c=one"
      val secondChapter = "online://play?s=A&b=42&c=two"
      val existing = Bookmark(
        BookId(bookId),
        ChapterId(firstChapter),
        "keep existing",
        1_000L,
        Instant.EPOCH,
        false,
        Bookmark.Id.random(),
      )
      target.bookmarkRepo.addBookmark(existing)
      val duplicate = backupBookmark(bookId, firstChapter, time = 1_000L, title = "backup title")
      val newEntry = backupBookmark(bookId, secondChapter, time = 1_000L)
      val payload = JsonArray(listOf(duplicate, duplicate, newEntry, newEntry))

      val first = target.contributor.restore(payload)
      val second = target.contributor.restore(payload)

      assertEquals(4, first.restored)
      assertEquals(4, second.restored)
      assertEquals(4, second.total)
      assertTrue(first.warnings.isEmpty())
      assertTrue(second.warnings.isEmpty())
      val bookmarks = target.allBookmarks()
      assertEquals(2, bookmarks.size)
      assertEquals(existing, bookmarks.single { it.chapterId == existing.chapterId })
      assertEquals(setOf(ChapterId(firstChapter), ChapterId(secondChapter)), bookmarks.map { it.chapterId }.toSet())
    } finally {
      target.close()
    }
  }

  @Test
  fun `online selected save and restore isolate book and source ids`() = runTest {
    val source = Environment()
    val target = Environment()
    try {
      val selected = "online://book/A/42"
      val otherBook = "online://book/A/99"
      val otherSource = "online://book/B/42"
      for ((bookId, chapterId) in listOf(
        selected to "online://play?s=A&b=42&c=one",
        otherBook to "online://play?s=A&b=99&c=one",
        otherSource to "online://play?s=B&b=42&c=one",
      )) {
        source.bookmarkRepo.addBookmark(
          Bookmark(BookId(bookId), ChapterId(chapterId), bookId, 2_000L, Instant.EPOCH, false, Bookmark.Id.random()),
        )
      }
      val selection = BackupBookSelection.Only(setOf(selected))

      val chosenBackup = source.contributor.save(selection)
      val result = target.contributor.restore(source.contributor.save().payload, selection)

      assertEquals(1, chosenBackup.count)
      assertEquals(1, (chosenBackup.payload as JsonArray).size)
      assertEquals(1, result.restored)
      assertEquals(1, result.total)
      assertTrue(result.warnings.isEmpty())
      assertEquals(BookId(selected), target.allBookmarks().single().bookId)
      assertTrue(target.bookRepository.all().isEmpty())
    } finally {
      source.close()
      target.close()
    }
  }

  @Test
  fun `online bookmark chapter from another book or source is rejected with a warning`() = runTest {
    val target = Environment()
    try {
      for (chapterId in listOf("online://play?s=B&b=42&c=one", "online://play?s=A&b=99&c=one")) {
        val result = target.contributor.restore(JsonArray(listOf(backupBookmark(chapterId = chapterId))))

        assertEquals(0, result.restored, chapterId)
        assertEquals(1, result.total, chapterId)
        assertTrue(result.warnings.isNotEmpty(), chapterId)
      }
      assertTrue(target.allBookmarks().isEmpty())
    } finally {
      target.close()
    }
  }

  @Test
  fun `malformed online book and chapter uris cannot create bookmarks`() = runTest {
    val target = Environment()
    try {
      val validBook = "online://book/A/42"
      val validChapter = "online://play?s=A&b=42&c=one"
      val invalidBooks = listOf(
        "online://books/A/42",
        "online://user@book/A/42",
        "online://book:80/A/42",
        "online://book/A",
        "online://book//42",
        "online://book/A/",
        "online://book/A/42/extra",
        "online://book/A/42?extra=1",
        "online://book/A/42#fragment",
      )
      val invalidChapters = listOf(
        "online://player?s=A&b=42&c=one",
        "online://user@play?s=A&b=42&c=one",
        "online://play:80?s=A&b=42&c=one",
        "online://play/extra?s=A&b=42&c=one",
        "online://play?b=42&c=one",
        "online://play?s=A&c=one",
        "online://play?s=A&b=42",
        "online://play?s=A&b=42&c=",
        "online://play?s=A&s=A&b=42&c=one",
        "online://play?s=A&b=42&b=42&c=one",
        "online://play?s=A&b=42&c=one&c=one",
        "online://play?s=A&b=42&c=one#fragment",
      )
      for ((bookId, chapterId) in invalidBooks.map { it to validChapter } + invalidChapters.map { validBook to it }) {
        val description = "$bookId / $chapterId"
        val result = target.contributor.restore(JsonArray(listOf(backupBookmark(bookId, chapterId))))

        assertEquals(0, result.restored, description)
        assertEquals(1, result.total, description)
        assertTrue(result.warnings.isNotEmpty(), description)
      }
      assertTrue(target.allBookmarks().isEmpty())
    } finally {
      target.close()
    }
  }

  @Test
  fun `unselected malformed online bookmark does not block the selected valid bookmark`() = runTest {
    val target = Environment()
    try {
      val chosen = "online://book/A/42"
      val payload = JsonArray(
        listOf(
          backupBookmark(chosen),
          backupBookmark("online://book/A/99", "online://play?s=B&b=99&c=one"),
        ),
      )

      val result = target.contributor.restore(payload, BackupBookSelection.Only(setOf(chosen)))

      assertEquals(1, result.restored)
      assertEquals(1, result.total)
      assertTrue(result.warnings.isEmpty())
      assertEquals(BookId(chosen), target.allBookmarks().single().bookId)
    } finally {
      target.close()
    }
  }

  @Test
  fun `ambiguous bookmark folder and chapter paths never choose the first server`() = runTest {
    val target = Environment()
    try {
      target.putBook("https://nas-a.test/books/42", 1)
      target.putBook("https://nas-b.test/books/42", 1)
      val payload = JsonArray(listOf(backupBookmark("https://old.test/books/42", "https://old.test/books/42/1.mp3")))

      val result = target.contributor.restore(payload)

      assertEquals(0, result.restored)
      assertEquals(1, result.total)
      assertTrue(result.warnings.isNotEmpty())
      assertTrue(target.allBookmarks().isEmpty())
    } finally {
      target.close()
    }
  }

  @Test
  fun `exact bookmark book id wins when another server has the same chapter path`() = runTest {
    val target = Environment()
    try {
      val selected = "https://nas-b.test/books/42"
      target.putBook("https://nas-a.test/books/42", 1)
      target.putBook(selected, 1)

      val result = target.contributor.restore(
        JsonArray(listOf(backupBookmark(selected, "https://old.test/books/42/1.mp3"))),
      )

      assertEquals(1, result.restored)
      assertTrue(result.warnings.isEmpty())
      val bookmark = target.allBookmarks().single()
      assertEquals(BookId(selected), bookmark.bookId)
      assertEquals(ChapterId("$selected/1.mp3"), bookmark.chapterId)
    } finally {
      target.close()
    }
  }

  @Test
  fun `exact chapter uri disambiguates a bookmark whose old folder path matches several servers`() = runTest {
    val target = Environment()
    try {
      val selected = "https://nas-b.test/books/42"
      target.putBook("https://nas-a.test/books/42", 1)
      target.putBook(selected, 1)

      val result = target.contributor.restore(
        JsonArray(listOf(backupBookmark("https://old.test/books/42", "$selected/1.mp3"))),
      )

      assertEquals(1, result.restored)
      assertTrue(result.warnings.isEmpty())
      assertEquals(BookId(selected), target.allBookmarks().single().bookId)
    } finally {
      target.close()
    }
  }

  @Test
  fun `an exact book never borrows a chapter belonging only to another book`() = runTest {
    val target = Environment()
    try {
      val selected = "https://nas.test/books/selected"
      val other = "https://nas.test/books/other"
      target.putBook(selected, 1)
      target.putBook(other, 1)

      val result = target.contributor.restore(JsonArray(listOf(backupBookmark(selected, "$other/1.mp3"))))

      assertEquals(0, result.restored)
      assertEquals(1, result.total)
      assertTrue(result.warnings.isNotEmpty())
      assertTrue(target.allBookmarks().isEmpty())
    } finally {
      target.close()
    }
  }

  @Test
  fun `ambiguous chapter paths inside the exact book are rejected`() = runTest {
    val target = Environment()
    try {
      val selected = "content://library/selected"
      target.putBook(
        selected,
        2,
        chapterUrls = listOf("https://nas-a.test/audio/1.mp3", "https://nas-b.test/audio/1.mp3"),
      )

      val result = target.contributor.restore(
        JsonArray(listOf(backupBookmark(selected, "https://old.test/audio/1.mp3"))),
      )

      assertEquals(0, result.restored)
      assertTrue(result.warnings.isNotEmpty())
      assertTrue(target.allBookmarks().isEmpty())
    } finally {
      target.close()
    }
  }

  @Test
  fun `a unique chapter path can disambiguate matching folder paths`() = runTest {
    val target = Environment()
    try {
      val selected = "https://nas-b.test/books/42"
      target.putBook("https://nas-a.test/books/42", 1, chapterUrls = listOf("https://nas-a.test/books/42/other.mp3"))
      target.putBook(selected, 1)

      val result = target.contributor.restore(
        JsonArray(listOf(backupBookmark("https://old.test/books/42", "https://old.test/books/42/1.mp3"))),
      )

      assertEquals(1, result.restored)
      assertTrue(result.warnings.isEmpty())
      assertEquals(BookId(selected), target.allBookmarks().single().bookId)
    } finally {
      target.close()
    }
  }

  @Test
  fun `folder and chapter paths pointing at different books are not combined`() = runTest {
    val target = Environment()
    try {
      target.putBook("https://new.test/books/selected", 1)
      target.putBook("https://new.test/books/other", 1)

      val result = target.contributor.restore(
        JsonArray(listOf(backupBookmark("https://old.test/books/selected", "https://old.test/books/other/1.mp3"))),
      )

      assertEquals(0, result.restored)
      assertTrue(result.warnings.isNotEmpty())
      assertTrue(target.allBookmarks().isEmpty())
    } finally {
      target.close()
    }
  }

  private fun backupBookmark(
    bookId: String = "online://book/A/42",
    chapterId: String = "online://play?s=A&b=42&c=one",
    time: Long = 1_000L,
    title: String = "online bookmark",
  ): JsonObject = JsonObject(
    mapOf(
      "bookId" to JsonPrimitive(bookId),
      "chapterId" to JsonPrimitive(chapterId),
      "title" to JsonPrimitive(title),
      "time" to JsonPrimitive(time),
      "addedAt" to JsonPrimitive(Instant.EPOCH.toString()),
      "setBySleepTimer" to JsonPrimitive(true),
    ),
  )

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
      chapterUrls: List<String>? = null,
    ) {
      val chapters = (chapterUrls ?: (1..chapterCount).map { "$bookUrl/$it.mp3" }).mapIndexed { index, url ->
        Chapter(
          id = ChapterId(url),
          name = "Chapter ${index + 1}",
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
      bookId: BookId? = null,
    ) {
      val book = bookRepository.all().single { bookId == null || it.id == bookId }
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
