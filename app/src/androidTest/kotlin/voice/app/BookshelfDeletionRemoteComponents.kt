package voice.app

import android.app.Application
import android.content.Context
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import androidx.datastore.core.DataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import voice.core.common.RemoteLibraryMutationGate
import voice.core.data.Book
import voice.core.data.BookId
import voice.core.data.repo.BookRepository
import voice.core.data.repo.RemoteLibraryMutationCoordinator
import voice.core.data.repo.RemoteUrlMigration
import voice.core.data.repo.RemoteUrlMigrationImpl
import voice.core.webdav.WebDavBookSource
import voice.core.webdav.WebDavClient
import voice.core.webdav.WebDavCredentialResolver
import voice.core.webdav.WebDavLibrary
import voice.core.webdav.WebDavSecrets
import voice.core.webdav.WebDavServer
import voice.features.bookOverview.collections.model.ShelfCollectionsStore
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal class BookshelfDeletionRemoteComponents(
  owner: Application,
  private val data: DataRepositoryDeviceFixtures,
  shelf: ShelfCollectionsStore,
  lifecycle: BookshelfDeletionDeviceLifecycle,
) {
  private val parent = owner.noBackupFilesDir.canonicalFile.also {
    assertEquals(BookshelfStateDeviceFixtures.VALIDATION_PACKAGE, owner.packageName)
  }
  private val root = File(parent, "bookshelf-deletion-remote-${UUID.randomUUID()}").also {
    assertEquals(parent, it.canonicalFile.parentFile)
    assertFalse(it.exists())
    lifecycle.retainPath("remote-root", it.canonicalPath)
    assertTrue(it.mkdirs())
    lifecycle.releaseAfterStop("remote-root") {
      withContext(Dispatchers.IO) {
        assertEquals(parent, it.canonicalFile.parentFile)
        assertTrue(it.name.startsWith("bookshelf-deletion-remote-"))
        assertTrue(it.deleteRecursively())
      }
    }
  }
  private val isolatedApplication = DeletionRemoteApplication(owner, root)
  private val servers = DeletionRemoteStore<List<WebDavServer>>(emptyList())
  private val sources = DeletionRemoteStore<List<WebDavBookSource>>(emptyList())
  private val current = DeletionRemoteStore<BookId?>(null)
  private val resolverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also {
    lifecycle.ownJob("remote-resolver", checkNotNull(it.coroutineContext[Job]))
  }
  private val secrets = object : WebDavSecrets {
    override fun encrypt(plain: String): String = error("This empty-source fixture must not encrypt credentials")
    override fun decrypt(encrypted: String): String? = error("This empty-source fixture must not decrypt credentials")
  }
  private val client = WebDavClient()
  private val resolver = WebDavCredentialResolver(servers, secrets, resolverScope)
  private val migration = RemoteUrlMigrationImpl(data.db, data.books, shelf)
  private val mutationGate = RemoteLibraryMutationGate()
  private val nonEmptyScanAttempted = AtomicBoolean()

  val library: WebDavLibrary = WebDavLibrary::class.java.getDeclaredConstructor(
    DataStore::class.java,
    DataStore::class.java,
    WebDavSecrets::class.java,
    WebDavClient::class.java,
    WebDavCredentialResolver::class.java,
    RemoteUrlMigration::class.java,
    DataStore::class.java,
    RemoteLibraryMutationGate::class.java,
  ).apply { isAccessible = true }.newInstance(
    servers,
    sources,
    secrets,
    client,
    resolver,
    migration,
    current,
    mutationGate,
  )
  val coordinator: RemoteLibraryMutationCoordinator = library
  val emptyScanBooks: BookRepository = object : BookRepository by data.books {
    override suspend fun all(): List<Book> {
      val books = data.books.all()
      if (books.isNotEmpty()) {
        nonEmptyScanAttempted.set(true)
        error("The deletion fixture must not pass active books to borrowed cover components")
      }
      return books
    }
  }

  init {
    lifecycle.checkBeforeRelease("remote-isolation") {
      assertEquals(0, isolatedApplication.databaseAttempts.get(), "An isolated database must not reach the owner context")
      assertFalse(nonEmptyScanAttempted.get(), "A non-empty scan invalidates borrowed-component isolation")
      assertFalse((field(client, "plainClient\$delegate") as Lazy<*>).isInitialized())
      assertFalse((field(client, "trustAllClient\$delegate") as Lazy<*>).isInitialized())
    }
    assertSame(data.db, field(migration, "appDb"))
    assertSame(data.books, field(migration, "bookRepository"))
    assertSame(shelf, field(migration, "shelfFolderImporter"))
    assertSame(servers, field(library, "serversStore"))
    assertSame(sources, field(library, "sourcesStore"))
    assertSame(current, field(library, "currentBookStore"))
    assertSame(migration, field(library, "remoteUrlMigration"))
    assertSame(mutationGate, field(library, "mutationGate"))
    assertSame(library, coordinator)
    runBlocking(Dispatchers.IO) {
      assertTrue(migration.pending().isEmpty())
      assertTrue(servers.data.first().isEmpty())
      assertTrue(sources.data.first().isEmpty())
      assertNull(current.data.first())
    }
  }

  private fun field(
    instance: Any,
    name: String,
  ): Any? = instance.javaClass.getDeclaredField(name).run {
    isAccessible = true
    get(instance)
  }
}

private class DeletionRemoteApplication(
  owner: Application,
  root: File,
) : Application() {
  private val files = File(root, "files").also { check(it.mkdirs()) }
  private val cache = File(root, "cache").also { check(it.mkdirs()) }
  val databaseAttempts = AtomicInteger()

  init {
    attachBaseContext(owner)
  }

  override fun getApplicationContext(): Context = this
  override fun getFilesDir(): File = files
  override fun getCacheDir(): File = cache
  override fun getDatabasePath(name: String): File = rejectDatabase()
  override fun deleteDatabase(name: String): Boolean = rejectDatabase()
  override fun openOrCreateDatabase(
    name: String,
    mode: Int,
    factory: SQLiteDatabase.CursorFactory?,
  ): SQLiteDatabase = rejectDatabase()
  override fun openOrCreateDatabase(
    name: String,
    mode: Int,
    factory: SQLiteDatabase.CursorFactory?,
    errorHandler: DatabaseErrorHandler?,
  ): SQLiteDatabase = rejectDatabase()

  private fun rejectDatabase(): Nothing {
    val _ = databaseAttempts.incrementAndGet()
    error("The empty-source deletion fixture must not open an Application database")
  }
}

private class DeletionRemoteStore<T>(initial: T) : DataStore<T> {
  private val mutex = Mutex()
  private val state = MutableStateFlow(initial)
  override val data: Flow<T> = state
  override suspend fun updateData(transform: suspend (T) -> T): T = mutex.withLock {
    transform(state.value).also { state.value = it }
  }
}
