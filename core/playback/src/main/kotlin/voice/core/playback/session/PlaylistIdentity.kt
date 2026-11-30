package voice.core.playback.session

import androidx.media3.common.MediaItem

/**
 * The stable identity of a playlist entry.
 *
 * The media id of a chapter mark embeds its start and end position, and the
 * end position of a chapter whose duration was unknown changes once the
 * player reports the real one (duration healing). Comparing raw media ids
 * would therefore fail to find the currently playing item after a heal and
 * the playlist synchronizer would give up.
 *
 * The identity only keeps what never changes for an entry: the chapter and,
 * for multi-mark chapters, the mark index.
 */
internal fun MediaId.playlistIdentity(): String? {
  return when (this) {
    is MediaId.Chapter -> "chapter:${chapterId.value}"
    is MediaId.ChapterMark -> "mark:${chapterId.value}#$markIndex"
    is MediaId.Book,
    MediaId.Recent,
    MediaId.Root,
    -> null
  }
}

internal fun MediaItem.playlistIdentity(): String? {
  return mediaId.toMediaIdOrNull()?.playlistIdentity()
}
