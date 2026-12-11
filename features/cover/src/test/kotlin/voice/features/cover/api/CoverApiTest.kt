package voice.features.cover.api

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.runner.RunWith
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

@RunWith(AndroidJUnit4::class)
internal class CoverApiTest {

  @Test
  fun tokenAndSearchUseConfiguredHttpClient() = runBlocking {
    val requests = mutableListOf<Request>()
    val client = OkHttpClient.Builder()
      .addInterceptor { chain ->
        val request = chain.request()
        requests += request
        val body = when (request.url.encodedPath) {
          "/" -> "vqd=12345-67&"
          "/i.js" -> """
            {
              "next": null,
              "results": [
                {
                  "width": 450,
                  "height": 600,
                  "image": "https://example.com/cover.jpg",
                  "thumbnail": "https://example.com/thumbnail.jpg"
                }
              ]
            }
          """.trimIndent()
          else -> error("Unexpected cover request: ${request.url}")
        }
        Response.Builder()
          .request(request)
          .protocol(Protocol.HTTP_1_1)
          .code(200)
          .message("OK")
          .body(body.toResponseBody("application/json".toMediaType()))
          .build()
      }
      .build()
    val module = object : CoverModule {}
    val api = CoverApi(module.internalApi(client))
    val query = "unicorns"

    val token = assertNotNull(api.token(query))
    assertEquals("12345-67", token)
    val response = api.search(query = query, auth = token)
    assertEquals(
      listOf(
        SearchResponse.ImageResult(
          width = 450,
          height = 600,
          image = "https://example.com/cover.jpg",
          thumbnail = "https://example.com/thumbnail.jpg",
        ),
      ),
      response.results,
    )
    assertEquals(listOf("/", "/i.js"), requests.map { it.url.encodedPath })
    assertEquals(query, requests[0].url.queryParameter("q"))
    assertEquals(query, requests[1].url.queryParameter("q"))
    assertEquals(token, requests[1].url.queryParameter("vqd"))
  }
}
