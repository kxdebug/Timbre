package voice.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class BookshelfRemoteMigrationBoundaryDeviceTest {
  @Test
  fun bsh02OverlappingRootsRejectBeforeChangingRoomShelfOrServer(): Unit = runBlocking(Dispatchers.IO) {
    val owner: Application = ApplicationProvider.getApplicationContext()
    assertEquals(BookshelfRemoteMigrationFixtures.VALIDATION_PACKAGE, owner.packageName)
    val root = File(owner.cacheDir, "bookshelf-migration-boundary-${UUID.randomUUID()}")
    assertTrue(root.mkdirs())
    BookshelfRemoteMigrationFixtures(owner, root).use { fixture ->
      val folderId = fixture.seed()
      assertEquals(folderId, fixture.collections.state.first().bookFolders[fixture.oldBook.value])
      val room = fixture.roomState()
      val shelf = fixture.collections.state.first()
      val servers = fixture.servers.data.first()
      val sources = fixture.sources.data.first()
      val current = fixture.currentBook.data.first()
      val backup = fixture.backup()
      val old = BookshelfRemoteMigrationFixtures.OLD_BASE
      for (overlap in listOf("$old/moved/", old.substringBeforeLast('/'))) {
        assertFailsWith<IllegalArgumentException> { fixture.saveAddress(overlap) }
        assertEquals(room, fixture.roomState())
        assertEquals(shelf, fixture.collections.state.first())
        assertEquals(servers, fixture.servers.data.first())
        assertEquals(sources, fixture.sources.data.first())
        assertEquals(current, fixture.currentBook.data.first())
        assertEquals(backup, fixture.backup())
      }
    }
  }
}
