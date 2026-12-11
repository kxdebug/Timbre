package voice.features.bookOverview.collections.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import voice.core.ui.icons.VoiceIcons

/**
 * One row of a folder dialog. A picked row turns into the accent colour and
 * carries a round check instead of the stock square checkbox, so a list of
 * folders or books reads as tiles rather than as a settings form.
 *
 * [showCheck] is for lists that build a selection, [showChevron] for lists
 * where a tap moves on to the next step, and neither for a read-only summary.
 */
@Composable
internal fun ShelfSelectionRow(
  title: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  subtitle: String? = null,
  leading: (@Composable () -> Unit)? = null,
  checked: Boolean = false,
  showCheck: Boolean = true,
  showChevron: Boolean = false,
  enabled: Boolean = true,
) {
  val colors = MaterialTheme.colorScheme
  val shape = RoundedCornerShape(18.dp)
  // A picked row is the accent colour, so its text has to switch to the accent's
  // own foreground or it washes out against the lighter background.
  val titleColor = if (checked) colors.onPrimaryContainer else colors.onSurface
  val subtitleColor = if (checked) colors.onPrimaryContainer.copy(alpha = 0.78f) else colors.onSurfaceVariant
  val container by animateColorAsState(
    targetValue = if (checked) colors.primaryContainer else colors.surfaceContainerLow,
    label = "shelf-row-container",
  )
  val outline by animateColorAsState(
    targetValue = if (checked) colors.primary.copy(alpha = 0.6f) else colors.outlineVariant.copy(alpha = 0.7f),
    label = "shelf-row-outline",
  )
  Row(
    modifier = modifier
      .fillMaxWidth()
      .clip(shape)
      .background(container)
      .border(1.dp, outline, shape)
      .then(
        if (showCheck) {
          Modifier.toggleable(value = checked, enabled = enabled, role = Role.Checkbox) { onClick() }
        } else {
          Modifier.clickable(enabled = enabled, onClick = onClick)
        },
      )
      .padding(horizontal = 12.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    if (leading != null) {
      leading()
    }
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        text = title,
        style = MaterialTheme.typography.bodyLarge,
        color = titleColor,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      if (subtitle != null) {
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = subtitleColor,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
    when {
      showCheck -> ShelfRoundCheck(checked)
      showChevron -> Icon(VoiceIcons.ChevronRight, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
    }
  }
}

/**
 * A folder in a dialog list. Folders stay plain rows: the shelf shows books as
 * cards, and a dialog full of folder tiles reads like a different screen.
 */
@Composable
internal fun ShelfFolderRow(
  title: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  subtitle: String? = null,
  icon: ImageVector = VoiceIcons.Folder,
  checked: Boolean = false,
  showCheck: Boolean = true,
  showChevron: Boolean = false,
  enabled: Boolean = true,
) {
  val colors = MaterialTheme.colorScheme
  val container by animateColorAsState(
    targetValue = if (checked) colors.surfaceContainerHigh else Color.Transparent,
    label = "shelf-folder-row",
  )
  Row(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .background(container)
      .then(
        if (showCheck) {
          Modifier.toggleable(value = checked, enabled = enabled, role = Role.Checkbox) { onClick() }
        } else {
          Modifier.clickable(enabled = enabled, onClick = onClick)
        },
      )
      .padding(horizontal = 8.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Icon(icon, null, Modifier.size(22.dp), tint = colors.onSurfaceVariant)
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
      Text(
        text = title,
        style = MaterialTheme.typography.bodyLarge,
        color = colors.onSurface,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      if (subtitle != null) {
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = colors.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
    when {
      showCheck -> ShelfRoundCheck(checked)
      showChevron -> Icon(VoiceIcons.ChevronRight, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
    }
  }
}

/** The round counterpart of a checkbox: a ring that fills up with a check. */
@Composable
private fun ShelfRoundCheck(checked: Boolean) {
  val colors = MaterialTheme.colorScheme
  val fill by animateColorAsState(
    targetValue = if (checked) colors.primary else Color.Transparent,
    label = "shelf-check-fill",
  )
  val ring by animateColorAsState(
    targetValue = if (checked) colors.primary else colors.outline,
    label = "shelf-check-ring",
  )
  Box(
    modifier = Modifier.size(24.dp).clip(CircleShape).background(fill).border(2.dp, ring, CircleShape),
    contentAlignment = Alignment.Center,
  ) {
    if (checked) {
      Icon(VoiceIcons.Check, null, Modifier.size(15.dp), tint = colors.onPrimary)
    }
  }
}
