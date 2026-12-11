package voice.app

import android.app.Application
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import voice.core.common.PlaybackIoGate
import voice.core.common.RemoteLibraryMutationGate
import voice.core.common.rootGraphAs
import voice.core.data.Book
import voice.core.data.BookId
import voice.core.data.folders.AudiobookFolders
import voice.core.data.folders.AudiobookFoldersImpl
import voice.core.data.folders.DocumentFileWithUri
import voice.core.data.folders.PersistedUriPermissionsImpl
import voice.core.data.folders.RemoteBookSources
import voice.core.data.folders.ShelfFolderImporter
import voice.core.data.repo.BookRepository
import voice.core.data.repo.RemoteUrlMigrationImpl
import voice.core.documentfile.DelegatingCachedDocumentFileFactory
import voice.core.scanner.DeviceHasStoragePermissionBug
import voice.core.scanner.MediaScanTrigger
import voice.core.scanner.ScanProgressReporter
import voice.core.webdav.MemoryDataStore
import voice.core.webdav.WebDavBookSource
import voice.core.webdav.WebDavClient
import voice.core.webdav.WebDavCredentialResolver
import voice.core.webdav.WebDavDataSourceFactory
import voice.core.webdav.WebDavLibrary
import voice.core.webdav.WebDavSecrets
import voice.core.webdav.WebDavServer
import voice.features.bookOverview.di.BookOverviewGraph
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicInteger

internal class ScannerRegistrationDeviceComponents(
  private val application: Application,
  private val lifecycle: BookshelfDeletionDeviceLifecycle,
) {
  val data = lifecycle.construct("registration-room") { DataRepositoryDeviceFixtures(lifecycle) }
  val registrations = MemoryDataStore<Set<Uri>>(emptySet())
  private val remote = object : RemoteBookSources {
    override fun books() = flowOf(emptyList<DocumentFileWithUri>())
    override suspend fun hasAnyBooks(): Boolean = false
    override suspend fun removeBookRegistration(bookId: BookId): Boolean = false
  }
  private val factory = DelegatingCachedDocumentFileFactory(application, emptySet())
  private val folderConstructor = AudiobookFoldersImpl::class.java.declaredConstructors.single {
    !it.isSynthetic && it.parameterCount == 10
  }
  private val analyticsType = folderConstructor.parameterTypes[7]
  private val analytics = Proxy.newProxyInstance(analyticsType.classLoader, arrayOf(analyticsType)) { _, _, _ -> null }
  val folders = folderConstructor.apply { isAccessible = true }.newInstance(
    MemoryDataStore(emptySet<Uri>()), registrations, MemoryDataStore(emptySet<Uri>()), MemoryDataStore(emptySet<Uri>()),
    MemoryDataStore(true), application, factory, analytics, PersistedUriPermissionsImpl(application), remote,
  ) as AudiobookFolders

  private val servers = MemoryDataStore<List<WebDavServer>>(emptyList())
  private val secrets = object : WebDavSecrets {
    override fun encrypt(plain: String): String = error("local registration test cannot encrypt credentials")
    override fun decrypt(encrypted: String): String? = error("local registration test cannot decrypt credentials")
  }
  private val resolverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also {
    lifecycle.ownJob("registration-resolver", requireNotNull(it.coroutineContext[Job]))
  }
  private val resolver = lifecycle.construct("registration-resolver-construction") {
    WebDavCredentialResolver(servers, secrets, resolverScope)
  }
  private val client = WebDavClient()
  private val shelf = object : ShelfFolderImporter {
    override suspend fun importBooks(
      folderName: String,
      bookIds: Collection<BookId>,
      registerSource: suspend () -> Unit,
    ): Unit = error("unexpected shelf mutation")
    override suspend fun forgetBooks(bookIds: Collection<BookId>): Unit = error("unexpected shelf mutation")
    override suspend fun migrateRemoteUrls(
      oldPrefix: String,
      newPrefix: String,
    ): Unit = error("unexpected remote migration")
  }
  private val migration = RemoteUrlMigrationImpl(data.db, data.books, shelf)
  private val library = RegistrationReflection.construct(
    WebDavLibrary::class.java, servers, MemoryDataStore<List<WebDavBookSource>>(emptyList()), secrets,
    client, resolver, migration, MemoryDataStore<BookId?>(null), RemoteLibraryMutationGate(),
  )
  private val dataSource = RegistrationReflection.construct(
    WebDavDataSourceFactory::class.java,
    resolver,
    client,
    application,
  )
  private val visitors = listOf(
    "StscVisitor", "MdhdVisitor", "SttsVisitor", "StcoVisitor", "ChplVisitor",
    "ChapVisitor", "HdlrVisitor", "IlstVisitor", "KeysVisitor", "TkhdVisitor",
  ).map { scanner("mp4.visitor.$it") }
  private val boxParser = scanner("mp4.Mp4BoxParser", *visitors.toTypedArray())
  private val mp4 = scanner("mp4.Mp4ChapterExtractor", boxParser, scanner("mp4.ChapterTrackProcessor"), dataSource)
  private val matroska = scanner("matroska.MatroskaMetaDataExtractor\$Factory", application, dataSource)
  private val analyzer = scanner("MediaAnalyzer", application, mp4, matroska, dataSource)
  private val reporter = ScanProgressReporter()
  private val gate = PlaybackIoGate()
  private val chapterParser = scanner("ChapterParser", data.chapters, analyzer, reporter, gate)
  private val bookParser = scanner("BookParser", data.contents, analyzer, factory)
  private val scanner =
    scanner("MediaScanner", data.contents, chapterParser, bookParser, DeviceHasStoragePermissionBug(application), reporter, gate)

  private val template = lifecycle.construct("registration-template-model") {
    rootGraphAs<BookOverviewGraph.Factory.Provider>().bookOverviewGraphProviderFactory.create().deleteBookViewModel
  }.also {
    val _ = lifecycle.ownScope("registration-template-scope", it)
    RegistrationReflection.field<CoroutineScope>(it, "scope").cancel()
  }
  private val borrowedCoverScanner = RegistrationReflection.field<Any>(
    RegistrationReflection.field<Any>(template, "mediaScanTrigger"),
    "coverScanner",
  )
  private val coverAllCalls = AtomicInteger()
  private val coverInput = object : BookRepository by data.books {
    override suspend fun all(): List<Book> {
      val _ = coverAllCalls.incrementAndGet()
      return emptyList<Book>().also { assertTrue("borrowed cover scanner must only receive empty inputs", it.isEmpty()) }
    }
  }
  val trigger = lifecycle.construct("registration-trigger") {
    RegistrationReflection.construct(
      MediaScanTrigger::class.java, folders, remote, scanner, borrowedCoverScanner, coverInput, reporter,
      MemoryDataStore(1), Semaphore(7), library,
    )
  }.also { val _ = lifecycle.ownScope("registration-trigger-scope", it) }

  init {
    assertSame(data.contents, RegistrationReflection.field<Any>(scanner, "contentRepo"))
    assertSame(chapterParser, RegistrationReflection.field<Any>(scanner, "chapterParser"))
    assertSame(bookParser, RegistrationReflection.field<Any>(scanner, "bookParser"))
    assertSame(scanner, RegistrationReflection.field<Any>(trigger, "scanner"))
    assertSame(folders, RegistrationReflection.field<Any>(trigger, "audiobookFolders"))
    assertSame(coverInput, RegistrationReflection.field<Any>(trigger, "bookRepo"))
    assertSame(library, RegistrationReflection.field<Any>(trigger, "webDavLibrary"))
    lifecycle.checkBeforeRelease("registration-ancillary-isolation") {
      assertFalse(RegistrationReflection.field<Lazy<*>>(client, "plainClient\$delegate").isInitialized())
      assertFalse(RegistrationReflection.field<Lazy<*>>(client, "trustAllClient\$delegate").isInitialized())
      assertTrue(migration.pending().isEmpty())
    }
  }

  suspend fun scanAndAwait() {
    val priorJob = RegistrationReflection.field<Job?>(trigger, "scanningJob")
    assertTrue(priorJob == null || priorJob.isCompleted)
    // Only this case-owned trigger is changed; restart=true already bypasses the timestamp throttle.
    trigger.javaClass.getDeclaredField("lastScanCompletedAt").apply { isAccessible = true }.set(trigger, null)
    val coverCallsBefore = coverAllCalls.get()
    trigger.scan(restartIfScanning = true)
    val job = requireNotNull(RegistrationReflection.field<Job?>(trigger, "scanningJob"))
    withTimeout(30_000) { job.join() }
    assertTrue(job.isCompleted)
    assertFalse(job.isCancelled)
    assertTrue(
      "trigger must reach successful completion, not swallow a scan failure",
      RegistrationReflection.field<Long?>(trigger, "lastScanCompletedAt") != null,
    )
    assertTrue("borrowed cover path must pass through empty-input wrapper", coverAllCalls.get() > coverCallsBefore)
    assertTrue("real scanner must report no book errors", trigger.bookScanErrors.value.isEmpty())
    assertTrue(migration.pending().isEmpty())
  }

  private fun scanner(
    name: String,
    vararg arguments: Any,
  ): Any = RegistrationReflection.construct(Class.forName("voice.core.scanner.$name"), *arguments)
}

internal object RegistrationReflection {
  fun <T : Any> construct(
    type: Class<T>,
    vararg arguments: Any,
  ): T = try {
    val constructor = type.declaredConstructors.single { !it.isSynthetic && it.parameterCount == arguments.size }.apply {
      isAccessible =
        true
    }
    requireNotNull(type.cast(constructor.newInstance(*arguments)))
  } catch (failure: InvocationTargetException) {
    throw requireNotNull(failure.cause)
  }

  @Suppress("UNCHECKED_CAST")
  fun <T> field(
    instance: Any,
    name: String,
  ): T = instance.javaClass.getDeclaredField(name).run {
    isAccessible = true
    get(instance) as T
  }
}
