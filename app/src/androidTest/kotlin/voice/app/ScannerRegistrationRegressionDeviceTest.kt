@file:Suppress("ktlint:standard:max-line-length")

package voice.app

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.data.BookContent
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.folders.AudiobookFolderSnapshot
import voice.core.data.folders.FolderType
import java.io.File
import java.time.Instant
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ScannerRegistrationRegressionDeviceTest {
  @Test
  fun SCN04_lostGrantPreservesBookUntilRegistrationIsActuallyRemoved() {
    runBlocking(Dispatchers.IO) {
      val application = ApplicationProvider.getApplicationContext<Application>()
      assertEquals("app.timbre.audiobook.validation", application.packageName)
      val runId = UUID.randomUUID().toString()
      val batchLabel = InstrumentationRegistry.getArguments().getString("setRunLabel").orEmpty()
      val files = application.filesDir.canonicalFile
      val validation = File(files, "validation-evidence").canonicalFile
      assertEquals(files, validation.parentFile)
      assertTrue(validation.isDirectory || validation.mkdir())
      val parent = File(validation, "scanner-registration").canonicalFile
      assertEquals(validation, parent.parentFile)
      assertTrue(parent.isDirectory || parent.mkdir())
      val root = File(parent, runId).canonicalFile
      assertEquals(parent, root.parentFile)
      assertTrue(root.mkdir())
      fun evidence(
        label: String,
        observation: String,
      ) {
        val target = File(root, "$label.txt").canonicalFile
        assertEquals(root, target.parentFile)
        assertTrue(target.createNewFile())
        val text = "setRunLabel=$batchLabel; run=$runId; case=$label; wallTime=${Instant.now()}; elapsedMs=${SystemClock.elapsedRealtime()}; package=${application.packageName}; $observation"
        target.writeText("$text\n")
        val _ = Log.i("AuditScannerRegistration", text)
      }
      val lifecycle = BookshelfDeletionDeviceLifecycle(record = { evidence("lifecycle", it.toString()) })
      lifecycle.retainPath("case-root", root.canonicalPath)
      var failure: Throwable? = null
      try {
        val fixtures = ScannerRegistrationDeviceFixtures(application)
        lifecycle.releaseAfterStop("case-owned-900-100-grants") { fixtures.releaseOwned() }
        fixtures.configure()
        fixtures.grantBoth()
        val env = lifecycle.construct("registration-components") { ScannerRegistrationDeviceComponents(application, lifecycle) }
        val a = seed(env, fixtures.document(fixtures.a), fixtures.chapter(fixtures.a), "Book A", 42_000L)
        val b = seed(env, fixtures.document(fixtures.b), fixtures.chapter(fixtures.b), "Book B", 17_000L)
        env.folders.add(fixtures.a, FolderType.SingleFolder)
        env.folders.add(fixtures.b, FolderType.SingleFolder)
        assertTrue(env.folders.hasAnyFolders())

        val healthy =
          snapshot(
            env,
            fixtures,
            registered = setOf(fixtures.a, fixtures.b),
            resolved = setOf(fixtures.a, fixtures.b),
            unresolved = emptySet(),
          )
        assertTrue(healthy.isComplete)
        scanAndObserve("healthy-both", env, fixtures, a, b, aActive = true, expectAReads = true, snapshot = healthy, evidence = ::evidence)

        fixtures.revokeA()
        val partial =
          snapshot(env, fixtures, registered = setOf(fixtures.a, fixtures.b), resolved = setOf(fixtures.b), unresolved = setOf(fixtures.a))
        assertFalse(partial.isComplete)
        assertTrue(env.folders.hasAnyFolders())
        scanAndObserve("lost-A-grant", env, fixtures, a, b, aActive = true, expectAReads = false, snapshot = partial, evidence = ::evidence)
        fixtures.assertGrants(setOf(fixtures.b))

        // This is registration removal, after the incomplete-snapshot oracle already ran.
        env.folders.remove(fixtures.a, FolderType.SingleFolder)
        val removed = snapshot(env, fixtures, registered = setOf(fixtures.b), resolved = setOf(fixtures.b), unresolved = emptySet())
        assertTrue(removed.isComplete)
        scanAndObserve("removed-A-registration", env, fixtures, a, b, aActive = false, expectAReads = false, snapshot = removed, evidence = ::evidence)
        fixtures.assertGrants(setOf(fixtures.b))

        fixtures.restoreA()
        env.folders.add(fixtures.a, FolderType.SingleFolder)
        val restored =
          snapshot(
            env,
            fixtures,
            registered = setOf(fixtures.a, fixtures.b),
            resolved = setOf(fixtures.a, fixtures.b),
            unresolved = emptySet(),
          )
        assertTrue(restored.isComplete)
        scanAndObserve("re-registered-A", env, fixtures, a, b, aActive = true, expectAReads = true, snapshot = restored, evidence = ::evidence)
        fixtures.assertGrants(setOf(fixtures.a, fixtures.b))
      } catch (error: Throwable) {
        failure = error
        throw error
      } finally {
        lifecycle.close(failure)
      }
    }
  }

  private suspend fun seed(
    env: ScannerRegistrationDeviceComponents,
    document: Uri,
    chapter: Uri,
    name: String,
    position: Long,
  ): BookContent {
    val content = env.data.putBook(
      document.toString(),
      listOf(chapter.toString()),
      durationMs = 100_000L,
      positionMs = position,
      name = name,
    )
    env.data.chapters.put(Chapter(ChapterId(chapter), "Chapter 1", 100_000L, Instant.ofEpochMilli(1_000L), 16_044L, emptyList()))
    return content
  }

  private suspend fun snapshot(
    env: ScannerRegistrationDeviceComponents,
    fixtures: ScannerRegistrationDeviceFixtures,
    registered: Set<Uri>,
    resolved: Set<Uri>,
    unresolved: Set<Uri>,
  ): AudiobookFolderSnapshot {
    val result = env.folders.snapshot().first()
    assertEquals(registered, result.registeredUris.values.flatten().toSet())
    assertEquals(registered, result.registeredUris[FolderType.SingleFolder])
    assertEquals(resolved, result.folders.values.flatten().map { it.uri }.toSet())
    assertEquals(resolved.map(fixtures::document).toSet(), result.folders.values.flatten().map { it.documentFile.uri }.toSet())
    assertEquals(unresolved, result.unresolvedUris)
    assertEquals(registered, env.registrations.data.first())
    return result
  }

  private suspend fun scanAndObserve(
    label: String,
    env: ScannerRegistrationDeviceComponents,
    fixtures: ScannerRegistrationDeviceFixtures,
    a: BookContent,
    b: BookContent,
    aActive: Boolean,
    expectAReads: Boolean,
    snapshot: AudiobookFolderSnapshot,
    evidence: (String, String) -> Unit,
  ) {
    val before = fixtures.status()
    env.scanAndAwait()
    val after = fixtures.status()
    val aQueries = after.getInt("aChildQueries") - before.getInt("aChildQueries")
    val bQueries = after.getInt("bChildQueries") - before.getInt("bChildQueries")
    assertTrue("B must be enumerated by this real scan, after all control queries", bQueries > 0)
    if (expectAReads) assertTrue(aQueries > 0) else assertEquals(0, aQueries)
    assertEquals(0, after.getInt("injectedFailures"))
    // Query physical Room rows directly; never use the repositories' memory cache as this oracle.
    val rows = env.data.db.bookContentDao().all().associateBy { it.id }
    assertEquals(setOf(a.id, b.id), rows.keys)
    assertEquals(a.copy(isActive = aActive), rows[a.id])
    assertEquals(b, rows[b.id])
    assertEquals(42_000L, requireNotNull(rows[a.id]).positionInChapter)
    assertEquals(17_000L, requireNotNull(rows[b.id]).positionInChapter)
    assertEquals(a.currentChapter, requireNotNull(rows[a.id]).currentChapter)
    assertEquals(b.currentChapter, requireNotNull(rows[b.id]).currentChapter)
    evidence(
      label,
      "grantState=${fixtures.grantEvidence()}; registered=${snapshot.registeredUris}; resolved=${snapshot.folders.mapValues {
        it.value.map { row -> row.uri }
      }}; unresolved=${snapshot.unresolvedUris}; complete=${snapshot.isComplete}; aChildDelta=$aQueries; bChildDelta=$bQueries; aActive=$aActive; bActive=true; aPosition=42000; bPosition=17000; roomRows=${rows.keys}; scannerErrors=${env.trigger.bookScanErrors.value}",
    )
  }
}
