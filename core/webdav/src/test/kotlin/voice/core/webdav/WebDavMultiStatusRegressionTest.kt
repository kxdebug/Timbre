package voice.core.webdav

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.runner.RunWith
import java.io.IOException
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class WebDavMultiStatusRegressionTest {
  @Test
  fun failedSelfPropstatCannotBecomeAnEmptyDirectory() {
    val failure = assertFailsWith<WebDavException.Http> {
      parse("<d:href>/dav/</d:href>" + propstat("<d:resourcetype><d:collection/></d:resourcetype>", 503))
    }
    assertEquals(503, failure.code)
  }

  @Test
  fun failedChildCannotBecomeASuccessfulPartialListing() {
    val xml = """
      <d:multistatus xmlns:d="DAV:">
        <d:response><d:href>/dav/</d:href>${propstat("<d:resourcetype><d:collection/></d:resourcetype>", 200)}</d:response>
        <d:response><d:href>/dav/book/</d:href><d:status>HTTP/1.1 503 Unavailable</d:status></d:response>
      </d:multistatus>
    """.trimIndent()
    val failure = assertFailsWith<WebDavException.Http> {
      MultiStatusParser.parse(StringReader(xml), "https://nas/dav", "https://nas")
    }
    assertEquals(503, failure.code)
  }

  @Test
  fun successfulOptionalPropertiesDoNotOverrideAFailedResponse() {
    val failure = assertFailsWith<WebDavException.Http> {
      parse("<d:href>/dav/file</d:href><d:status>HTTP/1.1 503 Unavailable</d:status>" + propstat("<d:resourcetype/>", 200))
    }
    assertEquals(503, failure.code)
  }

  @Test
  fun unavailableOptionalPropertiesDoNotHideASuccessfulResource() {
    val resource = parse(
      "<d:href>/dav/book/</d:href>" +
        propstat("<d:resourcetype><d:collection/></d:resourcetype><d:displayname>Book</d:displayname>", 200) +
        propstat("<d:getcontentlength>999</d:getcontentlength><d:getlastmodified>Wed, 12 Aug 2020 10:00:00 GMT</d:getlastmodified>", 404),
    ).single()
    assertTrue(resource.isDirectory)
    assertEquals("Book", resource.name)
    assertEquals(-1L, resource.contentLength)
    assertEquals(0L, resource.lastModified)
  }

  @Test
  fun successfulEmptyResourceTypeAndEntityTagAuthorizeARegularFile() {
    val resource = parse(
      "<d:href>/dav/file</d:href>" + propstat("<d:resourcetype/><d:getetag>\"file-v1\"</d:getetag>", 200),
    ).single()
    assertFalse(resource.isDirectory)
    assertTrue(resource.isRegularFile)
    assertEquals("\"file-v1\"", resource.entityTag)
  }

  @Test
  fun failedResourceTypeDoesNotBorrowSuccessFromTheEntityTag() {
    val resource = parse(
      "<d:href>/dav/file</d:href>" + propstat("<d:resourcetype/>", 403) + propstat("<d:getetag>\"v1\"</d:getetag>", 200),
    ).single()
    assertFalse(resource.isRegularFile)
    assertEquals("\"v1\"", resource.entityTag)
  }

  @Test
  fun failedEntityTagCannotAuthorizeAConditionalDelete() {
    val resource = parse(
      "<d:href>/dav/file</d:href>" + propstat("<d:resourcetype/>", 200) + propstat("<d:getetag>\"unavailable\"</d:getetag>", 404),
    ).single()
    assertTrue(resource.isRegularFile)
    assertNull(resource.entityTag)
  }

  @Test
  fun missingUnverifiedForeignAndUnknownTypesCannotAuthorizeDeletion() {
    val propertySets = listOf(
      propstat("<d:getetag>\"v1\"</d:getetag>", 200),
      "<d:propstat><d:prop><d:resourcetype/><d:getetag>\"v1\"</d:getetag></d:prop></d:propstat>",
      propstat("<x:resourcetype xmlns:x=\"urn:other\"/>", 200),
      propstat("<d:resourcetype><d:collection/></d:resourcetype>", 200),
      propstat("<d:resourcetype><x:unknown xmlns:x=\"urn:other\"/></d:resourcetype>", 200),
      propstat("<d:resourcetype>unknown</d:resourcetype>", 200),
    )
    for (properties in propertySets) {
      val resource = parse("<d:href>/dav/file</d:href>$properties").single()
      assertFalse(resource.isRegularFile, properties)
    }
  }

  @Test
  fun malformedStatusIsAListingFailure() {
    assertFailsWith<IOException> {
      parse("<d:href>/dav/</d:href><d:status>unavailable</d:status>")
    }
  }

  private fun parse(response: String): List<WebDavResource> = MultiStatusParser.parse(
    StringReader("<d:multistatus xmlns:d=\"DAV:\"><d:response>$response</d:response></d:multistatus>"),
    "https://nas/dav",
    "https://nas",
  )

  private fun propstat(
    properties: String,
    status: Int,
  ): String = "<d:propstat><d:prop>$properties</d:prop><d:status>HTTP/1.1 $status Fixture</d:status></d:propstat>"
}
