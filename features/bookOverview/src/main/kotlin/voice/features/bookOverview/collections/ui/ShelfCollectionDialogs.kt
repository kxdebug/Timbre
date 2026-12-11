package voice.features.bookOverview.collections.ui

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import voice.core.data.BookId
import voice.core.logging.api.Logger
import voice.core.ui.icons.VoiceIcons
import voice.features.bookOverview.R
import voice.features.bookOverview.collections.model.SHELF_COLLECTION_NAME_MAX_LENGTH
import voice.features.bookOverview.collections.model.ShelfCollection
import voice.features.bookOverview.collections.model.bookCounts
import voice.features.bookOverview.collections.model.isValidShelfCollectionName
import voice.features.bookOverview.collections.model.uniqueShelfBooks
import voice.features.bookOverview.overview.BookOverviewItemViewState

@Composable
internal fun ShelfCollectionDialogs(
  ui: ShelfCollectionsUi,
  books: Collection<Map<BookId, State<BookOverviewItemViewState>>>,
  booksLoaded: Boolean,
  pendingBookIds: Set<BookId> = emptySet(),
) {
  val dialog = ui.dialog
  // The folder lists need to know how many books each folder holds, and the move
  // needs the ids that are really on the shelf, so both are derived once here.
  val counts = remember(books, ui.state) { ui.state.bookCounts(books) }
  val knownBooks = remember(books) { uniqueShelfBooks(books).keys }
  val mainCount = remember(counts, knownBooks) { (knownBooks.size - counts.values.sum()).coerceAtLeast(0) }
  BackHandler(enabled = ui.activeFolder != null && dialog == null) { ui.close() }
  when (dialog) {
    is FolderDialog.Editor -> key(dialog.folder?.id) { FolderEditor(ui, dialog.folder) }
    is FolderDialog.CloudCover -> key(dialog.key) { CloudCoverEditor(ui, dialog.key) }
    is FolderDialog.AddBooks -> ShelfAddBooksDialog(ui, dialog.folder, books, booksLoaded, pendingBookIds)
    is FolderDialog.DeleteMany -> ShelfDeleteFoldersDialog(ui, dialog)
    is FolderDialog.ExportBooks -> ShelfExportBooksDialog(ui, dialog.folder, books, booksLoaded)
    is FolderDialog.EmptyAction -> ShelfEmptyFolderActionDialog(ui, dialog.purpose, dialog.reason)
    FolderDialog.Reorder -> ShelfReorderDialog(ui)
    is FolderDialog.PickFolders -> ShelfPickFoldersDialog(ui, dialog, counts, mainCount, knownBooks)
    is FolderDialog.ConfirmMerge -> ShelfConfirmMergeDialog(ui, dialog)
    FolderDialog.Error -> AlertDialog(
      onDismissRequest = ui::dismiss,
      containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
      titleContentColor = MaterialTheme.colorScheme.onSurface,
      textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
      text = { FolderError(ui.failure ?: ShelfCollectionFailure.Storage) },
      confirmButton = { FolderCancel(ui) },
    )
    null -> Unit
  }
}

@Composable
private fun ShelfEmptyFolderActionDialog(
  ui: ShelfCollectionsUi,
  purpose: FolderPickPurpose?,
  reason: FolderActionEmpty,
) {
  val title = stringResource(
    when (purpose) {
      FolderPickPurpose.ImportTarget -> R.string.shelf_menu_import
      FolderPickPurpose.ExportSource -> R.string.shelf_menu_export
      FolderPickPurpose.MoveSource -> R.string.shelf_menu_move
      FolderPickPurpose.MergeSources -> R.string.shelf_menu_merge
      FolderPickPurpose.MoveTarget -> R.string.shelf_dialog_move_target_title
      FolderPickPurpose.MergeTarget -> R.string.shelf_dialog_merge_target_title
      null -> R.string.shelf_collection_delete_many
    },
  )
  val message = stringResource(
    when (reason) {
      FolderActionEmpty.NoFolders -> R.string.shelf_action_empty_no_folders
      FolderActionEmpty.NeedTwoFolders -> R.string.shelf_action_empty_need_two_folders
      FolderActionEmpty.EmptyFolder -> R.string.shelf_action_empty_folder
    },
  )
  AlertDialog(
    onDismissRequest = ui::dismiss,
    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    titleContentColor = MaterialTheme.colorScheme.onSurface,
    textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    icon = {
      Icon(
        imageVector = VoiceIcons.Folder,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
      )
    },
    title = { Text(title) },
    text = { Text(message) },
    confirmButton = {
      TextButton(onClick = {
        ui.dismiss()
        ui.create()
      }) {
        Text(stringResource(R.string.shelf_action_empty_create))
      }
    },
    dismissButton = { FolderCancel(ui) },
  )
}

/**
 * Cover of a cloud directory. Its name belongs to the drive, so the dialog
 * says so instead of offering a rename that could never be saved.
 */
@Composable
private fun CloudCoverEditor(
  ui: ShelfCollectionsUi,
  key: String,
) {
  var coverUri by rememberSaveable(key) { mutableStateOf<Uri?>(null) }
  var resetCover by rememberSaveable(key) { mutableStateOf(false) }
  val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
    if (uri != null) {
      coverUri = uri
      resetCover = false
    }
  }
  val currentCover = if (resetCover) null else ui.cloudCoverFile(key)
  AlertDialog(
    onDismissRequest = ui::dismiss,
    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    titleContentColor = MaterialTheme.colorScheme.onSurface,
    textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    title = { Text(stringResource(R.string.shelf_cloud_edit_cover)) },
    text = {
      Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(stringResource(R.string.shelf_cloud_name_readonly), style = MaterialTheme.typography.bodyMedium)
        CloudCoverImage(
          data = coverUri ?: currentCover,
          modifier = Modifier.align(Alignment.CenterHorizontally).size(92.dp),
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
          TextButton(onClick = { picker.launch("image/*") }, enabled = !ui.busy) {
            Text(stringResource(R.string.shelf_collection_choose_cover), textAlign = TextAlign.Center)
          }
          TextButton(
            enabled = !ui.busy && (coverUri != null || currentCover != null),
            onClick = {
              coverUri = null
              resetCover = true
            },
          ) {
            Text(stringResource(R.string.shelf_collection_default_cover), textAlign = TextAlign.Center)
          }
        }
        FolderError(ui.failure)
        if (ui.busy) FolderBusy()
      }
    },
    confirmButton = {
      TextButton(
        enabled = !ui.busy && !ui.loading && !ui.loadFailed,
        onClick = { ui.saveCloudCover(key, coverUri, resetCover) },
      ) {
        Text(stringResource(R.string.shelf_collection_save))
      }
    },
    dismissButton = { FolderCancel(ui) },
  )
}

@Composable
private fun FolderEditor(
  ui: ShelfCollectionsUi,
  folder: ShelfCollection?,
) {
  var name by rememberSaveable(folder?.id) { mutableStateOf(folder?.name.orEmpty()) }
  var coverUri by rememberSaveable(folder?.id) { mutableStateOf<Uri?>(null) }
  var resetCover by rememberSaveable(folder?.id) { mutableStateOf(false) }
  val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
    if (uri != null) {
      coverUri = uri
      resetCover = false
    }
  }
  val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
    if (uri != null) {
      ui.importLocalFolder(uri, name)
    }
  }
  val trimmed = name.trim()
  val duplicate = trimmed.isNotEmpty() && ui.state.collections.any { it.id != folder?.id && it.name.equals(trimmed, ignoreCase = true) }
  val validName = isValidShelfCollectionName(name) && !duplicate
  val currentCover = if (resetCover) null else folder?.let(ui::coverFile)
  val ready = !ui.busy && !ui.loading && !ui.loadFailed
  AlertDialog(
    onDismissRequest = ui::dismiss,
    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    titleContentColor = MaterialTheme.colorScheme.onSurface,
    textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    title = { Text(stringResource(if (folder == null) R.string.shelf_collection_create else R.string.shelf_collection_edit)) },
    text = {
      Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        OutlinedTextField(
          value = name,
          onValueChange = { name = it },
          modifier = Modifier.fillMaxWidth(),
          enabled = ready,
          singleLine = true,
          isError = name.isNotBlank() && !validName,
          label = { Text(stringResource(R.string.shelf_collection_name)) },
          supportingText = {
            Text("${trimmed.length}/$SHELF_COLLECTION_NAME_MAX_LENGTH")
          },
        )
        if (duplicate) {
          Text(stringResource(R.string.shelf_collection_duplicate), color = MaterialTheme.colorScheme.error)
        } else if (name.isNotBlank() && !isValidShelfCollectionName(name)) {
          Text(
            stringResource(R.string.shelf_dialog_folder_name_invalid, SHELF_COLLECTION_NAME_MAX_LENGTH),
            color = MaterialTheme.colorScheme.error,
          )
        }
        ShelfFolderCover(
          data = coverUri ?: currentCover,
          modifier = Modifier.align(Alignment.CenterHorizontally).size(92.dp),
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
          TextButton(onClick = { picker.launch("image/*") }, enabled = !ui.busy) {
            Text(stringResource(R.string.shelf_collection_choose_cover), textAlign = TextAlign.Center)
          }
          TextButton(
            enabled = !ui.busy && (coverUri != null || currentCover != null),
            onClick = {
              coverUri = null
              resetCover = true
            },
          ) {
            Text(stringResource(R.string.shelf_collection_default_cover), textAlign = TextAlign.Center)
          }
        }
        // Only offered while creating: an existing folder is filed into, not
        // imported. It sits under the cover so it reads as a second way to fill
        // the folder, never as a rival of "Save".
        if (folder == null && ui.canImportLocalFolder) {
          ImportLocalFolder(
            enabled = ready && (trimmed.isEmpty() || isValidShelfCollectionName(name)),
            onClick = {
              try {
                folderPicker.launch(null)
              } catch (e: ActivityNotFoundException) {
                Logger.w(e, "Could not pick a folder to import")
              }
            },
          )
        }
        FolderError(ui.failure)
        if (ui.busy) FolderBusy(importing = ui.importing)
      }
    },
    confirmButton = {
      TextButton(
        enabled = ready && validName,
        onClick = { ui.save(folder?.id, name, coverUri, resetCover) },
      ) {
        Text(stringResource(R.string.shelf_collection_save))
      }
    },
    dismissButton = { FolderCancel(ui) },
  )
}

/**
 * The quiet second way to fill a new folder: pick one of the device.
 *
 * It is a plain text action with a one-line explanation, so the name field and
 * "Save" stay the primary flow and this reads as an optional shortcut.
 */
@Composable
private fun ImportLocalFolder(
  enabled: Boolean,
  onClick: () -> Unit,
) {
  Column(modifier = Modifier.fillMaxWidth()) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
    TextButton(
      onClick = onClick,
      enabled = enabled,
      modifier = Modifier.fillMaxWidth(),
      colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
      ) {
        Icon(VoiceIcons.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.size(8.dp))
        Text(stringResource(R.string.shelf_collection_import_local), style = MaterialTheme.typography.labelLarge)
      }
    }
    Text(
      text = stringResource(R.string.shelf_collection_import_local_hint),
      modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
    )
  }
}

@Composable
internal fun FolderCancel(ui: ShelfCollectionsUi) {
  TextButton(enabled = !ui.busy, onClick = ui::dismiss) {
    Text(stringResource(R.string.shelf_collection_cancel))
  }
}

@Composable
internal fun FolderBusy(importing: Boolean = false) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
    Text(
      stringResource(if (importing) R.string.shelf_dialog_importing_local else R.string.shelf_dialog_working),
      style = MaterialTheme.typography.bodySmall,
    )
  }
}

@Composable
internal fun FolderError(failure: ShelfCollectionFailure?) {
  val text = when (failure) {
    null -> return
    ShelfCollectionFailure.Invalid -> R.string.shelf_collection_error_invalid
    ShelfCollectionFailure.Empty -> R.string.shelf_collection_import_empty
    ShelfCollectionFailure.AlreadyRegistered -> R.string.shelf_collection_import_registered
    ShelfCollectionFailure.Storage -> R.string.shelf_collection_error_storage
  }
  Text(stringResource(text), color = MaterialTheme.colorScheme.error)
}
