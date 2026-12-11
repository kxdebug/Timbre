package voice.features.cloudDrive

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.runner.RunWith
import voice.core.cloudDrive.CloudDriveWebAuth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class QuarkWebSessionTest {
  private val quarkSession = CloudDriveWebSession(
    CloudDriveWebAuth(
      allowedDomains = listOf("quark.cn", "uc.cn", "sm.cn"),
      cookieOrigins = listOf("https://pan.quark.cn", "https://drive-pc.quark.cn"),
    ),
  )

  private val baiduSession = CloudDriveWebSession(
    CloudDriveWebAuth(
      allowedDomains = listOf("baidu.com", "baidupcs.com"),
      cookieOrigins = listOf("https://baidu.com", "https://pan.baidu.com"),
    ),
  )

  private val tianyiSession = CloudDriveWebSession(
    CloudDriveWebAuth(
      allowedDomains = listOf("189.cn", "21cn.com", "dlife.cn"),
      cookieOrigins = listOf("https://189.cn", "https://cloud.189.cn"),
    ),
  )

  @Test
  fun `login navigation only permits official https hosts`() {
    listOf("https://pan.quark.cn/", "https://drive-pc.quark.cn/", "https://passport.uc.cn/login", "https://sm.cn/").forEach {
      assertTrue(quarkSession.allowed(it), it)
    }
    listOf(
      "http://pan.quark.cn/", "https://quark.cn.evil.example/", "https://evilquark.cn/",
      "https://quark.cn@evil.example/", "https://evil@quark.cn/", "file:///sdcard/login.html",
      "content://quark.cn/", "javascript:alert(1)", "intent://quark.cn/", "https://quark.cn:444/",
    ).forEach { assertFalse(quarkSession.allowed(it), it) }

    listOf("https://pan.baidu.com/", "https://passport.baidu.com/v2/", "https://wappass.baidu.com/").forEach {
      assertTrue(baiduSession.allowed(it), it)
    }
    listOf(
      "http://pan.baidu.com/",
      "https://baidu.com.evil.example/",
      "https://evilbaidu.com/",
      "https://baidu.com@evil.example/",
      "https://pan.baidu.com:444/",
      "https://pan.quark.cn/",
    ).forEach { assertFalse(baiduSession.allowed(it), it) }

    listOf("https://cloud.189.cn/web/l", "https://open.e.189.cn/api/logbox", "https://ux.21cn.com/a", "https://cloud.dlife.cn/a").forEach {
      assertTrue(tianyiSession.allowed(it), it)
    }
    listOf(
      "http://cloud.189.cn/web/l",
      "https://189.cn.evil.example/",
      "https://evil189.cn/",
      "https://189.cn@evil.example/",
      "https://cloud.189.cn:444/",
      "https://pan.baidu.com/",
    ).forEach { assertFalse(tianyiSession.allowed(it), it) }
  }

  @Test
  fun `cookie scopes merge once per name without losing equals in values`() {
    assertEquals("a=drive; token=a=b=; b=2", CloudDriveWebSession.mergeCookies("a=pan; token=a=b=", "a=drive; b=2"))
    assertEquals("", CloudDriveWebSession.mergeCookies(null, ""))
  }
}
