package voice.features.bookOverview.views

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import voice.core.ui.icons.VoiceIcons
import voice.features.bookOverview.R
import voice.features.bookOverview.collections.model.ShelfCollection
import voice.features.bookOverview.collections.ui.ShelfCollectionsUi
import voice.features.bookOverview.overview.BookOverviewViewState
import kotlin.time.Duration.Companion.seconds

internal fun shouldShowShelfAction(
  searchActive: Boolean,
  currentPage: Int,
  playButtonState: BookOverviewViewState.PlayButtonState?,
): Boolean = !searchActive && currentPage == 0 && playButtonState != BookOverviewViewState.PlayButtonState.Playing

@Composable
internal fun CreateFolderAction(
  ui: ShelfCollectionsUi,
  visible: Boolean,
) {
  val showHint = visible && ui.showCreateFolderHint
  LaunchedEffect(showHint) {
    if (showHint) {
      delay(450)
      ui.acknowledgeCreateFolderHint()
      delay(5.seconds)
      ui.dismissCreateFolderHint()
    }
  }

  Row(
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    AnimatedVisibility(
      visible = showHint,
      enter = fadeIn(tween(450)) + slideInHorizontally(tween(450)) { it / 4 },
      exit = fadeOut(tween(700)) + slideOutHorizontally(tween(700)) { it / 5 },
    ) {
      Surface(
        modifier = Modifier.alpha(0.76f),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.68f),
        tonalElevation = 1.dp,
      ) {
        Text(
          text = stringResource(R.string.shelf_collection_create_hint),
          modifier = Modifier.width(88.dp).padding(horizontal = 8.dp, vertical = 7.dp),
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
        )
      }
    }

    ShelfRoundAction(
      visible = visible,
      enabled = ui.canMutate,
      icon = VoiceIcons.Add,
      label = stringResource(R.string.shelf_collection_create),
      onClick = ui::create,
    )
  }
}

/**
 * The one action of an open folder. It sits next to the play button instead of
 * at the end of the folder row, so it stays reachable no matter how many
 * folders exist.
 */
@Composable
internal fun AddBooksToFolderAction(
  ui: ShelfCollectionsUi,
  folder: ShelfCollection,
  visible: Boolean,
) {
  ShelfRoundAction(
    visible = visible,
    enabled = ui.canMutate,
    icon = VoiceIcons.Add,
    label = stringResource(R.string.shelf_collection_add_books),
    onClick = { ui.addBooks(folder) },
  )
}

@Composable
private fun ShelfRoundAction(
  visible: Boolean,
  enabled: Boolean,
  icon: ImageVector,
  label: String,
  onClick: () -> Unit,
) {
  AnimatedVisibility(
    visible = visible,
    enter = fadeIn(tween(250)),
    exit = fadeOut(tween(200)),
  ) {
    IconButton(
      onClick = onClick,
      enabled = enabled,
      modifier = Modifier.size(48.dp).alpha(0.64f),
    ) {
      Surface(
        modifier = Modifier.size(40.dp),
        shape = CircleShape,
        color = if (enabled) {
          MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        } else {
          MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.58f)
        },
        contentColor = if (enabled) {
          MaterialTheme.colorScheme.onPrimaryContainer
        } else {
          MaterialTheme.colorScheme.onSurfaceVariant
        },
      ) {
        Box(contentAlignment = Alignment.Center) {
          Icon(imageVector = icon, contentDescription = label, modifier = Modifier.size(20.dp))
        }
      }
    }
  }
}
