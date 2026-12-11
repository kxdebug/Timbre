package voice.app

import android.app.Application
import androidx.datastore.core.DataStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import voice.core.common.RemoteLibraryMutationGate
import voice.core.data.Book
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Bookmark
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.folders.ShelfFolderImporter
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
import voice.features.bookOverview.collections.model.ShelfCollection
import voice.features.bookOverview.collections.model.ShelfCollectionsState
import voice.features.bookOverview.collections.model.ShelfCollectionsStore
import java.io.File
import java.io.IOException
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertSame

/** Real library, Room/repository caches and disk shelf; no network or UI rendering. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class WebDavRetargetAfterShelfFailureRegressionTest {
  @get:Rule
  val files = TemporaryFolder()

  @Test
  fun directChangeFromTheOriginalRootToTheThirdRootKeepsEveryStoreAligned() = runTest {
    Fixture(files.newFolder()).use { fixture ->
      fixture.seed()
      assertEquals(fixture.expected(OLD, OLD, OLD), fixture.snapshot())

      fixture.save(THIRD)

      assertEquals(fixture.expected(THIRD, THIRD, THIRD), fixture.snapshot())
    }
  }

  @Test
  fun retryingTheSameTargetAfterShelfFailureFinishesTheCommittedRoomMigration() = runTest {
    Fixture(files.newFolder()).use { fixture ->
      fixture.seed()
      fixture.interruptAfterRoomCommit()

      fixture.save(SECOND)

      assertEquals(fixture.expected(SECOND, SECOND, SECOND), fixture.snapshot())
    }
  }

  @Test
  fun changingToAThirdTargetAfterShelfFailureMustNotLeaveRoomAndCachesAtTheSecondTarget() = runTest {
    Fixture(files.newFolder()).use { fixture ->
      fixture.seed()
      fixture.interruptAfterRoomCommit()

      fixture.save(THIRD)

      val actual = fixture.snapshot()
      assertEquals(
        fixture.expected(THIRD, THIRD, THIRD),
        actual,
        "A successful retarget must align committed Room rows, warmed repository caches, shelf membership, registration and current book; second-target rows must not be stranded: $actual",
      )
    }
  }

  private class Fixture(private val root: File) : AutoCloseable {
    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val db = Room.inMemoryDatabaseBuilder(application, AppDb::class.java).allowMainThreadQueries().build()
    private val contents = BookContentRepoImpl(db.bookContentDao())
    private val chapters = ChapterRepoImpl(db.chapterDao())
    private val books = BookRepositoryImpl(chapters, contents)
    private val primary = book(OLD, 42_000)
    private val control = book(CONTROL, 7_000)
    private val bookmark = Bookmark(
      bookId = primary.id,
      chapterId = primary.content.currentChapter,
      title = "Keep bookmark and progress",
      time = 12_345,
      addedAt = Instant.EPOCH,
      setBySleepTimer = false,
      id = Bookmark.Id.random(),
    )
    private val originalSource = WebDavBookSource(
      serverId = SERVER_ID,
      url = OLD,
      displayName = "Retarget library",
      mode = WebDavBookSource.Mode.LibraryRoot,
      lastExpandedUrls = listOf(primary.id.value),
      excludedUrls = listOf("$OLD/excluded"),
    )
    private val servers = RetargetMemoryStore(
      listOf(WebDavServer(SERVER_ID, "Retarget DAV", OLD, "synthetic-reader", "synthetic-ciphertext")),
    )
    private val sources = RetargetMemoryStore(listOf(originalSource))
    private val current = RetargetMemoryStore<BookId?>(primary.id)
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
    private val failingShelf = FailOneShelfMigration(shelf)
    private val resolverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val secrets = object : WebDavSecrets {
      override fun encrypt(plain: String): String = error("The test keeps the existing password")
      override fun decrypt(encrypted: String): String = "synthetic-password"
    }
    private val resolver = WebDavCredentialResolver(servers, secrets, resolverScope)
    private val library = WebDavLibrary::class.java.declaredConstructors
      .single { it.parameterCount == 8 && it.parameterTypes[5] == RemoteUrlMigration::class.java }
      .apply { isAccessible = true }
      .newInstance(
        servers,
        sources,
        secrets,
        WebDavClient(),
        resolver,
        RemoteUrlMigrationImpl(db, books, failingShelf),
        current,
        RemoteLibraryMutationGate(),
      ) as WebDavLibrary

    suspend fun seed() {
      check(assertNotNull(shelfFile.parentFile).mkdirs())
      shelfFile.writeText(Json.encodeToString(ShelfCollectionsState.serializer(), initialShelf))
      for (book in listOf(primary, control)) {
        db.chapterDao().insert(book.chapters.single())
        db.bookContentDao().insert(book.content)
      }
      db.bookmarkDao().addBookmark(bookmark)
      // Prime positive and negative content/chapter/assembled-book cache entries before the raw SQL rewrite.
      assertEquals(expected(OLD, OLD, OLD), snapshot())
    }

    suspend fun interruptAfterRoomCommit() {
      failingShelf.failNext = true
      assertSame(failingShelf.failure, assertFailsWith<IOException> { save(SECOND) })
      assertEquals(listOf(OLD to SECOND), failingShelf.calls)
      assertEquals(
        expected(SECOND, OLD, OLD),
        snapshot(),
        "Prerequisite: Room and repository caches committed B, while shelf/configuration/registration/current book still describe A",
      )
    }

    suspend fun save(target: String) {
      library.saveServer("Retarget DAV", target, "synthetic-reader", null, false, SERVER_ID)
    }

    suspend fun snapshot(): Snapshot {
      val candidates = listOf(OLD, SECOND, THIRD, CONTROL)
      val rawChapterIds = db.openHelper.readableDatabase.query("SELECT id FROM chapters2").use { cursor ->
        buildList {
          while (cursor.moveToNext()) add(ChapterId(cursor.getString(0)))
        }
      }
      val rawChapters = rawChapterIds.map { assertNotNull(db.chapterDao().chapter(it)) }.toSet()
      return Snapshot(
        serverRoot = assertNotNull(library.server(SERVER_ID)).baseUrl,
        sources = sources.data.first(),
        currentBook = current.data.first(),
        roomContents = db.bookContentDao().all().toSet(),
        roomChapters = rawChapters,
        roomBookmarks = db.bookmarkDao().all().toSet(),
        cachedContents = contents.all().toSet(),
        cachedChapters = candidates.associate { chapterId(it) to chapters.get(chapterId(it)) },
        cachedBooks = candidates.associate { bookId(it) to books.get(bookId(it)) },
        shelf = shelf.state.first(),
        persistedShelf = Json.decodeFromString(ShelfCollectionsState.serializer(), shelfFile.readText()),
      )
    }

    fun expected(
      roomRoot: String,
      publishedRoot: String,
      shelfRoot: String,
    ): Snapshot {
      val moved = primary.copy(
        content = primary.content.copy(id = bookId(roomRoot), chapters = listOf(chapterId(roomRoot)), currentChapter = chapterId(roomRoot)),
        chapters = listOf(primary.chapters.single().copy(id = chapterId(roomRoot))),
      )
      val expectedBooks = listOf(moved, control).associateBy { it.id }
      val expectedChapters = listOf(moved, control).flatMap { it.chapters }.associateBy { it.id }
      val expectedShelf = initialShelf.copy(bookFolders = mapOf(bookId(shelfRoot).value to FOLDER_ID, control.id.value to FOLDER_ID))
      return Snapshot(
        serverRoot = publishedRoot,
        sources = listOf(
          originalSource.copy(
            url = publishedRoot,
            lastExpandedUrls = listOf(bookId(publishedRoot).value),
            excludedUrls = listOf("$publishedRoot/excluded"),
          ),
        ),
        currentBook = bookId(publishedRoot),
        roomContents = expectedBooks.values.map { it.content }.toSet(),
        roomChapters = expectedChapters.values.toSet(),
        roomBookmarks = setOf(bookmark.copy(bookId = moved.id, chapterId = moved.content.currentChapter)),
        cachedContents = expectedBooks.values.map { it.content }.toSet(),
        cachedChapters = listOf(OLD, SECOND, THIRD, CONTROL).associate { chapterId(it) to expectedChapters[chapterId(it)] },
        cachedBooks = listOf(OLD, SECOND, THIRD, CONTROL).associate { bookId(it) to expectedBooks[bookId(it)] },
        shelf = expectedShelf,
        persistedShelf = expectedShelf,
      )
    }

    override fun close() {
      try {
        runBlocking {
          resolverScope.coroutineContext[Job]?.cancelAndJoin()
        }
      } finally {
        db.close()
      }
    }
  }

  private class FailOneShelfMigration(private val actual: ShelfCollectionsStore) : ShelfFolderImporter {
    val failure = IOException("Synthetic shelf persistence failure after the actual Room commit")
    val calls = mutableListOf<Pair<String, String>>()
    var failNext = false

    override suspend fun importBooks(
      folderName: String,
      bookIds: Collection<BookId>,
      registerSource: suspend () -> Unit,
    ): Unit = error("Unused")
    override suspend fun forgetBooks(bookIds: Collection<BookId>): Unit = error("Unused")

    override suspend fun migrateRemoteUrls(
      oldPrefix: String,
      newPrefix: String,
    ) {
      calls += oldPrefix to newPrefix
      if (failNext) {
        failNext = false
        throw failure
      }
      actual.migrateRemoteUrls(oldPrefix, newPrefix)
    }
  }

  private data class Snapshot(
    val serverRoot: String,
    val sources: List<WebDavBookSource>,
    val currentBook: BookId?,
    val roomContents: Set<BookContent>,
    val roomChapters: Set<Chapter>,
    val roomBookmarks: Set<Bookmark>,
    val cachedContents: Set<BookContent>,
    val cachedChapters: Map<ChapterId, Chapter?>,
    val cachedBooks: Map<BookId, Book?>,
    val shelf: ShelfCollectionsState,
    val persistedShelf: ShelfCollectionsState,
  )

  private class RetargetMemoryStore<T>(initial: T) : DataStore<T> {
    private val mutex = Mutex()
    private val state = MutableStateFlow(initial)
    override val data: Flow<T> = state
    override suspend fun updateData(transform: suspend (T) -> T): T = mutex.withLock {
      transform(state.value).also { state.value = it }
    }
  }

  private companion object {
    const val OLD = "https://original.example.test/dav"
    const val SECOND = "https://second.example.test/library"
    const val THIRD = "https://third.example.test/alternate"
    const val CONTROL = "https://unrelated.example.test/control"
    const val SERVER_ID = "retarget-synthetic-server"
    const val FOLDER_ID = "retarget-history"

    fun bookId(root: String): BookId = BookId("$root/book")
    fun chapterId(root: String): ChapterId = ChapterId("$root/book/01.mp3")

    fun book(
      root: String,
      position: Long,
    ): Book = Book(
      content = BookContent(
        id = bookId(root), playbackSpeed = 1.25F, skipSilence = false, isActive = true,
        lastPlayedAt = Instant.ofEpochSecond(10), author = "Synthetic author", name = "Retarget book",
        addedAt = Instant.EPOCH, chapters = listOf(chapterId(root)), currentChapter = chapterId(root),
        positionInChapter = position, cover = null, gain = 0F, genre = null, narrator = null, series = null, part = null,
      ),
      chapters = listOf(Chapter(chapterId(root), "Chapter one", 60_000, Instant.EPOCH, 4, emptyList())),
    )
  }
}
