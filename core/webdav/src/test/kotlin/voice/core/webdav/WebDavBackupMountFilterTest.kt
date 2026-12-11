package voice.core.webdav

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
class WebDavBackupMountFilterTest {

  private fun filter(vararg urls: String): WebDavBackupMountFilter {
    return WebDavBackupMountFilter(
      MemoryDataStore(
        urls.map {
          WebDavBookSource(
            serverId = "server",
            url = it,
            displayName = "folder",
            mode = WebDavBookSource.Mode.LibraryRoot,
            isDirectory = true,
          )
        },
      ),
    )
  }

  @Test
  fun `an id below a mapped folder is mounted`() = runTest {
    val state = filter("http://nas.test/yousheng").mountState(
      listOf("http://nas.test/yousheng/book"),
    )

    assertEquals(mapOf("http://nas.test/yousheng/book" to true), state)
  }

  @Test
  fun `the mapped folder itself is mounted`() = runTest {
    val state = filter("http://nas.test/yousheng").mountState(
      listOf("http://nas.test/yousheng"),
    )

    assertEquals(mapOf("http://nas.test/yousheng" to true), state)
  }

  @Test
  fun `an id of a removed folder is not mounted`() = runTest {
    val state = filter().mountState(
      listOf("http://nas.test/yousheng/book"),
    )

    assertEquals(mapOf("http://nas.test/yousheng/book" to false), state)
  }

  @Test
  fun `a sibling folder is not mounted`() = runTest {
    val state = filter("http://nas.test/yousheng").mountState(
      listOf("http://nas.test/yousheng2/book"),
    )

    assertEquals(mapOf("http://nas.test/yousheng2/book" to false), state)
  }

  @Test
  fun `ids of other modules stay absent`() = runTest {
    val state = filter("http://nas.test/yousheng").mountState(
      listOf("content://library/a", "cloud://quark/quark%3Au1/f1", "online://book/source/1"),
    )

    assertEquals(emptyMap(), state)
  }

  @Test
  fun `https ids are owned as well`() = runTest {
    val state = filter("https://nas.test/yousheng").mountState(
      listOf("https://nas.test/yousheng/book"),
    )

    assertEquals(mapOf("https://nas.test/yousheng/book" to true), state)
  }
}
