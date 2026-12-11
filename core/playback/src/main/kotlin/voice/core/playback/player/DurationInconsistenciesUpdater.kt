package voice.core.playback.player

import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import voice.core.data.ChapterId
import voice.core.data.repo.ChapterRepo
import voice.core.logging.api.Logger
import voice.core.online.OnlinePlaybackCatalog
import voice.core.playback.session.MediaId
import voice.core.playback.session.toMediaIdOrNull

@Inject
class DurationInconsistenciesUpdater(
  private val chapterRepo: ChapterRepo,
  private val onlinePlaybackCatalog: OnlinePlaybackCatalog,
) : Player.Listener {

  private lateinit var player: Player

  private val scope = MainScope()

  /**
   * Chapters with a heal in flight. The ready state and the timeline update
   * both fire for the same chapter, and both would read the old duration
   * before either write lands, producing a duplicate database write.
   */
  private val healingChapters = mutableSetOf<ChapterId>()

  fun attachTo(player: Player) {
    this.player = player
    player.addListener(this)
  }

  override fun onPlaybackStateChanged(playbackState: Int) {
    if (playbackState != Player.STATE_READY) return
    healCurrentChapter()
  }

  override fun onTimelineChanged(
    timeline: Timeline,
    reason: Int,
  ) {
    // a remote stream can still be without a duration when it first reports
    // ready: the timeline update is where the real one arrives
    if (reason != Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE) return
    healCurrentChapter()
  }

  private fun healCurrentChapter() {
    val mediaId = player.currentMediaItem?.mediaId?.toMediaIdOrNull()
      ?: return
    // playback items carry chapter mark ids, browsing carries chapter ids -
    // both refer to the same chapter row, and before this fix playback items
    // never reached the heal below at all
    val (bookId, chapterId) = when (mediaId) {
      is MediaId.Chapter -> mediaId.bookId to mediaId.chapterId
      is MediaId.ChapterMark -> mediaId.bookId to mediaId.chapterId
      else -> return
    }
    // online chapters manage their durations through the catalog: live
    // chapters are 0 by design and must stay 0
    if (onlinePlaybackCatalog.isOnlineBookId(bookId)) return
    val playerDuration = player.duration
    if (playerDuration == C.TIME_UNSET || playerDuration <= 0L) return
    scope.launch {
      if (!beginHeal(chapterId)) return@launch
      try {
        val chapter = chapterRepo.get(chapterId) ?: return@launch
        val healedDuration = ChapterDurationHeal.healedDurationMs(
          chapter = chapter,
          playerDurationMs = playerDuration,
        ) ?: return@launch
        Logger.d(
          """For chapter=${chapter.id}, we had ${chapter.duration},
            |but the player reported $playerDuration. Updating the chapter now
          """.trimMargin(),
        )
        if (!chapterRepo.updateDurationIfPresent(chapter.id, chapter.duration, healedDuration)) return@launch
      } finally {
        endHeal(chapterId)
      }
    }
  }

  private fun beginHeal(chapterId: ChapterId): Boolean {
    return synchronized(healingChapters) { healingChapters.add(chapterId) }
  }

  private fun endHeal(chapterId: ChapterId) {
    synchronized(healingChapters) { healingChapters.remove(chapterId) }
  }
}
