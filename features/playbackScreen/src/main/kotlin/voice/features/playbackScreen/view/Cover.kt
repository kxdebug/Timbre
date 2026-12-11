package voice.features.playbackScreen.view

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import voice.core.data.BookId
import voice.core.ui.PLAYER_COVER_DECODE_PX
import voice.core.ui.coverPlaceholder
import voice.core.ui.sharedCoverElementModifier
import voice.core.strings.R as StringsR

@Composable
internal fun Cover(
  bookId: BookId,
  onDoubleClick: () -> Unit,
  cover: String?,
) {
  val context = LocalContext.current
  val placeholder = painterResource(id = coverPlaceholder(bookId))
  AsyncImage(
    modifier = Modifier
      .fillMaxSize()
      .sharedCoverElementModifier(bookId)
      .pointerInput(Unit) {
        detectTapGestures(
          onDoubleTap = {
            onDoubleClick()
          },
        )
      }
      .clip(RoundedCornerShape(20.dp)),
    contentScale = ContentScale.Crop,
    // Same decode size the shelf prefetches on tap, so the bitmap is already
    // in the memory cache when the shared element animation starts.
    model = ImageRequest.Builder(context)
      .data(cover)
      .size(PLAYER_COVER_DECODE_PX, PLAYER_COVER_DECODE_PX)
      .crossfade(false)
      .build(),
    placeholder = placeholder,
    error = placeholder,
    contentDescription = stringResource(id = StringsR.string.cover_title),
  )
}
