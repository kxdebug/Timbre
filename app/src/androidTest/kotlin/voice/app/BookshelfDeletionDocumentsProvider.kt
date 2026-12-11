package voice.app

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.provider.DocumentsContract
import androidx.test.platform.app.InstrumentationRegistry
import java.io.Closeable
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal class BookshelfDocumentsDeviceFixture(
  val context: Context,
  slow: Boolean,
) : Closeable {
  private val testPackage = InstrumentationRegistry.getInstrumentation().context.packageName
  private val rootId = "BSH06-${UUID.randomUUID()}"
  private val callbackThread = HandlerThread("BSH06-control-results").apply { start() }
  private val callbackHandler = Handler(callbackThread.looper)
  private var nonce: String? = null
  private var configured = false
  private var granted = false
  private var persisted = false
  private var closed = false
  val authority: String
  val treeUri: Uri
  val bookUri: Uri
  val chapterUri: Uri

  init {
    try {
      assertEquals(BookshelfStateDeviceFixtures.VALIDATION_PACKAGE, context.packageName)
      val info = context.packageManager.getProviderInfo(
        ComponentName(testPackage, BookshelfValidationDocumentsProvider::class.java.name),
        0,
      )
      assertEquals(testPackage, info.packageName)
      assertEquals(BookshelfValidationDocumentsProvider::class.java.name, info.name)
      authority = requireNotNull(info.authority)
      treeUri = DocumentsContract.buildTreeDocumentUri(authority, rootId)
      bookUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, "$rootId/book")
      chapterUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, "$rootId/book/1.mp3")
      InstrumentationRegistry.getInstrumentation().uiAutomation.dropShellPermissionIdentity()
      val _ = call("configure", Bundle().apply { putBoolean("slow", slow) })
      configured = true
      val _ = call("grant")
      granted = true
      context.contentResolver.takePersistableUriPermission(treeUri, READ_WRITE)
      persisted = true
      assertTrue(context.contentResolver.persistedUriPermissions.any { it.uri == treeUri && it.isReadPermission && it.isWritePermission })
      val documentType = Class.forName("androidx.documentfile.provider.DocumentFile")
      val document =
        requireNotNull(documentType.getMethod("fromSingleUri", Context::class.java, Uri::class.java).invoke(null, context, bookUri))
      assertTrue(
        documentType.getMethod("exists").invoke(document) as Boolean,
        "Healthy prerequisite: ordinary client must read metadata with the real URI grant",
      )
      assertTrue(documentType.getMethod("isDirectory").invoke(document) as Boolean)
      assertTrue(documentType.getMethod("canWrite").invoke(document) as Boolean)
      val status = status()
      assertTrue(status.getInt("metadataQueries") >= 2)
      assertEquals(0, status.getInt("deletes"))
    } catch (failure: Throwable) {
      runCatching { close() }.exceptionOrNull()?.let(failure::addSuppressed)
      throw failure
    }
  }

  fun status(): Bundle = call("status")
  fun awaitDelete(): Bundle = call("awaitDelete")
  fun release() {
    val _ = call("release")
  }

  private fun call(
    method: String,
    extras: Bundle = Bundle(),
  ): Bundle {
    val session = nonce ?: request("bootstrap", UUID.randomUUID().toString(), Bundle()).getString("nonce")
      .let { requireNotNull(it) }.also { nonce = it }
    return request(method, session, Bundle(extras).apply { putString("rootId", rootId) })
  }

  private fun request(
    method: String,
    requestNonce: String,
    extras: Bundle,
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
        if (resultCode == Activity.RESULT_OK) response = getResultExtras(false) else failure = resultData ?: "resultCode=$resultCode"
        completed.countDown()
      }
    }
    val intent = Intent(BookshelfFixtureControlReceiver.ACTION)
      .setComponent(ComponentName(testPackage, BookshelfFixtureControlReceiver::class.java.name))
      .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES or Intent.FLAG_RECEIVER_FOREGROUND)
      .putExtra("method", method)
      .putExtra("nonce", requestNonce)
      .putExtra("targetPackage", context.packageName)
      .putExtra("arguments", extras)
    context.sendOrderedBroadcast(intent, null, receiver, callbackHandler, Activity.RESULT_CANCELED, null, null)
    check(completed.await(6, TimeUnit.SECONDS)) { "BSH06 $method control timed out" }
    check(failure == null) { "BSH06 $method control failed: $failure" }
    return requireNotNull(response).also {
      check(it.getString("requestNonce") == requestNonce)
      check(it.getString("targetPackage") == BookshelfStateDeviceFixtures.VALIDATION_PACKAGE)
      check(it.getString("controlPackage") == testPackage)
    }
  }

  override fun close() {
    if (closed) return
    closed = true
    var failure: Throwable? = null
    fun attempt(action: () -> Unit) {
      try {
        action()
      } catch (error: Throwable) {
        if (failure == null) failure = error else requireNotNull(failure).addSuppressed(error)
      }
    }
    if (configured) attempt { release() }
    if (persisted) attempt { context.contentResolver.releasePersistableUriPermission(treeUri, READ_WRITE) }
    if (granted) attempt { val _ = call("revoke") }
    if (configured) attempt { val _ = call("cleanup") }
    attempt {
      val _ = callbackThread.quitSafely()
      callbackThread.join(2_000)
      check(!callbackThread.isAlive)
    }
    failure?.let { throw it }
  }

  companion object {
    private const val READ_WRITE = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
  }
}
