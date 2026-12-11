package voice.features.webdav

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

internal fun formatRestoreBackupTime(
  value: String,
  locale: Locale,
  zone: ZoneId,
): String? = runCatching {
  DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
    .withLocale(locale)
    .format(Instant.parse(value).atZone(zone))
}.getOrNull()
