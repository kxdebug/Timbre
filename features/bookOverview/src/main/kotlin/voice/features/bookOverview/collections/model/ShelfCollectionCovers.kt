package voice.features.bookOverview.collections.model

import android.annotation.SuppressLint
import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import voice.core.logging.api.Logger
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.math.roundToInt

internal class ShelfCollectionCovers(private val application: Application) {

  private val directory get() = File(application.filesDir, "shelf-collection-covers")

  fun file(name: String?): File? = name?.takeIf(COVER_NAME::matches)?.let { File(directory, it) }

  fun delete(name: String?) {
    file(name)?.let { cover ->
      if (!cover.delete() && cover.exists()) Logger.w("Could not delete an unused shelf collection cover")
    }
  }

  suspend fun copy(uri: Uri): File {
    require(uri.scheme == "content" || uri.scheme == "file") { "Invalid cover URI" }
    val directory = directory
    if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Could not create the collection cover directory")
    val source = File.createTempFile("incoming-", ".tmp", directory)
    val result = File(directory, "${UUID.randomUUID()}.png")
    var completed = false
    try {
      copySource(uri, source)
      writeThumbnail(source, result)
      completed = true
      return result
    } finally {
      if (!source.delete() && source.exists()) Logger.w("Could not delete a temporary shelf collection cover")
      if (!completed) delete(result.name)
    }
  }

  private suspend fun copySource(
    uri: Uri,
    target: File,
  ) {
    val stream = application.contentResolver.openInputStream(uri) ?: throw IOException("Could not open the selected cover")
    stream.use { input ->
      target.outputStream().buffered().use { output ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0
        while (true) {
          currentCoroutineContext().ensureActive()
          val count = input.read(buffer, 0, minOf(buffer.size, MAX_SOURCE_BYTES - total + 1))
          if (count < 0) break
          if (count == 0) throw IOException("Could not read the selected cover")
          total += count
          require(total <= MAX_SOURCE_BYTES) { "Cover is larger than 16 MiB" }
          output.write(buffer, 0, count)
        }
      }
    }
  }

  // The KTX scale() would only wrap this same call; not worth a dependency.
  @SuppressLint("UseKtx")
  private fun writeThumbnail(
    source: File,
    target: File,
  ) {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    val _ = BitmapFactory.decodeFile(source.path, bounds)
    require(bounds.outWidth in 1..MAX_SOURCE_EDGE && bounds.outHeight in 1..MAX_SOURCE_EDGE) {
      "Invalid collection cover image"
    }
    var sampleSize = 1
    val edge = maxOf(bounds.outWidth, bounds.outHeight)
    while (edge / (sampleSize * 2) >= MAX_COVER_EDGE) sampleSize *= 2

    val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    val decoded = requireNotNull(BitmapFactory.decodeFile(source.path, options)) { "Invalid collection cover image" }
    try {
      val decodedEdge = maxOf(decoded.width, decoded.height)
      val thumbnail = if (decodedEdge > MAX_COVER_EDGE) {
        val scale = MAX_COVER_EDGE.toDouble() / decodedEdge
        Bitmap.createScaledBitmap(
          decoded,
          (decoded.width * scale).roundToInt().coerceAtLeast(1),
          (decoded.height * scale).roundToInt().coerceAtLeast(1),
          true,
        )
      } else {
        decoded
      }
      try {
        target.outputStream().buffered().use { output ->
          if (!thumbnail.compress(Bitmap.CompressFormat.PNG, 100, output)) {
            throw IOException("Could not write the collection cover")
          }
        }
      } finally {
        if (thumbnail !== decoded) thumbnail.recycle()
      }
    } finally {
      decoded.recycle()
    }
  }

  private companion object {
    const val MAX_COVER_EDGE = 512
    const val MAX_SOURCE_EDGE = 65_535
    const val MAX_SOURCE_BYTES = 16 * 1024 * 1024
    val COVER_NAME = Regex("[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}\\.png")
  }
}
