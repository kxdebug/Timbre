package voice.core.scanner.mp4.visitor

import androidx.media3.common.util.ParsableByteArray
import dev.zacsweers.metro.Inject
import voice.core.scanner.mp4.Mp4ChpaterExtractorOutput

@Inject
internal class TkhdVisitor : AtomVisitor {
  override val path: List<String> = listOf("moov", "trak", "tkhd")

  override fun visit(
    buffer: ParsableByteArray,
    parseOutput: Mp4ChpaterExtractorOutput,
  ) {
    val version = buffer.readUnsignedByte()
    require(version == 0 || version == 1) { "Unsupported tkhd version $version" }
    buffer.skipBytes(if (version == 1) 19 else 11)
    parseOutput.trackIds += buffer.readUnsignedIntToInt()
  }
}
