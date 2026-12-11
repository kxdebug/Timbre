package voice.core.cloudDrive

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit

public class CloudDriveDataSourceException(
  message: String,
  public val retryable: Boolean = false,
) : IOException(message)

@Inject
public class CloudDriveDataSourceFactory(
  private val library: CloudDriveLibrary,
  @CloudDriveHttpClient private val client: OkHttpClient,
) : DataSource.Factory {
  override fun createDataSource(): DataSource = CloudDriveDataSource(client) { uri, refresh ->
    library.resolve(uri, forceRefresh = refresh)
  }
}

internal class CloudDriveDataSource(
  client: OkHttpClient = OkHttpClient(),
  private val resolve: suspend (Uri, Boolean) -> CloudDriveStream,
) : BaseDataSource(true) {
  private val client = client.newBuilder()
    .followRedirects(false)
    .followSslRedirects(false)
    .retryOnConnectionFailure(false)
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .build()

  @Volatile private var call: Call? = null
  private var response: Response? = null
  private var input: InputStream? = null
  private var logicalUri: Uri? = null
  private var remaining = C.LENGTH_UNSET.toLong()
  private var opened = false

  override fun open(dataSpec: DataSpec): Long {
    close()
    if (CloudDriveUri.parse(dataSpec.uri) == null) throw IOException("Invalid cloud drive file")
    logicalUri = dataSpec.uri
    transferInitializing(dataSpec)
    try {
      var refreshed = false
      while (true) {
        val stream = try {
          runBlocking { resolve(dataSpec.uri, refreshed) }
        } catch (error: Exception) {
          throw CloudDriveDataSourceException(
            "Cloud drive link could not be resolved; sign in or retry",
            retryable = when (error) {
              is CloudDriveRequestException -> error.retryable
              is java.net.SocketException, is java.io.InterruptedIOException -> true
              else -> false
            },
          )
        }
        val request = Request.Builder().url(stream.url)
        stream.headers.forEach { (name, value) -> request.header(name, value) }
        dataSpec.httpRequestHeaders.forEach { (name, value) ->
          if (!name.equals("Cookie", true) && !name.equals("Authorization", true)) request.header(name, value)
        }
        request.header("Accept-Encoding", "identity")
        if (dataSpec.position != 0L || dataSpec.length != C.LENGTH_UNSET.toLong()) {
          val end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
            ""
          } else {
            (dataSpec.position + dataSpec.length - 1).toString()
          }
          request.header("Range", "bytes=${dataSpec.position}-$end")
        }
        val activeCall = client.newCall(request.get().build())
        call = activeCall
        val result = activeCall.execute()
        response = result
        if (result.code in setOf(401, 403) && !refreshed) {
          result.close()
          response = null
          refreshed = true
          continue
        }
        if (!result.isSuccessful) {
          throw CloudDriveDataSourceException(
            "Cloud drive media request failed (HTTP ${result.code})",
            retryable = result.code == 408 || result.code in 500..599,
          )
        }
        if (result.code == 206) {
          val range = result.header("Content-Range")?.let { RANGE.matchEntire(it) }
            ?: throw CloudDriveDataSourceException("Cloud drive returned an invalid byte range")
          val start = range.groupValues[1].toLongOrNull()
          val end = range.groupValues[2].toLongOrNull()
          if (start != dataSpec.position || end == null || end < start) {
            throw CloudDriveDataSourceException("Cloud drive returned the wrong byte range")
          }
          remaining = end - start + 1
        } else {
          if (dataSpec.position > 0L) throw CloudDriveDataSourceException("Cloud drive does not support seeking this file")
          remaining = result.body.contentLength()
        }
        if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
          remaining = if (remaining < 0) dataSpec.length else minOf(remaining, dataSpec.length)
        }
        input = result.body.byteStream()
        opened = true
        transferStarted(dataSpec)
        return remaining
      }
    } catch (error: Exception) {
      close()
      if (error is CloudDriveDataSourceException) throw error
      // Network exceptions can include signed URLs; do not expose them to the player log.
      throw CloudDriveDataSourceException("Cloud drive media could not be opened", retryable = error.isTransient())
    }
  }

  override fun read(
    buffer: ByteArray,
    offset: Int,
    length: Int,
  ): Int {
    if (length == 0) return 0
    if (remaining == 0L) return C.RESULT_END_OF_INPUT
    val stream = input ?: throw CloudDriveDataSourceException("Cloud drive media is not open")
    val requested = if (remaining < 0) length else minOf(remaining, length.toLong()).toInt()
    val count = try {
      stream.read(buffer, offset, requested)
    } catch (_: IOException) {
      throw CloudDriveDataSourceException("Cloud drive media read failed", retryable = true)
    }
    if (count == -1) {
      if (remaining > 0L) throw EOFException("Cloud drive media ended before the requested bytes")
      return C.RESULT_END_OF_INPUT
    }
    if (remaining >= 0) remaining -= count
    bytesTransferred(count)
    return count
  }

  override fun getUri(): Uri? = logicalUri

  // The player logs response headers on failures, so credentials must not be
  // part of what it sees.
  override fun getResponseHeaders(): Map<String, List<String>> = response?.headers?.toMultimap()
    ?.filterKeys { !it.equals("Set-Cookie", true) && !it.equals("Authorization", true) }
    .orEmpty()

  override fun close() {
    call?.cancel()
    call = null
    try {
      input?.close()
    } catch (_: IOException) {
      // The response is closed below even if closing the stream fails.
    }
    input = null
    response?.close()
    response = null
    logicalUri = null
    remaining = C.LENGTH_UNSET.toLong()
    if (opened) {
      opened = false
      transferEnded()
    }
  }

  private companion object {
    val RANGE = Regex("bytes (\\d+)-(\\d+)/(?:\\d+|\\*)")

    /**
     * Only connection level failures are worth another attempt. Everything else
     * - a malformed range, a rejected link, a bug - fails the same way on a
     * retry, and marking it retryable made the player hammer a dead request.
     */
    fun Throwable.isTransient(): Boolean = when (this) {
      is java.net.SocketException,
      is java.net.UnknownHostException,
      is java.io.InterruptedIOException,
      is java.io.EOFException,
      -> true
      else -> false
    }
  }
}
