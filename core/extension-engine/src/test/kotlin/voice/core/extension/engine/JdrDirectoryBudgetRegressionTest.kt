package voice.core.extension.engine

import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class JdrDirectoryBudgetRegressionTest {
  @Test
  fun emptyDirectoriesRemainValid() {
    val bytes = archive(listOf("empty/" to 0))
    assertEquals("validation.ext01", JdrArchive.parse(bytes).manifest.id)
  }

  @Test
  fun EXT01_oversizedDirectoryPayloadMustBeRejectedLikeRegularPayload() {
    val payloadBytes = 33 * MIB
    val regular = archive(listOf("padding.bin" to payloadBytes))
    assertFailsWith<JdrFormatException> { JdrArchive.parse(regular) }

    val directory = archive(listOf("padding/" to payloadBytes))
    assertEquals(payloadBytes.toLong(), payloadSizes(directory).getValue("padding/"))
    assertFailsWith<JdrFormatException>("A directory entry must not bypass the inflation budget") {
      JdrArchive.parse(directory)
    }
  }

  @Test
  fun EXT01_cumulativeDirectoryPayloadMustCountTowardTotalBudget() {
    val regular = archive((1..9).map { "padding$it.bin" to 4 * MIB })
    assertFailsWith<JdrFormatException> { JdrArchive.parse(regular) }

    val directory = archive((1..9).map { "padding$it/" to 4 * MIB })
    val observed = payloadSizes(directory).filterKeys { it.startsWith("padding") }
    assertEquals(9, observed.size)
    assertEquals(36L * MIB, observed.values.sum())
    assertFailsWith<JdrFormatException>("Directory bytes must count toward the 32 MiB total") {
      JdrArchive.parse(directory)
    }
  }

  private fun archive(payloads: List<Pair<String, Int>>): ByteArray {
    val output = ByteArrayOutputStream()
    ZipOutputStream(output).use { zip ->
      fun text(
        name: String,
        value: String,
      ) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(value.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
      }
      text(
        "manifest.json",
        """{"id":"validation.ext01","name":"EXT01","version":"1.0.0","sources":[{"id":"extval_zip","name":"EXT01","script":"source.js"}]}""",
      )
      text("source.js", "registerSource({id:'extval_zip',async search(){return []}});")
      val chunk = ByteArray(64 * 1024) { 'x'.code.toByte() }
      payloads.forEach { (name, size) ->
        zip.putNextEntry(ZipEntry(name))
        var remaining = size
        while (remaining > 0) {
          val count = minOf(remaining, chunk.size)
          zip.write(chunk, 0, count)
          remaining -= count
        }
        zip.closeEntry()
      }
      text("tail.txt", "stream-reached-tail")
    }
    return output.toByteArray().also { bytes ->
      assertTrue(bytes.size < JdrArchive.MAX_TOTAL_BYTES)
      val sha256 = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
      println("EXT01 JVM input: compressed=${bytes.size}; payloads=$payloads; sha256=$sha256")
    }
  }

  private fun payloadSizes(bytes: ByteArray): Map<String, Long> {
    val sizes = linkedMapOf<String, Long>()
    ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
      val chunk = ByteArray(64 * 1024)
      var entry = zip.nextEntry
      while (entry != null) {
        var count = 0L
        while (true) {
          val read = zip.read(chunk)
          if (read < 0) break
          count += read
        }
        sizes[entry.name] = count
        if (entry.name.startsWith("padding") && entry.name.endsWith('/')) assertTrue(entry.isDirectory)
        entry = zip.nextEntry
      }
    }
    assertEquals("stream-reached-tail".length.toLong(), sizes["tail.txt"])
    return sizes
  }

  private companion object {
    const val MIB = 1024 * 1024
  }
}
