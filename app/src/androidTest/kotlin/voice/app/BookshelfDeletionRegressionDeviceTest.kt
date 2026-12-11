package voice.app

import android.os.Handler
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class BookshelfDeletionRegressionDeviceTest {
  private lateinit var fixture: BookshelfStateDeviceFixtures

  @Before
  fun prepareIsolatedFixture() {
    fixture = BookshelfStateDeviceFixtures()
  }

  @After
  fun closeFixture() {
    if (::fixture.isInitialized) {
      fixture.record(
        "BSH-06",
        "shelf-retained-${UUID.randomUUID()}",
        mapOf(
          "reason" to "ShelfCollectionsStore has no public close handle; retain its unique path until validation-process exit",
        ),
      )
    }
  }

  @Test
  fun BSH06_healthySafDeletionDeactivatesRoomAndKeepsMainResponsive() = runBlocking<Unit> {
    assertSafDeletion(slow = false)
  }

  @Test
  fun BSH06_slowSafDeletionKeepsRealMainHeartbeatRunning() = runBlocking<Unit> {
    assertSafDeletion(slow = false)
    assertSafDeletion(slow = true)
  }

  private suspend fun assertSafDeletion(slow: Boolean): Unit = coroutineScope {
    val case = if (slow) "slow-delete" else "healthy-delete"
    val lifecycleScenario = "$case-lifecycle-${UUID.randomUUID()}"
    val lifecycle = BookshelfDeletionDeviceLifecycle { report ->
      fixture.record("BSH-06", lifecycleScenario, report.details())
    }
    var failure: Throwable? = null
    try {
      val shelfRoot = lifecycle.construct("shelf-root-path") {
        (
          fixture.javaClass.getDeclaredField("root").run {
            isAccessible = true
            get(fixture) as File
          }
          ).canonicalFile
      }
      assertEquals(fixture.context.noBackupFilesDir.canonicalFile, shelfRoot.parentFile)
      assertTrue(shelfRoot.name.startsWith("bookshelf-state-"))
      lifecycle.retainPath("shelf-root", shelfRoot.canonicalPath)
      val data = lifecycle.construct("room-fixture") {
        DataRepositoryDeviceFixtures(deletionLifecycle = lifecycle)
      }
      val online = lifecycle.construct("online-fixture") {
        OnlineDeviceFixture("BSH06-$case", deletionLifecycle = lifecycle)
      }
      val documents = lifecycle.construct("documents-fixture") {
        BookshelfDocumentsDeviceFixture(fixture.context, slow)
      }
      lifecycle.onStop("documents-release") { withContext(Dispatchers.IO) { documents.release() } }
      lifecycle.releaseAfterStop("documents") { withContext(Dispatchers.IO) { documents.close() } }
      val content = data.putBook(documents.bookUri.toString(), chapterUris = listOf(documents.chapterUri.toString()))
      val shelf = lifecycle.construct("shelf-store") { fixture.store("$case-shelf") }
      shelf.save(null, "Deletion control", null, false)
      shelf.moveAll(listOf(content.id), shelf.state.first().collections.single().id)
      val components = lifecycle.construct("deletion-components") {
        BookshelfDeletionDeviceComponents(documents, data, online, shelf, lifecycle)
      }
      components.selectBook(content.id)
      val main = Handler(Looper.getMainLooper())
      val baselineBeat = CountDownLatch(1)
      assertTrue(main.post { baselineBeat.countDown() })
      assertTrue(
        withContext(Dispatchers.IO) {
          baselineBeat.await(2, TimeUnit.SECONDS)
        },
        "Healthy prerequisite: actual App Main must process a heartbeat",
      )
      val measurement = async(Dispatchers.IO) {
        try {
          val entered = documents.awaitDelete()
          val heartbeat = CountDownLatch(1)
          assertTrue(main.post { heartbeat.countDown() })
          val responsive = heartbeat.await(350, TimeUnit.MILLISECONDS)
          val stack = Looper.getMainLooper().thread.stackTrace.toList()
          val status = documents.status()
          fixture.record(
            "BSH-06",
            "$case-gate",
            mapOf(
              "layer" to "real-DeleteBookViewModel-SAF-provider-Room-Android-Main",
              "heartbeatWithinGate" to responsive.toString(),
              "observationWindowMs" to "350",
              "mainStack" to stack.joinToString("\n"),
              "gateExpired" to status.getBoolean("gateExpired").toString(),
              "enteredAtNanos" to entered.getLong("enteredAtNanos").toString(),
              "deleteThread" to status.getString("deleteThread").orEmpty(),
              "deleteCallerUid" to status.getInt("deleteCallerUid").toString(),
              "controlUid" to status.getInt("controlUid").toString(),
              "controlPackage" to status.getString("controlPackage").orEmpty(),
              "treeUri" to documents.treeUri.toString(),
              "persistedReadWrite" to fixture.context.contentResolver.persistedUriPermissions.any {
                it.uri == documents.treeUri && it.isReadPermission && it.isWritePermission
              }.toString(),
              "limit" to "Finite controlled provider delay; this measurement does not establish an actual ANR",
            ),
          )
          DeleteObservation(responsive, stack, status.getBoolean("gateExpired"))
        } finally {
          documents.release()
        }
      }
      lifecycle.ownJob("measurement", measurement)
      components.confirmDeletion()
      val observed = withTimeout(10_000) { measurement.await() }
      components.awaitDeletion()
      val status = documents.status()
      data.books.invalidateCaches()
      val after = checkNotNull(data.contents.get(content.id))
      val hasMembership = shelf.state.first().bookFolders.containsKey(content.id.value)
      fixture.record(
        "BSH-06",
        "$case-completed",
        mapOf(
          "heartbeatWithinGate" to observed.responsive.toString(),
          "actualDeletes" to status.getInt("deletes").toString(),
          "providerDeleted" to status.getBoolean("deleted").toString(),
          "roomActive" to after.isActive.toString(),
          "registrationRemoved" to (content.id in components.removedRegistrations).toString(),
          "membershipRemains" to hasMembership.toString(),
          "gateExpired" to status.getBoolean("gateExpired").toString(),
        ),
      )
      assertFalse(observed.expired || status.getBoolean("gateExpired"), "An expired gate cannot establish BSH-06")
      assertEquals(
        fixture.context.applicationInfo.uid,
        status.getInt("deleteCallerUid"),
        "Actual delete must use the validation application's ordinary UID",
      )
      assertEquals(1, status.getInt("deletes"))
      assertTrue(status.getBoolean("deleted"))
      assertFalse(after.isActive)
      assertTrue(content.id in components.removedRegistrations)
      assertFalse(hasMembership)
      if (!observed.responsive && slow) {
        assertTrue(
          observed.stack.any {
            it.className.contains("DeleteBookViewModel")
          },
          "Missing actual view model frame: fixture cannot attribute the Main stall",
        )
        assertTrue(
          observed.stack.any { it.className.contains("documentfile", ignoreCase = true) && it.methodName == "delete" },
          "Missing actual DocumentFile.delete frame: fixture cannot attribute the Main stall",
        )
      }
      assertTrue(
        observed.responsive,
        "BSH-06: real Main heartbeat stalled inside the actual DeleteBookViewModel SAF delete; stack=${observed.stack.joinToString("\n")}",
      )
    } catch (error: Throwable) {
      failure = error
    } finally {
      lifecycle.close(failure)
    }
  }

  private data class DeleteObservation(
    val responsive: Boolean,
    val stack: List<StackTraceElement>,
    val expired: Boolean,
  )
}
