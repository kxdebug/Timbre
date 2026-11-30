package voice.core.playback.session

import androidx.media3.common.MediaItem.ClippingConfiguration
import voice.core.data.ChapterMark
import voice.core.data.durationMs
import voice.core.data.isOpenEnded

/**
 * The duration hint handed to media3 for a chapter mark.
 *
 * An open-ended mark has no duration to declare: the value would be unknown
 * anyway and the player resolves the real length from the media. Online
 * chapters are never open-ended (their catalog always supplies a positive
 * placeholder duration), so their items keep the declared hint.
 */
internal fun ChapterMark.mediaDurationHintMs(): Long? {
  return if (isOpenEnded) null else durationMs
}

/**
 * The clip of a chapter mark.
 *
 * An open-ended mark must not set an end position: `UNKNOWN_END_MS` would
 * overflow the microsecond conversion inside the clip and crash the player.
 * Leaving the end unset clips to the end of the source, which is exactly the
 * wanted semantics.
 */
internal fun ChapterMark.toClippingConfiguration(): ClippingConfiguration {
  return ClippingConfiguration.Builder()
    .setStartPositionMs(startMs)
    .apply {
      if (!isOpenEnded) {
        setEndPositionMs(endMs)
      }
    }
    .build()
}
