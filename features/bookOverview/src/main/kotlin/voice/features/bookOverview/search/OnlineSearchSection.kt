package voice.features.bookOverview.search

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import voice.core.common.rootGraphAs
import voice.core.data.BookId
import voice.core.online.OnlineBook
import voice.core.online.OnlineBookRef
import voice.core.online.OnlineChapter
import voice.core.online.OnlinePlaybackCatalog
import voice.core.online.OnlineSearchResult
import voice.core.online.OnlineSourceInfo
import voice.core.online.OnlineSourceService
import voice.core.online.OnlineSourceServiceProvider
import voice.core.online.OnlineUri
import voice.core.strings.R as StringsR

private const val SEARCH_DEBOUNCE_MILLIS = 500L

internal data class OnlineSearchState(
  val service: OnlineSourceService?,
  val catalog: OnlinePlaybackCatalog?,
  val configuredLoaded: Boolean,
  val configured: Boolean,
  val sourcesLoaded: Boolean,
  val sourcesFailed: Boolean,
  val sources: List<OnlineSourceInfo>,
  val retrySources: () -> Unit = {},
)

@Composable
internal fun rememberOnlineSearchState(): OnlineSearchState {
  val graph = remember { runCatching { rootGraphAs<OnlineSourceServiceProvider>() }.getOrNull() }
  val service = graph?.onlineSourceService
  val catalog = graph?.onlinePlaybackCatalog
  var configuredLoaded by remember(service) { mutableStateOf(service == null) }
  var configured by remember(service) { mutableStateOf(false) }
  var sourcesLoaded by remember(service) { mutableStateOf(service == null) }
  var sourcesFailed by remember(service) { mutableStateOf(false) }
  var sources by remember(service) { mutableStateOf<List<OnlineSourceInfo>>(emptyList()) }
  var retryNonce by remember(service) { mutableIntStateOf(0) }

  LaunchedEffect(service, retryNonce) {
    if (service == null) {
      configuredLoaded = true
      configured = false
      sourcesLoaded = true
      sourcesFailed = false
      sources = emptyList()
      return@LaunchedEffect
    }
    configuredLoaded = false
    configured = runCatching { service.isConfigured() }.getOrDefault(false)
    configuredLoaded = true
    if (!configured) {
      sourcesLoaded = true
      sourcesFailed = false
      sources = emptyList()
      return@LaunchedEffect
    }
    sourcesLoaded = false
    sourcesFailed = false
    val loaded = runCatching { service.sources() }
    sources = loaded.getOrDefault(emptyList())
    sourcesFailed = loaded.isFailure
    sourcesLoaded = true
  }

  return OnlineSearchState(
    service = service,
    catalog = catalog,
    configuredLoaded = configuredLoaded,
    configured = configured,
    sourcesLoaded = sourcesLoaded,
    sourcesFailed = sourcesFailed,
    sources = sources,
    retrySources = { retryNonce++ },
  )
}

/**
 * Online search results panel for a selected remote [selectedSource]:
 * debounces [query], displays loading/error/empty states, and opens
 * [OnlineChaptersDialog] on click.
 */
@Composable
internal fun OnlineSearchResults(
  query: String,
  selectedSource: String,
  state: OnlineSearchState,
  modifier: Modifier = Modifier,
  onBookClick: (BookId) -> Unit = {},
) {
  val service = state.service ?: return
  val catalog = state.catalog ?: return
  if (!state.configured || query.isBlank()) return

  var loading by remember { mutableStateOf(false) }
  var failed by remember { mutableStateOf(false) }
  var offline by remember { mutableStateOf(false) }
  val context = LocalContext.current
  var results by remember { mutableStateOf(emptyList<OnlineSearchResult>()) }
  var chaptersFor by remember { mutableStateOf<OnlineSearchResult?>(null) }

  LaunchedEffect(query, selectedSource) {
    if (query.isBlank() || selectedSource.isBlank()) {
      results = emptyList()
      return@LaunchedEffect
    }
    loading = true
    failed = false
    offline = false
    delay(SEARCH_DEBOUNCE_MILLIS)
    results = try {
      service.search(selectedSource, query).distinctBy { it.source to it.bookId }
    } catch (e: CancellationException) {
      // another query or source replaced this one: a cancelled search is not a
      // failed search, and its error must not flash up under the new one
      throw e
    } catch (e: Exception) {
      failed = true
      offline = !hasNetwork(context)
      emptyList()
    }
    loading = false
  }

  Box(modifier = modifier.fillMaxWidth()) {
    when {
      loading || !state.sourcesLoaded -> {
        // shows the spinner while the source chips load, so an empty result
        // text does not flash before the first search can start
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
          horizontalArrangement = Arrangement.Center,
        ) {
          CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
        }
      }
      failed || state.sourcesFailed -> {
        Text(
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
          text = stringResource(
            if (offline) {
              StringsR.string.search_online_offline
            } else {
              StringsR.string.search_online_error
            },
          ),
        )
      }
      else -> {
        LazyColumn {
          items(results, key = { OnlineUri.buildBookUri(it.source, it.bookId) }) { result ->
            OnlineResultRow(
              result = result,
              onClick = { chaptersFor = result },
            )
          }
          if (results.isEmpty()) {
            item {
              Text(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                text = stringResource(StringsR.string.search_online_no_results),
              )
            }
          }
          item {
            Spacer(modifier = Modifier.size(24.dp))
          }
        }
      }
    }
  }

  chaptersFor?.let { book ->
    OnlineChaptersDialog(
      service = service,
      catalog = catalog,
      book = book,
      onDismiss = { chaptersFor = null },
      onBookClick = onBookClick,
    )
  }
}

@Composable
internal fun OnlineResultRow(
  result: OnlineSearchResult,
  onClick: () -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onClick)
      .padding(horizontal = 16.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    AsyncImage(
      model = result.cover,
      contentDescription = null,
      modifier = Modifier.size(width = 52.dp, height = 70.dp),
    )
    Column(
      modifier = Modifier
        .weight(1f)
        .padding(start = 12.dp),
    ) {
      Text(text = result.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
      val subtitle = listOf(result.author, result.trackCount.toString())
        .filter { it.isNotBlank() }
        .joinToString(" · ")
      if (subtitle.isNotBlank()) {
        Text(
          text = subtitle,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

private data class ChaptersUiState(
  val loading: Boolean = true,
  val failed: Boolean = false,
  val errorMessage: String? = null,
  val chapters: List<OnlineChapter> = emptyList(),
)

@Composable
internal fun OnlineChaptersDialog(
  service: OnlineSourceService,
  catalog: OnlinePlaybackCatalog,
  book: OnlineSearchResult,
  onDismiss: () -> Unit,
  onBookClick: (BookId) -> Unit,
) {
  var reloadKey by remember { mutableIntStateOf(0) }
  val scope = rememberCoroutineScope()
  val context = LocalContext.current
  val providedRemoval = LocalOnlineShelfRemoval.current
  val shelfRemoval = remember(service, providedRemoval) {
    (providedRemoval ?: runCatching { rootGraphAs<OnlineShelfRemovalProvider>().onlineShelfRemoval }.getOrNull())
      ?.takeIf { it.uses(service) }
  }
  // A system Toast gets the app icon stamped on Android 12+, so the hint is
  // shown as an in-dialog snackbar instead.
  val snackbarHostState = remember { SnackbarHostState() }
  // shelf membership is explicit: the dialog checks the stored books once and
  // the button toggles add/remove; tapping a chapter only starts playback
  val shelfKey = OnlineBookRef(book.source, book.bookId).key
  var shelfState by remember(book) { mutableStateOf<Boolean?>(null) }
  // measured stream durations land after playback or the probe-ahead: refresh
  // the displayed per-chapter durations when they do
  val durationsVersion by remember { catalog.durationsVersion }.collectAsState()
  LaunchedEffect(book, reloadKey) {
    shelfState = service.shelfBook(shelfKey) != null
  }
  fun playFromChapter(
    chapters: List<OnlineChapter>,
    chapter: OnlineChapter,
  ) {
    // playback without adding to the shelf: hand the fetched book to the
    // catalog so the player can assemble it from memory
    catalog.stashForPlayback(
      OnlineBook(
        source = book.source,
        bookId = book.bookId,
        title = book.title,
        author = book.author,
        cover = book.cover,
        chapters = chapters,
      ),
    )
    catalog.requestStartAt(book.source, book.bookId, chapter.id)
    onBookClick(BookId(OnlineUri.buildBookUri(book.source, book.bookId)))
  }
  // chapters only play from the shelf: tapping one without adding resolves
  // nothing and used to end in a connection error
  val joinShelfFirst = stringResource(StringsR.string.search_online_join_shelf_first)
  fun onChapterClick(
    chapters: List<OnlineChapter>,
    chapter: OnlineChapter,
  ) {
    if (shelfState == true) {
      playFromChapter(chapters, chapter)
    } else {
      scope.launch { snackbarHostState.showSnackbar(joinShelfFirst) }
    }
  }
  fun toggleShelf(chapters: List<OnlineChapter>) {
    scope.launch {
      val stored = OnlineBook(
        source = book.source,
        bookId = book.bookId,
        title = book.title,
        author = book.author,
        cover = book.cover,
        chapters = chapters,
      )
      if (shelfState == true) {
        if (shelfRemoval == null) {
          service.removeFromShelf(shelfKey)
        } else {
          shelfRemoval.remove(BookId(OnlineUri.buildBookUri(book.source, book.bookId)))
        }
        shelfState = false
      } else {
        service.addToShelf(stored)
        shelfState = true
      }
    }
  }
  var offline by remember(book) { mutableStateOf(false) }
  // Only a source that stores both orders offers the toggle; null keeps it
  // hidden, so the download server and extension sources look unchanged.
  var sortNewestFirst by remember(book) { mutableStateOf<Boolean?>(null) }
  LaunchedEffect(book, reloadKey) {
    sortNewestFirst = if (service.supportsChapterSort(book.source, book.bookId)) {
      service.chapterSortNewestFirst(book.source, book.bookId)
    } else {
      null
    }
  }
  val state by produceState(initialValue = ChaptersUiState(), book, reloadKey) {
    value = ChaptersUiState(loading = true)
    offline = false
    val result = runCatching { service.chapters(book.source, book.bookId) }
    value = result.fold(
      onSuccess = { ChaptersUiState(loading = false, chapters = it) },
      onFailure = {
        offline = !hasNetwork(context)
        ChaptersUiState(loading = false, failed = true, errorMessage = it.message)
      },
    )
  }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(book.title, maxLines = 3, overflow = TextOverflow.Ellipsis) },
    text = {
      Box(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
          if (book.intro.isNotBlank()) {
            Text(
              text = book.intro,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 3,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.padding(bottom = 8.dp),
            )
          }
          if (state.loading) {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 16.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
            ) {
              CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
              Text(
                modifier = Modifier.padding(top = 12.dp),
                text = if (book.trackCount > 0) {
                  stringResource(StringsR.string.search_online_chapters_loading_count, book.trackCount)
                } else {
                  stringResource(StringsR.string.search_online_chapters_loading)
                },
              )
              Text(
                modifier = Modifier.padding(top = 4.dp),
                text = stringResource(StringsR.string.search_online_chapters_loading_hint),
                style = MaterialTheme.typography.bodySmall,
              )
            }
          } else if (state.failed) {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 16.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
            ) {
              Text(
                stringResource(
                  if (offline) {
                    StringsR.string.search_online_offline
                  } else {
                    StringsR.string.search_online_error
                  },
                ),
              )
              state.errorMessage?.let { detail ->
                Text(
                  modifier = Modifier.padding(top = 6.dp),
                  text = detail,
                  style = MaterialTheme.typography.bodySmall,
                  maxLines = 4,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              TextButton(
                modifier = Modifier.padding(top = 8.dp),
                onClick = { reloadKey++ },
              ) {
                Text(stringResource(StringsR.string.search_online_retry))
              }
            }
          } else {
            if (state.chapters.isEmpty()) {
              Text(
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(vertical = 24.dp),
                text = stringResource(StringsR.string.search_online_chapters_empty),
                style = MaterialTheme.typography.bodySmall,
              )
            } else {
              var page by remember { mutableIntStateOf(0) }
              val pageCount = (state.chapters.size + CHAPTERS_PAGE_SIZE - 1) / CHAPTERS_PAGE_SIZE
              val safePage = page.coerceIn(0, pageCount - 1)
              val pageChapters = state.chapters.drop(safePage * CHAPTERS_PAGE_SIZE).take(CHAPTERS_PAGE_SIZE)
              Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                  modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                  Text(
                    text = stringResource(StringsR.string.search_online_chapters_count, state.chapters.size),
                    style = MaterialTheme.typography.bodyMedium,
                  )
                  val newestFirst = sortNewestFirst
                  if (newestFirst != null) {
                    FilterChip(
                      selected = true,
                      onClick = {
                        scope.launch {
                          val next = !newestFirst
                          val _ = service.setChapterSortNewestFirst(book.source, book.bookId, next)
                          sortNewestFirst = next
                          // The reordered list is fetched again: the source
                          // rewrote its stored order, so the old list is stale.
                          reloadKey++
                        }
                      },
                      label = {
                        Text(
                          stringResource(
                            if (newestFirst) {
                              StringsR.string.podcast_sort_newest
                            } else {
                              StringsR.string.podcast_sort_oldest
                            },
                          ),
                        )
                      },
                    )
                  }
                }
                if (shelfState == true) {
                  Text(
                    modifier = Modifier.padding(bottom = 8.dp),
                    text = stringResource(StringsR.string.search_online_added_to_shelf),
                    style = MaterialTheme.typography.bodySmall,
                  )
                }
                if (pageCount > 1) {
                  Row(
                    modifier = Modifier
                      .fillMaxWidth()
                      .horizontalScroll(rememberScrollState())
                      .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                  ) {
                    repeat(pageCount) { index ->
                      FilterChip(
                        selected = index == safePage,
                        onClick = { page = index },
                        label = { Text(pageLabel(index, state.chapters.size)) },
                      )
                    }
                  }
                }
                LazyColumn(
                  modifier = Modifier.size(width = 280.dp, height = 360.dp),
                  verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                  items(pageChapters) { chapter ->
                    val shownSeconds = remember(chapter.id, durationsVersion) {
                      catalog.measuredDurationMs(book.source, book.bookId, chapter.id)
                        ?.div(1_000L)?.toInt()
                        ?: chapter.durationSeconds
                    }
                    Row(
                      modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                          onChapterClick(state.chapters, chapter)
                        },
                      verticalAlignment = Alignment.CenterVertically,
                    ) {
                      Text(
                        text = chapter.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                      )
                      if (shownSeconds > 0) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = formatDuration(shownSeconds))
                      }
                    }
                  }
                }
              }
            }
          }
        }
        SnackbarHost(
          hostState = snackbarHostState,
          modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(top = 8.dp),
        )
      }
    },
    confirmButton = {
      Row {
        TextButton(
          // a book whose chapter list came back empty is not playable: adding
          // is blocked, but an already shelved book must stay removable
          enabled = !state.loading && !state.failed && (shelfState == true || state.chapters.isNotEmpty()),
          onClick = { toggleShelf(state.chapters) },
        ) {
          Text(
            stringResource(
              if (shelfState == true) {
                StringsR.string.online_shelf_remove
              } else {
                StringsR.string.online_shelf_add
              },
            ),
          )
        }
        TextButton(onClick = onDismiss) {
          Text(stringResource(StringsR.string.common_dialog_cancel))
        }
      }
    },
  )
}

private const val CHAPTERS_PAGE_SIZE = 50

private fun hasNetwork(context: Context): Boolean {
  val manager = context.getSystemService(ConnectivityManager::class.java) ?: return true
  val network = manager.activeNetwork ?: return false
  val capabilities = manager.getNetworkCapabilities(network) ?: return false
  // INTERNET describes an available network transport; VALIDATED would mark
  // a reachable local/private server as offline on some devices.
  return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}

private fun pageLabel(
  page: Int,
  total: Int,
): String {
  val start = page * CHAPTERS_PAGE_SIZE + 1
  val end = minOf((page + 1) * CHAPTERS_PAGE_SIZE, total)
  return "$start-$end"
}

private fun formatDuration(seconds: Int): String {
  val minutes = seconds / 60
  return if (minutes >= 60) {
    "${minutes / 60}h${minutes % 60}m"
  } else {
    "${minutes}m"
  }
}
