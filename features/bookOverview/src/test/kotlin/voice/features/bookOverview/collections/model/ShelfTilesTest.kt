package voice.features.bookOverview.collections.model

import voice.core.cloudDrive.CloudDriveEntry
import voice.core.cloudDrive.CloudDriveMapping
import kotlin.test.Test
import kotlin.test.assertEquals

class ShelfTilesTest {
  private val history = ShelfCollection("history", "History")
  private val science = ShelfCollection("science", "Science")
  private val quark = CloudDriveMapping("quark:user", "quark", CloudDriveEntry("one", "yousheng", true))
  private val other = CloudDriveMapping("quark:user", "quark", CloudDriveEntry("two", "Other", true))

  @Test
  fun `cloud directories join the folder row behind the folders until an order is saved`() {
    val tiles = shelfTiles(listOf(history, science), listOf(quark, other), emptyList())

    assertEquals(
      listOf(
        ShelfTile.Folder(history),
        ShelfTile.Folder(science),
        ShelfTile.Cloud(quark),
        ShelfTile.Cloud(other),
      ),
      tiles,
    )
  }

  @Test
  fun `one saved order moves folders and cloud directories together`() {
    val tiles = shelfTiles(
      listOf(history, science),
      listOf(quark, other),
      listOf(quark.tileKey, science.id, other.tileKey, history.id),
    )

    assertEquals(
      listOf(
        ShelfTile.Cloud(quark),
        ShelfTile.Folder(science),
        ShelfTile.Cloud(other),
        ShelfTile.Folder(history),
      ),
      tiles,
    )
  }

  @Test
  fun `a tile the saved order does not know keeps its natural place at the end`() {
    val tiles = shelfTiles(
      listOf(history, science),
      listOf(quark, other),
      listOf(other.tileKey, "gone", history.id),
    )

    assertEquals(
      listOf(
        ShelfTile.Cloud(other),
        ShelfTile.Folder(history),
        ShelfTile.Folder(science),
        ShelfTile.Cloud(quark),
      ),
      tiles,
    )
  }

  @Test
  fun `cloud keys never collide with folder ids`() {
    assertEquals("cloud:quark:user/one", quark.tileKey)
    assertEquals("cloud:quark:user/two", other.tileKey)
  }
}
