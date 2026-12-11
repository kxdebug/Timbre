package voice.core.data.repo

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.ChapterId
import voice.core.data.PlaybackPosition
import voice.core.data.repo.internals.dao.BookContentDao
import java.util.concurrent.ConcurrentHashMap

public class BookContentRepoImpl internal constructor(
  private val dao: BookContentDao,
  private val legacyStateClaimer: LegacyStateClaimer?,
) : BookContentRepo {

  public constructor(dao: BookContentDao) : this(dao, null)

  private val cacheMutex = Mutex()
  private var cacheFilled = false
  private val cache = MutableStateFlow<List<BookContent>?>(null)

  /**
   * Positions published by [publishPosition], one flow per book. A single
   * StateFlow of a map would copy the whole library on every update several
   * times per second; per-book flows keep a position update O(1).
   */
  private val positions = ConcurrentHashMap<BookId, MutableStateFlow<PlaybackPosition?>>()

  private suspend fun fillCache() {
    if (cacheFilled) return
    cacheMutex.withLock {
      if (cacheFilled) return@withLock
      cache.value = dao.all()
      cacheFilled = true
    }
  }

  override fun flow(): Flow<List<BookContent>> {
    return cache.onStart { fillCache() }.filterNotNull()
  }

  override suspend fun all(): List<BookContent> {
    fillCache()
    return cache.value!!
  }

  override fun flow(id: BookId): Flow<BookContent?> {
    return cache.onStart { fillCache() }
      .filterNotNull()
      .map { contents -> contents.find { it.id == id } }
      .distinctUntilChanged()
  }

  override suspend fun get(id: BookId): BookContent? {
    fillCache()
    return cache.value!!.find { it.id == id }
  }

  override suspend fun getOrPut(
    id: BookId,
    defaultValue: () -> BookContent,
  ): BookContent {
    fillCache()
    return cacheMutex.withLock {
      cache.value!!.find { it.id == id } ?: defaultValue().also { content ->
        require(content.id == id) { "Creating a book cannot change its id" }
        storeLocked(content, persist = true)
      }
    }
  }

  override suspend fun update(
    id: BookId,
    persist: Boolean,
    transform: (BookContent) -> BookContent,
  ): BookContent? {
    fillCache()
    return cacheMutex.withLock {
      val current = cache.value!!.find { it.id == id } ?: return@withLock null
      val updated = transform(current)
      require(updated.id == id) { "Updating a book cannot change its id" }
      withContext(NonCancellable) {
        if (persist && dao.updateExisting(updated) == 0) {
          cache.update { contents -> contents!!.filterNot { it.id == id } }
          return@withContext null
        }
        cache.update { contents -> contents!!.map { if (it.id == id) updated else it } }
        updated
      }
    }
  }

  override suspend fun claimLegacyState(
    id: BookId,
    chapters: List<ChapterId>,
  ): BookContent? {
    fillCache()
    return cacheMutex.withLock {
      cache.value!!.find { it.id == id }?.let { return@withLock it }
      val claimer = legacyStateClaimer ?: return@withLock null
      withContext(NonCancellable) {
        val claimed = claimer.claim(id, chapters, cache.value!!) ?: return@withContext null
        cache.update { contents ->
          contents!!.filterNot { it.id == id || it.id == claimed.previousId } + claimed.content
        }
        claimed.content
      }
    }
  }

  override suspend fun setAllInactiveExcept(ids: List<BookId>) {
    fillCache()
    cacheMutex.withLock {
      val activeIds = ids.toHashSet()
      val changed = cache.value!!
        // Remote playlists (cloud drives, WebDAV mappings, online sources) are owned by
        // their own playback flows, not by the local scanner. Reusing [isLocalBook] keeps
        // this in step with the shelf and search filters instead of repeating the scheme list.
        .filter { it.id.isLocalBook() && it.isActive != (it.id in activeIds) }
        .map { it.copy(isActive = it.id in activeIds) }
      if (changed.isEmpty()) return@withLock

      withContext(NonCancellable) {
        dao.insertAll(changed)
        val byId = changed.associateBy { it.id }
        cache.update { contents -> contents!!.map { byId[it.id] ?: it } }
      }
    }
  }

  override suspend fun put(
    content: BookContent,
    persist: Boolean,
  ) {
    fillCache()
    cacheMutex.withLock { storeLocked(content, persist) }
  }

  private suspend fun storeLocked(
    content: BookContent,
    persist: Boolean,
  ) {
    withContext(NonCancellable) {
      if (persist) dao.insert(content)
      cache.update { contents ->
        contents!!.filterNot { it.id == content.id } + content
      }
    }
  }

  override fun positionFlow(id: BookId): Flow<PlaybackPosition?> {
    return positionState(id)
  }

  override suspend fun publishPosition(
    id: BookId,
    chapterId: ChapterId,
    positionInChapter: Long,
  ) {
    // MutableStateFlow drops equal values, so an unchanged position does not
    // wake up the UI either
    positionState(id).value = PlaybackPosition(
      chapterId = chapterId,
      positionInChapter = positionInChapter,
    )
  }

  private fun positionState(id: BookId): MutableStateFlow<PlaybackPosition?> {
    return positions.computeIfAbsent(id) { MutableStateFlow(null) }
  }

  override suspend fun refreshFromDatabase() {
    cacheMutex.withLock {
      cache.value = dao.all()
      cacheFilled = true
    }
  }
}
