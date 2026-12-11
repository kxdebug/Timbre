package voice.features.widget

import android.app.Application
import androidx.datastore.core.DataStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import voice.core.data.Book
import voice.core.data.BookId
import voice.core.data.PlaybackPosition
import voice.core.data.repo.BookRepository
import voice.core.data.store.CurrentBookStore
import voice.core.initializer.AppInitializer
import voice.core.playback.playstate.PlayStateManager

@ContributesIntoSet(AppScope::class)
class TriggerWidgetOnChange(
  @CurrentBookStore
  private val currentBookStore: DataStore<BookId?>,
  private val repo: BookRepository,
  private val playStateManager: PlayStateManager,
  private val widgetUpdater: WidgetUpdater,
  private val scope: CoroutineScope,
) : AppInitializer {

  override fun onAppStart(application: Application) {
    anythingChanged()
      .onEach {
        widgetUpdater.update()
      }
      .launchIn(scope)
  }

  private fun anythingChanged(): Flow<Any?> {
    return merge(
      currentBookChanged(),
      bookIdChanged(),
      pausedPositionChanged(),
      // Every play/pause transition must trigger one refresh, otherwise the
      // button would keep the icon of the previous state after pausing.
      playStateChanged(),
      // The persisted position only moves at save points, so while playing the
      // widget is refreshed on a fixed cadence to keep the progress bar moving.
      playStateChanged().flatMapLatest { state ->
        if (state == PlayStateManager.PlayState.Playing) positionTicker() else emptyFlow()
      },
    )
  }

  private fun positionTicker(): Flow<Unit> = flow {
    while (true) {
      emit(Unit)
      delay(2_000)
    }
  }

  private fun bookIdChanged(): Flow<BookId?> {
    return currentBookStore.data.distinctUntilChanged()
  }

  private fun playStateChanged(): Flow<PlayStateManager.PlayState> {
    return playStateManager.playStateFlow
  }

  private fun pausedPositionChanged(): Flow<PlaybackPosition> {
    return playStateChanged().flatMapLatest { state ->
      if (state == PlayStateManager.PlayState.Paused) {
        currentBookStore.data.flatMapLatest { id ->
          if (id == null) emptyFlow() else repo.positionFlow(id)
        }.filterNotNull().distinctUntilChanged()
      } else {
        emptyFlow()
      }
    }
  }

  private fun currentBookChanged(): Flow<Book> {
    return currentBookStore.data.filterNotNull()
      .flatMapLatest { id ->
        repo.flow(id)
      }
      .filterNotNull()
      .distinctUntilChanged { previous, current ->
        previous.id == current.id &&
          previous.content.chapters == current.content.chapters &&
          previous.content.currentChapter == current.content.currentChapter
      }
  }
}
