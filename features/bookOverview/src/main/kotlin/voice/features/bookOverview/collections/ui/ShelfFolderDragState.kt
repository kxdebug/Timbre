package voice.features.bookOverview.collections.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import voice.core.data.BookId

@Stable
internal class ShelfFolderDragState(
  private val onMove: (BookId, String?) -> Unit,
  private val onUnsupportedDrop: (BookId) -> Unit = {},
) {
  internal class Target(
    val folderId: String?,
    val acceptsBooks: Boolean = true,
  )

  private val bounds = LinkedHashMap<Target, Rect>()
  private var book: BookId? by mutableStateOf(null)
  private var hover: Target? by mutableStateOf(null)
  internal var position by mutableStateOf(Offset.Unspecified)
    private set
  val dragging: Boolean get() = book != null
  internal val draggingBook: BookId? get() = book
  internal val hovering: Boolean get() = hover != null
  internal val hoveredFolderId: String? get() = hover?.folderId

  /** A target that cannot take books is hovered so the drop can be refused out loud. */
  internal val hoveredUnsupported: Boolean get() = hover?.acceptsBooks == false

  internal fun isHovered(target: Target): Boolean = hover === target

  internal fun isDragging(bookId: BookId): Boolean = book == bookId

  internal fun updateBounds(
    target: Target,
    rect: Rect,
  ) {
    bounds[target] = rect
    updateHover()
  }

  internal fun unregister(target: Target) {
    bounds.remove(target)
    updateHover()
  }

  internal fun start(
    bookId: BookId,
    rootPosition: Offset,
  ) {
    book = bookId
    update(rootPosition)
  }

  internal fun update(rootPosition: Offset) {
    position = rootPosition
    updateHover()
  }

  /** Returns whether the book landed on a target, so the caller can confirm the drop. */
  internal fun drop(): Boolean {
    val bookId = book
    val destination = hover
    clear()
    if (bookId == null || destination == null) return false
    if (!destination.acceptsBooks) {
      // Refused, but answered: a drop on a cloud directory must not look like
      // the app ignored the gesture.
      onUnsupportedDrop(bookId)
      return true
    }
    onMove(bookId, destination.folderId)
    return true
  }

  internal fun clear() {
    book = null
    hover = null
    position = Offset.Unspecified
  }

  private fun updateHover() {
    hover = if (position == Offset.Unspecified) {
      null
    } else {
      bounds.entries.lastOrNull { (_, rect) -> rect.contains(position) }?.key
    }
  }
}

@Composable
internal fun Modifier.shelfBookDrag(
  bookId: BookId,
  drag: ShelfFolderDragState,
  onLongClick: () -> Unit,
): Modifier {
  val latestLongClick by rememberUpdatedState(onLongClick)
  val source = remember(bookId) { DragSource() }
  val haptics = LocalHapticFeedback.current
  return this
    .semantics {
      onLongClick {
        latestLongClick()
        true
      }
    }
    .onGloballyPositioned { source.coordinates = it }
    .pointerInput(bookId, drag) {
      awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val longPress = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        var moved = false
        try {
          while (true) {
            // Keep the card's normal click for short taps, but intercept the release of a recognized hold.
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == longPress.id } ?: break
            if (change.isConsumed) break
            val rootPoint = source.coordinates?.takeIf { it.isAttached }?.localToRoot(change.position) ?: break
            if (!moved && (change.position - longPress.position).getDistance() >= viewConfiguration.touchSlop) {
              moved = true
              drag.start(bookId, rootPoint)
            }
            if (moved) drag.update(rootPoint)
            change.consume()
            if (change.changedToUpIgnoreConsumed()) {
              if (moved) {
                // A drop that lands is confirmed by touch as well, so a move is
                // not only visible in the list that changes behind the finger.
                if (drag.drop()) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
              } else {
                latestLongClick()
              }
              break
            }
          }
        } finally {
          if (moved) drag.clear()
        }
      }
    }
}

private class DragSource(var coordinates: LayoutCoordinates? = null)

@Composable
internal fun rememberShelfDropTarget(
  drag: ShelfFolderDragState,
  folderId: String?,
  acceptsBooks: Boolean = true,
): ShelfFolderDragState.Target {
  val target = remember(drag, folderId, acceptsBooks) { ShelfFolderDragState.Target(folderId, acceptsBooks) }
  DisposableEffect(drag, target) {
    onDispose { drag.unregister(target) }
  }
  return target
}

internal fun Modifier.shelfDropTarget(
  drag: ShelfFolderDragState,
  target: ShelfFolderDragState.Target,
): Modifier = onGloballyPositioned { drag.updateBounds(target, it.boundsInRoot()) }
