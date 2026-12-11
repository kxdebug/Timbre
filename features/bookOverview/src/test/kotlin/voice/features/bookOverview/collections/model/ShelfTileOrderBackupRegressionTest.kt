package voice.features.bookOverview.collections.model

import android.app.Application
import android.content.ContentResolver
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import voice.core.data.BookId
import voice.core.data.backup.BackupBookSelection
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class ShelfTileOrderBackupRegressionTest {
  @get:Rule
  val files = TemporaryFolder()

  @Test
  fun ordinaryFolderOrderAndMembershipRoundTrip() = runTest {
    val source = populatedStore()
    assertRoundTrip(source, listOf("A", "B"))
  }

  @Test
  fun manualTileOrderSurvivesBackupRoundTrip() = runTest {
    val source = populatedStore()
    assertRoundTrip(source, listOf("A", "B"))
    val folders = source.state.first().collections
    val order = listOf(folders[1].id, folders[0].id)

    source.reorderTiles(order, folders.mapTo(mutableSetOf()) { it.id })

    assertEquals(
      listOf("B", "A"),
      displayedNames(source.state.first()),
      "Prerequisite: reorderTiles must change the actual shelf projection",
    )
    assertRoundTrip(source, listOf("B", "A"))
  }

  private suspend fun populatedStore(): ShelfCollectionsStore {
    val source = store(files.newFolder())
    source.save(null, "A", null, false)
    source.save(null, "B", null, false)
    val (a, b) = source.state.first().collections
    source.moveAll(listOf(BookId("validation-book-A")), a.id)
    source.moveAll(listOf(BookId("validation-book-B")), b.id)
    assertEquals(listOf("A", "B"), displayedNames(source.state.first()))
    return source
  }

  private suspend fun assertRoundTrip(
    source: ShelfCollectionsStore,
    expectedNames: List<String>,
  ) {
    val before = source.state.first()
    val ids = before.bookFolders.keys
    assertEquals(2, ids.size, "Every backed up folder must hold a selected book")
    val contribution = ShelfCollectionsBackupContributor(source).save(BackupBookSelection.All, ids)
    val destination = store(files.newFolder())

    val restored = ShelfCollectionsBackupContributor(destination).restore(
      contribution.payload,
      BackupBookSelection.All,
      ids.associateWith { it },
    )

    val after = destination.state.first()
    assertEquals(2, restored.restored)
    assertTrue(restored.warnings.isEmpty())
    assertEquals(before.bookFolders, after.bookFolders, "Membership must survive independently of display order")
    assertEquals(expectedNames, displayedNames(after), "BSH-03: restore must keep the visible order established by reorderTiles")
  }

  private fun displayedNames(state: ShelfCollectionsState): List<String> =
    shelfTiles(state.collections, emptyList(), state.tileOrder).map { tile ->
      when (tile) {
        is ShelfTile.Folder -> tile.folder.name
        is ShelfTile.Cloud -> error("This scenario has no cloud directories")
      }
    }

  private fun store(root: File): ShelfCollectionsStore = ShelfCollectionsStore(
    mockk<Application> {
      every { filesDir } returns root
      every { contentResolver } returns mockk<ContentResolver>()
    },
  )
}
