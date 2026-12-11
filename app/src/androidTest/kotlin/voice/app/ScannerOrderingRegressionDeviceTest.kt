package voice.app

import android.app.Application
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.common.PlaybackIoGate
import voice.core.data.Chapter
import voice.core.data.repo.ChapterRepoImpl
import voice.core.data.repo.internals.AppDb
import voice.core.documentfile.CachedDocumentFile
import voice.core.documentfile.RealCachedDocumentFileFactory
import voice.core.scanner.ScanProgressReporter
import voice.core.webdav.KeystoreWebDavSecrets
import voice.core.webdav.MemoryDataStore
import voice.core.webdav.WebDavClient
import voice.core.webdav.WebDavCredentialResolver
import voice.core.webdav.WebDavDataSourceFactory
import voice.core.webdav.WebDavServer
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.util.UUID
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn

@RunWith(AndroidJUnit4::class)
class ScannerOrderingRegressionDeviceTest {
  private lateinit var application: Application
  private lateinit var fixtures: ScannerDeviceFixtures
  private lateinit var scope: CoroutineScope
  private lateinit var resolver: WebDavCredentialResolver
  private lateinit var analyzer: Any
  private val runId = UUID.randomUUID().toString()

  @Before
  fun prepare() {
    application = ApplicationProvider.getApplicationContext()
    assertEquals(ScannerDeviceFixtures.VALIDATION_PACKAGE, application.packageName)
    InstrumentationRegistry.getInstrumentation().uiAutomation.dropShellPermissionIdentity()
    fixtures = ScannerDeviceFixtures(application)
    fixtures.configure()
    fixtures.grantRead()
    assertTrue(application.contentResolver.persistedUriPermissions.any { it.uri == fixtures.treeUri && it.isReadPermission })
    scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    resolver = WebDavCredentialResolver(MemoryDataStore<List<WebDavServer>>(emptyList()), KeystoreWebDavSecrets(), scope)
    val dataSource = WebDavDataSourceFactory::class.java.getDeclaredConstructor(
      WebDavCredentialResolver::class.java,
      WebDavClient::class.java,
      Application::class.java,
    ).apply { isAccessible = true }.newInstance(resolver, WebDavClient(), application)
    val visitors = listOf(
      "StscVisitor", "MdhdVisitor", "SttsVisitor", "StcoVisitor", "ChplVisitor",
      "ChapVisitor", "HdlrVisitor", "IlstVisitor", "KeysVisitor", "TkhdVisitor",
    ).map { construct("mp4.visitor.$it") }
    val boxParser = construct("mp4.Mp4BoxParser", *visitors.toTypedArray())
    val mp4Extractor = construct("mp4.Mp4ChapterExtractor", boxParser, construct("mp4.ChapterTrackProcessor"), dataSource)
    val matroskaFactory = construct("matroska.MatroskaMetaDataExtractor\$Factory", application, dataSource)
    analyzer = construct("MediaAnalyzer", application, mp4Extractor, matroskaFactory, dataSource)
  }

  @After
  fun reset() {
    try {
      if (::fixtures.isInitialized) {
        try {
          fixtures.configure()
        } finally {
          fixtures.revokeRead()
        }
      }
    } finally {
      if (::scope.isInitialized) scope.cancel()
    }
  }

  @Test
  fun SCN08_opaqueIdsDoNotOverrideDisplayNameOrder() = runBlocking(Dispatchers.IO) {
    withTimeout(30_000) {
      fixtures.configure(flat = true, ordering = true)
      val root = root()
      val files = root.children()
      assertEquals(listOf("10", "99"), files.map { documentId(it.uri) })
      assertEquals(listOf("Chapter 2.wav", "Chapter 1.wav"), files.map { it.name() })
      verifyParsedAndPersisted("opaque", root, files, listOf("99", "10"), listOf("Chapter 1", "Chapter 2"))
    }
  }

  @Test
  fun SCN08_nestedFoldersKeepDisplayPathOrder() = runBlocking(Dispatchers.IO) {
    withTimeout(30_000) {
      fixtures.configure(ordering = true)
      val root = root()
      val directories = root.children()
      assertEquals(listOf("CD 2", "CD 1"), directories.map { it.name() })
      assertEquals(listOf("100", "900"), directories.map { documentId(it.uri) })
      assertEquals(listOf("Chapter 1.wav", "Chapter 9.wav"), directories.flatMap { it.children() }.map { it.name() })
      // A global filename sort would yield 10,99; only CD 1/Chapter 9 then CD 2/Chapter 1 is correct.
      verifyParsedAndPersisted("nested", root, null, listOf("99", "10"), listOf("Chapter 9", "Chapter 1"))
    }
  }

  @Test
  fun control_orderingDisabledPreservesOriginalProviderAndParserInputs() = runBlocking(Dispatchers.IO) {
    withTimeout(30_000) {
      fixtures.configure(ordering = true)
      fixtures.configure()
      val nestedRoot = root()
      val directories = nestedRoot.children()
      assertEquals(listOf("CD 1", "CD 2"), directories.map { it.name() })
      assertEquals(listOf("900", "100"), directories.map { documentId(it.uri) })
      val nestedFiles = directories.flatMap { it.children() }
      assertEquals(listOf("99", "10"), nestedFiles.map { documentId(it.uri) })
      assertEquals(listOf("Chapter 1.wav", "Chapter 2.wav"), nestedFiles.map { it.name() })
      verifyParsedAndPersisted("control-nested", nestedRoot, null, listOf("99", "10"), listOf("Chapter 1", "Chapter 2"))

      fixtures.configure(flat = true, ordering = true)
      fixtures.configure(flat = true)
      val flatRoot = root()
      val files = flatRoot.children()
      assertEquals(listOf("99", "10"), files.map { documentId(it.uri) })
      assertEquals(listOf("Chapter 1.wav", "Chapter 2.wav"), files.map { it.name() })
      verifyParsedAndPersisted("control-flat", flatRoot, files, listOf("99", "10"), listOf("Chapter 1", "Chapter 2"))
    }
  }

  private fun root(): CachedDocumentFile = RealCachedDocumentFileFactory(application).create(fixtures.documentUri)

  private suspend fun verifyParsedAndPersisted(
    label: String,
    root: CachedDocumentFile,
    files: List<CachedDocumentFile>?,
    expectedIds: List<String>,
    expectedNames: List<String>,
  ) {
    val databaseName = "scanner-ordering-$runId-$label.db"
    val db = Room.databaseBuilder(application, AppDb::class.java, databaseName).build()
    val publications = mutableListOf<List<String>>()
    val result: List<Chapter>
    try {
      val parser = construct(
        "ChapterParser",
        ChapterRepoImpl(db.chapterDao()),
        analyzer,
        ScanProgressReporter(),
        PlaybackIoGate(),
      )
      val progress: suspend (Any) -> Unit = { snapshot ->
        val published = chapters(snapshot)
        val ids = published.map { documentId(Uri.parse(it.id.value)) }
        assertEquals("published display-order prefix", expectedIds.take(ids.size), ids)
        published.forEach { chapter ->
          assertEquals("published chapter must already be in Room", chapter, db.chapterDao().chapter(chapter.id))
        }
        publications += ids
      }
      val parsed = parse(parser, root, files, progress)
      assertEquals(0, parsed.javaClass.getMethod("getFailedChapters").invoke(parsed))
      result = chapters(parsed)
      assertEquals(expectedIds, result.map { documentId(Uri.parse(it.id.value)) })
      assertEquals(expectedNames, result.map { it.name })
      assertTrue("must publish parsed chapters", publications.isNotEmpty())
      assertEquals(expectedIds, publications.last())
      assertTrue("real WAV analysis must produce positive durations", result.all { it.duration > 0L })
      assertTrue("analysis must open provider audio", fixtures.status().getInt("openQueries") >= 2)
      assertEquals(0, fixtures.status().getInt("injectedFailures"))
    } finally {
      db.close()
    }

    val reopened = Room.databaseBuilder(application, AppDb::class.java, databaseName).build()
    try {
      // Bypass ChapterRepo's memory cache and re-open the physical database.
      result.forEach { chapter -> assertEquals("persisted chapter after reopen", chapter, reopened.chapterDao().chapter(chapter.id)) }
      val rows = reopened.chapterDao().chapters(result.map { it.id })
      assertEquals(2, rows.size)
    } finally {
      reopened.close()
    }
    val observation = "run=$runId; case=$label; database=$databaseName; expectedIds=$expectedIds; names=${result.map {
      it.name
    }}; durations=${result.map {
      it.duration
    }}; publications=$publications; reopenedRows=2; openQueries=${fixtures.status().getInt("openQueries")}; injectedFailures=0"
    Log.i("AuditScanner", "SCN-08: $observation")
    val directory = File(application.filesDir, "audit-evidence").apply { mkdirs() }
    assertEquals(application.filesDir.canonicalFile, directory.canonicalFile.parentFile)
    File(directory, "SCN-08-$runId-$label.txt").writeText(observation)
  }

  private suspend fun parse(
    parser: Any,
    root: CachedDocumentFile,
    files: List<CachedDocumentFile>?,
    progress: suspend (Any) -> Unit,
  ): Any = suspendCoroutineUninterceptedOrReturn { continuation ->
    val method = parser.javaClass.declaredMethods.single {
      it.name == "parse" && it.parameterCount == if (files == null) 3 else 7
    }.apply { isAccessible = true }
    try {
      if (files == null) {
        method.invoke(parser, root, progress, continuation)
      } else {
        method.invoke(parser, root, files, Semaphore(1), 1, false, progress, continuation)
      }
    } catch (failure: InvocationTargetException) {
      throw requireNotNull(failure.cause)
    }
  }

  @Suppress("UNCHECKED_CAST")
  private fun chapters(result: Any): List<Chapter> = result.javaClass.getMethod("getChapters").invoke(result) as List<Chapter>

  private fun documentId(uri: Uri): String = DocumentsContract.getDocumentId(uri)

  private fun construct(
    name: String,
    vararg arguments: Any,
  ): Any {
    val constructor = Class.forName("voice.core.scanner.$name").declaredConstructors.single {
      !it.isSynthetic && it.parameterCount == arguments.size
    }.apply { isAccessible = true }
    return try {
      constructor.newInstance(*arguments)
    } catch (failure: InvocationTargetException) {
      throw requireNotNull(failure.cause)
    }
  }
}
