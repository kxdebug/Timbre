package voice.core.podcast

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

public object PodcastIds {

  public fun normalizeFeedUrl(raw: String): String {
    val trimmed = raw.trim()
    val parsed = trimmed.toHttpUrlOrNull() ?: return trimmed
    return parsed.newBuilder().fragment(null).build().toString()
  }

  public fun isSupportedHttpUrl(raw: String): Boolean {
    val trimmed = raw.trim()
    return (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) &&
      trimmed.toHttpUrlOrNull() != null
  }

  public fun feedIdForUrl(feedUrl: String): String {
    val normalized = normalizeFeedUrl(feedUrl)
    return sha256Prefix(normalized, 24)
  }

  public fun episodeIdFor(
    guid: String,
    audioUrl: String,
  ): String {
    val key = guid.trim().ifBlank { audioUrl.trim() }
    return sha256Prefix(key, 24)
  }

  private fun sha256Prefix(
    input: String,
    length: Int,
  ): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }.take(length)
  }
}

public object PodcastTextFormatter {

  private val blockBreakRegex = Regex(
    pattern = """(?is)<\s*(br\s*/?|/\s*p|/\s*div|/\s*h[1-6]|/\s*li|/\s*blockquote|/\s*tr)\s*>""",
  )
  private val listItemStartRegex = Regex("""(?is)<\s*li\b[^>]*>""")
  private val tagRegex = Regex("""(?is)<[^>]+>""")
  private val numericEntityRegex = Regex("""&#(x?[0-9a-fA-F]+);""")
  private val multiBlankLinesRegex = Regex("""\n{3,}""")

  public fun cleanShowNotes(raw: String?): String {
    val source = raw?.trim().orEmpty()
    if (source.isEmpty()) return ""
    // Plain text with no HTML tags, entities, CR line endings, or excess blank lines needs no regex passes.
    if (!source.contains('<') && !source.contains('&') && !source.contains('\r') && !source.contains("\n\n\n")) {
      return source
    }
    var text = source
      .replace("\r\n", "\n")
      .replace("\r", "\n")
    if (text.contains('<')) {
      text = blockBreakRegex.replace(text, "\n")
      text = listItemStartRegex.replace(text, "• ")
      text = tagRegex.replace(text, "")
    }
    if (text.contains('&')) {
      text = decodeEntities(text)
    }
    val lines = text.lines().map { it.trimEnd() }
    val joined = lines.joinToString("\n").trim()
    return multiBlankLinesRegex.replace(joined, "\n\n")
  }

  public fun parseDurationSeconds(raw: String?): Int {
    val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return 0
    value.toDoubleOrNull()?.let { seconds ->
      return seconds.toInt().coerceAtLeast(0)
    }
    val parts = value.split(':').map { it.trim() }
    if (parts.any { it.isEmpty() }) return 0
    return when (parts.size) {
      2 -> {
        val min = parts[0].toIntOrNull() ?: return 0
        val sec = parts[1].toDoubleOrNull()?.toInt() ?: return 0
        (min * 60 + sec).coerceAtLeast(0)
      }
      3 -> {
        val hr = parts[0].toIntOrNull() ?: return 0
        val min = parts[1].toIntOrNull() ?: return 0
        val sec = parts[2].toDoubleOrNull()?.toInt() ?: return 0
        (hr * 3600 + min * 60 + sec).coerceAtLeast(0)
      }
      else -> 0
    }
  }

  public fun parsePubDateMillis(raw: String?): Long {
    val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return 0L
    // Dispatch by shape before parsing so standard RFC 1123 or ISO timestamps match on the first attempt.
    if (value.contains(',')) {
      try {
        return ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
      } catch (_: Exception) {}
      for (formatter in EXTRA_DATE_FORMATTERS) {
        try {
          return ZonedDateTime.parse(value, formatter).toInstant().toEpochMilli()
        } catch (_: Exception) {}
      }
      return 0L
    }
    if (value.contains('T')) {
      if (value.endsWith('Z')) {
        try {
          return Instant.parse(value).toEpochMilli()
        } catch (_: Exception) {}
      }
      try {
        return OffsetDateTime.parse(value, DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant().toEpochMilli()
      } catch (_: Exception) {}
      try {
        return LocalDateTime.parse(value, DateTimeFormatter.ISO_LOCAL_DATE_TIME).toInstant(ZoneOffset.UTC).toEpochMilli()
      } catch (
        _: Exception,
      ) {}
    }
    if (value.length == 10 && value[4] == '-' && value[7] == '-') {
      try {
        return LocalDate.parse(value, DateTimeFormatter.ISO_LOCAL_DATE).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
      } catch (
        _: Exception,
      ) {}
    }
    for (formatter in EXTRA_DATE_FORMATTERS) {
      try {
        return ZonedDateTime.parse(value, formatter).toInstant().toEpochMilli()
      } catch (_: Exception) {}
    }
    try {
      return Instant.parse(value).toEpochMilli()
    } catch (_: Exception) {}
    try {
      return OffsetDateTime.parse(value, DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant().toEpochMilli()
    } catch (_: Exception) {}
    return 0L
  }

  private fun decodeEntities(input: String): String {
    val named = input
      .replace("&nbsp;", " ")
      .replace("&amp;", "&")
      .replace("&lt;", "<")
      .replace("&gt;", ">")
      .replace("&quot;", "\"")
      .replace("&apos;", "'")
      .replace("&#39;", "'")
      .replace("&mdash;", "—")
      .replace("&ndash;", "–")
      .replace("&hellip;", "…")
    return numericEntityRegex.replace(named) { match ->
      val token = match.groupValues[1]
      val code = if (token.startsWith("x", ignoreCase = true)) {
        token.substring(1).toIntOrNull(16)
      } else {
        token.toIntOrNull(10)
      }
      if (code != null && code in 1..0x10FFFF) {
        String(Character.toChars(code))
      } else {
        match.value
      }
    }
  }

  private val EXTRA_DATE_FORMATTERS = listOf(
    DateTimeFormatter.ofPattern("EEE, d MMM yyyy HH:mm:ss Z", Locale.ENGLISH),
    DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss Z", Locale.ENGLISH),
    DateTimeFormatter.ofPattern("EEE, d MMM yyyy HH:mm:ss z", Locale.ENGLISH),
    DateTimeFormatter.ofPattern("d MMM yyyy HH:mm:ss Z", Locale.ENGLISH),
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss Z", Locale.ENGLISH),
  )
}
