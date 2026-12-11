package voice.core.cloudDrive

import android.app.Application
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.Qualifier
import dev.zacsweers.metro.SingleIn
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.io.File
import java.io.InputStream
import java.io.OutputStream

@Serializable
public enum class CloudDriveSourceMode { Book, Library }

/**
 * A source registration of an older version.
 *
 * Nothing writes these anymore: a cloud directory is mapped with
 * [CloudDriveLibrary.mapFolder] and browsed on demand. The type only stays so
 * that a store written by an older version still deserializes and its
 * directories still show up on the shelf.
 */
@Serializable
public data class CloudDriveSource(
  val accountId: String,
  val providerId: String,
  val entry: CloudDriveEntry,
  val mode: CloudDriveSourceMode = CloudDriveSourceMode.Book,
  val knownBooks: List<CloudDriveEntry> = emptyList(),
  val excludedIds: Set<String> = emptySet(),
)

@Serializable
public data class CloudDriveMapping(
  val accountId: String,
  val providerId: String,
  val entry: CloudDriveEntry,
)

@Serializable
public data class CloudDriveState(
  val accounts: List<CloudDriveAccount> = emptyList(),
  val sources: List<CloudDriveSource> = emptyList(),
  val mappings: List<CloudDriveMapping> = emptyList(),
  val entries: Map<String, CloudDriveEntry> = emptyMap(),
  val folderChildren: Map<String, List<String>> = emptyMap(),
)

internal object CloudDriveSerializer : Serializer<CloudDriveState> {
  private val json = Json { ignoreUnknownKeys = true }
  override val defaultValue: CloudDriveState = CloudDriveState()
  override suspend fun readFrom(input: InputStream): CloudDriveState = try {
    json.decodeFromString(input.readBytes().decodeToString())
  } catch (e: SerializationException) {
    // Do not discard registrations on an unreadable store: that could deactivate books.
    throw CorruptionException("Cannot read cloud drive settings", e)
  }
  override suspend fun writeTo(
    t: CloudDriveState,
    output: OutputStream,
  ) {
    output.write(json.encodeToString(CloudDriveState.serializer(), t).encodeToByteArray())
  }
}

@ContributesTo(AppScope::class)
public interface CloudDriveGraph {
  @Provides
  @SingleIn(AppScope::class)
  public fun cloudDriveStore(application: Application): DataStore<CloudDriveState> = DataStoreFactory.create(
    serializer = CloudDriveSerializer,
    produceFile = { File(application.noBackupFilesDir, "cloudDrive/settings.json") },
  )

  /**
   * One client for every cloud drive request. Media3 builds a fresh data source
   * per open and per retry, so a client created inside the factory gave each of
   * them its own connection pool and dispatcher.
   */
  @Provides
  @SingleIn(AppScope::class)
  @CloudDriveHttpClient
  public fun cloudDriveHttpClient(): OkHttpClient = OkHttpClient()
}

@Qualifier
public annotation class CloudDriveHttpClient
