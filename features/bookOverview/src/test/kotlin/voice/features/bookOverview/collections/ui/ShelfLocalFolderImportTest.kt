package voice.features.bookOverview.collections.ui

import android.net.Uri
import androidx.compose.runtime.mutableStateOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import voice.features.bookOverview.collections.model.AlreadyRegisteredException
import voice.features.bookOverview.collections.model.EmptyLocalFolderException
import voice.features.bookOverview.collections.model.LocalFolderImport
import voice.features.bookOverview.collections.model.ShelfCollection
import voice.features.bookOverview.collections.model.ShelfCollectionsState
import voice.features.bookOverview.collections.model.ShelfCollectionsStore
import voice.features.bookOverview.collections.model.ShelfLocalFolderImporter
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ShelfLocalFolderImportTest {
  // The importer is mocked, so the picked tree is only ever passed through.
  private val tree = mockk<Uri>()

  private fun store(initial: ShelfCollectionsState = ShelfCollectionsState()) = mockk<ShelfCollectionsStore> {
    every { state } returns MutableStateFlow(initial)
  }

  @Test
  fun `a folder of several books reports the folder and the book count`() = runTest {
    val importer = mockk<ShelfLocalFolderImporter> {
      coEvery { import(tree, "History") } returns LocalFolderImport("History", bookCount = 3)
    }
    val ui = ShelfCollectionsUi(store(), mutableStateOf(null), backgroundScope, localFolderImporter = importer)
    runCurrent()
    ui.create()

    ui.importLocalFolder(tree, "  History  ")
    runCurrent()

    coVerify(exactly = 1) { val _ = importer.import(tree, "History") }
    assertNull(ui.dialog)
    assertEquals(ShelfCollectionMessage.Imported("History", 3), ui.message)
    assertFalse(ui.busy)
    assertFalse(ui.importing)
  }

  @Test
  fun `a single book that went to the main shelf names no folder`() = runTest {
    val importer = mockk<ShelfLocalFolderImporter> {
      coEvery { import(tree, "") } returns LocalFolderImport(folderName = null, bookCount = 1)
    }
    val ui = ShelfCollectionsUi(store(), mutableStateOf(null), backgroundScope, localFolderImporter = importer)
    runCurrent()
    ui.create()

    ui.importLocalFolder(tree, "   ")
    runCurrent()

    coVerify(exactly = 1) { val _ = importer.import(tree, "") }
    assertEquals(ShelfCollectionMessage.Imported(folderName = null, bookCount = 1), ui.message)
  }

  @Test
  fun `the entry is not offered when no importer is wired`() = runTest {
    val ui = ShelfCollectionsUi(store(), mutableStateOf(null), backgroundScope)
    runCurrent()

    assertFalse(ui.canImportLocalFolder)
    ui.importLocalFolder(tree, "History")
    runCurrent()

    assertFalse(ui.busy)
    assertNull(ui.message)
  }

  @Test
  fun `a second pick while importing does not start a second registration`() = runTest {
    val gate = CompletableDeferred<Unit>()
    val importer = mockk<ShelfLocalFolderImporter> {
      coEvery { import(any(), any()) } coAnswers {
        gate.await()
        LocalFolderImport("History", bookCount = 2)
      }
    }
    val ui = ShelfCollectionsUi(store(), mutableStateOf(null), backgroundScope, localFolderImporter = importer)
    runCurrent()
    ui.create()

    ui.importLocalFolder(tree, "History")
    runCurrent()
    assertTrue(ui.busy)
    assertTrue(ui.importing)
    ui.importLocalFolder(tree, "Other")
    ui.dismiss()
    assertIs<FolderDialog.Editor>(ui.dialog)

    gate.complete(Unit)
    runCurrent()

    coVerify(exactly = 1) { val _ = importer.import(any(), any()) }
    assertNull(ui.dialog)
    assertFalse(ui.importing)
  }

  @Test
  fun `a failed import keeps the create dialog open and reports the failure`() = runTest {
    val importer = mockk<ShelfLocalFolderImporter> {
      coEvery { import(any(), any()) } throws IOException("Could not register the folder")
    }
    val ui = ShelfCollectionsUi(store(), mutableStateOf(null), backgroundScope, localFolderImporter = importer)
    runCurrent()
    ui.create()

    ui.importLocalFolder(tree, "History")
    runCurrent()

    assertIs<FolderDialog.Editor>(ui.dialog)
    assertEquals(ShelfCollectionFailure.Storage, ui.failure)
    assertFalse(ui.busy)
    assertFalse(ui.importing)
    assertNull(ui.message)
  }

  @Test
  fun `importing is refused while the folders are still loading`() = runTest {
    val importer = mockk<ShelfLocalFolderImporter>(relaxed = true)
    val ui = ShelfCollectionsUi(store(), mutableStateOf(null), backgroundScope, localFolderImporter = importer)

    assertTrue(ui.loading)
    ui.importLocalFolder(tree, "History")
    runCurrent()

    coVerify(exactly = 0) { val _ = importer.import(any(), any()) }
    assertFalse(ui.busy)
  }

  @Test
  fun `a folder without audio is refused instead of creating an empty shelf entry`() = runTest {
    val importer = mockk<ShelfLocalFolderImporter> {
      coEvery { import(any(), any()) } throws EmptyLocalFolderException()
    }
    val ui = ShelfCollectionsUi(store(), mutableStateOf(null), backgroundScope, localFolderImporter = importer)
    runCurrent()
    ui.create()

    ui.importLocalFolder(tree, "History")
    runCurrent()

    assertEquals(ShelfCollectionFailure.Empty, ui.failure)
    assertIs<FolderDialog.Editor>(ui.dialog)
    assertFalse(ui.busy)
    assertNull(ui.message)
  }

  @Test
  fun `a folder whose books are already registered is refused instead of duplicating them`() = runTest {
    val importer = mockk<ShelfLocalFolderImporter> {
      coEvery { import(any(), any()) } throws AlreadyRegisteredException()
    }
    val ui = ShelfCollectionsUi(store(), mutableStateOf(null), backgroundScope, localFolderImporter = importer)
    runCurrent()
    ui.create()

    ui.importLocalFolder(tree, "History")
    runCurrent()

    assertEquals(ShelfCollectionFailure.AlreadyRegistered, ui.failure)
    assertIs<FolderDialog.Editor>(ui.dialog)
    assertFalse(ui.busy)
    assertNull(ui.message)
  }

  @Test
  fun `the typed name is passed through untrimmed for the importer to validate`() = runTest {
    val existing = ShelfCollection("folder", "History")
    val importer = mockk<ShelfLocalFolderImporter> {
      coEvery { import(tree, "history") } returns LocalFolderImport("History", bookCount = 1)
    }
    val ui = ShelfCollectionsUi(
      store(ShelfCollectionsState(listOf(existing))),
      mutableStateOf(null),
      backgroundScope,
      localFolderImporter = importer,
    )
    runCurrent()
    ui.create()

    ui.importLocalFolder(tree, "history")
    runCurrent()

    coVerify(exactly = 1) { val _ = importer.import(tree, "history") }
    assertEquals(ShelfCollectionMessage.Imported("History", 1), ui.message)
  }
}
