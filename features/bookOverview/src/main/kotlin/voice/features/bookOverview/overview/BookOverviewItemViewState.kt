package voice.features.bookOverview.overview

import androidx.compose.runtime.Immutable
import voice.core.data.Book
import voice.core.data.BookId
import voice.core.scanner.BookScanError
import voice.core.scanner.BookScanProgress

@Immutable
data class BookOverviewItemViewState(
  val name: String,
  val author: String?,
  val cover: String?,
  val progress: Float,
  val id: BookId,
  val remainingTime: String,
  val importProgress: BookScanProgress? = null,
  val importError: BookScanError? = null,
)

internal fun Book.toItemViewState(
  importProgress: BookScanProgress? = null,
  importError: BookScanError? = null,
  coverOverride: String? = null,
) = BookOverviewItemViewState(
  name = content.name,
  author = content.author,
  cover = coverOverride?.takeIf { it.isNotBlank() } ?: content.coverUrl,
  id = id,
  progress = progressFraction(),
  remainingTime = remainingTimeLabel(),
  importProgress = importProgress,
  importError = importError,
)
