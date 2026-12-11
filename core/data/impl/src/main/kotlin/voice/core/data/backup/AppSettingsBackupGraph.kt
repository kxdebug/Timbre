package voice.core.data.backup

import androidx.datastore.core.DataStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import kotlinx.serialization.builtins.serializer
import voice.core.data.GridMode
import voice.core.data.ThemeColorScheme
import voice.core.data.ThemeMode
import voice.core.data.sleeptimer.SleepTimerPreference
import voice.core.data.store.AnalysisParallelismStore
import voice.core.data.store.AutoRewindAmountStore
import voice.core.data.store.BtSkipToChapterStore
import voice.core.data.store.DiscoverPageStore
import voice.core.data.store.FadeOutStore
import voice.core.data.store.GridModeStore
import voice.core.data.store.NotificationChapterButtonsStore
import voice.core.data.store.SeekTimeStore
import voice.core.data.store.SleepTimerPreferenceStore
import voice.core.data.store.ThemeColorSchemeStore
import voice.core.data.store.ThemeModeStore
import kotlin.time.Duration

/**
 * The app settings a backup carries: appearance, playback, sleep timer and
 * import options. Device state (the current book, consent, dismissed prompts,
 * developer options) stays out.
 */
@ContributesTo(AppScope::class)
public interface AppSettingsBackupGraph {

  @Provides
  @IntoSet
  public fun appSettingsBackupContributor(
    @ThemeModeStore themeMode: DataStore<ThemeMode>,
    @ThemeColorSchemeStore themeColorScheme: DataStore<ThemeColorScheme>,
    @GridModeStore gridMode: DataStore<GridMode>,
    @DiscoverPageStore discoverPage: DataStore<Boolean>,
    @AutoRewindAmountStore autoRewind: DataStore<Int>,
    @SeekTimeStore seekTime: DataStore<Int>,
    @FadeOutStore fadeOut: DataStore<Duration>,
    @BtSkipToChapterStore btSkipToChapter: DataStore<Boolean>,
    @NotificationChapterButtonsStore notificationChapterButtons: DataStore<Boolean>,
    @SleepTimerPreferenceStore sleepTimer: DataStore<SleepTimerPreference>,
    @AnalysisParallelismStore analysisParallelism: DataStore<Int>,
  ): ShelfBackupContributor {
    return SettingsBackupContributor(
      id = "appSettings",
      entries = listOf(
        SettingsBackupEntry("themeMode", themeMode, ThemeMode.serializer()),
        SettingsBackupEntry("themeColorScheme", themeColorScheme, ThemeColorScheme.serializer()),
        SettingsBackupEntry("gridMode", gridMode, GridMode.serializer()),
        SettingsBackupEntry("discoverPage", discoverPage, Boolean.serializer()),
        SettingsBackupEntry("autoRewind", autoRewind, Int.serializer()) { it in 0..20 },
        SettingsBackupEntry("seekTime", seekTime, Int.serializer()) { it in 3..60 },
        SettingsBackupEntry("fadeOut", fadeOut, Duration.serializer()) { it.isFinite() && it >= Duration.ZERO },
        SettingsBackupEntry("btSkipToChapter", btSkipToChapter, Boolean.serializer()),
        SettingsBackupEntry("notificationChapterButtons", notificationChapterButtons, Boolean.serializer()),
        SettingsBackupEntry("sleepTimer", sleepTimer, SleepTimerPreference.serializer()) {
          it.duration.isFinite() && it.duration > Duration.ZERO
        },
        SettingsBackupEntry("analysisParallelism", analysisParallelism, Int.serializer()) { it in 1..3 },
      ),
    )
  }
}
