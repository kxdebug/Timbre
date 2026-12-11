package voice.core.extension

import androidx.datastore.core.DataMigration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import voice.core.extension.engine.ExtensionManifest
import voice.core.extension.engine.JdrArchive
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** Reconciles interrupted file switches with the registry's last completed commit. */
internal class ExtensionInstallRecovery(
  private val root: File,
  private val json: Json,
) : DataMigration<List<InstalledExtensionPackage>> {
  override suspend fun shouldMigrate(currentData: List<InstalledExtensionPackage>): Boolean = true

  override suspend fun migrate(currentData: List<InstalledExtensionPackage>): List<InstalledExtensionPackage> =
    withContext(Dispatchers.IO) {
      recover(currentData)
      currentData
    }

  override suspend fun cleanUp() = Unit

  fun prepare(
    candidate: InstalledExtensionPackage,
    hadDirectory: Boolean,
  ) {
    val pending = artifact(candidate.manifest.id, "pending")
    val temporary = artifact(candidate.manifest.id, "pending.tmp")
    if (pending.exists() || temporary.exists()) throw IOException("扩展安装恢复尚未完成")
    FileOutputStream(temporary).use { output ->
      val transaction = PendingInstall(candidate, hadDirectory)
      output.write(json.encodeToString(PendingInstall.serializer(), transaction).toByteArray(Charsets.UTF_8))
      output.fd.sync()
    }
    move(temporary, pending)
  }

  fun recover(packages: List<InstalledExtensionPackage>) {
    if (!root.exists()) return
    val entries = root.listFiles() ?: throw IOException("无法读取扩展安装目录")
    val ids = entries.mapNotNull { artifactName.matchEntire(it.name)?.groupValues?.get(1) }.toSet()
    ids.forEach { id ->
      val registered = packages.filter { it.manifest.id == id }
      if (registered.size > 1) throw IOException("扩展 $id 存在重复注册，已保留文件")
      recover(id, registered.singleOrNull())
    }
  }

  private fun recover(
    id: String,
    registered: InstalledExtensionPackage?,
  ) {
    val live = child(id)
    val backup = artifact(id, "backup")
    val staging = artifact(id, "staging")
    val pending = artifact(id, "pending")
    val temporary = artifact(id, "pending.tmp")
    if (pending.exists()) {
      val transaction = try {
        json.decodeFromString(PendingInstall.serializer(), read(pending))
          .also { if (it.candidate.manifest.id != id) throw IOException("扩展安装事务标识不匹配") }
      } catch (failure: Exception) {
        throw IOException("无法读取扩展安装事务 $id，已保留文件", failure)
      }
      val candidate = transaction.candidate
      val committed = registered != null &&
        candidate.installedAtMillis == registered.installedAtMillis && candidate.manifest == registered.manifest
      when {
        committed -> {
          requireMatches(live, checkNotNull(registered))
          remove(backup)
        }
        registered != null -> {
          if (backup.exists()) {
            requireMatches(backup, registered)
            remove(live)
            move(backup, live)
          } else {
            // Also covers interruption after rollback's rename but before journal removal.
            requireMatches(live, registered)
          }
        }
        else -> {
          if (backup.exists()) {
            remove(live)
            move(backup, live)
          } else if (!transaction.hadDirectory) {
            remove(live)
          }
        }
      }
      remove(staging)
      remove(temporary)
      // Leave the journal until all file work succeeds, so recovery itself is repeatable.
      remove(pending)
      return
    }

    if (backup.exists()) {
      if (registered == null) {
        if (!live.exists()) move(backup, live)
      } else {
        val liveMatches = matches(live, registered)
        val backupMatches = matches(backup, registered)
        when {
          backupMatches && !liveMatches -> {
            remove(live)
            move(backup, live)
          }
          liveMatches && !backupMatches -> remove(backup)
          else -> throw IOException("无法判定扩展 $id 的已提交文件，已保留两个副本")
        }
      }
    }
    remove(staging)
    remove(temporary)
  }

  private fun requireMatches(
    directory: File,
    registered: InstalledExtensionPackage,
  ) {
    if (!matches(directory, registered)) throw IOException("扩展 ${registered.manifest.id} 的已提交文件不可用，已保留恢复副本")
  }

  private fun matches(
    directory: File,
    registered: InstalledExtensionPackage,
  ): Boolean {
    if (!directory.isDirectory) return false
    return try {
      val manifest = json.decodeFromString(ExtensionManifest.serializer(), read(File(directory, JdrArchive.MANIFEST_ENTRY)))
      manifest == registered.manifest && manifest.sources
        .flatMap { source -> listOf(source.script) + source.recommenders.map { it.script } }
        .all { name ->
          val script = File(directory, name)
          script.canonicalFile.toPath().startsWith(directory.canonicalFile.toPath()) && script.isFile && script.length() > 0
        }
    } catch (_: Exception) {
      false
    }
  }

  private fun read(file: File): String {
    if (!file.isFile || file.length() > JdrArchive.MAX_UNCOMPRESSED_BYTES) throw IOException("无效的扩展安装文件 $file")
    return file.readText(Charsets.UTF_8)
  }

  private fun artifact(
    id: String,
    suffix: String,
  ): File = child(".$id.$suffix")

  private fun child(name: String): File = File(root, name).also(::checkPath)

  private fun checkPath(file: File) {
    if (file.canonicalFile.parentFile != root.canonicalFile) throw IOException("扩展安装文件超出目录")
  }

  private fun remove(file: File) {
    checkPath(file)
    if (file.exists() && !file.deleteRecursively()) throw IOException("无法清理扩展安装文件 $file")
  }

  private fun move(
    source: File,
    target: File,
  ) {
    checkPath(source)
    checkPath(target)
    if (target.exists() || !source.renameTo(target)) throw IOException("无法恢复扩展安装文件 $source")
  }

  @Serializable
  private data class PendingInstall(
    val candidate: InstalledExtensionPackage,
    val hadDirectory: Boolean,
  )

  private companion object {
    val artifactName = Regex("^\\.([a-z0-9][a-z0-9._-]{1,63})\\.(backup|staging|pending|pending\\.tmp)$")
  }
}
