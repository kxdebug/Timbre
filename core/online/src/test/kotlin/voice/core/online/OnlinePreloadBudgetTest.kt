package voice.core.online

import org.junit.Test
import kotlin.test.assertEquals

class OnlinePreloadBudgetTest {

  @Test
  fun `a limited prefetch uses the configured megabytes`() {
    val settings = OnlinePreloadSettings(maxCacheMb = 500)

    assertEquals(500L * 1024L * 1024L, effectiveBudgetBytes(settings))
  }

  @Test
  fun `an unlimited prefetch has no budget`() {
    val settings = OnlinePreloadSettings(maxCacheMb = 200, cacheLimitEnabled = false)

    assertEquals(Long.MAX_VALUE, effectiveBudgetBytes(settings))
  }

  @Test
  fun `coercing keeps the limit switch`() {
    val settings = OnlinePreloadSettings.coerce(OnlinePreloadSettings(cacheLimitEnabled = false))

    assertEquals(false, settings.cacheLimitEnabled)
  }
}
