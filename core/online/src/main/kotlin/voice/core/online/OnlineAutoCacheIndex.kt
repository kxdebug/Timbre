package voice.core.online

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import voice.core.logging.api.Logger
import java.io.File

/**
 * Bookkeeping of the chapters the automatic prefetch stored on the device.
 *
 * The files themselves live in [OnlineChapterFileCache], next to the chapters
 * the user cached by hand, so playback and the cache dialog see one pool. This
 * index is what tells the two apart: only the chapters listed here may be
 * dropped to stay inside [voice.core.online.OnlinePreloadSettings.maxCacheMb],
 * and only these are reported as "prefetched" by the cache dialog.
 *
 * Small and cheap: a few hundred entries at most, rewritten whenever a chapter
 * is added or dropped.
 */
internal class OnlineAutoCacheIndex(private val file: File) {

  @Serializable
  internal data class Entry(
    val source: String,
    val bookId: String,
    val chapterId: String,
    val bytes: Long,
    val cachedAtMs: Long,
  ) {
    val key: String get() = keyOf(source, bookId, chapterId)
  }

  @Serializable
  private data class Model(
    val version: Int = 1,
    val entries: List<Entry> = emptyList(),
  )

  private val lock = Any()
  private var loaded = false
  private val entries = LinkedHashMap<String, Entry>()

  fun record(
    ref: OnlineChapterRef,
    bytes: Long,
    nowMs: Long,
  ) {
    synchronized(lock) {
      loadLocked()
      entries[keyOf(ref)] = Entry(
        source = ref.source,
        bookId = ref.bookId,
        chapterId = ref.chapterId,
        bytes = bytes.coerceAtLeast(0L),
        cachedAtMs = nowMs,
      )
      persistLocked()
    }
  }

  fun remove(ref: OnlineChapterRef) {
    synchronized(lock) {
      loadLocked()
      if (entries.remove(keyOf(ref)) != null) persistLocked()
    }
  }

  fun removeBook(
    source: String,
    bookId: String,
  ) {
    synchronized(lock) {
      loadLocked()
      if (entries.values.removeAll { it.source == source && it.bookId == bookId }) persistLocked()
    }
  }

  fun clear() {
    synchronized(lock) {
      loadLocked()
      if (entries.isEmpty()) return
      entries.clear()
      persistLocked()
    }
  }

  /** Every entry, oldest first - the order eviction drops them in. */
  fun entries(): List<Entry> {
    synchronized(lock) {
      loadLocked()
      return entries.values.sortedBy { it.cachedAtMs }
    }
  }

  fun entryFor(ref: OnlineChapterRef): Entry? {
    synchronized(lock) {
      loadLocked()
      return entries[keyOf(ref)]
    }
  }

  fun bytes(
    source: String,
    bookId: String,
  ): Long {
    synchronized(lock) {
      loadLocked()
      return entries.values
        .filter { it.source == source && it.bookId == bookId }
        .sumOf { it.bytes }
    }
  }

  fun count(
    source: String,
    bookId: String,
  ): Int {
    synchronized(lock) {
      loadLocked()
      return entries.values.count { it.source == source && it.bookId == bookId }
    }
  }

  fun totalBytes(): Long {
    synchronized(lock) {
      loadLocked()
      return entries.values.sumOf { it.bytes }
    }
  }

  private fun loadLocked() {
    if (loaded) return
    loaded = true
    val model = runCatching {
      if (!file.exists()) return@runCatching null
      JSON.decodeFromString(Model.serializer(), file.readText(Charsets.UTF_8))
    }.onFailure {
      Logger.w("Auto cache index unreadable, starting empty: $it")
    }.getOrNull() ?: return
    for (entry in model.entries) entries[entry.key] = entry
  }

  private fun persistLocked() {
    val model = Model(entries = entries.values.toList())
    runCatching {
      file.parentFile?.mkdirs()
      // same publish rule as the audio files: write a scratch file and rename,
      // so a process death never leaves half a json behind
      val tmp = File(file.parentFile, file.name + ".tmp")
      tmp.writeText(JSON.encodeToString(Model.serializer(), model), Charsets.UTF_8)
      if (file.exists()) file.delete()
      if (!tmp.renameTo(file)) {
        file.writeText(JSON.encodeToString(Model.serializer(), model), Charsets.UTF_8)
        tmp.delete()
      }
    }.onFailure {
      Logger.w("Auto cache index write failed: $it")
    }
  }

  private companion object {
    val JSON: Json = Json { ignoreUnknownKeys = true }

    fun keyOf(ref: OnlineChapterRef): String = keyOf(ref.source, ref.bookId, ref.chapterId)

    fun keyOf(
      source: String,
      bookId: String,
      chapterId: String,
    ): String = "$source|$bookId|$chapterId"
  }
}
