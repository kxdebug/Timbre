package voice.core.data.regression

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.runner.RunWith
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Bookmark
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.MarkData
import voice.core.data.repo.internals.AppDb
import voice.core.data.repo.internals.RemoteUrlMigrationIntentEntity
import voice.core.data.repo.internals.allMigrations
import java.io.File
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

@RunWith(AndroidJUnit4::class)
class RemoteMigrationUpgradeRegressionTest {
  @Rule
  @JvmField
  val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDb::class.java)

  @Test
  fun version61DataAndIntentSurviveReopen() = runTest(timeout = 20.seconds) {
    val (fixture, before) = populated61()
    val intent = fixture.intent()

    fixture.openCurrent().useUpgradeDatabase { db ->
      assertPreserved(db, fixture, before)
      assertTrue(db.remoteUrlMigrationIntentDao().all().isEmpty())
      insertIntent(db.openHelper.writableDatabase, intent)
      assertEquals(listOf(intent), db.remoteUrlMigrationIntentDao().all())
      assertEquals(intent, db.remoteUrlMigrationIntentDao().forOwner(intent.ownerId))
    }

    fixture.openCurrent().useUpgradeDatabase { db ->
      assertPreserved(db, fixture, before)
      assertEquals(listOf(intent), db.remoteUrlMigrationIntentDao().all())
      assertEquals(intent, db.remoteUrlMigrationIntentDao().forOwner(intent.ownerId))
    }
  }

  @Test
  fun version61OwnerPrimaryKeyIsEnforced() = runTest(timeout = 20.seconds) {
    verifyConstraint("ownerId") { original ->
      original.copy(opId = "rejected-owner-operation", opaqueTargetConfig = "must-not-replace-owner")
    }
  }

  @Test
  fun version61OperationIdRemainsUnique() = runTest(timeout = 20.seconds) {
    verifyConstraint("opId") { original ->
      original.copy(ownerId = "rejected-owner", opaqueTargetConfig = "must-not-replace-operation")
    }
  }

  private suspend fun verifyConstraint(
    column: String,
    conflicting: (RemoteUrlMigrationIntentEntity) -> RemoteUrlMigrationIntentEntity,
  ) {
    val (fixture, before) = populated61()
    val original = fixture.intent()
    val second = original.copy(
      ownerId = "server-b",
      opId = "operation-b",
      oldPrefix = "https://other-old.validation.test/dav",
      newPrefix = "https://other-new.validation.test/library",
      opaqueTargetConfig = "opaque target B: \u96ea\nwith a second line",
    )
    fixture.openCurrent().useUpgradeDatabase { db ->
      assertPreserved(db, fixture, before)
      assertTrue(db.remoteUrlMigrationIntentDao().all().isEmpty())
      insertIntent(db.openHelper.writableDatabase, original)
      assertEquals(listOf(original), db.remoteUrlMigrationIntentDao().all())
    }

    // Enforce both constraints on a reopened, genuinely upgraded database.
    fixture.openCurrent().useUpgradeDatabase { db ->
      assertPreserved(db, fixture, before)
      val error = assertFailsWith<SQLiteConstraintException> {
        insertIntent(db.openHelper.writableDatabase, conflicting(original))
      }
      assertTrue(error.message.orEmpty().contains("$INTENT_TABLE.$column"), error.message)
      assertEquals(listOf(original), db.remoteUrlMigrationIntentDao().all())
      assertEquals(original, db.remoteUrlMigrationIntentDao().forOwner(original.ownerId))
      assertPreserved(db, fixture, before)

      insertIntent(db.openHelper.writableDatabase, second)
      assertEquals(listOf(original, second), db.remoteUrlMigrationIntentDao().all())
    }

    fixture.openCurrent().useUpgradeDatabase { db ->
      assertPreserved(db, fixture, before)
      assertEquals(listOf(original, second), db.remoteUrlMigrationIntentDao().all())
      assertEquals(original, db.remoteUrlMigrationIntentDao().forOwner(original.ownerId))
      assertEquals(second, db.remoteUrlMigrationIntentDao().forOwner(second.ownerId))
    }
  }

  private fun populated61(): Pair<Fixture, BookRows> {
    val fixture = Fixture(ApplicationProvider.getApplicationContext<Context>())
    val before = helper.createDatabase(fixture.databasePath, 61).use { db ->
      assertEquals(61, db.version)
      db.query("SELECT name FROM sqlite_master WHERE type = 'table' AND name = '$INTENT_TABLE'").use { cursor ->
        assertEquals(0, cursor.count, "the fixture must start before the intent table exists")
      }
      fixture.seed61(db)
      readBookRows(db).also { rows ->
        assertEquals(1, rows.contents.size)
        assertEquals(2, rows.chapters.size)
        assertEquals(1, rows.bookmarks.size)
      }
    }
    return fixture to before
  }

  private suspend fun assertPreserved(
    db: AppDb,
    fixture: Fixture,
    before: BookRows,
  ) {
    val sql = db.openHelper.writableDatabase
    assertEquals(62, sql.version, "opening Room must execute the production 61-to-62 migration")
    assertEquals(before, readBookRows(sql), "all persisted 61-era columns must survive unchanged")
    assertEquals(listOf(fixture.content), db.bookContentDao().all())
    assertEquals(fixture.chapters, fixture.chapters.map { db.chapterDao().chapter(it.id) })
    assertEquals(listOf(fixture.bookmark), db.bookmarkDao().all())
  }

  private fun insertIntent(
    db: SupportSQLiteDatabase,
    intent: RemoteUrlMigrationIntentEntity,
  ) {
    val rowId = db.insert(
      INTENT_TABLE,
      SQLiteDatabase.CONFLICT_ABORT,
      ContentValues().apply {
        put("ownerId", intent.ownerId)
        put("opId", intent.opId)
        put("oldPrefix", intent.oldPrefix)
        put("newPrefix", intent.newPrefix)
        put("opaqueTargetConfig", intent.opaqueTargetConfig)
      },
    )
    assertTrue(rowId >= 0L, "an independent owner and operation must insert successfully")
  }

  private fun readBookRows(db: SupportSQLiteDatabase): BookRows {
    fun rows(table: String): List<Map<String, String?>> {
      return db.query("SELECT * FROM `$table` ORDER BY id").use { cursor ->
        buildList {
          while (cursor.moveToNext()) {
            add(
              cursor.columnNames.mapIndexed { index, name ->
                name to if (cursor.isNull(index)) null else cursor.getString(index)
              }.toMap(),
            )
          }
        }
      }
    }
    return BookRows(rows("content2"), rows("chapters2"), rows("bookmark2"))
  }

  private data class BookRows(
    val contents: List<Map<String, String?>>,
    val chapters: List<Map<String, String?>>,
    val bookmarks: List<Map<String, String?>>,
  )

  private class Fixture(context: Context) {
    private val context = context
    private val databaseName = "${Uuid.random().toHexString()}.db"
    val databasePath: String = context.getDatabasePath(databaseName).also { file ->
      val parent = checkNotNull(file.parentFile)
      check(parent.isDirectory || parent.mkdirs()) { "Could not create migration fixture directory: $parent" }
    }.absolutePath
    val chapters = listOf(
      Chapter(
        id = ChapterId("$BOOK_ID/01.mp3"),
        name = "Opening chapter",
        duration = 60_000L,
        fileLastModified = Instant.ofEpochMilli(1_610_000_000_123L),
        fileSize = 123_456L,
        markData = listOf(MarkData(0L, "Opening"), MarkData(32_123L, "第二节")),
      ),
      Chapter(
        id = ChapterId("$BOOK_ID/02.mp3"),
        name = null,
        duration = 120_000L,
        fileLastModified = Instant.ofEpochMilli(1_620_000_000_456L),
        fileSize = 987_654_321L,
        markData = emptyList(),
      ),
    )
    val content = BookContent(
      id = BookId(BOOK_ID),
      playbackSpeed = 1.5F,
      skipSilence = true,
      isActive = true,
      lastPlayedAt = Instant.ofEpochMilli(1_700_000_000_789L),
      author = "Version 61 author",
      name = "Version 61 retained book",
      addedAt = Instant.ofEpochMilli(1_600_000_000_123L),
      chapters = chapters.map { it.id },
      currentChapter = chapters[1].id,
      positionInChapter = 42_000L,
      cover = File(context.filesDir, "upgrade-61-cover.jpg"),
      gain = 3.5F,
      genre = "History",
      narrator = "Version 61 narrator",
      series = "Retained series",
      part = "Part 2",
      skipIntro = 1_234L,
      skipOutro = 4_321L,
    )
    val bookmark = Bookmark(
      bookId = content.id,
      chapterId = chapters[1].id,
      title = "Retained bookmark",
      time = 12_345L,
      addedAt = Instant.ofEpochMilli(1_660_000_000_456L),
      setBySleepTimer = true,
      id = Bookmark.Id(Uuid.parse("07ad38a7-af46-46cf-b89d-9fae97423264")),
    )

    fun seed61(db: SupportSQLiteDatabase) {
      chapters.forEachIndexed { index, chapter ->
        val rowId = db.insert(
          "chapters2",
          SQLiteDatabase.CONFLICT_ABORT,
          ContentValues().apply {
            put("id", chapter.id.value)
            put("name", chapter.name)
            put("duration", chapter.duration)
            put("fileLastModified", chapter.fileLastModified.toString())
            put("fileSize", chapter.fileSize)
            put("markData", if (index == 0) "[{\"startMs\":0,\"name\":\"Opening\"},{\"startMs\":32123,\"name\":\"第二节\"}]" else "[]")
          },
        )
        assertTrue(rowId >= 0L)
      }
      val contentRow = db.insert(
        "content2",
        SQLiteDatabase.CONFLICT_ABORT,
        ContentValues().apply {
          put("id", content.id.value)
          put("playbackSpeed", content.playbackSpeed)
          put("skipSilence", 1)
          put("isActive", 1)
          put("lastPlayedAt", content.lastPlayedAt.toString())
          put("author", content.author)
          put("name", content.name)
          put("addedAt", content.addedAt.toString())
          put("chapters", "[\"${chapters[0].id.value}\",\"${chapters[1].id.value}\"]")
          put("currentChapter", content.currentChapter.value)
          put("positionInChapter", content.positionInChapter)
          put("cover", checkNotNull(content.cover).absolutePath)
          put("gain", content.gain)
          put("genre", content.genre)
          put("narrator", content.narrator)
          put("series", content.series)
          put("part", content.part)
          put("skipIntro", content.skipIntro)
          put("skipOutro", content.skipOutro)
        },
      )
      assertTrue(contentRow >= 0L)
      val bookmarkRow = db.insert(
        "bookmark2",
        SQLiteDatabase.CONFLICT_ABORT,
        ContentValues().apply {
          put("bookId", bookmark.bookId.value)
          put("chapterId", bookmark.chapterId.value)
          put("title", bookmark.title)
          put("time", bookmark.time)
          put("addedAt", bookmark.addedAt.toString())
          put("setBySleepTimer", 1)
          put("id", bookmark.id.value.toString())
        },
      )
      assertTrue(bookmarkRow >= 0L)
    }

    fun openCurrent(): AppDb = Room.databaseBuilder(context, AppDb::class.java, databaseName)
      .allowMainThreadQueries()
      .addMigrations(*allMigrations())
      .build()

    fun intent(): RemoteUrlMigrationIntentEntity = RemoteUrlMigrationIntentEntity(
      ownerId = "server-a",
      opId = "operation-a",
      oldPrefix = "https://old.validation.test/dav",
      newPrefix = "https://new.validation.test/library",
      opaqueTargetConfig = """{"serverId":"server-a","target":"https://new.validation.test/library","opaque":"雪"}""",
    )
  }

  private inline fun <T> AppDb.useUpgradeDatabase(block: (AppDb) -> T): T {
    return try {
      block(this)
    } finally {
      close()
    }
  }

  companion object {
    private const val INTENT_TABLE = "remote_url_migration_intents"
    private const val BOOK_ID = "https://validation.test/db61/library/book"
  }
}
