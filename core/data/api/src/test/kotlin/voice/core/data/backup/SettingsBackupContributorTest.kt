package voice.core.data.backup

import androidx.datastore.core.DataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SettingsBackupContributorTest {

  private val theme = MemoryDataStore("system")
  private val playback = MemoryDataStore(PlaybackSettings())
  private val contributor = SettingsBackupContributor(
    "appSettings",
    listOf(
      SettingsBackupEntry("theme", theme, String.serializer()),
      SettingsBackupEntry("playback", playback, PlaybackSettings.serializer()),
    ),
  )

  @Test
  fun `save writes known keys and explicit default values as settings not books`() = runTest {
    val result = contributor.save(BackupBookSelection.Only(emptySet()))
    val payload = assertIs<JsonObject>(result.payload)

    assertEquals(ShelfBackupKind.Settings, contributor.kind)
    assertEquals(setOf("theme", "playback"), payload.keys)
    assertEquals(JsonPrimitive("system"), payload["theme"])
    assertEquals(Json.parseToJsonElement("""{"speed":1.0,"skipSilence":false}"""), payload["playback"])
    assertEquals(2, result.count)
    assertFalse(result.countsAsBook)
  }

  @Test
  fun `restore writes known keys and ignores unknown keys without resetting missing ones`() = runTest {
    theme.updateData { "dark" }
    playback.updateData { PlaybackSettings(speed = 1.5f, skipSilence = true) }

    val result = contributor.restore(
      Json.parseToJsonElement("""{"theme":"light","futureSetting":{"enabled":true}}"""),
    )

    assertEquals("light", theme.data.first())
    assertEquals(PlaybackSettings(1.5f, true), playback.data.first())
    assertEquals(1, result.restored)
    assertTrue(result.warnings.isEmpty())
    assertFalse(result.countsAsBook)
  }

  @Test
  fun `restore reads defaults for omitted fields and tolerates future nested keys`() = runTest {
    playback.updateData { PlaybackSettings(2f, true) }

    val result = contributor.restore(
      Json.parseToJsonElement("""{"playback":{"futurePlaybackOption":"ignored"}}"""),
    )

    assertEquals(1, result.restored)
    assertEquals(PlaybackSettings(), playback.data.first())
    assertEquals("system", theme.data.first())
  }

  @Test
  fun `malformed known setting is skipped while a valid setting still restores`() = runTest {
    playback.updateData { PlaybackSettings(1.5f, true) }

    val result = contributor.restore(
      Json.parseToJsonElement("""{"playback":{"speed":"not a number"},"theme":"dark"}"""),
    )

    assertEquals(1, result.restored)
    assertEquals(listOf("playback"), result.warnings)
    assertEquals(PlaybackSettings(1.5f, true), playback.data.first())
    assertEquals("dark", theme.data.first())
  }

  @Test
  fun `invalid known value is reported and leaves its current setting intact`() = runTest {
    val volume = MemoryDataStore(50)
    val validated = SettingsBackupContributor(
      "playbackSettings",
      listOf(SettingsBackupEntry("volume", volume, Int.serializer()) { it in 0..100 }),
    )

    val result = validated.restore(Json.parseToJsonElement("""{"volume":150}"""))

    assertEquals(0, result.restored)
    assertEquals(listOf("volume"), result.warnings)
    assertEquals(50, volume.data.first())
  }

  @Test
  fun `payload of another type does not modify any setting`() = runTest {
    val result = contributor.restore(JsonPrimitive("wrong section"))

    assertEquals(0, result.restored)
    assertEquals(0, result.total)
    assertEquals("system", theme.data.first())
    assertEquals(PlaybackSettings(), playback.data.first())
  }

  @Test
  fun `empty object leaves current settings untouched`() = runTest {
    theme.updateData { "dark" }

    val result = contributor.restore(JsonObject(emptyMap()))

    assertEquals(0, result.restored)
    assertEquals("dark", theme.data.first())
  }

  @Test
  fun `save read failure propagates instead of returning a partial settings backup`() = runTest {
    val failure = IOException("settings store unavailable")
    val broken = object : DataStore<String> {
      override val data: Flow<String> = flow { throw failure }
      override suspend fun updateData(transform: suspend (String) -> String): String = error("not used")
    }
    val source = SettingsBackupContributor(
      "appSettings",
      listOf(
        SettingsBackupEntry("theme", theme, String.serializer()),
        SettingsBackupEntry("broken", broken, String.serializer()),
      ),
    )

    val actual = assertFailsWith<IOException> { source.save() }

    assertEquals(failure, actual)
  }

  @Test
  fun `cancellation reading a setting propagates`() = runTest {
    val cancelled = object : DataStore<String> {
      override val data: Flow<String> = flow { throw CancellationException("cancel read") }
      override suspend fun updateData(transform: suspend (String) -> String): String = error("not used")
    }
    val source = SettingsBackupContributor("appSettings", listOf(SettingsBackupEntry("theme", cancelled, String.serializer())))

    assertFailsWith<CancellationException> { source.save() }
  }

  @Test
  fun `cancellation writing a setting propagates and stops later writes`() = runTest {
    var attempted = false
    val cancelled = object : DataStore<String> {
      override val data: Flow<String> = MutableStateFlow("system")
      override suspend fun updateData(transform: suspend (String) -> String): String {
        attempted = true
        throw CancellationException("cancel write")
      }
    }
    val source = SettingsBackupContributor(
      "appSettings",
      listOf(
        SettingsBackupEntry("cancelled", cancelled, String.serializer()),
        SettingsBackupEntry("theme", theme, String.serializer()),
      ),
    )

    assertFailsWith<CancellationException> {
      source.restore(Json.parseToJsonElement("""{"cancelled":"value","theme":"dark"}"""))
    }
    assertTrue(attempted)
    assertEquals("system", theme.data.first())
  }

  @Serializable
  private data class PlaybackSettings(
    val speed: Float = 1f,
    val skipSilence: Boolean = false,
  )

  private class MemoryDataStore<T>(initial: T) : DataStore<T> {
    private val state = MutableStateFlow(initial)
    override val data: Flow<T> = state
    override suspend fun updateData(transform: suspend (T) -> T): T {
      val next = transform(state.value)
      state.value = next
      return next
    }
  }
}
