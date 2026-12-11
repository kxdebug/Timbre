package voice.core.data.repo

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.repo.internals.dao.ChapterDao
import voice.core.data.runForMaxSqlVariableNumber
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
public class ChapterRepoImpl(private val dao: ChapterDao) : ChapterRepo {

  private val dbMutex = Mutex()

  // Reading a cached chapter must not lock: assembling a book resolves every
  // chapter, and the scanner holds the lock for whole database transactions.
  // With a lock on every read, playing a big book while it is scanned turns
  // into thousands of waits behind database writes.
  private val cache = ConcurrentHashMap<ChapterId, Optional<Chapter>>()

  // Writes are batched by the scanner, so the buffer only has to absorb a
  // burst: dropping the oldest signal is fine, every consumer re-reads the
  // current rows when it is notified.
  private val _changes = MutableSharedFlow<ChapterId>(
    extraBufferCapacity = 64,
    onBufferOverflow = BufferOverflow.DROP_OLDEST,
  )

  override val changes: Flow<ChapterId> = _changes.asSharedFlow()

  override suspend fun get(id: ChapterId): Chapter? {
    // this does not use getOrPut because a `null` value should also be cached
    cache[id]?.let { return it.orElse(null) }
    return dbMutex.withLock {
      cache[id]?.let { return it.orElse(null) }
      val chapter = dao.chapter(id)
      cache[id] = Optional.ofNullable(chapter)
      chapter
    }
  }

  override suspend fun prefetch(ids: Collection<ChapterId>) {
    if (ids.isEmpty()) return
    // containsKey, not `in`: `in` on a ConcurrentHashMap calls the legacy
    // contains method, which checks the values instead of the keys
    if (ids.all { cache.containsKey(it) }) return
    dbMutex.withLock {
      val missing = ids.filter { !cache.containsKey(it) }
        .distinct()
      missing
        .runForMaxSqlVariableNumber {
          dao.chapters(it)
        }
        .forEach { cache[it.id] = Optional.of(it) }
      // remember ids that don't exist as null so we don't query them again
      missing.forEach { cache.putIfAbsent(it, Optional.empty()) }
    }
  }

  override suspend fun put(chapter: Chapter) {
    dbMutex.withLock {
      kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
        dao.insert(chapter)
        cache[chapter.id] = Optional.of(chapter)
        _changes.tryEmit(chapter.id)
      }
    }
  }

  override suspend fun updateDurationIfPresent(
    id: ChapterId,
    expectedDuration: Long,
    duration: Long,
  ): Boolean {
    return dbMutex.withLock {
      kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
        val changed = dao.updateDurationIfPresent(id, expectedDuration, duration) != 0
        val latest = dao.chapter(id)
        cache[id] = Optional.ofNullable(latest)
        if (changed) _changes.tryEmit(id)
        changed
      }
    }
  }

  override suspend fun putAll(chapters: Collection<Chapter>) {
    if (chapters.isEmpty()) return
    dbMutex.withLock {
      kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
        dao.insertAll(chapters.toList())
        chapters.forEach {
          cache[it.id] = Optional.of(it)
          _changes.tryEmit(it.id)
        }
      }
    }
  }

  override suspend fun invalidateCache() {
    dbMutex.withLock {
      cache.clear()
    }
  }
}
