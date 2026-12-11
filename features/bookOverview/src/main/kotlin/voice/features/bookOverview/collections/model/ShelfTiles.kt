package voice.features.bookOverview.collections.model

import voice.core.cloudDrive.CloudDriveMapping

/**
 * The one row of the shelf: shelf folders and mapped cloud directories are
 * tiles of the same list, so they share one order and one set of actions.
 *
 * A cloud directory is not a shelf folder: it holds no shelf books, its name
 * comes from the drive and it can only be removed as a shortcut. Everything
 * that differs is spelled out in the UI instead of failing silently.
 */
internal sealed interface ShelfTile {
  val key: String

  data class Folder(val folder: ShelfCollection) : ShelfTile {
    override val key: String get() = folder.id
  }

  data class Cloud(val mapping: CloudDriveMapping) : ShelfTile {
    override val key: String get() = cloudTileKey(mapping.accountId, mapping.entry.id)
  }
}

/** Key of a cloud directory in the shared tile order. */
internal fun cloudTileKey(
  accountId: String,
  entryId: String,
): String = "cloud:$accountId/$entryId"

internal val CloudDriveMapping.tileKey: String get() = cloudTileKey(accountId, entry.id)

/**
 * The tiles of the shelf row in their saved order. A key the saved order does
 * not know keeps its natural position at the end: folders in the order they
 * were created, then cloud directories in the order the drives report them.
 * That keeps a newly added folder or a newly mapped directory visible without
 * having to write an order for it first.
 */
internal fun shelfTiles(
  folders: List<ShelfCollection>,
  clouds: List<CloudDriveMapping>,
  tileOrder: List<String>,
): List<ShelfTile> {
  val foldersByKey = folders.associateBy { it.id }
  val cloudsByKey = clouds.associateBy { it.tileKey }
  val ordered = LinkedHashMap<String, ShelfTile>()
  tileOrder.forEach { key ->
    val tile = foldersByKey[key]?.let(ShelfTile::Folder) ?: cloudsByKey[key]?.let(ShelfTile::Cloud)
    if (tile != null) ordered[key] = tile
  }
  folders.forEach { folder -> ordered.putIfAbsent(folder.id, ShelfTile.Folder(folder)) }
  clouds.forEach { mapping -> ordered.putIfAbsent(mapping.tileKey, ShelfTile.Cloud(mapping)) }
  return ordered.values.toList()
}
