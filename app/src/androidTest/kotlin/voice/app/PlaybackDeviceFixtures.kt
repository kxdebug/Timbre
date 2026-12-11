package voice.app

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.ServiceConnection
import android.os.SystemClock
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer
import voice.core.data.Book
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.online.OnlineBook
import voice.core.online.OnlineChapter
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal object PlaybackDeviceFixtures {
  const val PACKAGE = "app.timbre.audiobook.validation"

  fun assertIsolated(context: Context) {
    check(context.packageName == PACKAGE) { "Playback validation must run only in $PACKAGE; actual=${context.packageName}" }
  }

  fun localBook(
    context: Context,
    key: String,
    chapters: Int = 3,
  ): Book {
    assertIsolated(context)
    val directory = File(context.filesDir, "playback-regression/$key").apply { mkdirs() }
    val audio = File(directory, "audio.wav")
    if (!audio.exists()) audio.writeBytes(wav(180))
    val entries = (0 until chapters).map { index ->
      val file = File(directory, "$index.wav")
      if (!file.exists()) audio.copyTo(file)
      Chapter(
        id = ChapterId(android.net.Uri.fromFile(file).toString()),
        name = "$key chapter $index",
        duration = 180_000,
        fileLastModified = Instant.EPOCH,
        fileSize = file.length(),
        markData = emptyList(),
      )
    }
    return Book(
      BookContent(
        id = BookId(android.net.Uri.fromFile(directory).toString()),
        name = key,
        author = "Playback regression",
        playbackSpeed = 1f,
        skipSilence = false,
        isActive = true,
        lastPlayedAt = Instant.EPOCH,
        addedAt = Instant.EPOCH,
        chapters = entries.map { it.id },
        currentChapter = entries.first().id,
        positionInChapter = 5_000,
        cover = null,
        gain = 0f,
        genre = null,
        narrator = null,
        series = null,
        part = null,
      ),
      entries,
    )
  }

  fun onlineBook(
    key: String,
    names: List<String>,
    durationSeconds: Int,
  ): OnlineBook = OnlineBook(
    source = "PBValidation",
    bookId = key,
    title = key,
    currentChapterId = names.first(),
    chapters = names.mapIndexed { index, name -> OnlineChapter(name, name, durationSeconds, index + 1) },
  )

  private fun wav(seconds: Int): ByteArray {
    val sampleRate = 8_000
    val count = seconds * sampleRate
    val result = ByteArray(44 + count) { 0x80.toByte() }
    ByteBuffer.wrap(result).order(ByteOrder.LITTLE_ENDIAN).apply {
      put("RIFF".toByteArray(Charsets.US_ASCII))
      putInt(36 + count)
      put("WAVEfmt ".toByteArray(Charsets.US_ASCII))
      putInt(16)
      putShort(1)
      putShort(1)
      putInt(sampleRate)
      putInt(sampleRate)
      putShort(1)
      putShort(8)
      put("data".toByteArray(Charsets.US_ASCII))
      putInt(count)
    }
    for (index in 0 until minOf(count, 8_000)) {
      result[44 + index] = (128 + if (index % 20 < 10) 32 else -32).toByte()
    }
    return result
  }

  class FailFirstBindContext(base: Context) : ContextWrapper(base) {
    val attempts = AtomicInteger()
    private val rejectNext = AtomicBoolean(true)

    init {
      assertIsolated(base)
    }

    override fun getApplicationContext(): Context = this

    override fun bindService(
      service: Intent,
      connection: ServiceConnection,
      flags: Int,
    ): Boolean {
      val _ = attempts.incrementAndGet()
      if (rejectNext.compareAndSet(true, false)) {
        val missingService = Intent(service).setComponent(ComponentName(PACKAGE, "$PACKAGE.MissingPlaybackValidationService"))
        return super.bindService(missingService, connection, flags)
      }
      return super.bindService(service, connection, flags)
    }
  }

  class SlowWebDavServer : AutoCloseable {
    val server = MockWebServer()
    val events = CopyOnWriteArrayList<OnlineServer.Event>()
    private val currentAudio = wav(180)
    private val prefetchAudio = wav(30 * 60)

    init {
      server.dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          val path = request.url.encodedPath
          events +=
            OnlineServer.Event(
              SystemClock.elapsedRealtime(),
              request.method,
              path,
              request.body?.utf8().orEmpty(),
              request.headers["Range"],
            )
          val slow = path.endsWith("/prefetch.wav")
          val media = if (slow) prefetchAudio else currentAudio
          val range = request.headers["Range"]
          val start = range?.substringAfter("bytes=")?.substringBefore('-')?.toIntOrNull() ?: 0
          if (start >= media.size) return MockResponse.Builder().code(416).addHeader("Content-Range", "bytes */${media.size}").build()
          val end = range?.substringAfter('-')?.toIntOrNull()?.coerceAtMost(media.lastIndex) ?: media.lastIndex
          val response = MockResponse.Builder()
            .code(if (range == null) 200 else 206)
            .addHeader("Content-Type", "audio/wav")
            .addHeader("Accept-Ranges", "bytes")
            .body(Buffer().write(media, start, end - start + 1))
          if (range != null) response.addHeader("Content-Range", "bytes $start-$end/${media.size}")
          if (slow) response.throttleBody(1_024, 20, TimeUnit.MILLISECONDS)
          return response.build()
        }
      }
      server.start()
    }

    fun book(key: String): Book {
      val chapters = listOf("current", "prefetch").map { name ->
        Chapter(
          id = ChapterId(server.url("/dav/$key/$name.wav").toString()),
          name = "$key $name",
          duration = if (name == "current") 180_000 else 1_800_000,
          fileLastModified = Instant.EPOCH,
          fileSize = 0,
          markData = emptyList(),
        )
      }
      return Book(
        content = BookContent(
          id = BookId(server.url("/dav/$key").toString()),
          name = key,
          author = "PB08 validation",
          playbackSpeed = 1f,
          skipSilence = false,
          isActive = true,
          lastPlayedAt = Instant.EPOCH,
          addedAt = Instant.EPOCH,
          chapters = chapters.map { it.id },
          currentChapter = chapters.first().id,
          positionInChapter = 0,
          cover = null,
          gain = 0f,
          genre = null,
          narrator = null,
          series = null,
          part = null,
        ),
        chapters = chapters,
      )
    }

    fun prefetchStarted(book: Book): Boolean = events.any { it.path == "/dav/${book.content.name}/prefetch.wav" }

    override fun close() {
      server.close()
    }
  }

  class OnlineServer(seconds: Int = 180) : AutoCloseable {
    data class Event(
      val atElapsedMs: Long,
      val method: String,
      val path: String,
      val body: String,
      val range: String?,
    )

    val events = CopyOnWriteArrayList<Event>()
    val server = MockWebServer()
    private val media = wav(seconds)

    init {
      server.dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          val path = request.url.encodedPath
          val body = request.body?.utf8().orEmpty()
          events += Event(SystemClock.elapsedRealtime(), request.method, path, body, request.headers["Range"])
          return when {
            path.endsWith("/audio") -> json("""{"success":true,"url":"${server.url("/media/audio.wav")}"}""")
            path.endsWith("/login") -> json("""{"success":true,"token":"pb-validation"}""")
            path == "/media/audio.wav" -> mediaResponse(request)
            path.endsWith("/album-list") -> json("""{"success":true,"tracks":[]}""")
            else -> MockResponse.Builder().code(404).body("$path is not a playback fixture endpoint").build()
          }
        }
      }
      server.start()
    }

    val baseUrl: String get() = server.url("/").toString().trimEnd('/')
    val resolves: List<Event> get() = events.filter { it.path.endsWith("/audio") }

    private fun json(value: String): MockResponse = MockResponse.Builder()
      .code(200)
      .addHeader("Content-Type", "application/json")
      .body(value)
      .build()

    private fun mediaResponse(request: RecordedRequest): MockResponse {
      val range = request.headers["Range"]
      val start = range?.substringAfter("bytes=")?.substringBefore('-')?.toIntOrNull() ?: 0
      if (start >= media.size) return MockResponse.Builder().code(416).build()
      val end = range?.substringAfter('-')?.toIntOrNull()?.coerceAtMost(media.lastIndex) ?: media.lastIndex
      val response = MockResponse.Builder()
        .code(if (range != null) 206 else 200)
        .addHeader("Content-Type", "audio/wav")
        .addHeader("Accept-Ranges", "bytes")
        .body(Buffer().write(media, start, end - start + 1))
      if (range != null) response.addHeader("Content-Range", "bytes $start-$end/${media.size}")
      return response.build()
    }

    override fun close() {
      server.close()
    }
  }
}
