package voice.core.update

import android.app.Application
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.Qualifier
import dev.zacsweers.metro.SingleIn
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.io.OutputStream

@Qualifier
annotation class AvailableUpdateStore

@ContributesTo(AppScope::class)
interface UpdateStoreModule {
  @Provides
  @SingleIn(AppScope::class)
  @AvailableUpdateStore
  fun availableUpdateStore(application: Application): DataStore<UpdateAvailable?> = DataStoreFactory.create(
    serializer = AvailableUpdateSerializer,
    corruptionHandler = ReplaceFileCorruptionHandler<UpdateAvailable?> { null },
    produceFile = { File(application.filesDir, "datastore/availableUpdate") },
  )
}

internal object AvailableUpdateSerializer : Serializer<UpdateAvailable?> {
  private val json = Json { ignoreUnknownKeys = true }
  private val serializer = UpdateAvailable.serializer().nullable
  override val defaultValue: UpdateAvailable? = null

  override suspend fun readFrom(input: InputStream): UpdateAvailable? = try {
    json.decodeFromString(serializer, input.readBytes().decodeToString())
  } catch (failure: SerializationException) {
    throw CorruptionException("Could not read the available update", failure)
  }

  override suspend fun writeTo(
    t: UpdateAvailable?,
    output: OutputStream,
  ) {
    output.write(json.encodeToString(serializer, t).encodeToByteArray())
  }
}
