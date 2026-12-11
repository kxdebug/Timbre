@file:JvmName("ServicesProbe")
package voice.core.review

import kotlinx.coroutines.runBlocking
import voice.core.sleeptimer.isTimeInRange
import voice.core.update.AnnouncementChecker
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandler
import java.time.Clock
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.TimeZone

fun main() {
  val requests = mutableListOf<String>()
  URL.setURLStreamHandlerFactory { protocol ->
    if (protocol != "https") null else object : URLStreamHandler() {
      override fun openConnection(url: URL): URLConnection = object : HttpURLConnection(url) {
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy(): Boolean = false
        override fun getResponseCode(): Int = 200
        override fun getInputStream(): ByteArrayInputStream {
          requests += url.host
          val body = if (url.host == "raw.githubusercontent.com") "\n\n" else "stale-withdrawn-announcement"
          return ByteArrayInputStream(body.toByteArray(Charsets.UTF_8))
        }
      }
    }
  }
  val announcement = runBlocking { AnnouncementChecker().current() }
  println("announcementRequestedHosts=$requests")
  println("announcementAfterPrimaryBlank=$announcement")
  check(requests == listOf("raw.githubusercontent.com", "cdn.jsdelivr.net"))
  check(announcement == "stale-withdrawn-announcement")

  val originalDefault = TimeZone.getDefault()
  try {
    TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    val injectedClock = Clock.systemDefaultZone()
    TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))
    val instant = Instant.parse("2026-12-07T15:00:00Z")
    val retainedLocalTime = instant.atZone(injectedClock.zone).toLocalTime()
    val currentLocalTime = instant.atZone(ZoneId.systemDefault()).toLocalTime()
    val start = LocalTime.of(22, 0)
    val end = LocalTime.of(6, 0)
    val retainedEnabled = isTimeInRange(retainedLocalTime, start, end)
    val expectedEnabled = isTimeInRange(currentLocalTime, start, end)
    println("injectedClockZone=${injectedClock.zone}")
    println("currentSystemZone=${ZoneId.systemDefault()}")
    println("autoSleepWithRetainedClock=$retainedEnabled time=$retainedLocalTime")
    println("autoSleepWithCurrentZone=$expectedEnabled time=$currentLocalTime")
    check(!retainedEnabled && expectedEnabled)
  } finally {
    TimeZone.setDefault(originalDefault)
  }
}
