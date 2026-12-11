@file:Suppress("ktlint:standard:max-line-length")

package voice.core.extension

import android.app.Application
import android.content.Context
import androidx.datastore.core.CorruptionException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class ExtensionRegistryReadSafetyTest {
  @get:Rule
  val files = TemporaryFolder()

  private val json = Json { ignoreUnknownKeys = true }
  private val packagesSerializer = ListSerializer(InstalledExtensionPackage.serializer())

  @Test
  fun validEmptyRegistryStillAllowsFirstInstall() = runTest {
    val fixture = Fixture(existingEmptyRegistry = true)
    val initialRegistry = fixture.registry.readBytes()

    assertTrue(fixture.manager.installed().isEmpty())
    assertContentEquals(initialRegistry, fixture.registry.readBytes())
    val installed = fixture.manager.install(fixture.archiveBytes)

    assertEquals(fixture.candidate.manifest, installed)
    fixture.assertInstalled()
  }

  @Test
  fun missingRegistryStillAllowsFirstInstall() = runTest {
    val fixture = Fixture(existingEmptyRegistry = false)
    assertFalse(fixture.registry.exists())

    assertTrue(fixture.manager.installed().isEmpty())
    val installed = fixture.manager.install(fixture.archiveBytes)

    assertEquals(fixture.candidate.manifest, installed)
    fixture.assertInstalled()
  }

  @Test
  fun validEmptyRegistryStillRollsBackUncommittedFirstInstallThenAllowsRetry() = runTest {
    val fixture = Fixture(existingEmptyRegistry = true)
    val initialRegistry = fixture.registry.readBytes()
    fixture.stageUncommittedFirstInstall()

    assertTrue(fixture.manager.installed().isEmpty())
    fixture.assertRolledBack()
    assertContentEquals(initialRegistry, fixture.registry.readBytes())
    val installed = fixture.manager.install(fixture.archiveBytes)

    assertEquals(fixture.candidate.manifest, installed)
    fixture.assertInstalled()
  }

  @Test
  fun missingRegistryStillRollsBackUncommittedFirstInstallThenAllowsRetry() = runTest {
    val fixture = Fixture(existingEmptyRegistry = false)
    fixture.stageUncommittedFirstInstall()
    assertFalse(fixture.registry.exists())

    assertTrue(fixture.manager.installed().isEmpty())
    fixture.assertRolledBack()
    val installed = fixture.manager.install(fixture.archiveBytes)

    assertEquals(fixture.candidate.manifest, installed)
    fixture.assertInstalled()
  }

  @Test
  fun genericStoreRetainsItsExistingDefaultValueOnMalformedInput() = runTest {
    val fixture = Fixture(existingEmptyRegistry = true)
    val genericFile = fixture.registry.parentFile!!.resolve("otherExtensionState")
    val malformed = "{not a JSON string".toByteArray(Charsets.UTF_8)
    genericFile.writeBytes(malformed)
    val store = fixture.factory.create(String.serializer(), "legacy-default", genericFile.name)

    assertEquals("legacy-default", store.data.first())
    assertContentEquals(malformed, genericFile.readBytes())
  }

  @Test
  fun malformedPackagesRegistryRejectsUpdateBeforeMigrationOrTransformCanChangeFiles() = runTest {
    val fixture = Fixture(existingEmptyRegistry = true)
    fixture.stageUncommittedFirstInstall()
    val malformed = "[{\"manifest\":".toByteArray(Charsets.UTF_8)
    fixture.registry.writeBytes(malformed)
    val before = fixture.snapshot()
    val transformEntered = AtomicBoolean(false)

    val failure = assertFailsWith<CorruptionException> {
      fixture.manager.packagesStore().updateData { current ->
        transformEntered.set(true)
        current
      }
    }

    val rootCause = generateSequence<Throwable>(failure) { it.cause }.last()
    assertTrue(rootCause is SerializationException)
    assertFalse(transformEntered.get(), "An unreadable registry must fail before any update transform runs")
    assertContentEquals(malformed, fixture.registry.readBytes())
    assertEquals(before, fixture.snapshot(), "Rejecting corrupt registry must retain its live files and pending journal")
    assertTrue(fixture.live.resolve("source.js").isFile)
    assertTrue(fixture.pending.isFile)
  }

  private inner class Fixture(existingEmptyRegistry: Boolean) {
    private val root = files.newFolder()
    private val extensionRoot = root.resolve("extensions").apply { check(mkdir()) }
    val live: File = extensionRoot.resolve(PACKAGE_ID)
    private val staging = extensionRoot.resolve(".$PACKAGE_ID.staging")
    private val backup = extensionRoot.resolve(".$PACKAGE_ID.backup")
    val pending: File = extensionRoot.resolve(".$PACKAGE_ID.pending")
    val registry: File = root.resolve("datastore/extensionPackages")
    val archiveBytes: ByteArray = archive()
    private val parsedArchive = JdrArchive.parse(archiveBytes)
    val candidate = InstalledExtensionPackage(parsedArchive.manifest, installedAtMillis = 101L)
    private val application = object : Application() {
      override fun getFilesDir(): File = root
      override fun getApplicationContext(): Context = this
    }
    val factory = ExtensionStoreFactory(application)
    val manager: ExtensionManager by lazy { ExtensionManager(application, factory) }

    init {
      if (existingEmptyRegistry) {
        check(registry.parentFile!!.mkdir())
        registry.writeText(" \n[]\n")
        assertTrue(json.decodeFromString(packagesSerializer, registry.readText()).isEmpty())
      }
    }

    fun stageUncommittedFirstInstall() {
      assertFalse(live.exists())
      assertFalse(backup.exists())
      check(staging.mkdir())
      staging.resolve(JdrArchive.MANIFEST_ENTRY).writeText(json.encodeToString(ExtensionManifest.serializer(), candidate.manifest))
      parsedArchive.scripts.forEach { (name, contents) -> staging.resolve(name).writeText(contents) }
      ExtensionInstallRecovery(extensionRoot, json).prepare(candidate, hadDirectory = false)
      assertTrue(staging.renameTo(live))
      assertTrue(pending.isFile)
      assertTrue(live.resolve("source.js").isFile)
    }

    fun assertRolledBack() {
      assertFalse(live.exists())
      assertFalse(pending.exists())
      assertFalse(staging.exists())
      assertFalse(backup.exists())
    }

    suspend fun assertInstalled() {
      val registered = manager.installed().single()
      assertEquals(candidate.manifest, registered.manifest)
      assertEquals(listOf(registered), json.decodeFromString(packagesSerializer, registry.readText()))
      assertEquals(
        candidate.manifest,
        json.decodeFromString(ExtensionManifest.serializer(), live.resolve(JdrArchive.MANIFEST_ENTRY).readText()),
      )
      assertEquals(parsedArchive.scripts.getValue("source.js"), live.resolve("source.js").readText())
      assertFalse(pending.exists())
      assertFalse(staging.exists())
      assertFalse(backup.exists())
    }

    fun snapshot(): Map<String, List<Byte>> = root.walkTopDown().filter { it.isFile }
      .associate { file -> file.relativeTo(root).invariantSeparatorsPath to file.readBytes().toList() }
  }

  private fun archive(): ByteArray {
    val manifest = """{"id":"$PACKAGE_ID","name":"Registry read safety","version":"1.0.0","sources":[{"id":"$SOURCE_ID","name":"Read safety","script":"source.js"}]}"""
    val script = "registerSource({id:'$SOURCE_ID',async search(){return [{id:'control',bookTitle:'REGISTRY_READ_SAFETY'}]}});"
    val output = ByteArrayOutputStream()
    ZipOutputStream(output).use { zip ->
      listOf(JdrArchive.MANIFEST_ENTRY to manifest, "source.js" to script).forEach { (name, contents) ->
        zip.putNextEntry(ZipEntry(name))
        zip.write(contents.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
      }
    }
    return output.toByteArray()
  }

  private companion object {
    const val PACKAGE_ID = "validation.registryreadsafety"
    const val SOURCE_ID = "registry_read_safety"
  }
}
