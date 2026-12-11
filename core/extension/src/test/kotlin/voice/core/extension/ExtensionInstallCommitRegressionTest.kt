package voice.core.extension

import android.app.Application
import android.content.Context
import androidx.datastore.core.DataStore
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class ExtensionInstallCommitRegressionTest {
  @get:Rule
  val files = TemporaryFolder()

  @Test
  fun EXT02_failedRegistryCommitPreservesTheRegisteredScript() = runTest {
    val root = files.newFolder("extension-commit")
    val application = object : Application() {
      override fun getFilesDir(): File = root
      override fun getApplicationContext(): Context = this
    }
    val registry = FailingRegistry()
    val factory = mockk<ExtensionStoreFactory>()
    every { factory.json } returns Json { ignoreUnknownKeys = true }
    every { factory.packages() } returns registry
    val manager = ExtensionManager(application, factory)
    assertEquals("1.0.0", manager.install(archive("1.0.0", "old.js", "EXT02_V1")).version)
    assertEquals("1.0.0", manager.installed().single().manifest.version)
    val before = manager.packageDir("validation.ext02").resolve("old.js").readText()

    registry.failNextCommit = true
    val failure = assertFailsWith<IOException> {
      manager.install(archive("2.0.0", "new.js", "EXT02_V2"))
    }
    assertEquals("synthetic registry persistence failure", failure.message)
    val registered = manager.installed().single()
    val script = manager.packageDir(registered.manifest.id).resolve(registered.manifest.sources.single().script)
    println(
      "EXT02 JVM storage-fault model: registry=${registered.manifest.version}; files=${script.parentFile?.list()?.toList()}; failure=$failure",
    )
    assertEquals("1.0.0", registered.manifest.version)
    assertTrue(script.isFile, "A failed registry commit left its registered script missing: $script")
    assertEquals(before, script.readText())
  }

  @Test
  fun successfulVersionAndScriptPathChangeRemainConsistent() = runTest {
    val root = files.newFolder("extension-control")
    val application = object : Application() {
      override fun getFilesDir(): File = root
      override fun getApplicationContext(): Context = this
    }
    val registry = FailingRegistry()
    val factory = mockk<ExtensionStoreFactory>()
    every { factory.json } returns Json { ignoreUnknownKeys = true }
    every { factory.packages() } returns registry
    val manager = ExtensionManager(application, factory)
    assertEquals("1.0.0", manager.install(archive("1.0.0", "old.js", "EXT02_V1")).version)
    assertEquals("2.0.0", manager.install(archive("2.0.0", "new.js", "EXT02_V2")).version)
    val installed = manager.installed().single()
    assertEquals("2.0.0", installed.manifest.version)
    assertEquals("new.js", installed.manifest.sources.single().script)
    assertTrue(manager.packageDir(installed.manifest.id).resolve("new.js").readText().contains("EXT02_V2"))
  }

  private class FailingRegistry : DataStore<List<InstalledExtensionPackage>> {
    private val values = MutableStateFlow<List<InstalledExtensionPackage>>(emptyList())
    var failNextCommit = false
    override val data: Flow<List<InstalledExtensionPackage>> = values

    override suspend fun updateData(
      transform: suspend (List<InstalledExtensionPackage>) -> List<InstalledExtensionPackage>,
    ): List<InstalledExtensionPackage> {
      val next = transform(values.value)
      if (failNextCommit) {
        failNextCommit = false
        throw IOException("synthetic registry persistence failure")
      }
      values.value = next
      return next
    }
  }

  private fun archive(
    version: String,
    script: String,
    title: String,
  ): ByteArray {
    val entries = mapOf(
      "manifest.json" to
        """{"id":"validation.ext02","name":"EXT02","version":"$version","sources":[{"id":"extval_update","name":"EXT02","script":"$script"}]}""",
      script to "registerSource({id:'extval_update',async search(){return [{id:'control',bookTitle:'$title'}]}});",
    )
    val output = ByteArrayOutputStream()
    ZipOutputStream(output).use { zip ->
      entries.forEach { (name, value) ->
        zip.putNextEntry(ZipEntry(name))
        zip.write(value.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
      }
    }
    return output.toByteArray()
  }
}
