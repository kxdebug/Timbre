package voice.core.online

import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OnlineAutoCacheIndexTest {

  private val file = createTempDirectory("auto-index").toFile().resolve("auto.json")

  private fun ref(
    chapterId: String,
    bookId: String = "b1",
    source: String = "A",
  ) = OnlineChapterRef(source, bookId, chapterId)

  @Test
  fun `records bytes per chapter and per book`() {
    val index = OnlineAutoCacheIndex(file)
    index.record(ref("c1"), bytes = 1_000L, nowMs = 10L)
    index.record(ref("c2"), bytes = 2_000L, nowMs = 20L)
    index.record(ref("c9", bookId = "b2"), bytes = 500L, nowMs = 30L)

    assertEquals(2, index.count("A", "b1"))
    assertEquals(3_000L, index.bytes("A", "b1"))
    assertEquals(3_500L, index.totalBytes())
    assertEquals(1, index.count("A", "b2"))
  }

  @Test
  fun `survives a reload from disk`() {
    OnlineAutoCacheIndex(file).apply {
      record(ref("c1"), bytes = 1_000L, nowMs = 10L)
      record(ref("c2"), bytes = 2_000L, nowMs = 20L)
    }

    val reloaded = OnlineAutoCacheIndex(file)

    assertEquals(2, reloaded.count("A", "b1"))
    assertEquals(3_000L, reloaded.bytes("A", "b1"))
  }

  @Test
  fun `an unreadable file starts empty instead of failing`() {
    file.parentFile?.mkdirs()
    file.writeText("{not json", Charsets.UTF_8)

    val index = OnlineAutoCacheIndex(file)

    assertEquals(0L, index.totalBytes())
    index.record(ref("c1"), bytes = 10L, nowMs = 1L)
    assertEquals(1, index.count("A", "b1"))
  }

  @Test
  fun `entries come back oldest first so eviction drops the right chapter`() {
    val index = OnlineAutoCacheIndex(file)
    index.record(ref("c2"), bytes = 2_000L, nowMs = 20L)
    index.record(ref("c1"), bytes = 1_000L, nowMs = 10L)

    assertEquals(listOf("c1", "c2"), index.entries().map { it.chapterId })
  }

  @Test
  fun `removes one chapter and one book`() {
    val index = OnlineAutoCacheIndex(file)
    index.record(ref("c1"), bytes = 1_000L, nowMs = 10L)
    index.record(ref("c2"), bytes = 2_000L, nowMs = 20L)
    index.record(ref("c3", bookId = "b2"), bytes = 500L, nowMs = 30L)

    index.remove(ref("c2"))
    assertNull(index.entryFor(ref("c2")))
    assertEquals(1_000L, index.bytes("A", "b1"))

    index.removeBook("A", "b1")
    assertEquals(0L, index.bytes("A", "b1"))
    assertEquals(500L, index.totalBytes())
  }
}
