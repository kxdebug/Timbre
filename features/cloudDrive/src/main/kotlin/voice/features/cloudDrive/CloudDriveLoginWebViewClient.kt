package voice.features.cloudDrive

import android.graphics.Bitmap
import android.net.http.SslError
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient

internal class CloudDriveLoginWebViewClient(
  private val allowed: (String) -> Boolean,
  private val loadingChanged: (Boolean) -> Unit,
  private val blockedChanged: (Boolean) -> Unit,
  private val failedChanged: (Boolean) -> Unit,
) : WebViewClient() {
  override fun shouldOverrideUrlLoading(
    view: WebView,
    request: WebResourceRequest,
  ): Boolean {
    val denied = !allowed(request.url.toString())
    if (denied && request.isForMainFrame) {
      blockedChanged(true)
      loadingChanged(false)
    }
    return denied
  }

  override fun onPageStarted(
    view: WebView,
    url: String?,
    favicon: Bitmap?,
  ) {
    failedChanged(false)
    val blocked = url == null || !allowed(url)
    blockedChanged(blocked)
    loadingChanged(!blocked)
    if (blocked) view.stopLoading()
  }

  override fun onPageFinished(
    view: WebView,
    url: String?,
  ) {
    loadingChanged(false)
    CookieManager.getInstance().flush()
  }

  override fun onReceivedError(
    view: WebView,
    request: WebResourceRequest,
    error: WebResourceError,
  ) {
    if (request.isForMainFrame) pageFailed()
  }

  override fun onReceivedHttpError(
    view: WebView,
    request: WebResourceRequest,
    errorResponse: WebResourceResponse,
  ) {
    if (request.isForMainFrame) pageFailed()
  }

  override fun onReceivedSslError(
    view: WebView,
    handler: SslErrorHandler,
    error: SslError,
  ) {
    handler.cancel()
    pageFailed()
  }

  private fun pageFailed() {
    failedChanged(true)
    loadingChanged(false)
  }
}
