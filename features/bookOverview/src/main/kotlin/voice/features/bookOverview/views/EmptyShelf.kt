package voice.features.bookOverview.views

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import voice.core.ui.icons.VoiceIcons
import voice.features.bookOverview.R

@Composable
internal fun EmptyShelf(modifier: Modifier = Modifier) {
  Column(
    modifier = modifier.fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(start = 28.dp, end = 28.dp, top = 32.dp, bottom = 104.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    Icon(
      imageVector = VoiceIcons.LibraryBooks,
      contentDescription = null,
      modifier = Modifier.size(40.dp),
      tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.65f),
    )
    Text(
      modifier = Modifier.padding(top = 16.dp, bottom = 24.dp),
      text = stringResource(R.string.shelf_empty_title),
      style = MaterialTheme.typography.titleMedium,
      textAlign = TextAlign.Center,
      color = MaterialTheme.colorScheme.onSurface,
    )
    Surface(
      modifier = Modifier.widthIn(max = 360.dp),
      shape = MaterialTheme.shapes.extraLarge,
      color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
      Column(
        modifier = Modifier.padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
      ) {
        ShelfHint(VoiceIcons.LibraryBooks, stringResource(R.string.shelf_empty_player_hint))
        ShelfHint(VoiceIcons.Add, stringResource(R.string.shelf_empty_folder_hint))
        ShelfHint(VoiceIcons.Folder, stringResource(R.string.shelf_empty_drag_hint))
      }
    }
  }
}

@Composable
private fun ShelfHint(
  icon: ImageVector,
  text: String,
) {
  Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Top) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      modifier = Modifier.padding(top = 2.dp).size(20.dp),
      tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.75f),
    )
    Text(
      text = text,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}
