package voice.core.webdav

import android.app.Application
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.Qualifier
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import voice.core.logging.api.Logger
import java.io.File
import java.io.InputStream
import java.io.OutputStream

@Qualifier
public annotation class WebDavServersStore

@Qualifier
public annotation class WebDavBookSourcesStore

@Qualifier
public annotation class WebDavBackupTargetStore

@Qualifier
public annotation class WebDavAutoBackupSettingsStore

@Qualifier
public annotation class WebDavAutoBackupStateStore

internal class WebDavDataStoreSerializer<T>(
  override val defaultValue: T,
  private val json: Json,
  private val serializer: KSerializer<T>,
  private val fileName: String,
) : Serializer<T> {

  @OptIn(ExperimentalSerializationApi::class)
  override suspend fun readFrom(input: InputStream): T {
    return try {
      json.decodeFromStream(serializer, input)
    } catch (e: SerializationException) {
      // DataStore only runs the corruption handler for a CorruptionException.
      // Without this translation an unreadable file reaches the caller as a
      // plain decode error and takes the whole process down on startup.
      throw CorruptionException("Could not read $fileName", e)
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

@Inject
public class WebDavStoreFactory(private val context: Application) {

  private val json: Json = Json {
    ignoreUnknownKeys = true
  }

  internal fun <T> create(
    serializer: KSerializer<T>,
    defaultValue: T,
    fileName: String,
  ): DataStore<T> {
    return DataStoreFactory.create(
      serializer = WebDavDataStoreSerializer(defaultValue, json, serializer, fileName),
      // One unreadable file must not take the whole app with it: the store
      // falls back to its default instead of failing every reader for good.
      corruptionHandler = ReplaceFileCorruptionHandler {
        Logger.w("WebDAV store $fileName was unreadable and was reset")
        defaultValue
      },
      scope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
    ) {
      File(context.applicationContext.filesDir, "datastore/$fileName")
    }
  }
}

@ContributesTo(AppScope::class)
public interface WebDavGraph {

  @Provides
  @SingleIn(AppScope::class)
  @WebDavServersStore
  public fun webDavServersStore(factory: WebDavStoreFactory): DataStore<List<WebDavServer>> {
    return factory.create(
      serializer = ListSerializer(WebDavServer.serializer()),
      defaultValue = emptyList(),
      fileName = "webDavServers",
    )
  }

  @Provides
  @SingleIn(AppScope::class)
  @WebDavBookSourcesStore
  public fun webDavBookSourcesStore(factory: WebDavStoreFactory): DataStore<List<WebDavBookSource>> {
    return factory.create(
      serializer = ListSerializer(WebDavBookSource.serializer()),
      defaultValue = emptyList(),
      fileName = "webDavBookSources",
    )
  }

  @Provides
  @SingleIn(AppScope::class)
  @WebDavBackupTargetStore
  public fun webDavBackupTargetStore(factory: WebDavStoreFactory): DataStore<WebDavBackupTarget> {
    return factory.create(
      serializer = WebDavBackupTarget.serializer(),
      defaultValue = WebDavBackupTarget(),
      fileName = "webDavBackupTarget",
    )
  }

  @Provides
  @SingleIn(AppScope::class)
  @WebDavAutoBackupSettingsStore
  public fun webDavAutoBackupSettingsStore(factory: WebDavStoreFactory): DataStore<WebDavAutoBackupSettings> {
    return factory.create(
      serializer = WebDavAutoBackupSettings.serializer(),
      defaultValue = WebDavAutoBackupSettings(),
      fileName = "webDavAutoBackupSettings",
    )
  }

  @Provides
  @SingleIn(AppScope::class)
  @WebDavAutoBackupStateStore
  public fun webDavAutoBackupStateStore(factory: WebDavStoreFactory): DataStore<WebDavAutoBackupState> {
    return factory.create(
      serializer = WebDavAutoBackupState.serializer(),
      defaultValue = WebDavAutoBackupState(),
      fileName = "webDavAutoBackupState",
    )
  }
}
