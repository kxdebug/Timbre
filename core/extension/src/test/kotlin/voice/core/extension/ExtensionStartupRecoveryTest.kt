@file:Suppress("ktlint:standard:max-line-length")

package voice.core.extension

import android.app.Application
import android.content.Context
import androidx.datastore.core.DataStore
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import voice.core.extension.engine.ExtensionManifest
import voice.core.extension.engine.JdrArchive
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Disk-layout and storage-fault checks; actual Android process termination is tested separately. */
@RunWith(RobolectricTestRunner::class)
class ExtensionStartupRecoveryTest {
  @get:Rule
  val files = TemporaryFolder()

  private val json = Json { ignoreUnknownKeys = true }
  private val old = version("1.0.0", "old.js", "EXT02_OLD", 100)
  private val next = version("2.0.0", "new.js", "EXT02_NEW", 101)

  @Test
  fun EXT02_firstRegistrySubscriptionRestoresLastCommittedPackage() = runTest {
    val fixture = Fixture()
    fixture.interrupt(old, next)
    val registryBytes = fixture.registryFile.readBytes()

    assertEquals(listOf(old.pkg), fixture.manager.packagesStore().data.first())
    fixture.assertPackage(old)
    assertContentEquals(registryBytes, fixture.registryFile.readBytes())
    fixture.assertNoTransaction()
    assertEquals(listOf(old.pkg), fixture.manager.installed())
    fixture.assertPackage(old)
  }

  @Test
  fun EXT02_firstRenameInterruptionRestoresTheBackupBeforePublishingRegistry() = runTest {
    val fixture = Fixture()
    fixture.interrupt(old, next, switch = Switch.BACKED_UP)
    assertFalse(fixture.live.exists())

    assertEquals(listOf(old.pkg), fixture.manager.installed())
    fixture.assertPackage(old)
    fixture.assertNoTransaction()
  }

  @Test
  fun EXT02_publishedTransactionBeforeAnyRenameKeepsTheOriginalFiles() = runTest {
    val fixture = Fixture()
    fixture.interrupt(old, next, switch = Switch.PREPARED)

    assertEquals(listOf(old.pkg), fixture.manager.packagesStore().data.first())
    fixture.assertPackage(old)
    fixture.assertNoTransaction()
  }

  @Test
  fun EXT02_partialTransactionPublicationCannotSwitchOrReplaceOriginalFiles() = runTest {
    val fixture = Fixture()
    fixture.writeRegistry(listOf(old.pkg))
    fixture.writePackage(fixture.live, old)
    fixture.writePackage(fixture.staging, next)
    fixture.temporary.writeText("{partial transaction")

    assertEquals(listOf(old.pkg), fixture.manager.packagesStore().data.first())
    fixture.assertPackage(old)
    fixture.assertNoTransaction()
  }

  @Test
  fun EXT02_committedRegistryKeepsNewFilesAndCleansItsRemainingBackup() = runTest {
    val fixture = Fixture()
    fixture.interrupt(old, next)
    fixture.writeRegistry(listOf(next.pkg))
    val registryBytes = fixture.registryFile.readBytes()

    assertEquals(listOf(next.pkg), fixture.manager.packagesStore().data.first())
    fixture.assertPackage(next)
    assertContentEquals(registryBytes, fixture.registryFile.readBytes())
    fixture.assertNoTransaction()
  }

  @Test
  fun EXT02_identicalManifestAndScriptPathStillRollBackUncommittedContent() = runTest {
    val fixture = Fixture()
    val replacement = version("1.0.0", "old.js", "EXT02_DIFFERENT_BYTES", 101)
    assertEquals(old.pkg.manifest, replacement.pkg.manifest)
    fixture.interrupt(old, replacement)
    assertFalse(old.scripts == replacement.scripts)

    assertEquals(listOf(old.pkg), fixture.manager.packagesStore().data.first())
    fixture.assertPackage(old)
    fixture.assertNoTransaction()
  }

  @Test
  fun EXT02_identicalManifestKeepsReplacementAfterItsGenerationWasCommitted() = runTest {
    val fixture = Fixture()
    val replacement = version("1.0.0", "old.js", "EXT02_DIFFERENT_BYTES", 101)
    assertEquals(old.pkg.manifest, replacement.pkg.manifest)
    fixture.interrupt(old, replacement)
    fixture.writeRegistry(listOf(replacement.pkg))

    assertEquals(listOf(replacement.pkg), fixture.manager.packagesStore().data.first())
    fixture.assertPackage(replacement)
    fixture.assertNoTransaction()
  }

  @Test
  fun EXT02_recoveryCanResumeAfterRemovingCandidateBeforeRestoringBackup() = runTest {
    val fixture = Fixture()
    fixture.interrupt(old, next)
    assertTrue(fixture.live.deleteRecursively())

    fixture.recovery.recover(listOf(old.pkg))
    fixture.assertPackage(old)
    fixture.assertNoTransaction()
    val recovered = fixture.snapshot()
    fixture.recovery.recover(listOf(old.pkg))
    assertEquals(recovered, fixture.snapshot())
  }

  @Test
  fun EXT02_recoveryCanResumeAfterBackupRenameBeforeJournalRemoval() = runTest {
    val fixture = Fixture()
    fixture.interrupt(old, next)
    assertTrue(fixture.live.deleteRecursively())
    assertTrue(fixture.backup.renameTo(fixture.live))
    assertTrue(fixture.pending.isFile)

    fixture.recovery.recover(listOf(old.pkg))
    fixture.assertPackage(old)
    fixture.assertNoTransaction()
  }

  @Test
  fun EXT02_mismatchedBackupKeepsAllFilesAndFailsFirstSubscription() = runTest {
    val fixture = Fixture()
    fixture.interrupt(old, next)
    assertTrue(fixture.backup.resolve("old.js").delete())
    val before = fixture.snapshot()

    val _ = assertFailsWith<IOException> { fixture.manager.packagesStore().data.first() }
    assertEquals(before, fixture.snapshot())
    val _ = assertFailsWith<IOException> { fixture.recovery.recover(listOf(old.pkg)) }
    assertEquals(before, fixture.snapshot())
    assertTrue(fixture.pending.isFile)
    fixture.assertPackage(next)
  }

  @Test
  fun EXT02_corruptJournalDoesNotDiscardTheOnlyRegisteredBackup() = runTest {
    val fixture = Fixture()
    fixture.interrupt(old, next)
    fixture.pending.writeText("{broken transaction")
    val before = fixture.snapshot()

    val _ = assertFailsWith<IOException> { fixture.recovery.recover(listOf(old.pkg)) }
    assertEquals(before, fixture.snapshot())
    assertTrue(fixture.backup.resolve("old.js").isFile)
  }

  @Test
  fun EXT02_legacyInterruptedVersionChangeRestoresTheRegisteredBackup() = runTest {
    val fixture = Fixture()
    fixture.interrupt(old, next, journal = false)
    val registryBytes = fixture.registryFile.readBytes()

    assertEquals(listOf(old.pkg), fixture.manager.packagesStore().data.first())
    fixture.assertPackage(old)
    assertContentEquals(registryBytes, fixture.registryFile.readBytes())
    fixture.assertNoTransaction()
  }

  @Test
  fun EXT02_ambiguousLegacySameManifestKeepsBothCopiesInsteadOfGuessing() = runTest {
    val fixture = Fixture()
    val replacement = version("1.0.0", "old.js", "EXT02_DIFFERENT_BYTES", 101)
    fixture.interrupt(old, replacement, journal = false)
    val before = fixture.snapshot()

    val _ = assertFailsWith<IOException> { fixture.manager.packagesStore().data.first() }
    assertEquals(before, fixture.snapshot())
  }

  @Test
  fun EXT02_firstInstallWithoutARegistryCommitRemovesOnlyItsUnregisteredCandidate() = runTest {
    val fixture = Fixture()
    fixture.writeRegistry(emptyList())
    fixture.writePackage(fixture.staging, next)
    fixture.recovery.prepare(next.pkg, hadDirectory = false)
    assertTrue(fixture.staging.renameTo(fixture.live))
    val registryBytes = fixture.registryFile.readBytes()

    assertTrue(fixture.manager.packagesStore().data.first().isEmpty())
    assertFalse(fixture.live.exists())
    assertContentEquals(registryBytes, fixture.registryFile.readBytes())
    fixture.assertNoTransaction()
  }

  @Test
  fun EXT02_mutationRecoversPendingFilesBeforeChangingSourceSettings() = runTest {
    val fixture = Fixture()
    fixture.interrupt(old, next)

    fixture.manager.setSourceEnabled(SOURCE_ID, true)
    fixture.assertPackage(old)
    fixture.assertNoTransaction()
    val changed = fixture.manager.installed().single()
    assertEquals(old.pkg.copy(sourceEnabled = mapOf(SOURCE_ID to true)), changed)
  }

  @Test
  fun EXT02_installGenerationsIncreaseEvenWhenTheStoredTimestampIsInTheFuture() = runTest {
    val fixture = Fixture()
    val future = old.copy(pkg = old.pkg.copy(installedAtMillis = Long.MAX_VALUE - 2))
    fixture.writePackage(fixture.live, future)
    val registry = MemoryRegistry(listOf(future.pkg))
    val manager = fixture.manager(registry)
    val replacement = version("1.0.0", "old.js", "EXT02_DIFFERENT_BYTES", 101)

    val _ = manager.install(replacement.archive)
    assertEquals(Long.MAX_VALUE - 1, manager.installed().single().installedAtMillis)
    fixture.assertPackage(replacement)
    fixture.assertNoTransaction()
  }

  @Test
  fun EXT02_cleanupFailureAfterRegistryCommitNeverRollsBackTheCommittedFiles() = runTest {
    val fixture = Fixture()
    fixture.writePackage(fixture.live, old)
    val registry = MemoryRegistry(listOf(old.pkg))
    val manager = fixture.manager(registry)
    mockkStatic("kotlin.io.FilesKt__UtilsKt")
    try {
      every { fixture.backup.deleteRecursively() } returns false
      val failure = assertFailsWith<IOException> { manager.install(next.archive) }
      assertTrue(failure.message.orEmpty().contains("无法清理扩展安装文件"))
      assertEquals(next.pkg.manifest, registry.data.first().single().manifest)
      fixture.assertPackage(next)
      assertTrue(fixture.backup.resolve("old.js").isFile)
      assertTrue(fixture.pending.isFile)
    } finally {
      unmockkStatic("kotlin.io.FilesKt__UtilsKt")
    }

    fixture.recovery.recover(registry.data.first())
    fixture.assertPackage(next)
    fixture.assertNoTransaction()
  }

  private inner class Fixture {
    val root: File = files.newFolder()
    val extensionRoot: File = root.resolve("extensions").apply { check(mkdir()) }
    val live: File = extensionRoot.resolve(PACKAGE_ID)
    val backup: File = extensionRoot.resolve(".$PACKAGE_ID.backup")
    val staging: File = extensionRoot.resolve(".$PACKAGE_ID.staging")
    val pending: File = extensionRoot.resolve(".$PACKAGE_ID.pending")
    val temporary: File = extensionRoot.resolve(".$PACKAGE_ID.pending.tmp")
    val registryFile: File = root.resolve("datastore/extensionPackages")
    val recovery = ExtensionInstallRecovery(extensionRoot, json)
    private val application = object : Application() {
      override fun getFilesDir(): File = root
      override fun getApplicationContext(): Context = this
    }
    val manager: ExtensionManager by lazy { ExtensionManager(application, ExtensionStoreFactory(application)) }

    fun manager(registry: DataStore<List<InstalledExtensionPackage>>): ExtensionManager {
      val factory = mockk<ExtensionStoreFactory>()
      every { factory.json } returns json
      every { factory.packages() } returns registry
      return ExtensionManager(application, factory)
    }

    fun interrupt(
      original: Version,
      candidate: Version,
      switch: Switch = Switch.SWITCHED,
      journal: Boolean = true,
    ) {
      writeRegistry(listOf(original.pkg))
      writePackage(live, original)
      writePackage(staging, candidate)
      if (journal) recovery.prepare(candidate.pkg, hadDirectory = true)
      if (switch != Switch.PREPARED) assertTrue(live.renameTo(backup))
      if (switch == Switch.SWITCHED) assertTrue(staging.renameTo(live))
    }

    fun writeRegistry(packages: List<InstalledExtensionPackage>) {
      check(registryFile.parentFile!!.isDirectory || registryFile.parentFile!!.mkdirs())
      // Whitespace makes a gratuitous registry rewrite observable.
      registryFile.writeText(" \n" + json.encodeToString(ListSerializer(InstalledExtensionPackage.serializer()), packages) + "\n")
    }

    fun writePackage(
      directory: File,
      version: Version,
    ) {
      check(directory.mkdirs())
      directory.resolve("manifest.json").writeText(json.encodeToString(ExtensionManifest.serializer(), version.pkg.manifest))
      version.scripts.forEach { (name, script) ->
        val file = directory.resolve(name)
        check(file.parentFile!!.isDirectory || file.parentFile!!.mkdirs())
        file.writeText(script)
      }
    }

    fun assertPackage(version: Version) {
      assertEquals(version.pkg.manifest, json.decodeFromString(ExtensionManifest.serializer(), live.resolve("manifest.json").readText()))
      version.scripts.forEach { (name, script) -> assertEquals(script, live.resolve(name).readText()) }
    }

    fun assertNoTransaction() {
      assertFalse(backup.exists())
      assertFalse(staging.exists())
      assertFalse(pending.exists())
      assertFalse(temporary.exists())
    }

    fun snapshot(): Map<String, List<Byte>> = root.walkTopDown().filter { it.isFile }
      .associate { file -> file.relativeTo(root).invariantSeparatorsPath to file.readBytes().toList() }
  }

  private class MemoryRegistry(initial: List<InstalledExtensionPackage>) : DataStore<List<InstalledExtensionPackage>> {
    private val values = MutableStateFlow(initial)
    override val data: Flow<List<InstalledExtensionPackage>> = values

    override suspend fun updateData(
      transform: suspend (List<InstalledExtensionPackage>) -> List<InstalledExtensionPackage>,
    ): List<InstalledExtensionPackage> = transform(values.value).also { values.value = it }
  }

  private enum class Switch { PREPARED, BACKED_UP, SWITCHED }

  private data class Version(
    val pkg: InstalledExtensionPackage,
    val scripts: Map<String, String>,
    val archive: ByteArray,
  )

  private fun version(
    version: String,
    script: String,
    title: String,
    installedAtMillis: Long,
  ): Version {
    val manifest = """{"id":"$PACKAGE_ID","name":"EXT02 recovery","version":"$version","sources":[{"id":"$SOURCE_ID","name":"EXT02","script":"$script"}]}"""
    val contents = "registerSource({id:'$SOURCE_ID',async search(){return [{id:'control',bookTitle:'$title'}]}});"
    val output = ByteArrayOutputStream()
    ZipOutputStream(output).use { zip ->
      listOf("manifest.json" to manifest, script to contents).forEach { (name, value) ->
        zip.putNextEntry(ZipEntry(name))
        zip.write(value.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
      }
    }
    val bytes = output.toByteArray()
    val parsed = JdrArchive.parse(bytes)
    return Version(
      InstalledExtensionPackage(
        parsed.manifest,
        installedAtMillis,
        sourceEnabled = mapOf(SOURCE_ID to false),
        sourceOrder = listOf(SOURCE_ID),
        expanded = false,
      ),
      parsed.scripts,
      bytes,
    )
  }

  private companion object {
    const val PACKAGE_ID = "validation.ext02recovery"
    const val SOURCE_ID = "ext02_recovery"
  }
}
