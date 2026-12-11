@file:Suppress("ktlint:standard:max-line-length")

package voice.core.extension

import android.app.Application
import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Controlled post-commit disk layouts; these checks do not simulate an Android process kill. */
@RunWith(RobolectricTestRunner::class)
class ExtensionCorruptRegistryRecoveryRegressionTest {
  @get:Rule
  val files = TemporaryFolder()

  private val json = Json { ignoreUnknownKeys = true }
  private val serializer = ListSerializer(InstalledExtensionPackage.serializer())
  private val corruptBytes = " \n[{\"manifest\":{\"id\":\"".toByteArray(Charsets.UTF_8)

  @Test
  fun validRegistrySameFirstInstallLayoutKeepsLiveAndFinishesPendingCleanup() = runTest {
    val fixture = Fixture(corruptRegistry = false)
    val before = fixture.snapshot()

    val registered = fixture.factory.packages().data.first()
    val after = fixture.snapshot()
    fixture.record("valid-registry-with-recovery", RegistryRead.Registered(registered), before, after)

    assertEquals(listOf(fixture.candidate), registered)
    assertContentEquals(before.registry.toByteArray(), after.registry.toByteArray())
    assertTrue(after.liveIsDirectory)
    assertEquals(before.liveFiles, after.liveFiles)
    assertFalse(fixture.pending.exists(), "A valid committed generation should finish only transaction cleanup")
  }

  @Test
  fun corruptRegistryWithoutRecoveryKeepsRawRegistryLiveAndPendingControl() = runTest {
    val fixture = Fixture(corruptRegistry = true)
    val before = fixture.snapshot()
    // Same real serializer and DataStore, omitting only the new file-recovery migration.
    val store = fixture.factory.create(serializer, emptyList(), "extensionPackages")

    val read = observeRead(store)
    val after = fixture.snapshot()
    fixture.record("corrupt-registry-without-recovery", read, before, after)

    // This store is the legacy fallback contract: it cannot reject a read, so the only accepted
    // outcome is publishing its declared default. Rejecting here is a different contract and fails.
    val registered = assertIs<RegistryRead.Registered>(read, "The legacy store must fall back to its default value: $read")
    assertEquals(emptyList(), registered.packages, "The legacy fallback must publish its default value, not a partial parse")
    assertPreserved(fixture, before, after)
  }

  @Test
  fun corruptRegistryWithRecoveryMustPreserveRawRegistryLiveAndPending() = runTest {
    val fixture = Fixture(corruptRegistry = true)
    val before = fixture.snapshot()

    val read = observeRead(fixture.factory.packages())
    val after = fixture.snapshot()
    fixture.record("corrupt-registry-with-recovery", read, before, after)

    // The production store must refuse the corrupt registry: publishing an empty list would
    // declare the still-live package files unregistered, which is the EXT-02 regression.
    val rejected = assertIs<RegistryRead.Rejected>(read, "The production store must reject the corrupt registry: $read")
    val failure = rejected.failure
    val _ = assertIs<CorruptionException>(failure, "An unreadable registry must surface as corruption, not as a silent default: $failure")
    val rootCause = generateSequence<Throwable>(failure) { it.cause }.last()
    val _ = assertIs<SerializationException>(rootCause, "The corruption must originate in the JSON serializer: $rootCause")
    // A rejection or fallback cannot turn an unreadable registry into proof that its live files are unregistered.
    assertPreserved(fixture, before, after)
  }

  private sealed interface RegistryRead {
    class Registered(val packages: List<InstalledExtensionPackage>) : RegistryRead

    class Rejected(val failure: Throwable) : RegistryRead
  }

  private suspend fun observeRead(store: DataStore<List<InstalledExtensionPackage>>): RegistryRead {
    return try {
      RegistryRead.Registered(store.data.first())
    } catch (failure: CancellationException) {
      throw failure
    } catch (failure: IOException) {
      RegistryRead.Rejected(failure)
    } catch (failure: SerializationException) {
      RegistryRead.Rejected(failure)
    }
  }

  private fun assertPreserved(
    fixture: Fixture,
    before: Snapshot,
    after: Snapshot,
  ) {
    val registryUnchanged = before.registry == after.registry
    val liveUnchanged = after.liveIsDirectory && before.liveFiles == after.liveFiles
    val pendingUnchanged = before.pending != null && before.pending == after.pending
    assertContentEquals(corruptBytes, after.registry.toByteArray(), "The unreadable registry must keep its exact bytes")
    assertContentEquals(before.registry.toByteArray(), after.registry.toByteArray(), "Unreadable registry bytes must be preserved")
    assertEquals(
      listOf(JdrArchive.MANIFEST_ENTRY, "source.js"),
      after.liveFiles.keys.sorted(),
      "The still-registered live package must keep its committed files",
    )
    assertEquals(
      fixture.expectedScript,
      after.liveFiles.getValue("source.js").toByteArray().decodeToString(),
      "The live script must stay readable so the registered package keeps running",
    )
    fixture.assertPendingTransaction(
      checkNotNull(after.pending) { "The pending journal must survive an unreadable registry" },
    )
    assertTrue(
      registryUnchanged && liveUnchanged && pendingUnchanged,
      "Unreadable registry must preserve evidence and live files: registryUnchanged=$registryUnchanged; " +
        "liveUnchanged=$liveUnchanged; pendingUnchanged=$pendingUnchanged; " +
        "beforeLive=${before.liveFiles.keys}; afterLive=${after.liveFiles.keys}",
    )
  }

  private inner class Fixture(corruptRegistry: Boolean) {
    private val root = files.newFolder()
    private val extensionRoot = root.resolve("extensions").apply { check(mkdir()) }
    private val live = extensionRoot.resolve(PACKAGE_ID)
    private val staging = extensionRoot.resolve(".$PACKAGE_ID.staging")
    private val backup = extensionRoot.resolve(".$PACKAGE_ID.backup")
    val pending: File = extensionRoot.resolve(".$PACKAGE_ID.pending")
    private val registry = root.resolve("datastore/extensionPackages")
    val candidate: InstalledExtensionPackage
    val expectedScript: String
    val factory: ExtensionStoreFactory

    init {
      val archive = JdrArchive.parse(archive())
      candidate = InstalledExtensionPackage(archive.manifest, installedAtMillis = 101L)
      expectedScript = archive.scriptFor(archive.manifest.sources.single())
      assertFalse(live.exists(), "This layout must represent the first install, not an update")
      check(staging.mkdir())
      staging.resolve(JdrArchive.MANIFEST_ENTRY).writeText(json.encodeToString(ExtensionManifest.serializer(), candidate.manifest))
      archive.scripts.forEach { (name, contents) ->
        val script = staging.resolve(name)
        check(script.parentFile!!.isDirectory || script.parentFile!!.mkdirs())
        script.writeText(contents)
      }
      ExtensionInstallRecovery(extensionRoot, json).prepare(candidate, hadDirectory = false)
      assertTrue(staging.renameTo(live), "prerequisite: candidate files must have completed their live rename")
      check(registry.parentFile!!.mkdir())
      registry.writeText(" \n" + json.encodeToString(serializer, listOf(candidate)) + "\n")
      if (corruptRegistry) {
        registry.writeBytes(corruptBytes)
        val _ = assertFailsWith<SerializationException> {
          json.decodeFromString(serializer, registry.readText())
        }
        assertContentEquals(corruptBytes, registry.readBytes())
      } else {
        assertEquals(listOf(candidate), json.decodeFromString(serializer, registry.readText()))
      }
      // Model completed first-install registry persistence with journal cleanup not yet performed.
      val transaction = json.parseToJsonElement(pending.readText()).jsonObject
      assertFalse(transaction.getValue("hadDirectory").jsonPrimitive.boolean)
      assertEquals(candidate, json.decodeFromJsonElement(InstalledExtensionPackage.serializer(), transaction.getValue("candidate")))
      assertFalse(backup.exists())
      assertFalse(staging.exists())
      assertTrue(live.resolve("source.js").isFile)
      assertEquals(archive.scriptFor(archive.manifest.sources.single()), live.resolve("source.js").readText())
      val application = object : Application() {
        override fun getFilesDir(): File = root
        override fun getApplicationContext(): Context = this
      }
      factory = ExtensionStoreFactory(application)
    }

    fun snapshot(): Snapshot = Snapshot(
      registry = registry.readBytes().toList(),
      liveIsDirectory = live.isDirectory,
      liveFiles = if (live.isDirectory) {
        live.walkTopDown().filter { it.isFile }.associate { file ->
          file.relativeTo(live).invariantSeparatorsPath to file.readBytes().toList()
        }
      } else {
        emptyMap()
      },
      pending = pending.takeIf { it.isFile }?.readBytes()?.toList(),
    )

    fun record(
      label: String,
      read: RegistryRead,
      before: Snapshot,
      after: Snapshot,
    ) {
      val registered = (read as? RegistryRead.Registered)?.packages
      println(
        "EXT02 corrupt-registry diagnostic: case=$label; readSucceeded=${read is RegistryRead.Registered}; " +
          "registered=${registered?.map { it.manifest.version }}; error=${(read as? RegistryRead.Rejected)?.failure}; " +
          "registryUnchanged=${before.registry == after.registry}; beforeRegistry=${before.registry}; afterRegistry=${after.registry}; " +
          "liveUnchanged=${before.liveIsDirectory == after.liveIsDirectory && before.liveFiles == after.liveFiles}; " +
          "beforeLive=${before.liveFiles.keys}; afterLive=${after.liveFiles.keys}; " +
          "pendingUnchanged=${before.pending == after.pending}; beforePendingExists=${before.pending != null}; afterPendingExists=${after.pending != null}",
      )
    }

    fun assertPendingTransaction(bytes: List<Byte>) {
      val transaction = json.parseToJsonElement(bytes.toByteArray().decodeToString()).jsonObject
      assertFalse(transaction.getValue("hadDirectory").jsonPrimitive.boolean, "The journal must keep describing a first install")
      assertEquals(
        candidate,
        json.decodeFromJsonElement(InstalledExtensionPackage.serializer(), transaction.getValue("candidate")),
        "The pending journal must keep naming the same committed candidate",
      )
    }
  }

  private data class Snapshot(
    val registry: List<Byte>,
    val liveIsDirectory: Boolean,
    val liveFiles: Map<String, List<Byte>>,
    val pending: List<Byte>?,
  )

  private fun archive(): ByteArray {
    val manifest = """{"id":"$PACKAGE_ID","name":"EXT02 corrupt-registry control","version":"1.0.0","sources":[{"id":"$SOURCE_ID","name":"EXT02","script":"source.js"}]}"""
    val script = "registerSource({id:'$SOURCE_ID',async search(){return [{id:'control',bookTitle:'EXT02_COMMITTED'}]}});"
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
    const val PACKAGE_ID = "validation.ext02corrupt"
    const val SOURCE_ID = "ext02_corrupt"
  }
}
