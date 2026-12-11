package voice.core.online

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OnlineHlsContextRegressionTest {
  private val chapterA = OnlineUri.build("A", "book", "c1")
  private val chapterB = OnlineUri.build("B", "book", "c1")
  private val headersA = mapOf("Cookie" to "session=A", "Referer" to "https://source-a.example/")
  private val headersB = mapOf("Cookie" to "session=B", "Referer" to "https://source-b.example/")

  @AfterTest
  fun clearSessions() {
    OnlineHlsStreams.clear()
  }

  @Test
  fun explicitChapterKeepsItsCrossDomainHeadersAfterAnotherPlaylistIsRemembered() {
    rememberBoth()
    assertEquals(headersB, OnlineHlsStreams.headersFor(chapterB, "https://segment-b.example.edu/seg.ts"))
    assertEquals(headersA, OnlineHlsStreams.headersFor(chapterA, "https://keys-a.example.net/key"))
  }

  @Test
  fun twoChaptersOnTheSameCdnNeverBorrowEachOthersHeaders() {
    rememberBoth()
    val segment = "https://shared-cdn.example.net/seg.ts"
    repeat(3) {
      assertEquals(headersA, OnlineHlsStreams.headersFor(chapterA, segment))
      assertEquals(headersB, OnlineHlsStreams.headersFor(chapterB, segment))
    }
  }

  @Test
  fun refreshingOneChapterChangesOnlyItsOwnSession() {
    rememberBoth()
    val updated = mapOf("Cookie" to "session=A2", "Authorization" to "source-A")
    OnlineHlsStreams.remember(chapterA, ResolvedStream("https://new-a.example.com/index.m3u8", updated))
    assertEquals(updated, OnlineHlsStreams.headersFor(chapterA, "https://cross-domain.example/key"))
    assertEquals(headersB, OnlineHlsStreams.headersFor(chapterB, "https://cross-domain.example/key"))
  }

  @Test
  fun unknownChapterAndNonHttpRequestsDoNotReceiveSessionHeaders() {
    rememberBoth()
    assertTrue(OnlineHlsStreams.headersFor(OnlineUri.build("C", "book", "c1"), "https://shared.example/key").isEmpty())
    assertTrue(OnlineHlsStreams.headersFor(chapterA, "file:///data/local/key").isEmpty())
    assertTrue(OnlineHlsStreams.headersFor(chapterA, "not a URL").isEmpty())
  }

  @Test
  fun legacyAmbiguousCrossDomainLookupKeepsItsSafeEmptyResult() {
    rememberBoth()
    assertTrue(OnlineHlsStreams.headersFor("https://shared-cdn.example.net/seg.ts").isEmpty())
  }

  private fun rememberBoth() {
    OnlineHlsStreams.remember(chapterA, ResolvedStream("https://playlist-a.example.com/index.m3u8", headersA))
    OnlineHlsStreams.remember(chapterB, ResolvedStream("https://playlist-b.example.org/index.m3u8", headersB))
  }
}
