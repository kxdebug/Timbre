package voice.app

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.data.MarkData
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataOutputStream
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ScannerParsingRegressionDeviceTest {
  private lateinit var application: Application
  private lateinit var evidenceDirectory: File
  private val runId = UUID.randomUUID().toString()
  private val uri = Uri.parse("content://scanner.regression/chapter-track.m4b")

  @Before
  fun prepare() {
    application = ApplicationProvider.getApplicationContext()
    assertEquals("app.timbre.audiobook.validation", application.packageName)
    val evidenceRoot = File(application.filesDir, "validation-evidence").canonicalFile
    assertEquals(application.filesDir.canonicalFile, evidenceRoot.parentFile)
    val parent = File(evidenceRoot, "scanner-parsing").canonicalFile
    assertEquals(evidenceRoot, parent.parentFile)
    assertTrue(parent.isDirectory || parent.mkdirs())
    evidenceDirectory = File(parent, runId).canonicalFile
    assertEquals(parent, evidenceDirectory.parentFile)
    assertTrue("each test owns a fresh evidence directory", evidenceDirectory.mkdir())
  }

  @Test
  fun SCN02_truncatedKnownBoxDoesNotAllocateDeclaredPayload() {
    val bytes = box("moov", box("trak", box("mdia", ints(8 * 1024 * 1024, fourCc("mdhd")))))
    val source = RecordingSource(bytes)
    val output = parse(source)
    assertEquals(32, bytes.size)
    assertTrue("production parser must actually read the fixture", source.readCalls > 0)
    assertTrue("truncated mdhd cannot produce metadata", output.values<Long>("TimeScales").isEmpty())
    assertTrue("truncated input cannot produce chapters", output.values<MarkData>("ChplChapters").isEmpty())
    assertEquals(null, output.chapterTrackId)
    assertTrue("SCN-02: requested buffer=${source.largestReadBuffer}", source.largestReadBuffer <= 64 * 1024)
    evidence(
      "SCN02",
      "inputBytes=32; declaredBytes=8388608; largestReadBuffer=${source.largestReadBuffer}; readCalls=${source.readCalls}; rejectedMetadata=true",
    )
  }

  @Test
  fun SCN09_healthyChapterTrackHas108ChaptersWithoutChpl() {
    val source = RecordingSource(chapterTrackFixture())
    val output = parse(source)
    val marks = healthyChapters(source, output)
    evidence("SCN09-healthy", "trackId=2; chapters=${marks.size}; first=${marks.first()}; last=${marks.last()}; chpl=0")
  }

  @Test
  fun SCN09_trackId2To7PreservesEveryChapter() {
    val bytes = chapterTrackFixture()
    val originalSource = RecordingSource(bytes)
    val original = parse(originalSource)
    val expected = healthyChapters(originalSource, original)
    val buffer = ByteBuffer.wrap(bytes)
    var rewrittenTracks = 0
    var rewrittenReferences = 0
    fun rewriteBoxes(
      start: Int,
      end: Int,
    ) {
      var offset = start
      while (offset + 8 <= end) {
        val size = buffer.getInt(offset)
        require(size >= 8 && size <= end - offset)
        val type = bytes.copyOfRange(offset + 4, offset + 8).toString(Charsets.US_ASCII)
        val payload = offset + 8
        when (type) {
          "moov", "trak", "tref" -> rewriteBoxes(payload, offset + size)
          "tkhd" -> {
            val idOffset = payload + if (bytes[payload].toInt() == 1) 20 else 12
            if (buffer.getInt(idOffset) == 2) {
              val _ = buffer.putInt(idOffset, 7)
              rewrittenTracks++
            }
          }
          "chap" -> for (idOffset in payload until offset + size step 4) {
            if (buffer.getInt(idOffset) == 2) {
              val _ = buffer.putInt(idOffset, 7)
              rewrittenReferences++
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
    val output = parse(source)
    assertEquals(7, requireNotNull(output.chapterTrackId))
    assertTrue("ID oracle cannot use chpl fallback", output.values<MarkData>("ChplChapters").isEmpty())
    for (table in listOf("ChunkOffsets", "Durations", "StscEntries", "TimeScales")) {
      assertEquals(table, original.values<Any>(table), output.values<Any>(table))
    }
    assertTrue("ID 7 is not a table ordinal", output.values<Any>("ChunkOffsets").size < 7)
    val marks = process(source, 7, output)
    assertEquals("SCN-09: only tkhd/chap IDs changed", expected, marks)
    evidence(
      "SCN09-id7",
      "originalId=2; changedId=7; rewrittenTracks=$rewrittenTracks; rewrittenReferences=$rewrittenReferences; chapters=${marks.size}; equalToHealthy=true; chpl=0",
    )
  }

  @Test
  fun SCN10_oneByteReadsPreserveLengthAndFullTitles() {
    val first = sample("Intro")
    val source = RecordingSource(first + sample("Next"), maxRead = 1)
    val marks = process(source, 1, syntheticOutput(listOf(0L, first.size.toLong())))
    assertEquals(listOf(MarkData(0, "Intro"), MarkData(1_000, "Next")), marks)
    assertEquals(1, source.largestReadCount)
    assertEquals(first.size + sample("Next").size, source.readCalls)
    evidence("SCN10-short-read", "maxRead=1; readCalls=${source.readCalls}; marks=$marks")
  }

  @Test
  fun SCN10_unsignedTitleLengthPreserves40000Characters() {
    val title = "a".repeat(40_000)
    val source = RecordingSource(sample(title))
    val marks = process(source, 1, syntheticOutput(listOf(0L)))
    assertEquals(listOf(MarkData(0, title)), marks)
    evidence("SCN10-unsigned", "encodedTitleBytes=40000; expectedCharacters=40000; completeMarkEquality=true; chapters=${marks.size}")
  }

  private fun healthyChapters(
    source: RecordingSource,
    output: Output,
  ): List<MarkData> {
    assertEquals(2, requireNotNull(output.chapterTrackId))
    assertTrue("healthy control must use chapter track", output.values<MarkData>("ChplChapters").isEmpty())
    assertEquals(listOf("soun", "text"), output.values<String>("TrackHandlers"))
    assertEquals(108, output.values<List<Long>>("ChunkOffsets")[1].size)
    assertEquals(listOf(construct("StscEntry", 1L, 1)), output.values<List<Any>>("StscEntries")[1])
    val samples = output.values<List<Any>>("Durations")[1].sumOf { property<Long>(it, "SampleCount") }
    assertEquals(108L, samples)
    val marks = process(source, 2, output)
    assertEquals(108, marks.size)
    assertEquals(MarkData(0, "Opening Credits"), marks.first())
    assertEquals(MarkData(103_121_057, "Closing Credits"), marks.last())
    return marks
  }

  private fun chapterTrackFixture(): ByteArray {
    val bytes = InstrumentationRegistry.getInstrumentation().context.assets
      .open("scanner-parsing/chapter_track_id.m4b").use { it.readBytes() }
    val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    assertEquals(FIXTURE_SHA256, hash)
    val buffer = ByteBuffer.wrap(bytes)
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

  private fun parse(source: RecordingSource): Output {
    val visitors = listOf(
      "StscVisitor", "MdhdVisitor", "SttsVisitor", "StcoVisitor", "ChplVisitor",
      "ChapVisitor", "HdlrVisitor", "IlstVisitor", "KeysVisitor", "TkhdVisitor",
    ).map { construct("visitor.$it") }
    val parser = construct("Mp4BoxParser", *visitors.toTypedArray())
    val input = construct("Mp4BoxInput", uri, source)
    return (input as Closeable).use {
      val _ = call(input, "open")
      Output(requireNotNull(call(parser, "invoke", input)))
    }
  }

  @Suppress("UNCHECKED_CAST")
  private fun process(
    source: RecordingSource,
    id: Int,
    output: Output,
  ): List<MarkData> = try {
    call(construct("ChapterTrackProcessor"), "invoke", uri, source, id, output.raw) as List<MarkData>
  } finally {
    source.close()
  }

  private fun syntheticOutput(offsets: List<Long>): Output {
    val output = Output(construct("Mp4ChpaterExtractorOutput"))
    assertTrue(output.mutable<List<Long>>("ChunkOffsets").add(offsets))
    assertTrue(output.mutable<List<Any>>("Durations").add(listOf(construct("SttsEntry", offsets.size.toLong(), 1_000L))))
    assertTrue(output.mutable<List<Any>>("StscEntries").add(listOf(construct("StscEntry", 1L, 1))))
    assertTrue(output.mutable<Long>("TimeScales").add(1_000L))
    assertTrue(output.mutable<Int>("TrackIds").add(1))
    return output
  }

  private class Output(val raw: Any) {
    val chapterTrackId: Int? get() = property(raw, "ChapterTrackId")
    fun <T> values(name: String): List<T> = property(raw, name)
    fun <T> mutable(name: String): MutableList<T> = property(raw, name)
  }

  private fun evidence(
    label: String,
    observation: String,
  ) {
    val target = File(evidenceDirectory, "$label.txt").canonicalFile
    assertEquals(evidenceDirectory, target.parentFile)
    assertTrue(target.createNewFile())
    val batchLabel = InstrumentationRegistry.getArguments().getString("setRunLabel").orEmpty()
    target.writeText(
      "label=$batchLabel; atEpochMillis=${System.currentTimeMillis()}; run=$runId; package=${application.packageName}; case=$label; $observation\n",
    )
    val _ = Log.i("AuditScannerParsing", "run=$runId; case=$label; $observation")
  }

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
    var readCalls = 0
      private set
    var largestReadCount = 0
      private set

    override fun addTransferListener(transferListener: TransferListener): Unit = Unit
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
      readCalls++
      largestReadBuffer = maxOf(largestReadBuffer, buffer.size)
      if (length == 0) return 0
      if (position >= bytes.size) return C.RESULT_END_OF_INPUT
      val count = minOf(length, maxRead, bytes.size - position)
      largestReadCount = maxOf(largestReadCount, count)
      val _ = bytes.copyInto(buffer, offset, position, position + count)
      position += count
      return count
    }
    override fun getUri(): Uri? = openedUri
    override fun close(): Unit = Unit
  }

  companion object {
    private const val FIXTURE_SHA256 = "fade9fb238b7b911601ac5a465afdf1beaca845f424aaecae686f32f71f49f08"

    private fun construct(
      name: String,
      vararg arguments: Any,
    ): Any = unwrap {
      Class.forName("voice.core.scanner.mp4.$name").declaredConstructors.single {
        !it.isSynthetic && it.parameterCount == arguments.size
      }.apply { isAccessible = true }.newInstance(*arguments)
    }

    private fun call(
      target: Any,
      name: String,
      vararg arguments: Any,
    ): Any? = unwrap {
      target.javaClass.declaredMethods.single {
        !it.isSynthetic && it.name == name && it.parameterCount == arguments.size
      }.apply { isAccessible = true }.invoke(target, *arguments)
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> property(
      target: Any,
      name: String,
    ): T = call(target, "get$name") as T

    private fun <T> unwrap(block: () -> T): T = try {
      block()
    } catch (failure: InvocationTargetException) {
      throw requireNotNull(failure.cause)
    }
  }
}
