package voice.core.online

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun HttpUrl.hasSameOnlineOrigin(baseUrl: String): Boolean {
  val base = baseUrl.trim().toHttpUrlOrNull() ?: return false
  return scheme == base.scheme && host == base.host && port == base.port
}
