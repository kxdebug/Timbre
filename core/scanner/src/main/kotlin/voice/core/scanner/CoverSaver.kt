package voice.core.scanner

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import androidx.core.graphics.scale
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import voice.core.data.BookId
import voice.core.data.repo.BookRepository
import voice.core.logging.api.Logger
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import kotlin.math.max
import kotlin.uuid.Uuid

/**
 * Marker file for [bookId] inside [parent]. Shared by the stores that
 * remember per-book cover facts (user-chosen covers, applied remote folder
 * pictures).
 */
internal fun coverMarkerFile(
  parent: File,
  bookId: BookId,
): File {
  val digest = MessageDigest.getInstance("SHA-1")
    .digest(bookId.value.toByteArray())
    .joinToString("") { "%02x".format(it) }
  return File(parent, digest)
}

@Inject
public class CoverSaver
internal constructor(
  private val repo: BookRepository,
  private val context: Context,
) {

  // remembers the books whose cover was chosen manually (edit cover, cover
  // from the internet), so the scan never replaces them with an automatically
  // found one
  private val userCoverMarkerDir: File by lazy {
    File(context.filesDir, "bookCoversUserChosen").also { it.mkdirs() }
  }

  // remembers the books whose cover was drawn from the book name, so a
  // streamed book can drop that placeholder later
  private val generatedCoverMarkerDir: File by lazy {
    File(context.filesDir, "bookCoversGenerated").also { it.mkdirs() }
  }

  public suspend fun save(
    bookId: BookId,
    cover: Bitmap,
    fromUser: Boolean = false,
  ) {
    val newCover = newBookCoverFile()

    try {
      withContext(Dispatchers.IO) {
        val preferredSize = 1920
        val bitmapToSave = if (max(cover.width, cover.height) > preferredSize) {
          cover.scale(preferredSize, preferredSize)
        } else {
          cover
        }
        FileOutputStream(newCover).use {
          val compressFormat = when (newCover.extension) {
            "png" -> Bitmap.CompressFormat.PNG
            "webp" -> if (Build.VERSION.SDK_INT >= 30) {
              Bitmap.CompressFormat.WEBP_LOSSLESS
            } else {
              @Suppress("DEPRECATION")
              Bitmap.CompressFormat.WEBP
            }
            else -> error("Unhandled image extension for $newCover")
          }
          if (!bitmapToSave.compress(compressFormat, 70, it)) {
            throw IOException("Could not encode cover for $bookId")
          }
          it.flush()
        }
      }
    } catch (e: Exception) {
      deleteCover(newCover)
      throw e
    }

    withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
      setBookCover(newCover, bookId)
      if (fromUser) {
        runCatching { coverMarkerFile(userCoverMarkerDir, bookId).createNewFile() }
          .onFailure { Logger.w(it, "Could not write the user cover marker for $bookId") }
      }
    }
  }

  /** Whether [bookId]'s current cover was chosen manually (never auto-replaced). */
  public fun hasUserChosenCover(bookId: BookId): Boolean {
    return coverMarkerFile(userCoverMarkerDir, bookId).exists()
  }

  /** Remembers that [bookId]'s cover was drawn from its name, not found. */
  public fun markGeneratedCover(bookId: BookId) {
    runCatching { coverMarkerFile(generatedCoverMarkerDir, bookId).createNewFile() }
      .onFailure { Logger.w(it, "Could not write the generated cover marker for $bookId") }
  }

  /** Whether [bookId]'s current cover was drawn from its name. */
  public fun hasGeneratedCover(bookId: BookId): Boolean {
    return coverMarkerFile(generatedCoverMarkerDir, bookId).exists()
  }

  public fun forgetGeneratedCover(bookId: BookId) {
    runCatching { coverMarkerFile(generatedCoverMarkerDir, bookId).delete() }
      .onFailure { Logger.w(it, "Could not delete the generated cover marker for $bookId") }
  }

  /** Removes the cover of [bookId], so the ui falls back to its placeholder. */
  public suspend fun clearCover(bookId: BookId) {
    withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
      var oldCover: File? = null
      repo.updateBook(bookId) {
        oldCover = it.cover
        it.copy(cover = null)
      }
      oldCover?.let { deleteCover(it) }
      forgetGeneratedCover(bookId)
    }
  }

  internal suspend fun newBookCoverFile(): File {
    val coversFolder = withContext(Dispatchers.IO) {
      File(context.filesDir, "bookCovers")
        .also { coverFolder -> coverFolder.mkdirs() }
    }
    return File(coversFolder, "${Uuid.random()}.png")
  }

  internal suspend fun setBookCover(
    cover: File,
    bookId: BookId,
  ) {
    withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
      var oldCover: File? = null
      try {
        oldCover = repo.get(bookId)?.content?.cover
        if (!cover.isFile || cover.length() == 0L) throw IOException("Cover is missing or empty: $cover")
        var published = false
        repo.updateBook(bookId) {
          oldCover = it.cover
          published = true
          it.copy(cover = cover)
        }
        if (!published) throw IOException("Book does not exist: $bookId")
      } catch (e: Exception) {
        if (cover != oldCover) deleteCover(cover)
        throw e
      }
      forgetGeneratedCover(bookId)
      oldCover?.takeIf { it != cover }?.let { deleteCover(it) }
    }
  }

  private suspend fun deleteCover(cover: File) {
    withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
      try {
        cover.delete()
      } catch (e: Exception) {
        Logger.w(e, "Could not delete cover $cover")
      }
    }
  }
}
