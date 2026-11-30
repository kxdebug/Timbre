package voice.features.settings.views

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import voice.core.strings.R as StringsR

/**
 * Settings rows of the online playback preload - only online books preload
 * anything, so the whole group is meaningless for local and WebDav playback.
 */
@Composable
internal fun OnlinePreloadEnabledRow(
  checked: Boolean,
  onCheck: (Boolean) -> Unit,
) {
  OnlinePreloadSwitchRow(
    titleRes = StringsR.string.settings_playback_online_preload_enabled_title,
    supportingRes = StringsR.string.settings_playback_online_preload_summary,
    checked = checked,
    onCheck = onCheck,
  )
}

/** The switch that keeps automatic caching off the mobile data connection. */
@Composable
internal fun OnlinePreloadWifiRow(
  checked: Boolean,
  onCheck: (Boolean) -> Unit,
) {
  OnlinePreloadSwitchRow(
    titleRes = StringsR.string.settings_playback_online_preload_wifi_title,
    supportingRes = StringsR.string.settings_playback_online_preload_wifi_summary,
    checked = checked,
    onCheck = onCheck,
  )
}

/** The switch that turns the storage limit of the prefetch on and off. */
@Composable
internal fun OnlinePreloadCacheLimitRow(
  checked: Boolean,
  onCheck: (Boolean) -> Unit,
) {
  OnlinePreloadSwitchRow(
    titleRes = StringsR.string.settings_playback_online_preload_cache_limit_title,
    supportingRes = StringsR.string.settings_playback_online_preload_cache_limit_summary,
    checked = checked,
    onCheck = onCheck,
  )
}

@Composable
internal fun OnlinePreloadSwitchRow(
  titleRes: Int,
  supportingRes: Int,
  checked: Boolean,
  onCheck: (Boolean) -> Unit,
) {
  ListItem(
    modifier = Modifier
      .clickable { onCheck(!checked) }
      .fillMaxWidth(),
    supportingContent = {
      Text(stringResource(supportingRes))
    },
    trailingContent = {
      Switch(
        checked = checked,
        onCheckedChange = onCheck,
      )
    },
  ) {
    Text(stringResource(titleRes))
  }
}

@Composable
internal fun OnlinePreloadValueRow(
  titleRes: Int,
  valueText: String,
  onClick: () -> Unit,
) {
  ListItem(
    modifier = Modifier
      .clickable { onClick() }
      .fillMaxWidth(),
    supportingContent = {
      Text(valueText, style = MaterialTheme.typography.bodyLarge)
    },
  ) {
    Text(stringResource(titleRes))
  }
}

/**
 * Generic slider dialog of the preload settings: one number, a value line and
 * an explanation of what the number does.
 */
@Composable
internal fun OnlinePreloadSliderDialog(
  titleRes: Int,
  explanationRes: Int,
  valueFormatRes: Int,
  currentValue: Int,
  min: Int,
  max: Int,
  onConfirm: (Int) -> Unit,
  onDismiss: () -> Unit,
  step: Int = 1,
) {
  fun snap(value: Float): Float {
    if (step <= 1) return value
    val snapped = min + ((value - min) / step).roundToInt() * step
    return snapped.coerceIn(min, max).toFloat()
  }

  var sliderValue by remember { mutableFloatStateOf(snap(currentValue.toFloat())) }
  val shown = sliderValue.roundToInt()
  val steps = if (step > 1) ((max - min) / step - 1).coerceAtLeast(0) else 0
  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Text(stringResource(titleRes))
    },
    text = {
      Column {
        Text(
          modifier = Modifier.padding(bottom = 8.dp),
          text = stringResource(explanationRes),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          text = stringResource(valueFormatRes, shown),
          style = MaterialTheme.typography.bodyLarge,
        )
        val preloadLabel = stringResource(StringsR.string.a11y_slider_preload)
        val preloadState = stringResource(valueFormatRes, shown)
        Slider(
          modifier = Modifier.semantics {
            contentDescription = preloadLabel
            stateDescription = preloadState
          },
          value = sliderValue,
          valueRange = min.toFloat()..max.toFloat(),
          steps = steps,
          onValueChange = { sliderValue = snap(it) },
        )
      }
    },
    confirmButton = {
      TextButton(
        onClick = {
          onConfirm(shown)
          onDismiss()
        },
      ) {
        Text(stringResource(StringsR.string.common_dialog_confirm))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text(stringResource(StringsR.string.common_dialog_cancel))
      }
    },
  )
}
