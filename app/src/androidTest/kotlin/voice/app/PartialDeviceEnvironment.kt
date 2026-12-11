@file:Suppress("ktlint:standard:max-line-length")

package voice.app

import android.app.Application
import android.net.Uri
import androidx.room.Room
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import voice.core.common.PlaybackIoGate
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.folders.FolderType
import voice.core.data.repo.BookContentRepoImpl
import voice.core.data.repo.ChapterRepoImpl
import voice.core.data.repo.internals.AppDb
import voice.core.data.repo.internals.dao.BookContentDao
import voice.core.documentfile.FileBasedDocumentFactory
import voice.core.documentfile.FileBasedDocumentFile
import voice.core.scanner.DeviceHasStoragePermissionBug
import voice.core.scanner.ScanProgressReporter
import voice.core.webdav.MemoryDataStore
import voice.core.webdav.WebDavClient
import voice.core.webdav.WebDavCredentialResolver
import voice.core.webdav.WebDavSecrets
import voice.core.webdav.WebDavServer
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn

internal class PartialDeviceEnvironment(
  application: Application,
  root: File,
  private val lifecycle: BookshelfDeletionDeviceLifecycle,
  private val record: (String, String) -> Unit,
) {
  private val directory = File(root, "media").canonicalFile.also {
    assertEquals(root, it.parentFile)
    assertTrue(it.mkdir())
    lifecycle.retainPath("media", it.canonicalPath)
  }
  private val databaseFile = File(root, "fixture.db").canonicalFile.also {
    assertEquals(root, it.parentFile)
    assertFalse(it.exists())
    lifecycle.retainPath("room", it.canonicalPath)
  }
  private val databaseName = databaseFile.absolutePath
  private val roomJob = SupervisorJob().also { lifecycle.ownJob("partial-room-context", it) }
  private var roomOwnershipVerified = false
  val db: AppDb = lifecycle.construct("partial-room") {
    Room.databaseBuilder(application, AppDb::class.java, databaseName)
      .setQueryCoroutineContext(roomJob + Dispatchers.IO).build()
  }.also { database ->
    lifecycle.releaseAfterStop("room-close") {
      database.close()
      check(!database.isOpen)
    }
    lifecycle.checkBeforeRelease("room-context-ownership") { assertTrue(roomOwnershipVerified) }
  }
  val writes = CopyOnWriteArrayList<BookContent>()
  private val missingAtCommit = CopyOnWriteArrayList<ChapterId>()
  private val dao = db.bookContentDao()
  private val observedDao = object : BookContentDao by dao {
    override suspend fun insert(content: BookContent) {
      dao.insert(content)
      observe(content)
    }
    override suspend fun insertAll(contents: List<BookContent>) {
      dao.insertAll(contents)
      contents.forEach { observe(it) }
    }
    override suspend fun updateExisting(content: BookContent): Int {
      val rows = dao.updateExisting(content)
      if (rows > 0) observe(content)
      return rows
    }
  }
  val contents = BookContentRepoImpl(observedDao)
  private val chaptersRepo = ChapterRepoImpl(db.chapterDao())
  private val resolverJob = SupervisorJob().also { lifecycle.ownJob("partial-resolver-job", it) }
  private val resolverScope = CoroutineScope(resolverJob + Dispatchers.IO)
  private val workerJob = SupervisorJob().also { lifecycle.ownJob("partial-worker-job", it) }
  private val workerScope = CoroutineScope(workerJob + Dispatchers.IO)
  private val secrets = object : WebDavSecrets {
    override fun encrypt(plain: String): String = error("local fixture cannot encrypt credentials")
    override fun decrypt(encrypted: String): String? = error("local fixture cannot decrypt credentials")
  }
  private val resolver = lifecycle.construct("partial-resolver") {
    WebDavCredentialResolver(MemoryDataStore<List<WebDavServer>>(emptyList()), secrets, resolverScope)
  }
  private val client = WebDavClient()
  private val source = construct("voice.core.webdav.WebDavDataSourceFactory", resolver, client, application)
  private val visitors = listOf("StscVisitor", "MdhdVisitor", "SttsVisitor", "StcoVisitor", "ChplVisitor", "ChapVisitor", "HdlrVisitor", "IlstVisitor", "KeysVisitor", "TkhdVisitor").map {
    scanner("mp4.visitor.$it")
  }
  private val parser = scanner("mp4.Mp4BoxParser", *visitors.toTypedArray())
  private val mp4 = scanner("mp4.Mp4ChapterExtractor", parser, scanner("mp4.ChapterTrackProcessor"), source)
  private val matroska = scanner("matroska.MatroskaMetaDataExtractor\$Factory", application, source)
  private val analyzer = scanner("MediaAnalyzer", application, mp4, matroska, source)
  val reporter = ScanProgressReporter()
  private val gate = PlaybackIoGate()
  private val chapterParser = scanner("ChapterParser", chaptersRepo, analyzer, reporter, gate)
  private val bookParser = scanner("BookParser", contents, analyzer, FileBasedDocumentFactory)
  private val mediaScanner =
    scanner("MediaScanner", contents, chapterParser, bookParser, DeviceHasStoragePermissionBug(application), reporter, gate)
  val publications = mutableListOf<List<ChapterId>>()
  val missingAtPublication = mutableSetOf<ChapterId>()

  init {
    org.junit.Assert.assertSame(contents, field<Any>(mediaScanner, "contentRepo"))
    org.junit.Assert.assertSame(chapterParser, field<Any>(mediaScanner, "chapterParser"))
    org.junit.Assert.assertSame(bookParser, field<Any>(mediaScanner, "bookParser"))
    org.junit.Assert.assertSame(chaptersRepo, field<Any>(chapterParser, "chapterRepo"))
    lifecycle.checkBeforeRelease("no-http-client") {
      assertFalse(field<Lazy<*>>(client, "plainClient\$delegate").isInitialized())
      assertFalse(field<Lazy<*>>(client, "trustAllClient\$delegate").isInitialized())
    }
  }

  suspend fun work(block: suspend () -> Unit) {
    val task = workerScope.async {
      withTimeout(180_000) {
        verifyRoomOwnerAfterFirstDao()
        block()
      }
    }
    task.await()
  }

  private suspend fun verifyRoomOwnerAfterFirstDao() {
    assertTrue(db.bookContentDao().all().isEmpty())
    val getter = db.javaClass.methods.single {
      it.name.substringBefore('$') == "getCoroutineScope" && it.parameterCount == 0
    }.apply { isAccessible = true }
    val roomScope = requireNotNull(getter.invoke(db)) as CoroutineScope
    val actualJob = requireNotNull(roomScope.coroutineContext[Job])
    lifecycle.ownJob("partial-room-internal", actualJob)
    assertTrue(actualJob === roomJob || roomJob.children.any { it === actualJob })
    assertTrue(roomJob.isActive && actualJob.isActive)
    roomOwnershipVerified = true
  }

  fun audio(name: String): File = File(directory, name).canonicalFile.also {
    assertEquals(directory, it.parentFile)
    assertTrue(it.createNewFile())
    it.writeBytes(wav())
  }
  fun damage(file: File) {
    assertEquals(directory, file.canonicalFile.parentFile)
    val oldModified = file.lastModified()
    file.writeBytes(byteArrayOf(1, 2, 3))
    assertTrue(file.setLastModified(oldModified + 2_000L))
    assertEquals(3L, file.length())
  }
  fun restore(file: File) {
    assertEquals(directory, file.canonicalFile.parentFile)
    val failedModified = file.lastModified()
    file.writeBytes(wav())
    assertTrue(file.setLastModified(failedModified + 2_000L))
    assertEquals(16_044L, file.length())
  }
  fun chapterId(file: File): ChapterId = ChapterId(Uri.fromFile(file))
  suspend fun scan() {
    reporter.beginScan()
    val root = FileBasedDocumentFile(directory)
    val _ = invokeSuspend(mediaScanner, "scan", mapOf(FolderType.SingleFolder to listOf(root)), true, Semaphore(1), 1, true)
  }
  suspend fun book(): BookContent {
    val rows = db.bookContentDao().all()
    assertEquals(1, rows.size)
    return rows.single().also { assertEquals(BookId(Uri.fromFile(directory)), it.id) }
  }
  suspend fun parseObserving(): Any {
    val root = FileBasedDocumentFile(directory)
    val files = root.children()
    assertEquals(500, files.size)
    val progress: suspend (Any) -> Unit = { report ->
      val published = chapters(report)
      for (chapter in published) {
        val stored = db.chapterDao().chapter(chapter.id)
        if (stored == null) {
          missingAtPublication += chapter.id
        } else {
          assertEquals("published chapter equals physical Room row", chapter, stored)
        }
      }
      publications += published.map { it.id }
    }
    return requireNotNull(invokeSuspend(chapterParser, "parse", root, files, Semaphore(1), 1, false, progress))
  }
  suspend fun assertStored(expected: List<ChapterId>) {
    val rows = db.chapterDao().chapters(expected)
    assertEquals(expected.toSet(), rows.map { it.id }.toSet())
    assertEquals(expected.size, rows.size)
    assertTrue(rows.all { it.duration > 0L })
  }
  fun assertNoDanglingWrites(): Unit = assertTrue("no persisted book reference may be dangling", missingAtCommit.isEmpty())
  fun evidence(
    label: String,
    details: String,
  ): Unit = record(label, "database=$databaseName; $details")
  fun failed(result: Any): Int = result.javaClass.getMethod("getFailedChapters").invoke(result) as Int

  @Suppress("UNCHECKED_CAST")
  fun chapters(result: Any): List<Chapter> = result.javaClass.getMethod("getChapters").invoke(result) as List<Chapter>
  private suspend fun observe(content: BookContent) {
    val stored = db.bookContentDao().all().single { it.id == content.id }
    assertEquals(content, stored)
    assertTrue(writes.add(stored))
    for (id in stored.chapters) if (db.chapterDao().chapter(id) == null) assertTrue(missingAtCommit.add(id))
  }
  private fun wav(): ByteArray {
    val buffer = ByteBuffer.allocate(16_044).order(ByteOrder.LITTLE_ENDIAN)
    val _ = buffer.put("RIFF".toByteArray(Charsets.US_ASCII)).putInt(16_036)
      .put("WAVEfmt ".toByteArray(Charsets.US_ASCII)).putInt(16)
      .putShort(1.toShort()).putShort(1.toShort()).putInt(8_000).putInt(16_000)
      .putShort(2.toShort()).putShort(16.toShort()).put("data".toByteArray(Charsets.US_ASCII)).putInt(16_000)
    return buffer.array()
  }
  private fun scanner(
    name: String,
    vararg args: Any,
  ): Any = construct("voice.core.scanner.$name", *args)
  private fun construct(
    name: String,
    vararg args: Any,
  ): Any = try {
    Class.forName(name).declaredConstructors.single { !it.isSynthetic && it.parameterCount == args.size }
      .apply { isAccessible = true }.newInstance(*args)
  } catch (error: InvocationTargetException) {
    throw requireNotNull(error.cause)
  }

  @Suppress("UNCHECKED_CAST")
  private fun <T> field(
    instance: Any,
    name: String,
  ): T = instance.javaClass.getDeclaredField(name).run {
    isAccessible = true
    get(instance) as T
  }
  private suspend fun invokeSuspend(
    instance: Any,
    name: String,
    vararg args: Any,
  ): Any? = suspendCoroutineUninterceptedOrReturn { continuation ->
    try {
      instance.javaClass.declaredMethods.single { !it.isSynthetic && it.name == name && it.parameterCount == args.size + 1 }
        .apply { isAccessible = true }.invoke(instance, *args, continuation)
    } catch (error: InvocationTargetException) {
      throw requireNotNull(error.cause)
    }
  }
}
