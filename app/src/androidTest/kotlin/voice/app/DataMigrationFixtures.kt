package voice.app

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.createGraph
import voice.core.data.repo.internals.AppDb
import java.io.File
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

@Suppress("SUSPICIOUS_UNUSED_MULTIBINDING")
@SingleIn(AppScope::class)
@DependencyGraph(scope = AppScope::class)
internal interface DataMigrationFixtureGraph {
  val migrations: Set<@JvmSuppressWildcards Migration>

  @Provides
  val application: Application get() = ApplicationProvider.getApplicationContext()
}

internal inline fun <T> AppDb.useDataMigrationDatabase(block: (AppDb) -> T): T {
  return try {
    block(this)
  } finally {
    close()
  }
}

internal class DataMigrationFixtures {
  private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext.also {
    assertEquals(VALIDATION_PACKAGE, it.packageName, "Data fixtures must never run against the regular application")
  }
  val databaseName = "data-validation-${Uuid.random()}.db"
  val databasePath: String = context.getDatabasePath(databaseName).absolutePath
  private val root = File(context.filesDir, "legacy-data-validation-${Uuid.random()}")
  private val firstFile = File(root, "01.mp3").absolutePath
  private val secondFile = File(root, "02.mp3").absolutePath
  private val legacyId = Uuid.random().toString()
  private val bookmarkId = Uuid.random().toString()
  private val migrations: Array<Migration> = createGraph<DataMigrationFixtureGraph>().migrations.toTypedArray()

  fun seedLegacyState(db: SupportSQLiteDatabase) {
    assertEquals(VALIDATION_PACKAGE, context.packageName)
    db.insert(
      "bookMetaData",
      SQLiteDatabase.CONFLICT_ABORT,
      ContentValues().apply {
        put("id", legacyId)
        put("type", "SINGLE_FOLDER")
        put("author", "Legacy author")
        put("name", LEGACY_NAME)
        put("root", root.absolutePath)
        put("addedAtMillis", ADDED_AT)
      },
    )
    db.insert(
      "bookSettings",
      SQLiteDatabase.CONFLICT_ABORT,
      ContentValues().apply {
        put("id", legacyId)
        put("currentFile", secondFile)
        put("positionInChapter", 42_000L)
        put("playbackSpeed", 1.5F)
        put("loudnessGain", 3)
        put("skipSilence", 1)
        put("active", 1)
        put("lastPlayedAtMillis", LAST_PLAYED_AT)
      },
    )
    listOf(firstFile, secondFile).forEachIndexed { index, path ->
      db.insert(
        "chapters",
        SQLiteDatabase.CONFLICT_ABORT,
        ContentValues().apply {
          put("file", path)
          put("name", "Legacy chapter ${index + 1}")
          put("duration", if (index == 0) 60_000L else 120_000L)
          put("fileLastModified", 0L)
          put("marks", "[]")
          put("bookId", legacyId)
        },
      )
    }
    db.insert(
      "bookmark",
      SQLiteDatabase.CONFLICT_ABORT,
      ContentValues().apply {
        put("file", secondFile)
        put("title", "Legacy bookmark")
        put("time", 12_345L)
        put("addedAt", Instant.ofEpochMilli(BOOKMARK_ADDED_AT).toString())
        put("setBySleepTimer", 1)
        put("id", bookmarkId)
      },
    )
  }

  fun seedModernStateAt56(db: SupportSQLiteDatabase) {
    db.insert(
      "chapters2",
      SQLiteDatabase.CONFLICT_ABORT,
      ContentValues().apply {
        put("id", MODERN_CHAPTER)
        put("name", "Modern chapter")
        put("duration", 80_000L)
        put("fileLastModified", Instant.EPOCH.toString())
        put("markData", "[]")
      },
    )
    db.insert(
      "content2",
      SQLiteDatabase.CONFLICT_ABORT,
      ContentValues().apply {
        put("id", MODERN_ID)
        put("playbackSpeed", 1.25F)
        put("skipSilence", 0)
        put("isActive", 1)
        put("lastPlayedAt", Instant.ofEpochMilli(LAST_PLAYED_AT + 1).toString())
        putNull("author")
        put("name", "Already migrated book")
        put("addedAt", Instant.EPOCH.toString())
        put("chapters", "[\"$MODERN_CHAPTER\"]")
        put("currentChapter", MODERN_CHAPTER)
        put("positionInChapter", 777L)
        putNull("cover")
        put("gain", 0F)
      },
    )
  }

  fun openCurrent(): AppDb {
    assertEquals(VALIDATION_PACKAGE, context.packageName)
    assertTrue(databaseName.startsWith("data-validation-"))
    return Room.databaseBuilder(context, AppDb::class.java, databaseName)
      .allowMainThreadQueries()
      .addMigrations(*migrations)
      .build()
  }

  suspend fun assertLegacyState(db: AppDb) {
    val content = assertNotNull(
      db.bookContentDao().all().singleOrNull { it.name == LEGACY_NAME },
      "Actual Android Room migration discarded populated legacy book tables",
    )
    assertEquals("Legacy author", content.author)
    assertEquals(42_000L, content.positionInChapter)
    assertEquals(1.5F, content.playbackSpeed)
    assertEquals(3F, content.gain)
    assertTrue(content.skipSilence)
    assertTrue(content.isActive)
    assertEquals(Instant.ofEpochMilli(ADDED_AT), content.addedAt)
    assertEquals(Instant.ofEpochMilli(LAST_PLAYED_AT), content.lastPlayedAt)
    assertEquals(2, content.chapters.size)
    assertEquals(content.chapters[1], content.currentChapter)
    assertEquals(listOf(60_000L, 120_000L), content.chapters.map { assertNotNull(db.chapterDao().chapter(it)).duration })
    val bookmark = db.bookmarkDao().all().single { it.title == "Legacy bookmark" }
    assertEquals(content.id, bookmark.bookId)
    assertEquals(content.currentChapter, bookmark.chapterId)
    assertEquals(12_345L, bookmark.time)
    assertEquals(Instant.ofEpochMilli(BOOKMARK_ADDED_AT), bookmark.addedAt)
    assertTrue(bookmark.setBySleepTimer)
  }

  fun createPreRoomDatabase(version: Int) {
    assertEquals(VALIDATION_PACKAGE, context.packageName)
    check(version == 32 || version == 34)
    val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
      .name(databaseName)
      .callback(object : SupportSQLiteOpenHelper.Callback(version) {
        override fun onCreate(db: SupportSQLiteDatabase) {
          db.execSQL(
            "CREATE TABLE tableBooks (bookId INTEGER PRIMARY KEY AUTOINCREMENT, bookName TEXT NOT NULL, " +
              "bookAuthor TEXT, bookCurrentMediaPath TEXT NOT NULL, bookSpeed REAL NOT NULL, bookRoot TEXT NOT NULL, " +
              "bookTime INTEGER NOT NULL, bookType TEXT NOT NULL, bookUseCoverReplacement INTEGER NOT NULL, " +
              "BOOK_ACTIVE INTEGER NOT NULL DEFAULT 1)",
          )
          db.execSQL(
            "CREATE TABLE tableChapters (chapterDuration INTEGER NOT NULL, chapterName TEXT NOT NULL, " +
              "chapterPath TEXT NOT NULL, bookId INTEGER NOT NULL, FOREIGN KEY(bookId) REFERENCES tableBooks(bookId))",
          )
          if (version == 32) {
            db.execSQL(
              "CREATE TABLE tableBookmarks (bookmarkPath TEXT NOT NULL, bookmarkTitle TEXT NOT NULL, " +
                "bookmarkTime INTEGER NOT NULL, bookId INTEGER NOT NULL, FOREIGN KEY(bookId) REFERENCES tableBooks(bookId))",
            )
          } else {
            db.execSQL(
              "CREATE TABLE tableBookmarks (_id INTEGER PRIMARY KEY AUTOINCREMENT, bookmarkPath TEXT NOT NULL, " +
                "bookmarkTitle TEXT NOT NULL, bookmarkTime INTEGER NOT NULL)",
            )
          }
        }

        override fun onUpgrade(
          db: SupportSQLiteDatabase,
          oldVersion: Int,
          newVersion: Int,
        ) {
          error("Fixture creation must not perform the production upgrade")
        }
      })
      .build()
    FrameworkSQLiteOpenHelperFactory().create(configuration).use { helper ->
      assertEquals(version, helper.writableDatabase.version)
    }
  }

  companion object {
    const val VALIDATION_PACKAGE = "app.timbre.audiobook.validation"
    const val LEGACY_NAME = "Populated legacy Android validation book"
    const val MODERN_ID = "https://validation.test/already-migrated"
    const val MODERN_CHAPTER = "$MODERN_ID/1.mp3"
    private const val ADDED_AT = 1_600_000_000_000L
    private const val LAST_PLAYED_AT = 1_700_000_000_000L
    private const val BOOKMARK_ADDED_AT = 1_660_000_000_000L
  }
}
