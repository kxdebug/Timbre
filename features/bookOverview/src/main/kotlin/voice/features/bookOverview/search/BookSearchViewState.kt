package voice.features.bookOverview.search

import androidx.compose.runtime.Immutable
import voice.core.cloudDrive.CloudDriveIndexedFolder
import voice.features.bookOverview.overview.BookOverviewItemViewState
import voice.features.bookOverview.overview.BookOverviewLayoutMode

@Immutable
sealed interface BookSearchFilter {
  data object Local : BookSearchFilter
  data class Online(val sourceName: String) : BookSearchFilter
}

@Immutable
sealed interface BookSearchViewState {
  val query: String

  data class SearchResults(
    val books: List<BookOverviewItemViewState>,
    val layoutMode: BookOverviewLayoutMode,
    override val query: String,
    val cloudFolders: List<CloudDriveIndexedFolder> = emptyList(),
    val isLoadingLocal: Boolean = false,
    val filter: BookSearchFilter = BookSearchFilter.Local,
    val filterChosenByUser: Boolean = false,
  ) : BookSearchViewState

  data class EmptySearch(
    val recentQueries: List<String>,
    override val query: String,
  ) : BookSearchViewState
}
