package voice.features.webdav

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import voice.core.data.backup.BackupBookBlocker
import voice.core.data.backup.BackupBookOrigin
import voice.core.data.backup.ShelfBackupBook
import voice.core.ui.icons.VoiceIcons
import voice.core.webdav.WebDavBackupSnapshot
import voice.core.webdav.WebDavRestoreBookState
import java.time.ZoneId
import voice.core.strings.R as StringsR

@Composable
internal fun WebDavRestoreScreen(
  dialog: WebDavBackupViewState.RestoreDialog,
  onBookChange: (String, Boolean) -> Unit,
  onSelectAll: () -> Unit,
  onClear: () -> Unit,
  onSettingsChange: (Boolean) -> Unit,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
  onFixBlocker: (String) -> Unit,
) {
  val snapshot = dialog.snapshot
  BackHandler(onBack = onDismiss)
  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text(stringResource(StringsR.string.webdav_restore_screen_title)) },
        navigationIcon = {
          IconButton(onClick = onDismiss) {
            Icon(VoiceIcons.ArrowBack, contentDescription = stringResource(StringsR.string.common_action_cancel))
          }
        },
      )
    },
    bottomBar = { RestoreActions(dialog, onConfirm) },
  ) { padding ->
    LazyColumn(contentPadding = padding) {
      item(key = "backup") { RestoreBackupDetails(snapshot) }
      item(key = "settings") {
        if (snapshot.hasSettings) {
          ListItem(
            modifier = Modifier.toggleable(dialog.includeSettings, role = Role.Switch, onValueChange = onSettingsChange),
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            content = { Text(stringResource(StringsR.string.webdav_scope_settings)) },
            supportingContent = { Text(stringResource(StringsR.string.webdav_restore_settings_summary)) },
            trailingContent = { Switch(dialog.includeSettings, onCheckedChange = null) },
          )
        } else {
          Text(
            stringResource(StringsR.string.webdav_restore_no_settings),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
          )
        }
        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
      }
      item(key = "books_header") {
        Column(modifier = Modifier.padding(horizontal = 16.dp)) {
          Text(
            stringResource(StringsR.string.webdav_restore_books_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(top = 8.dp),
          )
          Text(
            stringResource(StringsR.string.webdav_restore_books_summary),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
          )
          RestoreAnalysisSummary(dialog)
          if (snapshot.books.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
              Text(
                stringResource(StringsR.string.webdav_restore_selected_count, dialog.selectedBookCount, snapshot.books.size),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
              )
              TextButton(onClick = onSelectAll, enabled = dialog.selectedBookCount < snapshot.books.size) {
                Text(stringResource(StringsR.string.webdav_scope_select_all))
              }
              TextButton(onClick = onClear, enabled = dialog.selectedBookCount > 0) {
                Text(stringResource(StringsR.string.webdav_scope_clear))
              }
            }
          }
        }
      }
      if (snapshot.books.isEmpty()) {
        item(key = "no_books") {
          Text(
            stringResource(StringsR.string.webdav_restore_no_books),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
          )
        }
      }
      items(snapshot.books, key = { "book:${it.id}" }) { book ->
        val checked = dialog.allBooks || book.id in dialog.selectedBookIds
        val state = dialog.analysis?.stateOf(book.id)
        ListItem(
          modifier = Modifier.toggleable(checked, role = Role.Checkbox) { onBookChange(book.id, it) },
          colors = ListItemDefaults.colors(containerColor = Color.Transparent),
          content = { Text(book.name, maxLines = 3, overflow = TextOverflow.Ellipsis) },
          supportingContent = {
            Column {
              book.author?.takeIf { it.isNotBlank() }?.let { author ->
                Text(author, maxLines = 1, overflow = TextOverflow.Ellipsis)
              }
              BackupProgressLine(book)
              dialog.origins[book.id]?.sourceLabel()?.let { source ->
                Text(
                  source,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurface,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              state?.let { RestoreStateDetail(it) }
            }
          },
          leadingContent = { Checkbox(checked, onCheckedChange = null) },
          trailingContent = {
            state?.let { known ->
              val fix: (() -> Unit)? = if (known.isFixable()) {
                ({ onFixBlocker(book.id) })
              } else {
                null
              }
              RestoreStateChip(state = known, onFix = fix)
            }
          },
        )
      }
    }
  }
}

/**
 * Where the backup left the book: the episode and how many there were.
 *
 * A restore can fail for reasons the user cannot fix here - a source that is
 * gone, a folder that never gets mounted - so the episode name is printed even
 * when the merge will not happen. It is the one piece of information that lets
 * the user find the book by hand.
 */
@Composable
private fun BackupProgressLine(book: ShelfBackupBook) {
  val label = book.chapterLabel
  val count = book.chapterCount
  if (label.isNullOrBlank() && count == null) return
  val text = when {
    !label.isNullOrBlank() && count != null ->
      stringResource(StringsR.string.webdav_restore_backup_progress, label, count)
    !label.isNullOrBlank() ->
      stringResource(StringsR.string.webdav_restore_backup_progress_chapter, label)
    else ->
      stringResource(StringsR.string.webdav_restore_backup_progress_count, checkNotNull(count))
  }
  Text(
    text,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.primary,
    maxLines = 2,
    overflow = TextOverflow.Ellipsis,
  )
}

@Composable
private fun RestoreAnalysisSummary(dialog: WebDavBackupViewState.RestoreDialog) {
  val analysis = dialog.analysis
  val text = when {
    dialog.analysisLoading -> stringResource(StringsR.string.webdav_restore_analysis_loading)
    analysis == null -> null
    analysis.blockedCount > 0 -> stringResource(
      StringsR.string.webdav_restore_analysis_summary,
      analysis.readyCount + analysis.onlineCount,
      analysis.blockedCount,
    )
    else -> stringResource(
      StringsR.string.webdav_restore_analysis_summary_clean,
      analysis.readyCount + analysis.onlineCount,
    )
  } ?: return
  Text(
    text,
    style = MaterialTheme.typography.labelLarge,
    color = if ((analysis?.blockedCount ?: 0) > 0) {
      MaterialTheme.colorScheme.tertiary
    } else {
      MaterialTheme.colorScheme.primary
    },
    modifier = Modifier.padding(top = 6.dp),
  )
}

@Composable
private fun RestoreStateChip(
  state: WebDavRestoreBookState,
  onFix: (() -> Unit)?,
) {
  val label: String
  val container: Color
  val content: Color
  when (state) {
    WebDavRestoreBookState.Ready -> {
      label = stringResource(StringsR.string.webdav_restore_state_ready)
      container = MaterialTheme.colorScheme.primaryContainer
      content = MaterialTheme.colorScheme.onPrimaryContainer
    }
    is WebDavRestoreBookState.Online -> {
      label = stringResource(
        if (state.sourceAvailable) {
          StringsR.string.webdav_restore_state_online
        } else {
          StringsR.string.webdav_restore_state_online_unavailable
        },
      )
      container = if (state.sourceAvailable) {
        MaterialTheme.colorScheme.secondaryContainer
      } else {
        MaterialTheme.colorScheme.errorContainer
      }
      content = if (state.sourceAvailable) {
        MaterialTheme.colorScheme.onSecondaryContainer
      } else {
        MaterialTheme.colorScheme.onErrorContainer
      }
    }
    is WebDavRestoreBookState.Blocked -> {
      label = stringResource(
        when (state.blocker) {
          BackupBookBlocker.LocalNotImported -> StringsR.string.webdav_restore_state_local
          BackupBookBlocker.WebDavBookNotOpened -> StringsR.string.webdav_restore_state_webdav
          BackupBookBlocker.CloudAccountSignedOut -> StringsR.string.webdav_restore_state_cloud_signed_out
          BackupBookBlocker.CloudFolderNotMapped -> StringsR.string.webdav_restore_state_cloud_folder
          BackupBookBlocker.CloudBookNotOpened -> StringsR.string.webdav_restore_state_cloud_book
          BackupBookBlocker.OnlineSourceUnavailable -> StringsR.string.webdav_restore_state_online_unavailable
        },
      )
      val muted = state.blocker == BackupBookBlocker.LocalNotImported
      container = if (muted) {
        MaterialTheme.colorScheme.surfaceContainerHighest
      } else {
        MaterialTheme.colorScheme.tertiaryContainer
      }
      content = if (muted) {
        MaterialTheme.colorScheme.onSurfaceVariant
      } else {
        MaterialTheme.colorScheme.onTertiaryContainer
      }
    }
  }
  val shape = MaterialTheme.shapes.small
  Surface(
    shape = shape,
    color = container,
    modifier = if (onFix == null) Modifier else Modifier.clip(shape).clickable(onClick = onFix),
  ) {
    Text(
      label,
      style = MaterialTheme.typography.labelSmall,
      color = content,
      maxLines = 1,
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
    )
  }
}

/** Blockers that have a screen which can resolve them; local and online ones do not. */
private fun WebDavRestoreBookState.isFixable(): Boolean {
  val blocked = this as? WebDavRestoreBookState.Blocked ?: return false
  return when (blocked.blocker) {
    BackupBookBlocker.LocalNotImported,
    BackupBookBlocker.OnlineSourceUnavailable,
    -> false
    BackupBookBlocker.WebDavBookNotOpened,
    BackupBookBlocker.CloudAccountSignedOut,
    BackupBookBlocker.CloudFolderNotMapped,
    BackupBookBlocker.CloudBookNotOpened,
    -> true
  }
}

@Composable
private fun RestoreStateDetail(state: WebDavRestoreBookState) {
  val text: String? = when (state) {
    WebDavRestoreBookState.Ready -> null
    is WebDavRestoreBookState.Online -> stringResource(
      if (state.sourceAvailable) {
        StringsR.string.webdav_restore_detail_online
      } else {
        StringsR.string.webdav_restore_detail_online_unavailable
      },
    )
    is WebDavRestoreBookState.Blocked -> when (state.blocker) {
      BackupBookBlocker.LocalNotImported -> stringResource(StringsR.string.webdav_restore_detail_local)
      BackupBookBlocker.WebDavBookNotOpened -> stringResource(StringsR.string.webdav_restore_detail_webdav)
      BackupBookBlocker.CloudAccountSignedOut ->
        stringResource(StringsR.string.webdav_restore_detail_cloud_signed_out, state.origin.cloudName())
      BackupBookBlocker.CloudFolderNotMapped ->
        stringResource(StringsR.string.webdav_restore_detail_cloud_folder, state.origin.cloudName())
      BackupBookBlocker.CloudBookNotOpened ->
        stringResource(StringsR.string.webdav_restore_detail_cloud_book, state.origin.cloudName())
      BackupBookBlocker.OnlineSourceUnavailable ->
        stringResource(StringsR.string.webdav_restore_detail_online_unavailable)
    }
  }
  val detail = text ?: return
  Text(
    detail,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines = 3,
    overflow = TextOverflow.Ellipsis,
  )
}

@Composable
private fun RestoreBackupDetails(snapshot: WebDavBackupSnapshot) {
  val locale = LocalConfiguration.current.locales[0]
  val zone = ZoneId.systemDefault()
  val createdAt = remember(snapshot.createdAt, locale, zone) {
    formatRestoreBackupTime(snapshot.createdAt, locale, zone)
  } ?: stringResource(StringsR.string.webdav_restore_unknown_time)
  Surface(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
  ) {
    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Text(
        snapshot.label ?: stringResource(StringsR.string.webdav_backup_default_label),
        style = MaterialTheme.typography.titleMedium,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        stringResource(StringsR.string.webdav_restore_backup_time, createdAt),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      snapshot.device?.takeIf { it.isNotBlank() }?.let { device ->
        Text(
          stringResource(StringsR.string.webdav_restore_backup_device, device),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
private fun RestoreActions(
  dialog: WebDavBackupViewState.RestoreDialog,
  onConfirm: () -> Unit,
) {
  val includeSettings = dialog.includeSettings && dialog.snapshot.hasSettings
  val summary = when {
    dialog.selectedBookCount > 0 && includeSettings -> stringResource(
      StringsR.string.webdav_restore_selection_books_settings,
      dialog.selectedBookCount,
    )
    dialog.selectedBookCount > 0 -> stringResource(StringsR.string.webdav_restore_selection_books, dialog.selectedBookCount)
    dialog.allBooks && dialog.snapshot.hasBookContent -> stringResource(StringsR.string.webdav_restore_selection_folders)
    includeSettings -> stringResource(StringsR.string.webdav_restore_selection_settings)
    else -> stringResource(StringsR.string.webdav_backup_scope_empty)
  }
  Surface(tonalElevation = 3.dp) {
    Column(
      modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(
        summary,
        style = MaterialTheme.typography.bodyMedium,
        color = if (dialog.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
      )
      val autoMount = dialog.analysis?.autoMountCount ?: 0
      if (dialog.canRestore && autoMount > 0) {
        Text(
          stringResource(StringsR.string.webdav_restore_auto_mount, autoMount),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.tertiary,
        )
      }
      if (dialog.canRestore) {
        Text(
          stringResource(StringsR.string.webdav_restore_apply_hint),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Button(onClick = onConfirm, enabled = dialog.canRestore, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text(stringResource(StringsR.string.webdav_restore_confirm))
      }
    }
  }
}

/**
 * Asks what to do with backup folders this device no longer knows by id or
 * name while their books already sit in a local folder. Merging keeps the
 * folder the user has now; not merging restores the backup's folder next to it.
 */
@Composable
internal fun WebDavRestoreConflictScreen(
  dialog: WebDavBackupViewState.RestoreConflictDialog,
  onMergeChange: (String, Boolean) -> Unit,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
) {
  BackHandler(onBack = onDismiss)
  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text(stringResource(StringsR.string.webdav_restore_conflict_title)) },
        navigationIcon = {
          IconButton(onClick = onDismiss) {
            Icon(VoiceIcons.ArrowBack, contentDescription = stringResource(StringsR.string.common_action_cancel))
          }
        },
      )
    },
    bottomBar = {
      Surface(tonalElevation = 3.dp) {
        Column(
          modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
            stringResource(StringsR.string.webdav_restore_conflict_selected, dialog.merged.size, dialog.conflicts.size),
            style = MaterialTheme.typography.bodyMedium,
          )
          Button(onClick = onConfirm, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(StringsR.string.webdav_restore_conflict_confirm))
          }
        }
      }
    },
  ) { padding ->
    LazyColumn(contentPadding = padding) {
      item(key = "summary") {
        Text(
          stringResource(StringsR.string.webdav_restore_conflict_summary),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
      }
      items(dialog.conflicts, key = { "conflict:${it.backupFolderId}" }) { conflict ->
        val merged = conflict.backupFolderId in dialog.merged
        ListItem(
          modifier = Modifier.toggleable(merged, role = Role.Checkbox) {
            onMergeChange(conflict.backupFolderId, it)
          },
          colors = ListItemDefaults.colors(containerColor = Color.Transparent),
          leadingContent = { Checkbox(merged, onCheckedChange = null) },
          content = { Text(conflict.backupFolderName, maxLines = 2, overflow = TextOverflow.Ellipsis) },
          supportingContent = {
            Text(
              stringResource(
                StringsR.string.webdav_restore_conflict_item,
                conflict.localFolderName,
                conflict.sharedBooks,
              ),
              style = MaterialTheme.typography.bodySmall,
            )
          },
        )
        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
      }
    }
  }
}
