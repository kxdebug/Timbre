package voice.core.scanner

import android.content.Context
import android.graphics.BitmapFactory
import androidx.documentfile.provider.DocumentFile
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import voice.core.common.PlaybackIoGate
import voice.core.data.Book
import voice.core.data.BookId
import voice.core.data.isRemoteSource
import voice.core.data.toUri
import voice.core.logging.api.Logger
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

@Inject
internal class CoverScanner(
  private val context: Context,
  private val coverSaver: CoverSaver,
  private val coverExtractor: CoverExtractor,
  private val coverGenerator: CoverGenerator,
  private val playbackIoGate: PlaybackIoGate,
  @MediaAnalysisSemaphore private val semaphore: Semaphore,
) {

  // remembers books that have no cover anywhere, so we don't re-extract the
  // first chapters on every single scan
  private val markerDir: File by lazy {
    File(context.filesDir, "bookCoversNoArt").also { it.mkdirs() }
  }

  suspend fun scan(books: List<Book>) {
    coroutineScope {
      books
        .filterNot { it.id.isRemoteSource() }
        .map { book ->
          async(Dispatchers.IO) {
            // cover lookup reads the audio files as well, so it waits for
            // playback before it takes an io slot
            playbackIoGate.withScannerIoSlot(semaphore) {
              try {
                findCoverForBook(book)
              } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
              } catch (e: Exception) {
                Logger.w(e, "Error while finding a cover for ${book.id}")
              }
            }
          }
        }
        .joinAll()
    }
  }

  private suspend fun findCoverForBook(book: Book) {
    if (coverSaver.hasUserChosenCover(book.id)) return
    val coverFile = book.content.cover
    if (coverFile != null && coverFile.exists() && !coverSaver.hasGeneratedCover(book.id)) {
      // a drawn placeholder remembers itself through the marker, so a picture
      // dropped into the folder later can still replace it. A real cover -
      // chosen by the user or extracted from the audio - has no marker and is
      // never touched again.
      val marker = markerFile(book)
      if (!marker.exists()) {
        return
      }
      if (findAndSaveCoverFromDisc(book)) {
        runCatching { marker.delete() }
          .onFailure { Logger.w(it, "Could not delete the no-cover marker for ${book.id}") }
      }
      return
    }

    // a picture next to the audio files is the cheapest source, and the one
    // worth re-checking on every scan: dropping an image into the folder later
    // still replaces the drawn placeholder, marker or not
    val foundOnDisc = findAndSaveCoverFromDisc(book)
    if (foundOnDisc) {
      runCatching { markerFile(book).delete() }
        .onFailure { Logger.w(it, "Could not delete the no-cover marker for ${book.id}") }
      return
    }

    val marker = markerFile(book)
    if (marker.exists()) {
      // the audio files were searched for artwork before and contain none.
      // The book still shouldn't sit on the shelf without a cover, so one is
      // drawn from its name.
      if (coverFile?.exists() != true) generateCover(book)
      return
    }

    val foundEmbedded = scanForEmbeddedCover(book)
    if (!foundEmbedded) {
      // Neither on the disc nor embedded: draw one from the book name so the
      // shelf shows a cover instead of an empty placeholder. The marker keeps
      // the next scan from searching the files again.
      if (coverFile?.exists() != true) generateCover(book)
      runCatching { marker.createNewFile() }
        .onFailure { Logger.w(it, "Could not write no-cover marker for ${book.id}") }
    }
  }

  private suspend fun generateCover(book: Book) {
    val bookName = book.content.name
    if (bookName.isBlank()) {
      return
    }
    runCatching {
      coverSaver.save(book.id, coverGenerator.create(bookName))
      coverSaver.markGeneratedCover(book.id)
    }.onSuccess {
      Logger.i("Generated a cover for ${book.id}")
    }.onFailure {
      Logger.w(it, "Could not generate a cover for ${book.id}")
    }
  }

  // The marker of a book is a digest over all of its chapters, and every cover
  // pass asked for it again: once at every scan, and every few seconds while
  // an import runs (a book with thousands of chapters re-hashed its whole list
  // each time). The repository hands out the same Book instance as long as
  // neither its content nor its chapters changed, so the instance is a safe
  // key for the digest it produced.
  private val markerCache = ConcurrentHashMap<BookId, Pair<Book, File>>()

  private fun markerFile(book: Book): File {
    markerCache[book.id]?.let { (cachedBook, file) ->
      if (cachedBook === book) return file
    }
    val digestInput = buildString {
      append("embedded-cover-v2|")
      append(book.id.value)
      book.chapters.forEach { chapter ->
        append(chapter.id.value)
        append('|')
        append(chapter.fileLastModified)
        append('|')
        append(chapter.fileSize)
        append(';')
      }
    }
    val digest = MessageDigest.getInstance("SHA-1")
      .digest(digestInput.toByteArray())
      .joinToString("") { "%02x".format(it) }
    return File(markerDir, digest).also { marker ->
      markerCache[book.id] = book to marker
    }
  }

  private suspend fun findAndSaveCoverFromDisc(book: Book): Boolean = withContext(Dispatchers.IO) {
    val documentFile = try {
      DocumentFile.fromTreeUri(context, book.id.toUri())
    } catch (_: IllegalArgumentException) {
      null
    } ?: return@withContext false

    if (!documentFile.isDirectory) {
      return@withContext false
    }

    // several pictures in the folder are equally good, so one is drawn at
    // random. Candidates the platform cannot decode are skipped, so a file in
    // an exotic format doesn't end up as a cover just because it was drawn.
    documentFile
      .listFiles()
      .filter { it.isFile && it.canRead() && it.isSupportedImage() }
      .shuffled()
      .forEach { candidate ->
        if (!candidate.isDecodable()) return@forEach
        val coverFile = coverSaver.newBookCoverFile()
        val worked = try {
          context.contentResolver.openInputStream(candidate.uri)?.use { input ->
            coverFile.outputStream().use { output ->
              input.copyTo(output)
            }
          }
          true
        } catch (e: IOException) {
          Logger.w(e, "Error while copying the cover from ${candidate.uri}")
          false
        } catch (e: IllegalStateException) {
          // On some Samsung Devices, openInputStream throws this exception, though it should not.
          Logger.w(e, "Error while copying the cover from ${candidate.uri}")
          false
        }
        if (worked) {
          coverSaver.setBookCover(coverFile, book.id)
          return@withContext true
        }
      }

    false
  }

  // Formats BitmapFactory can decode.
  private fun DocumentFile.isSupportedImage(): Boolean {
    val type = type
    if (type != null) {
      // vector graphics cannot be decoded to a bitmap
      if (type.equals("image/svg+xml", ignoreCase = true)) return false
      if (type.startsWith("image/")) return true
    }
    // some providers report no mime type at all, the extension is all there is
    return name?.isSupportedImageFileName() == true
  }

  private fun DocumentFile.isDecodable(): Boolean {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    val decoded = runCatching {
      context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    }
    return decoded.isSuccess && options.outWidth > 0 && options.outHeight > 0
  }

  private suspend fun scanForEmbeddedCover(book: Book): Boolean {
    val coverFile = coverSaver.newBookCoverFile()
    var applied = false
    var failure: Exception? = null
    try {
      for (chapter in book.chapters.take(5)) {
        try {
          val success = coverExtractor.extractCover(
            input = chapter.id.toUri(),
            outputFile = coverFile,
          )
          if (success && coverFile.exists() && coverFile.length() > 0) {
            withContext(kotlinx.coroutines.NonCancellable) {
              coverSaver.setBookCover(coverFile, bookId = book.id)
              applied = true
            }
            return true
          }
        } catch (e: kotlinx.coroutines.CancellationException) {
          throw e
        } catch (e: Exception) {
          failure = e
          Logger.w(e, "Could not extract the cover from ${chapter.id}")
        }
      }
      failure?.let { throw it }
      return false
    } finally {
      if (!applied) {
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
          coverFile.delete()
        }
      }
    }
  }
}
