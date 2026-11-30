@file:Suppress("UnstableApiUsage")

package voice.core.playback.session

import android.content.Context
import androidx.media3.common.Player
import androidx.media3.session.CommandButton
import voice.core.strings.R as StringsR

/**
 * The two buttons next to play/pause in the media notification.
 *
 * [chapterButtons] = false keeps the long-standing seek pair (back/forward by
 * the configured skip time); true replaces it with previous/next chapter.
 * The setting is opt-in so the default notification does not change under the
 * users who are used to the seek pair.
 */
internal fun notificationButtonPreferences(
  context: Context,
  chapterButtons: Boolean,
): List<CommandButton> {
  return if (chapterButtons) {
    listOf(
      CommandButton.Builder(CommandButton.ICON_PREVIOUS)
        .setDisplayName(context.getString(StringsR.string.playback_action_previous_chapter))
        .setPlayerCommand(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
        .setSlots(CommandButton.SLOT_BACK)
        .build(),
      CommandButton.Builder(CommandButton.ICON_NEXT)
        .setDisplayName(context.getString(StringsR.string.playback_action_next_chapter))
        .setPlayerCommand(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
        .setSlots(CommandButton.SLOT_FORWARD)
        .build(),
    )
  } else {
    listOf(
      CommandButton.Builder(CommandButton.ICON_SKIP_BACK)
        .setDisplayName(context.getString(StringsR.string.playback_action_rewind))
        .setPlayerCommand(Player.COMMAND_SEEK_BACK)
        .setSlots(CommandButton.SLOT_BACK)
        .build(),
      CommandButton.Builder(CommandButton.ICON_SKIP_FORWARD)
        .setDisplayName(context.getString(StringsR.string.playback_action_fast_forward))
        .setPlayerCommand(Player.COMMAND_SEEK_FORWARD)
        .setSlots(CommandButton.SLOT_FORWARD)
        .build(),
    )
  }
}
