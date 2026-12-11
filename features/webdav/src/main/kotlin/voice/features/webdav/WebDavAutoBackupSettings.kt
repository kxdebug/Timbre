package voice.features.webdav

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import voice.core.data.backup.ShelfBackupBook
import voice.core.ui.icons.VoiceIcons
import voice.core.webdav.WebDavAutoBackupSettings
import voice.core.strings.R as StringsR

@Suppress("ktlint:compose:vm-forwarding-check")
@Composable
internal fun WebDavAutoBackupSettings(
  viewState: WebDavBackupViewState,
  listener: WebDavBackupViewModel,
) {
  var editingName by rememberSaveable { mutableStateOf(false) }
  var editingBooks by rememberSaveable { mutableStateOf(false) }
  val busy = viewState.autoTakeoverBusy

  when {
    viewState.autoFilePicker -> AutoBackupFilePicker(viewState, listener)
    editingBooks -> AutoBackupBooks(
      settings = viewState.autoSettings,
      books = viewState.books,
      loading = viewState.booksLoading,
      failed = viewState.booksError,
      onRetry = listener::retryAutoBooks,
      onBack = { editingBooks = false },
      onSave = { all, ids ->
        listener.autoBooksChanged(all, ids)
        editingBooks = false
      },
    )
    else -> {
      BackHandler { listener.dismissAutoSettings() }
      Scaffold(topBar = {
        AutoBackupTopBar(stringResource(StringsR.string.webdav_auto_configure), listener::dismissAutoSettings, !busy)
      }) { padding ->
        LazyColumn(contentPadding = padding) {
          item { AutoSection(stringResource(StringsR.string.webdav_auto_section_file)) }
          item {
            SettingRow(
              icon = VoiceIcons.Title,
              title = stringResource(StringsR.string.webdav_auto_filename),
              subtitle = viewState.autoLabel.ifBlank { stringResource(StringsR.string.webdav_backup_default_label) },
              onClick = { editingName = true },
              enabled = !busy,
            )
          }
          item {
            SettingRow(
              icon = VoiceIcons.History,
              title = stringResource(StringsR.string.webdav_auto_choose_existing),
              subtitle = stringResource(StringsR.string.webdav_auto_choose_existing_summary),
              onClick = listener::openAutoBackupPicker,
              enabled = !busy,
            )
          }
          item { AutoSection(stringResource(StringsR.string.webdav_auto_section_content)) }
          item {
            SettingRow(
              icon = VoiceIcons.LibraryBooks,
              title = stringResource(StringsR.string.webdav_auto_books_title),
              subtitle = if (viewState.autoSettings.allBooks) {
                stringResource(StringsR.string.webdav_auto_all_books_summary)
              } else {
                stringResource(
                  StringsR.string.webdav_auto_selected_books,
                  viewState.books.count {
                    it.id in viewState.autoSettings.bookIds
                  },
                )
              },
              onClick = { editingBooks = true },
              enabled = !busy,
            )
          }
          if (viewState.autoValidationError) {
            item { AutoNotice(stringResource(StringsR.string.webdav_auto_configuration_failed), error = true) }
          }
          if (viewState.autoTakeoverSucceeded == true) {
            item { AutoNotice(stringResource(StringsR.string.webdav_auto_takeover_success)) }
          }
          item { AutoNotice(stringResource(StringsR.string.webdav_auto_saved_hint)) }
        }
      }
    }
  }

  if (editingName) {
    var name by rememberSaveable { mutableStateOf(viewState.autoLabel) }
    AlertDialog(
      onDismissRequest = { editingName = false },
      title = { Text(stringResource(StringsR.string.webdav_auto_filename)) },
      text = {
        OutlinedTextField(
          value = name,
          onValueChange = { name = it },
          singleLine = true,
          label = { Text(stringResource(StringsR.string.webdav_backup_dialog_title)) },
          supportingText = { Text(stringResource(StringsR.string.webdav_auto_filename_hint)) },
          modifier = Modifier.fillMaxWidth(),
        )
      },
      confirmButton = {
        TextButton(onClick = {
          listener.autoLabelChanged(name)
          editingName = false
        }) { Text(stringResource(StringsR.string.webdav_auto_save)) }
      },
      dismissButton = {
        TextButton(onClick = { editingName = false }) { Text(stringResource(StringsR.string.common_action_cancel)) }
      },
    )
  }
}

@Composable
private fun AutoBackupBooks(
  settings: WebDavAutoBackupSettings,
  books: List<ShelfBackupBook>,
  loading: Boolean,
  failed: Boolean,
  onRetry: () -> Unit,
  onBack: () -> Unit,
  onSave: (Boolean, Set<String>) -> Unit,
) {
  val initiallyAllBooks = settings.allBooks
  var allBooks by rememberSaveable { mutableStateOf(settings.allBooks) }
  var selected by rememberSaveable(
    stateSaver = listSaver<Set<String>, String>(save = { it.toList() }, restore = { it.toSet() }),
  ) { mutableStateOf(initialAutoBackupBookSelection(settings, books)) }
  var selectionEdited by rememberSaveable { mutableStateOf(false) }
  LaunchedEffect(books, loading, failed, initiallyAllBooks, selectionEdited) {
    selected = reconcileAutoBackupBookSelection(
      selected = selected,
      initiallyAllBooks = initiallyAllBooks,
      selectionEdited = selectionEdited,
      loading = loading,
      failed = failed,
      books = books,
    )
  }
  val selectedCount = books.count { it.id in selected }
  val canSave = canSaveAutoBackupBookSelection(
    allBooks = allBooks,
    loading = loading,
    failed = failed,
    selectedCount = selectedCount,
  )
  BackHandler(onBack = onBack)
  Scaffold(topBar = {
    TopAppBar(
      title = { Text(stringResource(StringsR.string.webdav_auto_select_books)) },
      navigationIcon = { AutoBackButton(onBack) },
      actions = {
        TextButton(enabled = canSave, onClick = {
          onSave(
            allBooks,
            autoBackupBookSelectionForSave(
              allBooks = allBooks,
              selected = selected,
              books = books,
              originalBookIds = settings.bookIds,
              loading = loading,
              failed = failed,
            ),
          )
        }) {
          Text(stringResource(StringsR.string.webdav_auto_save))
        }
      },
    )
  }) { padding ->
    LazyColumn(contentPadding = padding) {
      item {
        AutoScopeMode(
          title = stringResource(StringsR.string.webdav_scope_all_books),
          subtitle = stringResource(StringsR.string.webdav_auto_all_books_summary),
          selected = allBooks,
          onClick = { allBooks = true },
        )
      }
      item {
        AutoScopeMode(
          title = stringResource(StringsR.string.webdav_auto_specific_books),
          subtitle = stringResource(StringsR.string.webdav_auto_selected_books, selectedCount),
          selected = !allBooks,
          onClick = { allBooks = false },
        )
      }
      if (!allBooks) {
        item {
          HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
          Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              stringResource(StringsR.string.webdav_auto_books_title),
              style = MaterialTheme.typography.titleSmall,
              modifier = Modifier.weight(1f),
            )
            TextButton(enabled = !loading && !failed, onClick = {
              selectionEdited = true
              selected = books.map { it.id }.toSet()
            }) {
              Text(stringResource(StringsR.string.webdav_scope_select_all))
            }
            TextButton(enabled = !loading && !failed && selected.isNotEmpty(), onClick = {
              selectionEdited = true
              selected = emptySet()
            }) {
              Text(stringResource(StringsR.string.webdav_scope_clear))
            }
          }
        }
        when {
          loading -> item { AutoLoading(stringResource(StringsR.string.webdav_auto_books_loading)) }
          failed -> item { AutoLoadFailure(stringResource(StringsR.string.webdav_auto_books_failed), onRetry) }
          books.isEmpty() -> item { AutoNotice(stringResource(StringsR.string.settings_webdav_backup_empty_shelf)) }
          else -> items(books, key = { it.id }) { book ->
            val checked = book.id in selected
            ListItem(
              modifier = Modifier.toggleable(checked, role = Role.Checkbox) {
                selectionEdited = true
                selected = if (it) selected + book.id else selected - book.id
              },
              content = { Text(book.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
              supportingContent = book.author?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
              trailingContent = { Checkbox(checked, onCheckedChange = null) },
            )
          }
        }
        if (!loading && !failed && selectedCount == 0) {
          item {
            AutoNotice(
              stringResource(StringsR.string.webdav_auto_books_required),
              error = true,
            )
          }
        }
      }
      item { AutoNotice(stringResource(StringsR.string.webdav_auto_books_save_hint)) }
    }
  }
}

@Composable
private fun AutoBackupFilePicker(
  viewState: WebDavBackupViewState,
  listener: WebDavBackupViewModel,
) {
  BackHandler { listener.dismissAutoBackupPicker() }
  Scaffold(topBar = {
    AutoBackupTopBar(
      stringResource(StringsR.string.webdav_auto_choose_existing),
      listener::dismissAutoBackupPicker,
      !viewState.autoTakeoverBusy,
    )
  }) { padding ->
    LazyColumn(contentPadding = padding) {
      if (viewState.autoTakeoverBusy) item { AutoLoading(stringResource(StringsR.string.settings_webdav_backup_running)) }
      when {
        viewState.autoBackupsLoading -> item { AutoLoading(stringResource(StringsR.string.webdav_backup_existing_loading)) }
        viewState.autoBackupsError || !viewState.autoBackupsLoaded -> item {
          AutoLoadFailure(stringResource(StringsR.string.webdav_auto_files_failed), listener::retryAutoBackupList)
        }
        viewState.autoBackups.isEmpty() -> item {
          AutoNotice(stringResource(StringsR.string.webdav_restore_picker_empty))
        }
        else -> {
          item { AutoNotice(stringResource(StringsR.string.webdav_auto_existing_safety)) }
          items(viewState.autoBackups, key = { it.fileName }) { backup ->
            ListItem(
              modifier = Modifier.clickable(enabled = !viewState.autoTakeoverBusy) { listener.selectAutoBackup(backup.fileName) },
              content = {
                Text(
                  backup.label ?: stringResource(StringsR.string.webdav_backup_default_label),
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                )
              },
              supportingContent = { Text(backupMeta(backup.lastModified, backup.size)) },
              trailingContent = { Icon(VoiceIcons.ChevronRight, contentDescription = null) },
            )
          }
        }
      }
      if (viewState.autoTakeoverSucceeded == false) {
        item { AutoNotice(stringResource(StringsR.string.webdav_auto_takeover_failed), error = true) }
      }
    }
  }
}

@Composable
private fun AutoScopeMode(
  title: String,
  subtitle: String,
  selected: Boolean,
  onClick: () -> Unit,
) {
  ListItem(
    modifier = Modifier.selectable(selected, role = Role.RadioButton, onClick = onClick),
    content = { Text(title) },
    supportingContent = { Text(subtitle) },
    trailingContent = { RadioButton(selected, onClick = null) },
  )
}

@Composable
private fun AutoSection(title: String) {
  Text(
    title,
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp),
  )
}

@Composable
private fun AutoNotice(
  message: String,
  error: Boolean = false,
) {
  Text(
    message,
    style = MaterialTheme.typography.bodySmall,
    color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.fillMaxWidth().padding(16.dp),
  )
}

@Composable
private fun AutoLoading(message: String) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(24.dp),
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
    Text(message, style = MaterialTheme.typography.bodyMedium)
  }
}

@Composable
private fun AutoLoadFailure(
  message: String,
  onRetry: () -> Unit,
) {
  Column(
    modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp).padding(24.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Icon(VoiceIcons.Help, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(message, style = MaterialTheme.typography.bodyMedium)
    Button(onClick = onRetry) { Text(stringResource(StringsR.string.common_error_generic_retry)) }
  }
}

@Composable
private fun AutoBackupTopBar(
  title: String,
  onBack: () -> Unit,
  enabled: Boolean = true,
) {
  TopAppBar(title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) }, navigationIcon = { AutoBackButton(onBack, enabled) })
}

@Composable
private fun AutoBackButton(
  onBack: () -> Unit,
  enabled: Boolean = true,
) {
  IconButton(onClick = onBack, enabled = enabled) {
    Icon(VoiceIcons.ArrowBack, contentDescription = stringResource(StringsR.string.webdav_auto_back))
  }
}
