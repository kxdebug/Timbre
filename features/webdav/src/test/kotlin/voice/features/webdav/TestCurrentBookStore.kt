package voice.features.webdav

import androidx.datastore.core.DataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import voice.core.data.BookId

internal class TestCurrentBookStore(initial: BookId? = null) : DataStore<BookId?> {
  private val state = MutableStateFlow(initial)
  override val data: Flow<BookId?> get() = state

  override suspend fun updateData(transform: suspend (BookId?) -> BookId?): BookId? {
    return transform(state.value).also { state.value = it }
  }
}
