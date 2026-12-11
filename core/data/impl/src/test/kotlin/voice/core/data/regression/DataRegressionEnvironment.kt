package voice.core.data.regression

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.backup.BookmarkBackupContributor
import voice.core.data.backup.ShelfBackupContributor
import voice.core.data.repo.BookContentRepoImpl
import voice.core.data.repo.BookRepositoryImpl
import voice.core.data.repo.BookmarkRepoImpl
import voice.core.data.repo.ChapterRepoImpl
import voice.core.data.repo.internals.AppDb
import voice.core.data.repo.internals.dao.BookContentDao
import java.io.Closeable
import java.time.Instant
import java.util.concurrent.Executor

internal class DataRegressionEnvironment(decorateContentDao: (BookContentDao) -> BookContentDao = { it }) : Closeable {

  private val directExecutor = Executor { it.run() }
  val db: AppDb = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDb::class.java)
    .allowMainThreadQueries()
    .setQueryExecutor(directExecutor)
    .setTransactionExecutor(directExecutor)
    .build()
  val contentRepo = BookContentRepoImpl(decorateContentDao(db.bookContentDao()))
  val chapterRepo = ChapterRepoImpl(db.chapterDao())
  val bookRepo = BookRepositoryImpl(chapterRepo, contentRepo)
  val bookmarkRepo = BookmarkRepoImpl(db.bookmarkDao(), db)
  val bookmarkContributor: ShelfBackupContributor = BookmarkBackupContributor(bookmarkRepo, bookRepo)

  suspend fun putBook(
    id: String,
    chapterUris: List<String> = listOf("$id/1.mp3"),
    durationMs: Long = 60_000L,
    positionMs: Long = 0L,
    isActive: Boolean = true,
    name: String = "Book",
  ): BookContent {
    val chapters = chapterUris.mapIndexed { index, uri ->
      Chapter(
        id = ChapterId(uri),
        name = "Chapter ${index + 1}",
        duration = durationMs,
        fileLastModified = Instant.EPOCH,
        fileSize = 1L,
        markData = emptyList(),
      )
    }
    chapterRepo.putAll(chapters)
    val content = BookContent(
      id = BookId(id),
      playbackSpeed = 1F,
      skipSilence = false,
      isActive = isActive,
      lastPlayedAt = Instant.EPOCH,
      author = null,
      name = name,
      addedAt = Instant.EPOCH,
      chapters = chapters.map { it.id },
      currentChapter = chapters.first().id,
      positionInChapter = positionMs,
      cover = null,
      gain = 0F,
      genre = null,
      narrator = null,
      series = null,
      part = null,
    )
    contentRepo.put(content)
    return content
  }

  override fun close() {
    db.close()
  }
}
