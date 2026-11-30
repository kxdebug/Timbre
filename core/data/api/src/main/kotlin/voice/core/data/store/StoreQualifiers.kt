package voice.core.data.store

import dev.zacsweers.metro.Qualifier

@Qualifier
public annotation class OnboardingCompletedStore

@Qualifier
public annotation class CurrentBookStore

@Qualifier
public annotation class AutoRewindAmountStore

@Qualifier
public annotation class SeekTimeStore

@Qualifier
public annotation class BtSkipToChapterStore

@Qualifier
public annotation class AnalysisParallelismStore

@Qualifier
public annotation class SleepTimerPreferenceStore

@Qualifier
public annotation class GridModeStore

/** Whether the shelf may be swiped left to reveal the discover page. */
@Qualifier
public annotation class DiscoverPageStore

/** One-shot flag: the "swipe left for discover" hint was already shown. */
@Qualifier
public annotation class DiscoverHintShownStore

@Qualifier
public annotation class ThemeModeStore

@Qualifier
public annotation class ThemeColorSchemeStore

@Qualifier
public annotation class FadeOutStore

@Qualifier
public annotation class AmountOfBatteryOptimizationRequestedStore

@Qualifier
public annotation class ReviewDialogShownStore

@Qualifier
public annotation class FolderPickerMovedDialogShownStore

@Qualifier
public annotation class AnalyticsConsentStore

@Qualifier
public annotation class DeveloperMenuUnlockedStore

/** The day (epoch day) of the last update check, so it runs once a day at most. */
@Qualifier
public annotation class UpdateLastCheckStore

/** The release the user dismissed, so its prompt does not come back. */
@Qualifier
public annotation class UpdateDismissedStore

/** The fingerprint of the announcement the user asked to never see again. */
@Qualifier
public annotation class AnnouncementDismissedStore

@Qualifier
public annotation class FeatureFlagOverridesStore

/** Whether automatic library refreshes are restricted to Wi-Fi. */
@Qualifier
public annotation class WebDavAutoRefreshWifiStore

/**
 * Whether WebDAV imports skip the per-file metadata analysis: chapter names
 * come from the file names, durations start at zero and are filled in by the
 * player the first time a chapter is played.
 */
@Qualifier
public annotation class FilenameOnlyImportStore

/** Whether the media notification shows chapter buttons instead of seek buttons. */
@Qualifier
public annotation class NotificationChapterButtonsStore
