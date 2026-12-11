package voice.core.webdav

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import kotlin.test.assertEquals

/**
 * An unreadable settings file used to reach the caller as a plain decode error:
 * DataStore only runs its corruption handler for a [androidx.datastore.core.CorruptionException],
 * so the failure escaped on the main dispatcher and took the whole process down
 * on startup. The store must fall back to its default instead.
 */
@RunWith(AndroidJUnit4::class)
class WebDavStoreRecoveryTest {

  @get:Rule
  val files = TemporaryFolder()

  @Test
  fun `an unreadable server file falls back to the default instead of throwing`() = runTest {
    val root = files.newFolder()
    File(root, "datastore").mkdirs()
    // `{broken` is what a truncated or hand-edited file looks like.
    File(root, "datastore/webDavServers").writeText("{broken")

    val store = factory(root).create(
      serializer = ListSerializer(WebDavServer.serializer()),
      defaultValue = emptyList(),
      fileName = "webDavServers",
    )

    assertEquals(emptyList(), store.data.first())
  }

  @Test
  fun `an unreadable backup target falls back to its default instead of throwing`() = runTest {
    val root = files.newFolder()
    File(root, "datastore").mkdirs()
    File(root, "datastore/webDavBackupTarget").writeText("not json at all")

    val store = factory(root).create(
      serializer = WebDavBackupTarget.serializer(),
      defaultValue = WebDavBackupTarget(),
      fileName = "webDavBackupTarget",
    )

    assertEquals(WebDavBackupTarget(), store.data.first())
  }

  private fun factory(root: File): WebDavStoreFactory = WebDavStoreFactory(
    mockk<Application> {
      every { filesDir } returns root
      every { applicationContext } returns this
    },
  )
}
