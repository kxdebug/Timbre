package voice.core.online

import android.annotation.SuppressLint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Local files of manually cached online chapters, so cached episodes keep
 * playing offline. Layout:
 * `online_chapters/<source>/<bookId>/<chapterId>.audio`, downloads land in a
 * `.tmp` sibling first and are renamed only when complete - a file with the
 * final name is therefore always a whole chapter.
 *
 * Two writers share this directory: the manual cache jobs the user starts and
 * the automatic prefetch that keeps the next chapter ready while playing. They
 * write the same kind of file through one downloader, and [autoIndex] records
 * which chapters came from the prefetch, so staying inside the prefetch budget
 * can drop those without ever touching a chapter the user cached by hand.
 *
 * Provided by [OnlineSourceGraph] with the app files dir; tests construct it
 * with a temp dir directly.
 */
public class OnlineChapterFileCache internal constructor(private val root: File) {

  private val ownershipLock = Any()
  private val manualChapters = mutableSetOf<OnlineChapterRef>()

  /**
   * Which of these files the automatic prefetch stored. Kept beside the files,
   * so playback and the cache dialog see one pool while eviction still knows
   * which chapters it may drop.
   */
  internal val autoIndex: OnlineAutoCacheIndex by lazy {
    OnlineAutoCacheIndex(File(root.parentFile ?: root, AUTO_INDEX_FILE))
  }

  /** Bytes of the prefetched files, kept current for the settings screen. */
  private val autoBytes = MutableStateFlow(0L)

  private var autoBytesLoaded = false

  /** Bumped by [clearBook] so a download in flight cannot republish into it. */
  private val clearEpochs = ConcurrentHashMap<String, Int>()

  internal fun clearEpoch(
    source: String,
    bookId: String,
  ): Int = clearEpochs["$source|$bookId"] ?: 0

  /** Space the prefetched chapters take right now. */
  internal fun autoBytesFlow(): StateFlow<Long> {
    if (!autoBytesLoaded) {
      autoBytesLoaded = true
      refreshAutoBytes()
    }
    return autoBytes
  }

  /** Records a chapter the prefetch just published. */
  internal fun recordAuto(
    ref: OnlineChapterRef,
    bytes: Long,
    nowMs: Long,
  ) {
    synchronized(ownershipLock) {
      if (ref in manualChapters || !isCached(ref)) return
      autoIndex.record(ref, bytes, nowMs)
      refreshAutoBytes()
    }
  }

  /** A manual request owns an existing file and any prefetch that is still publishing it. */
  internal fun retainManually(ref: OnlineChapterRef): Boolean {
    synchronized(ownershipLock) {
      manualChapters.add(ref)
      autoIndex.remove(ref)
      refreshAutoBytes()
      return isCached(ref)
    }
  }

  /** Drops a prefetched chapter's file together with its index entry. */
  internal fun dropAuto(ref: OnlineChapterRef) {
    synchronized(ownershipLock) {
      if (autoIndex.entryFor(ref) == null) return
      deleteFile(ref)
      autoIndex.remove(ref)
      refreshAutoBytes()
    }
  }

  /**
   * Free space left on the volume; 0 when the platform cannot tell. The
   * allocatable bytes lint suggests would also count other apps' clearable
   * cache as available, and the prefetch budget must stay inside what this
   * volume can really hold without evicting someone else's data.
   */
  @SuppressLint("UsableSpace")
  internal fun usableSpaceBytes(): Long = runCatching { root.usableSpace }.getOrDefault(0L)

  /** Deletes the cached file of [ref]; the caller owns its index entry. */
  internal fun deleteFile(ref: OnlineChapterRef) {
    fileFor(ref).delete()
  }

  /** The final (complete only) file of [ref]; absent when not cached. */
  public fun fileFor(ref: OnlineChapterRef): File {
    return File(File(File(root, safe(ref.source)), safe(ref.bookId)), safe(ref.chapterId) + EXTENSION)
  }

  /** True when a complete file of [ref] is stored. */
  public fun isCached(ref: OnlineChapterRef): Boolean {
    val file = fileFor(ref)
    return file.exists() && file.length() > 0L
  }

  /** How many complete chapters of a book are stored. */
  public fun cachedFileCount(
    source: String,
    bookId: String,
  ): Int {
    val dir = File(File(root, safe(source)), safe(bookId))
    return dir.listFiles()?.count { it.isFile && it.name.endsWith(EXTENSION) && it.length() > 0L } ?: 0
  }

  /** How many bytes of complete chapters of a book are stored. */
  public fun cachedBytes(
    source: String,
    bookId: String,
  ): Long {
    val dir = File(File(root, safe(source)), safe(bookId))
    return dir.listFiles()
      ?.filter { it.isFile && it.name.endsWith(EXTENSION) }
      ?.sumOf { it.length() } ?: 0L
  }

  /**
   * Drops every cached chapter of a book (including partial downloads).
   * Returns true when anything was removed.
   */
  public fun clearBook(
    source: String,
    bookId: String,
  ): Boolean {
    val dir = File(File(root, safe(source)), safe(bookId))
    val canonicalRoot = runCatching { root.canonicalFile }.getOrNull() ?: return false
    val canonicalDir = runCatching { dir.canonicalFile }.getOrNull() ?: return false
    val expectedDir = File(File(canonicalRoot, safe(source)), safe(bookId))
    if (canonicalDir != expectedDir || canonicalDir.parentFile?.parentFile != canonicalRoot) return false
    synchronized(ownershipLock) {
      clearEpochs.merge("$source|$bookId", 1) { current, _ -> current + 1 }
      manualChapters.removeAll { it.source == source && it.bookId == bookId }
      autoIndex.removeBook(source, bookId)
      refreshAutoBytes()
      if (!canonicalDir.exists()) return false
      return canonicalDir.deleteRecursively()
    }
  }

  /** Deletes the chapters the prefetch stored of one book; manual files stay. */
  internal fun clearAuto(
    source: String,
    bookId: String,
  ): Int {
    synchronized(ownershipLock) {
      // A prefetch already in flight must not republish after this cleanup.
      clearEpochs.merge("$source|$bookId", 1) { current, _ -> current + 1 }
      var dropped = 0
      for (entry in autoIndex.entries()) {
        if (entry.source != source || entry.bookId != bookId) continue
        val ref = OnlineChapterRef(entry.source, entry.bookId, entry.chapterId)
        if (fileFor(ref).exists()) dropped++
        deleteFile(ref)
        autoIndex.remove(ref)
      }
      refreshAutoBytes()
      return dropped
    }
  }

  private fun refreshAutoBytes() {
    autoBytes.value = autoIndex.totalBytes()
  }

  /** The scratch file a download of [ref] is written to. */
  internal fun tmpFileFor(ref: OnlineChapterRef): File {
    val final = fileFor(ref)
    return File(final.parent, final.name + TMP_SUFFIX)
  }

  /** Publishes a finished download of [ref]; false when there is nothing complete to publish. */
  internal fun completeDownload(ref: OnlineChapterRef): Boolean = completeDownload(ref) { true }

  internal fun completeDownload(
    ref: OnlineChapterRef,
    stillWanted: () -> Boolean,
  ): Boolean {
    synchronized(ownershipLock) {
      val tmp = tmpFileFor(ref)
      if (!stillWanted() || !tmp.exists() || tmp.length() <= 0L) {
        tmp.delete()
        return false
      }
      val dest = fileFor(ref)
      if (dest.exists()) dest.delete()
      return tmp.renameTo(dest)
    }
  }

  /** Drops a partial download of [ref], e.g. after a cancellation. */
  internal fun discardTmp(ref: OnlineChapterRef) {
    tmpFileFor(ref).delete()
  }

  private fun safe(segment: String): String {
    if (segment.isEmpty()) return "%EMPTY"
    if (segment == ".") return "%2E"
    if (segment == "..") return "%2E%2E"
    val encoded = URLEncoder.encode(segment, Charsets.UTF_8.name()).replace("+", "%20")
    if (encoded.length <= MAX_SEGMENT_LENGTH) return encoded
    // very long ids would overflow the file name limit: hash them instead
    return MessageDigest.getInstance("SHA-256")
      .digest(segment.toByteArray(Charsets.UTF_8))
      .joinToString("") { "%02x".format(it) }
  }

  internal companion object {
    const val CACHE_DIR = "online_chapters"
    const val AUTO_INDEX_FILE = "online_auto_cache.json"
    const val EXTENSION = ".audio"
    const val TMP_SUFFIX = ".tmp"
    const val MAX_SEGMENT_LENGTH = 100
  }
}
