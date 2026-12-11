@file:Suppress("ktlint:standard:max-line-length")

package voice.app

import android.app.Application
import android.os.SystemClock
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.scanner.BookScanError
import java.io.File
import java.time.Instant
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ScannerPartialRegressionDeviceTest {
  @Test
  fun SCN06_failedOldChapterSurvivesFourSuccessesAndRecovers(): Unit = case("SCN06") { env ->
    val files = listOf("A", "B", "C").map { env.audio("$it.wav") }
    env.scan()
    assertTrue(env.reporter.bookErrors.value.isEmpty())
    assertEquals(files.map(env::chapterId), env.book().chapters)
    env.assertStored(files.map(env::chapterId))
    val original = env.book().copy(currentChapter = env.chapterId(files[1]), positionInChapter = 321L)
    env.contents.put(original)
    val oldB = requireNotNull(env.db.chapterDao().chapter(original.currentChapter))
    val writeStart = env.writes.size
    env.damage(files[1])
    val added = listOf(env.audio("D.wav"), env.audio("E.wav"))
    val expected = (files + added).map(env::chapterId)
    env.scan()
    val partial = env.book()
    assertEquals("four successes exceed old three chapters", 4, expected.size - 1)
    assertEquals(setOf(original.id), env.reporter.bookErrors.value.keys)
    val error = requireNotNull(env.reporter.bookErrors.value[original.id])
    assertEquals(BookScanError.Kind.AnalysisFailed, error.kind)
    assertEquals(1, error.failedChapters)
    assertEquals(expected, partial.chapters)
    assertEquals(original.currentChapter, partial.currentChapter)
    assertEquals(321L, partial.positionInChapter)
    assertTrue(partial.isActive)
    assertEquals("failed analysis retains old B", oldB, env.db.chapterDao().chapter(oldB.id))
    assertTrue(env.writes.size > writeStart)
    env.writes.drop(writeStart).forEach { write ->
      assertTrue("every committed book keeps all old chapters", write.chapters.containsAll(original.chapters))
      assertEquals(original.currentChapter, write.currentChapter)
      assertEquals(321L, write.positionInChapter)
    }
    env.assertNoDanglingWrites()
    env.assertStored(expected)
    env.evidence(
      "partial",
      "successes=4; oldCount=3; expected=$expected; persisted=$partial; failures=1; retainedOldB=true; observedWrites=${env.writes.size - writeStart}",
    )
    env.restore(files[1])
    env.scan()
    val recovered = env.book()
    assertTrue(env.reporter.bookErrors.value.isEmpty())
    assertEquals(expected, recovered.chapters)
    assertEquals(original.currentChapter, recovered.currentChapter)
    assertEquals(321L, recovered.positionInChapter)
    val healthyB = requireNotNull(env.db.chapterDao().chapter(oldB.id))
    assertTrue(healthyB.duration > 0L)
    assertEquals(files[1].length(), healthyB.fileSize)
    assertEquals(Instant.ofEpochMilli(files[1].lastModified()), healthyB.fileLastModified)
    assertTrue("B recovery must refresh old metadata", healthyB.fileLastModified != oldB.fileLastModified)
    env.assertStored(expected)
    env.assertNoDanglingWrites()
    env.evidence("recovered", "sameBUri=${healthyB.id}; errors=0; expected=$expected; persisted=$recovered; refreshedB=$healthyB")
  }

  @Test
  fun SCN07_firstBatchLastFailureNeverPublishesUnstored019(): Unit = case("SCN07-failure") { env ->
    val files = (1..500).map { env.audio("${it.toString().padStart(3, '0')}.wav") }
    env.damage(files[19])
    val expected = files.filterIndexed { index, _ -> index != 19 }.map(env::chapterId)
    val result = env.parseObserving()
    assertEquals(1, env.failed(result))
    assertEquals(expected, env.chapters(result).map { it.id })
    assertTrue(env.publications.size > 1)
    assertTrue("historical 019 must be published", env.publications.any { env.chapterId(files[18]) in it })
    assertTrue("no callback may reference an absent Room row", env.missingAtPublication.isEmpty())
    assertEquals(expected, env.publications.last())
    assertEquals(null, env.db.chapterDao().chapter(env.chapterId(files[19])))
    env.assertStored(expected)
    assertTrue(env.db.bookContentDao().all().isEmpty())
    env.evidence(
      "failure",
      "total=500; failed=020; failureCount=1; successful=499; historical019Observed=true; publications=${env.publications.size}; missingAtPublication=${env.missingAtPublication}; finalIds=$expected",
    )
  }

  @Test
  fun control_SCN07_all500ChaptersAreStoredBeforePublication(): Unit = case("SCN07-healthy") { env ->
    val files = (1..500).map { env.audio("${it.toString().padStart(3, '0')}.wav") }
    val expected = files.map(env::chapterId)
    val result = env.parseObserving()
    assertEquals(0, env.failed(result))
    assertEquals(expected, env.chapters(result).map { it.id })
    assertTrue(env.publications.size > 1)
    assertEquals(expected, env.publications.last())
    assertTrue(env.missingAtPublication.isEmpty())
    env.assertStored(expected)
    env.evidence(
      "healthy",
      "total=500; failures=0; publications=${env.publications.size}; missingAtPublication=${env.missingAtPublication}; finalIds=$expected",
    )
  }

  private fun case(
    label: String,
    block: suspend (PartialDeviceEnvironment) -> Unit,
  ) {
    runBlocking(Dispatchers.IO) {
      val application = ApplicationProvider.getApplicationContext<Application>()
      assertEquals("app.timbre.audiobook.validation", application.packageName)
      InstrumentationRegistry.getInstrumentation().uiAutomation.dropShellPermissionIdentity()
      val runId = UUID.randomUUID().toString()
      val batch = InstrumentationRegistry.getArguments().getString("setRunLabel").orEmpty()
      require(batch.matches(Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,95}")))
      val files = application.filesDir.canonicalFile
      val validation = File(files, "validation-evidence").canonicalFile
      assertEquals(files, validation.parentFile)
      assertTrue(validation.isDirectory || validation.mkdir())
      val parent = File(validation, "scanner-partial").canonicalFile
      assertEquals(validation, parent.parentFile)
      assertTrue(parent.isDirectory || parent.mkdir())
      val root = File(parent, runId).canonicalFile
      assertEquals(parent, root.parentFile)
      assertTrue(root.mkdir())
      fun record(
        stage: String,
        details: String,
      ) {
        val target = File(root, "$stage.txt").canonicalFile
        assertEquals(root, target.parentFile)
        assertTrue(target.createNewFile())
        val text = "setRunLabel=$batch; run=$runId; case=$label; stage=$stage; time=${Instant.now()}; elapsedMs=${SystemClock.elapsedRealtime()}; package=${application.packageName}; $details"
        target.writeText("$text\n")
        val _ = Log.i("AuditScannerPartial", text)
      }
      val lifecycle = BookshelfDeletionDeviceLifecycle(record = { record("lifecycle", it.toString()) })
      lifecycle.retainPath("case-root", root.canonicalPath)
      var failure: Throwable? = null
      try {
        val env = lifecycle.construct("partial-environment") { PartialDeviceEnvironment(application, root, lifecycle, ::record) }
        env.work { block(env) }
      } catch (error: Throwable) {
        failure = error
        throw error
      } finally {
        lifecycle.close(failure)
      }
    }
  }
}
