package voice.features.bookOverview.deleteBook

import android.app.Application
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.documentfile.provider.DocumentFile
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import voice.core.common.DispatcherProvider
import voice.core.common.MainScope
import voice.core.data.BookId
import voice.core.data.folders.AudiobookFolders
import voice.core.data.folders.ShelfFolderImporter
import voice.core.data.normalizeRemoteUrl
import voice.core.data.repo.BookRepository
import voice.core.data.repo.RemoteLibraryMutationCoordinator
import voice.core.data.toUri
import voice.core.logging.api.Logger
import voice.core.online.OnlineChapterFileCache
import voice.core.online.OnlineSourceService
import voice.core.online.OnlineUri
import voice.core.playback.PlayerController
import voice.core.scanner.MediaScanTrigger
import voice.features.bookOverview.bottomSheet.BottomSheetItem
import voice.features.bookOverview.bottomSheet.BottomSheetItemViewModel
import voice.features.bookOverview.di.BookOverviewScope

@SingleIn(BookOverviewScope::class)
@ContributesIntoSet(BookOverviewScope::class)
class DeleteBookViewModel(
  private val application: Application,
  private val audiobookFolders: AudiobookFolders,
  private val shelfFolderImporter: ShelfFolderImporter,
  private val mediaScanTrigger: MediaScanTrigger,
  private val bookRepository: BookRepository,
  private val remoteLibraryMutationCoordinator: RemoteLibraryMutationCoordinator,
  private val onlineSourceService: OnlineSourceService,
  private val playerController: PlayerController,
  private val fileCache: OnlineChapterFileCache,
  private val dispatcherProvider: DispatcherProvider,
) : BottomSheetItemViewModel {

  private val scope = MainScope(dispatcherProvider)

  private val _state = mutableStateOf<DeleteBookViewState?>(null)
  internal val state: State<DeleteBookViewState?> get() = _state

  override suspend fun items(bookId: BookId): List<BottomSheetItem> {
    return listOf(BottomSheetItem.DeleteBook)
  }

  override suspend fun onItemClick(
    bookId: BookId,
    item: BottomSheetItem,
  ) {
    if (item != BottomSheetItem.DeleteBook) return

    // online books carry manually cached episodes; deleting the book drops
    // them, so the dialog says how much it is about to remove instead of
    // claiming the audio stays on the device
    val bookRef = OnlineUri.parseBookUri(bookId.value)
    val cached = bookRef?.let { ref ->
      withContext(dispatcherProvider.io) {
        fileCache.cachedFileCount(ref.source, ref.bookId) to fileCache.cachedBytes(ref.source, ref.bookId)
      }
    }
    _state.value = DeleteBookViewState(
      id = bookId,
      deleteCheckBoxChecked = false,
      // an online book has no local files to opt out of: its cached episodes
      // go with it, and the message below says so
      canDeleteFiles = bookRef == null && bookId.toUri().scheme?.lowercase() !in setOf("http", "https", "cloud"),
      fileToDelete = if (bookRef != null) {
        // the uri segments of an online book are its source id and book id:
        // printing them would look like a path the user could act on
        ""
      } else {
        bookId.toUri().pathSegments
          .let { segments ->
            val result = segments.lastOrNull()?.removePrefix("primary:")
            if (result.isNullOrEmpty()) {
              Logger.w("Could not determine path for $segments")
              segments.joinToString(separator = "\"")
            } else {
              result
            }
          }
      },
      isOnlineBook = bookRef != null,
      cachedChapters = cached?.first ?: 0,
      cachedBytes = cached?.second ?: 0L,
    )
  }

  internal fun onDismiss() {
    _state.value = null
  }

  internal fun onDeleteCheckBoxCheck(checked: Boolean) {
    _state.value = _state.value?.copy(deleteCheckBoxChecked = checked)
  }

  internal fun onConfirmDeletion() {
    val state = _state.value
    if (state != null) {
      scope.launch {
        val scheme = state.id.toUri().scheme?.lowercase()
        if (scheme == "http" || scheme == "https") {
          if (deleteWebDavBook(state.id)) {
            currentCoroutineContext().ensureActive()
            playerController.stopIfCurrent(state.id)
            mediaScanTrigger.scan(restartIfScanning = true)
          }
          return@launch
        }
        // The book leaves the shelf, so its shelf folder has to go with it: the
        // id stays the same when the book is added again, and a leftover
        // membership would drop it straight back into the folder it was in.
        try {
          shelfFolderImporter.forgetBooks(listOf(state.id))
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Logger.w(e, "Could not drop the shelf folder of ${state.id}")
        }
        // online books are not in room: going through the source service drops
        // the shelf record, its caches and its playback session in one place,
        // so a deleted book cannot keep playing from the old session
        if (OnlineUri.parseBookUri(state.id.value) != null) {
          val ref = requireNotNull(OnlineUri.parseBookUri(state.id.value))
          onlineSourceService.removeFromShelf(ref.key)
          playerController.stopIfCurrent(state.id)
          return@launch
        }
        // remote (webdav) books live on the server: there are no local files
        // to delete, and attempting it would only fail silently. Dropping the
        // shelf registration is enough; the book can be re-added any time from
        // the server browser, which also lifts the exclusion.
        if (state.deleteCheckBoxChecked && state.canDeleteFiles) {
          val deleted = withContext(dispatcherProvider.io) {
            DocumentFile.fromSingleUri(application, state.id.toUri())?.delete()
          }
          if (deleted != true) {
            Logger.w("Could not delete the files of ${state.id}")
          }
        }
        // The book always leaves the shelf. Keeping the files is the default,
        // so a book can be dropped from the library without touching the audio
        // on the device. The registration has to go in both cases, otherwise
        // the next scan would put the book back on the shelf.
        audiobookFolders.removeBookRegistration(state.id)
        bookRepository.updateBook(state.id) { it.copy(isActive = false) }
        playerController.stopIfCurrent(state.id)
        mediaScanTrigger.scan(restartIfScanning = true)
      }
    }
    _state.value = null
  }

  private suspend fun deleteWebDavBook(selectedId: BookId): Boolean {
    return try {
      remoteLibraryMutationCoordinator.withStableLibrary {
        val id = BookId(normalizeRemoteUrl(selectedId.value))
        val fresh = bookRepository.get(id)
        if (fresh == null || fresh.id != id || !fresh.content.isActive) {
          Logger.w("Ignoring a stale WebDAV deletion request for $selectedId")
          false
        } else {
          currentCoroutineContext().ensureActive()
          withContext(NonCancellable) {
            shelfFolderImporter.forgetBooks(listOf(id))
            audiobookFolders.removeBookRegistration(id)
            bookRepository.updateBook(id) { it.copy(isActive = false) }
          }
          true
        }
      }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (error: Exception) {
      Logger.w(error, "Could not delete the WebDAV book $selectedId")
      false
    }
  }
}

data class DeleteBookViewState(
  val id: BookId,
  val deleteCheckBoxChecked: Boolean,
  val canDeleteFiles: Boolean,
  val fileToDelete: String,
  /** True for a book of the online source: it has no local files, only cached episodes. */
  val isOnlineBook: Boolean = false,
  /** Manually cached episodes of an online book; deleted together with it. */
  val cachedChapters: Int = 0,
  val cachedBytes: Long = 0L,
)
