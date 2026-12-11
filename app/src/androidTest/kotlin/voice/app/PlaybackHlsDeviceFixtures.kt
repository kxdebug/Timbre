package voice.app

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.test.platform.app.InstrumentationRegistry
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer
import voice.core.online.OnlineChapterRef
import voice.core.online.OnlinePlaybackCatalog
import voice.core.online.OnlineStreamAuthProvider
import voice.core.online.OnlineUri
import voice.core.online.ResolvedStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

internal class PlaybackHlsDeviceServer(
  context: Context,
  private val holdExpiredSegment: Boolean,
) : AutoCloseable {
  data class Request(
    val path: String,
    val referer: String?,
    val cookie: String?,
    val status: Int,
  )
  private val segments = extractAacSegments(context)
  private val server = MockWebServer()
  val events = CopyOnWriteArrayList<Request>()
  val expiryReached = CountDownLatch(1)
  val releaseExpiry = CountDownLatch(1)

  @Volatile var expired = false
  val requiredHeaders = mapOf("Referer" to "https://pb02-source.example/player", "Cookie" to "pb02_session=chapter")

  init {
    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.url.encodedPath
        val authorised = request.headers["Referer"] == requiredHeaders["Referer"] && request.headers["Cookie"] == requiredHeaders["Cookie"]
        val generation = path.split('/').getOrNull(1)
        val segment = path.substringAfterLast('/').substringBefore('.').toIntOrNull()
        if (authorised && holdExpiredSegment && generation == "v1" && segment != null && segment >= 2) {
          expiryReached.countDown()
          val _ = releaseExpiry.await(20, TimeUnit.SECONDS)
        }
        val status = when {
          !authorised -> 403
          expired && generation == "v1" -> 403
          path.endsWith("index.m3u8") || (segment != null && segment in segments.indices) -> 200
          else -> 404
        }
        events += Request(path, request.headers["Referer"], request.headers["Cookie"], status)
        if (status != 200) return MockResponse.Builder().code(status).build()
        return if (path.endsWith("index.m3u8")) {
          val playlist = buildString {
            append("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:5\n#EXT-X-MEDIA-SEQUENCE:0\n#EXT-X-PLAYLIST-TYPE:VOD\n")
            segments.indices.forEach { append("#EXTINF:4.0,\n$it.aac\n") }
            append("#EXT-X-ENDLIST\n")
          }
          MockResponse.Builder().code(200).addHeader("Content-Type", "application/vnd.apple.mpegurl").body(playlist).build()
        } else {
          MockResponse.Builder().code(
            200,
          ).addHeader("Content-Type", "audio/aac").body(Buffer().write(segments[checkNotNull(segment)])).build()
        }
      }
    }
    server.start()
  }

  fun stream(): ResolvedStream = ResolvedStream(server.url(if (expired) "/v2/index.m3u8" else "/v1/index.m3u8").toString(), requiredHeaders)

  override fun close() {
    releaseExpiry.countDown()
    server.close()
  }
}

internal fun productionHlsFactory(
  context: Context,
  catalog: OnlinePlaybackCatalog,
  auth: OnlineStreamAuthProvider,
  chapterUri: String,
): MediaSource.Factory {
  val dataSourceMethod = Class.forName("voice.core.playback.session.OnlineHlsDataSourceFactoryKt")
    .declaredMethods.single { it.name == "hlsDataSourceFactory" }
    .apply { isAccessible = true }
  val hlsType = Class.forName("androidx.media3.exoplayer.hls.HlsMediaSource\$Factory")
  val perChapter: (String) -> Any = { canonical ->
    val arguments = if (dataSourceMethod.parameterCount == 2) arrayOf(auth, canonical) else arrayOf(auth)
    val source = dataSourceMethod.invoke(null, *arguments) as DataSource.Factory
    hlsType.getConstructor(DataSource.Factory::class.java).newInstance(source)
  }
  val type = Class.forName("voice.core.playback.session.OnlineHlsMediaSourceFactory")
  val progressive = DefaultMediaSourceFactory(DefaultDataSource.Factory(context))
  val constructor = type.declaredConstructors.firstOrNull { it.parameterTypes.getOrNull(1)?.name == "kotlin.jvm.functions.Function1" }
  return if (constructor != null) {
    constructor.apply { isAccessible = true }.newInstance(progressive, perChapter, catalog) as MediaSource.Factory
  } else {
    type.getDeclaredConstructor(MediaSource.Factory::class.java, hlsType, OnlinePlaybackCatalog::class.java)
      .apply { isAccessible = true }.newInstance(progressive, perChapter(chapterUri), catalog) as MediaSource.Factory
  }
}

internal fun productionHlsRebuild(
  item: MediaItem,
  url: String,
): MediaItem {
  val type = Class.forName("voice.core.playback.session.OnlineHlsMediaSourceFactory")
  val companion = type.getDeclaredField("Companion").apply { isAccessible = true }.get(null)
  return companion.javaClass.getDeclaredMethod("hlsMediaItem", MediaItem::class.java, String::class.java)
    .apply { isAccessible = true }.invoke(companion, item, url) as MediaItem
}

internal fun OnlineChapterRef.canonicalUri(): String = OnlineUri.build(source, bookId, chapterId)

private fun extractAacSegments(context: Context): List<ByteArray> {
  PlaybackDeviceFixtures.assertIsolated(context)
  val file = File(context.cacheDir, "pb02-source-${java.util.UUID.randomUUID()}.m4a")
  InstrumentationRegistry.getInstrumentation().context.assets.open("auphonic_chapters_demo.m4a").use { input ->
    file.outputStream().use { output -> val _ = input.copyTo(output) }
  }
  val extractor = MediaExtractor()
  try {
    extractor.setDataSource(file.absolutePath)
    val track = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm" }
    val format = extractor.getTrackFormat(track)
    val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
    val rateIndex = listOf(96_000, 88_200, 64_000, 48_000, 44_100, 32_000, 24_000, 22_050, 16_000, 12_000, 11_025, 8_000, 7_350).indexOf(
      rate,
    )
    val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
    check(rateIndex >= 0 && channels in 1..7) { "PB02 asset cannot be represented as ADTS: $format" }
    val profile = if (format.containsKey(MediaFormat.KEY_AAC_PROFILE)) format.getInteger(MediaFormat.KEY_AAC_PROFILE) else 2
    check(profile == 2) { "PB02 fixture requires the existing AAC LC asset: $format" }
    extractor.selectTrack(track)
    val result = mutableListOf<ByteArrayOutputStream>()
    val buffer = ByteBuffer.allocate(256 * 1024)
    while (extractor.sampleTime in 0 until 32_000_000L) {
      val index = (extractor.sampleTime / 4_000_000L).toInt()
      while (result.size <= index) result += ByteArrayOutputStream()
      buffer.clear()
      val count = extractor.readSampleData(buffer, 0)
      if (count < 0) break
      val size = count + 7
      check(size < 8_192)
      val header = byteArrayOf(
        0xFF.toByte(),
        0xF1.toByte(),
        (((profile - 1) shl 6) or (rateIndex shl 2) or (channels shr 2)).toByte(),
        (((channels and 3) shl 6) or (size shr 11)).toByte(),
        ((size and 0x7FF) shr 3).toByte(),
        (((size and 7) shl 5) or 0x1F).toByte(),
        0xFC.toByte(),
      )
      result[index].write(header)
      val sample = ByteArray(count)
      buffer.position(0)
      val _ = buffer.get(sample)
      result[index].write(sample)
      if (!extractor.advance()) break
    }
    check(result.size >= 6) { "PB02 requires at least six playable AAC segments" }
    return result.map { it.toByteArray() }
  } finally {
    extractor.release()
  }
}
