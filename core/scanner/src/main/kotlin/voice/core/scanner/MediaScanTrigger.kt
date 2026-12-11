package voice.core.scanner

import android.os.SystemClock
import androidx.datastore.core.DataStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import voice.core.data.BookId
import voice.core.data.folders.AudiobookFolders
import voice.core.data.folders.FolderType
import voice.core.data.folders.RemoteBookSources
import voice.core.data.repo.BookRepository
import voice.core.data.store.AnalysisParallelismStore
import voice.core.documentfile.CachedDocumentFile
import voice.core.logging.api.Logger
import voice.core.webdav.WebDavLibrary
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.measureTime

@SingleIn(AppScope::class)
@Inject
public class MediaScanTrigger
internal constructor(
  private val audiobookFolders: AudiobookFolders,
  private val remoteBookSources: RemoteBookSources,
  private val scanner: MediaScanner,
  private val coverScanner: CoverScanner,
  private val bookRepo: BookRepository,
  private val scanProgressReporter: ScanProgressReporter,
  @AnalysisParallelismStore private val analysisParallelismStore: DataStore<Int>,
  @MediaAnalysisSemaphore private val analysisSemaphore: Semaphore,
  private val webDavLibrary: WebDavLibrary,
) {

  public val scannerActive: Flow<Boolean>
    field = MutableStateFlow(false)

  public val bookScanProgress: StateFlow<Map<BookId, BookScanProgress>>
    get() = scanProgressReporter.bookProgress

  /**
   * Books of the running (or last) scan that could not be imported completely.
   * The shelf shows them on the card of the book together with a retry.
   */
  public val bookScanErrors: StateFlow<Map<BookId, BookScanError>>
    get() = scanProgressReporter.bookErrors

  private val scope = CoroutineScope(Dispatchers.IO)
  private var scanningJob: Job? = null

  /**
   * Identifies the scan that currently owns [scannerActive] and the reported
   * progress. A cancelled scan must not reset the state of the scan that
   * replaced it, otherwise the library stops showing the import progress.
   */
  private val scanGeneration = AtomicInteger()

  private var lastScanCompletedAt: Long? = null

  /** Starts the app-start refresh of local folders. */
  public fun automaticScan() {
    scope.launch {
      try {
        webDavLibrary.recoverPendingMigrations()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Logger.w(e, "Could not recover pending WebDAV migrations")
        return@launch
      }
      // The first shelf composition assembles local books, which reads the
      // content table and then every chapter row. The scan does the same
      // warm-up, but only after its own start-up delay - by then the first
      // frame has already paid for both queries. Starting it here overlaps
      // the read with the activity/DI start-up instead.
      warmUpLibraryCaches()
      scan()
    }
  }

  private suspend fun warmUpLibraryCaches() {
    try {
      val books = bookRepo.localBooks()
      Logger.i("warmed up the book cache with ${books.size} books before the first frame")
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      // the shelf reads the same data and reports its own failure
      Logger.w(e, "Could not warm up the book cache at start-up")
    }
  }

  public fun scan(restartIfScanning: Boolean = false) {
    Logger.i("scanForFiles with restartIfScanning=$restartIfScanning")
    if (scanningJob?.isActive == true && !restartIfScanning) {
      return
    }
    // a scan queries every audio file through the documents provider, which is
    // also the path the player takes to open the next chapter. Re-scanning on
    // every shelf appearance therefore stalls the playback of big books, so an
    // unchanged library is only re-scanned after some time has passed. Adding
    // or removing a folder always restarts the scan.
    if (!restartIfScanning && skippedRecently()) {
      Logger.i("Skipping the scan because the previous one completed recently")
      return
    }
    // the first scan of a process shares the cold-start window with the first
    // frame; give composition and shelf paint a moment before walking every
    // folder. Explicit retries (restartIfScanning) and later rescans skip this.
    val deferFirstScan = !restartIfScanning && lastScanCompletedAt == null
    val previousJob = scanningJob
    val generation = scanGeneration.incrementAndGet()
    scanningJob = scope.launch {
      if (deferFirstScan) {
        delay(FIRST_SCAN_DELAY_MS)
        if (scanGeneration.get() != generation) {
          return@launch
        }
      }
      // the replaced scan resets the shared state in its finally block, so it
      // has to be fully stopped before this one claims the state
      previousJob?.cancelAndJoin()
      if (scanGeneration.get() != generation) {
        return@launch
      }
      scannerActive.value = true
      scanProgressReporter.beginScan()

      try {
        webDavLibrary.withStableLibrary {
          coroutineScope {
            // load the books and their chapters into the caches while we are in the
            // background. Playback reads them on the main thread, where a cold
            // cache of a big library would block for a noticeable time.
            measureTime {
              try {
                val books = bookRepo.localBooks()
                Logger.i("warmed up the book cache with ${books.size} books")
              } catch (e: CancellationException) {
                throw e
              } catch (e: Exception) {
                Logger.w(e, "Could not warm up the book cache")
              }
            }.also {
              Logger.i("warming up the book cache took $it")
            }
            // covers must not wait for the import: the shelf should show the real
            // folder picture while chapters are still being parsed. The order is
            // deterministic: 1. books already in the library get their covers
            // BEFORE any audio work starts. 2. the import runs, and while it
            // parses, a cover pass repeats every few seconds - the import stores
            // a book's row as soon as its first chapter batch lands, so a newly
            // imported book is covered within moments of appearing, never last.
            // 3. one final pass after the import catches the last finishers; an
            // already applied picture is skipped by its marker.
            coverScanner.scan(bookRepo.localBooks())
            measureTime {
              audiobookFolders.migrateLegacyFolders()
              val localSnapshot = audiobookFolders.snapshot().first()
              val localFolders = localSnapshot.folders.mapValues { (_, documentFilesWithUri) ->
                documentFilesWithUri.map { it.documentFile }
              }
              val scanFolders = resolveScanFolders(localFolders, remoteBookSources)
              val hasRegisteredFolders = localSnapshot.registeredUris.values.any { it.isNotEmpty() }
              // the user's import parallelism decides how many permits one chapter
              // analysis takes out of the shared analysis semaphore; reading it per
              // scan keeps a changed setting effective from the next import on
              val analysisPermits =
                analysisPermitsFor(analysisParallelismStore.data.first())
              val importJob = launch {
                scanner.scan(
                  folders = scanFolders.folders,
                  hasRegisteredFolders = hasRegisteredFolders,
                  deactivateMissingBooks = localSnapshot.isComplete && scanFolders.deactivateMissingBooks,
                  analysisSemaphore = analysisSemaphore,
                  analysisPermits = analysisPermits,
                )
              }
              while (importJob.isActive) {
                coverScanner.scan(bookRepo.localBooks())
                delay(COVER_LOOKUP_POLL_MILLIS)
              }
              importJob.join()
            }.also {
              Logger.i("scan took $it")
            }
            // determinate chapter progress is done; the cover lookup has no
            // progress so the cards show their normal look while it runs
            scanProgressReporter.finish()
            coverScanner.scan(bookRepo.localBooks())
          }
        }
        if (scanGeneration.get() == generation) {
          lastScanCompletedAt = SystemClock.elapsedRealtime()
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Logger.w(e, "Could not complete the library scan")
      } finally {
        if (scanGeneration.get() == generation) {
          scanProgressReporter.finish()
          scannerActive.value = false
        }
      }
    }
  }

  private fun skippedRecently(): Boolean {
    val lastScanCompletedAt = lastScanCompletedAt ?: return false
    return SystemClock.elapsedRealtime() - lastScanCompletedAt < MIN_SCAN_INTERVAL_MS
  }
}

internal data class ScanFolders(
  val folders: Map<FolderType, List<CachedDocumentFile>>,
  val deactivateMissingBooks: Boolean,
)

internal suspend fun resolveScanFolders(
  localFolders: Map<FolderType, List<CachedDocumentFile>>,
  remoteBookSources: RemoteBookSources,
): ScanFolders {
  val remoteBooks = try {
    remoteBookSources.books().first().map { it.documentFile }
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    Logger.w(e, "Could not load the remote book sources; preserving existing books")
    // Keep scanning local files, but an incomplete snapshot cannot prove deletion.
    return ScanFolders(localFolders, deactivateMissingBooks = false)
  }
  val folders = if (remoteBooks.isEmpty()) {
    localFolders
  } else {
    localFolders + (
      FolderType.SingleFolder to
        (localFolders[FolderType.SingleFolder].orEmpty() + remoteBooks)
      )
  }
  return ScanFolders(folders, deactivateMissingBooks = true)
}

private const val MIN_SCAN_INTERVAL_MS = 10 * 60 * 1000L

/** Lets the first frame settle before the first library refresh of a process. */
private const val FIRST_SCAN_DELAY_MS = 2_000L

// how often a cover lookup runs while an import is still parsing chapters
private const val COVER_LOOKUP_POLL_MILLIS = 3000L
