package voice.core.scanner

import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import voice.core.common.PlaybackIoGate
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.folders.FolderType
import voice.core.data.isAudioFile
import voice.core.data.repo.BookContentRepo
import voice.core.documentfile.CachedDocumentFile
import voice.core.documentfile.walk
import voice.core.logging.api.Logger

@Inject
internal class MediaScanner(
  private val contentRepo: BookContentRepo,
  private val chapterParser: ChapterParser,
  private val bookParser: BookParser,
  private val deviceHasPermissionBug: DeviceHasStoragePermissionBug,
  private val scanProgressReporter: ScanProgressReporter,
  private val playbackIoGate: PlaybackIoGate,
) {

  private val bookSemaphore = Semaphore(BOOK_SCAN_CONCURRENCY)

  suspend fun scan(
    folders: Map<FolderType, List<CachedDocumentFile>>,
    hasRegisteredFolders: Boolean = true,
    analysisSemaphore: Semaphore = Semaphore(1),
    analysisPermits: Int = 1,
    deactivateMissingBooks: Boolean = true,
  ) {
    // bookshelf model: every registered folder or file is exactly one book,
    // regardless of the (legacy) folder type
    val files = folders.values.flatten()

    if (files.isEmpty() && hasRegisteredFolders) {
      // folders are registered but none of them resolved, e.g. the persisted
      // uri permissions were lost on an update. Deactivating everything now
      // would empty the whole shelf even though every book is still there, so
      // the scan is skipped until the folders are accessible again.
      Logger.w("Skipping the scan because no registered folder is accessible")
      return
    }

    // A failed source listing is incomplete, not evidence that its books were removed.
    if (deactivateMissingBooks) contentRepo.setAllInactiveExcept(files.map { BookId(it.uri) })

    val probeFile = files.findProbeFile()
    if (probeFile != null) {
      if (deviceHasPermissionBug.checkForBugAndSet(probeFile)) {
        Logger.w("Device has permission bug, aborting scan! Probed $probeFile")
        return
      }
    }

    // report every book before anything is analyzed so its card shows up on
    // the shelf right away instead of only after the first chapters were
    // parsed. The chapter total is still unknown here, which the cards show
    // as an indeterminate progress line.
    files.forEach { bookFile ->
      scanProgressReporter.beginBook(bookId = BookId(bookFile.uri), chaptersTotal = 0)
    }

    coroutineScope {
      files
        .map { bookFile ->
          async(Dispatchers.IO) {
            bookSemaphore.withPermit {
              scanBook(bookFile, analysisSemaphore, analysisPermits)
            }
          }
        }
        .joinAll()
    }
  }

  private suspend fun scanBook(
    bookFile: CachedDocumentFile,
    analysisSemaphore: Semaphore,
    analysisPermits: Int,
  ) {
    val bookId = BookId(bookFile.uri)
    var error: BookScanError? = null
    try {
      // enumerate this book's chapters first (directory listing only,
      // no media parsing) so the import progress has an exact total
      // and the bar never moves backwards. A book starts analyzing as
      // soon as its own listing is known; one book's directory walk
      // no longer delays the import of the others. The walk goes
      // through the documents provider as well, so it waits for
      // playback before it takes an io slot.
      val enumeratedFiles = mutableListOf<CachedDocumentFile>()
      val audioFiles = playbackIoGate.withScannerIoSlot(analysisSemaphore) {
        bookFile.walkInDisplayOrder()
          .onEach { enumeratedFiles += it }
          .transform { if (it.isAudioFile()) emit(it) }
          .toList()
      }
      val readError = enumeratedFiles.firstNotNullOfOrNull { it.error }
      if (readError != null) {
        // an unreadable folder is not an empty one. Its stored
        // chapters are kept, so the book stays on the shelf (with an
        // error on its card) instead of silently disappearing
        Logger.w(readError, "Could not read the folder of $bookId")
        error = BookScanError(bookId = bookId, kind = BookScanError.Kind.Unreachable)
      }
      scanProgressReporter.beginBook(
        bookId = bookId,
        chaptersTotal = audioFiles.size,
      )
      if (audioFiles.isNotEmpty()) {
        if (enumeratedFiles.all { it.error == null }) {
          val _ = contentRepo.claimLegacyState(bookId, audioFiles.map { ChapterId(it.uri) })
        }
        val result = scan(BookEntry(bookFile, audioFiles, listingComplete = readError == null), analysisSemaphore, analysisPermits)
        if (result.failedChapters > 0 && error == null) {
          error = BookScanError(
            bookId = bookId,
            kind = BookScanError.Kind.AnalysisFailed,
            failedChapters = result.failedChapters,
          )
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Logger.w(e, "Error while scanning $bookFile")
      error = BookScanError(bookId = bookId, kind = BookScanError.Kind.Unreachable)
    } finally {
      scanProgressReporter.finishBook(bookId)
      val scanError = error
      if (scanError == null) {
        scanProgressReporter.clearError(bookId)
      } else {
        // reported through the shelf, which shows the error on the
        // card of the book with a retry: a failed import must not stay
        // invisible
        scanProgressReporter.reportError(scanError)
      }
    }
  }

  private suspend fun List<CachedDocumentFile>.findProbeFile(): CachedDocumentFile? {
    for (root in this) {
      if (root.uri.scheme in setOf("http", "https", "cloud")) continue
      val probe = try {
        root.walk().firstOrNull { child ->
          child.uri.authority == "com.android.externalstorage.documents" && child.isAudioFile()
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Logger.w(e, "Could not enumerate a storage permission probe in $root")
        null
      }
      if (probe != null) return probe
    }
    return null
  }

  private suspend fun scan(
    entry: BookEntry,
    analysisSemaphore: Semaphore,
    analysisPermits: Int,
  ): ChapterParseResult {
    val file = entry.bookFile
    val parseResult = chapterParser.parse(
      file,
      entry.audioFiles,
      analysisSemaphore,
      analysisPermits,
      preserveFileOrder = true,
    ) { progress ->
      // store every batch so the book shows up in the library and can already
      // be played while its remaining chapters are still being analyzed
      storeChapters(file, progress.chapters, progress.firstChapterMetadata, isComplete = false)
    }
    storeChapters(
      file,
      parseResult.chapters,
      parseResult.firstChapterMetadata,
      isComplete = entry.listingComplete,
      failedChapters = parseResult.failedChapters,
    )
    return parseResult
  }

  private suspend fun storeChapters(
    file: CachedDocumentFile,
    chapters: List<Chapter>,
    firstChapterMetadata: Metadata?,
    isComplete: Boolean,
    failedChapters: Int = 0,
  ) {
    if (chapters.isEmpty()) return

    val _ = bookParser.parseAndStore(chapters, file, firstChapterMetadata)
    val chapterIds = chapters.map { it.id }
    val _ = contentRepo.update(BookId(file.uri)) { content ->
      val storedChapterIds = if (!isComplete || failedChapters > 0) {
        (content.chapters + chapterIds).distinct()
      } else {
        chapterIds
      }
      val currentChapterGone = content.currentChapter !in storedChapterIds
      val previousIndex = content.chapters.indexOf(content.currentChapter)
      val fallbackIndex = previousIndex.coerceIn(0, storedChapterIds.lastIndex)
      val currentChapter = if (currentChapterGone) storedChapterIds[fallbackIndex] else content.currentChapter
      val updated = content.copy(
        chapters = storedChapterIds,
        currentChapter = currentChapter,
        isActive = true,
      )
      if (storedChapterIds == chapterIds) validateIntegrity(updated, chapters)
      updated
    }
  }

  private data class BookEntry(
    val bookFile: CachedDocumentFile,
    val audioFiles: List<CachedDocumentFile>,
    val listingComplete: Boolean,
  )
}

internal const val MAX_IMPORT_PARALLELISM = 3

// how many books the import processes at the same time: bounds the heap
// retained by listings and in-progress chapter lists during mass imports
private const val BOOK_SCAN_CONCURRENCY = 4
