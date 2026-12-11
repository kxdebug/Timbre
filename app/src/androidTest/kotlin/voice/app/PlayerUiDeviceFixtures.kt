package voice.app

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import voice.core.data.Book
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterId
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant

internal object PlayerUiDeviceFixtures {
  const val PACKAGE = "app.timbre.audiobook.validation"

  fun assertIsolated(context: Context) {
    check(context.packageName == PACKAGE) { "PUI device validation requires $PACKAGE; actual=${context.packageName}" }
  }

  fun localBook(
    context: Context,
    prefix: String,
    seconds: Int = 60,
  ): Book {
    assertIsolated(context)
    val key = "$prefix-${SystemClock.elapsedRealtime()}"
    val directory = File(context.filesDir, "player-ui-regression/$key")
    check(directory.mkdirs()) { "Cannot create isolated PUI audio directory" }
    val wave = wav(seconds)
    val chapters = (1..2).map { number ->
      val file = File(directory, "$number.wav")
      file.writeBytes(wave)
      Chapter(
        id = ChapterId(Uri.fromFile(file).toString()),
        name = "$key chapter $number",
        duration = seconds * 1_000L,
        fileLastModified = Instant.EPOCH,
        fileSize = file.length(),
        markData = emptyList(),
      )
    }
    return Book(
      content = BookContent(
        id = BookId(Uri.fromFile(directory).toString()),
        name = key,
        author = "Player UI regression",
        playbackSpeed = 1f,
        skipSilence = false,
        isActive = true,
        lastPlayedAt = Instant.EPOCH,
        addedAt = Instant.EPOCH,
        chapters = chapters.map { it.id },
        currentChapter = chapters.first().id,
        positionInChapter = 10_000,
        cover = null,
        gain = 0f,
        genre = null,
        narrator = null,
        series = null,
        part = null,
      ),
      chapters = chapters,
    )
  }

  private fun wav(seconds: Int): ByteArray {
    val sampleRate = 8_000
    val count = seconds * sampleRate
    val result = ByteArray(44 + count)
    ByteBuffer.wrap(result).order(ByteOrder.LITTLE_ENDIAN).apply {
      val _ = put("RIFF".toByteArray(Charsets.US_ASCII))
      val _ = putInt(36 + count)
      val _ = put("WAVEfmt ".toByteArray(Charsets.US_ASCII))
      val _ = putInt(16)
      val _ = putShort(1)
      val _ = putShort(1)
      val _ = putInt(sampleRate)
      val _ = putInt(sampleRate)
      val _ = putShort(1)
      val _ = putShort(8)
      val _ = put("data".toByteArray(Charsets.US_ASCII))
      val _ = putInt(count)
    }
    for (index in 0 until count) {
      result[index + 44] = (128 + if (index % 20 < 10) 24 else -24).toByte()
    }
    return result
  }
}
