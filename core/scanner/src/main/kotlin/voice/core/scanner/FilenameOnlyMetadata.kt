package voice.core.scanner

import voice.core.documentfile.CachedDocumentFile
import voice.core.documentfile.nameWithoutExtension
import kotlin.time.Duration.Companion.milliseconds

/**
 * The metadata of a filename-only import: the name comes from the file name,
 * nothing is read from the file itself.
 *
 * [knownDurationMs] is the duration the chapter row already carries. A rescan
 * must not downgrade a chapter whose duration is known (measured by an earlier
 * full import or healed during playback): the file changed, so the row is
 * rewritten, but the duration is the only piece of information a filename-only
 * import cannot recover on its own.
 */
internal suspend fun filenameOnlyMetadata(
  file: CachedDocumentFile,
  knownDurationMs: Long,
): Metadata {
  val durationMs = knownDurationMs.takeIf { it > 0L } ?: 0L
  return Metadata.Builder(file.nameWithoutExtension()).build(durationMs.milliseconds)
}
