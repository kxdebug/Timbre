package voice.features.cloudDrive

import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import voice.core.logging.api.Logger

/** Console text and source locations can contain signed URLs or account data. */
internal class CloudDriveLoginChromeClient : WebChromeClient() {
  override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
    if (consoleMessage.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
      Logger.w("Cloud drive login web error: ${loginConsoleErrorKind(consoleMessage.message())}")
    }
    return true
  }
}

internal fun loginConsoleErrorKind(message: String): String = when {
  "SyntaxError" in message -> "SyntaxError"
  "TypeError" in message -> "TypeError"
  "ReferenceError" in message -> "ReferenceError"
  "ERR_CERT" in message -> "CertificateError"
  "ERR_CONNECTION" in message || "ERR_NAME_NOT_RESOLVED" in message -> "NetworkError"
  else -> "OtherScriptOrResourceError"
}
