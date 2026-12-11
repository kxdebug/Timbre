package voice.features.cloudDrive

import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebView
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CloudDriveLoginWebViewClientTest {
  private var loading = true
  private var failed = false
  private var blocked = false
  private val client = CloudDriveLoginWebViewClient(
    allowed = { it.startsWith("https://pan.quark.cn") },
    loadingChanged = { loading = it },
    blockedChanged = { blocked = it },
    failedChanged = { failed = it },
  )
  private val view = mockk<WebView>(relaxed = true)

  private fun request(main: Boolean) = mockk<WebResourceRequest> { every { isForMainFrame } returns main }

  @Test
  fun `main page network and http errors stop loading and expose retry state`() {
    client.onReceivedError(view, request(true), mockk())
    assertTrue(failed)
    assertFalse(loading)
    failed = false
    loading = true
    client.onReceivedHttpError(view, request(true), mockk())
    assertTrue(failed)
    assertFalse(loading)
  }

  @Test
  fun `failed subresources do not replace usable login page with error`() {
    client.onReceivedError(view, request(false), mockk())
    client.onReceivedHttpError(view, request(false), mockk())
    assertFalse(failed)
    assertTrue(loading)
  }

  @Test
  fun `console diagnostics only return a fixed category`() {
    kotlin.test.assertEquals("TypeError", loginConsoleErrorKind("TypeError secret-cookie https://example.test/?token=secret"))
    kotlin.test.assertEquals("OtherScriptOrResourceError", loginConsoleErrorKind("secret-cookie https://example.test/?token=secret"))
  }

  @Test
  fun `ssl failure is cancelled and never ignored`() {
    val handler = mockk<SslErrorHandler>(relaxed = true)
    client.onReceivedSslError(view, handler, mockk())
    verify(exactly = 1) { handler.cancel() }
    verify(exactly = 0) { handler.proceed() }
    assertTrue(failed)
    assertFalse(loading)
    assertFalse(blocked)
  }
}
