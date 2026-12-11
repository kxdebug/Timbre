package voice.app

import android.app.Application
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import voice.core.common.RemoteLibraryMutationGate
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Bookmark
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.repo.BookContentRepoImpl
import voice.core.data.repo.BookRepositoryImpl
import voice.core.data.repo.ChapterRepoImpl
import voice.core.data.repo.RemoteUrlMigration
import voice.core.data.repo.RemoteUrlMigrationImpl
import voice.core.data.repo.RemoteUrlMigrationIntent
import voice.core.data.repo.internals.AppDb
import voice.core.webdav.WebDavBookSource
import voice.core.webdav.WebDavClient
import voice.core.webdav.WebDavCredentialResolver
import voice.core.webdav.WebDavLibrary
import voice.core.webdav.WebDavSecrets
import voice.core.webdav.WebDavServer
import voice.features.bookOverview.collections.model.ShelfCollectionsState
import voice.features.bookOverview.collections.model.ShelfCollectionsStore
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** File-backed recovery checks; no network, process kill or UI claim. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class WebDavDurableStageRecoveryRegressionTest {
  @get:Rule val files = TemporaryFolder()

  @Test fun sourceFailureSurvivesRoomAndConfigurationReopen(): Unit = runBlocking { recover(Stage.SOURCE) }

  @Test fun currentFailureSurvivesRoomAndConfigurationReopen(): Unit = runBlocking { recover(Stage.CURRENT) }

  @Test fun serverFailureSurvivesRoomAndConfigurationReopen(): Unit = runBlocking { recover(Stage.SERVER) }

  @Test fun ackFailureSurvivesRoomAndConfigurationReopen(): Unit = runBlocking { recover(Stage.ACK) }

  @Test
  fun acknowledgementCommittedBeforeFailureNeedsNoReplayAfterReopen(): Unit = runBlocking {
    recover(Stage.ACK, after = true)
  }

  @Test
  fun orphanedOwnerRemainsPendingAndCannotRunStableLibraryBlock(): Unit = runBlocking {
    val fixture = Fixture(files.newFolder())
    var session = fixture.open()
    try {
      session.seed()
      session.fault.arm(Stage.SOURCE)
      assertSame(session.fault.failure, assertFailsWith<IOException> { session.save() })
      val intent = session.migration.pending().single()
      val _ = session.servers.updateData { emptyList() }
      session.close()
      session = fixture.open()
      assertEquals(listOf(intent), session.migration.pending())
      val sources = session.sources.data.first()
      val current = session.current.data.first()
      val shelf = fixture.shelf.state.first()
      var ran = false
      assertFailsWith<IllegalStateException> {
        session.library.withStableLibrary { ran = true }
      }
      assertFalse(ran)
      assertTrue(session.servers.data.first().isEmpty())
      assertEquals(listOf(intent), session.migration.pending())
      assertEquals(sources, session.sources.data.first())
      assertEquals(current, session.current.data.first())
      assertEquals(shelf, fixture.shelf.state.first())
      assertTrue(session.fault.events.isEmpty(), "orphan validation must precede config/ack mutations")
      session.assertRoomAtNewRoot()
    } finally {
      withContext(NonCancellable) { session.close() }
    }
  }

  private suspend fun recover(
    stage: Stage,
    after: Boolean = false,
  ) {
    val fixture = Fixture(files.newFolder())
    var session = fixture.open()
    try {
      session.seed()
      session.fault.arm(stage, after)
      assertSame(session.fault.failure, assertFailsWith<IOException> { session.save() })
      val pending = session.migration.pending()
      val ackAlreadyCommitted = stage == Stage.ACK && after
      assertEquals(if (ackAlreadyCommitted) 0 else 1, pending.size)
      if (!ackAlreadyCommitted) {
        assertEquals(ID, pending.single().ownerId)
        assertEquals(OLD, pending.single().oldPrefix)
        assertEquals(NEW, pending.single().newPrefix)
        assertEquals(targetServer(), Json.decodeFromString(WebDavServer.serializer(), pending.single().opaqueTargetConfig))
      }
      session.assertRoomAtNewRoot()
      // resume has already committed the actual shelf before any injected stage.
      fixture.assertShelfAtNewRoot()
      val index = Stage.entries.indexOf(stage)
      assertEquals(expectedSources(if (index > Stage.entries.indexOf(Stage.SOURCE)) NEW else OLD), session.sources.data.first())
      assertEquals(BookId("${if (index > Stage.entries.indexOf(Stage.CURRENT)) NEW else OLD}/book"), session.current.data.first())
      assertEquals(
        listOf(
          if (index >
            Stage.entries.indexOf(Stage.SERVER)
          ) {
            targetServer()
          } else {
            originalServer()
          },
        ),
        session.servers.data.first(),
      )
      assertEquals(
        Stage.entries.take(index + 1).map {
          "before:$it"
        } + if (after) listOf("after:$stage") else emptyList(),
        session.fault.events,
      )
      session.close()
      session = fixture.open()
      // New Room instance and new disk-backed config stores must see the exact durable intent.
      assertEquals(pending, session.migration.pending())
      session.assertRoomAtNewRoot()
      session.library.recoverPendingMigrations()
      session.assertAligned()
      if (ackAlreadyCommitted) {
        assertTrue(session.fault.events.isEmpty(), "empty durable journal must not replay an already committed acknowledgement")
      } else {
        assertEquals(Stage.entries.map { "before:$it" }, session.fault.events)
      }
      val events = session.fault.events.toList()
      session.library.recoverPendingMigrations()
      assertEquals(events, session.fault.events, "a second recovery must be a no-op")
      session.assertAligned()
    } finally {
      withContext(NonCancellable) { session.close() }
    }
  }

  private enum class Stage { SOURCE, CURRENT, SERVER, ACK }

  private class Fault {
    val failure = IOException("injected migration stage failure")
    val events = mutableListOf<String>()
    private var target: Stage? = null
    private var after = false
    fun arm(
      stage: Stage,
      after: Boolean = false,
    ) {
      target = stage
      this.after = after
      events.clear()
    }
    fun before(stage: Stage) {
      events += "before:$stage"
      if (target == stage && !after) {
        target = null
        throw failure
      }
    }
    fun after(stage: Stage) {
      if (target == stage && after) {
        events += "after:$stage"
        target = null
        throw failure
      }
    }
  }

  private inner class Fixture(val root: File) {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val shelfRoot = File(root, "shelf")

    // Keep one real shelf DataStore owner per path: its production constructor does not expose lifecycle shutdown.
    // Library, Room, repo caches and all three configuration DataStores are rebuilt; shelf persistence is checked on disk.
    val shelf = ShelfCollectionsStore(
      mockk<Application> {
        every { filesDir } returns shelfRoot
        every { contentResolver } returns app.contentResolver
      },
    )
    fun open() = Session(this)
    suspend fun assertShelfAtNewRoot() {
      val value = shelf.state.first()
      assertEquals(1, value.collections.size)
      assertEquals(mapOf("$NEW/book" to value.collections.single().id), value.bookFolders)
      val file = File(shelfRoot, "datastore/shelfCollections.json")
      assertEquals(value, Json.decodeFromString(ShelfCollectionsState.serializer(), file.readText()))
    }
  }

  private inner class Session(private val fixture: Fixture) {
    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.IO)
    private val db = Room.databaseBuilder(fixture.app, AppDb::class.java, File(fixture.root, "room.db").absolutePath)
      .allowMainThreadQueries().build()
    private val contents = BookContentRepoImpl(db.bookContentDao())
    private val chapters = ChapterRepoImpl(db.chapterDao())
    private val books = BookRepositoryImpl(chapters, contents)
    val fault = Fault()
    val servers = diskStore("servers.json", ListSerializer(WebDavServer.serializer()), emptyList(), Stage.SERVER)
    val sources = diskStore("sources.json", ListSerializer(WebDavBookSource.serializer()), emptyList(), Stage.SOURCE)
    private val currentStrings = diskStore("current.json", String.serializer().nullable, null, Stage.CURRENT)
    val current = object : DataStore<BookId?> {
      override val data: Flow<BookId?> = currentStrings.data.map { it?.let(::BookId) }
      override suspend fun updateData(transform: suspend (BookId?) -> BookId?): BookId? {
        return currentStrings.updateData { transform(it?.let(::BookId))?.value }?.let(::BookId)
      }
    }
    val migration = RemoteUrlMigrationImpl(db, books, fixture.shelf)
    private val injectedMigration = object : RemoteUrlMigration by migration {
      override suspend fun acknowledge(intent: RemoteUrlMigrationIntent) {
        fault.before(Stage.ACK)
        migration.acknowledge(intent)
        fault.after(Stage.ACK)
      }
    }
    val library = WebDavLibrary::class.java.declaredConstructors
      .single { it.parameterCount == 8 && it.parameterTypes[5] == RemoteUrlMigration::class.java }
      .apply { isAccessible = true }
      .newInstance(
        servers,
        sources,
        mockk<WebDavSecrets>(relaxed = true),
        mockk<WebDavClient>(relaxed = true),
        mockk<WebDavCredentialResolver>(relaxed = true),
        injectedMigration,
        current,
        RemoteLibraryMutationGate(),
      ) as WebDavLibrary
    private var closed = false

    private fun <T> diskStore(
      name: String,
      serializer: KSerializer<T>,
      default: T,
      stage: Stage,
    ): DataStore<T> {
      val delegate = DataStoreFactory.create(
        serializer = object : Serializer<T> {
          override val defaultValue: T = default
          override suspend fun readFrom(input: InputStream): T =
            Json.decodeFromString(serializer, input.readBytes().toString(Charsets.UTF_8))
          override suspend fun writeTo(
            t: T,
            output: OutputStream,
          ) {
            output.write(Json.encodeToString(serializer, t).toByteArray(Charsets.UTF_8))
          }
        },
        scope = scope,
        produceFile = { File(fixture.root, name) },
      )
      return object : DataStore<T> {
        override val data: Flow<T> = delegate.data
        override suspend fun updateData(transform: suspend (T) -> T): T {
          fault.before(stage)
          val result = delegate.updateData(transform)
          fault.after(stage)
          return result
        }
      }
    }

    suspend fun seed() {
      val _ = servers.updateData { listOf(originalServer()) }
      val _ = sources.updateData { expectedSources(OLD) }
      val _ = current.updateData { BookId("$OLD/book") }
      val chapter = Chapter(ChapterId("$OLD/book/1.mp3"), "Chapter", 60_000L, Instant.EPOCH, 100L, emptyList())
      db.chapterDao().insert(chapter)
      db.bookContentDao().insert(
        BookContent(
          id = BookId("$OLD/book"), playbackSpeed = 1.25F, skipSilence = true, isActive = true,
          lastPlayedAt = Instant.EPOCH, author = "Author", name = "Book", addedAt = Instant.EPOCH,
          chapters = listOf(chapter.id), currentChapter = chapter.id, positionInChapter = 42_000L,
          cover = null, gain = 0F, genre = null, narrator = null, series = null, part = null,
        ),
      )
      db.bookmarkDao().addBookmark(
        Bookmark(
          BookId("$OLD/book"),
          chapter.id,
          "Keep",
          12_345L,
          Instant.EPOCH,
          false,
          Bookmark.Id.random(),
        ),
      )
      fixture.shelf.importBooks("History", listOf(BookId("$OLD/book"))) { }
      val _ = books.all()
      fault.events.clear()
    }

    suspend fun save() {
      library.saveServer("Target DAV", NEW, "reader", null, false, ID)
    }

    suspend fun assertRoomAtNewRoot() {
      val content = db.bookContentDao().all().single()
      assertEquals(BookId("$NEW/book"), content.id)
      assertEquals(42_000L, content.positionInChapter)
      assertEquals(listOf(ChapterId("$NEW/book/1.mp3")), content.chapters)
      assertEquals(ChapterId("$NEW/book/1.mp3"), content.currentChapter)
      assertEquals(null, db.chapterDao().chapter(ChapterId("$OLD/book/1.mp3")))
      assertEquals(60_000L, assertNotNull(db.chapterDao().chapter(ChapterId("$NEW/book/1.mp3"))).duration)
      val bookmark = db.bookmarkDao().all().single()
      assertEquals(BookId("$NEW/book"), bookmark.bookId)
      assertEquals(ChapterId("$NEW/book/1.mp3"), bookmark.chapterId)
      assertEquals(12_345L, bookmark.time)
    }

    suspend fun assertAligned() {
      assertRoomAtNewRoot()
      fixture.assertShelfAtNewRoot()
      assertEquals(listOf(targetServer()), servers.data.first())
      assertEquals(expectedSources(NEW), sources.data.first())
      assertEquals(BookId("$NEW/book"), current.data.first())
      assertTrue(migration.pending().isEmpty())
      assertEquals(BookId("$NEW/book"), books.all().single().id)
    }

    suspend fun close() {
      if (closed) return
      closed = true
      try {
        withContext(NonCancellable) { job.cancelAndJoin() }
      } finally {
        db.close()
      }
    }
  }

  companion object {
    private const val ID = "nas"
    private const val OLD = "https://old.example.test/dav"
    private const val NEW = "https://new.example.test/dav"
    private fun originalServer() = WebDavServer(ID, "Original DAV", OLD, "reader", "cipher", false)
    private fun targetServer() = WebDavServer(ID, "Target DAV", NEW, "reader", "cipher", false)
    private fun expectedSources(root: String) = listOf(
      WebDavBookSource(
        ID,
        root,
        "Library",
        WebDavBookSource.Mode.LibraryRoot,
        lastExpandedUrls = listOf("$root/book"),
        excludedUrls = listOf("$root/excluded"),
      ),
    )
  }
}
