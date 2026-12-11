package voice.core.playback.session

import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.data.BookId
import voice.core.data.ChapterId
import voice.core.online.OnlineHlsStreams
import voice.core.online.OnlinePlaybackCatalog
import voice.core.online.OnlineUri
import voice.core.online.ResolvedStream
import kotlin.test.assertEquals
import kotlin.test.assertSame

@RunWith(AndroidJUnit4::class)
class OnlineHlsFactoryContextRegressionTest {
  @After
  fun clearRegistry() {
    OnlineHlsStreams.clear()
  }

  @Test
  fun `OL10 each real HLS factory keeps its canonical chapter on a shared CDN`() {
    val first = OnlineUri.build("OL10Playback", "book", "first")
    val second = OnlineUri.build("OL10Playback", "book", "second")
    val streamA = ResolvedStream("https://shared.example/first/index.m3u8", mapOf("Referer" to "https://source-a.example/"))
    val streamB = ResolvedStream("https://shared.example/second/index.m3u8", mapOf("Referer" to "https://source-b.example/"))
    val selected = mutableListOf<String>()
    val dedicated = mockk<HlsMediaSource.Factory>()
    val source = mockk<HlsMediaSource>()
    every { dedicated.createMediaSource(any()) } returns source
    val catalog = mockk<OnlinePlaybackCatalog> {
      every { peekStreamUrl(any()) } answers
        { if (firstArg<voice.core.online.OnlineChapterRef>().chapterId == "first") streamA else streamB }
    }
    val factory = OnlineHlsMediaSourceFactory(
      progressive = mockk(),
      hlsForChapter = { chapterUri ->
        selected += chapterUri
        dedicated
      },
      catalog = catalog,
    )
    assertSame(source, factory.createMediaSource(item(first)))
    assertSame(source, factory.createMediaSource(item(second)))
    assertEquals(
      listOf(first, second),
      selected,
      "the production media-source consumer must capture chapter identity independently of the URL host",
    )
    assertEquals(streamA.headers, OnlineHlsStreams.headersFor(selected[0], "https://shared.example/segment.ts"))
    assertEquals(streamB.headers, OnlineHlsStreams.headersFor(selected[1], "https://shared.example/segment.ts"))
  }

  @Test
  fun `PB02 a rebuilt HTTP playlist retains canonical chapter factory context`() {
    val chapter = OnlineUri.build("OL10Playback", "book", "rebuilt")
    val stream = ResolvedStream("https://shared.example/index.m3u8")
    val selected = mutableListOf<String>()
    val dedicated = mockk<HlsMediaSource.Factory>()
    val source = mockk<HlsMediaSource>()
    every { dedicated.createMediaSource(any()) } returns source
    val progressive = mockk<MediaSource.Factory>()
    val catalog = mockk<OnlinePlaybackCatalog> { every { peekStreamUrl(any()) } returns stream }
    val factory = OnlineHlsMediaSourceFactory(progressive, {
      selected += it
      dedicated
    }, catalog)
    val rebuilt = OnlineHlsMediaSourceFactory.hlsMediaItem(item(chapter), stream.url)
    assertSame(source, factory.createMediaSource(rebuilt))
    assertEquals(listOf(chapter), selected)
  }

  private fun item(chapterUri: String): MediaItem = MediaItem.Builder()
    .setMediaId(
      Json.encodeToString(
        MediaId.serializer(),
        MediaId.Chapter(BookId(OnlineUri.buildBookUri("OL10Playback", "book")), ChapterId(chapterUri)),
      ),
    )
    .setUri(chapterUri)
    .build()
}
