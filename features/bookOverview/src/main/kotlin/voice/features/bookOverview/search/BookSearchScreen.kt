package voice.features.bookOverview.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import voice.core.cloudDrive.CloudDriveIndexedFolder
import voice.core.data.BookId
import voice.core.ui.icons.VoiceIcons
import voice.features.bookOverview.collections.ui.cloudDriveShortName
import voice.features.bookOverview.overview.BookOverviewLayoutMode
import voice.features.bookOverview.views.GridBook
import voice.features.bookOverview.views.ListBookRow
import voice.features.bookOverview.views.gridColumnCount
import voice.core.strings.R as StringsR

@Composable
internal fun BookSearchContent(
  viewState: BookSearchViewState,
  contentPadding: PaddingValues,
  onQueryChange: (String) -> Unit,
  onFilterChange: (BookSearchFilter, Boolean) -> Unit,
  onBookClick: (BookId) -> Unit,
  onClearSearchHistory: () -> Unit,
  onCloudFolderClick: (CloudDriveIndexedFolder) -> Unit = {},
) {
  val onlineState = rememberOnlineSearchState()
  when (viewState) {
    is BookSearchViewState.EmptySearch -> {
      LazyColumn(contentPadding = contentPadding) {
        item {
          Spacer(modifier = Modifier.size(16.dp))
        }
        if (viewState.recentQueries.isNotEmpty()) {
          item {
            Row(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
              horizontalArrangement = Arrangement.End,
            ) {
              TextButton(onClick = onClearSearchHistory) {
                Text(stringResource(StringsR.string.library_search_clear_history))
              }
            }
          }
        }
        items(viewState.recentQueries) { query ->
          ListItem(
            modifier = Modifier.clickable { onQueryChange(query) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            leadingContent = {
              Icon(
                imageVector = VoiceIcons.History,
                contentDescription = stringResource(id = StringsR.string.cover_search_recent_content_description),
              )
            },
          ) {
            Text(query)
          }
        }
      }
    }
    is BookSearchViewState.SearchResults -> {
      val waitingForDefaultOnline = onlineState.service != null &&
        (!onlineState.configuredLoaded || (onlineState.configured && !onlineState.sourcesLoaded)) &&
        !viewState.filterChosenByUser

      // The effect is keyed on the state it corrects, so it has to read the
      // latest callback rather than the one captured when it was launched.
      val currentOnFilterChange by rememberUpdatedState(onFilterChange)
      LaunchedEffect(
        onlineState.configuredLoaded,
        onlineState.configured,
        onlineState.sourcesLoaded,
        onlineState.sources,
        viewState.filter,
        viewState.filterChosenByUser,
      ) {
        if (!onlineState.configuredLoaded || !onlineState.sourcesLoaded) return@LaunchedEffect
        val target = when {
          !onlineState.configured || onlineState.sources.isEmpty() -> BookSearchFilter.Local
          !viewState.filterChosenByUser -> BookSearchFilter.Online(onlineState.sources.first().name)
          viewState.filter is BookSearchFilter.Online &&
            onlineState.sources.none { it.name == viewState.filter.sourceName } ->
            BookSearchFilter.Online(onlineState.sources.first().name)
          else -> viewState.filter
        }
        if (target != viewState.filter) {
          currentOnFilterChange(target, false)
        }
      }

      Column(modifier = Modifier.padding(contentPadding)) {
        SearchFilterRow(
          selectedFilter = viewState.filter,
          waitingForDefaultOnline = waitingForDefaultOnline,
          onlineState = onlineState,
          onFilterClick = { filter -> onFilterChange(filter, true) },
        )
        when {
          waitingForDefaultOnline -> {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
              horizontalArrangement = Arrangement.Center,
            ) {
              CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            }
          }
          viewState.filter is BookSearchFilter.Online -> {
            OnlineSearchResults(
              query = viewState.query,
              selectedSource = viewState.filter.sourceName,
              state = onlineState,
              modifier = Modifier.weight(1f),
              onBookClick = onBookClick,
            )
          }
          else -> {
            LocalSearchResults(
              viewState = viewState,
              onBookClick = onBookClick,
              onCloudFolderClick = onCloudFolderClick,
              modifier = Modifier.weight(1f),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun SearchFilterRow(
  selectedFilter: BookSearchFilter,
  waitingForDefaultOnline: Boolean,
  onlineState: OnlineSearchState,
  onFilterClick: (BookSearchFilter) -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .horizontalScroll(rememberScrollState())
      .padding(horizontal = 16.dp, vertical = 4.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    FilterChip(
      selected = !waitingForDefaultOnline && selectedFilter == BookSearchFilter.Local,
      onClick = { onFilterClick(BookSearchFilter.Local) },
      label = { Text(stringResource(StringsR.string.search_filter_local)) },
    )
    if (onlineState.configured && (onlineState.sources.isNotEmpty() || !onlineState.sourcesLoaded || onlineState.sourcesFailed)) {
      Text(
        text = stringResource(StringsR.string.search_online_section_title),
        modifier = Modifier.padding(start = 4.dp, end = 4.dp),
      )
      if (!onlineState.sourcesLoaded) {
        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
      } else if (onlineState.sourcesFailed && onlineState.sources.isEmpty()) {
        FilterChip(
          selected = false,
          onClick = onlineState.retrySources,
          label = { Text(stringResource(StringsR.string.search_online_retry)) },
        )
      }
      onlineState.sources.forEach { source ->
        val sourceFilter = BookSearchFilter.Online(source.name)
        FilterChip(
          selected = selectedFilter == sourceFilter,
          onClick = { onFilterClick(sourceFilter) },
          label = {
            Text(text = source.displayName.ifBlank { source.name })
          },
        )
      }
    }
  }
}

@Composable
private fun LocalSearchResults(
  viewState: BookSearchViewState.SearchResults,
  onBookClick: (BookId) -> Unit,
  onCloudFolderClick: (CloudDriveIndexedFolder) -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(modifier = modifier.fillMaxWidth()) {
    if (viewState.books.isEmpty() && viewState.cloudFolders.isEmpty()) {
      if (viewState.isLoadingLocal) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
          horizontalArrangement = Arrangement.Center,
        ) {
          CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
        }
      } else {
        Text(
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
          text = stringResource(StringsR.string.search_local_no_results),
        )
      }
      return@Column
    }
    when (viewState.layoutMode) {
      BookOverviewLayoutMode.List -> {
        LazyColumn(
          modifier = Modifier
            .fillMaxWidth()
            .weight(1f)
            .padding(horizontal = 8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
          content = {
            items(viewState.books, key = { it.id.value }) { book ->
              ListBookRow(
                book = book,
                onBookClick = onBookClick,
                onBookLongClick = onBookClick,
                // search results never carry an import error, so there is
                // nothing to retry here
                onRetryImport = {},
              )
            }
            items(viewState.cloudFolders, key = { "${it.accountId}/${it.entry.id}" }) { folder ->
              ListCloudFolderRow(
                folder = folder,
                onClick = { onCloudFolderClick(folder) },
              )
            }
          },
        )
      }
      BookOverviewLayoutMode.Grid -> {
        LazyVerticalGrid(
          modifier = Modifier
            .fillMaxWidth()
            .weight(1f),
          columns = GridCells.Fixed(gridColumnCount()),
          verticalArrangement = Arrangement.spacedBy(8.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
          content = {
            items(viewState.books, key = { it.id.value }) { book ->
              GridBook(
                book = book,
                onBookClick = onBookClick,
                onBookLongClick = onBookClick,
                // search results never carry an import error, so there is
                // nothing to retry here
                onRetryImport = {},
              )
            }
            items(viewState.cloudFolders, key = { "${it.accountId}/${it.entry.id}" }) { folder ->
              GridCloudFolderCard(
                folder = folder,
                onClick = { onCloudFolderClick(folder) },
              )
            }
          },
        )
      }
    }
  }
}

@Composable
private fun cloudFolderSubtitle(folder: CloudDriveIndexedFolder): String {
  val driveName = cloudDriveShortName(folder.providerId)
  val parentName = folder.parentName
  return if (parentName != null && parentName != folder.entry.name) {
    "$driveName · $parentName"
  } else {
    "$driveName · ${stringResource(StringsR.string.cloud_drive_shelf_title)}"
  }
}

@Composable
private fun ListCloudFolderRow(
  folder: CloudDriveIndexedFolder,
  onClick: () -> Unit,
) {
  Card(
    onClick = onClick,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(
      modifier = Modifier.padding(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(
        modifier = Modifier
          .size(64.dp)
          .clip(MaterialTheme.shapes.small)
          .background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = if (folder.parentName == null) VoiceIcons.CloudDrive else VoiceIcons.Folder,
          contentDescription = null,
          modifier = Modifier.size(28.dp),
          tint = MaterialTheme.colorScheme.onSecondaryContainer,
        )
      }
      Column(
        modifier = Modifier
          .padding(start = 12.dp, end = 4.dp)
          .weight(1f),
      ) {
        Text(
          text = cloudFolderSubtitle(folder),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = folder.entry.name,
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.onSurface,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

@Composable
private fun GridCloudFolderCard(
  folder: CloudDriveIndexedFolder,
  onClick: () -> Unit,
) {
  Card(
    onClick = onClick,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(12.dp),
    ) {
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .aspectRatio(4f / 3f)
          .clip(MaterialTheme.shapes.large)
          .background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = if (folder.parentName == null) VoiceIcons.CloudDrive else VoiceIcons.Folder,
          contentDescription = null,
          modifier = Modifier.size(36.dp),
          tint = MaterialTheme.colorScheme.onSecondaryContainer,
        )
      }
      Spacer(Modifier.height(6.dp))
      Text(
        text = folder.entry.name,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(Modifier.height(2.dp))
      Text(
        text = cloudFolderSubtitle(folder),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}
