package voice.core.data.repo

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import voice.core.data.folders.ShelfFolderImporter
import voice.core.data.repo.internals.transaction

/**
 * Performs the address-change migration against the same Room database used by
 * the repositories. The rows are collected before any primary key is changed,
 * which keeps cursor invalidation from losing a row half way through a move.
 */
@ContributesBinding(AppScope::class)
public class RemoteUrlMigrationImpl(
  private val appDb: RoomDatabase,
  private val bookRepository: BookRepository,
  private val shelfFolderImporter: ShelfFolderImporter,
) : RemoteUrlMigration {

  private val json = Json

  override suspend fun pending(ownerId: String?): List<RemoteUrlMigrationIntent> = withContext(Dispatchers.IO) {
    readPending(appDb.openHelper.readableDatabase, ownerId)
  }

  override suspend fun commit(intent: RemoteUrlMigrationIntent) {
    validateIntent(intent)
    appDb.transaction {
      val db = appDb.openHelper.writableDatabase
      val pending = readPending(db, null)
      val existing = pending.singleOrNull { it.ownerId == intent.ownerId }
      if (existing != null) {
        check(existing == intent) { "A different remote migration is pending for this owner" }
        return@transaction
      }
      val prefixes = listOf(intent.oldPrefix, intent.newPrefix)
      check(
        pending.none { other ->
          listOf(other.oldPrefix, other.newPrefix).any { protected ->
            prefixes.any { prefix ->
              prefix == protected || prefix.startsWith("$protected/") || protected.startsWith("$prefix/")
            }
          }
        },
      ) { "Remote migration overlaps another owner's pending migration" }
      rewriteBookContent(db, intent.oldPrefix, intent.newPrefix)
      rewriteChapters(db, intent.oldPrefix, intent.newPrefix)
      rewriteBookmarks(db, intent.oldPrefix, intent.newPrefix)
      db.insert(
        "remote_url_migration_intents",
        SQLiteDatabase.CONFLICT_ABORT,
        ContentValues().apply {
          put("ownerId", intent.ownerId)
          put("opId", intent.opId)
          put("oldPrefix", intent.oldPrefix)
          put("newPrefix", intent.newPrefix)
          put("opaqueTargetConfig", intent.opaqueTargetConfig)
        },
      )
    }
  }

  override suspend fun resume(intent: RemoteUrlMigrationIntent) {
    validateIntent(intent)
    appDb.transaction {
      check(readPending(appDb.openHelper.readableDatabase, intent.ownerId).singleOrNull() == intent) {
        "Remote migration does not match the committed intent"
      }
    }
    bookRepository.invalidateCaches()
    shelfFolderImporter.migrateRemoteUrls(intent.oldPrefix, intent.newPrefix)
  }

  override suspend fun acknowledge(intent: RemoteUrlMigrationIntent) {
    validateIntent(intent)
    appDb.transaction {
      val db = appDb.openHelper.writableDatabase
      check(readPending(db, intent.ownerId).singleOrNull() == intent) {
        "Remote migration acknowledgement does not match the committed intent"
      }
      val deleted = db.delete(
        "remote_url_migration_intents",
        "ownerId = ? AND opId = ? AND oldPrefix = ? AND newPrefix = ? AND opaqueTargetConfig = ?",
        arrayOf(intent.ownerId, intent.opId, intent.oldPrefix, intent.newPrefix, intent.opaqueTargetConfig),
      )
      check(deleted == 1) { "Remote migration acknowledgement did not remove its intent" }
    }
  }

  private fun validateIntent(intent: RemoteUrlMigrationIntent) {
    require(intent.ownerId.isNotBlank() && intent.opId.isNotBlank()) { "Remote migration requires owner and operation ids" }
    require(intent.opaqueTargetConfig.isNotBlank()) { "Remote migration requires its target configuration" }
    require(intent.oldPrefix == normalizePrefix(intent.oldPrefix) && intent.newPrefix == normalizePrefix(intent.newPrefix)) {
      "Remote migration intent prefixes must be normalized"
    }
    require(isHttpPrefix(intent.oldPrefix) && isHttpPrefix(intent.newPrefix)) {
      "Remote URL migration requires http(s) prefixes"
    }
    require(intent.oldPrefix != intent.newPrefix) { "Remote migration requires different prefixes" }
    require(!intent.oldPrefix.startsWith("${intent.newPrefix}/") && !intent.newPrefix.startsWith("${intent.oldPrefix}/")) {
      "Remote URL migration does not support overlapping prefixes"
    }
  }

  private fun readPending(
    db: SupportSQLiteDatabase,
    ownerId: String?,
  ): List<RemoteUrlMigrationIntent> {
    val columns = "opId, ownerId, oldPrefix, newPrefix, opaqueTargetConfig"
    val cursor = if (ownerId == null) {
      db.query("SELECT $columns FROM remote_url_migration_intents ORDER BY ownerId")
    } else {
      db.query("SELECT $columns FROM remote_url_migration_intents WHERE ownerId = ?", arrayOf(ownerId))
    }
    return cursor.use {
      buildList {
        while (it.moveToNext()) {
          add(
            RemoteUrlMigrationIntent(
              opId = it.getString(0),
              ownerId = it.getString(1),
              oldPrefix = it.getString(2),
              newPrefix = it.getString(3),
              opaqueTargetConfig = it.getString(4),
            ),
          )
        }
      }
    }
  }

  override suspend fun migrate(
    oldPrefix: String,
    newPrefix: String,
  ) {
    val old = normalizePrefix(oldPrefix)
    val new = normalizePrefix(newPrefix)
    require(isHttpPrefix(old) && isHttpPrefix(new)) {
      "Remote URL migration requires http(s) prefixes"
    }
    if (old == new) return
    require(!old.startsWith("$new/") && !new.startsWith("$old/")) {
      "Remote URL migration does not support overlapping prefixes"
    }

    appDb.transaction {
      val db = appDb.openHelper.writableDatabase
      check(readPending(db, null).isEmpty()) { "A committed remote migration must be resumed before another rewrite" }
      rewriteBookContent(db, old, new)
      rewriteChapters(db, old, new)
      rewriteBookmarks(db, old, new)
    }

    // Room has no invalidation signal for a raw primary-key rewrite. Refresh
    // every repository cache only after the transaction committed, otherwise a
    // failed migration could publish a half-migrated library.
    bookRepository.invalidateCaches()
    // A previous attempt may have committed Room before the shelf write failed.
    // Always retry the shelf stage, including when no old Room rows remain.
    shelfFolderImporter.migrateRemoteUrls(old, new)
  }

  private fun rewriteBookContent(
    db: SupportSQLiteDatabase,
    old: String,
    new: String,
  ) {
    data class Row(
      val rowId: Long,
      val id: String,
      val chapters: String,
      val currentChapter: String,
    )

    val rows = db.query("SELECT rowid, id, chapters, currentChapter FROM content2").use { cursor ->
      buildList {
        while (cursor.moveToNext()) {
          add(
            Row(
              rowId = cursor.getLong(cursor.getColumnIndexOrThrow("rowid")),
              id = cursor.getString(cursor.getColumnIndexOrThrow("id")),
              chapters = cursor.getString(cursor.getColumnIndexOrThrow("chapters")),
              currentChapter = cursor.getString(cursor.getColumnIndexOrThrow("currentChapter")),
            ),
          )
        }
      }
    }

    rows.forEach { row ->
      val id = rewrite(row.id, old, new)
      val chapters = rewriteChapterList(row.chapters, old, new)
      val currentChapter = rewrite(row.currentChapter, old, new)
      if (id == row.id && chapters == row.chapters && currentChapter == row.currentChapter) return@forEach

      val values = ContentValues().apply {
        put("id", id)
        put("chapters", chapters)
        put("currentChapter", currentChapter)
      }
      db.update(
        "content2",
        SQLiteDatabase.CONFLICT_ABORT,
        values,
        "rowid = ?",
        arrayOf(row.rowId.toString()),
      )
    }
  }

  private fun rewriteChapters(
    db: SupportSQLiteDatabase,
    old: String,
    new: String,
  ) {
    val ids = db.query("SELECT id FROM chapters2").use { cursor ->
      buildList {
        val index = cursor.getColumnIndexOrThrow("id")
        while (cursor.moveToNext()) add(cursor.getString(index))
      }
    }
    ids.forEach { id ->
      val rewritten = rewrite(id, old, new)
      if (rewritten == id) return@forEach
      val values = ContentValues().apply { put("id", rewritten) }
      db.update(
        "chapters2",
        SQLiteDatabase.CONFLICT_ABORT,
        values,
        "id = ?",
        arrayOf(id),
      )
    }
  }

  private fun rewriteBookmarks(
    db: SupportSQLiteDatabase,
    old: String,
    new: String,
  ) {
    data class Row(
      val rowId: Long,
      val bookId: String,
      val chapterId: String,
    )

    val rows = db.query("SELECT rowid, bookId, chapterId FROM bookmark2").use { cursor ->
      buildList {
        val rowIdIndex = cursor.getColumnIndexOrThrow("rowid")
        val bookIdIndex = cursor.getColumnIndexOrThrow("bookId")
        val chapterIdIndex = cursor.getColumnIndexOrThrow("chapterId")
        while (cursor.moveToNext()) {
          add(
            Row(
              rowId = cursor.getLong(rowIdIndex),
              bookId = cursor.getString(bookIdIndex),
              chapterId = cursor.getString(chapterIdIndex),
            ),
          )
        }
      }
    }
    rows.forEach { row ->
      val bookId = rewrite(row.bookId, old, new)
      val chapterId = rewrite(row.chapterId, old, new)
      if (bookId == row.bookId && chapterId == row.chapterId) return@forEach
      val values = ContentValues().apply {
        put("bookId", bookId)
        put("chapterId", chapterId)
      }
      db.update(
        "bookmark2",
        SQLiteDatabase.CONFLICT_ABORT,
        values,
        "rowid = ?",
        arrayOf(row.rowId.toString()),
      )
    }
  }

  private fun rewriteChapterList(
    value: String,
    old: String,
    new: String,
  ): String {
    val chapterIds = runCatching {
      json.decodeFromString(ListSerializer(String.serializer()), value)
    }.getOrNull() ?: return value
    val rewritten = chapterIds.map { rewrite(it, old, new) }
    if (rewritten == chapterIds) return value
    return json.encodeToString(ListSerializer(String.serializer()), rewritten)
  }

  private fun rewrite(
    value: String,
    old: String,
    new: String,
  ): String {
    if (!isHttpPrefix(value)) return value
    return when {
      value == old -> new
      value.startsWith("$old/") -> new + value.removePrefix(old)
      else -> value
    }
  }

  private fun normalizePrefix(value: String): String = value.trim().trimEnd('/')

  private fun isHttpPrefix(value: String): Boolean {
    return value.startsWith("http://", ignoreCase = true) ||
      value.startsWith("https://", ignoreCase = true)
  }
}
