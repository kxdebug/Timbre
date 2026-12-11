package voice.core.cloudDrive

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import voice.core.common.comparator.NaturalOrderComparator
import voice.core.data.Book
import voice.core.data.BookContent
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.isAudioFileName
import voice.core.data.repo.BookContentRepo
import voice.core.data.repo.ChapterRepo
import java.time.Instant

@SingleIn(AppScope::class)
@Inject
public class CloudDrivePlayback(
  private val library: CloudDriveLibrary,
  private val contentRepo: BookContentRepo,
  private val chapterRepo: ChapterRepo,
) {
  private val mutex = Mutex()

  public suspend fun prepare(
    accountId: String,
    folder: CloudDriveEntry,
    entries: List<CloudDriveEntry>,
    selected: CloudDriveEntry,
  ): Book = mutex.withLock {
    require(folder.isDirectory)
    val audio = entries.filter { !it.isDirectory && it.name.isAudioFileName() }.distinctBy { it.id }
      .sortedWith { left, right -> NaturalOrderComparator.stringComparator.compare(left.name, right.name) }
    require(audio.any { it.id == selected.id }) { "Selected audio is not in this folder" }
    val id = library.bookId(accountId, folder.id)
    val selectedId = ChapterId(library.bookId(accountId, selected.id).value)
    val previous = contentRepo.get(id)
    val livePosition = contentRepo.positionFlow(id).first()
    val chapterIds = audio.map { ChapterId(library.bookId(accountId, it.id).value) }
    chapterRepo.prefetch(chapterIds)
    val changed = mutableListOf<Chapter>()
    val chapters = audio.mapIndexed { index, entry ->
      val chapterId = chapterIds[index]
      val existing = chapterRepo.get(chapterId)
      val modified = Instant.ofEpochMilli(entry.modifiedAt)
      val chapter = if (existing != null && existing.fileSize == entry.size && existing.fileLastModified == modified) {
        existing.copy(name = entry.name.substringBeforeLast('.'))
      } else {
        Chapter(chapterId, entry.name.substringBeforeLast('.'), 0L, modified, entry.size, emptyList())
      }
      if (chapter != existing) changed += chapter
      chapter
    }
    val ids = chapters.map { it.id }
    val content = previous?.copy(
      name = folder.name,
      isActive = true,
      chapters = ids,
      currentChapter = selectedId,
      positionInChapter = when {
        livePosition?.chapterId == selectedId -> livePosition.positionInChapter
        livePosition != null -> 0L
        previous.currentChapter == selectedId -> previous.positionInChapter
        else -> 0L
      },
    ) ?: BookContent(
      id = id,
      playbackSpeed = 1F,
      skipSilence = false,
      isActive = true,
      lastPlayedAt = Instant.EPOCH,
      author = null,
      name = folder.name,
      addedAt = Instant.now(),
      chapters = ids,
      currentChapter = selectedId,
      positionInChapter = 0L,
      cover = null,
      gain = 0F,
      genre = null,
      narrator = null,
      series = null,
      part = null,
    )
    // Preparation must not commit the requested seek: navigation can still cancel.
    // The player commits that position only after it takes over and seeks.
    withContext(NonCancellable) {
      if (changed.isNotEmpty()) chapterRepo.putAll(changed)
      val latest = contentRepo.get(id)
      val stored = if (latest != null && latest.currentChapter in ids) {
        latest.copy(name = folder.name, isActive = true, chapters = ids)
      } else {
        content
      }
      contentRepo.put(stored)
    }
    Book(content, chapters)
  }
}
