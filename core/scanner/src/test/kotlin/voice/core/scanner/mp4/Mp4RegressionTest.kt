package voice.core.scanner.mp4

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.data.MarkData
import voice.core.scanner.mp4.visitor.ChapVisitor
import voice.core.scanner.mp4.visitor.ChplVisitor
import voice.core.scanner.mp4.visitor.HdlrVisitor
import voice.core.scanner.mp4.visitor.IlstVisitor
import voice.core.scanner.mp4.visitor.KeysVisitor
import voice.core.scanner.mp4.visitor.MdhdVisitor
import voice.core.scanner.mp4.visitor.StcoVisitor
import voice.core.scanner.mp4.visitor.StscVisitor
import voice.core.scanner.mp4.visitor.SttsVisitor
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class Mp4RegressionTest {

  private val uri = Uri.parse("content://scanner.regression/chapter-track.m4b")

  @Test
  fun truncatedKnownBoxDoesNotAllocateItsDeclaredPayload() {
    // A 32-byte input asks for 8 MiB. This observes the actual allocated array
    // passed to read(), without ever asking the test VM for a GB-sized array.
    val bytes = box("moov", box("trak", box("mdia", ints(8 * 1024 * 1024, fourCc("mdhd")))))
    val source = RecordingSource(bytes)
    Mp4BoxInput.create(uri, source).use { input ->
      input.open()
      parser()(input)
    }

    assertEquals(32, bytes.size)
    assertTrue(
      source.largestReadBuffer <= 64 * 1024,
      "SCN-02: a 32-byte truncated input allocated ${source.largestReadBuffer} bytes before EOF",
    )
  }

  @Test
  fun chapterTrackFixtureIsReadableWithoutChplFallback() {
    val source = RecordingSource(chapterTrackFixture())
    val output = Mp4BoxInput.create(uri, source).use { input ->
      input.open()
      parser()(input)
    }
    val _ = assertHealthyChapterTrack(source, output)
  }

  @Test
  fun nonContiguousTrackIdResolvesItsOwnChapterTables() {
    val bytes = chapterTrackFixture()
    val originalSource = RecordingSource(bytes)
    val original = Mp4BoxInput.create(uri, originalSource).use { input ->
      input.open()
      parser()(input)
    }
    val expected = assertHealthyChapterTrack(originalSource, original)
    val oldId = original.chapterTrackId!!
    val buffer = java.nio.ByteBuffer.wrap(bytes)
    var rewrittenTracks = 0
    var rewrittenReferences = 0
    fun rewriteBoxes(
      start: Int,
      end: Int,
    ) {
      var offset = start
      while (offset + 8 <= end) {
        val size = buffer.getInt(offset)
        require(size >= 8 && offset + size <= end)
        val type = bytes.copyOfRange(offset + 4, offset + 8).toString(Charsets.US_ASCII)
        val payload = offset + 8
        when (type) {
          "moov", "trak", "tref" -> rewriteBoxes(payload, offset + size)
          "tkhd" -> {
            val idOffset = payload + if (bytes[payload].toInt() == 1) 20 else 12
            if (buffer.getInt(idOffset) == oldId) {
              buffer.putInt(idOffset, 7)
              rewrittenTracks++
            }
          }
          "chap" -> {
            for (idOffset in payload until offset + size step 4) {
              if (buffer.getInt(idOffset) == oldId) {
                buffer.putInt(idOffset, 7)
                rewrittenReferences++
              }
            }
          }
        }
        offset += size
      }
    }
    rewriteBoxes(0, bytes.size)
    assertEquals(1, rewrittenTracks)
    assertTrue(rewrittenReferences >= 1)
    val source = RecordingSource(bytes)
    val output = Mp4BoxInput.create(uri, source).use { input ->
      input.open()
      parser()(input)
    }
    assertEquals(7, output.chapterTrackId)
    assertTrue(output.chplChapters.isEmpty(), "the ID oracle must not fall back to chpl")
    assertEquals(original.chunkOffsets, output.chunkOffsets)
    assertEquals(original.durations, output.durations)
    assertEquals(original.stscEntries, output.stscEntries)
    assertEquals(original.timeScales, output.timeScales)
    assertTrue(output.chunkOffsets.size < 7, "ID 7 is deliberately not a table ordinal")

    val marks = ChapterTrackProcessor()(uri, source, output.chapterTrackId!!, output)

    assertEquals(expected, marks, "SCN-09: only tkhd/chap IDs changed in the valid MP4 sample")
  }

  @Test
  fun chapterLengthAndTitleAreReadFullyAcrossOneByteReads() {
    val first = sample("Intro")
    val source = RecordingSource(first + sample("Next"), maxRead = 1)
    val marks = ChapterTrackProcessor()(uri, source, 1, output(listOf(0L, first.size.toLong())))

    assertEquals(listOf(MarkData(0, "Intro"), MarkData(1_000, "Next")), marks, "SCN-10")
  }

  @Test
  fun chapterTitleLengthIsUnsigned() {
    val title = "a".repeat(40_000)
    val source = RecordingSource(sample(title))

    val marks = ChapterTrackProcessor()(uri, source, 1, output(listOf(0)))

    assertEquals(listOf(MarkData(0, title)), marks, "SCN-10: valid uint16 length exceeds Short.MAX_VALUE")
  }

  private fun assertHealthyChapterTrack(
    source: RecordingSource,
    output: Mp4ChpaterExtractorOutput,
  ): List<MarkData> {
    assertEquals(2, output.chapterTrackId, "the unmodified chap reference targets tkhd ID 2")
    assertTrue(output.chplChapters.isEmpty(), "healthy control must use the chapter track rather than chpl")
    assertEquals(listOf("soun", "text"), output.trackHandlers)
    assertEquals(108, output.chunkOffsets[1].size)
    assertEquals(listOf(StscEntry(1, 1)), output.stscEntries[1])
    assertEquals(108L, output.durations[1].sumOf { it.sampleCount })
    val chapters = ChapterTrackProcessor()(uri, source, output.chapterTrackId!!, output)
    assertEquals(108, chapters.size, "the rechunked chapter track must be healthy before changing its ID")
    assertEquals(MarkData(0, "Opening Credits"), chapters.first())
    assertEquals(MarkData(103_121_057, "Closing Credits"), chapters.last())
    return chapters
  }

  private fun chapterTrackFixture(): ByteArray {
    val bytes = javaClass.classLoader!!.getResourceAsStream("chapter_track_id.m4b")!!.use { it.readBytes() }
    val buffer = java.nio.ByteBuffer.wrap(bytes)
    data class Box(
      val type: String,
      val start: Int,
      val end: Int,
    ) {
      val payload: Int get() = start + 8
    }
    fun children(
      start: Int,
      end: Int,
    ): List<Box> {
      val result = mutableListOf<Box>()
      var offset = start
      while (offset < end) {
        require(offset + 8 <= end)
        val size = buffer.getInt(offset)
        require(size >= 8 && size <= end - offset)
        result += Box(bytes.copyOfRange(offset + 4, offset + 8).toString(Charsets.US_ASCII), offset, offset + size)
        offset += size
      }
      return result
    }
    fun Box.child(type: String): Box = children(payload, end).single { it.type == type }
    val moov = children(0, bytes.size).single { it.type == "moov" }
    val chapterTrack = children(moov.payload, moov.end).single { track ->
      track.type == "trak" && track.child("tkhd").let { tkhd ->
        val idOffset = tkhd.payload + if (bytes[tkhd.payload].toInt() == 1) 20 else 12
        buffer.getInt(idOffset) == 2
      }
    }
    val stbl = chapterTrack.child("mdia").child("minf").child("stbl")
    val stco = stbl.child("stco")
    val stsc = stbl.child("stsc")
    val stsz = stbl.child("stsz")
    assertEquals(1, buffer.getInt(stco.payload + 4))
    assertEquals(1, buffer.getInt(stsc.payload + 4))
    assertEquals(1, buffer.getInt(stsc.payload + 8))
    assertEquals(108, buffer.getInt(stsc.payload + 12))
    assertEquals(0, buffer.getInt(stsz.payload + 4))
    assertEquals(108, buffer.getInt(stsz.payload + 8))
    var sampleOffset = buffer.getInt(stco.payload + 8)
    val offsets = (0 until 108).map { index ->
      val size = buffer.getInt(stsz.payload + 12 + index * 4)
      val offset = sampleOffset
      require(size > 0 && offset + size <= moov.start)
      val titleLength = buffer.getShort(offset).toInt() and 0xffff
      require(titleLength + 2 <= size)
      sampleOffset += size
      offset
    }
    assertEquals("Opening Credits", bytes.copyOfRange(offsets.first() + 2, offsets.first() + 17).toString(Charsets.UTF_8))
    assertEquals("Closing Credits", bytes.copyOfRange(offsets.last() + 2, offsets.last() + 17).toString(Charsets.UTF_8))
    // The sample has 108 chapter samples in one chunk and an independent chpl.
    // Split only its chunk table; chapter bytes before moov keep their offsets.
    val containers = setOf("moov", "trak", "tref", "mdia", "minf", "stbl", "udta")
    var disabledChpl = 0
    fun rewrite(
      start: Int,
      end: Int,
    ): ByteArray = children(start, end).fold(ByteArray(0)) { result, current ->
      val rewritten = when {
        current.start == stco.start -> box("stco", ints(0, offsets.size, *offsets.toIntArray()))
        current.start == stsc.start -> box("stsc", ints(0, 1, 1, 1, 1))
        current.type == "chpl" -> {
          disabledChpl++
          box("free", bytes.copyOfRange(current.payload, current.end))
        }
        current.type in containers -> box(current.type, rewrite(current.payload, current.end))
        else -> bytes.copyOfRange(current.start, current.end)
      }
      result + rewritten
    }
    val fixture = rewrite(0, bytes.size)
    assertEquals(1, disabledChpl)
    assertTrue(bytes.copyOfRange(0, moov.start).contentEquals(fixture.copyOfRange(0, moov.start)))
    return fixture
  }

  private fun output(offsets: List<Long>) = Mp4ChpaterExtractorOutput(
    chunkOffsets = mutableListOf(offsets),
    durations = mutableListOf(listOf(SttsEntry(offsets.size.toLong(), 1_000))),
    stscEntries = mutableListOf(listOf(StscEntry(1, 1))),
    timeScales = mutableListOf(1_000),
    trackIds = mutableListOf(1),
  )

  private fun parser() = Mp4BoxParser(
    StscVisitor(), MdhdVisitor(), SttsVisitor(), StcoVisitor(), ChplVisitor(), ChapVisitor(),
    HdlrVisitor(), IlstVisitor(), KeysVisitor(), voice.core.scanner.mp4.visitor.TkhdVisitor(),
  )

  private fun sample(title: String): ByteArray {
    val text = title.toByteArray(Charsets.UTF_8)
    return ByteArrayOutputStream().also { bytes ->
      DataOutputStream(bytes).use { output ->
        output.writeShort(text.size)
        output.write(text)
      }
    }.toByteArray()
  }

  private fun box(
    type: String,
    payload: ByteArray,
  ): ByteArray = ints(payload.size + 8, fourCc(type)) + payload

  private fun ints(vararg values: Int): ByteArray = ByteArrayOutputStream().also { bytes ->
    DataOutputStream(bytes).use { output -> values.forEach(output::writeInt) }
  }.toByteArray()

  private fun fourCc(value: String): Int = value.fold(0) { result, char -> (result shl 8) or char.code }

  private class RecordingSource(
    private val bytes: ByteArray,
    private val maxRead: Int = Int.MAX_VALUE,
  ) : DataSource {
    private var position = 0
    private var openedUri: Uri? = null
    var largestReadBuffer = 0
      private set

    override fun addTransferListener(transferListener: TransferListener) = Unit

    override fun open(dataSpec: DataSpec): Long {
      position = dataSpec.position.toInt()
      openedUri = dataSpec.uri
      return (bytes.size - position).coerceAtLeast(0).toLong()
    }

    override fun read(
      buffer: ByteArray,
      offset: Int,
      length: Int,
    ): Int {
      largestReadBuffer = maxOf(largestReadBuffer, buffer.size)
      if (length == 0) return 0
      if (position >= bytes.size) return C.RESULT_END_OF_INPUT
      val count = minOf(length, maxRead, bytes.size - position)
      bytes.copyInto(buffer, offset, position, position + count)
      position += count
      return count
    }

    override fun getUri(): Uri? = openedUri
    override fun close() = Unit
  }
}
