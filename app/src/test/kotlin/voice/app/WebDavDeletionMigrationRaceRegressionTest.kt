package voice.app

import android.app.Application
import androidx.datastore.core.DataStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import voice.core.common.DispatcherProvider
import voice.core.common.RemoteLibraryMutationGate
import voice.core.data.Book
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.folders.AudiobookFolders
import voice.core.data.folders.ShelfFolderImporter
import voice.core.data.repo.BookContentRepoImpl
import voice.core.data.repo.BookRepository
import voice.core.data.repo.BookRepositoryImpl
import voice.core.data.repo.ChapterRepoImpl
import voice.core.data.repo.RemoteUrlMigration
import voice.core.data.repo.RemoteUrlMigrationImpl
import voice.core.data.repo.RemoteUrlMigrationIntent
import voice.core.data.repo.internals.AppDb
import voice.core.online.OnlineChapterFileCache
import voice.core.online.OnlineSourceService
import voice.core.playback.PlayerController
import voice.core.scanner.MediaScanTrigger
import voice.core.webdav.WebDavBookSource
import voice.core.webdav.WebDavClient
import voice.core.webdav.WebDavCredentialResolver
import voice.core.webdav.WebDavLibrary
import voice.core.webdav.WebDavRemoteBookSources
import voice.core.webdav.WebDavSecrets
import voice.core.webdav.WebDavServer
import voice.features.bookOverview.bottomSheet.BottomSheetItem
import voice.features.bookOverview.collections.model.ShelfCollection
import voice.features.bookOverview.collections.model.ShelfCollectionsState
import voice.features.bookOverview.collections.model.ShelfCollectionsStore
import voice.features.bookOverview.deleteBook.DeleteBookViewModel
import java.io.File
import java.io.IOException
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Real delete VM, Room, shelf, registration removal, library and gate; scan is an observed boundary. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class WebDavDeletionMigrationRaceRegressionTest {
  @get:Rule
  val files = TemporaryFolder()

  @Test
  fun deletingTheCurrentWebDavBookDropsItsMembershipRegistrationAndActiveState() = runTest {
    val fixture = Fixture(files.newFolder(), StandardTestDispatcher(testScheduler))
    try {
      fixture.seed()

      val deletion = fixture.startDeletion(pauseAfterForget = false)
      deletion.join()

      fixture.assertDeletionFinished()
      assertEquals(fixture.expected(OLD, deleted = true), fixture.snapshot())
    } finally {
      withContext(NonCancellable) { fixture.close() }
    }
  }

  @Test
  fun migrationAfterForgetMustNotLeaveTheRetargetedBookActiveOrRegistered() = runTest {
    val fixture = Fixture(files.newFolder(), StandardTestDispatcher(testScheduler))
    try {
      fixture.seed()
      val deletion = fixture.startDeletion(pauseAfterForget = true)
      fixture.deletionShelf.forgot.await()
      assertEquals(
        fixture.expected(OLD, deleted = false, membershipRemoved = true),
        fixture.snapshot(),
        "Prerequisite: actual shelf forget has committed and released its mutex, while registration and Room still describe A",
      )
      assertEquals(listOf("forget"), fixture.events)
      fixture.migration.observeNextPending = true
      // UNDISPATCHED reaches saveServer's gate before returning. pending() is its first
      // suspend call after acquiring that gate; the observation never replaces real migration work.
      val retarget = async(start = CoroutineStart.UNDISPATCHED) { fixture.saveAtNewAddress() }
      try {
        if (fixture.migration.enteredPending.isCompleted) {
          // Original delete has no outer gate: finish the real A -> B migration
          // inside the gap, before allowing registration removal and deactivation.
          retarget.await()
          assertEquals(
            fixture.expected(NEW, deleted = false, membershipRemoved = true),
            fixture.snapshot(),
            "Prerequisite: real migration reached B while deletion was paused after forgetting A",
          )
          assertFalse(deletion.isCompleted)
        }
        // A fixed delete can own the same gate here; release it before awaiting
        // retarget in that case, so this test keeps its business oracle without a deadlock.
        val _ = fixture.deletionShelf.continueDeletion.complete(Unit)
        deletion.join()
        retarget.await()

        fixture.assertDeletionFinished()
        assertEquals(
          fixture.expected(NEW, deleted = true),
          fixture.snapshot(),
          "Delete must cover the migrated identity B instead of silently removing only stale A; registration results=${fixture.registrationResults}",
        )
      } finally {
        val _ = fixture.deletionShelf.continueDeletion.complete(Unit)
        withContext(NonCancellable) {
          deletion.cancelAndJoin()
          retarget.cancelAndJoin()
        }
      }
    } finally {
      withContext(NonCancellable) { fixture.close() }
    }
  }

  @Test
  fun aDialogConfirmedAfterRealMigrationMustNotDeleteTheNewIdentity() = runTest {
    val fixture = Fixture(files.newFolder(), StandardTestDispatcher(testScheduler))
    try {
      fixture.seed()
      fixture.prepareDeletionDialog()
      fixture.saveAtNewAddress()
      assertEquals(fixture.expected(NEW, deleted = false), fixture.snapshot())

      fixture.confirmPreparedDeletion().join()

      fixture.assertRejectedWithoutDeletionWrites()
      assertEquals(fixture.expected(NEW, deleted = false), fixture.snapshot())
    } finally {
      withContext(NonCancellable) { fixture.close() }
    }
  }

  @Test
  fun drainingARealCommittedMigrationMustRejectTheOldDialogBeforeDeletionWrites() = runTest {
    val fixture = Fixture(files.newFolder(), StandardTestDispatcher(testScheduler))
    try {
      fixture.seed()
      fixture.prepareDeletionDialog()
      fixture.commitNewAddressWithoutCompleting()
      assertEquals(1, fixture.pendingCount())

      fixture.confirmPreparedDeletion().join()

      fixture.assertRejectedWithoutDeletionWrites()
      assertEquals(fixture.expected(NEW, deleted = false), fixture.snapshot())
    } finally {
      withContext(NonCancellable) { fixture.close() }
    }
  }

  @Test
  fun failedRecoveryMustStopBeforeAnyDeletionWriteAndAllowAnExplicitRetry() = runTest {
    val fixture = Fixture(files.newFolder(), StandardTestDispatcher(testScheduler))
    try {
      fixture.seed()
      val before = fixture.snapshot()
      fixture.migration.pendingFailure = IOException("Controlled recovery read failure")

      fixture.startDeletion(pauseAfterForget = false).join()

      fixture.assertRejectedWithoutDeletionWrites()
      assertEquals(before, fixture.snapshot())
      fixture.migration.pendingFailure = null
      fixture.startDeletion(pauseAfterForget = false).join()
      fixture.assertDeletionFinished()
      assertEquals(fixture.expected(OLD, deleted = true), fixture.snapshot())
    } finally {
      withContext(NonCancellable) { fixture.close() }
    }
  }

  @Test
  fun anInactiveFreshBookMustBeRejectedWithoutTouchingItsRemainingRegistration() = runTest {
    val fixture = Fixture(files.newFolder(), StandardTestDispatcher(testScheduler))
    try {
      fixture.seed()
      fixture.deactivatePrimary()
      val before = fixture.snapshot()

      fixture.startDeletion(pauseAfterForget = false).join()

      fixture.assertRejectedWithoutDeletionWrites()
      assertEquals(before, fixture.snapshot())
    } finally {
      withContext(NonCancellable) { fixture.close() }
    }
  }

  @Test
  fun aFreshBookWithMissingChaptersMustBeRejectedWithoutDeletionWrites() = runTest {
    val fixture = Fixture(files.newFolder(), StandardTestDispatcher(testScheduler))
    try {
      fixture.seed()
      fixture.removePrimaryChapter()
      val before = fixture.snapshot()
      assertNull(before.cachedBooks[bookId(OLD)], "The real repository must fail to assemble the incomplete book")

      fixture.startDeletion(pauseAfterForget = false).join()

      fixture.assertRejectedWithoutDeletionWrites()
      assertEquals(before, fixture.snapshot())
    } finally {
      withContext(NonCancellable) { fixture.close() }
    }
  }

  @Test
  fun aFreshLookupReturningAnotherIdentityMustBeRejectedWithoutDeletionWrites() = runTest {
    val fixture = Fixture(files.newFolder(), StandardTestDispatcher(testScheduler))
    try {
      fixture.seed()
      val before = fixture.snapshot()
      fixture.returnWrongIdentity = true

      fixture.startDeletion(pauseAfterForget = false).join()

      fixture.assertRejectedWithoutDeletionWrites()
      assertEquals(before, fixture.snapshot())
    } finally {
      withContext(NonCancellable) { fixture.close() }
    }
  }

  @Test
  fun aTrailingSlashDialogUsesTheFreshCanonicalBookIdentity() = runTest {
    val fixture = Fixture(files.newFolder(), StandardTestDispatcher(testScheduler))
    try {
      fixture.seed()
      fixture.prepareDeletionDialog(BookId("${bookId(OLD).value}/"))

      fixture.confirmPreparedDeletion().join()

      fixture.assertDeletionFinished()
      assertEquals(fixture.expected(OLD, deleted = true), fixture.snapshot())
    } finally {
      withContext(NonCancellable) { fixture.close() }
    }
  }

  @Test
  fun aForgetFailureAfterItsRealCommitMustStopBeforeRegistrationAndRemainRetryable() = runTest {
    val fixture = Fixture(files.newFolder(), StandardTestDispatcher(testScheduler))
    try {
      fixture.seed()
      fixture.deletionShelf.failureAfterForget = IOException("Controlled error after the actual shelf write")

      fixture.startDeletion(pauseAfterForget = false).join()

      fixture.assertOperationCompletedNormally()
      assertEquals(listOf("forget"), fixture.events)
      assertEquals(0, fixture.registrationAttempts)
      assertEquals(0, fixture.updateAttempts)
      assertEquals(fixture.expected(OLD, deleted = false, membershipRemoved = true), fixture.snapshot())
      fixture.deletionShelf.failureAfterForget = null
      fixture.events.clear()
      fixture.startDeletion(pauseAfterForget = false).join()
      fixture.assertDeletionFinished()
      assertEquals(fixture.expected(OLD, deleted = true), fixture.snapshot())
    } finally {
      withContext(NonCancellable) { fixture.close() }
    }
  }

  @Test
  fun aRegistrationFailureMustStopBeforeDeactivationAndRemainRetryable() = runTest {
    val fixture = Fixture(files.newFolder(), StandardTestDispatcher(testScheduler))
    try {
      fixture.seed()
      fixture.registrationFailure = IOException("Controlled registration store failure")

      fixture.startDeletion(pauseAfterForget = false).join()

      fixture.assertOperationCompletedNormally()
      assertEquals(listOf("forget"), fixture.events)
      assertEquals(1, fixture.registrationAttempts)
      assertEquals(0, fixture.updateAttempts)
      assertEquals(fixture.expected(OLD, deleted = false, membershipRemoved = true), fixture.snapshot())
      fixture.registrationFailure = null
      fixture.events.clear()
      fixture.startDeletion(pauseAfterForget = false).join()
      fixture.assertDeletionFinished()
      assertEquals(fixture.expected(OLD, deleted = true), fixture.snapshot())
    } finally {
      withContext(NonCancellable) { fixture.close() }
    }
  }

  @Test
  fun aDeactivationFailureMustNotScanAndAnExplicitRetryMustFinishThePartialDeletion() = runTest {
    val fixture = Fixture(files.newFolder(), StandardTestDispatcher(testScheduler))
    try {
      fixture.seed()
      fixture.updateFailure = IOException("Controlled failure before Room deactivation")

      fixture.startDeletion(pauseAfterForget = false).join()

      fixture.assertOperationCompletedNormally()
      assertEquals(listOf("forget", "unregister"), fixture.events)
      assertEquals(1, fixture.updateAttempts)
      val activeBefore = fixture.expected(OLD, deleted = false, membershipRemoved = true)
      val deletedSources = fixture.expected(OLD, deleted = true).sources
      assertEquals(activeBefore.copy(sources = deletedSources), fixture.snapshot())
      fixture.updateFailure = null
      fixture.events.clear()
      fixture.registrationResults.clear()
      fixture.startDeletion(pauseAfterForget = false).join()
      fixture.assertDeletionFinished()
      assertEquals(fixture.expected(OLD, deleted = true), fixture.snapshot())
    } finally {
      withContext(NonCancellable) { fixture.close() }
    }
  }

  @Test
  fun ordinaryCancellationAfterForgetMustCompleteDeletionBeforeMigrationAndSuppressScan() = runTest {
    val fixture = Fixture(files.newFolder(), StandardTestDispatcher(testScheduler))
    try {
      fixture.seed()
      val deletion = fixture.startDeletion(pauseAfterForget = true)
      fixture.deletionShelf.forgot.await()
      deletion.cancel()
      assertFalse(deletion.isCompleted, "The three-step local commit must finish despite ordinary caller cancellation")
      fixture.migration.observeNextPending = true
      val retarget = async(start = CoroutineStart.UNDISPATCHED) { fixture.saveAtNewAddress() }
      try {
        assertFalse(fixture.migration.enteredPending.isCompleted, "Migration must still be waiting on deletion's gate")
        val _ = fixture.deletionShelf.continueDeletion.complete(Unit)
        deletion.join()
        retarget.await()

        fixture.assertDeletionWasCancelled()
        assertTrue(fixture.migration.enteredPending.isCompleted)
        assertEquals(listOf("forget", "unregister"), fixture.events, "Cancellation after commit must suppress the success scan")
        assertEquals(1, fixture.updateAttempts)
        assertEquals(listOf(bookId(OLD)), fixture.registrationResults.map { it.first })
        assertEquals(fixture.expected(NEW, deleted = true), fixture.snapshot())
      } finally {
        val _ = fixture.deletionShelf.continueDeletion.complete(Unit)
        withContext(NonCancellable) {
          deletion.cancelAndJoin()
          retarget.cancelAndJoin()
        }
      }
    } finally {
      withContext(NonCancellable) { fixture.close() }
    }
  }

  @Test
  fun cancellationWhileWaitingForTheGateMustLeaveAllDeletionStoresUntouched() = runTest {
    val fixture = Fixture(files.newFolder(), StandardTestDispatcher(testScheduler))
    val releaseGate = CompletableDeferred<Unit>()
    try {
      fixture.seed()
      val before = fixture.snapshot()
      val holder = async(start = CoroutineStart.UNDISPATCHED) { fixture.holdMutationGateUntil(releaseGate) }
      try {
        val deletion = fixture.startDeletion(pauseAfterForget = false)
        testScheduler.runCurrent()
        assertFalse(deletion.isCompleted)
        deletion.cancelAndJoin()
        val _ = releaseGate.complete(Unit)
        holder.await()

        fixture.assertDeletionWasCancelled()
        assertTrue(fixture.events.isEmpty())
        assertEquals(0, fixture.registrationAttempts)
        assertEquals(0, fixture.updateAttempts)
        assertEquals(before, fixture.snapshot())
      } finally {
        val _ = releaseGate.complete(Unit)
        withContext(NonCancellable) { holder.cancelAndJoin() }
      }
    } finally {
      val _ = releaseGate.complete(Unit)
      withContext(NonCancellable) { fixture.close() }
    }
  }

  @Test
  fun successfulDeletionMustCallScanOnlyAfterReleasingTheActualMutationGate() = runTest {
    val fixture = Fixture(files.newFolder(), StandardTestDispatcher(testScheduler))
    try {
      fixture.seed()

      fixture.startDeletion(pauseAfterForget = false).join()

      fixture.assertDeletionFinished()
      assertEquals(true, fixture.scanObservedUnlockedGate)
      assertEquals(fixture.expected(OLD, deleted = true), fixture.snapshot())
    } finally {
      withContext(NonCancellable) { fixture.close() }
    }
  }

  private class Fixture(
    private val root: File,
    dispatcher: TestDispatcher,
  ) {
    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val db = Room.inMemoryDatabaseBuilder(application, AppDb::class.java).allowMainThreadQueries().build()
    private val contents = BookContentRepoImpl(db.bookContentDao())
    private val chapters = ChapterRepoImpl(db.chapterDao())
    private val books = BookRepositoryImpl(chapters, contents)
    var returnWrongIdentity = false
    var updateFailure: Exception? = null
    var updateAttempts = 0
    private val deletionBooks = object : BookRepository by books {
      override suspend fun get(id: BookId): Book? {
        val fresh = books.get(id)
        return if (returnWrongIdentity && fresh != null) control else fresh
      }

      override suspend fun updateBook(
        id: BookId,
        update: (BookContent) -> BookContent,
      ) {
        updateAttempts += 1
        updateFailure?.let { throw it }
        books.updateBook(id, update)
      }
    }
    private val primary = book(OLD, 42_000)
    private val control = book(CONTROL, 7_000)
    private val primaryServer = WebDavServer(SERVER_ID, "Deletion DAV", OLD, "synthetic-reader", "synthetic-ciphertext")
    private val controlServer = WebDavServer(CONTROL_ID, "Control DAV", CONTROL, "synthetic-reader", "synthetic-ciphertext")
    private val originalSource = WebDavBookSource(
      serverId = SERVER_ID,
      url = OLD,
      displayName = "Deletion library",
      mode = WebDavBookSource.Mode.LibraryRoot,
      lastExpandedUrls = listOf(primary.id.value),
    )
    private val controlSource = WebDavBookSource(
      serverId = CONTROL_ID,
      url = control.id.value,
      displayName = "Control book",
      mode = WebDavBookSource.Mode.SingleBook,
    )
    private val servers = DeletionRaceMemoryStore(listOf(primaryServer, controlServer))
    private val sources = DeletionRaceMemoryStore(listOf(originalSource, controlSource))
    private val current = DeletionRaceMemoryStore<BookId?>(primary.id)
    private val shelfFile = File(root, "shelf/datastore/shelfCollections.json")
    private val initialShelf = ShelfCollectionsState(
      collections = listOf(ShelfCollection(FOLDER_ID, "History", updatedAt = 123)),
      bookFolders = mapOf(primary.id.value to FOLDER_ID, control.id.value to FOLDER_ID),
      createFolderHintShown = true,
      tileOrder = listOf(FOLDER_ID),
    )
    private val shelf = ShelfCollectionsStore(
      mockk<Application> {
        every { filesDir } returns File(root, "shelf")
        every { contentResolver } returns application.contentResolver
      },
    )
    val events = mutableListOf<String>()
    val deletionShelf = PauseAfterActualForget(shelf, events)
    private val actualMigration = RemoteUrlMigrationImpl(db, books, shelf)
    val migration = ObserveMigrationGateEntry(actualMigration)
    private val mutationGate = RemoteLibraryMutationGate()
    private val resolverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val secrets = object : WebDavSecrets {
      override fun encrypt(plain: String): String = error("This test preserves the stored synthetic password")
      override fun decrypt(encrypted: String): String = "synthetic-password"
    }
    private val client = WebDavClient()
    private val resolver = WebDavCredentialResolver(servers, secrets, resolverScope)
    private val library = construct(
      WebDavLibrary::class.java,
      servers, sources, secrets, client, resolver, migration, current, mutationGate,
    )
    private val remote = construct(WebDavRemoteBookSources::class.java, sources)
    val registrationResults = mutableListOf<Pair<BookId, Boolean>>()
    var registrationFailure: Exception? = null
    var registrationAttempts = 0
    var scanObservedUnlockedGate: Boolean? = null
    private val folders = mockk<AudiobookFolders> {
      coEvery { removeBookRegistration(any()) } coAnswers {
        registrationAttempts += 1
        registrationFailure?.let { throw it }
        val id = firstArg<BookId>()
        registrationResults += id to remote.removeBookRegistration(id)
        events += "unregister"
      }
    }
    private val scanner = mockk<MediaScanTrigger> {
      every { scan(any()) } answers {
        val probe = resolverScope.async(start = CoroutineStart.UNDISPATCHED) { mutationGate.withLock { Unit } }
        scanObservedUnlockedGate = probe.isCompleted
        probe.cancel()
        events += "scan"
      }
    }
    private val model = DeleteBookViewModel(
      application = application,
      audiobookFolders = folders,
      shelfFolderImporter = deletionShelf,
      mediaScanTrigger = scanner,
      bookRepository = deletionBooks,
      remoteLibraryMutationCoordinator = library,
      onlineSourceService = mockk<OnlineSourceService>(relaxed = true),
      playerController = mockk<PlayerController>(relaxed = true),
      fileCache = mockk<OnlineChapterFileCache>(relaxed = true),
      dispatcherProvider = DispatcherProvider(dispatcher, Dispatchers.IO, dispatcher),
    )
    private val modelScope = field(model, "scope") as CoroutineScope
    private var deletionFailure: Throwable? = null

    suspend fun seed() {
      check(assertNotNull(shelfFile.parentFile).mkdirs())
      shelfFile.writeText(Json.encodeToString(ShelfCollectionsState.serializer(), initialShelf))
      for (book in listOf(primary, control)) {
        db.chapterDao().insert(book.chapters.single())
        db.bookContentDao().insert(book.content)
      }
      // Warm positive A/control and negative B repository entries before the raw SQL identity rewrite.
      assertEquals(expected(OLD, deleted = false), snapshot())
    }

    suspend fun startDeletion(pauseAfterForget: Boolean): Job {
      deletionShelf.pause = pauseAfterForget
      model.onItemClick(primary.id, BottomSheetItem.DeleteBook)
      val confirm = model.javaClass.declaredMethods.single {
        it.name.substringBefore('$') == "onConfirmDeletion" && it.parameterCount == 0
      }
      confirm.isAccessible = true
      val _ = confirm.invoke(model)
      return checkNotNull(modelScope.coroutineContext[Job]).children.single().also { job ->
        val _ = job.invokeOnCompletion { deletionFailure = it }
      }
    }

    suspend fun prepareDeletionDialog(id: BookId = primary.id) {
      model.onItemClick(id, BottomSheetItem.DeleteBook)
    }

    fun confirmPreparedDeletion(): Job {
      val confirm = model.javaClass.declaredMethods.single {
        it.name.substringBefore('$') == "onConfirmDeletion" && it.parameterCount == 0
      }
      confirm.isAccessible = true
      val _ = confirm.invoke(model)
      return checkNotNull(modelScope.coroutineContext[Job]).children.single().also { job ->
        val _ = job.invokeOnCompletion { deletionFailure = it }
      }
    }

    suspend fun commitNewAddressWithoutCompleting() {
      val target = primaryServer.copy(baseUrl = NEW)
      actualMigration.commit(
        RemoteUrlMigrationIntent(
          opId = "delete-boundary-real-pending",
          ownerId = SERVER_ID,
          oldPrefix = OLD,
          newPrefix = NEW,
          opaqueTargetConfig = Json.encodeToString(WebDavServer.serializer(), target),
        ),
      )
    }

    suspend fun pendingCount(): Int = actualMigration.pending().size

    suspend fun deactivatePrimary() {
      books.updateBook(primary.id) { it.copy(isActive = false) }
    }

    suspend fun removePrimaryChapter() {
      db.openHelper.writableDatabase.execSQL("DELETE FROM chapters2 WHERE id = ?", arrayOf(chapterId(OLD).value))
      books.invalidateCaches()
    }

    suspend fun holdMutationGateUntil(release: CompletableDeferred<Unit>) {
      mutationGate.withLock { release.await() }
    }

    fun assertOperationCompletedNormally() {
      assertNull(deletionFailure, "Handled storage errors must not escape or masquerade as cancellation")
    }

    fun assertRejectedWithoutDeletionWrites() {
      assertOperationCompletedNormally()
      assertTrue(events.isEmpty())
      assertTrue(registrationResults.isEmpty())
      assertEquals(0, registrationAttempts)
      assertEquals(0, updateAttempts)
    }

    fun assertDeletionWasCancelled() {
      assertTrue(deletionFailure is CancellationException, "Ordinary caller cancellation must remain observable")
    }

    suspend fun saveAtNewAddress() {
      library.saveServer("Deletion DAV", NEW, "synthetic-reader", null, false, SERVER_ID)
    }

    fun assertDeletionFinished() {
      assertNull(deletionFailure, "An exception or cancellation is a fixture/operation failure, not the stale-id business failure")
      assertEquals(listOf("forget", "unregister", "scan"), events)
      assertEquals(listOf(primary.id), registrationResults.map { it.first })
    }

    suspend fun snapshot(): Snapshot {
      val chapterIds = db.openHelper.readableDatabase.query("SELECT id FROM chapters2").use { cursor ->
        buildList {
          while (cursor.moveToNext()) add(ChapterId(cursor.getString(0)))
        }
      }
      return Snapshot(
        servers = servers.data.first().toSet(),
        sources = sources.data.first(),
        currentBook = current.data.first(),
        roomContents = db.bookContentDao().all().toSet(),
        roomChapters = chapterIds.map { assertNotNull(db.chapterDao().chapter(it)) }.toSet(),
        cachedBooks = listOf(OLD, NEW, CONTROL).associate { bookId(it) to books.get(bookId(it)) },
        shelf = shelf.state.first(),
        persistedShelf = Json.decodeFromString(ShelfCollectionsState.serializer(), shelfFile.readText()),
        pending = actualMigration.pending(),
      )
    }

    fun expected(
      root: String,
      deleted: Boolean,
      membershipRemoved: Boolean = deleted,
    ): Snapshot {
      val moved = primary.copy(
        content = primary.content.copy(
          id = bookId(root),
          chapters = listOf(chapterId(root)),
          currentChapter = chapterId(root),
          isActive = !deleted,
        ),
        chapters = listOf(primary.chapters.single().copy(id = chapterId(root))),
      )
      val expectedBooks = listOf(moved, control).associateBy { it.id }
      val expectedShelf = initialShelf.copy(
        bookFolders = if (membershipRemoved) {
          mapOf(control.id.value to FOLDER_ID)
        } else {
          mapOf(bookId(root).value to FOLDER_ID, control.id.value to FOLDER_ID)
        },
      )
      return Snapshot(
        servers = setOf(primaryServer.copy(baseUrl = root), controlServer),
        sources = listOf(
          originalSource.copy(
            url = root,
            lastExpandedUrls = if (deleted) emptyList() else listOf(bookId(root).value),
            excludedUrls = if (deleted) listOf(bookId(root).value) else emptyList(),
          ),
          controlSource,
        ),
        currentBook = bookId(root),
        roomContents = expectedBooks.values.map { it.content }.toSet(),
        roomChapters = expectedBooks.values.flatMap { it.chapters }.toSet(),
        cachedBooks = listOf(OLD, NEW, CONTROL).associate { bookId(it) to expectedBooks[bookId(it)] },
        shelf = expectedShelf,
        persistedShelf = expectedShelf,
        pending = emptyList(),
      )
    }

    suspend fun close() {
      val _ = deletionShelf.continueDeletion.complete(Unit)
      try {
        checkNotNull(modelScope.coroutineContext[Job]).cancelAndJoin()
        checkNotNull(resolverScope.coroutineContext[Job]).cancelAndJoin()
      } finally {
        db.close()
      }
    }
  }

  private class PauseAfterActualForget(
    private val actual: ShelfFolderImporter,
    private val events: MutableList<String>,
  ) : ShelfFolderImporter by actual {
    var pause = false
    var failureAfterForget: Exception? = null
    val forgot = CompletableDeferred<Unit>()
    val continueDeletion = CompletableDeferred<Unit>()

    override suspend fun forgetBooks(bookIds: Collection<BookId>) {
      actual.forgetBooks(bookIds)
      events += "forget"
      val _ = forgot.complete(Unit)
      failureAfterForget?.let { throw it }
      if (pause) continueDeletion.await()
    }
  }

  private class ObserveMigrationGateEntry(private val actual: RemoteUrlMigration) : RemoteUrlMigration by actual {
    var observeNextPending = false
    var pendingFailure: Exception? = null
    val enteredPending = CompletableDeferred<Unit>()

    override suspend fun pending(ownerId: String?): List<RemoteUrlMigrationIntent> {
      pendingFailure?.let { throw it }
      if (observeNextPending) {
        observeNextPending = false
        val _ = enteredPending.complete(Unit)
      }
      return actual.pending(ownerId)
    }
  }

  private data class Snapshot(
    val servers: Set<WebDavServer>,
    val sources: List<WebDavBookSource>,
    val currentBook: BookId?,
    val roomContents: Set<BookContent>,
    val roomChapters: Set<Chapter>,
    val cachedBooks: Map<BookId, Book?>,
    val shelf: ShelfCollectionsState,
    val persistedShelf: ShelfCollectionsState,
    val pending: List<RemoteUrlMigrationIntent>,
  )

  private class DeletionRaceMemoryStore<T>(initial: T) : DataStore<T> {
    private val mutex = Mutex()
    private val state = MutableStateFlow(initial)
    override val data: Flow<T> = state
    override suspend fun updateData(transform: suspend (T) -> T): T = mutex.withLock {
      transform(state.value).also { state.value = it }
    }
  }

  private companion object {
    const val OLD = "https://original.example.test/dav"
    const val NEW = "https://second.example.test/library"
    const val CONTROL = "https://unrelated.example.test/control"
    const val SERVER_ID = "delete-race-synthetic-server"
    const val CONTROL_ID = "delete-race-control-server"
    const val FOLDER_ID = "delete-race-history"

    fun bookId(root: String): BookId = BookId("$root/book")
    fun chapterId(root: String): ChapterId = ChapterId("$root/book/01.mp3")

    fun book(
      root: String,
      position: Long,
    ): Book = Book(
      content = BookContent(
        id = bookId(root), playbackSpeed = 1.25F, skipSilence = false, isActive = true,
        lastPlayedAt = Instant.ofEpochSecond(10), author = "Synthetic author", name = "Deletion book",
        addedAt = Instant.EPOCH, chapters = listOf(chapterId(root)), currentChapter = chapterId(root),
        positionInChapter = position, cover = null, gain = 0F, genre = null, narrator = null, series = null, part = null,
      ),
      chapters = listOf(Chapter(chapterId(root), "Chapter one", 60_000, Instant.EPOCH, 4, emptyList())),
    )

    fun field(
      instance: Any,
      name: String,
    ): Any = instance.javaClass.getDeclaredField(name).run {
      isAccessible = true
      requireNotNull(get(instance))
    }

    fun <T : Any> construct(
      type: Class<T>,
      vararg arguments: Any,
    ): T {
      val constructor = type.declaredConstructors.single { !it.isSynthetic && it.parameterCount == arguments.size }
      constructor.isAccessible = true
      return requireNotNull(type.cast(constructor.newInstance(*arguments)))
    }
  }
}
