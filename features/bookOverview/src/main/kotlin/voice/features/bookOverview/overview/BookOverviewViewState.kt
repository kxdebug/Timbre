package voice.features.bookOverview.overview

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import voice.core.cloudDrive.CloudDriveMapping
import voice.core.data.BookId
import voice.features.bookOverview.search.BookSearchViewState

@Immutable
data class BookOverviewViewState(
  val books: Map<BookOverviewCategory, Map<BookId, State<BookOverviewItemViewState>>>,
  val layoutMode: BookOverviewLayoutMode,
  val playButtonState: PlayButtonState?,
  val showSearchIcon: Boolean,
  val isLoading: Boolean,
  val searchActive: Boolean,
  val searchViewState: BookSearchViewState,
  val showStoragePermissionBugCard: Boolean,
  /** When false the shelf pager only holds the library page. */
  val discoverPageEnabled: Boolean = true,
  /** One-shot: show the swipe hint once, then never again. */
  val showDiscoverHint: Boolean = false,
  val showCollections: Boolean = true,
  val booksLoaded: Boolean = true,
  /** Books the scan found but has not stored yet: they are not in the library. */
  val pendingBookIds: Set<BookId> = emptySet(),
  val cloudMappings: List<CloudDriveMapping> = emptyList(),
  /** One-shot per app version: point at the play button's long press. */
  val showPlayButtonLongPressHint: Boolean = false,
) {

  companion object {
    val Loading = BookOverviewViewState(
      books = mapOf(),
      layoutMode = BookOverviewLayoutMode.List,
      playButtonState = null,
      showSearchIcon = false,
      isLoading = true,
      searchActive = false,
      searchViewState = BookSearchViewState.EmptySearch(
        recentQueries = emptyList(),
        query = "",
      ),
      showStoragePermissionBugCard = false,
      booksLoaded = false,
    )
  }

  enum class PlayButtonState {
    Playing,
    Paused,
  }
}
