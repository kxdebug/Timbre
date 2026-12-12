package voice.core.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import voice.core.update.UpdateAvailable
import voice.core.update.formatReleaseNotes
import voice.core.strings.R as StringsR

/**
 * Shows what changed in the available release. Shared by the book overview
 * screen (where it appears on its own) and the settings screen (where the
 * version row opens it on demand).
 *
 * The notes are laid out as blocks: section headings get extra space above
 * them, list items sit close together, and a blank line in the source becomes
 * a paragraph gap. That keeps a long changelog readable on a phone instead of
 * looking like one dense wall of text.
 */
@Composable
fun UpdateDialog(
  update: UpdateAvailable,
  onUpdateClick: () -> Unit,
  onDismissClick: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismissClick,
    title = {
      Text(text = stringResource(id = StringsR.string.update_dialog_title))
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text = stringResource(id = StringsR.string.update_dialog_message, update.versionName))
        val notes = update.releaseNotes
        if (!notes.isNullOrBlank()) {
          Text(
            text = stringResource(id = StringsR.string.update_dialog_notes_title),
            style = MaterialTheme.typography.titleSmall,
          )
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(max = 320.dp)
              .verticalScroll(rememberScrollState()),
          ) {
            var renderedBlock = false
            var afterSpacer = false
            formatReleaseNotes(notes).forEach { line ->
              when {
                line.isSpacer -> {
                  if (renderedBlock) {
                    Spacer(Modifier.height(12.dp))
                    afterSpacer = true
                  }
                }
                line.isHeading -> {
                  if (renderedBlock && !afterSpacer) {
                    Spacer(Modifier.height(14.dp))
                  }
                  Text(
                    text = line.text,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                  )
                  renderedBlock = true
                  afterSpacer = false
                }
                else -> {
                  if (renderedBlock && !afterSpacer) {
                    Spacer(Modifier.height(4.dp))
                  }
                  Text(
                    text = line.text,
                    style = MaterialTheme.typography.bodyMedium,
                    lineHeight = 22.sp,
                  )
                  renderedBlock = true
                  afterSpacer = false
                }
              }
            }
          }
        }
      }
    },
    dismissButton = {
      TextButton(onClick = onDismissClick) {
        Text(text = stringResource(id = StringsR.string.common_dialog_cancel))
      }
    },
    confirmButton = {
      TextButton(onClick = onUpdateClick) {
        Text(text = stringResource(id = StringsR.string.update_dialog_confirm))
      }
    },
  )
}
