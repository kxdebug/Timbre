package voice.core.data.repo.internals.migrations

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.binding
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import voice.core.data.MarkData
import voice.core.data.repo.internals.getLong
import voice.core.data.repo.internals.getString
import voice.core.data.repo.internals.mapRows
import voice.core.data.repo.internals.transaction
import java.io.File
import java.time.Instant
import kotlin.uuid.Uuid

@ContributesIntoSet(
  scope = AppScope::class,
  binding = binding<Migration>(),
)
public class Migration56 : IncrementalMigration(56) {
  override fun migrate(db: SupportSQLiteDatabase) {
    db.transaction {
      requireNoOrphans(db)
      val owners = mutableMapOf<String, MutableSet<String>>()
      val books = db.query("SELECT id FROM bookMetaData ORDER BY rowid").mapRows { getString("id") }
      books.forEach { legacyId -> migrateBook(db, legacyId, owners) }
      migrateBookmarks(db, owners)
      listOf("bookmark", "chapters", "bookSettings", "bookMetaData").forEach {
        db.execSQL("DROP TABLE `$it`")
      }
    }
  }

  private fun requireNoOrphans(db: SupportSQLiteDatabase) {
    listOf(
      "SELECT COUNT(*) FROM bookMetaData m LEFT JOIN bookSettings s ON m.id = s.id WHERE s.id IS NULL",
      "SELECT COUNT(*) FROM bookSettings s LEFT JOIN bookMetaData m ON m.id = s.id WHERE m.id IS NULL",
      "SELECT COUNT(*) FROM chapters c LEFT JOIN bookMetaData m ON c.bookId = m.id WHERE m.id IS NULL",
    ).forEach { sql ->
      db.query(sql).use { cursor ->
        check(cursor.moveToFirst() && cursor.getLong(0) == 0L) {
          "Legacy state has unmatched rows; retaining the original database"
        }
      }
    }
  }

  private fun migrateBook(
    db: SupportSQLiteDatabase,
    legacyId: String,
    owners: MutableMap<String, MutableSet<String>>,
  ) {
    val chapters = db.query("SELECT * FROM chapters WHERE bookId = ? ORDER BY id", arrayOf(legacyId)).mapRows {
      val marks = getString("marks")
      val _ = Json.decodeFromString(ListSerializer(MarkData.serializer()), marks)
      ContentValues().apply {
        put("id", fileUri(getString("file")))
        put("name", getString("name"))
        put("duration", getLong("duration"))
        put("fileLastModified", Instant.ofEpochMilli(getLong("fileLastModified")).toString())
        put("markData", marks)
      }
    }
    check(chapters.isNotEmpty()) { "Legacy book $legacyId has no chapters; retaining the original database" }
    val chapterIds = chapters.map { it.getAsString("id") }
    check(chapterIds.distinct().size == chapterIds.size) {
      "Legacy book $legacyId has duplicate chapters; retaining the original database"
    }
    val content = db.query("SELECT * FROM bookMetaData WHERE id = ?", arrayOf(legacyId)).use { cursor ->
      check(cursor.moveToFirst())
      ContentValues().apply {
        put("id", fileUri(cursor.getString(cursor.getColumnIndexOrThrow("root"))))
        val authorIndex = cursor.getColumnIndexOrThrow("author")
        if (cursor.isNull(authorIndex)) putNull("author") else put("author", cursor.getString(authorIndex))
        put("name", cursor.getString(cursor.getColumnIndexOrThrow("name")))
        put("addedAt", Instant.ofEpochMilli(cursor.getLong(cursor.getColumnIndexOrThrow("addedAtMillis"))).toString())
        put("chapters", Json.encodeToString(ListSerializer(String.serializer()), chapterIds))
        putNull("cover")
      }
    }
    db.query("SELECT * FROM bookSettings WHERE id = ?", arrayOf(legacyId)).use { cursor ->
      check(cursor.moveToFirst())
      val currentChapter = fileUri(cursor.getString(cursor.getColumnIndexOrThrow("currentFile")))
      val position = cursor.getLong(cursor.getColumnIndexOrThrow("positionInChapter"))
      check(currentChapter in chapterIds && position >= 0L) {
        "Legacy book $legacyId has an invalid playback position; retaining the original database"
      }
      content.apply {
        put("currentChapter", currentChapter)
        put("positionInChapter", position)
        put("playbackSpeed", cursor.getFloat(cursor.getColumnIndexOrThrow("playbackSpeed")))
        put("gain", cursor.getInt(cursor.getColumnIndexOrThrow("loudnessGain")).toFloat())
        put("skipSilence", cursor.getInt(cursor.getColumnIndexOrThrow("skipSilence")))
        put("isActive", cursor.getInt(cursor.getColumnIndexOrThrow("active")))
        put("lastPlayedAt", Instant.ofEpochMilli(cursor.getLong(cursor.getColumnIndexOrThrow("lastPlayedAtMillis"))).toString())
      }
    }
    chapters.forEach { insertWithoutOverwriting(db, "chapters2", it) }
    insertWithoutOverwriting(db, "content2", content)
    chapterIds.forEach { chapterId -> owners.getOrPut(chapterId) { mutableSetOf() }.add(content.getAsString("id")) }
  }

  private fun migrateBookmarks(
    db: SupportSQLiteDatabase,
    owners: Map<String, Set<String>>,
  ) {
    val bookmarks = db.query("SELECT * FROM bookmark").mapRows {
      val chapterId = fileUri(getString("file"))
      val bookId = owners[chapterId]?.singleOrNull()
      checkNotNull(bookId) { "Legacy bookmark has no unique owner; retaining the original database" }
      val id = getString("id")
      val _ = Uuid.parse(id)
      val addedAt = Instant.parse(getString("addedAt"))
      val titleIndex = getColumnIndexOrThrow("title")
      val title = if (isNull(titleIndex)) null else getString(titleIndex)
      val time = getLong("time")
      val sleepTimer = getInt(getColumnIndexOrThrow("setBySleepTimer"))
      ContentValues().apply {
        put("id", id)
        put("bookId", bookId)
        put("chapterId", chapterId)
        put("title", title)
        put("time", time)
        put("addedAt", addedAt.toString())
        put("setBySleepTimer", sleepTimer)
      }
    }
    bookmarks.forEach { insertWithoutOverwriting(db, "bookmark2", it) }
  }

  private fun insertWithoutOverwriting(
    db: SupportSQLiteDatabase,
    table: String,
    values: ContentValues,
  ) {
    val id = values.getAsString("id")
    val exists = db.query("SELECT * FROM `$table` WHERE id = ?", arrayOf(id)).use { cursor ->
      if (!cursor.moveToFirst()) return@use false
      check(
        values.valueSet().all { (name, expected) ->
          val index = cursor.getColumnIndexOrThrow(name)
          when (expected) {
            null -> cursor.isNull(index)
            is Number -> !cursor.isNull(index) && cursor.getDouble(index) == expected.toDouble()
            else -> !cursor.isNull(index) && cursor.getString(index) == expected.toString()
          }
        },
      ) { "Legacy migration conflicts with existing $table state; retaining the original database" }
      true
    }
    if (!exists) {
      val _ = db.insert(table, SQLiteDatabase.CONFLICT_ABORT, values)
    }
  }

  private fun fileUri(path: String): String {
    val file = File(path)
    check(file.isAbsolute) { "Legacy media path is not absolute; retaining the original database" }
    return Uri.fromFile(file).toString()
  }
}
