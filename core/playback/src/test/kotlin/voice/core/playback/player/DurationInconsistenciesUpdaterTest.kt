package voice.core.playback.player

import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.serialization.json.Json
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.UNKNOWN_END_MS
import voice.core.data.repo.ChapterRepo
import voice.core.logging.api.LogWriter
import voice.core.logging.api.Logger
import voice.core.online.OnlinePlaybackCatalog
import voice.core.playback.session.MediaId
import java.time.Instant
import kotlin.test.BeforeTest
import kotlin.test.Test

@RunWith(AndroidJUnit4::class)
class DurationInconsistenciesUpdaterTest {

  private val chapterId = ChapterId("chapter")
  private val bookId = BookId("book")

  private val chapter = Chapter(
    id = chapterId,
    name = "chapter",
    duration = 0,
    fileLastModified = Instant.now(),
    fileSize = 1,
    markData = emptyList(),
  )

  private val chapterRepo = mockk<ChapterRepo>(relaxed = true)
  private val onlinePlaybackCatalog = mockk<OnlinePlaybackCatalog> {
    every { sessionResets } returns MutableSharedFlow<String>()
    every { isOnlineBookId(any()) } returns false
  }
  private val player = mockk<Player>(relaxed = true)
  private lateinit var updater: DurationInconsistenciesUpdater

  @BeforeTest
  fun setUp() {
    Logger.install(
      object : LogWriter {
        override fun log(
          severity: Logger.Severity,
          message: String,
          throwable: Throwable?,
        ) {
        }
      },
    )
    coEvery { chapterRepo.get(chapterId) } answers { chapter }
    every { player.currentMediaItem } answers { mediaItem(playbackMediaId = true) }
    updater = DurationInconsistenciesUpdater(chapterRepo, onlinePlaybackCatalog)
    updater.attachTo(player)
  }

  private fun mediaItem(playbackMediaId: Boolean): MediaItem {
    val mediaId = if (playbackMediaId) {
      MediaId.ChapterMark(bookId, chapterId, markIndex = 0, startMs = 0, endMs = UNKNOWN_END_MS)
    } else {
      MediaId.Chapter(bookId, chapterId)
    }
    return MediaItem.Builder()
      .setMediaId(Json.encodeToString(MediaId.serializer(), mediaId))
      .build()
  }

  private fun idle() {
    shadowOf(Looper.getMainLooper()).idle()
  }

  @Test
  fun `a playback item heals an unknown chapter duration`() {
    every { player.duration } returns 137_200L

    updater.onPlaybackStateChanged(Player.STATE_READY)
    idle()

    coVerify {
      val _ = chapterRepo.updateDurationIfPresent(chapterId, 0L, 137_200L)
    }
  }

  @Test
  fun `a browsing item heals an unknown chapter duration`() {
    every { player.duration } returns 137_200L
    every { player.currentMediaItem } answers { mediaItem(playbackMediaId = false) }

    updater.onPlaybackStateChanged(Player.STATE_READY)
    idle()

    coVerify {
      val _ = chapterRepo.updateDurationIfPresent(chapterId, 0L, 137_200L)
    }
  }

  @Test
  fun `a player without a duration writes nothing`() {
    every { player.duration } returns C.TIME_UNSET

    updater.onPlaybackStateChanged(Player.STATE_READY)
    idle()

    coVerify(exactly = 0) { val _ = chapterRepo.updateDurationIfPresent(any(), any(), any()) }
  }

  @Test
  fun `a close enough duration is kept`() {
    coEvery { chapterRepo.get(chapterId) } answers { chapter.copy(duration = 137_000L) }
    every { player.duration } returns 137_200L

    updater.onPlaybackStateChanged(Player.STATE_READY)
    idle()

    coVerify(exactly = 0) { val _ = chapterRepo.updateDurationIfPresent(any(), any(), any()) }
  }

  @Test
  fun `a clearly inconsistent duration is corrected`() {
    // The player is the ground truth for a whole-chapter mark: a duration
    // that is off by more than the threshold is corrected again.
    coEvery { chapterRepo.get(chapterId) } answers { chapter.copy(duration = 60_000L) }
    every { player.duration } returns 137_200L

    updater.onPlaybackStateChanged(Player.STATE_READY)
    idle()

    coVerify {
      val _ = chapterRepo.updateDurationIfPresent(chapterId, 60_000L, 137_200L)
    }
  }

  @Test
  fun `online chapters are not healed`() {
    every { onlinePlaybackCatalog.isOnlineBookId(any()) } returns true
    every { player.duration } returns 137_200L

    updater.onPlaybackStateChanged(Player.STATE_READY)
    idle()

    coVerify(exactly = 0) { val _ = chapterRepo.updateDurationIfPresent(any(), any(), any()) }
  }

  @Test
  fun `a timeline update heals an unknown chapter duration`() {
    every { player.duration } returns 137_200L

    updater.onTimelineChanged(Timeline.EMPTY, Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE)
    idle()

    coVerify {
      val _ = chapterRepo.updateDurationIfPresent(chapterId, 0L, 137_200L)
    }
  }
}
