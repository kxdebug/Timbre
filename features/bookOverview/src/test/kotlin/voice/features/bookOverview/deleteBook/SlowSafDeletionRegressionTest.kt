package voice.features.bookOverview.deleteBook

import android.Manifest
import android.app.Application
import android.content.ContentResolver
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import androidx.documentfile.provider.DocumentFile
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.LooperMode
import org.robolectric.annotation.RealObject
import org.robolectric.shadows.ShadowContentResolver
import voice.core.common.DispatcherProvider
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.folders.AudiobookFolders
import voice.core.data.folders.ShelfFolderImporter
import voice.core.data.repo.BookRepository
import voice.core.data.repo.RemoteLibraryMutationCoordinator
import voice.core.online.OnlineChapterFileCache
import voice.core.online.OnlineSourceService
import voice.core.online.OnlineUri
import voice.core.playback.PlayerController
import voice.core.scanner.MediaScanTrigger
import voice.features.bookOverview.book
import voice.features.bookOverview.bottomSheet.BottomSheetItem
import java.io.FileNotFoundException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(shadows = [SlowSafDeletionRegressionTest.LegacyDocumentsQueryShadow::class])
class SlowSafDeletionRegressionTest {
  @Test
  fun healthySafDeletionQueriesDeletesAndDeactivatesTheBook() = runTest {
    deletionScenario(slow = false)
  }

  @Test
  fun slowSafDeletionDoesNotRunOnTheInjectedMainThread() = runTest {
    deletionScenario(slow = false)
    deletionScenario(slow = true)
  }

  @Test
  fun onlineDeletionUsesSourceCleanupAndStopsPlayback() = runTest {
    val application = ApplicationProvider.getApplicationContext<Application>()
    val id = BookId(OnlineUri.buildBookUri("source", "book"))
    val membershipRemoved = AtomicBoolean()
    val importer = mockk<ShelfFolderImporter> {
      coEvery { forgetBooks(listOf(id)) } coAnswers { membershipRemoved.set(true) }
    }
    val service = mockk<OnlineSourceService>(relaxed = true)
    val player = mockk<PlayerController>(relaxed = true)
    val fileCache = mockk<OnlineChapterFileCache> {
      every { cachedFileCount(any(), any()) } returns 0
      every { cachedBytes(any(), any()) } returns 0L
    }
    val main = StandardTestDispatcher(testScheduler)
    val model = DeleteBookViewModel(
      application = application,
      audiobookFolders = mockk(relaxed = true),
      shelfFolderImporter = importer,
      mediaScanTrigger = mockk(relaxed = true),
      bookRepository = mockk(relaxed = true),
      remoteLibraryMutationCoordinator = object : RemoteLibraryMutationCoordinator {
        override suspend fun <T> withStableLibrary(block: suspend () -> T): T =
          error("An online deletion must not acquire the remote mutation coordinator")
      },
      onlineSourceService = service,
      playerController = player,
      fileCache = fileCache,
      dispatcherProvider = DispatcherProvider(main, Dispatchers.IO, main),
    )
    val modelScope = DeleteBookViewModel::class.java.getDeclaredField("scope").run {
      isAccessible = true
      get(model) as CoroutineScope
    }

    model.onItemClick(id, BottomSheetItem.DeleteBook)
    assertNotNull(model.state.value)
    model.onConfirmDeletion()
    val operation = checkNotNull(modelScope.coroutineContext[Job]).children.single()
    testScheduler.runCurrent()
    operation.join()

    assertTrue(membershipRemoved.get())
    coVerify(exactly = 1) { service.removeFromShelf("source::book") }
    coVerify(exactly = 1) { player.stopIfCurrent(id) }
  }

  private suspend fun TestScope.deletionScenario(slow: Boolean) {
    assertSame(Looper.getMainLooper(), Looper.myLooper(), "Fixture must invoke the real view model from Robolectric Main")
    val application = ApplicationProvider.getApplicationContext<Application>()
    val authority = "bookshelf.deletion.${UUID.randomUUID()}"
    val provider = DeletionDocumentsProvider()
    provider.attachInfo(
      application,
      ProviderInfo().apply {
        this.authority = authority
        exported = true
        grantUriPermissions = true
        readPermission = Manifest.permission.MANAGE_DOCUMENTS
        writePermission = Manifest.permission.MANAGE_DOCUMENTS
      },
    )
    ShadowContentResolver.registerProviderInternal(authority, provider)
    val uri = DocumentsContract.buildDocumentUri(authority, "book")
    assertNotNull(application.contentResolver.query(uri, arrayOf(Document.COLUMN_DOCUMENT_ID), Bundle.EMPTY, null)).use { cursor ->
      assertTrue(cursor.moveToFirst(), "Healthy prerequisite: the real Bundle query must resolve the controlled document")
      assertEquals("book", cursor.getString(0))
    }
    val queriesBeforeAdapter = provider.queries.get()
    val document = assertNotNull(DocumentFile.fromSingleUri(application, uri))
    assertTrue(document.exists(), "Healthy prerequisite: the actual SAF adapter must resolve the controlled document")
    assertEquals("validation.mp3", document.name)
    assertTrue(provider.queries.get() >= queriesBeforeAdapter + 2)
    val id = BookId(uri)
    val content = AtomicReference(book().content.copy(id = id))
    val registrationRemoved = AtomicBoolean()
    val membershipRemoved = AtomicBoolean()
    val folders = mockk<AudiobookFolders> {
      coEvery { removeBookRegistration(id) } coAnswers { registrationRemoved.set(true) }
    }
    val importer = mockk<ShelfFolderImporter> {
      coEvery { forgetBooks(listOf(id)) } coAnswers { membershipRemoved.set(true) }
    }
    val books = mockk<BookRepository> {
      coEvery { updateBook(id, any()) } coAnswers {
        val update = secondArg<(BookContent) -> BookContent>()
        content.set(update(content.get()))
      }
    }
    val scanner = mockk<MediaScanTrigger> { every { scan(any()) } just Runs }
    val player = mockk<PlayerController>(relaxed = true)
    val main = StandardTestDispatcher(testScheduler)
    val model = DeleteBookViewModel(
      application = application,
      audiobookFolders = folders,
      shelfFolderImporter = importer,
      mediaScanTrigger = scanner,
      bookRepository = books,
      remoteLibraryMutationCoordinator = object : RemoteLibraryMutationCoordinator {
        override suspend fun <T> withStableLibrary(block: suspend () -> T): T =
          error("A non-WebDAV deletion must not acquire the remote mutation coordinator")
      },
      onlineSourceService = mockk(relaxed = true),
      playerController = player,
      fileCache = mockk<OnlineChapterFileCache>(),
      dispatcherProvider = DispatcherProvider(main, Dispatchers.IO, main),
    )
    val modelScope = DeleteBookViewModel::class.java.getDeclaredField("scope").run {
      isAccessible = true
      get(model) as CoroutineScope
    }
    val gate = if (slow) DeleteGate() else null
    provider.gate = gate
    val driver = Executors.newSingleThreadExecutor()
    val observed = gate?.let {
      driver.submit<Boolean> {
        try {
          check(it.entered.await(5, TimeUnit.SECONDS)) { "Fixture never reached the real provider delete" }
          provider.deletedOnMain.get()
        } finally {
          it.release.countDown()
        }
      }
    }
    try {
      model.onItemClick(id, BottomSheetItem.DeleteBook)
      assertTrue(assertNotNull(model.state.value).canDeleteFiles)
      model.onDeleteCheckBoxCheck(true)
      model.onConfirmDeletion()
      val operation = checkNotNull(modelScope.coroutineContext[Job]).children.single()
      testScheduler.runCurrent()
      val deletedOnMain = observed?.get(6, TimeUnit.SECONDS)
      operation.join()

      assertEquals(1, provider.deletes.get(), "Actual DocumentFile.delete must reach DocumentsProvider.deleteDocument exactly once")
      assertTrue(provider.deleted.get())
      assertFalse(content.get().isActive)
      assertTrue(registrationRemoved.get())
      assertTrue(membershipRemoved.get())
      coVerify(exactly = 1) { player.stopIfCurrent(id) }
      assertFalse(provider.gateExpired.get(), "An expired gate is a fixture error")
      if (slow) {
        assertEquals(false, deletedOnMain, "BSH-06: actual provider delete ran on Main; thread=${provider.deleteThread.get()}")
      }
    } finally {
      gate?.release?.countDown()
      modelScope.cancel()
      val _ = driver.shutdownNow()
    }
  }

  @Implements(DocumentsProvider::class)
  class LegacyDocumentsQueryShadow {
    @RealObject
    private lateinit var provider: DocumentsProvider

    // Robolectric dispatches the legacy resolver overload directly instead of converting it to Bundle arguments.
    @Implementation
    protected fun query(
      uri: Uri,
      projection: Array<out String>?,
      selection: String?,
      selectionArgs: Array<out String>?,
      sortOrder: String?,
    ): Cursor? {
      val queryArgs = Bundle().apply {
        putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
        putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, selectionArgs)
        putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, sortOrder)
      }
      return provider.query(uri, projection, queryArgs, null)
    }
  }

  class DeletionDocumentsProvider : DocumentsProvider() {
    val queries = AtomicInteger()
    val deletes = AtomicInteger()
    val deleted = AtomicBoolean()
    val deletedOnMain = AtomicBoolean()
    val deleteThread = AtomicReference("")
    val gateExpired = AtomicBoolean()
    var gate: DeleteGate? = null

    override fun onCreate(): Boolean = true

    override fun queryRoots(projection: Array<out String>?): Cursor = MatrixCursor(projection ?: emptyArray())

    override fun queryDocument(
      documentId: String,
      projection: Array<out String>?,
    ): Cursor {
      require(documentId == "book")
      val _ = queries.incrementAndGet()
      val columns =
        projection ?: arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_FLAGS)
      val values = mapOf<String, Any>(
        Document.COLUMN_DOCUMENT_ID to documentId,
        Document.COLUMN_DISPLAY_NAME to "validation.mp3",
        Document.COLUMN_MIME_TYPE to "audio/mpeg",
        Document.COLUMN_FLAGS to Document.FLAG_SUPPORTS_DELETE,
        Document.COLUMN_SIZE to 128L,
        Document.COLUMN_LAST_MODIFIED to 0L,
      )
      return MatrixCursor(columns).apply {
        if (!deleted.get()) addRow(columns.map(values::get))
      }
    }

    override fun queryChildDocuments(
      parentDocumentId: String,
      projection: Array<out String>?,
      sortOrder: String?,
    ): Cursor = MatrixCursor(projection ?: emptyArray())

    override fun deleteDocument(documentId: String) {
      require(documentId == "book")
      check(!deleted.get())
      deleteThread.set(Thread.currentThread().name)
      deletedOnMain.set(Looper.myLooper() == Looper.getMainLooper())
      val _ = deletes.incrementAndGet()
      gate?.let {
        it.entered.countDown()
        if (!it.release.await(6, TimeUnit.SECONDS)) {
          gateExpired.set(true)
          throw FileNotFoundException("Controlled deletion gate expired")
        }
      }
      deleted.set(true)
    }

    override fun openDocument(
      documentId: String,
      mode: String,
      signal: CancellationSignal?,
    ): ParcelFileDescriptor = throw FileNotFoundException("This fixture only supports metadata and deletion")
  }

  class DeleteGate {
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)
  }
}
