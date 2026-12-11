package voice.features.webdav

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import voice.core.ui.icons.VoiceIcons
import voice.core.webdav.WebDavAutoBackupSettings
import voice.core.webdav.WebDavBackup
import voice.core.webdav.WebDavBackupDeleteResult
import voice.core.strings.R as StringsR

@Composable
internal fun WebDavBackupCleanupScreen(
  state: WebDavBackupViewState.Cleanup,
  autoSettings: WebDavAutoBackupSettings,
  listener: WebDavBackupViewModel,
) {
  BackHandler { if (!state.busy) listener.dismissBackupCleanup() }
  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text(stringResource(StringsR.string.webdav_cleanup_title)) },
        navigationIcon = {
          IconButton(onClick = listener::dismissBackupCleanup, enabled = !state.busy) {
            Icon(VoiceIcons.ArrowBack, contentDescription = stringResource(StringsR.string.webdav_auto_back))
          }
        },
        actions = {
          TextButton(onClick = listener::retryBackupCleanup, enabled = !state.busy && !state.loading) {
            Text(stringResource(StringsR.string.webdav_cleanup_refresh))
          }
        },
      )
    },
    bottomBar = {
      Surface(tonalElevation = 3.dp) {
        Column(modifier = Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
              stringResource(StringsR.string.webdav_cleanup_selected_count, state.selected.size, state.items.size),
              style = MaterialTheme.typography.labelLarge,
              modifier = Modifier.weight(1f),
            )
            TextButton(
              onClick = { listener.requestBackupCleanup(all = true) },
              enabled = !state.busy && !state.loading && !state.loadError && state.items.isNotEmpty(),
            ) {
              Text(
                stringResource(StringsR.string.webdav_cleanup_all),
                color = if (state.items.isNotEmpty() && !state.busy &&
                  !state.loadError
                ) {
                  MaterialTheme.colorScheme.error
                } else {
                  MaterialTheme.colorScheme.onSurfaceVariant
                },
              )
            }
          }
          Button(
            onClick = { listener.requestBackupCleanup() },
            enabled = state.canDelete,
            colors = ButtonDefaults.buttonColors(
              containerColor = MaterialTheme.colorScheme.error,
              contentColor = MaterialTheme.colorScheme.onError,
            ),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(stringResource(if (state.busy) StringsR.string.webdav_cleanup_deleting else StringsR.string.webdav_cleanup_selected))
          }
        }
      }
    },
  ) { padding ->
    LazyColumn(contentPadding = padding) {
      item(key = "scope") {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          state.location?.let { location ->
            val folder = location.folderUrl.removePrefix(location.serverBaseUrl).ifEmpty { "/" }
            Text("${location.serverName} · $folder", style = MaterialTheme.typography.titleSmall)
          }
          Text(
            stringResource(StringsR.string.webdav_cleanup_scope),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      state.result?.let { result ->
        item(key = "result") {
          val unsupported = (result as? WebDavBackupDeleteResult.Completed)?.unsupported.orEmpty()
          val failedCount = (result as? WebDavBackupDeleteResult.Completed)?.failed?.size ?: 0
          val message = when {
            result !is WebDavBackupDeleteResult.Completed -> when (result) {
              WebDavBackupDeleteResult.TargetChanged -> stringResource(StringsR.string.webdav_cleanup_target_changed)
              else -> stringResource(StringsR.string.webdav_cleanup_failed)
            }
            failedCount > 0 -> stringResource(StringsR.string.webdav_cleanup_partial, result.deleted.size, failedCount)
            unsupported.isNotEmpty() ->
              stringResource(StringsR.string.webdav_cleanup_unsupported, result.deleted.size, unsupported.size)
            else -> stringResource(StringsR.string.webdav_cleanup_done, result.deleted.size)
          }
          Text(
            message,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            color = if (result is WebDavBackupDeleteResult.Completed &&
              result.failed.isEmpty() && unsupported.isEmpty()
            ) {
              MaterialTheme.colorScheme.primary
            } else {
              MaterialTheme.colorScheme.error
            },
          )
        }
      }
      when {
        state.loading || state.busy -> item(key = "loading") {
          Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            CircularProgressIndicator()
            Text(
              stringResource(if (state.busy) StringsR.string.webdav_cleanup_deleting else StringsR.string.webdav_backup_existing_loading),
            )
          }
        }
        state.loadError -> item(key = "error") {
          Column(modifier = Modifier.padding(16.dp)) {
            Text(stringResource(StringsR.string.webdav_cleanup_list_failed), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = listener::retryBackupCleanup) {
              Text(stringResource(StringsR.string.common_error_generic_retry))
            }
          }
        }
        state.items.isEmpty() -> item(key = "empty") {
          Text(stringResource(StringsR.string.webdav_cleanup_empty), modifier = Modifier.padding(16.dp))
        }
        else -> {
          item(key = "selection") {
            Row(modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
              Text(
                stringResource(StringsR.string.webdav_cleanup_files),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
              )
              TextButton(onClick = listener::cleanupSelectAll, enabled = state.selected.size < state.items.size) {
                Text(stringResource(StringsR.string.webdav_scope_select_all))
              }
              TextButton(onClick = listener::cleanupClearSelection, enabled = state.selected.isNotEmpty()) {
                Text(stringResource(StringsR.string.webdav_scope_clear))
              }
            }
          }
          items(state.items, key = { it.fileName }) { backup ->
            val selected = backup.fileName in state.selected
            ListItem(
              modifier = Modifier.toggleable(selected, role = Role.Checkbox) { listener.cleanupSelectionChanged(backup.fileName, it) },
              content = {
                Text(
                  when {
                    backup.isStaging -> stringResource(StringsR.string.webdav_cleanup_staging_item)
                    else -> backup.label ?: stringResource(StringsR.string.webdav_backup_default_label)
                  },
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                )
              },
              supportingContent = {
                Column {
                  Text(backup.fileName, maxLines = 2, overflow = TextOverflow.Ellipsis)
                  Text(backupMeta(backup.lastModified, backup.size))
                }
              },
              trailingContent = { Checkbox(selected, onCheckedChange = null) },
            )
          }
        }
      }
    }
  }
  if (state.pending.isNotEmpty()) {
    AlertDialog(
      onDismissRequest = listener::dismissBackupCleanupConfirmation,
      title = { Text(stringResource(StringsR.string.webdav_cleanup_confirm_title)) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Text(stringResource(StringsR.string.webdav_cleanup_confirm_message, state.pending.size))
          LazyColumn(modifier = Modifier.heightIn(max = 180.dp)) {
            items(state.items.filter { it.fileName in state.pending }, key = { it.fileName }) { backup ->
              Text(backup.fileName, modifier = Modifier.padding(vertical = 4.dp))
            }
          }
          if (autoSettings.enabled && WebDavBackup.fileName(autoSettings.label) in state.pending) {
            Text(stringResource(StringsR.string.webdav_cleanup_auto_warning), color = MaterialTheme.colorScheme.error)
          }
        }
      },
      confirmButton = {
        TextButton(onClick = listener::confirmBackupCleanup) {
          Text(stringResource(StringsR.string.webdav_cleanup_confirm), color = MaterialTheme.colorScheme.error)
        }
      },
      dismissButton = {
        TextButton(onClick = listener::dismissBackupCleanupConfirmation) {
          Text(stringResource(StringsR.string.common_action_cancel))
        }
      },
    )
  }
}
