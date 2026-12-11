package voice.features.bookOverview.collections.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import voice.core.data.BookId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShelfFolderDragStateTest {
  @Test
  fun `dropping on a folder moves once and clears drag state`() {
    val moves = mutableListOf<Pair<BookId, String?>>()
    val drag = ShelfFolderDragState(onMove = { book, folder -> moves += book to folder })
    val folder = ShelfFolderDragState.Target("history")
    val book = BookId("book")
    drag.updateBounds(folder, Rect(0f, 0f, 100f, 100f))
    drag.start(book, Offset(50f, 50f))
    assertTrue(drag.isDragging(book))
    assertTrue(drag.isHovered(folder))
    assertTrue(drag.drop())
    assertFalse(drag.drop())
    assertEquals<List<Pair<BookId, String?>>>(listOf(book to "history"), moves)
    assertFalse(drag.dragging)
    assertFalse(drag.isHovered(folder))
  }

  @Test
  fun `main shelf is a valid destination but dropping outside or on a removed target is not`() {
    val moves = mutableListOf<Pair<BookId, String?>>()
    val drag = ShelfFolderDragState(onMove = { book, folder -> moves += book to folder })
    val main = ShelfFolderDragState.Target(null)
    val book = BookId("book")
    drag.updateBounds(main, Rect(0f, 0f, 100f, 100f))
    drag.start(book, Offset(50f, 50f))
    assertTrue(drag.drop())
    assertEquals<List<Pair<BookId, String?>>>(listOf(book to null), moves)

    drag.start(book, Offset(200f, 200f))
    assertFalse(drag.drop())
    drag.start(book, Offset(50f, 50f))
    drag.unregister(main)
    assertFalse(drag.drop())
    assertEquals(1, moves.size)
  }

  @Test
  fun `cancel clears hover without moving and targets follow updated bounds`() {
    val moves = mutableListOf<Pair<BookId, String?>>()
    val drag = ShelfFolderDragState(onMove = { book, folder -> moves += book to folder })
    val target = ShelfFolderDragState.Target("folder")
    drag.updateBounds(target, Rect(0f, 0f, 100f, 100f))
    drag.start(BookId("book"), Offset(50f, 50f))
    drag.updateBounds(target, Rect(200f, 200f, 300f, 300f))
    assertFalse(drag.isHovered(target))
    drag.update(Offset(250f, 250f))
    assertTrue(drag.isHovered(target))
    drag.clear()
    assertFalse(drag.drop())
    assertTrue(moves.isEmpty())
  }

  @Test
  fun `a cloud tile refuses the drop out loud instead of moving the book`() {
    val moves = mutableListOf<Pair<BookId, String?>>()
    val refused = mutableListOf<BookId>()
    val drag = ShelfFolderDragState(
      onMove = { book, folder -> moves += book to folder },
      onUnsupportedDrop = { refused += it },
    )
    val cloud = ShelfFolderDragState.Target("cloud:account/folder", acceptsBooks = false)
    val book = BookId("book")
    drag.updateBounds(cloud, Rect(0f, 0f, 100f, 100f))
    drag.start(book, Offset(50f, 50f))

    assertTrue(drag.hoveredUnsupported)
    assertTrue(drag.drop())
    assertEquals(listOf(book), refused)
    assertTrue(moves.isEmpty())
    assertFalse(drag.dragging)
  }
}
