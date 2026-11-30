package voice.core.data

import android.net.Uri
import androidx.core.net.toUri
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Ignore
import androidx.room.PrimaryKey
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.time.Instant

@Entity(tableName = "chapters2")
public data class Chapter(
  @PrimaryKey
  val id: ChapterId,
  val name: String?,
  val duration: Long,
  val fileLastModified: Instant,
  @ColumnInfo(defaultValue = "0")
  val fileSize: Long,
  val markData: List<MarkData>,
) : Comparable<Chapter> {

  @Ignore
  val chapterMarks: List<ChapterMark> = parseMarkData()

  override fun compareTo(other: Chapter): Int {
    return id.compareTo(other.id)
  }
}

private fun Chapter.parseMarkData(): List<ChapterMark> {
  return try {
    // A duration of 0 means unknown - a filename-only import writes chapters
    // without reading their files. An open-ended mark lets the player clamp
    // the clip to the real media duration, while [0, 1] would clip every
    // chapter to a single millisecond and the playlist would race through
    // the whole book without ever playing.
    //
    // The check runs before the embedded marks are inspected: when the real
    // duration is unknown, embedded start positions cannot be trusted either
    // (they would all be clamped to the 1 ms window), so they are dropped.
    // Online chapters always arrive with a positive placeholder duration,
    // so they never take this branch.
    if (duration <= 0L) {
      return listOf(ChapterMark(name, 0L, UNKNOWN_END_MS))
    }
    val positions = markData.map { it.startMs }.toSet()
    val sorted = markData.filterNot { it.startMs - 1 in positions || it.startMs < 0 }
      .distinctBy { it.startMs }
      .sortedBy { it.startMs }
    val maxEndMs = (duration - 1).coerceAtLeast(1)
    if (sorted.isEmpty()) {
      return listOf(ChapterMark(name, 0L, maxEndMs))
    }

    val result = mutableListOf<ChapterMark>()
    for ((index, mark) in sorted.withIndex()) {
      val name = mark.name
      val previous = result.lastOrNull()
      val next = sorted.getOrNull(index + 1)

      val endMs = if (next != null && next.startMs <= duration - 2) {
        next.startMs - 1
      } else {
        maxEndMs
      }

      if (previous == null) {
        result += ChapterMark(
          name = name,
          startMs = 0L,
          endMs = endMs,
        )
      } else if (previous.endMs + 1 < duration && previous.endMs + 1 < endMs) {
        result += ChapterMark(
          name = name,
          startMs = previous.endMs + 1,
          endMs = endMs,
        )
      }
    }
    result
  } catch (e: Exception) {
    throw IllegalStateException("Could not parse marks from $this", e)
  }
}

internal object ChapterIdSerializer : KSerializer<ChapterId> {

  override val descriptor: SerialDescriptor
    get() = PrimitiveSerialDescriptor("chapterId", PrimitiveKind.STRING)

  override fun deserialize(decoder: Decoder): ChapterId = ChapterId(normalizeRemoteUrl(decoder.decodeString()))

  override fun serialize(
    encoder: Encoder,
    value: ChapterId,
  ) {
    encoder.encodeString(normalizeRemoteUrl(value.value))
  }
}

public fun ChapterId.toUri(): Uri = value.toUri()
