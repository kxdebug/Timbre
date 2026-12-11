package voice.features.bookOverview.collections.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import voice.core.ui.icons.VoiceIcons
import voice.features.bookOverview.R
import voice.features.bookOverview.collections.model.ShelfTile

/**
 * Batch removal of the shelf row. Folders and cloud directories leave in
 * different ways - a folder hands its books back to the main shelf, a cloud
 * directory only loses its shortcut - so the dialog says which is which
 * instead of claiming one behaviour for both.
 */
@Composable
internal fun ShelfDeleteFoldersDialog(
  ui: ShelfCollectionsUi,
  selection: FolderDialog.DeleteMany,
) {
  val tiles = ui.tiles
  val selected = tiles.filter { it.key in selection.selectedIds }
  val count = selected.size
  val allSelected = count == tiles.size && tiles.isNotEmpty()
  val selectedFolders = selected.count { it is ShelfTile.Folder }
  val selectedClouds = selected.count { it is ShelfTile.Cloud }
  AlertDialog(
    onDismissRequest = if (selection.confirming) ui::backToFolderSelection else ui::dismiss,
    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    titleContentColor = MaterialTheme.colorScheme.onSurface,
    textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    title = {
      Text(
        if (selection.confirming) {
          pluralStringResource(R.plurals.shelf_collection_delete_many_confirm, count, count)
        } else {
          stringResource(R.string.shelf_collection_delete_many)
        },
      )
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          stringResource(
            when {
              !selection.confirming -> R.string.shelf_collection_delete_many_hint
              selectedClouds == 0 -> R.string.shelf_collection_delete_many_message
              selectedFolders == 0 -> R.string.shelf_cloud_delete_many_message
              else -> R.string.shelf_collection_delete_many_mixed_message
            },
          ),
        )
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
          Text(
            pluralStringResource(R.plurals.shelf_collection_folders_selected, count, count),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
          )
          if (!selection.confirming) {
            TextButton(onClick = ui::selectAllFoldersForDeletion, enabled = ui.canMutate && tiles.isNotEmpty()) {
              Text(
                stringResource(
                  if (allSelected) R.string.shelf_dialog_clear_selection else R.string.shelf_dialog_select_all,
                ),
              )
            }
          }
        }
        LazyColumn(Modifier.heightIn(max = 320.dp)) {
          items(tiles, key = { it.key }) { tile ->
            val checked = tile.key in selection.selectedIds
            if (selection.confirming && !checked) return@items
            val cloud = tile is ShelfTile.Cloud
            ShelfFolderRow(
              title = when (tile) {
                is ShelfTile.Folder -> tile.folder.name
                is ShelfTile.Cloud -> cloudTileTitle(tile.mapping)
              },
              subtitle = if (cloud) stringResource(R.string.shelf_cloud_subtitle) else null,
              icon = if (cloud) VoiceIcons.CloudDrive else VoiceIcons.Folder,
              checked = checked,
              showCheck = !selection.confirming,
              enabled = !selection.confirming && ui.canMutate,
              onClick = { ui.selectFolderForDeletion(tile.key, !checked) },
            )
          }
        }
        if (ui.failed) {
          FolderError(ui.failure)
        }
        if (ui.busy) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            Text(stringResource(R.string.shelf_dialog_working), style = MaterialTheme.typography.bodySmall)
          }
        }
      }
    },
    confirmButton = {
      TextButton(
        enabled = ui.canMutate && count > 0,
        onClick = if (selection.confirming) ui::deleteSelectedFolders else ui::confirmSelectedFolderDeletion,
      ) {
        Text(
          pluralStringResource(R.plurals.shelf_collection_delete_selected_folders, count, count),
          color = if (count > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    },
    dismissButton = {
      TextButton(
        onClick = if (selection.confirming) ui::backToFolderSelection else ui::dismiss,
        enabled = !ui.busy,
      ) {
        Text(stringResource(if (selection.confirming) R.string.shelf_collection_back_to_selection else R.string.shelf_collection_cancel))
      }
    },
  )
}
