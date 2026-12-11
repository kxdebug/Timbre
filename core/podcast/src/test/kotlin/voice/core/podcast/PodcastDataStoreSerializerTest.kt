package voice.core.podcast

import kotlinx.coroutines.test.runTest
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PodcastDataStoreSerializerTest {
  private val json = Json { ignoreUnknownKeys = true }

  private fun serializer() = PodcastDataStoreSerializer(emptyList<PodcastFeed>(), json, ListSerializer(PodcastFeed.serializer()))

  @Test
  fun `io failure is propagated instead of looking like an empty subscription list`() = runTest {
    val error = assertFailsWith<IOException> {
      serializer().readFrom(object : InputStream() {
        override fun read(): Int = throw IOException("disk unavailable")
      })
    }
    assertEquals("disk unavailable", error.message)
  }

  @Test
  fun `malformed json falls back to the default value`() = runTest {
    val value = serializer().readFrom(ByteArrayInputStream("{not json".encodeToByteArray()))
    assertTrue(value.isEmpty())
  }
}
