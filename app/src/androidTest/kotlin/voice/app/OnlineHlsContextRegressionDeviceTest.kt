package voice.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import voice.core.online.OnlineHlsStreams
import voice.core.online.OnlineUri
import voice.core.online.ResolvedStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Regression for the explicit chapter API; the archived legacy OL-10 red test stays unchanged. */
@RunWith(AndroidJUnit4::class)
class OnlineHlsContextRegressionDeviceTest {
  private val chapterA = OnlineUri.build("A", "book", "c1")
  private val chapterB = OnlineUri.build("B", "book", "c1")
  private val headersA = mapOf("Cookie" to "device=A", "Referer" to "https://source-a.example/")
  private val headersB = mapOf("Cookie" to "device=B", "Referer" to "https://source-b.example/")

  @Before
  fun requireIsolatedApplication() {
    val _ = requireOnlineValidationPackage()
    OnlineHlsStreams.clear()
    OnlineHlsStreams.remember(chapterA, ResolvedStream("https://playlist-a.example.com/index.m3u8", headersA))
    OnlineHlsStreams.remember(chapterB, ResolvedStream("https://playlist-b.example.org/index.m3u8", headersB))
  }

  @After
  fun clearSessions() {
    OnlineHlsStreams.clear()
  }

  @Test
  fun explicitSecondChapterRetainsItsCrossDomainSegmentAndKeyHeaders() {
    assertEquals(headersB, OnlineHlsStreams.headersFor(chapterB, "https://segment-b.example.edu/seg.ts"))
    assertEquals(headersB, OnlineHlsStreams.headersFor(chapterB, "https://key-b.example.net/key"))
    assertEquals(headersA, OnlineHlsStreams.headersFor(chapterA, "https://segment-a.example.net/seg.ts"))
  }

  @Test
  fun alternatingChaptersOnOneCdnKeepTheirOwnCredentials() {
    val segment = "https://shared-cdn.example.net/seg.ts"
    repeat(3) {
      assertEquals(headersA, OnlineHlsStreams.headersFor(chapterA, segment))
      assertEquals(headersB, OnlineHlsStreams.headersFor(chapterB, segment))
    }
  }

  @Test
  fun missingContextAndLegacyAmbiguityDoNotBorrowTheLatestSession() {
    val segment = "https://shared-cdn.example.net/seg.ts"
    assertTrue(OnlineHlsStreams.headersFor(segment).isEmpty())
    assertTrue(OnlineHlsStreams.headersFor(OnlineUri.build("C", "book", "c1"), segment).isEmpty())
    assertTrue(OnlineHlsStreams.headersFor(chapterA, "file:///data/local/key").isEmpty())
  }
}
