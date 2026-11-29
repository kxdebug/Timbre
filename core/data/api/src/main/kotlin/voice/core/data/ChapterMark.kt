package voice.core.data

import kotlinx.serialization.Serializable
import kotlin.time.Duration

@Serializable
public data class MarkData(
  val startMs: Long,
  val name: String,
) : Comparable<MarkData> {
  override fun compareTo(other: MarkData): Int {
    return startMs.compareTo(other.startMs)
  }
}

@Serializable
public data class ChapterMark(
  val name: String?,
  val startMs: Long,
  val endMs: Long,
) {

  init {
    require(startMs < endMs) {
      "Start must be less than end in $this"
    }
  }

  public operator fun contains(position: Duration): Boolean = position.inWholeMilliseconds in startMs..endMs
  public operator fun contains(positionMs: Long): Boolean = positionMs in startMs..endMs
}

/**
 * End of an open-ended fallback mark for a chapter whose duration is unknown
 * (a filename-only import writes chapters without reading their files). The
 * player clamps such a clip to the real media duration.
 */
public const val UNKNOWN_END_MS: Long = Long.MAX_VALUE

/** The duration of an open-ended mark is unknown: report 0, not the raw end. */
public val ChapterMark.durationMs: Long
  get() = if (endMs == UNKNOWN_END_MS) 0L else (endMs - startMs).coerceAtLeast(0L)

public fun Chapter.markForPosition(positionInChapterMs: Long): ChapterMark {
  val clampedPositionInChapterMs = positionInChapterMs.coerceIn(
    0L,
    (duration - 1).coerceAtLeast(0L),
  )
  return chapterMarks.find { clampedPositionInChapterMs in it.startMs..it.endMs }
    ?: chapterMarks.first()
}
