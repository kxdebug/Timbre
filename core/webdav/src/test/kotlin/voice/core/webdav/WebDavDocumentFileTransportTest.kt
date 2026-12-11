package voice.core.webdav

import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class WebDavDocumentFileTransportTest {
  @Test
  fun aFailedChildListingExposesItsErrorAndCanRecover() = runTest {
    WebDavRegressionFixture(ApplicationProvider.getApplicationContext()).use { fixture ->
      fixture.server.enqueue(regressionDavListing("/dav/", "/dav/CD1/", "/dav/CD2/"))
      fixture.server.enqueue(regressionDavListing("/dav/CD1/", "/dav/CD1/01.mp3"))
      fixture.server.enqueue(MockResponse.Builder().code(500).build())
      fixture.server.enqueue(regressionDavListing("/dav/CD2/", "/dav/CD2/02.mp3"))
      val root = WebDavDocumentFile(fixture.client, fixture.resolver, fixture.config.baseUrl.toUri(), null)
      val directories = root.children()
      assertEquals(2, directories.size)
      val first = directories.single { it.uri.path!!.endsWith("/CD1/") }
      val second = directories.single { it.uri.path!!.endsWith("/CD2/") }
      assertEquals(listOf("/dav/CD1/01.mp3"), first.children().map { it.uri.path })
      assertTrue(second.children().isEmpty())
      val failure = second.error
      assertTrue(failure is WebDavException.Http)
      assertEquals(500, failure.code)
      assertNull(root.error)
      assertNull(first.error)

      assertEquals(listOf("/dav/CD2/02.mp3"), second.children().map { it.uri.path })
      assertNull(second.error)
      assertEquals(4, fixture.server.requestCount)
      repeat(4) {
        val request = fixture.server.takeRequest(1, TimeUnit.SECONDS)!!
        assertEquals("PROPFIND", request.method)
        assertTrue(request.headers["Authorization"].orEmpty().startsWith("Basic "))
      }
    }
  }
}
