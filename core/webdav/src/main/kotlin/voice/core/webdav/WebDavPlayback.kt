package voice.core.webdav

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import voice.core.common.comparator.NaturalOrderComparator
import voice.core.data.Book
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Bookmark
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.isAudioFileName
import voice.core.data.normalizeRemoteUrl
import voice.core.data.repo.BookContentRepo
import voice.core.data.repo.BookmarkRepo
import voice.core.data.repo.ChapterRepo
import java.time.Instant
import java.util.UUID
import kotlin.uuid.Uuid

/** Builds a playlist from a single displayed directory without scanning remote audio. */
@SingleIn(AppScope::class)
@Inject
public class WebDavPlayback(
  private val library: WebDavLibrary,
  private val contentRepo: BookContentRepo,
  private val chapterRepo: ChapterRepo,
  private val bookmarkRepo: BookmarkRepo,
) {
  /**
   * The book [prepare] would write for this folder, without listing or writing
   * anything.
   *
   * The browse screen navigates first and lets the assembly finish under the
   * playback screen's loading state, so it needs the id before the assembly
   * runs. A legacy single-file entry keeps its own id.
   */
  public suspend fun bookIdFor(
    folderUrl: String,
    selectedUrl: String,
  ): BookId {
    val selectedId = ChapterId(normalizeRemoteUrl(selectedUrl))
    val legacy = contentRepo.get(BookId(selectedId.value))?.takeIf { selectedId in it.chapters }
    return legacy?.id ?: BookId(normalizeRemoteUrl(folderUrl))
  }

  public suspend fun prepare(
    serverId: String,
    folderUrl: String,
    folderName: String,
    entries: List<WebDavResource>,
    selectedUrl: String,
  ): Book = library.withStableLibrary {
    val server = requireNotNull(library.server(serverId)) { "WebDAV server no longer exists" }
    val folder = normalizeRemoteUrl(folderUrl)
    val root = normalizeRemoteUrl(server.baseUrl)
    require(folder == root || folder.startsWith("$root/"))
    val listedAudio = entries.filter {
      !it.isDirectory && it.name.isAudioFileName() &&
        normalizeRemoteUrl(it.url).substringBeforeLast('/') == folder
    }.distinctBy { normalizeRemoteUrl(it.url) }
      .sortedWith { left, right -> NaturalOrderComparator.stringComparator.compare(left.name, right.name) }
    val selectedId = ChapterId(normalizeRemoteUrl(selectedUrl))
    require(listedAudio.any { normalizeRemoteUrl(it.url) == selectedId.value }) { "Selected audio is not in this folder" }
    val legacyFile = contentRepo.get(BookId(selectedId.value))
      ?.takeIf { selectedId in it.chapters }
    val id = legacyFile?.id ?: BookId(folder)
    val audio = if (legacyFile != null) listedAudio.filter { normalizeRemoteUrl(it.url) == selectedId.value } else listedAudio
    if (legacyFile == null) {
      val source = contentRepo.all().filter { candidate ->
        val sourceUrl = normalizeRemoteUrl(candidate.id.value)
        (sourceUrl == root || sourceUrl.startsWith("$root/")) &&
          (folder == sourceUrl || folder.startsWith("$sourceUrl/")) &&
          selectedId in candidate.chapters &&
          candidate.chapters.any { normalizeRemoteUrl(it.value).substringBeforeLast('/') != sourceUrl }
      }.maxByOrNull { normalizeRemoteUrl(it.id.value).length }
      if (source != null) {
        // Finish recoverable copies before the root playlist can discard recursive chapters.
        withContext(NonCancellable) { seedDirectories(source, root) }
      }
    }
    currentCoroutineContext().ensureActive()
    val previous = legacyFile ?: contentRepo.get(id)
    val livePosition = contentRepo.positionFlow(id).first()
    val ids = audio.map { ChapterId(normalizeRemoteUrl(it.url)) }
    chapterRepo.prefetch(ids)
    val changed = mutableListOf<Chapter>()
    val chapters = audio.mapIndexed { index, entry ->
      val existing = chapterRepo.get(ids[index])
      val modified = Instant.ofEpochMilli(entry.lastModified)
      val chapter = if (existing != null && existing.fileSize == entry.contentLength && existing.fileLastModified == modified) {
        existing
      } else {
        Chapter(ids[index], entry.name.substringBeforeLast('.'), 0L, modified, entry.contentLength, emptyList())
      }
      if (chapter != existing) changed += chapter
      chapter
    }
    val position = when {
      livePosition?.chapterId == selectedId -> livePosition.positionInChapter
      livePosition != null -> 0L
      previous?.currentChapter == selectedId -> previous.positionInChapter
      else -> 0L
    }
    val content = previous?.copy(
      isActive = true,
      chapters = ids,
      currentChapter = selectedId,
      positionInChapter = position,
    ) ?: BookContent(
      id = id,
      playbackSpeed = 1F,
      skipSilence = false,
      isActive = true,
      lastPlayedAt = Instant.EPOCH,
      author = null,
      name = folderName,
      addedAt = Instant.now(),
      chapters = ids,
      currentChapter = selectedId,
      positionInChapter = position,
      cover = null,
      gain = 0F,
      genre = null,
      narrator = null,
      series = null,
      part = null,
    )
    // Persist the playlist, but leave the live seek to the player after navigation succeeds.
    // The stored row keeps a concurrently updated chapter/position; the returned Book
    // carries the chapter and position this call actually selected, which is what the
    // player has to start from.
    currentCoroutineContext().ensureActive()
    withContext(NonCancellable) {
      if (changed.isNotEmpty()) chapterRepo.putAll(changed)
      val latest = contentRepo.get(id)
      contentRepo.put(
        if (latest != null && latest.currentChapter in ids) {
          latest.copy(isActive = true, chapters = ids)
        } else {
          content
        },
      )
    }
    Book(content, chapters)
  }

  private suspend fun seedDirectories(
    source: BookContent,
    root: String,
  ) {
    val sourceUrl = normalizeRemoteUrl(source.id.value)
    val live = contentRepo.positionFlow(source.id).first()?.takeIf { it.chapterId in source.chapters }
    val current = live?.chapterId ?: source.currentChapter
    val position = live?.positionInChapter ?: source.positionInChapter
    val bookmarks = bookmarkRepo.bookmarks(source)
    source.chapters.groupBy { normalizeRemoteUrl(it.value).substringBeforeLast('/') }
      .filterKeys { parent -> parent.startsWith("$sourceUrl/") && (parent == root || parent.startsWith("$root/")) }
      .forEach { (parent, ids) ->
        val targetId = BookId(parent)
        val seed = source.copy(
          id = targetId,
          name = parent.substringAfterLast('/'),
          chapters = ids,
          currentChapter = current.takeIf { it in ids } ?: ids.first(),
          positionInChapter = if (current in ids) position else 0L,
        )
        val target = contentRepo.getOrPut(targetId) { seed }
        val existingBookmarks = bookmarkRepo.bookmarks(target).mapTo(mutableSetOf()) { it.id }
        bookmarks.filter { it.chapterId in ids && it.chapterId in target.chapters }.forEach { bookmark ->
          val copyId = Bookmark.Id(
            Uuid.parse(
              UUID.nameUUIDFromBytes("webdav-directory-bookmark:${bookmark.id.value}:$parent".toByteArray(Charsets.UTF_8)).toString(),
            ),
          )
          if (copyId !in existingBookmarks) {
            bookmarkRepo.addBookmark(bookmark.copy(id = copyId, bookId = targetId))
          }
        }
      }
  }
}
