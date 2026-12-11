package voice.app

import android.app.Application
import androidx.datastore.core.DataStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import voice.core.common.RemoteLibraryMutationGate
import voice.core.data.BookId
import voice.core.data.repo.BookContentRepoImpl
import voice.core.data.repo.BookRepositoryImpl
import voice.core.data.repo.ChapterRepoImpl
import voice.core.data.repo.RemoteUrlMigration
import voice.core.data.repo.RemoteUrlMigrationImpl
import voice.core.data.repo.internals.AppDb
import voice.core.webdav.WebDavBookSource
import voice.core.webdav.WebDavClient
import voice.core.webdav.WebDavCredentialResolver
import voice.core.webdav.WebDavLibrary
import voice.core.webdav.WebDavSecrets
import voice.core.webdav.WebDavServer
import voice.features.bookOverview.collections.model.ShelfCollectionsStore
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** App-module draft: real Library, Room migration and disk ShelfCollectionsStore; transport is stubbed. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class WebDavGroupedImportGateRegressionTest {
  @get:Rule val files = TemporaryFolder()

  @Test
  fun migrationWaitsForMappingCommitAndRewritesRootAndCurrentBook() = runBlocking {
    withTimeout(20_000) {
      Fixture(files.newFolder()).use { f ->
        val registering = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        f.sources.beforeUpdate = {
          val _ = registering.complete(Unit)
          release.await()
        }
        val importing = async(start = CoroutineStart.UNDISPATCHED) { f.mapOld() }
        var moving: kotlinx.coroutines.Deferred<Unit>? = null
        try {
          registering.await()
          // The mapping update holds the shared mutation gate until persistence completes.
          // Actual Library must already hold the shared mutation gate at this point.
          moving = async(start = CoroutineStart.UNDISPATCHED) { f.retarget() }
          assertFalse(moving.isCompleted)
          assertTrue(f.migration.pending().isEmpty(), "migration must not commit Room while mapping holds gate")
          assertEquals(OLD, f.library.server(ID)!!.baseUrl)
          val _ = release.complete(Unit)
          importing.await()
          moving.await()
          val shelf = f.shelf.state.first()
          assertTrue(shelf.collections.isEmpty())
          assertTrue(shelf.bookFolders.isEmpty())
          assertEquals(BookId("$NEW/book"), f.current.data.first())
          assertEquals(listOf(NEW), f.sources.data.first().map { it.url })
          assertEquals(NEW, f.library.server(ID)!!.baseUrl)
          assertTrue(f.migration.pending().isEmpty())
        } finally {
          val _ = release.complete(Unit)
          withContext(NonCancellable) {
            importing.cancel()
            importing.join()
            moving?.cancel()
            moving?.join()
          }
        }
      }
    }
  }

  @Test
  fun retargetAfterListingRejectsOldPathWithoutSourceOrShelfWrites() = runBlocking {
    withTimeout(20_000) {
      Fixture(files.newFolder()).use { f ->
        // Exercise the real facade list method; only its transport response is stubbed.
        val listed = f.library.list(ID, OLD)
        val ids = listed.map { BookId(it.url) }
        assertEquals(listOf(BookId("$OLD/book")), ids)
        f.retarget()
        val sourceBefore = f.sources.data.first()
        val shelfBefore = f.shelf.state.first()
        val writesBefore = f.sources.writes
        var rejected = false
        try {
          f.library.mapFolder(ID, OLD, "Library")
        } catch (_: IllegalArgumentException) {
          rejected = true
        }
        assertTrue(rejected, "a stale displayed path must be rejected after retarget")
        assertEquals(sourceBefore, f.sources.data.first())
        assertEquals(writesBefore, f.sources.writes)
        assertEquals(shelfBefore, f.shelf.state.first())
        assertTrue(shelfBefore.collections.isEmpty())
        assertTrue(shelfBefore.bookFolders.isEmpty())
        // Healthy current-path control: rejection must not break future mappings.
        f.library.mapFolder(ID, NEW, "Library")
        assertEquals(listOf(NEW), f.sources.data.first().map { it.url })
        assertEquals(shelfBefore, f.shelf.state.first())
      }
    }
  }

  private class Fixture(root: File) : AutoCloseable {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val db = Room.inMemoryDatabaseBuilder(app, AppDb::class.java).allowMainThreadQueries().build()
    private val books = BookRepositoryImpl(ChapterRepoImpl(db.chapterDao()), BookContentRepoImpl(db.bookContentDao()))
    val shelf = ShelfCollectionsStore(
      mockk<Application> {
        every { filesDir } returns File(root, "shelf")
        every { contentResolver } returns app.contentResolver
      },
    )
    val migration = RemoteUrlMigrationImpl(db, books, shelf)
    private val server = WebDavServer(ID, "DAV", OLD, "reader", "cipher", false)
    private val servers = Store(listOf(server))
    val sources = Store(emptyList<WebDavBookSource>())
    val current = Store<BookId?>(BookId("$OLD/book"))
    private val secrets = mockk<WebDavSecrets>(relaxed = true)
    private val resolver = mockk<WebDavCredentialResolver>(relaxed = true)
    private val client = mockk<WebDavClient>(relaxed = true)
    val library: WebDavLibrary
    init {
      every { resolver.byId(ID) } returns WebDavCredentialResolver.Resolved(server, "synthetic-password")
      coEvery { client.list(any(), any(), OLD) } returns listOf(
        voice.core.webdav.WebDavResource("$OLD/book", "Book", true, 0L, 0L),
      )
      library = WebDavLibrary::class.java.declaredConstructors
        .single { it.parameterCount == 8 && it.parameterTypes[5] == RemoteUrlMigration::class.java }
        .apply { isAccessible = true }
        .newInstance(
          servers,
          sources,
          secrets,
          client,
          resolver,
          migration,
          current,
          RemoteLibraryMutationGate(),
        ) as WebDavLibrary
    }
    suspend fun mapOld() {
      library.mapFolder(ID, OLD, "Library")
    }
    suspend fun retarget() {
      library.saveServer("DAV", NEW, "reader", null, false, ID)
    }
    override fun close() {
      db.close()
    }
  }

  private class Store<T>(initial: T) : DataStore<T> {
    private val state = MutableStateFlow(initial)
    private val mutex = Mutex()
    override val data: Flow<T> = state
    var beforeUpdate: suspend () -> Unit = {}
    var writes = 0
      private set
    override suspend fun updateData(transform: suspend (T) -> T): T = mutex.withLock {
      beforeUpdate()
      val result = transform(state.value)
      state.value = result
      writes++
      result
    }
  }

  companion object {
    private const val ID = "nas"
    private const val OLD = "https://old.example.test/dav"
    private const val NEW = "https://new.example.test/dav"
  }
}
