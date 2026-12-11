package voice.app

import android.app.Application
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.json.Json
import voice.core.common.RemoteLibraryMutationGate
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Bookmark
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.backup.BackupBookSelection
import voice.core.data.backup.ShelfBackupContribution
import voice.core.data.folders.ShelfFolderImporter
import voice.core.data.repo.BookContentRepoImpl
import voice.core.data.repo.BookRepository
import voice.core.data.repo.BookRepositoryImpl
import voice.core.data.repo.ChapterRepoImpl
import voice.core.data.repo.RemoteUrlMigration
import voice.core.data.repo.RemoteUrlMigrationImpl
import voice.core.data.repo.internals.AppDb
import voice.core.webdav.KeystoreWebDavSecrets
import voice.core.webdav.WebDavBookSource
import voice.core.webdav.WebDavClient
import voice.core.webdav.WebDavCredentialResolver
import voice.core.webdav.WebDavGraph
import voice.core.webdav.WebDavLibrary
import voice.core.webdav.WebDavSecrets
import voice.core.webdav.WebDavServer
import voice.core.webdav.WebDavStoreFactory
import voice.features.bookOverview.collections.model.ShelfCollectionsBackupGraph
import voice.features.bookOverview.collections.model.ShelfCollectionsStore
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.util.UUID
import kotlin.uuid.Uuid

private class BookshelfMigrationApplication(
  owner: Application,
  root: File,
) : Application() {
  private val isolatedFiles = File(root, "files").apply { check(mkdirs() || isDirectory) }
  private val isolatedCache = File(root, "cache").apply { check(mkdirs() || isDirectory) }

  init {
    attachBaseContext(owner)
  }

  override fun getApplicationContext(): Context = this
  override fun getFilesDir(): File = isolatedFiles
  override fun getCacheDir(): File = isolatedCache
}

internal data class BookshelfMigrationRoomState(
  val contents: List<BookContent>,
  val chapters: List<Chapter>,
  val bookmarks: List<Bookmark>,
)

internal class BookshelfRemoteMigrationFixtures(
  owner: Application,
  val root: File,
) : AutoCloseable {
  init {
    check(owner.packageName == VALIDATION_PACKAGE)
    check(root.isDirectory)
  }

  private val application = BookshelfMigrationApplication(owner, root)
  private val fixtureJob = SupervisorJob()
  private val scope = CoroutineScope(fixtureJob + Dispatchers.IO)
  private val databaseName = "bookshelf-migration-${UUID.randomUUID()}.db"
  val databaseFile: File = owner.getDatabasePath(databaseName)
  val db: AppDb = Room.databaseBuilder(owner, AppDb::class.java, databaseName).build()
  private val chapters = ChapterRepoImpl(db.chapterDao())
  private val contents = BookContentRepoImpl(db.bookContentDao())
  val books = BookRepositoryImpl(chapters, contents)
  val collections = ShelfCollectionsStore(application)
  private val secrets = KeystoreWebDavSecrets()
  private val client = WebDavClient()
  private val graph = object : WebDavGraph {}
  private val factory = WebDavStoreFactory(application)
  val servers = graph.webDavServersStore(factory)
  val sources = graph.webDavBookSourcesStore(factory)
  val currentBook: DataStore<BookId?> = DataStoreFactory.create(
    serializer = object : Serializer<BookId?> {
      override val defaultValue: BookId? = null
      override suspend fun readFrom(input: InputStream): BookId? =
        Json.decodeFromString(BookId.serializer().nullable, input.readBytes().decodeToString())

      override suspend fun writeTo(
        t: BookId?,
        output: OutputStream,
      ) {
        output.write(Json.encodeToString(BookId.serializer().nullable, t).toByteArray())
      }
    },
    scope = scope,
    produceFile = { File(application.filesDir, "datastore/currentBook.json") },
  )
  private val resolver = WebDavCredentialResolver(servers, secrets, scope)
  private val migration: RemoteUrlMigration = try {
    RemoteUrlMigrationImpl::class.java.getDeclaredConstructor(
      RoomDatabase::class.java,
      BookRepository::class.java,
      ShelfFolderImporter::class.java,
    ).newInstance(db, books, collections)
  } catch (_: NoSuchMethodException) {
    RemoteUrlMigrationImpl::class.java.getDeclaredConstructor(
      RoomDatabase::class.java,
      BookRepository::class.java,
    ).newInstance(db, books)
  }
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
    currentBook,
    RemoteLibraryMutationGate(),
  )
  private val contributor = object : ShelfCollectionsBackupGraph {}.shelfCollectionsBackupContributor(collections)
  val oldBook = BookId("$OLD_BASE/library/book")
  val newBook = BookId("$NEW_BASE/library/book")
  val originalServer = WebDavServer(
    id = "bsh02-device-server",
    name = "BSH02 synthetic server",
    baseUrl = OLD_BASE,
    username = "synthetic-bsh02-user",
    encryptedPassword = secrets.encrypt("synthetic-bsh02-password"),
  )

  suspend fun seed(): String {
    val _ = servers.updateData { listOf(originalServer) }
    val _ = sources.updateData {
      listOf(
        WebDavBookSource(
          serverId = originalServer.id,
          url = "$OLD_BASE/library",
          displayName = "History",
          mode = WebDavBookSource.Mode.LibraryRoot,
          lastExpandedUrls = listOf(oldBook.value),
        ),
      )
    }
    val _ = currentBook.updateData { oldBook }
    putBook(oldBook, "Original history book", POSITION)
    collections.importBooks("History", listOf(oldBook)) {}
    return collections.state.first().collections.single().id
  }

  suspend fun putConflictingDestination() {
    putBook(newBook, "Existing destination book", 7_000L)
    collections.importBooks("Destination", listOf(newBook)) {}
  }

  private suspend fun putBook(
    id: BookId,
    name: String,
    position: Long,
  ) {
    val rows = listOf("01.mp3", "02.mp3").mapIndexed { index, file ->
      Chapter(
        id = ChapterId("${id.value}/$file"),
        name = "Chapter ${index + 1}",
        duration = 60_000L,
        fileLastModified = Instant.EPOCH,
        fileSize = 1_024L,
        markData = emptyList(),
      )
    }
    chapters.putAll(rows)
    contents.put(
      BookContent(
        id = id,
        playbackSpeed = 1.25F,
        skipSilence = true,
        isActive = true,
        lastPlayedAt = Instant.ofEpochSecond(10),
        author = "Synthetic author",
        name = name,
        addedAt = Instant.EPOCH,
        chapters = rows.map { it.id },
        currentChapter = rows.last().id,
        positionInChapter = position,
        cover = null,
        gain = 0F,
        genre = null,
        narrator = null,
        series = null,
        part = null,
      ),
    )
    db.bookmarkDao().addBookmark(
      Bookmark(
        bookId = id,
        chapterId = rows.last().id,
        title = "$name bookmark",
        time = 12_345L,
        addedAt = Instant.EPOCH,
        setBySleepTimer = false,
        id = Bookmark.Id(Uuid.random()),
      ),
    )
  }

  suspend fun saveAddress(baseUrl: String) {
    library.saveServer(
      name = originalServer.name,
      baseUrl = baseUrl,
      username = originalServer.username,
      password = null,
      trustAllCertificates = false,
      existingId = originalServer.id,
    )
  }

  suspend fun backup(): ShelfBackupContribution = contributor.save(
    selection = BackupBookSelection.All,
    bookIds = books.all().mapTo(linkedSetOf()) { it.id.value },
  )

  suspend fun roomState(): BookshelfMigrationRoomState {
    val rows = db.bookContentDao().all().sortedBy { it.id.value }
    val chapterRows = rows.flatMap { it.chapters }.distinct().sortedBy { it.value }
      .map { checkNotNull(db.chapterDao().chapter(it)) }
    return BookshelfMigrationRoomState(
      contents = rows,
      chapters = chapterRows,
      bookmarks = db.bookmarkDao().all().sortedBy { it.bookId.value },
    )
  }

  override fun close() {
    runBlocking(Dispatchers.IO) { fixtureJob.cancelAndJoin() }
    db.close()
  }

  companion object {
    const val VALIDATION_PACKAGE = "app.timbre.audiobook.validation"
    const val OLD_BASE = "https://old-bsh02.example.test/dav"
    const val NEW_BASE = "https://new-bsh02.example.test/archive"
    const val POSITION = 42_000L
  }
}
