package voice.core.scanner

import androidx.datastore.core.DataStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.common.RemoteLibraryMutationGate
import voice.core.data.BookId
import voice.core.data.folders.AudiobookFolderSnapshot
import voice.core.data.folders.AudiobookFolders
import voice.core.data.folders.RemoteBookSources
import voice.core.data.repo.BookRepository
import voice.core.data.repo.RemoteUrlMigration
import voice.core.webdav.WebDavBookSource
import voice.core.webdav.WebDavClient
import voice.core.webdav.WebDavCredentialResolver
import voice.core.webdav.WebDavLibrary
import voice.core.webdav.WebDavSecrets
import voice.core.webdav.WebDavServer
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Draft: place in core/scanner/src/test/kotlin/voice/core/scanner after review. */
@RunWith(AndroidJUnit4::class)
class ScannerSharedGateRegressionTest {
  @Test
  fun automaticLocalScanDoesNotRequireNetworkConnectivity(): Unit = runBlocking {
    withTimeout(10_000) {
      val fixture = Fixture()
      val scanned = CompletableDeferred<Unit>()
      coEvery { fixture.scanner.scan(any(), any(), any(), any(), any()) } coAnswers {
        val _ = scanned.complete(Unit)
      }
      try {
        fixture.trigger.automaticScan()
        scanned.await()
        coVerify(atLeast = 2) { val _ = fixture.books.localBooks() }
        coVerify(exactly = 0) { val _ = fixture.books.all() }
        coVerify(exactly = 1) { fixture.scanner.scan(any(), any(), any(), any(), any()) }
      } finally {
        fixture.close()
      }
    }
  }

  @Test
  fun scanWarmupAndCoversOnlyRequestLocalBooks(): Unit = runBlocking {
    withTimeout(10_000) {
      val fixture = Fixture()
      try {
        fixture.start().join()
        coVerify(atLeast = 3) { val _ = fixture.books.localBooks() }
        coVerify(exactly = 0) { val _ = fixture.books.all() }
        coVerify(atLeast = 2) { fixture.covers.scan(emptyList()) }
        assertNotNull(fixture.completedAt())
      } finally {
        fixture.close()
      }
    }
  }

  @Test
  fun cancelledParentKeepsSaveOutsideGateUntilImportCleanupFinishes(): Unit = runBlocking {
    withTimeout(20_000) {
      val fixture = Fixture()
      val entered = CompletableDeferred<Unit>()
      val cleaning = CompletableDeferred<Unit>()
      val release = CompletableDeferred<Unit>()
      val cleaned = AtomicBoolean(false)
      var save: Job? = null
      coEvery { fixture.scanner.scan(any(), any(), any(), any(), any()) } coAnswers {
        val _ = entered.complete(Unit)
        try {
          awaitCancellation()
        } finally {
          withContext(NonCancellable) {
            val _ = cleaning.complete(Unit)
            release.await()
            cleaned.set(true)
          }
        }
      }
      fixture.servers.beforeWrite = { assertTrue(cleaned.get(), "save published before import cleanup finished") }
      try {
        val scanning = fixture.start()
        entered.await()
        scanning.cancel()
        cleaning.await()
        save = launch(start = CoroutineStart.UNDISPATCHED) { fixture.save() }
        // UNDISTPATCHED save has run to its first suspension: the actual Library mutex.
        assertFalse(fixture.servers.written.isCompleted)
        assertFalse(scanning.isCompleted)
        val _ = release.complete(Unit)
        scanning.join()
        save.join()
        assertTrue(cleaned.get())
        assertTrue(fixture.servers.written.isCompleted)
        assertEquals("Renamed", fixture.servers.data.first().single().name)
        assertNull(fixture.completedAt())
        assertFalse(fixture.trigger.scannerActive.first())
      } finally {
        val _ = release.complete(Unit)
        withContext(NonCancellable) {
          fixture.close()
          save?.cancel()
          save?.join()
        }
      }
    }
  }

  @Test
  fun recoveryFailureDoesNotMarkCompletedOrPoisonSubsequentScan(): Unit = runBlocking {
    withTimeout(20_000) {
      val fixture = Fixture()
      val fail = AtomicBoolean(true)
      coEvery { fixture.migration.pending(any()) } coAnswers {
        if (fail.get()) throw IOException("recovery unavailable")
        emptyList()
      }
      try {
        fixture.start().join()
        assertNull(fixture.completedAt())
        assertFalse(fixture.trigger.scannerActive.first())
        coVerify(exactly = 0) { fixture.scanner.scan(any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { fixture.covers.scan(any()) }
        fail.set(false)
        // Ordinary retry must not be skipped by a failed scan's completion timestamp.
        fixture.start(restart = false).join()
        coVerify(exactly = 1) { fixture.scanner.scan(any(), any(), any(), any(), any()) }
        assertNotNull(fixture.completedAt())
      } finally {
        fixture.close()
      }
    }
  }

  @Test
  fun childImportFailureDoesNotMarkCompletedOrPoisonSubsequentScan(): Unit = runBlocking {
    withTimeout(20_000) {
      val fixture = Fixture()
      val fail = AtomicBoolean(true)
      coEvery { fixture.scanner.scan(any(), any(), any(), any(), any()) } coAnswers {
        if (fail.get()) throw IOException("import failed")
      }
      try {
        fixture.start().join()
        assertNull(fixture.completedAt())
        assertFalse(fixture.trigger.scannerActive.first())
        fail.set(false)
        fixture.start(restart = false).join()
        coVerify(exactly = 2) { fixture.scanner.scan(any(), any(), any(), any(), any()) }
        assertNotNull(fixture.completedAt())
      } finally {
        fixture.close()
      }
    }
  }

  private class Fixture {
    private val server = WebDavServer("nas", "Original", "https://nas.example.test/dav", "user", "cipher", false)
    val servers = Store(listOf(server))
    val migration = mockk<RemoteUrlMigration> {
      coEvery { pending(any()) } returns emptyList()
    }
    val scanner = mockk<MediaScanner>(relaxed = true)
    val covers = mockk<CoverScanner>(relaxed = true)
    private val gate = RemoteLibraryMutationGate()
    private val library: WebDavLibrary = WebDavLibrary::class.java.declaredConstructors
      .single { it.parameterCount == 8 }
      .apply { isAccessible = true }
      .newInstance(
        servers,
        Store(emptyList<WebDavBookSource>()),
        mockk<WebDavSecrets>(relaxed = true),
        mockk<WebDavClient>(relaxed = true),
        mockk<WebDavCredentialResolver>(relaxed = true),
        migration,
        Store<BookId?>(null),
        gate,
      ) as WebDavLibrary
    private val folders = mockk<AudiobookFolders> {
      coEvery { migrateLegacyFolders() } returns Unit
      every { snapshot() } returns flowOf(AudiobookFolderSnapshot(emptyMap(), emptyMap(), emptySet()))
    }
    private val remote = mockk<RemoteBookSources> {
      every { books() } returns flowOf(emptyList())
    }
    val books = mockk<BookRepository> {
      coEvery { localBooks() } returns emptyList()
    }
    val trigger = MediaScanTrigger(
      audiobookFolders = folders,
      remoteBookSources = remote,
      scanner = scanner,
      coverScanner = covers,
      bookRepo = books,
      scanProgressReporter = ScanProgressReporter(),
      analysisParallelismStore = Store(1),
      analysisSemaphore = Semaphore(7),
      webDavLibrary = library,
    )

    fun start(restart: Boolean = true): Job {
      trigger.scan(restartIfScanning = restart)
      return MediaScanTrigger::class.java.getDeclaredField("scanningJob")
        .apply { isAccessible = true }.get(trigger) as Job
    }

    fun completedAt(): Long? = MediaScanTrigger::class.java.getDeclaredField("lastScanCompletedAt")
      .apply { isAccessible = true }.get(trigger) as Long?

    suspend fun save() {
      library.saveServer("Renamed", server.baseUrl, server.username, null, false, server.id)
    }

    suspend fun close() {
      val scope = MediaScanTrigger::class.java.getDeclaredField("scope")
        .apply { isAccessible = true }.get(trigger) as CoroutineScope
      val job = scope.coroutineContext[Job]!!
      scope.cancel()
      job.join()
    }
  }

  private class Store<T>(initial: T) : DataStore<T> {
    private val state = MutableStateFlow(initial)
    override val data: Flow<T> = state
    val written = CompletableDeferred<Unit>()
    var beforeWrite: () -> Unit = {}
    override suspend fun updateData(transform: suspend (T) -> T): T {
      beforeWrite()
      val value = transform(state.value)
      state.value = value
      val _ = written.complete(Unit)
      return value
    }
  }
}
