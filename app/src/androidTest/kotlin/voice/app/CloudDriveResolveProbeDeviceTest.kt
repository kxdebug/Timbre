package voice.app

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.cloudDrive.CloudDriveLibrary
import voice.core.common.rootGraphAs
import java.io.File

/**
 * Read-only diagnostic for the reported "second cloud book shows 0:01 and will not play" defect. Resolves the
 * download link of the exact chapters the user reported, so the real failure reason behind
 * "Cloud drive link could not be resolved" becomes visible instead of being swallowed by the data source.
 */
@RunWith(AndroidJUnit4::class)
class CloudDriveResolveProbeDeviceTest {

  @Inject
  lateinit var library: CloudDriveLibrary

  @Test
  fun resolveReportedChapters(): Unit = runBlocking {
    withTimeout(180_000) {
      val context = ApplicationProvider.getApplicationContext<Context>()
      check(context.packageName == "app.timbre.audiobook.validation")
      rootGraphAs<TestGraph>().inject(this@CloudDriveResolveProbeDeviceTest)
      val evidence = StringBuilder()
      // The chapter the user tapped in "我们都是坏孩子" plus one from the book that does play.
      val targets = listOf(
        "cloud://tianyi/tianyi%3A189****6830%40189.cn/524851290801833308",
        "cloud://tianyi/tianyi%3A189****6830%40189.cn/223851290603491107",
      )
      for (value in targets) {
        val uri = android.net.Uri.parse(value)
        val attempt = runCatching { library.resolve(uri, forceRefresh = true) }
        val outcome = attempt.fold(
          onSuccess = { stream ->
            "OK host=${android.net.Uri.parse(stream.url).host} " +
              "pathLen=${android.net.Uri.parse(stream.url).encodedPath?.length} headers=${stream.headers.keys}"
          },
          onFailure = { error -> "FAIL ${error.javaClass.name}: ${error.message}" },
        )
        evidence.appendLine("resolve $value -> $outcome")
      }
      val target = File(context.filesDir, "audit-evidence/CLOUD-resolve-probe.txt")
      target.parentFile?.mkdirs()
      target.writeText(evidence.toString())
      Log.i("AuditCloudResolve", evidence.toString())
    }
  }
}
