package voice.core.data.backup

import androidx.datastore.core.DataStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import voice.core.data.GridMode
import voice.core.data.ThemeColorScheme
import voice.core.data.ThemeMode
import voice.core.data.sleeptimer.SleepTimerPreference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class AppSettingsBackupGraphTest {
  private val parallelism = MemoryDataStore(1)
  private val contributor = object : AppSettingsBackupGraph {}.appSettingsBackupContributor(
    themeMode = MemoryDataStore(ThemeMode.FollowSystem),
    themeColorScheme = MemoryDataStore(ThemeColorScheme.VoiceBlue),
    gridMode = MemoryDataStore(GridMode.FOLLOW_DEVICE),
    discoverPage = MemoryDataStore(true),
    autoRewind = MemoryDataStore(2),
    seekTime = MemoryDataStore(20),
    fadeOut = MemoryDataStore(10.seconds),
    btSkipToChapter = MemoryDataStore(true),
    notificationChapterButtons = MemoryDataStore(false),
    sleepTimer = MemoryDataStore(SleepTimerPreference.Default),
    analysisParallelism = parallelism,
  )

  @Test
  fun savesLocalAnalysisParallelismWithoutObsoleteRemoteScanSettings() = runTest {
    val payload = assertIs<JsonObject>(contributor.save().payload)

    assertEquals(JsonPrimitive(1), payload["analysisParallelism"])
    assertFalse("filenameOnlyImport" in payload)
    assertFalse("autoRefreshWifi" in payload)
  }

  @Test
  fun legacyRemoteScanSettingsAreIgnoredWhileLocalParallelismRestores() = runTest {
    val restored = contributor.restore(
      Json.parseToJsonElement("""{"filenameOnlyImport":true,"autoRefreshWifi":true,"analysisParallelism":3}"""),
    )

    assertEquals(1, restored.restored)
    assertTrue(restored.warnings.isEmpty())
    assertEquals(3, parallelism.data.first())
  }

  @Test
  fun invalidLocalParallelismStillLeavesCurrentSettingIntact() = runTest {
    val restored = contributor.restore(Json.parseToJsonElement("""{"analysisParallelism":4}"""))

    assertEquals(listOf("analysisParallelism"), restored.warnings)
    assertEquals(1, parallelism.data.first())
  }

  private class MemoryDataStore<T>(initial: T) : DataStore<T> {
    override val data = MutableStateFlow(initial)
    override suspend fun updateData(transform: suspend (T) -> T): T = transform(data.value).also { data.value = it }
  }
}
