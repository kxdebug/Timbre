@file:Suppress("ktlint:standard:max-line-length")

package voice.app

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import voice.core.extension.ExtensionEngineProvider
import voice.core.extension.ExtensionManager
import voice.core.extension.ExtensionStoreFactory
import voice.core.extension.InstalledExtensionPackage
import voice.core.extension.engine.ExtensionManifest
import voice.core.extension.engine.JdrArchive
import voice.core.extension.engine.SourceContract
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.lang.reflect.InvocationTargetException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class ExtensionCrashRecoveryFixtures(
  private val mode: Mode,
  creating: Boolean,
) {
  enum class Mode(
    val value: String,
    val markerName: String,
  ) {
    HEALTHY("healthy", "healthy-committed.json"),
    INTERRUPTED("interrupted", "commit-checkpoint.json"),
  }

  private val arguments = InstrumentationRegistry.getArguments()
  private val target: Context = ApplicationProvider.getApplicationContext()
  private val json = Json { ignoreUnknownKeys = true }
  private val caseId = requiredArgument("extCrashCaseId", UUID_V4)
  private val runLabel = requiredArgument("extCrashRunLabel", LABEL)
  private val implementation = requiredArgument("extCrashImplementation", LABEL)
  private val suffix = caseId.replace("-", "")
  private val packageId = "validation.ext02crash.p$suffix"
  private val sourceId = "ext02crash_$suffix"
  private val pid = Process.myPid()
  private val processStartTicks = selfStartTicks()
  private val targetFiles: File
  private val caseDirectory: File
  private val inputsDirectory: File
  private val applicationFiles: File
  private val runDirectory: File
  private val registryFile: File
  private val liveDirectory: File
  private val backupDirectory: File
  private val stagingDirectory: File
  private val observation: JsonObject
  private val inputs: Map<String, ByteArray>
  private val origin: JsonObject
  private val manager: ExtensionManager
  private val gate: GateDataStore
  private val eventLock = Any()

  init {
    assertEquals(VALIDATION_APP_ID, target.packageName, "Never run crash fixtures against the user package")
    assertEquals("$VALIDATION_APP_ID.test", InstrumentationRegistry.getInstrumentation().context.packageName)
    targetFiles = target.filesDir.canonicalFile
    val evidence = directory(targetFiles, "audit-evidence", create = true)
    val root = directory(evidence, "extension-crash", create = true)
    caseDirectory = directory(root, caseId, create = creating, exclusive = creating)
    inputsDirectory = directory(caseDirectory, "inputs", create = creating)
    applicationFiles = directory(caseDirectory, "application-files", create = creating)
    val runs = directory(caseDirectory, "runs", create = creating)
    runDirectory = directory(runs, runLabel, create = true, exclusive = true)
    registryFile = child(child(applicationFiles, "datastore"), "extensionPackages")
    val extensions = child(applicationFiles, "extensions")
    liveDirectory = child(extensions, packageId)
    backupDirectory = child(extensions, ".$packageId.backup")
    stagingDirectory = child(extensions, ".$packageId.staging")
    observation = buildJsonObject {
      put("caseId", caseId)
      put("mode", mode.value)
      put("runLabel", runLabel)
      put("implementation", implementation)
      put("applicationId", target.packageName)
      put("packageId", packageId)
      put("sourceId", sourceId)
      put("pid", pid)
      put("uid", Process.myUid())
      put("apiLevel", Build.VERSION.SDK_INT)
      put("androidRelease", Build.VERSION.RELEASE)
      put("manufacturer", Build.MANUFACTURER)
      put("model", Build.MODEL)
      put("processStartTicks", processStartTicks)
      put("elapsedRealtimeNanos", SystemClock.elapsedRealtimeNanos())
      put("wallTimeMillis", System.currentTimeMillis())
      put("caseDirectory", caseDirectory.path)
      put("applicationFiles", applicationFiles.path)
      put("appApkSha256", sha256(File(target.applicationInfo.sourceDir)))
      put("testApkSha256", sha256(File(InstrumentationRegistry.getInstrumentation().context.applicationInfo.sourceDir)))
    }
    val _ = saveJson(
      runDirectory,
      "invocation.json",
      buildJsonObject {
        put("observation", observation)
        put("creating", creating)
        put("expectedOriginPid", arguments.getString("extCrashExpectedOriginPid").orEmpty())
        put("expectedCheckpointSha256", arguments.getString("extCrashExpectedCheckpointSha256").orEmpty())
      },
    )
    if (creating) {
      inputs = mapOf("v1" to archive(V1, "old.js"), "v2" to archive(V2, "new.js"))
      inputs.forEach { (name, bytes) -> val _ = save(inputsDirectory, "$name.jdr", bytes) }
      origin = buildJsonObject {
        put("schema", 1)
        put("observation", observation)
        put("v1JdrSha256", sha256(inputs.getValue("v1")))
        put("v2JdrSha256", sha256(inputs.getValue("v2")))
      }
      val _ = saveJson(caseDirectory, "case.json", origin)
    } else {
      origin = readJson(child(caseDirectory, "case.json"))
      requireSameCase(origin.getValue("observation").jsonObject)
      inputs = listOf("v1", "v2").associateWith { name -> readBounded(child(inputsDirectory, "$name.jdr")) }
      inputs.forEach { (name, bytes) ->
        assertEquals(origin.string("${name}JdrSha256"), sha256(bytes), "Saved JDR bytes changed across processes")
      }
    }
    assertInput("v1", V1, "old.js")
    assertInput("v2", V2, "new.js")
    if (!creating) {
      verifyReopenMarker()
      val _ = snapshot("reopen-before-manager-construction")
    }
    val application = object : Application() {
      init {
        attachBaseContext(target)
      }
      override fun getFilesDir(): File = applicationFiles
      override fun getApplicationContext(): Context = this
    }
    val factory = construct<ExtensionStoreFactory>(application)
    manager = construct<ExtensionManager>(application, factory)
    val realStore = manager.packagesStore()
    gate = GateDataStore(realStore)
    val lazyField = ExtensionManager::class.java.getDeclaredField("packagesStore\$delegate").apply { isAccessible = true }
    check(Lazy::class.java.isAssignableFrom(lazyField.type)) { "Fixture requires the existing lazy registry field" }
    lazyField.set(manager, lazyOf<DataStore<List<InstalledExtensionPackage>>>(gate))
    check(manager.packagesStore() === gate) { "ART did not install the wrapper; this is a fixture failure, not EXT02 evidence" }
    assertEquals(liveDirectory, manager.packageDir(packageId).canonicalFile)
    event("setup", "Real ExtensionStoreFactory registry; reflection constructors and verified Lazy wrapper; $observation")
  }

  suspend fun installV1(checkExecution: Boolean) {
    assertFalse(registryFile.exists(), "A new UUID case must have no previous registry")
    assertEquals(V1, manager.install(inputs.getValue("v1")).version)
    val registered = manager.installed().single()
    assertEquals(JdrArchive.parse(inputs.getValue("v1")).manifest, registered.manifest)
    assertEquals(registered.manifest, diskManifest(liveDirectory))
    assertEquals(expectedScript(V1), child(liveDirectory, "old.js").readText())
    assertTrue(registryFile.isFile)
    if (checkExecution) assertEquals(expectedTitle(V1), searchTitle(freshProviderSearch()))
    val snapshot = snapshot("v1-committed")
    val _ = saveJson(caseDirectory, "v1-committed.json", marker("v1-committed", snapshot))
    event("v1-committed", "registrySha256=${sha256(registryFile)}; live=old.js; providerPrewarmed=$checkExecution")
  }

  suspend fun commitHealthyV2() {
    assertEquals(Mode.HEALTHY, mode)
    assertEquals(V2, manager.install(inputs.getValue("v2")).version)
    assertEquals(V2, manager.installed().single().manifest.version)
    assertEquals(expectedTitle(V2), searchTitle(freshProviderSearch()))
    assertFalse(backupDirectory.exists())
    assertFalse(stagingDirectory.exists())
    assertEquals(2, gate.updates.get(), "Both installs must use the same real wrapped store")
    val snapshot = snapshot("healthy-v2-committed")
    val marker = saveJson(caseDirectory, mode.markerName, marker("healthy-v2-committed", snapshot))
    signal("HEALTHY_COMMITTED", marker)
  }

  suspend fun installV2AndWaitForExternalForceStop(): Nothing {
    assertEquals(Mode.INTERRUPTED, mode)
    gate.arm { current, next ->
      assertEquals(JdrArchive.parse(inputs.getValue("v1")).manifest, current.single().manifest)
      assertEquals(JdrArchive.parse(inputs.getValue("v2")).manifest, next.single().manifest)
      val lastCommit = readJson(child(caseDirectory, "v1-committed.json"))
      assertEquals(lastCommit.string("registrySha256"), sha256(registryFile), "Registry must still be committed v1")
      val onDisk = json.decodeFromString(ListSerializer(InstalledExtensionPackage.serializer()), registryFile.readText())
      assertEquals(current, onDisk)
      assertEquals(next.single().manifest, diskManifest(liveDirectory), "Checkpoint must follow the actual file switch")
      assertEquals(expectedScript(V2), child(liveDirectory, "new.js").readText())
      assertFalse(child(liveDirectory, "old.js").exists())
      assertEquals(2, gate.updates.get(), "Checkpoint must be the v2 update of this case's only real registry")
      val snapshot = snapshot("before-real-v2-registry-commit")
      val checkpoint = saveJson(
        caseDirectory,
        mode.markerName,
        buildJsonObject {
          marker("before-real-v2-registry-commit", snapshot).forEach { (key, value) -> put(key, value) }
          put("gate", "inside-real-DataStore-transform-before-return-to-persistence")
          put("registeredVersion", current.single().manifest.version)
          put("candidateVersion", next.single().manifest.version)
          put("candidateReturnedToRealPersistence", false)
          put("wrappedUpdateCalls", gate.updates.get())
        },
      )
      // The durable marker is authoritative; optional runner telemetry must not unwind the parked update.
      val _ = runCatching { signal("WAITING_FOR_EXTERNAL_FORCE_STOP", checkpoint) }
    }
    event("v2-install-start", "No timeout/cancellation/rollback/fixture cleanup after checkpoint; external force-stop required")
    val returned = manager.install(inputs.getValue("v2"))
    error("Fixture gate unexpectedly returned ${returned.version}; no valid force-stop checkpoint")
  }

  suspend fun assertFreshProcessRecovery() {
    val expectedVersion = if (mode == Mode.HEALTHY) V2 else V1
    val marker = readJson(child(caseDirectory, mode.markerName))
    val before = snapshot("reopen-before-installed-read")
    val registered = runCatching { manager.installed().single() }
    val execution = runCatching { freshProviderSearch() }
    val disk = runCatching { diskManifest(liveDirectory) }
    val after = snapshot("reopen-after-fresh-provider")
    val _ = saveJson(
      runDirectory,
      "reopen-result.json",
      buildJsonObject {
        put("observation", observation)
        put("origin", origin)
        put("checkpoint", marker)
        put("checkpointSha256", sha256(child(caseDirectory, mode.markerName)))
        put("beforeSnapshot", before.path)
        put("afterSnapshot", after.path)
        put("expectedCommittedVersion", expectedVersion)
        put("registeredVersion", registered.getOrNull()?.manifest?.version.orEmpty())
        put("registryError", registered.exceptionOrNull()?.stackTraceToString().orEmpty())
        put("diskVersion", disk.getOrNull()?.version.orEmpty())
        put("diskError", disk.exceptionOrNull()?.stackTraceToString().orEmpty())
        put("freshAndroidQuickJsResult", execution.getOrNull().orEmpty())
        put("freshProviderError", execution.exceptionOrNull()?.stackTraceToString().orEmpty())
      },
    )
    assertTrue(registered.isSuccess, "Fresh process cannot read the real case registry: ${registered.exceptionOrNull()}")
    val installed = registered.getOrThrow()
    assertEquals(packageId, installed.manifest.id)
    assertEquals(expectedVersion, installed.manifest.version, "Reopen must retain the last completed registry commit")
    assertEquals(marker.string("registrySha256"), sha256(registryFile), "Reopening must preserve the completed registry bytes")
    assertTrue(
      execution.isSuccess,
      "Registered $expectedVersion must execute in a fresh Android QuickJS provider: ${execution.exceptionOrNull()}",
    )
    assertEquals(expectedTitle(expectedVersion), searchTitle(execution.getOrThrow()))
    assertEquals(installed.manifest, disk.getOrThrow(), "Live manifest and real registry disagree")
    val script = installed.manifest.sources.single().script
    assertEquals(if (expectedVersion == V1) "old.js" else "new.js", script)
    assertEquals(expectedScript(expectedVersion), child(liveDirectory, script).readText())
    event("reopen-passed", "lastCommit=$expectedVersion; registry/live/script/fresh AndroidQuickJS agree; implementation=$implementation")
    val _ = saveJson(
      runDirectory,
      "reopen-passed.json",
      buildJsonObject {
        put("observation", observation)
        put("lastCommittedVersion", expectedVersion)
        put("afterSnapshotSha256", sha256(after))
      },
    )
  }

  private fun verifyReopenMarker() {
    val markerFile = child(caseDirectory, mode.markerName)
    val expectedHash = requiredArgument("extCrashExpectedCheckpointSha256", SHA256)
    val expectedPid = requiredArgument("extCrashExpectedOriginPid", Regex("[1-9][0-9]{0,8}")).toInt()
    assertEquals(expectedHash, sha256(markerFile), "Controller must bind reopen to its collected marker")
    val marker = readJson(markerFile)
    val earlier = marker.getValue("observation").jsonObject
    requireSameCase(earlier)
    assertEquals(origin.getValue("observation"), earlier, "Marker must come from this case's original process")
    assertEquals(origin.string("v1JdrSha256"), marker.string("v1JdrSha256"))
    assertEquals(origin.string("v2JdrSha256"), marker.string("v2JdrSha256"))
    val earlierLabel = earlier.string("runLabel")
    require(LABEL.matches(earlierLabel))
    val earlierRun = directory(directory(caseDirectory, "runs", create = false), earlierLabel, create = false)
    val snapshotName = if (mode == Mode.HEALTHY) "healthy-v2-committed" else "before-real-v2-registry-commit"
    val earlierSnapshot = child(directory(earlierRun, snapshotName, create = false), "snapshot.json")
    assertEquals(earlierSnapshot.path, marker.string("snapshot"))
    assertEquals(sha256(earlierSnapshot), marker.string("snapshotSha256"))
    assertEquals(expectedPid, earlier.getValue("pid").jsonPrimitive.int)
    assertTrue(pid != expectedPid, "Reopen must run in a new PID, never an in-process cold-provider approximation")
    assertTrue(processStartTicks != earlier.string("processStartTicks"), "Reopen must have a different /proc process start time")
    assertEquals(if (mode == Mode.HEALTHY) "healthy-v2-committed" else "before-real-v2-registry-commit", marker.string("kind"))
    if (mode == Mode.INTERRUPTED) {
      assertEquals("inside-real-DataStore-transform-before-return-to-persistence", marker.string("gate"))
      assertEquals("false", marker.getValue("candidateReturnedToRealPersistence").jsonPrimitive.content)
    }
    val _ = saveJson(
      caseDirectory,
      "reopen-attempt.json",
      buildJsonObject {
        put("observation", observation)
        put("expectedOriginPid", expectedPid)
        put("expectedCheckpointSha256", expectedHash)
      },
    )
  }

  private fun requireSameCase(earlier: JsonObject) {
    val keys = listOf(
      "caseId",
      "mode",
      "applicationId",
      "packageId",
      "sourceId",
      "applicationFiles",
      "appApkSha256",
      "testApkSha256",
      "implementation",
    )
    keys.forEach { key ->
      assertEquals(observation.string(key), earlier.string(key), "Case identity or frozen APK changed: $key")
    }
    assertEquals(Process.myUid(), earlier.getValue("uid").jsonPrimitive.int)
  }

  private suspend fun freshProviderSearch(): String = withTimeout(15_000) {
    val provider = construct<ExtensionEngineProvider>(manager)
    provider.useEngine(sourceId) { engine ->
      try {
        engine.invoke("search", "{}", 10_000)
      } finally {
        engine.close()
      }
    }
  }

  private fun marker(
    kind: String,
    snapshot: File,
  ): JsonObject = buildJsonObject {
    put("schema", 1)
    put("kind", kind)
    put("observation", observation)
    put("v1JdrSha256", origin.string("v1JdrSha256"))
    put("v2JdrSha256", origin.string("v2JdrSha256"))
    put("registrySha256", sha256(registryFile))
    put("snapshot", snapshot.path)
    put("snapshotSha256", sha256(snapshot))
  }

  private fun snapshot(name: String): File {
    val destination = directory(runDirectory, name, create = true, exclusive = true)
    val files = mutableListOf<JsonObject>()
    fun capture(
      label: String,
      file: File,
    ) {
      check(file.canonicalFile == file.absoluteFile && file.toPath().startsWith(applicationFiles.toPath()))
      files += buildJsonObject {
        put("label", label)
        put("path", file.path)
        put("exists", file.exists())
        put("isFile", file.isFile)
        if (file.isFile) {
          val bytes = readBounded(file)
          put("sha256", sha256(bytes))
          put("bytes", bytes.size)
          put("savedAs", save(destination, "$label.raw", bytes).name)
        }
      }
    }
    capture("registry", registryFile)
    val directories = listOf("live" to liveDirectory, "backup" to backupDirectory, "staging" to stagingDirectory)
    directories.forEach { (label, directory) ->
      listOf("manifest.json", "old.js", "new.js").forEach { capture("$label-$it", child(directory, it)) }
    }
    return saveJson(
      destination,
      "snapshot.json",
      buildJsonObject {
        put("observation", observation)
        put("elapsedRealtimeNanos", SystemClock.elapsedRealtimeNanos())
        put("files", JsonArray(files))
        put(
          "directories",
          JsonArray(
            directories.map { (label, directory) ->
              buildJsonObject {
                put("label", label)
                put("path", directory.path)
                put("exists", directory.exists())
                put("entries", JsonArray(directory.list().orEmpty().sorted().map { kotlinx.serialization.json.JsonPrimitive(it) }))
              }
            },
          ),
        )
      },
    )
  }

  private fun archive(
    version: String,
    scriptName: String,
  ): ByteArray {
    val manifest = """{"id":"$packageId","name":"EXT02 $caseId","version":"$version","sources":[{"id":"$sourceId","name":"EXT02 $caseId","script":"$scriptName"}]}"""
    val output = ByteArrayOutputStream()
    ZipOutputStream(output).use { zip ->
      listOf("manifest.json" to manifest, scriptName to expectedScript(version)).forEach { (name, contents) ->
        zip.putNextEntry(ZipEntry(name).apply { time = 0L })
        zip.write(contents.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
      }
    }
    return output.toByteArray()
  }

  private fun assertInput(
    name: String,
    version: String,
    script: String,
  ) {
    val parsed = JdrArchive.parse(inputs.getValue(name))
    assertEquals(packageId, parsed.manifest.id)
    assertEquals(version, parsed.manifest.version)
    assertEquals(sourceId, parsed.manifest.sources.single().id)
    assertEquals(script, parsed.manifest.sources.single().script)
    assertEquals(setOf(script), parsed.scripts.keys)
    assertEquals(expectedScript(version), parsed.scripts.getValue(script))
  }

  private fun expectedTitle(version: String): String = "EXT02_${caseId}_${if (version == V1) "V1" else "V2"}"

  private fun expectedScript(version: String): String =
    "registerSource({id:'$sourceId',async search(){return [{id:'$caseId',bookTitle:'${expectedTitle(version)}'}]}});"

  private fun diskManifest(directory: File): ExtensionManifest =
    json.decodeFromString(ExtensionManifest.serializer(), child(directory, "manifest.json").readText())

  private fun searchTitle(raw: String): String = SourceContract.parseSearchResults(raw).single().title

  private fun signal(
    state: String,
    marker: File,
  ) {
    event(state, "marker=${marker.path}; sha256=${sha256(marker)}; pid=$pid; startTicks=$processStartTicks")
    InstrumentationRegistry.getInstrumentation().sendStatus(
      0,
      Bundle().apply {
        putString("extCrashState", state)
        putString("extCrashCaseId", caseId)
        putInt("extCrashPid", pid)
        putString("extCrashMarker", marker.path)
        putString("extCrashMarkerSha256", sha256(marker))
      },
    )
  }

  private fun event(
    event: String,
    detail: String,
  ) {
    synchronized(eventLock) {
      val line = "t=${SystemClock.elapsedRealtimeNanos()} pid=$pid startTicks=$processStartTicks case=$caseId event=$event\n$detail\n"
      FileOutputStream(child(runDirectory, "events.txt"), true).use { output ->
        output.write(line.toByteArray(Charsets.UTF_8))
        output.fd.sync()
      }
      val _ = Log.i("ExtensionCrashRecovery", line)
    }
  }

  private fun requiredArgument(
    name: String,
    pattern: Regex,
  ): String {
    val value = arguments.getString(name).orEmpty()
    require(pattern.matches(value)) { "$name is required and must match ${pattern.pattern}; do not run the whole class as a batch" }
    return value
  }

  private fun saveJson(
    parent: File,
    name: String,
    value: JsonObject,
  ): File = save(parent, name, value.toString().toByteArray(Charsets.UTF_8))

  private fun readJson(file: File): JsonObject = json.parseToJsonElement(readBounded(file).toString(Charsets.UTF_8)).jsonObject

  private fun readBounded(file: File): ByteArray {
    require(file.isFile && file.length() <= 128 * 1024) { "Missing or unexpectedly large fixture file: $file" }
    return file.readBytes().also { require(it.size <= 128 * 1024) }
  }

  private fun save(
    parent: File,
    name: String,
    bytes: ByteArray,
  ): File {
    require(bytes.size <= 128 * 1024)
    val destination = child(parent, name)
    check(!destination.exists()) { "Never overwrite evidence: $destination" }
    val temporary = child(parent, ".$name.part")
    check(temporary.createNewFile()) { "Unexpected previous partial evidence: $temporary" }
    FileOutputStream(temporary).use { output ->
      output.write(bytes)
      output.fd.sync()
    }
    check(!destination.exists() && temporary.renameTo(destination)) { "Could not publish evidence: $destination" }
    return destination
  }

  private fun directory(
    parent: File,
    name: String,
    create: Boolean,
    exclusive: Boolean = false,
  ): File {
    val directory = child(parent, name)
    if (exclusive) check(!directory.exists()) { "Use a new case UUID/run label; path already exists: $directory" }
    if (!directory.exists() && create) check(directory.mkdir()) { "Could not create fixture directory: $directory" }
    check(directory.isDirectory && directory.canonicalFile == directory.absoluteFile)
    return directory
  }

  private fun child(
    parent: File,
    name: String,
  ): File {
    require(name.matches(Regex("[A-Za-z0-9_.-]+")) && name != "." && name != "..")
    val candidate = File(parent, name).absoluteFile
    check(candidate.canonicalFile == candidate && candidate.parentFile == parent.canonicalFile) { "Noncanonical case path: $candidate" }
    return candidate
  }

  private inline fun <reified T : Any> construct(vararg values: Any): T {
    val constructor = T::class.java.declaredConstructors.singleOrNull { candidate ->
      candidate.parameterTypes.size == values.size && candidate.parameterTypes.zip(values).all { (type, value) -> type.isInstance(value) }
    } ?: error("Fixture cannot construct ${T::class.java.name} on this APK; API mismatch is not EXT02 evidence")
    constructor.isAccessible = true
    return try {
      T::class.java.cast(constructor.newInstance(*values))
    } catch (failure: InvocationTargetException) {
      throw failure.targetException
    }
  }

  private class GateDataStore(private val actual: DataStore<List<InstalledExtensionPackage>>) : DataStore<List<InstalledExtensionPackage>> {
    private val armed = AtomicBoolean(false)
    private var checkpoint: (suspend (List<InstalledExtensionPackage>, List<InstalledExtensionPackage>) -> Unit)? = null
    val updates = AtomicInteger()
    override val data: Flow<List<InstalledExtensionPackage>> get() = actual.data

    fun arm(beforeCommit: suspend (List<InstalledExtensionPackage>, List<InstalledExtensionPackage>) -> Unit) {
      check(checkpoint == null && !armed.get())
      checkpoint = beforeCommit
      check(armed.compareAndSet(false, true))
    }

    override suspend fun updateData(
      transform: suspend (List<InstalledExtensionPackage>) -> List<InstalledExtensionPackage>,
    ): List<InstalledExtensionPackage> {
      val _ = updates.incrementAndGet()
      return actual.updateData { current ->
        val next = transform(current)
        if (armed.compareAndSet(true, false)) {
          checkNotNull(checkpoint).invoke(current, next)
          awaitCancellation()
        }
        next
      }
    }
  }

  companion object {
    const val VALIDATION_APP_ID = "app.timbre.audiobook.validation"
    private const val V1 = "1.0.0"
    private const val V2 = "2.0.0"
    private val UUID_V4 = Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
    private val LABEL = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,95}")
    private val SHA256 = Regex("[0-9a-f]{64}")

    private fun selfStartTicks(): String {
      val stat = File("/proc/self/stat").readText()
      assertEquals(Process.myPid().toString(), stat.substringBefore(' '))
      return stat.substringAfterLast(") ").trim().split(Regex("\\s+"))[19].also {
        require(it.matches(Regex("[0-9]+")))
      }
    }

    private fun sha256(file: File): String {
      val digest = MessageDigest.getInstance("SHA-256")
      file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
          val size = input.read(buffer)
          if (size < 0) break
          digest.update(buffer, 0, size)
        }
      }
      return hex(digest.digest())
    }

    private fun sha256(bytes: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(bytes))

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    private fun JsonObject.string(name: String): String = getValue(name).jsonPrimitive.content
  }
}
