package voice.core.cloudDrive

import android.net.Uri
import androidx.datastore.core.DataStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import voice.core.data.BookId
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

@SingleIn(AppScope::class)
@Inject
public class CloudDriveLibrary(
  providerSet: Set<@JvmSuppressWildcards CloudDriveProvider>,
  internal val store: DataStore<CloudDriveState>,
  private val secrets: CloudDriveSecrets,
) {
  public val providers: List<CloudDriveProvider> = providerSet.sortedBy { it.id }
  private val accountLocks = ConcurrentHashMap<String, Mutex>()
  private val streamCache = LinkedHashMap<String, CachedStream>()
  private val lastMappingRefreshNanos = ConcurrentHashMap<Pair<String, String>, Long>()

  /** Folders kept in memory; the least recently used one is dropped past this. */
  private val listedFolders = object : LinkedHashMap<String, List<CloudDriveEntry>>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<CloudDriveEntry>>): Boolean {
      return size > LISTED_FOLDER_LIMIT
    }
  }
  private val listedFolderGate = Mutex()

  public fun accounts(): Flow<List<CloudDriveAccount>> = store.data
    .map { state -> state.accounts.filter { it.encryptedCookie.isNotEmpty() } }.distinctUntilChanged()

  public fun mappings(): Flow<List<CloudDriveMapping>> = store.data.map { it.directoryMappings() }.distinctUntilChanged()

  public fun indexedFolders(): Flow<List<CloudDriveIndexedFolder>> = store.data
    .map { state -> state.collectIndexedFolders() }
    .distinctUntilChanged()

  /**
   * Lists the top level of every mounted directory whose account is still signed in
   * so subfolder books added before indexing (or added remotely) become searchable.
   * Already-indexed directories skip repeated refreshes within [MAPPING_REFRESH_TTL_NANOS]
   * unless [force] is true.
   */
  public suspend fun refreshMappedFolders(force: Boolean = false): Unit = coroutineScope {
    val state = store.data.first()
    val activeAccountIds = state.accounts
      .asSequence()
      .filter { it.encryptedCookie.isNotEmpty() }
      .mapTo(hashSetOf()) { it.id }
    val now = System.nanoTime()
    val mappingsToRefresh = state.directoryMappings().filter { mapping ->
      if (mapping.accountId !in activeAccountIds) return@filter false
      if (force) return@filter true
      val last = lastMappingRefreshNanos[mapping.accountId to mapping.entry.id]
      last == null || now - last >= MAPPING_REFRESH_TTL_NANOS
    }
    if (mappingsToRefresh.isEmpty()) return@coroutineScope
    mappingsToRefresh.map { mapping ->
      async {
        try {
          // a refresh must always re-walk the drive; the listing cache only
          // serves the back-and-forth of the browse screen
          val _ = browse(mapping.accountId, mapping.entry.id, refresh = true)
          lastMappingRefreshNanos[mapping.accountId to mapping.entry.id] = System.nanoTime()
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (_: Exception) {
          // Keep cached folder index intact when offline or expired.
        }
      }
    }.awaitAll()
  }

  public suspend fun mapFolder(
    accountId: String,
    entry: CloudDriveEntry,
  ) {
    require(entry.isDirectory)
    store.updateData { state ->
      val account = state.accounts.firstOrNull { it.id == accountId && it.encryptedCookie.isNotEmpty() }
        ?: throw CloudDriveAuthenticationException()
      state.copy(
        mappings = state.directoryMappings().filterNot { it.accountId == accountId && it.entry.id == entry.id } +
          CloudDriveMapping(accountId, account.providerId, entry),
        sources = state.sources.filterNot { it.entry.isDirectory },
      ).withEntries(mapOf(CloudDriveUri.create(account.providerId, accountId, entry.id).toString() to entry))
    }
  }

  public suspend fun removeMapping(
    accountId: String,
    folderId: String,
  ) {
    store.updateData { state ->
      state.copy(
        mappings = state.directoryMappings().filterNot { it.accountId == accountId && it.entry.id == folderId },
        sources = state.sources.filterNot { it.entry.isDirectory },
      )
    }
  }

  /**
   * Every folder the current mappings can still reach, as `accountId to entryId`.
   *
   * [removeMapping] only drops the shortcut and leaves the cached folder tree
   * and the book records of that folder in place, so a book id has to be
   * checked against this set before it may count as part of the shelf.
   */
  public suspend fun mappedFolderIds(): Set<Pair<String, String>> {
    val state = store.data.first()
    val roots = state.directoryMappings()
    if (roots.isEmpty()) return emptySet()
    val seen = HashSet<Pair<String, String>>()
    val queue = ArrayDeque<Pair<String, String>>()
    for (mapping in roots) {
      val key = mapping.accountId to mapping.entry.id
      if (seen.add(key)) queue.addLast(key)
    }
    while (queue.isNotEmpty()) {
      val (accountId, entryId) = queue.removeFirst()
      val parentKey = CloudDriveUri.create(accountId.substringBefore(':'), accountId, entryId).toString()
      for (childId in state.folderChildren[parentKey].orEmpty()) {
        val key = accountId to childId
        if (seen.add(key)) queue.addLast(key)
      }
    }
    return seen
  }

  /**
   * The full path of a folder, from the top of the drive down to it.
   *
   * A book id is a flat folder id, so the breadcrumb has to be rebuilt from the
   * cached tree. See [folderPaths] for the batched form.
   */
  public suspend fun folderPath(
    accountId: String,
    entryId: String,
  ): String? {
    return folderPaths(accountId, listOf(entryId))[entryId]
  }

  /**
   * The paths of several folders of one account, built in a single pass.
   *
   * The walk goes up through [CloudDriveState.folderChildren] instead of down
   * from the mappings, so a folder whose mapping was removed still resolves. It
   * stops at the first parent the cache has no name for, which is usually the
   * drive root, and keeps what it already collected. Folders the cache never
   * saw are absent from the result.
   */
  public suspend fun folderPaths(
    accountId: String,
    entryIds: Collection<String>,
  ): Map<String, String> {
    if (entryIds.isEmpty()) return emptyMap()
    val state = store.data.first()
    val providerId = accountId.substringBefore(':')
    fun keyOf(id: String): String = CloudDriveUri.create(providerId, accountId, id).toString()
    fun nameOf(id: String): String? = state.entries[keyOf(id)]?.name
    val parentOf = HashMap<String, String>()
    for ((parentKey, children) in state.folderChildren) {
      val ref = CloudDriveUri.parse(Uri.parse(parentKey)) ?: continue
      if (ref.accountId != accountId) continue
      for (child in children) parentOf[child] = ref.fileId
    }
    val result = HashMap<String, String>(entryIds.size)
    for (entryId in entryIds) {
      val parts = ArrayList<String>()
      val first = nameOf(entryId) ?: continue
      parts += first
      var current = entryId
      var depth = 0
      while (depth++ < MAX_FOLDER_DEPTH) {
        val parent = parentOf[current] ?: break
        val name = nameOf(parent) ?: break
        parts += name
        current = parent
      }
      result[entryId] = parts.asReversed().joinToString("/")
    }
    return result
  }

  public suspend fun login(
    providerId: String,
    cookie: String,
  ): CloudDriveAccount = withContext(Dispatchers.IO) {
    val result = provider(providerId).login(cookie)
    require(result.accountId.isNotBlank())
    val account = CloudDriveAccount("$providerId:${result.accountId}", providerId, result.name, secrets.encrypt(result.cookie))
    accountLock(account.id).withLock {
      store.updateData { state ->
        state.copy(
          accounts = listOf(account) + state.accounts.filterNot { it.id == account.id }.map {
            if (it.providerId == providerId) it.copy(encryptedCookie = "") else it
          },
        )
      }
      synchronized(streamCache) { streamCache.clear() }
      lastMappingRefreshNanos.keys.removeAll { it.first == account.id }
    }
    account
  }

  public suspend fun logout(accountId: String): Unit = withContext(Dispatchers.IO) {
    accountLock(accountId).withLock {
      store.updateData { state ->
        state.copy(
          accounts = state.accounts.map { if (it.id == accountId) it.copy(encryptedCookie = "") else it },
          // nothing of that account can be resolved anymore, so its metadata
          // would only keep growing the store
          entries = state.entries.filterKeys { CloudDriveUri.parse(Uri.parse(it))?.accountId != accountId },
          folderChildren = state.folderChildren.filterKeys { CloudDriveUri.parse(Uri.parse(it))?.accountId != accountId },
        )
      }
      synchronized(streamCache) { streamCache.clear() }
      lastMappingRefreshNanos.keys.removeAll { it.first == accountId }
    }
  }

  /**
   * Lists [folderId], reusing a listing taken earlier in this process.
   *
   * A folder with thousands of entries costs one network walk per visit, and
   * coming back to it is the common case. Nothing is written to disk: closing
   * the app drops the whole cache. Pass [refresh] when the user asked to try
   * again so the next visit sees whatever changed on the drive.
   */
  public suspend fun browse(
    accountId: String,
    folderId: String,
    refresh: Boolean = false,
  ): List<CloudDriveEntry> = withContext(Dispatchers.IO) {
    val key = "$accountId|$folderId"
    if (!refresh) {
      listedFolderGate.withLock { listedFolders[key] }?.let { return@withContext it }
    }
    listedFolderGate.withLock { listedFolders.remove(key) }
    val account = accountLock(accountId).withLock { account(accountId) }
    // The listing is a long network walk. Holding the account lock for it would
    // stall playback, which resolves through the same lock.
    val listing = provider(account.providerId).list(cookie(account), folderId)
    val entries = listing.entries.distinctBy { it.id }
    accountLock(accountId).withLock {
      store.updateData { state ->
        val metadata = entries.associateBy { CloudDriveUri.create(account.providerId, accountId, it.id).toString() }
        val parentKey = CloudDriveUri.create(account.providerId, accountId, folderId).toString()
        state
          .withEntries(metadata)
          .withFolderChildren(parentKey, entries.filter { it.isDirectory }.map { it.id })
      }
      refreshCookie(account, listing.refreshedCookie)
    }
    listedFolderGate.withLock { listedFolders[key] = entries }
    entries
  }

  public fun bookId(
    accountId: String,
    entryId: String,
  ): BookId = BookId(CloudDriveUri.create(accountId.substringBefore(':'), accountId, entryId))

  public suspend fun resolve(
    uri: Uri,
    forceRefresh: Boolean = false,
  ): CloudDriveStream = withContext(Dispatchers.IO) {
    val ref = CloudDriveUri.parse(uri) ?: throw IOException("Invalid cloud drive file")
    accountLock(ref.accountId).withLock {
      val account = account(ref.accountId)
      if (account.providerId != ref.providerId) throw IOException("Cloud drive account mismatch")
      val credential = cookie(account)
      val key = uri.toString()
      val now = System.nanoTime()
      if (!forceRefresh) {
        val cached = synchronized(streamCache) { streamCache[key] }
        if (cached != null && now - cached.createdAt < STREAM_TTL_NANOS) return@withLock cached.stream
      }
      val stream = provider(ref.providerId).resolve(credential, ref.fileId)
      refreshCookie(account, stream.refreshedCookie)
      synchronized(streamCache) {
        streamCache.remove(key)
        streamCache[key] = CachedStream(now, stream)
        while (streamCache.size > 16) streamCache.remove(streamCache.keys.first())
      }
      stream
    }
  }

  internal suspend fun metadata(uri: Uri): CloudDriveEntry? = store.data.first().entries[uri.toString()]

  private fun provider(id: String): CloudDriveProvider = providers.firstOrNull { it.id == id }
    ?: throw IOException("Cloud drive provider unavailable")

  private suspend fun account(id: String): CloudDriveAccount = store.data.first().accounts.firstOrNull { it.id == id }
    ?: throw CloudDriveAuthenticationException()

  private fun cookie(account: CloudDriveAccount): String = account.encryptedCookie.takeIf(String::isNotEmpty)
    ?.let(secrets::decrypt)?.takeIf(String::isNotBlank) ?: throw CloudDriveAuthenticationException()

  private fun accountLock(id: String): Mutex = accountLocks.computeIfAbsent(id.substringBefore(':')) { Mutex() }

  private suspend fun refreshCookie(
    account: CloudDriveAccount,
    value: String?,
  ) {
    if (value.isNullOrBlank() || value == cookie(account)) return
    val encrypted = secrets.encrypt(value)
    synchronized(streamCache) {
      streamCache.keys.removeAll { CloudDriveUri.parse(Uri.parse(it))?.accountId == account.id }
    }
    store.updateData { state ->
      state.copy(
        accounts = state.accounts.map { current ->
          if (current.id == account.id &&
            current.encryptedCookie == account.encryptedCookie
          ) {
            current.copy(encryptedCookie = encrypted)
          } else {
            current
          }
        },
      )
    }
  }

  private class CachedStream(
    val createdAt: Long,
    val stream: CloudDriveStream,
  )

  private companion object {
    const val STREAM_TTL_NANOS = 120_000_000_000L

    /** Folders kept in memory; the least recently used one is dropped past this. */
    const val LISTED_FOLDER_LIMIT = 64

    /** Guards [folderPath] against a cycle a corrupted store could contain. */
    const val MAX_FOLDER_DEPTH = 64

    /**
     * Upper bound of the persisted entry metadata. The store is rewritten as a
     * whole on every browse, so an unbounded map made each folder open slower
     * than the one before it. The oldest entries are dropped first; a dropped
     * entry is fetched again by the listing that produces it.
     */
    const val MAX_PERSISTED_ENTRIES = 20_000
    const val MAPPING_REFRESH_TTL_NANOS = 60_000_000_000L
  }

  /** Merges [metadata] into the store and keeps the entry and child maps within bounds. */
  private fun CloudDriveState.withEntries(metadata: Map<String, CloudDriveEntry>): CloudDriveState {
    if (metadata.isEmpty()) return this
    val merged = entries + metadata
    if (merged.size <= MAX_PERSISTED_ENTRIES) return copy(entries = merged)
    // a map keeps its insertion order, so the entries listed longest ago go first
    val kept = merged.entries.drop(merged.size - MAX_PERSISTED_ENTRIES)
    val keptMap = kept.associateTo(LinkedHashMap()) { it.key to it.value }
    val prunedChildren = folderChildren.mapNotNull { (parentKey, childIds) ->
      val ref = CloudDriveUri.parse(Uri.parse(parentKey)) ?: return@mapNotNull null
      val survivingIds = childIds.filter { childId ->
        val childKey = CloudDriveUri.create(ref.providerId, ref.accountId, childId).toString()
        childKey in keptMap
      }
      if (survivingIds.isEmpty()) null else parentKey to survivingIds
    }.toMap()
    return copy(entries = keptMap, folderChildren = prunedChildren)
  }

  private fun CloudDriveState.withFolderChildren(
    parentKey: String,
    childDirectoryIds: List<String>,
  ): CloudDriveState {
    val updated = if (childDirectoryIds.isEmpty()) {
      folderChildren - parentKey
    } else {
      folderChildren + (parentKey to childDirectoryIds)
    }
    return copy(folderChildren = updated)
  }
}

public data class CloudDriveIndexedFolder(
  val accountId: String,
  val providerId: String,
  val entry: CloudDriveEntry,
  val parentName: String?,
)

private fun CloudDriveState.collectIndexedFolders(): List<CloudDriveIndexedFolder> {
  val roots = directoryMappings()
  if (roots.isEmpty()) return emptyList()
  val seen = HashSet<Pair<String, String>>()
  val queue = ArrayDeque<CloudDriveIndexedFolder>()
  val result = ArrayList<CloudDriveIndexedFolder>()
  for (mapping in roots) {
    val key = mapping.accountId to mapping.entry.id
    if (seen.add(key)) {
      val rootFolder = CloudDriveIndexedFolder(
        accountId = mapping.accountId,
        providerId = mapping.providerId,
        entry = mapping.entry,
        parentName = null,
      )
      result += rootFolder
      queue += rootFolder
    }
  }
  while (queue.isNotEmpty()) {
    val parent = queue.removeFirst()
    val parentKey = CloudDriveUri.create(parent.providerId, parent.accountId, parent.entry.id).toString()
    val childIds = folderChildren[parentKey].orEmpty()
    for (childId in childIds) {
      val childKey = CloudDriveUri.create(parent.providerId, parent.accountId, childId).toString()
      val childEntry = entries[childKey] ?: continue
      if (!childEntry.isDirectory) continue
      val dedupKey = parent.accountId to childEntry.id
      if (seen.add(dedupKey)) {
        val childFolder = CloudDriveIndexedFolder(
          accountId = parent.accountId,
          providerId = parent.providerId,
          entry = childEntry,
          parentName = parent.entry.name,
        )
        result += childFolder
        queue += childFolder
      }
    }
  }
  return result
}

private fun CloudDriveState.directoryMappings(): List<CloudDriveMapping> =
  (mappings + sources.filter { it.entry.isDirectory }.map { CloudDriveMapping(it.accountId, it.providerId, it.entry) })
    .distinctBy { it.accountId to it.entry.id }
