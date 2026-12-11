package voice.features.webdav

import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RestoreBackupTimeTest {
  @Test
  fun `backup time uses the device zone without raw timestamp precision`() {
    val formatted = assertNotNull(
      formatRestoreBackupTime("2026-12-01T04:34:42.809952Z", Locale.CHINA, ZoneId.of("Asia/Shanghai")),
    )

    assertTrue(formatted.contains("2026"))
    assertTrue(formatted.contains("12:34"))
    assertFalse(formatted.contains("809952"))
    assertFalse(formatted.contains("T04:"))
    assertFalse(formatted.endsWith("Z"))
  }

  @Test
  fun `zone conversion also updates the calendar date`() {
    val utc = assertNotNull(formatRestoreBackupTime("2026-12-01T20:34:42Z", Locale.UK, ZoneOffset.UTC))
    val local = assertNotNull(formatRestoreBackupTime("2026-12-01T20:34:42Z", Locale.UK, ZoneId.of("Asia/Shanghai")))

    assertTrue(utc.contains("1 Dec 2026"))
    assertTrue(utc.contains("20:34"))
    assertTrue(local.contains("2 Dec 2026"))
    assertTrue(local.contains("04:34"))
  }

  @Test
  fun `missing or invalid time requests a localized fallback`() {
    listOf("", "unknown", "2026-12-01", "2026-99-99T04:34:42Z").forEach {
      assertNull(formatRestoreBackupTime(it, Locale.CHINA, ZoneOffset.UTC))
    }
  }

  @Test
  fun `fractional precision does not change the displayed minute`() {
    assertEquals(
      formatRestoreBackupTime("2026-12-01T04:34:42Z", Locale.US, ZoneOffset.UTC),
      formatRestoreBackupTime("2026-12-01T04:34:42.809952Z", Locale.US, ZoneOffset.UTC),
    )
  }
}
