package voice.features.bookOverview.collections.ui

import voice.features.bookOverview.collections.model.ShelfCollection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class ShelfFolderDialogStateTest {
  @Test
  fun `all folder operations round trip for configuration changes`() {
    val folder = ShelfCollection("f", "历史 · History", "cover.webp")
    val dialogs = listOf(
      null,
      FolderDialog.Editor(null),
      FolderDialog.Editor(folder),
      FolderDialog.Editor(folder.copy(coverFileName = null)),
      FolderDialog.AddBooks(folder),
      FolderDialog.DeleteMany(),
      FolderDialog.DeleteMany(setOf(folder.id, "other"), confirming = true),
      FolderDialog.ExportBooks(folder),
      FolderDialog.Reorder,
      FolderDialog.PickFolders(FolderPickPurpose.ImportTarget),
      FolderDialog.PickFolders(FolderPickPurpose.MoveTarget, setOf(folder.id)),
      FolderDialog.PickFolders(FolderPickPurpose.MergeSources, setOf(folder.id, "other")),
      FolderDialog.ConfirmMerge(setOf(folder.id, "other"), "other"),
      FolderDialog.Error,
    )
    for (dialog in dialogs) {
      assertEquals(dialog, restoreFolderDialog(dialog.savedState()))
    }
  }

  @Test
  fun `missing dialog data and empty selections safely return to the shelf`() {
    for (state in listOf(emptyList(), listOf("unknown"), listOf("add"))) {
      assertNull(restoreFolderDialog(state))
    }
    // A confirming batch delete without a selection cannot stay in the confirm step.
    val restored = assertIs<FolderDialog.DeleteMany>(restoreFolderDialog(listOf("delete_many", "true")))
    assertEquals(false, restored.confirming)
    assertEquals(emptySet(), restored.selectedIds)
  }

  @Test
  fun `organizing steps without a known purpose or a dissolving folder are dropped`() {
    assertNull(restoreFolderDialog(listOf("pick", "Nope")))
    assertNull(restoreFolderDialog(listOf("pick")))
    // a merge that only holds the folder it keeps has nothing to dissolve
    assertNull(restoreFolderDialog(listOf("merge_confirm", "target", "target")))
    assertNull(restoreFolderDialog(listOf("merge_confirm", "")))
    // three picked ids must never be read as a folder
    assertEquals(
      FolderDialog.PickFolders(FolderPickPurpose.MoveSource, setOf("a", "b", "c")),
      restoreFolderDialog(listOf("pick", "MoveSource", "a", "b", "c")),
    )
  }
}
