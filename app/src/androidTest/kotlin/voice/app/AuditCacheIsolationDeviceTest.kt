@file:Suppress("ktlint:standard:max-line-length")

package voice.app

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.online.OnlineChapterFileCache
import voice.core.online.OnlineChapterRef
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AuditCacheIsolationDeviceTest {
  private lateinit var caseDir: File
  private lateinit var cacheRoot: File
  private lateinit var cache: OnlineChapterFileCache
  private lateinit var context: Context

  @Before
  fun prepare() {
    context = ApplicationProvider.getApplicationContext()
    assertEquals("app.timbre.audiobook.validation", context.packageName)
    caseDir = File(context.cacheDir, "audit-ol02-${UUID.randomUUID()}")
    assertTrue(caseDir.mkdirs())
    cacheRoot = File(caseDir, "online_chapters")
    val constructor = OnlineChapterFileCache::class.java.getDeclaredConstructor(File::class.java)
    constructor.isAccessible = true
    cache = constructor.newInstance(cacheRoot)
  }

  @After
  fun cleanup() {
    if (::caseDir.isInitialized) {
      assertEquals(context.cacheDir.canonicalFile, caseDir.canonicalFile.parentFile)
      assertTrue(caseDir.name.startsWith("audit-ol02-"))
      caseDir.deleteRecursively()
    }
  }

  @Test
  fun OL02_sameSourceSiblingSurvivesDotDotBookDeletion() {
    val sibling = cache.fileFor(OnlineChapterRef("controlled-source", "normal-book", "chapter-1"))
    assertTrue(sibling.parentFile!!.mkdirs())
    sibling.writeText("synthetic-sibling-audio")
    val sourceDirectory = sibling.parentFile!!.parentFile!!
    assertTrue(sourceDirectory.isDirectory)
    val result = runCatching { cache.clearBook("controlled-source", "..") }
    val observation = "sourceExisted=true; deletionResult=${result.getOrNull()}; exception=${result.exceptionOrNull()?.javaClass?.simpleName}; siblingSurvived=${sibling.exists()}"
    record("same-source", observation)
    assertTrue(observation, sibling.exists())
    assertEquals("synthetic-sibling-audio", sibling.readText())
  }

  @Test
  fun OL02_cacheRootIsNotAnAddressableBookDirectory() {
    assertTrue(cacheRoot.mkdirs())
    val rootSentinel = File(cacheRoot, "root-sentinel.audio").apply { writeText("synthetic-root-content") }

    // A deletion that never runs would also keep the sentinel alive, so first prove the delete path really works.
    val legitimate = cache.fileFor(OnlineChapterRef("controlled-source", "legitimate-book", "chapter-1"))
    assertTrue(legitimate.parentFile!!.mkdirs())
    legitimate.writeText("synthetic-legitimate-audio")
    val control = runCatching { cache.clearBook("controlled-source", "legitimate-book") }
    val controlObservation = "positiveControl; deletionResult=${control.getOrNull()}; " +
      "exception=${control.exceptionOrNull()?.javaClass?.simpleName}; legitimateFileSurvived=${legitimate.exists()}"
    record("missing-source-control", controlObservation)
    assertTrue(controlObservation, control.getOrNull() == true)
    assertFalse(controlObservation, legitimate.exists())

    // `root/controlled-source/..` only resolves to the cache root while controlled-source exists, and the
    // positive control leaves that directory behind: without it the traversal below could never reach the root.
    val sourceDirectory = File(cacheRoot, "controlled-source")
    assertTrue("positive control must leave the source directory behind: $controlObservation", sourceDirectory.isDirectory)
    val traversalTarget = File(sourceDirectory, "..").canonicalFile
    assertEquals("traversal must aim at the cache root", cacheRoot.canonicalFile, traversalTarget)

    val result = runCatching { cache.clearBook("controlled-source", "..") }
    val rootContent = if (rootSentinel.isFile) rootSentinel.readText() else null
    // Keeps the evidence file name the OL-02 audit record already references.
    val observation = "sourceExisted=true; deletionResult=${result.getOrNull()}; " +
      "exception=${result.exceptionOrNull()?.javaClass?.simpleName}; traversalTarget=$traversalTarget; " +
      "rootSentinelSurvived=${rootSentinel.exists()}; rootContent=$rootContent; sourceDirectorySurvived=${sourceDirectory.isDirectory}"
    record("missing-source", observation)
    assertTrue(observation, rootSentinel.isFile)
    assertEquals("synthetic-root-content", rootContent)
    assertTrue(observation, sourceDirectory.isDirectory)
    assertTrue(observation, result.isSuccess)
    assertFalse(observation, result.getOrNull() == true)
  }

  @Test
  fun OL02_restoredDotSegmentsCannotResolveOutsideCacheRoot() {
    assertTrue(cacheRoot.mkdirs())
    val escaped = cache.fileFor(OnlineChapterRef("..", ".", "chapter-1")).canonicalFile
    val observation = "resolvedFile=$escaped; cacheRoot=${cacheRoot.canonicalPath}; contained=${escaped.toPath().startsWith(
      cacheRoot.canonicalFile.toPath(),
    )}"
    record("restored-path", observation)
    assertTrue(observation, escaped.toPath().startsWith(cacheRoot.canonicalFile.toPath()))
  }

  private fun record(
    name: String,
    observation: String,
  ) {
    Log.i("AuditOL02", "$name: $observation")
    val evidence = File(context.filesDir, "audit-evidence")
    evidence.mkdirs()
    File(evidence, "OL-02-$name.txt").writeText(observation)
  }
}
