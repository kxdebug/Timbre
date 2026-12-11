package voice.core.data.regression

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.junit.runner.RunWith
import voice.core.data.ThemeMode
import voice.core.data.store.KotlinxDataStoreSerializer
import voice.core.data.store.VoiceDataStoreFactory
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

@RunWith(AndroidJUnit4::class)
class DataStoreCorruptionRegressionTest {

  @Test
  fun data03_truncatedBooleanRecoversAndCanBePersistedAgain() = runTest(timeout = 10.seconds) {
    val name = "data03-boolean-${Uuid.random()}"
    val file = storeFile(name).apply { writeText("tru") }
    val factory = VoiceDataStoreFactory(Json.Default, ApplicationProvider.getApplicationContext())
    val store = factory.boolean(name, defaultValue = false)

    assertEquals(false, store.data.first())
    val _ = store.updateData { true }
    assertEquals(true, store.data.first())
    assertEquals(true, Json.decodeFromString(Boolean.serializer(), file.readText()))
  }

  @Test
  fun data03_unknownThemeRecoversAndDoesNotBlockFutureSettingsChanges() = runTest(timeout = 10.seconds) {
    val name = "data03-theme-${Uuid.random()}"
    val file = storeFile(name).apply { writeText("\"removed-theme-value\"") }
    val factory = VoiceDataStoreFactory(Json.Default, ApplicationProvider.getApplicationContext())
    val store = factory.create(ThemeMode.serializer(), ThemeMode.FollowSystem, name)

    assertEquals(ThemeMode.FollowSystem, store.data.first())
    val _ = store.updateData { ThemeMode.Dark }
    assertEquals(ThemeMode.Dark, Json.decodeFromString(ThemeMode.serializer(), file.readText()))
  }

  @Test
  fun data03_validStoredThemeIsNotReset() = runTest(timeout = 10.seconds) {
    val name = "data03-valid-${Uuid.random()}"
    storeFile(name).writeText("\"dark\"")
    val factory = VoiceDataStoreFactory(Json.Default, ApplicationProvider.getApplicationContext())
    val store = factory.create(ThemeMode.serializer(), ThemeMode.FollowSystem, name)

    assertEquals(ThemeMode.Dark, store.data.first())
  }

  @Test
  fun data03_ioFailureIsNotSilentlyReplacedWithADefaultValue() = runTest(timeout = 10.seconds) {
    val failure = IOException("controlled input failure")
    val input = object : InputStream() {
      override fun read(): Int = throw failure
    }
    val serializer = KotlinxDataStoreSerializer(false, Json.Default, Boolean.serializer())

    val actual = assertFailsWith<IOException> { serializer.readFrom(input) }

    assertEquals(failure, actual)
  }

  private fun storeFile(name: String): File {
    val application = ApplicationProvider.getApplicationContext<Application>()
    return File(application.filesDir, "datastore/$name").also {
      val parent = checkNotNull(it.parentFile)
      check(parent.isDirectory || parent.mkdirs())
    }
  }
}
