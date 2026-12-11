package voice.app

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

internal class ScannerDeviceFixtures(val context: Context) {
  private val testPackage = InstrumentationRegistry.getInstrumentation().context.packageName
  val authority: String
  val treeUri: Uri
  val documentUri: Uri

  init {
    assertEquals(VALIDATION_PACKAGE, context.packageName)
    val candidates = listOf("$testPackage.scannerfault", "${context.packageName}.scannerfault")
    authority = candidates.firstOrNull { context.packageManager.resolveContentProvider(it, 0) != null }
      ?: error("test-only ScannerFaultDocumentsProvider was not installed")
    val provider = context.packageManager.resolveContentProvider(authority, 0)
    assertNotNull(provider)
    assertEquals(testPackage, provider!!.packageName)
    assertEquals(ScannerFaultDocumentsProvider::class.java.name, provider.name)
    val receiver = context.packageManager.getReceiverInfo(
      ComponentName(testPackage, ScannerFixtureControlReceiver::class.java.name),
      0,
    )
    assertEquals(testPackage, receiver.packageName)
    assertEquals(provider.applicationInfo.uid, receiver.applicationInfo.uid)
    treeUri = DocumentsContract.buildTreeDocumentUri(authority, "root")
    documentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, "root")
  }

  fun configure(
    failMetadata: String? = null,
    failChildren: String? = null,
    flat: Boolean = false,
    ordering: Boolean = false,
  ) {
    val _ = call(
      "configure",
      Bundle().apply {
        putString("failMetadata", failMetadata)
        putString("failChildren", failChildren)
        putBoolean("flat", flat)
        putBoolean("ordering", ordering)
      },
    )
  }

  fun status(): Bundle = call("status")

  fun grantRead() {
    val _ = call("grant", Bundle().apply { putString("package", context.packageName) })
    context.contentResolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
  }

  fun revokeRead() {
    val _ = call("revoke", Bundle().apply { putString("package", context.packageName) })
  }

  private var controlNonce: String? = null

  private fun call(
    method: String,
    extras: Bundle? = null,
  ): Bundle {
    val nonce = controlNonce ?: run {
      val bootstrap = request("bootstrap", UUID.randomUUID().toString())
      requireNotNull(bootstrap.getString("nonce")).also { controlNonce = it }
    }
    return request(method, nonce, extras)
  }

  private fun request(
    method: String,
    nonce: String,
    extras: Bundle? = null,
  ): Bundle {
    check(Looper.myLooper() != Looper.getMainLooper())
    val completed = CountDownLatch(1)
    var response: Bundle? = null
    var failure: String? = null
    val resultReceiver = object : BroadcastReceiver() {
      override fun onReceive(
        context: Context,
        intent: Intent,
      ) {
        if (resultCode == Activity.RESULT_OK) {
          response = getResultExtras(false)
        } else {
          failure = resultData ?: "resultCode=$resultCode"
        }
        completed.countDown()
      }
    }
    val intent = Intent(ScannerFixtureControlReceiver.ACTION)
      .setComponent(ComponentName(testPackage, ScannerFixtureControlReceiver::class.java.name))
      .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES or Intent.FLAG_RECEIVER_FOREGROUND)
      .putExtra("method", method)
      .putExtra("nonce", nonce)
      .putExtra("targetPackage", context.packageName)
      .putExtra("arguments", extras)
    context.sendOrderedBroadcast(
      intent,
      null,
      resultReceiver,
      Handler(Looper.getMainLooper()),
      Activity.RESULT_CANCELED,
      null,
      null,
    )
    check(completed.await(5, TimeUnit.SECONDS)) { "fixture $method broadcast timed out" }
    check(failure == null) { "fixture $method failed: $failure" }
    return requireNotNull(response) { "fixture $method returned no status" }.also {
      check(it.getString("requestNonce") == nonce)
      check(it.getString("targetPackage") == VALIDATION_PACKAGE)
      check(it.getString("controlPackage") == testPackage)
    }
  }

  companion object {
    const val VALIDATION_PACKAGE = "app.timbre.audiobook.validation"
  }
}
