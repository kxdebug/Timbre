package voice.core.scanner.matroska

import android.content.Context
import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import voice.core.webdav.WebDavDataSourceFactory
import java.io.EOFException
import java.nio.ByteBuffer

internal interface SeekableMatroskaDataSource :
  org.ebml.io.DataSource,
  AutoCloseable

internal fun matroskaDataSource(
  context: Context,
  uri: Uri,
  factory: WebDavDataSourceFactory,
): SeekableMatroskaDataSource = if (uri.scheme == "http" || uri.scheme == "https") {
  Media3SeekableDataSource(factory.createDataSource(), uri)
} else {
  SafSeekableDataSource(context.contentResolver, uri)
}

internal class Media3SeekableDataSource(
  private val source: DataSource,
  private val uri: Uri,
) : SeekableMatroskaDataSource {
  private val buffer = ByteArray(64 * 1024)
  private var bufferStart = 0L
  private var bufferLength = 0
  private var position = 0L
  private var sourcePosition = 0L
  private var closed = false
  private val sourceLength = try {
    source.open(DataSpec(uri)).also {
      require(it >= 0) { "Cannot determine Matroska source length for $uri" }
    }
  } catch (e: Exception) {
    source.close()
    throw MatroskaParseException("Cannot open Matroska source: $uri", e)
  }

  override fun length(): Long = sourceLength

  override fun getFilePointer(): Long = if (closed) -1 else position

  override fun isSeekable(): Boolean = !closed

  override fun seek(pos: Long): Long {
    if (closed || pos < 0 || pos > sourceLength) return -1
    position = pos
    return position
  }

  override fun skip(offset: Long): Long {
    if (closed) return 0
    val previous = position
    position = if (offset >= 0) {
      position + minOf(offset, sourceLength - position)
    } else {
      position + maxOf(offset, -position)
    }
    return position - previous
  }

  override fun readByte(): Byte {
    check(!closed) { "DataSource is closed" }
    if (!ensureBuffered()) throw MatroskaParseException("Truncated Matroska source", EOFException())
    return buffer[(position++ - bufferStart).toInt()]
  }

  override fun read(buff: ByteBuffer): Int {
    if (closed) return -1
    if (!buff.hasRemaining()) return 0
    var total = 0
    while (buff.hasRemaining() && ensureBuffered()) {
      val offset = (position - bufferStart).toInt()
      val count = minOf(buff.remaining(), bufferLength - offset)
      buff.put(buffer, offset, count)
      position += count
      total += count
    }
    return if (total == 0) -1 else total
  }

  private fun ensureBuffered(): Boolean {
    if (position >= sourceLength) return false
    if (position >= bufferStart && position < bufferStart + bufferLength) return true
    try {
      if (sourcePosition != position) {
        source.close()
        source.open(DataSpec.Builder().setUri(uri).setPosition(position).build())
        sourcePosition = position
      }
      bufferStart = position
      bufferLength = source.read(buffer, 0, minOf(buffer.size.toLong(), sourceLength - position).toInt())
      if (bufferLength <= 0) throw EOFException("Truncated Matroska source at $position of $sourceLength bytes")
      sourcePosition += bufferLength
      return true
    } catch (e: Exception) {
      throw MatroskaParseException("Could not read Matroska source: $uri", e)
    }
  }

  override fun close() {
    if (!closed) {
      closed = true
      source.close()
    }
  }
}
