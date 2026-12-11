package voice.core.data.repo

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import androidx.core.net.toUri
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.ChapterId
import voice.core.data.repo.internals.AppDb
import voice.core.data.repo.internals.transaction
import java.io.File

internal class LegacyStateClaimer(
  private val context: Context,
  private val appDb: AppDb,
  private val chapterRepo: ChapterRepo,
) {
  data class Claim(
    val content: BookContent,
    val previousId: BookId?,
  )

  suspend fun claim(
    id: BookId,
    chapters: List<ChapterId>,
    cachedContents: List<BookContent>,
  ): Claim? {
    val claimed = appDb.transaction {
      val persisted = appDb.bookContentDao().all()
      persisted.find { it.id == id }?.let { return@transaction Claim(it, null) }
      val root = documentPath(id.toUri()) ?: return@transaction null
      if (chapters.isEmpty() || chapters.distinct().size != chapters.size) return@transaction null
      val paths = chapters.map { documentPath(it.value.toUri()) ?: return@transaction null }
      if (paths.distinct().size != paths.size || paths.any { !isWithin(it, root) }) return@transaction null
      val byPath = paths.zip(chapters).toMap()
      val candidates = cachedContents.filter { content ->
        filePath(content.id.toUri()) == root &&
          content.chapters.size == chapters.size &&
          content.chapters.map { filePath(it.value.toUri()) }.let { legacyPaths ->
            legacyPaths.none { it == null } && legacyPaths.distinct().size == legacyPaths.size &&
              legacyPaths.toSet() == byPath.keys
          }
      }
      val legacy = candidates.singleOrNull() ?: return@transaction null
      val stored = persisted.find { it.id == legacy.id } ?: return@transaction null
      if (stored.chapters != legacy.chapters) return@transaction null
      val chapterMapping = legacy.chapters.associateWith { chapter ->
        byPath.getValue(checkNotNull(filePath(chapter.value.toUri())))
      }
      val sourceChapters = legacy.chapters.map { chapter ->
        appDb.chapterDao().chapter(chapter) ?: return@transaction null
      }
      val bookmarks = appDb.bookmarkDao().all()
      val ownedBookmarks = bookmarks.filter { it.bookId == legacy.id }
      if (ownedBookmarks.any { it.chapterId !in chapterMapping }) return@transaction null
      val migrated = legacy.copy(
        id = id,
        chapters = legacy.chapters.map { chapterMapping.getValue(it) },
        currentChapter = chapterMapping.getValue(legacy.currentChapter),
      )
      sourceChapters.forEach { chapter ->
        val targetId = chapterMapping.getValue(chapter.id)
        if (appDb.chapterDao().chapter(targetId) == null) {
          appDb.chapterDao().insert(chapter.copy(id = targetId))
        }
      }
      appDb.bookContentDao().insert(migrated)
      ownedBookmarks.forEach { bookmark ->
        appDb.bookmarkDao().addBookmark(
          bookmark.copy(bookId = id, chapterId = chapterMapping.getValue(bookmark.chapterId)),
        )
      }
      val db = appDb.openHelper.writableDatabase
      check(db.delete("content2", "id = ?", arrayOf(legacy.id.value)) == 1)
      val otherChapterIds = persisted.filter { it.id != legacy.id }.flatMapTo(mutableSetOf()) { it.chapters }
      val otherBookmarkChapters = bookmarks.filter { it.bookId != legacy.id }.mapTo(mutableSetOf()) { it.chapterId }
      legacy.chapters.filter { it !in otherChapterIds && it !in otherBookmarkChapters }.forEach {
        val _ = db.delete("chapters2", "id = ?", arrayOf(it.value))
      }
      Claim(migrated, legacy.id)
    }
    if (claimed?.previousId != null) chapterRepo.invalidateCache()
    return claimed
  }

  private fun documentPath(uri: Uri): String? {
    if (uri.scheme != "content" || uri.authority != "com.android.externalstorage.documents") return null
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
    val documentId = try {
      DocumentsContract.getDocumentId(uri)
    } catch (_: IllegalArgumentException) {
      return null
    }
    val separator = documentId.indexOf(':')
    if (separator <= 0) return null
    val volumeId = documentId.substring(0, separator)
    val relativePath = documentId.substring(separator + 1)
    if (relativePath.startsWith('/') || relativePath.split('/').any { it == "." || it == ".." }) return null
    val manager = context.getSystemService(StorageManager::class.java) ?: return null
    val volume = manager.storageVolumes.filter {
      if (volumeId == "primary") it.isPrimary else !it.isPrimary && it.uuid.equals(volumeId, ignoreCase = true)
    }.singleOrNull() ?: return null
    val directory = volume.directory?.canonicalFile ?: return null
    val path = File(directory, relativePath).canonicalPath
    return path.takeIf { isWithin(it, directory.path) }
  }

  private fun filePath(uri: Uri): String? {
    if (uri.scheme != "file" || !uri.authority.isNullOrEmpty() || uri.query != null || uri.fragment != null) return null
    val path = uri.path ?: return null
    return File(path).takeIf { it.isAbsolute }?.canonicalPath
  }

  private fun isWithin(
    path: String,
    root: String,
  ): Boolean = path == root || path.startsWith("$root/")
}
