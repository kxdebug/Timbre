package voice.features.settings.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.retain.retain
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.navigation3.runtime.NavEntry
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import voice.core.common.rootGraphAs
import voice.core.online.OnlinePreloadSettings
import voice.core.ui.formatByteSize
import voice.core.ui.icons.VoiceIcons
import voice.features.settings.views.AutoRefreshWifiRow
import voice.features.settings.views.AutoRewindAmountDialog
import voice.features.settings.views.AutoRewindRow
import voice.features.settings.views.OnlinePreloadCacheLimitRow
import voice.features.settings.views.OnlinePreloadEnabledRow
import voice.features.settings.views.OnlinePreloadSliderDialog
import voice.features.settings.views.OnlinePreloadValueRow
import voice.features.settings.views.OnlinePreloadWifiRow
import voice.features.settings.views.SeekAmountDialog
import voice.features.settings.views.SeekTimeRow
import voice.navigation.Destination
import voice.navigation.NavEntryProvider
import voice.core.strings.R as StringsR

@Composable
private fun PlayerSettings(
  viewState: PlayerSettingsViewState,
  viewModel: PlayerSettingsViewModel,
) {
  val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
  Scaffold(
    modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
    topBar = {
      TopAppBar(
        scrollBehavior = scrollBehavior,
        title = {
          Text(stringResource(StringsR.string.settings_player_title))
        },
        navigationIcon = {
          IconButton(onClick = viewModel::close) {
            Icon(
              imageVector = VoiceIcons.ArrowBack,
              contentDescription = stringResource(StringsR.string.common_action_close),
            )
          }
        },
      )
    },
  ) { contentPadding ->
    LazyColumn(contentPadding = contentPadding) {
      item {
        SeekTimeRow(viewState.seekTimeInSeconds) {
          viewModel.onSeekAmountRowClick()
        }
      }

      item {
        AutoRewindRow(viewState.autoRewindInSeconds) {
          viewModel.onAutoRewindRowClick()
        }
      }

      item {
        OnlinePreloadValueRow(
          titleRes = StringsR.string.settings_playback_online_preload_trigger_title,
          valueText = stringResource(
            StringsR.string.settings_playback_online_preload_trigger_value,
            viewState.onlinePreloadTriggerPercent,
          ),
        ) {
          viewModel.onOnlinePreloadTriggerRowClick()
        }
      }

      item {
        OnlinePreloadValueRow(
          titleRes = StringsR.string.settings_playback_online_preload_count_title,
          valueText = stringResource(
            StringsR.string.settings_playback_online_preload_count_value,
            viewState.onlinePreloadChapterCount,
          ),
        ) {
          viewModel.onOnlinePreloadCountRowClick()
        }
      }

      item {
        OnlinePreloadValueRow(
          titleRes = StringsR.string.settings_playback_online_preload_interval_title,
          valueText = stringResource(
            StringsR.string.settings_playback_online_preload_interval_value,
            viewState.onlinePreloadIntervalSeconds,
          ),
        ) {
          viewModel.onOnlinePreloadIntervalRowClick()
        }
      }

      item {
        OnlinePreloadValueRow(
          titleRes = StringsR.string.settings_playback_online_preload_max_cache_title,
          valueText = if (viewState.onlinePreloadCacheLimitEnabled) {
            stringResource(
              StringsR.string.settings_playback_online_preload_max_cache_usage,
              formatByteSize(viewState.onlinePreloadUsedBytes),
              stringResource(
                StringsR.string.settings_playback_online_preload_max_cache_value,
                viewState.onlinePreloadMaxCacheMb,
              ),
            )
          } else {
            stringResource(
              StringsR.string.settings_playback_online_preload_max_cache_usage_unlimited,
              formatByteSize(viewState.onlinePreloadUsedBytes),
            )
          },
        ) {
          viewModel.onOnlinePreloadMaxCacheRowClick()
        }
      }

      // the switches stay together at the bottom: a value row above them
      // describes what they control, and a list of plain choices in a row is
      // easier to scan than switches interleaved with numbers
      item {
        OnlinePreloadEnabledRow(
          checked = viewState.onlinePreloadEnabled,
          onCheck = viewModel::setOnlinePreloadEnabled,
        )
      }

      item {
        OnlinePreloadCacheLimitRow(
          checked = viewState.onlinePreloadCacheLimitEnabled,
          onCheck = viewModel::setOnlinePreloadCacheLimit,
        )
      }

      item {
        OnlinePreloadWifiRow(
          checked = viewState.onlinePreloadWifiOnly,
          onCheck = viewModel::setOnlinePreloadWifiOnly,
        )
      }

      item {
        BtSkipChapterRow(
          checked = viewState.btSkipToChapter,
          onCheckedChange = viewModel::setBtSkipToChapter,
        )
      }

      item {
        NotificationChapterRow(
          checked = viewState.notificationChapterButtons,
          onCheckedChange = viewModel::setNotificationChapterButtons,
        )
      }

      item {
        AutoRefreshWifiRow(
          checked = viewState.autoRefreshWifi,
          onCheckedChange = viewModel::setAutoRefreshWifi,
        )
      }
    }
  }

  when (viewState.dialog) {
    PlayerSettingsViewState.Dialog.OnlinePreloadTrigger -> {
      OnlinePreloadSliderDialog(
        titleRes = StringsR.string.settings_playback_online_preload_trigger_title,
        explanationRes = StringsR.string.settings_playback_online_preload_dialog_trigger,
        valueFormatRes = StringsR.string.settings_playback_online_preload_trigger_value,
        currentValue = viewState.onlinePreloadTriggerPercent,
        min = OnlinePreloadSettings.MIN_TRIGGER_PERCENT,
        max = OnlinePreloadSettings.MAX_TRIGGER_PERCENT,
        step = OnlinePreloadSettings.TRIGGER_PERCENT_STEP,
        onConfirm = viewModel::onlinePreloadTriggerChanged,
        onDismiss = viewModel::dismissDialog,
      )
    }
    PlayerSettingsViewState.Dialog.OnlinePreloadCount -> {
      OnlinePreloadSliderDialog(
        titleRes = StringsR.string.settings_playback_online_preload_count_title,
        explanationRes = StringsR.string.settings_playback_online_preload_dialog_count,
        valueFormatRes = StringsR.string.settings_playback_online_preload_count_value,
        currentValue = viewState.onlinePreloadChapterCount,
        min = OnlinePreloadSettings.MIN_CHAPTER_COUNT,
        max = OnlinePreloadSettings.MAX_CHAPTER_COUNT,
        onConfirm = viewModel::onlinePreloadCountChanged,
        onDismiss = viewModel::dismissDialog,
      )
    }
    PlayerSettingsViewState.Dialog.OnlinePreloadInterval -> {
      OnlinePreloadSliderDialog(
        titleRes = StringsR.string.settings_playback_online_preload_interval_title,
        explanationRes = StringsR.string.settings_playback_online_preload_dialog_interval,
        valueFormatRes = StringsR.string.settings_playback_online_preload_interval_value,
        currentValue = viewState.onlinePreloadIntervalSeconds,
        min = OnlinePreloadSettings.MIN_INTERVAL_SECONDS,
        max = OnlinePreloadSettings.MAX_INTERVAL_SECONDS,
        onConfirm = viewModel::onlinePreloadIntervalChanged,
        onDismiss = viewModel::dismissDialog,
      )
    }
    PlayerSettingsViewState.Dialog.OnlinePreloadMaxCache -> {
      OnlinePreloadSliderDialog(
        titleRes = StringsR.string.settings_playback_online_preload_max_cache_title,
        explanationRes = StringsR.string.settings_playback_online_preload_dialog_max_cache,
        valueFormatRes = StringsR.string.settings_playback_online_preload_max_cache_value,
        currentValue = viewState.onlinePreloadMaxCacheMb,
        min = OnlinePreloadSettings.MIN_MAX_CACHE_MB,
        max = OnlinePreloadSettings.MAX_MAX_CACHE_MB,
        step = OnlinePreloadSettings.MAX_CACHE_STEP_MB,
        onConfirm = viewModel::onlinePreloadMaxCacheChanged,
        onDismiss = viewModel::dismissDialog,
      )
    }
    PlayerSettingsViewState.Dialog.SeekTime -> {
      SeekAmountDialog(
        currentSeconds = viewState.seekTimeInSeconds,
        onSecondsConfirm = viewModel::seekAmountChanged,
        onDismiss = viewModel::dismissDialog,
      )
    }
    PlayerSettingsViewState.Dialog.AutoRewindAmount -> {
      AutoRewindAmountDialog(
        currentSeconds = viewState.autoRewindInSeconds,
        onSecondsConfirm = viewModel::autoRewindAmountChanged,
        onDismiss = viewModel::dismissDialog,
      )
    }
    null -> {}
  }
}

@Composable
private fun BtSkipChapterRow(
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
) {
  ListItem(
    modifier = Modifier
      .clickable { onCheckedChange(!checked) }
      .fillMaxWidth(),
    supportingContent = {
      Text(stringResource(StringsR.string.settings_playback_bt_skip_chapter_summary))
    },
    trailingContent = {
      Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
      )
    },
  ) {
    Text(stringResource(StringsR.string.settings_playback_bt_skip_chapter_title))
  }
}

@Composable
private fun NotificationChapterRow(
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
) {
  ListItem(
    modifier = Modifier
      .clickable { onCheckedChange(!checked) }
      .fillMaxWidth(),
    supportingContent = {
      Text(stringResource(StringsR.string.settings_playback_notification_chapter_summary))
    },
    trailingContent = {
      Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
      )
    },
  ) {
    Text(stringResource(StringsR.string.settings_playback_notification_chapter_title))
  }
}

@ContributesTo(AppScope::class)
interface PlayerSettingsGraph {
  val playerSettingsViewModel: PlayerSettingsViewModel
}

@ContributesTo(AppScope::class)
interface PlayerSettingsProvider {

  @Provides
  @IntoSet
  fun playerSettingsNavEntryProvider(): NavEntryProvider<*> = NavEntryProvider<Destination.PlayerSettings> { key ->
    NavEntry(key) {
      PlayerSettings()
    }
  }
}

@Composable
fun PlayerSettings() {
  val viewModel = retain<PlayerSettingsViewModel> { rootGraphAs<PlayerSettingsGraph>().playerSettingsViewModel }
  val viewState = viewModel.viewState()
  PlayerSettings(viewState, viewModel)
}
