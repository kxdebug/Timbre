package voice.app

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.DocumentsContract
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

internal class ScannerRegistrationDeviceFixtures(private val context: Context) {
  private val instrumentation = InstrumentationRegistry.getInstrumentation()
  private val testPackage = instrumentation.context.packageName
  val authority: String
  val a: Uri
  val b: Uri
  private val controlUid: Int
  private var nonce: String? = null
  private val attemptedTrees = linkedSetOf<String>()

  init {
    assertEquals("app.timbre.audiobook.validation", context.packageName)
    instrumentation.uiAutomation.dropShellPermissionIdentity()
    assertEquals(context.applicationInfo.uid, Process.myUid())
    assertNotEquals(PackageManager.PERMISSION_GRANTED, context.checkSelfPermission("android.permission.MANAGE_DOCUMENTS"))
    val provider = listOf("$testPackage.scannerfault", "${context.packageName}.scannerfault")
      .firstNotNullOfOrNull { context.packageManager.resolveContentProvider(it, 0) }
      ?: error("test-only ScannerFaultDocumentsProvider was not installed")
    assertEquals(testPackage, provider.packageName)
    assertEquals(ScannerFaultDocumentsProvider::class.java.name, provider.name)
    val receiver = context.packageManager.getReceiverInfo(ComponentName(testPackage, ScannerFixtureControlReceiver::class.java.name), 0)
    assertEquals(testPackage, receiver.packageName)
    assertEquals(provider.applicationInfo.uid, receiver.applicationInfo.uid)
    controlUid = provider.applicationInfo.uid
    assertNotEquals(Process.myUid(), controlUid)
    authority = provider.authority
    a = tree("900")
    b = tree("100")
    assertGrants(emptySet())
    assertDenied(a)
    assertDenied(b)
  }

  fun configure() {
    val response = call("configure")
    assertEquals(setOf("root", "900", "100"), requireNotNull(response.getStringArray("supportedTreeIds")).toSet())
  }

  fun grantBoth() {
    for (id in listOf("900", "100")) {
      assertTrue(attemptedTrees.add(id))
      val _ = call("grant", Bundle().apply { putString("treeId", id) })
      context.contentResolver.takePersistableUriPermission(tree(id), Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    assertGrants(setOf(a, b))
  }

  fun revokeA() {
    check("900" in attemptedTrees)
    val _ = call("revoke", Bundle().apply { putString("treeId", "900") })
    assertGrants(setOf(b))
    assertDenied(a)
  }

  fun restoreA() {
    check("900" in attemptedTrees)
    val _ = call("grant", Bundle().apply { putString("treeId", "900") })
    context.contentResolver.takePersistableUriPermission(a, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    assertGrants(setOf(a, b))
  }

  fun releaseOwned() {
    val errors = mutableListOf<Throwable>()
    for (id in attemptedTrees) {
      val _ = runCatching { call("revoke", Bundle().apply { putString("treeId", id) }) }.onFailure { errors += it }
    }
    val _ = runCatching { assertGrants(emptySet()) }.onFailure { errors += it }
    val _ = runCatching { call("configure") }.onFailure { errors += it }
    if (errors.isNotEmpty()) {
      val first = errors.first()
      errors.drop(1).forEach(first::addSuppressed)
      throw first
    }
  }

  fun assertGrants(expected: Set<Uri>) {
    val grants = context.contentResolver.persistedUriPermissions.filter { it.uri.authority == authority }
    assertEquals("fixture authority must have exactly this case's persisted grants", expected, grants.map { it.uri }.toSet())
    assertTrue(grants.all { it.isReadPermission })
  }

  fun grantEvidence(): String {
    val grants = context.contentResolver.persistedUriPermissions.filter { it.uri.authority == authority }
    return "targetUid=${Process.myUid()}; controlUid=$controlUid; persisted=${grants.map { "${it.uri}:read=${it.isReadPermission}" }}"
  }

  fun status(): Bundle = call("status")
  fun document(tree: Uri): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
  fun chapter(tree: Uri): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, if (tree == a) "99" else "10")
  private fun tree(id: String): Uri = DocumentsContract.buildTreeDocumentUri(authority, id)

  private fun assertDenied(tree: Uri) {
    var denied = false
    try {
      context.contentResolver.query(
        document(tree),
        arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
        null,
        null,
        null,
      )?.use { cursor ->
        val _ = cursor.count
      }
    } catch (_: SecurityException) {
      denied = true
    }
    assertTrue("ordinary validation UID must be denied $tree", denied)
  }

  private fun call(
    method: String,
    extras: Bundle? = null,
  ): Bundle {
    val token = nonce ?: request("bootstrap", UUID.randomUUID().toString()).getString("nonce")!!.also { nonce = it }
    return request(method, token, extras)
  }

  private fun request(
    method: String,
    token: String,
    extras: Bundle? = null,
  ): Bundle {
    check(Looper.myLooper() != Looper.getMainLooper())
    val completed = CountDownLatch(1)
    var response: Bundle? = null
    var failure: String? = null
    val receiver = object : BroadcastReceiver() {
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
      .putExtra("method", method).putExtra("nonce", token)
      .putExtra("targetPackage", context.packageName).putExtra("arguments", extras)
    context.sendOrderedBroadcast(intent, null, receiver, Handler(Looper.getMainLooper()), Activity.RESULT_CANCELED, null, null)
    check(completed.await(5, TimeUnit.SECONDS)) { "control $method timed out; grant may have applied before lost reply" }
    check(failure == null) { "control $method failed: $failure" }
    return requireNotNull(response).also {
      assertEquals(token, it.getString("requestNonce"))
      assertEquals(context.packageName, it.getString("targetPackage"))
      assertEquals(testPackage, it.getString("controlPackage"))
      assertEquals(controlUid, it.getInt("controlUid"))
    }
  }
}
