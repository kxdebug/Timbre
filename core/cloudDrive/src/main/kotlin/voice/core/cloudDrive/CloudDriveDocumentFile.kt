package voice.core.cloudDrive

import android.net.Uri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CancellationException
import voice.core.documentfile.CachedDocumentFile
import voice.core.documentfile.DocumentFileSchemeHandler
import java.io.IOException

@ContributesIntoSet(AppScope::class)
@Inject
public class CloudDriveDocumentHandler(private val library: CloudDriveLibrary) : DocumentFileSchemeHandler {
  override fun supports(uri: Uri): Boolean = uri.scheme == "cloud"
  override fun create(uri: Uri): CachedDocumentFile = CloudDriveDocumentFile(library, uri)
}

internal class CloudDriveDocumentFile(
  private val library: CloudDriveLibrary,
  override val uri: Uri,
  private var entry: CloudDriveEntry? = null,
  initialError: Throwable? = null,
) : CachedDocumentFile {
  override val filenameOnly: Boolean = true
  override var error: Throwable? = initialError
    private set

  // A child handed out by children() already knows its entry, so it must not
  // read the store again: every property (name/length/lastModified/...) used to
  // collect the whole cloud drive state from disk, once per call.
  private suspend fun entry(): CloudDriveEntry = entry ?: library.metadata(uri)?.also { entry = it }
    ?: throw IOException("Cloud drive file metadata unavailable")

  override suspend fun children(): List<CachedDocumentFile> {
    error?.let { throw it }
    if (!entry().isDirectory) return emptyList()
    return try {
      val ref = CloudDriveUri.parse(uri) ?: throw IOException("Invalid cloud drive folder")
      library.browse(ref.accountId, ref.fileId).map {
        CloudDriveDocumentFile(library, CloudDriveUri.create(ref.providerId, ref.accountId, it.id), it)
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      error = e
      // Propagate nested listing failures so scans never interpret them as deletions.
      throw e
    }
  }

  override suspend fun name(): String = entry().name
  override suspend fun isDirectory(): Boolean = entry().isDirectory
  override suspend fun isFile(): Boolean = !entry().isDirectory
  override suspend fun length(): Long = entry().size
  override suspend fun lastModified(): Long = entry().modifiedAt
}
