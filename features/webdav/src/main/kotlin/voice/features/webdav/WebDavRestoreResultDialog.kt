package voice.features.webdav

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import voice.core.ui.icons.VoiceIcons
import voice.core.webdav.RestoredBook
import voice.core.webdav.SkippedBook
import voice.core.webdav.WebDavRestoreSkip
import voice.features.webdav.WebDavBackupUiState.RestoreDone
import voice.core.strings.R as StringsR

/**
 * What a restore merged, one row per book.
 *
 * A remote book has no chapter list of its own, so the only way the user can get
 * back to where they stopped is the episode name printed here. [RestoreDone]
 * carries it next to the source path, so the row reads like the folder does.
 *
 * The list is a [LazyColumn] with a bounded height, so a shelf of any size
 * scrolls inside the dialog instead of pushing the buttons off screen.
 */
@Composable
internal fun RestoreResultDialog(
  state: RestoreDone,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    modifier = Modifier.safeDrawingPadding().widthIn(max = 560.dp).fillMaxWidth(0.94f),
    properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    onDismissRequest = onDismiss,
    title = { Text(stringResource(StringsR.string.webdav_restore_result_title)) },
    text = {
      Column(modifier = Modifier.fillMaxWidth()) {
        Text(
          // Counted from the restore itself, so it also covers books that were
          // merged without a row of their own.
          stringResource(
            StringsR.string.webdav_restore_result_summary,
            state.restored,
            state.skipped.size,
          ),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LazyColumn(
          modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).padding(top = 8.dp),
        ) {
          if (state.books.isNotEmpty()) {
            item(key = "restored-header") {
              SectionHeader(stringResource(StringsR.string.webdav_restore_result_restored_section))
            }
            items(state.books, key = { "restored:${it.backupId}" }) { book ->
              RestoredBookRow(book, showDivider = book != state.books.last())
            }
          }
          if (state.skipped.isNotEmpty()) {
            item(key = "skipped-header") {
              SectionHeader(stringResource(StringsR.string.webdav_restore_result_skipped))
            }
            items(state.skipped, key = { "skipped:${it.backupId}" }) { book ->
              SkippedBookRow(book, showDivider = book != state.skipped.last())
            }
          }
        }
        val unlisted = state.restored - state.books.size
        if (unlisted > 0) {
          Text(
            stringResource(StringsR.string.webdav_restore_result_unlisted, unlisted),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
          )
        }
      }
    },
    confirmButton = {
      TextButton(onClick = onDismiss) {
        Text(stringResource(StringsR.string.common_action_close))
      }
    },
  )
}

/** A group label, kept quiet so the rows stay the thing the eye reads. */
@Composable
private fun SectionHeader(text: String) {
  Text(
    text,
    style = MaterialTheme.typography.labelLarge,
    color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
  )
}

@Composable
private fun RestoredBookRow(
  book: RestoredBook,
  showDivider: Boolean,
) {
  Column(modifier = Modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.Top,
    ) {
      Icon(
        imageVector = VoiceIcons.Book,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(20.dp).padding(top = 2.dp),
      )
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Text(
          book.name,
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.onSurface,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        ChapterChip(book.chapterLabel ?: stringResource(StringsR.string.webdav_restore_result_unknown_chapter))
        book.origin?.sourceLabel()?.let { source ->
          Text(
            source,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
    if (showDivider) {
      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    }
  }
}

@Composable
private fun SkippedBookRow(
  book: SkippedBook,
  showDivider: Boolean,
) {
  Column(modifier = Modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.Top,
    ) {
      Icon(
        imageVector = VoiceIcons.Close,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.error,
        modifier = Modifier.size(20.dp).padding(top = 2.dp),
      )
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Text(
          book.name,
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.onSurface,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          stringResource(book.reason.reasonRes()),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
          maxLines = 3,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
    if (showDivider) {
      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    }
  }
}

/** The episode to reopen, set apart from the name so it is never read as part of it. */
@Composable
private fun ChapterChip(label: String) {
  Surface(
    shape = MaterialTheme.shapes.small,
    color = MaterialTheme.colorScheme.primaryContainer,
  ) {
    Text(
      label,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onPrimaryContainer,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
    )
  }
}

private fun WebDavRestoreSkip.reasonRes(): Int = when (this) {
  WebDavRestoreSkip.SourceMissing -> StringsR.string.webdav_restore_result_skip_source
  WebDavRestoreSkip.BookMissing -> StringsR.string.webdav_restore_result_skip_book
  WebDavRestoreSkip.Failed -> StringsR.string.webdav_restore_result_skip_failed
}
