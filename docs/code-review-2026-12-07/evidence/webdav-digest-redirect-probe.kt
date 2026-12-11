package voice.core.webdav

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

private fun md5(value: String): String = MessageDigest.getInstance("MD5")
  .digest(value.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 0xff) }

fun main() {
  val captures = mutableListOf<String?>()
  val target = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
  val origin = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
  target.createContext("/capture") { exchange ->
    val auth = exchange.requestHeaders.getFirst("Authorization")
    captures += auth
    if (auth == null) {
      exchange.responseHeaders.add("WWW-Authenticate", "Digest realm=\"unrelated-origin\", nonce=\"controlled-nonce\", qop=\"auth\", algorithm=MD5")
      exchange.sendResponseHeaders(401, -1)
    } else {
      val bytes = "ok".toByteArray()
      exchange.sendResponseHeaders(200, bytes.size.toLong())
      exchange.responseBody.use { it.write(bytes) }
    }
    exchange.close()
  }
  origin.createContext("/dav/file") { exchange ->
    exchange.responseHeaders.add("Location", "http://localhost:${target.address.port}/capture")
    exchange.sendResponseHeaders(302, -1)
    exchange.close()
  }
  target.start()
  origin.start()
  val client = OkHttpClient.Builder()
    .connectTimeout(3, TimeUnit.SECONDS)
    .readTimeout(3, TimeUnit.SECONDS)
    .authenticator(WebDavDigestAuthenticator("review-user", "synthetic-secret"))
    .build()
  try {
    val request = Request.Builder().url("http://127.0.0.1:${origin.address.port}/dav/file")
      .header("Authorization", "Basic cmV2aWV3LXVzZXI6c3ludGhldGljLXNlY3JldA==").build()
    client.newCall(request).execute().use { println("finalStatus=${it.code}") }
    println("crossOriginFirstAuthorization=${captures.getOrNull(0)}")
    val digest = captures.getOrNull(1).orEmpty()
    println("crossOriginSecondAuthorization=$digest")
    val parameters = Regex("([a-z]+)=\"([^\"]*)\"|([a-z]+)=([^, ]+)").findAll(digest)
      .associate { (it.groups[1]?.value ?: it.groups[3]!!.value) to (it.groups[2]?.value ?: it.groups[4]!!.value) }
    val ha1 = md5("review-user:unrelated-origin:synthetic-secret")
    val ha2 = md5("GET:/capture")
    val candidate = md5("$ha1:controlled-nonce:${parameters["nc"]}:${parameters["cnonce"]}:auth:$ha2")
    println("syntheticPasswordOfflineVerification=${candidate == parameters["response"]}")
    check(captures.size == 2 && captures[0] == null && digest.startsWith("Digest "))
    check(candidate == parameters["response"])
  } finally {
    origin.stop(0)
    target.stop(0)
    client.connectionPool.evictAll()
    client.dispatcher.executorService.shutdown()
  }
}
