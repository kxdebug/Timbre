package voice.features.bookOverview.collections.model

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import voice.core.data.BookId
import voice.core.data.folders.AudiobookFolders
import voice.core.data.folders.FolderType
import voice.core.data.folders.ShelfFolderImporter
import voice.core.data.folders.folderDocumentId
import voice.core.data.folders.toRegisteredFolderDocumentUri
import voice.core.data.isAudioFileName
import voice.core.logging.api.Logger
import voice.core.scanner.MediaScanTrigger
import voice.features.bookOverview.R

/**
 * The picked folder holds no audio. Registering it would create a shelf entry
 * the scan never fills, so the import is refused instead.
 */
internal class EmptyLocalFolderException : Exception("The picked folder holds no audio")

/**
 * Every book of the picked folder is already registered, so importing it again
 * would only add duplicates.
 */
internal class AlreadyRegisteredException : Exception("The picked folder is already on the shelf")

/**
 * What a picked folder turned out to be, so the shelf can say what happened.
 *
 * @property folderName the bookshelf folder the books landed in, or null when a
 *   single book went straight to the main shelf.
 * @property bookCount how many books the folder held.
 */
data class LocalFolderImport(
  val folderName: String?,
  val bookCount: Int,
)

/**
 * Imports a folder of the device into the bookshelf.
 *
 * A registered folder is exactly one book, so a folder that holds several books
 * must never be registered itself: its sub folders would all end up as chapters
 * of a single merged book. The picked folder is inspected first and registered
 * as what it actually is:
 *
 * - a book of its own (audio files directly inside, or one chapter folder)
 *   becomes one book,
 * - a container of two or more book folders registers each folder as its own
 *   book and files them into a single bookshelf folder.
 */
@Inject
@SingleIn(AppScope::class)
class ShelfLocalFolderImporter(
  private val application: Application,
  private val audiobookFolders: AudiobookFolders,
  private val shelfFolderImporter: ShelfFolderImporter,
  private val mediaScanTrigger: MediaScanTrigger,
) {

  suspend fun import(
    treeUri: Uri,
    requestedName: String,
  ): LocalFolderImport {
    // Listing works on the grant the picker just handed out, so a folder that
    // turns out to be unusable costs no persisted permission: Android caps those
    // at 128 per app, and refusing them would eventually break every import.
    val bookRoots = bookRootsIn(treeUri)
    // The same folder can be picked as a child of an imported parent and on its
    // own. Its two uris differ but point at the same audio, so registering it
    // again would put a second copy of the book on the shelf with its own
    // playback progress.
    val registered = registeredFolderIds()
    if (bookRoots.any { root -> runCatching { root.folderDocumentId() }.getOrNull() in registered }) {
      throw AlreadyRegisteredException()
    }
    // Only the picked tree can be persisted; a child document uri cannot. The
    // children registered below stay readable through this tree permission, so
    // it has to be taken even when the tree itself is never registered.
    takePersistablePermission(treeUri)
    val typedName = requestedName.trim().takeIf { isValidShelfCollectionName(it) }
    val folderName = when {
      typedName != null -> typedName
      // several books only make sense inside a folder; one book stands alone
      bookRoots.size > 1 -> folderNameOf(treeUri)
      else -> null
    }
    if (folderName == null) {
      audiobookFolders.add(bookRoots.single(), FolderType.SingleFolder)
      mediaScanTrigger.scan(restartIfScanning = true)
      return LocalFolderImport(folderName = null, bookCount = 1)
    }

    val bookIds = bookRoots.map { BookId(it.toRegisteredFolderDocumentUri()) }
    // Registering inside the import keeps a source from ever existing without
    // the folder that is supposed to hold its books.
    shelfFolderImporter.importBooks(folderName, bookIds) {
      bookRoots.forEach { audiobookFolders.add(it, FolderType.SingleFolder) }
    }
    mediaScanTrigger.scan(restartIfScanning = true)
    return LocalFolderImport(folderName = folderName, bookCount = bookRoots.size)
  }

  /**
   * The folders that are books on their own.
   *
   * Audio files directly inside make the picked folder the book itself, which
   * also covers a book whose chapters sit in sub folders. Only two or more sub
   * folders that each hold audio are read as separate books: a single one is a
   * chapter folder of the book above it, not a book of its own.
   *
   * A folder without any audio is refused: registering it would add an entry the
   * scan never fills with chapters, leaving a folder that no book can ever be
   * removed from.
   */
  private suspend fun bookRootsIn(treeUri: Uri): List<Uri> = withContext(Dispatchers.IO) {
    val root = runCatching { DocumentFile.fromTreeUri(application, treeUri) }.getOrNull()
      ?: throw EmptyLocalFolderException()
    if (!containsAudio(root, depth = 0)) throw EmptyLocalFolderException()
    val children = runCatching { root.listFiles().toList() }.getOrDefault(emptyList())
    if (children.any { it.isFile && it.name.orEmpty().isAudioFileName() }) {
      return@withContext listOf(treeUri)
    }
    val bookFolders = children.filter { child ->
      child.isDirectory && containsAudio(child, depth = 0)
    }
    if (bookFolders.size >= 2) bookFolders.map { it.uri } else listOf(treeUri)
  }

  private fun containsAudio(
    folder: DocumentFile,
    depth: Int,
  ): Boolean {
    if (depth > MAX_FOLDER_DEPTH) return false
    val children = runCatching { folder.listFiles().toList() }.getOrDefault(emptyList())
    return children.any { child ->
      when {
        child.isFile -> child.name.orEmpty().isAudioFileName()
        child.isDirectory -> containsAudio(child, depth + 1)
        else -> false
      }
    }
  }

  private suspend fun registeredFolderIds(): Set<String> {
    return audiobookFolders.snapshot().first().registeredUris.values
      .flatten()
      .mapNotNull { uri -> runCatching { uri.folderDocumentId() }.getOrNull() }
      .toSet()
  }

  /**
   * Keeps access to the picked folder across restarts. A provider that refuses
   * is not fatal: the books simply stop resolving once the grant expires, which
   * the shelf already reports as an unreachable folder.
   */
  private fun takePersistablePermission(treeUri: Uri) {
    try {
      application.contentResolver.takePersistableUriPermission(
        treeUri,
        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
      )
    } catch (e: SecurityException) {
      Logger.w(e, "Could not take uri permission for $treeUri")
    }
  }

  /**
   * The picked folder's own name, made fit for a bookshelf folder. A name the
   * provider cannot read falls back to a fixed one instead of failing the import.
   */
  private suspend fun folderNameOf(treeUri: Uri): String = withContext(Dispatchers.IO) {
    val read = runCatching { DocumentFile.fromTreeUri(application, treeUri)?.name }.getOrNull().orEmpty()
    read
      .filterNot { it.isISOControl() || it == '\u2028' || it == '\u2029' }
      .trim()
      .take(SHELF_COLLECTION_NAME_MAX_LENGTH)
      .ifBlank { application.getString(R.string.shelf_collection_imported_default_name) }
  }

  private companion object {
    /** Deep enough for author/book/disc layouts, shallow enough to stay cheap. */
    const val MAX_FOLDER_DEPTH = 4
  }
}
