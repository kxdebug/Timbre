package voice.features.bookOverview.collections.ui

import androidx.compose.runtime.saveable.listSaver
import voice.features.bookOverview.collections.model.ShelfCollection

internal val FolderDialogSaver = listSaver<FolderDialog?, String>(
  save = { it.savedState() },
  restore = ::restoreFolderDialog,
)

internal fun FolderDialog?.savedState(): List<String> = when (this) {
  null -> listOf("none")
  is FolderDialog.Editor -> folder?.let { listOf("editor") + it.savedState() } ?: listOf("create")
  is FolderDialog.CloudCover -> listOf("cloud_cover", key)
  is FolderDialog.DeleteMany -> listOf("delete_many", confirming.toString()) + selectedIds
  is FolderDialog.AddBooks -> listOf("add") + folder.savedState()
  is FolderDialog.ExportBooks -> listOf("export") + folder.savedState()
  is FolderDialog.EmptyAction -> listOf("empty_action", purpose?.name.orEmpty(), reason.name)
  FolderDialog.Reorder -> listOf("reorder")
  is FolderDialog.PickFolders -> listOf("pick", purpose.name) + sources
  is FolderDialog.ConfirmMerge -> listOf("merge_confirm", targetId) + sources
  FolderDialog.Error -> listOf("error")
}

internal fun restoreFolderDialog(values: List<String>): FolderDialog? {
  // Only the dialogs that carry a folder read one, so a pick list that happens
  // to hold three values is never mistaken for a folder.
  fun folderAt(index: Int): ShelfCollection? {
    if (values.size != index + 3) return null
    return ShelfCollection(values[index], values[index + 1], values[index + 2].ifEmpty { null })
  }
  return when (values.firstOrNull()) {
    "create" -> FolderDialog.Editor(null)
    "editor" -> folderAt(1)?.let { FolderDialog.Editor(it) }
    "cloud_cover" -> values.getOrNull(1)?.takeIf(String::isNotBlank)?.let(FolderDialog::CloudCover)
    "add" -> folderAt(1)?.let { FolderDialog.AddBooks(it) }
    "export" -> folderAt(1)?.let { FolderDialog.ExportBooks(it) }
    "empty_action" -> {
      val purpose = values.getOrNull(1)?.takeIf(String::isNotBlank)?.let { name ->
        FolderPickPurpose.entries.firstOrNull { it.name == name }
      }
      val reason = FolderActionEmpty.entries.firstOrNull { it.name == values.getOrNull(2) } ?: return null
      FolderDialog.EmptyAction(purpose, reason)
    }
    "reorder" -> FolderDialog.Reorder
    "pick" -> {
      val purpose = FolderPickPurpose.entries.firstOrNull { it.name == values.getOrNull(1) } ?: return null
      FolderDialog.PickFolders(purpose, values.drop(2).filterTo(linkedSetOf(), String::isNotBlank))
    }
    "merge_confirm" -> {
      val targetId = values.getOrNull(1)?.takeIf(String::isNotBlank) ?: return null
      val sources = values.drop(2).filterTo(linkedSetOf(), String::isNotBlank)
      // a confirmation that cannot dissolve anything would only show a no-op
      FolderDialog.ConfirmMerge(sources, targetId).takeIf { (sources - targetId).isNotEmpty() }
    }
    "delete_many" -> {
      val confirming = values.getOrNull(1)?.toBooleanStrictOrNull() ?: return null
      val ids = values.drop(2).filterTo(linkedSetOf(), String::isNotBlank)
      FolderDialog.DeleteMany(ids, confirming && ids.isNotEmpty())
    }
    "error" -> FolderDialog.Error
    else -> null
  }
}

private fun ShelfCollection.savedState(): List<String> = listOf(id, name, coverFileName.orEmpty())
