package voice.core.data.backup

import androidx.datastore.core.DataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import voice.core.logging.api.Logger

/** A portable user preference and the validation applied before restoring it. */
public class SettingsBackupEntry<T>(
  public val key: String,
  private val store: DataStore<T>,
  private val serializer: KSerializer<T>,
  private val valid: (T) -> Boolean = { true },
) {

  internal suspend fun read(json: Json): JsonElement {
    return json.encodeToJsonElement(serializer, store.data.first())
  }

  internal suspend fun write(
    json: Json,
    element: JsonElement,
  ) {
    val value = json.decodeFromJsonElement(serializer, element)
    require(valid(value)) { "Invalid setting: $key" }
    store.updateData { value }
  }
}

/** Portable settings contributed by their owning module. Credentials and device state stay out. */
public class SettingsBackupContributor(
  override val id: String,
  private val entries: List<SettingsBackupEntry<*>>,
) : ShelfBackupContributor {

  private val json: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
  }

  override val kind: ShelfBackupKind = ShelfBackupKind.Settings

  override suspend fun save(selection: BackupBookSelection): ShelfBackupContribution {
    // A failed read must not produce an apparently successful but incomplete backup.
    val values = linkedMapOf<String, JsonElement>()
    for (entry in entries) values[entry.key] = entry.read(json)
    return ShelfBackupContribution(count = values.size, payload = JsonObject(values))
  }

  override suspend fun restore(
    payload: JsonElement,
    selection: BackupBookSelection,
  ): ShelfBackupRestore {
    val values = payload as? JsonObject ?: return ShelfBackupRestore(
      restored = 0,
      total = 0,
      warnings = listOf(id),
    )
    val warnings = mutableListOf<String>()
    var restored = 0
    for (entry in entries) {
      val element = values[entry.key] ?: continue
      try {
        entry.write(json, element)
        restored++
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        warnings += entry.key
        Logger.w(e, "Restore skipped the setting $id.${entry.key}")
      }
    }
    return ShelfBackupRestore(restored = restored, total = values.size, warnings = warnings)
  }
}
