package voice.core.podcast

import android.app.Application
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import voice.core.logging.api.Logger
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap

@Inject
public class PodcastStoreFactory internal constructor(private val context: Application) {

  internal val json: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
  }

  internal fun feeds(): DataStore<List<PodcastFeed>> {
    return create(
      serializer = ListSerializer(PodcastFeed.serializer()),
      defaultValue = emptyList(),
      fileName = "podcastFeeds",
    )
  }

  /**
   * The folder file. Created through the same [PodcastDataStoreSerializer] as the
   * feed store so both share the tolerant JSON config, but its own file: a
   * folder rename must not rewrite the subscription list.
   */
  internal fun folders(): DataStore<PodcastFoldersState> {
    return create(
      serializer = PodcastFoldersState.serializer(),
      defaultValue = PodcastFoldersState(),
      fileName = "podcastFolders",
    )
  }

  private fun <T> create(
    serializer: KSerializer<T>,
    defaultValue: T,
    fileName: String,
  ): DataStore<T> {
    return DataStoreFactory.create(
      serializer = PodcastDataStoreSerializer(defaultValue, json, serializer),
    ) {
      File(context.applicationContext.filesDir, "datastore/$fileName")
    }
  }
}

internal class PodcastDataStoreSerializer<T>(
  override val defaultValue: T,
  private val json: Json,
  private val serializer: KSerializer<T>,
) : Serializer<T> {

  @OptIn(ExperimentalSerializationApi::class)
  override suspend fun readFrom(input: InputStream): T {
    return try {
      json.decodeFromStream(serializer, input)
    } catch (e: SerializationException) {
      Logger.w(e, "Could not decode podcast feeds DataStore, falling back to default")
      defaultValue
    }
  }

  @OptIn(ExperimentalSerializationApi::class)
  override suspend fun writeTo(
    t: T,
    output: OutputStream,
  ) {
    json.encodeToStream(serializer, t, output)
  }
}

@Serializable
private data class StoredPodcastEpisodes(
  val feedId: String,
  val episodes: List<PodcastEpisode>,
)

public class PodcastEpisodeStore(private val baseDir: File) {

  private val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
  }

  private val mutex = Mutex()
  private val cache = ConcurrentHashMap<String, List<PodcastEpisode>>()
  private val _loaded = MutableStateFlow<Map<String, List<PodcastEpisode>>>(emptyMap())

  public val loadedEpisodes: StateFlow<Map<String, List<PodcastEpisode>>> = _loaded

  public suspend fun episodes(feedId: String): List<PodcastEpisode> {
    cache[feedId]?.let { return it }
    val stored = withContext(Dispatchers.IO) {
      read(file(feedId))
    }
    if (stored == null || stored.feedId != feedId) return emptyList()
    cache[feedId] = stored.episodes
    publish()
    return stored.episodes
  }

  public suspend fun put(
    feedId: String,
    episodes: List<PodcastEpisode>,
  ) {
    mutex.withLock {
      putLocked(feedId, episodes)
    }
  }

  public suspend fun remove(feedId: String) {
    mutex.withLock {
      cache.remove(feedId)
      publish()
      withContext(Dispatchers.IO) {
        file(feedId).delete()
      }
    }
  }

  public suspend fun loadAll() {
    val stored = withContext(Dispatchers.IO) {
      baseDir.listFiles()
        ?.filter { it.isFile && it.extension == "json" }
        ?.mapNotNull { file -> read(file) }
        .orEmpty()
    }
    stored.forEach { entry -> cache.putIfAbsent(entry.feedId, entry.episodes) }
    publish()
  }

  @OptIn(ExperimentalSerializationApi::class)
  private suspend fun putLocked(
    feedId: String,
    episodes: List<PodcastEpisode>,
  ) {
    withContext(Dispatchers.IO) {
      val target = file(feedId)
      target.parentFile?.mkdirs()
      val tmp = File(target.parentFile, target.name + ".tmp")
      try {
        tmp.outputStream().use { out ->
          json.encodeToStream(StoredPodcastEpisodes.serializer(), StoredPodcastEpisodes(feedId, episodes), out)
        }
        if (!tmp.renameTo(target)) {
          target.delete()
          check(tmp.renameTo(target)) { "Could not replace $target with $tmp" }
        }
      } catch (e: Exception) {
        tmp.delete()
        throw e
      }
    }
    cache[feedId] = episodes
    publish()
  }

  @OptIn(ExperimentalSerializationApi::class)
  private fun read(file: File): StoredPodcastEpisodes? {
    return runCatching {
      file.takeIf(File::isFile)?.let {
        it.inputStream().use { input ->
          json.decodeFromStream(StoredPodcastEpisodes.serializer(), input)
        }
      }
    }.onFailure { Logger.w("Could not read stored podcast episodes ${file.name}: $it") }
      .getOrNull()
  }

  private fun file(feedId: String): File {
    val safeName = feedId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
      .ifEmpty { PodcastIds.feedIdForUrl(feedId) }
    return File(baseDir, "$safeName.json")
  }

  private fun publish() {
    _loaded.value = cache.toMap()
  }

  public companion object {
    public const val EPISODES_DIR: String = "podcast_episodes"
  }
}
