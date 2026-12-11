package voice.core.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import voice.core.ui.icons.VoiceIcons
import voice.core.strings.R as StringsR

/**
 * Play/pause button.
 *
 * The icon flips optimistically on the tap itself: the real state travels
 * through the media session, so waiting for it makes the button feel one beat
 * behind the finger. The optimistic value is dropped as soon as the real
 * state arrives, and reverts on its own if the click never lands.
 *
 * [onLongClick] is opt-in: without it the button behaves exactly as before, so
 * the player's own play button is untouched.
 */
@Composable
fun PlayButton(
  playing: Boolean,
  fabSize: Dp,
  iconSize: Dp,
  onPlayClick: () -> Unit,
  modifier: Modifier = Modifier,
  sharedElementModifier: Modifier = Modifier,
  onLongClick: (() -> Unit)? = null,
  onLongClickLabel: String? = null,
) {
  var pending by remember { mutableStateOf<Boolean?>(null) }
  LaunchedEffect(playing) { pending = null }
  LaunchedEffect(pending) {
    if (pending != null) {
      delay(3000)
      pending = null
    }
  }
  val shownPlaying = pending ?: playing
  val cornerSize by animateDpAsState(
    targetValue = if (shownPlaying) 16.dp else fabSize / 2,
    animationSpec = tween(durationMillis = 180),
    label = "cornerSize",
  )
  val onTap: () -> Unit = {
    pending = !shownPlaying
    onPlayClick()
  }
  val shape = RoundedCornerShape(cornerSize)
  val baseModifier = modifier
    .size(fabSize)
    // The icon description flips between play and pause; marking the button
    // as a live region makes TalkBack announce the state change.
    .semantics { liveRegion = LiveRegionMode.Polite }
    .then(sharedElementModifier)
  // No crossfade: during a shared transition the old and the new button are
  // both on screen, and fading two different icons over each other reads as
  // a doubled button. The optimistic state above already makes the swap
  // instant, so the fade only added that ghost.
  val icon: @Composable () -> Unit = {
    Icon(
      modifier = Modifier.size(iconSize),
      imageVector = playPauseIcon(shownPlaying),
      contentDescription = stringResource(
        id = if (shownPlaying) StringsR.string.playback_action_pause else StringsR.string.playback_action_play,
      ),
    )
  }
  if (onLongClick == null) {
    FloatingActionButton(
      modifier = baseModifier,
      onClick = onTap,
      shape = shape,
      content = { icon() },
    )
  } else {
    // A floating action button carries its own clickable, and that one wins
    // over anything added to its modifier - so a long press has to own the
    // whole gesture, which means drawing the button itself here.
    Surface(
      modifier = baseModifier.combinedClickable(
        role = Role.Button,
        onLongClickLabel = onLongClickLabel,
        onLongClick = onLongClick,
        onClick = onTap,
      ),
      shape = shape,
      color = FloatingActionButtonDefaults.containerColor,
      contentColor = contentColorFor(FloatingActionButtonDefaults.containerColor),
      shadowElevation = 6.dp,
    ) {
      Box(modifier = Modifier.size(fabSize), contentAlignment = Alignment.Center) {
        icon()
      }
    }
  }
}

private fun playPauseIcon(playing: Boolean): ImageVector = if (playing) VoiceIcons.Pause else VoiceIcons.PlayArrow
