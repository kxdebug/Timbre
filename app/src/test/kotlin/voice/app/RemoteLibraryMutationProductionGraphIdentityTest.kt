package voice.app

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.createGraphFactory
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import voice.app.di.AppGraph
import voice.core.common.RemoteLibraryMutationGate
import voice.core.data.repo.RemoteLibraryMutationCoordinator
import voice.core.data.repo.internals.AppDb
import voice.core.scanner.MediaScanTrigger
import voice.core.webdav.WebDavCredentialResolver
import voice.core.webdav.WebDavLibrary
import voice.features.bookOverview.di.BookOverviewGraph
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

// Same AppScope contribution discovery as ProductionAppGraph and the existing device TestGraph.
// Only Application is supplied; no alias, excludes, replacement binding or hand-built consumer.
@Suppress("SUSPICIOUS_UNUSED_MULTIBINDING")
@SingleIn(AppScope::class)
@DependencyGraph(scope = AppScope::class)
interface RemoteLibraryMutationIdentityGraph :
  AppGraph,
  BookOverviewGraph.Factory.Provider {
  val coordinator: RemoteLibraryMutationCoordinator
  val webDavLibrary: WebDavLibrary
  val mutationGate: RemoteLibraryMutationGate
  val mediaScanTrigger: MediaScanTrigger
  val credentialResolver: WebDavCredentialResolver
  val database: AppDb

  @DependencyGraph.Factory
  interface Factory {
    fun create(@Provides application: Application): RemoteLibraryMutationIdentityGraph
  }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
class RemoteLibraryMutationProductionGraphIdentityTest {
  @Test
  fun deletionAndScanningUseTheContributedLibraryAndItsSingleMutationGate() = runTest {
    val application = ApplicationProvider.getApplicationContext<Application>()
    assertEquals(Application::class.java, application.javaClass)
    val sandbox = File(application.applicationInfo.dataDir).canonicalFile.toPath()
    val temporaryRoot = File(checkNotNull(System.getProperty("java.io.tmpdir"))).canonicalFile.toPath()
    assertTrue(sandbox.startsWith(temporaryRoot), "Require Robolectric's host temporary sandbox")
    assertTrue(application.filesDir.canonicalFile.toPath().startsWith(sandbox))
    assertTrue(application.cacheDir.canonicalFile.toPath().startsWith(sandbox))
    assertTrue(application.databaseList().isEmpty(), "Require an empty host database sandbox")
    assertFalse(File(application.filesDir, "datastore").exists(), "Never reuse a populated shelf")

    val capturedScopes = ConcurrentLinkedQueue<CoroutineScope>()
    val constructionThread = Thread.currentThread()
    val capturing = AtomicBoolean(false)
    var database: AppDb? = null
    Dispatchers.setMain(StandardTestDispatcher(testScheduler))
    try {
      // A lifecycle-only spy: every scope and every DI binding remains the real implementation.
      // Observation is confined to synchronous graph construction on this test thread.
      mockkStatic("kotlinx.coroutines.CoroutineScopeKt")
      every { CoroutineScope(any()) } answers {
        callOriginal().also { scope ->
          if (capturing.get() && Thread.currentThread() === constructionThread) {
            val _ = capturedScopes.add(scope)
          }
        }
      }

      capturing.set(true)
      val graph = createGraphFactory<RemoteLibraryMutationIdentityGraph.Factory>().create(application)
      val appDb = graph.database
      database = appDb

      // Resolve this constructor separately: its sole MainScope child is the server collector.
      // AndroidModule.coroutineScope is unscoped, so a new graph scope getter cannot clean it up.
      val scopesBeforeResolver = capturedScopes.toList()
      val resolver = graph.credentialResolver
      val resolverMainScopes = capturedScopes.filter { scope ->
        scopesBeforeResolver.none { it === scope } &&
          scope.coroutineContext[ContinuationInterceptor] === Dispatchers.Main.immediate
      }
      assertEquals(1, resolverMainScopes.size, "Capture the real resolver's injected MainScope")
      val resolverJob = checkNotNull(resolverMainScopes.single().coroutineContext[Job])
      assertEquals(1, resolverJob.children.count(), "The resolver collector must belong to that scope")

      val library = graph.webDavLibrary
      val coordinator = graph.coordinator
      val scanner = graph.mediaScanTrigger
      val overview = graph.bookOverviewGraphProviderFactory.create()
      val deletion = overview.deleteBookViewModel
      capturing.set(false)

      assertSame(library, coordinator, "Production @ContributesBinding must alias the scoped WebDavLibrary")
      assertSame(graph.mutationGate, field<RemoteLibraryMutationGate>(library, "mutationGate"))
      assertSame(coordinator, field<RemoteLibraryMutationCoordinator>(deletion, "remoteLibraryMutationCoordinator"))
      assertSame(library, field<WebDavLibrary>(scanner, "webDavLibrary"))
      assertSame(scanner, field<MediaScanTrigger>(deletion, "mediaScanTrigger"))
      assertSame(resolver, field<WebDavCredentialResolver>(library, "resolver"))
      assertSame(deletion, overview.deleteBookViewModel, "Use the production BookOverviewScope instance")

      // Fail loudly if static interception stops observing the production constructor scopes.
      // The deletion flow now talks to the source service directly instead of the
      // old cache manager, so the owned scopes are read from that shape.
      val service = graph.onlineSourceService
      val catalog = graph.onlinePlaybackCatalog
      assertSame(service, field<Any>(deletion, "onlineSourceService"))
      val ownedScopes = listOf(
        field<CoroutineScope>(deletion, "scope"),
        field<CoroutineScope>(scanner, "scope"),
        field<CoroutineScope>(service, "coverScope"),
        field<CoroutineScope>(catalog, "persistenceScope"),
      )
      ownedScopes.forEach { owned ->
        assertTrue(capturedScopes.any { it === owned }, "Every constructed owner scope must be recorded")
      }
      assertTrue(capturedScopes.isNotEmpty())
      assertFalse(appDb.isOpen, "Identity resolution must not run recovery, scanning or shelf queries")
      assertFalse(File(application.cacheDir, "webdav_cache").exists(), "Never open a playback cache")
    } finally {
      capturing.set(false)
      try {
        withContext(NonCancellable) {
          val jobs = capturedScopes.mapNotNull { it.coroutineContext[Job] }.distinct()
          jobs.forEach { it.cancel() }
          runCurrent()
          withContext(Dispatchers.Default) {
            withTimeout(10_000) { jobs.joinAll() }
          }
          assertTrue(jobs.all { it.isCompleted }, "No captured constructor coroutine may escape the test")
        }
      } finally {
        try {
          database?.close()
        } finally {
          try {
            unmockkStatic("kotlinx.coroutines.CoroutineScopeKt")
          } finally {
            Dispatchers.resetMain()
          }
        }
      }
    }
  }

  private inline fun <reified T> field(
    owner: Any,
    name: String,
  ): T = owner.javaClass.getDeclaredField(name).run {
    isAccessible = true
    get(owner) as T
  }
}
