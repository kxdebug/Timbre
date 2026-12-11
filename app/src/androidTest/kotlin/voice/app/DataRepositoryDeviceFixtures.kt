package voice.app

import android.app.Application
import androidx.datastore.core.DataStore
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.ThemeMode
import voice.core.data.backup.ShelfBackupContributor
import voice.core.data.repo.BookContentRepoImpl
import voice.core.data.repo.BookRepository
import voice.core.data.repo.BookRepositoryImpl
import voice.core.data.repo.BookmarkRepo
import voice.core.data.repo.ChapterRepoImpl
import voice.core.data.repo.internals.AppDb
import voice.core.data.repo.internals.dao.BookContentDao
import voice.core.data.repo.internals.dao.BookmarkDao
import java.io.Closeable
import java.io.File
import java.time.Instant
import java.util.concurrent.Executor
import kotlin.test.assertEquals
import kotlin.uuid.Uuid

internal class DataRepositoryDeviceFixtures(
  private val deletionLifecycle: BookshelfDeletionDeviceLifecycle? = null,
  decorateContentDao: (BookContentDao) -> BookContentDao = { it },
) : Closeable {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext.also {
    assertEquals(DataMigrationFixtures.VALIDATION_PACKAGE, it.packageName)
  }
  private val databaseName = "data-repository-validation-${Uuid.random()}.db".also {
    deletionLifecycle?.retainPath("room", context.getDatabasePath(it).canonicalPath)
  }
  private val directExecutor = Executor { it.run() }
  val db: AppDb = Room.databaseBuilder(context, AppDb::class.java, databaseName)
    .allowMainThreadQueries()
    .setQueryExecutor(directExecutor)
    .setTransactionExecutor(directExecutor)
    .build().also { database ->
      deletionLifecycle?.releaseAfterStop("room") { database.close() }
    }
  val contents = BookContentRepoImpl(decorateContentDao(db.bookContentDao()))
  val chapters = ChapterRepoImpl(db.chapterDao())
  val books = BookRepositoryImpl(chapters, contents)
  val bookmarks: BookmarkRepo = Class.forName("voice.core.data.repo.BookmarkRepoImpl")
    .getDeclaredConstructor(BookmarkDao::class.java, RoomDatabase::class.java)
    .newInstance(db.bookmarkDao(), db) as BookmarkRepo
  val contributor: ShelfBackupContributor = Class.forName("voice.core.data.backup.BookmarkBackupContributor")
    .getDeclaredConstructor(BookmarkRepo::class.java, BookRepository::class.java)
    .newInstance(bookmarks, books) as ShelfBackupContributor

  suspend fun putBook(
    id: String,
    chapterUris: List<String> = listOf("$id/1.mp3"),
    durationMs: Long = 60_000L,
    positionMs: Long = 0L,
    name: String = "Book",
  ): BookContent {
    val chapterRows = chapterUris.mapIndexed { index, uri ->
      Chapter(
        id = ChapterId(uri),
        name = "Chapter ${index + 1}",
        duration = durationMs,
        fileLastModified = Instant.EPOCH,
        fileSize = 1L,
        markData = emptyList(),
      )
    }
    chapters.putAll(chapterRows)
    val content = BookContent(
      id = BookId(id),
      playbackSpeed = 1F,
      skipSilence = false,
      isActive = true,
      lastPlayedAt = Instant.EPOCH,
      author = null,
      name = name,
      addedAt = Instant.EPOCH,
      chapters = chapterRows.map { it.id },
      currentChapter = chapterRows.first().id,
      positionInChapter = positionMs,
      cover = null,
      gain = 0F,
      genre = null,
      narrator = null,
      series = null,
      part = null,
    )
    contents.put(content)
    return content
  }

  override fun close() {
    check(deletionLifecycle == null) { "Close this deletion fixture through its lifecycle" }
    db.close()
  }
}

internal class DataStoreDeviceFixture {
  private val application = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
  private val factoryClass = Class.forName("voice.core.data.store.VoiceDataStoreFactory")
  private val factory = factoryClass.getDeclaredConstructor(Json::class.java, Application::class.java)
    .newInstance(Json.Default, application)
  private val name = "data-device-validation-${Uuid.random()}"
  val file = File(application.filesDir, "datastore/$name")

  init {
    assertEquals(DataMigrationFixtures.VALIDATION_PACKAGE, application.packageName)
    val parent = checkNotNull(file.parentFile)
    check(parent.isDirectory || parent.mkdirs())
  }

  @Suppress("UNCHECKED_CAST")
  private fun <T> create(
    serializer: KSerializer<T>,
    defaultValue: T,
  ): DataStore<T> {
    val method = factoryClass.declaredMethods.single {
      it.name.startsWith("create") && it.parameterCount == 4 && it.parameterTypes[0] == KSerializer::class.java
    }
    return method.invoke(factory, serializer, defaultValue, name, emptyList<Any>()) as DataStore<T>
  }

  fun boolean(): DataStore<Boolean> = create(Boolean.serializer(), false)
  fun theme(): DataStore<ThemeMode> = create(ThemeMode.serializer(), ThemeMode.FollowSystem)
}
