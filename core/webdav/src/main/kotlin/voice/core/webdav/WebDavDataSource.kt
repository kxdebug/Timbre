package voice.core.webdav

import android.app.Application
import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import okhttp3.Call
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException

/**
 * Data source factory that injects WebDAV credentials into remote requests.
 *
 * Local content continues to use Media3's DefaultDataSource. Remote content is
 * opened through the WebDavClient's OkHttp client so a Digest challenge can be
 * answered by the same authenticator as PROPFIND and probe requests.
 */
@SingleIn(AppScope::class)
@Inject
public class WebDavDataSourceFactory internal constructor(
  private val resolver: WebDavCredentialResolver,
  private val client: WebDavClient,
  context: Application,
) : DataSource.Factory {

  private val delegateFactory: DefaultDataSource.Factory = DefaultDataSource.Factory(
    context,
    DefaultHttpDataSource.Factory()
      .setAllowCrossProtocolRedirects(true)
      .setConnectTimeoutMs(CONNECT_TIMEOUT_MS)
      .setReadTimeoutMs(READ_TIMEOUT_MS),
  )

  /** Playback path. */
  override fun createDataSource(): DataSource {
    return WebDavDataSource(resolver, client, delegateFactory)
  }

  private companion object {
    const val CONNECT_TIMEOUT_MS = 10_000
    const val READ_TIMEOUT_MS = 30_000
  }
}

internal class WebDavDataSource(
  private val resolver: WebDavCredentialResolver,
  private val client: WebDavClient,
  private val delegateFactory: DataSource.Factory,
) : DataSource {

  private val lock = Any()
  private val listeners = mutableListOf<TransferListener>()
  private var transfer: Transfer? = null

  override fun addTransferListener(transferListener: TransferListener) {
    val source = synchronized(lock) {
      listeners += transferListener
      transfer?.delegate
    }
    source?.addTransferListener(transferListener)
  }

  override fun open(dataSpec: DataSpec): Long {
    val opening = Transfer()
    val previous = synchronized(lock) {
      transfer.also { transfer = opening }
    }
    try {
      closeTransfer(previous)
      return open(opening, dataSpec)
    } catch (error: Throwable) {
      synchronized(lock) {
        if (transfer === opening) transfer = null
      }
      closeTransfer(opening)
      throw error
    }
  }

  private fun open(
    opening: Transfer,
    dataSpec: DataSpec,
  ): Long {
    val resolved = resolver.byUri(dataSpec.uri)
    if (resolved == null) {
      val source = delegateFactory.createDataSource()
      val transferListeners = synchronized(lock) {
        checkOpen(opening)
        opening.delegate = source
        listeners.toList()
      }
      transferListeners.forEach(source::addTransferListener)
      return source.open(dataSpec)
    }

    val request = Request.Builder()
      .url(dataSpec.uri.toString())
      .apply {
        dataSpec.httpRequestHeaders.forEach { (name, value) -> header(name, value) }
        if (dataSpec.httpRequestHeaders.keys.none { it.equals("Authorization", ignoreCase = true) }) {
          // Digest-only servers learned earlier get no pre-emptive Basic
          // header: it would cost a 401 round trip on every playback open
          client.preemptiveAuthHeader(resolved.server, resolved.password)?.let { header("Authorization", it) }
        }
        // Media3's DefaultHttpDataSource uses byte ranges for seeking. Keep
        // this explicit so Digest authentication signs the exact GET that is
        // sent to a WebDAV server.
        if (dataSpec.length == 0L) {
          // A zero-length spec asks for no bytes, and "bytes=N-(N-1)" is not a
          // valid range. Nothing has to be fetched.
          return 0L
        }
        if (dataSpec.position != 0L || dataSpec.length != C.LENGTH_UNSET.toLong()) {
          val end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
            ""
          } else {
            (dataSpec.position + dataSpec.length - 1).toString()
          }
          header("Range", "bytes=${dataSpec.position}-$end")
        }
        header("Accept-Encoding", "identity")
      }
      .get()
      .build()

    val call = client.clientFor(resolved.server, resolved.password).newCall(request)
    synchronized(lock) {
      checkOpen(opening)
      opening.call = call
    }
    val opened = call.execute()
    var published = false
    try {
      if (!opened.isSuccessful) {
        throw IOException("WebDAV GET ${dataSpec.uri} returned HTTP ${opened.code}")
      }
      val body = opened.body
      val bodyLength = if (opened.code == 206) validatedRangeLength(opened, dataSpec) else body.contentLength()
      val stream = body.byteStream()

      // A compliant server answers a ranged request with 206. For a server that
      // ignores Range, discard the prefix so seeking still has correct semantics
      // (the probe warns about this case when adding the server).
      if (opened.code == 200 && dataSpec.position > 0L) {
        skipFully(stream, dataSpec.position)
      }
      val remaining = when {
        opened.code == 206 && dataSpec.length != C.LENGTH_UNSET.toLong() -> minOf(dataSpec.length, bodyLength)
        dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
        bodyLength >= 0L -> bodyLength - if (opened.code == 200) dataSpec.position else 0L
        else -> C.LENGTH_UNSET.toLong()
      }
      synchronized(lock) {
        checkOpen(opening)
        opening.response = opened
        opening.input = stream
        opening.bytesRemaining = remaining
        opening.remoteUri = opened.request.url.toString().toUri()
        published = true
      }
      return remaining
    } finally {
      // Until publication, only the opening worker owns the response.
      if (!published) opened.close()
    }
  }

  override fun read(
    target: ByteArray,
    offset: Int,
    length: Int,
  ): Int {
    val opened = synchronized(lock) {
      transfer ?: throw InterruptedIOException("WebDAV source is closed")
    }
    return synchronized(opened.readLock) {
      synchronized(lock) { checkOpen(opened) }
      read(opened, target, offset, length)
    }
  }

  private fun read(
    opened: Transfer,
    target: ByteArray,
    offset: Int,
    length: Int,
  ): Int {
    opened.delegate?.let { return it.read(target, offset, length) }
    val stream = opened.input ?: throw IllegalStateException("open() must be called before read()")
    if (length == 0) return 0
    val requested = if (opened.bytesRemaining == C.LENGTH_UNSET.toLong()) {
      length
    } else {
      minOf(length.toLong(), opened.bytesRemaining).toInt()
    }
    if (requested == 0) return C.RESULT_END_OF_INPUT
    val read = stream.read(target, offset, requested)
    if (read == -1) {
      opened.bytesRemaining = 0L
      return C.RESULT_END_OF_INPUT
    }
    if (opened.bytesRemaining != C.LENGTH_UNSET.toLong()) opened.bytesRemaining -= read
    return read
  }

  override fun close() {
    val previous = synchronized(lock) {
      transfer.also { transfer = null }
    }
    closeTransfer(previous)
  }

  private fun closeTransfer(opened: Transfer?) {
    if (opened == null) return
    val resources = synchronized(lock) {
      if (opened.closed) return
      opened.closed = true
      Triple(opened.call, opened.response, opened.delegate)
    }
    // Cancel before waiting for the reader: closing an Okio stream concurrently
    // with read is unsafe, and a header wait has no response stream to close.
    resources.first?.cancel()
    resources.second?.let { response ->
      synchronized(opened.readLock) {
        try {
          response.close()
        } catch (_: IOException) {
          // The call was canceled; releasing its response is best effort.
        }
      }
    }
    resources.third?.close()
  }

  private fun checkOpen(opened: Transfer) {
    if (opened.closed) throw InterruptedIOException("WebDAV request was closed")
  }

  override fun getUri(): Uri? = synchronized(lock) {
    transfer?.let { it.delegate?.uri ?: it.remoteUri }
  }

  override fun getResponseHeaders(): Map<String, List<String>> = synchronized(lock) {
    transfer?.let { opened ->
      opened.delegate?.responseHeaders ?: opened.response?.headers?.let { headers ->
        headers.names().associateWith { name -> headers.values(name) }
      }
    }.orEmpty()
  }

  private class Transfer {
    val readLock = Any()
    var closed = false
    var call: Call? = null
    var delegate: DataSource? = null
    var response: Response? = null
    var input: InputStream? = null
    var bytesRemaining: Long = C.LENGTH_UNSET.toLong()
    var remoteUri: Uri? = null
  }

  private fun validatedRangeLength(
    response: Response,
    dataSpec: DataSpec,
  ): Long {
    val invalid = "WebDAV server returned an invalid Content-Range for ${dataSpec.uri}"
    val range = CONTENT_RANGE.matchEntire(response.header("Content-Range").orEmpty().trim())
      ?: throw IOException(invalid)
    val start = range.groupValues[1].toLongOrNull() ?: throw IOException(invalid)
    val end = range.groupValues[2].toLongOrNull() ?: throw IOException(invalid)
    val total = range.groupValues[3].takeUnless { it == "*" }?.let {
      it.toLongOrNull() ?: throw IOException(invalid)
    }
    if (start != dataSpec.position || end < start || end == Long.MAX_VALUE || (total != null && end >= total)) {
      throw IOException(invalid)
    }
    val length = end - start + 1L
    val contentLength = response.body.contentLength()
    if ((dataSpec.length != C.LENGTH_UNSET.toLong() && length > dataSpec.length) ||
      (contentLength >= 0L && contentLength != length)
    ) {
      throw IOException(invalid)
    }
    return length
  }

  private fun skipFully(
    stream: InputStream,
    bytes: Long,
  ) {
    var remaining = bytes
    while (remaining > 0) {
      val skipped = stream.skip(remaining)
      if (skipped > 0) {
        remaining -= skipped
        continue
      }
      if (stream.read() == -1) throw IOException("WebDAV server ended the response while seeking")
      remaining--
    }
  }

  private companion object {
    val CONTENT_RANGE = Regex("bytes (\\d+)-(\\d+)/(\\d+|\\*)", RegexOption.IGNORE_CASE)
  }
}
