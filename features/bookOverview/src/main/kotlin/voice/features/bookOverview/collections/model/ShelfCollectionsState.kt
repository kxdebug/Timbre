package voice.features.bookOverview.collections.model

import kotlinx.serialization.Serializable

@Serializable
data class ShelfCollection(
  val id: String,
  val name: String,
  val coverFileName: String? = null,
  /**
   * When the folder was created or last renamed. A restore compares it with the
   * backup's value so an older backup cannot undo a newer rename. Absent (0) in
   * folders written before this was tracked, which keeps every old backup from
   * renaming anything.
   */
  val updatedAt: Long = 0,
)

@Serializable
data class ShelfCollectionsState(
  val collections: List<ShelfCollection> = emptyList(),
  val bookFolders: Map<String, String> = emptyMap(),
  val createFolderHintShown: Boolean = false,
  /**
   * The order of the shelf row: folder ids and cloud directory keys in one
   * list. Absent (empty) in states written before cloud directories joined the
   * row, which leaves every tile in its natural position.
   */
  val tileOrder: List<String> = emptyList(),
  /** Cover file of a cloud directory, by its tile key. */
  val cloudCovers: Map<String, String> = emptyMap(),
)
