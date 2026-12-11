package voice.core.online

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class OnlineHlsSessionRegressionTest {
  @AfterTest
  fun clearSessions() {
    OnlineHlsStreams.clear()
  }

  @Test
  fun ol10ASecondPlaylistKeepsItsOwnHeadersOnItsCrossDomainSegments() {
    val first = mapOf("Cookie" to "session=A", "Referer" to "https://source-a.example/")
    val second = mapOf("Cookie" to "session=B", "Referer" to "https://source-b.example/")
    val firstChapter = OnlineUri.build("A", "a", "c1")
    val secondChapter = OnlineUri.build("B", "b", "c1")
    OnlineHlsStreams.remember(firstChapter, ResolvedStream("https://playlist-a.example.com/index.m3u8", first))
    assertEquals(first, OnlineHlsStreams.headersFor(firstChapter, "https://segment-a.example.net/seg.ts"))
    OnlineHlsStreams.remember(secondChapter, ResolvedStream("https://playlist-b.example.org/index.m3u8", second))

    assertEquals(
      second,
      OnlineHlsStreams.headersFor(secondChapter, "https://segment-b.example.edu/seg.ts"),
      "OL-10: a stale historical playlist removed the current playlist's required headers",
    )
    assertEquals(first, OnlineHlsStreams.headersFor(firstChapter, "https://segment-a.example.net/seg.ts"))
    assertEquals(
      emptyMap(),
      OnlineHlsStreams.headersFor("https://ambiguous-cdn.example.test/seg.ts"),
      "OL-10: without chapter context an ambiguous request must not borrow either session's credentials",
    )
  }
}
