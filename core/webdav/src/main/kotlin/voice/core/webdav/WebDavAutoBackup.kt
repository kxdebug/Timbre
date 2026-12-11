package voice.core.webdav

import androidx.datastore.core.DataStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import voice.core.data.backup.BackupBookSelection
import voice.core.logging.api.Logger

/** Device-local preferences; restoring a backup never silently enables uploads. */
@Serializable
public data class WebDavAutoBackupSettings(
  val enabled: Boolean = false,
  val configured: Boolean = false,
  val label: String? = null,
  /** Include future shelf additions, rather than a fixed list. */
  val allBooks: Boolean = true,
  val bookIds: Set<String> = emptySet(),
  /** Retained for persisted-config compatibility; automatic backups never include settings. */
  val includeSettings: Boolean = false,
  /** Retained for persisted-config compatibility; scheduling allows all connected networks. */
  val wifiOnly: Boolean = false,
) {
  public val scope: WebDavBackupScope
    get() = WebDavBackupScope(
      books = when {
        allBooks -> BackupBookSelection.All
        bookIds.isEmpty() -> null
        else -> BackupBookSelection.Only(bookIds)
      },
      settings = false,
    )
}

@Serializable
public enum class WebDavAutoBackupOutcome {
  Uploaded,
  Unchanged,

  /** A manual, foreign-device, or unreadable file was preserved. */
  Protected,
  BooksLoading,
  EmptyShelf,
  NothingSelected,
  NoServer,
  NoFolder,
  Failed,
  ;

  public val retryable: Boolean
    get() = this == Failed || this == BooksLoading
}

@Serializable
public data class WebDavAutoBackupState(
  val lastRunAt: Long = 0L,
  val lastOutcome: WebDavAutoBackupOutcome? = null,
  val lastUploadAt: Long = 0L,
  val lastBookCount: Int = 0,
  val lastSettingsCount: Int = 0,
  val lastError: String? = null,
  val lastFingerprint: String? = null,
)

/** Builds and uploads snapshots. Scheduling and network constraints belong to :core:autobackup. */
@SingleIn(AppScope::class)
@Inject
public class WebDavAutoBackupRunner(
  private val backupService: WebDavBackupService,
  @WebDavAutoBackupSettingsStore private val settingsStore: DataStore<WebDavAutoBackupSettings>,
  @WebDavAutoBackupStateStore private val stateStore: DataStore<WebDavAutoBackupState>,
  @WebDavBackupTargetStore private val targetStore: DataStore<WebDavBackupTarget>,
) {
  private val mutex = Mutex()

  public fun settings(): Flow<WebDavAutoBackupSettings> = settingsStore.data

  public suspend fun currentSettings(): WebDavAutoBackupSettings = settingsStore.data.first()

  public suspend fun updateSettings(transform: (WebDavAutoBackupSettings) -> WebDavAutoBackupSettings) {
    settingsStore.updateData { current ->
      val changed = transform(current)
      require(!changed.enabled || !changed.scope.isEmpty) { "Select books first." }
      changed.copy(label = WebDavBackup.normalizedLabel(changed.label))
    }
  }

  public fun state(): Flow<WebDavAutoBackupState> = stateStore.data

  /** [force] is an explicit, confirmed upload, including replacing an existing file. */
  public suspend fun run(force: Boolean = false): WebDavAutoBackupOutcome = mutex.withLock {
    try {
      runLocked(force)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Logger.w(e, "Automatic backup failed")
      record(WebDavAutoBackupOutcome.Failed, e.message ?: "Backup failed")
    }
  }

  /**
   * Explicitly takes over one backup file after the caller has confirmed it.
   * The selected file and location stay bound through preparation and MOVE.
   */
  public suspend fun takeOver(
    fileName: String,
    expectedLocation: WebDavBackupLocation,
  ): WebDavAutoBackupOutcome = mutex.withLock {
    try {
      takeOverLocked(fileName, expectedLocation)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Logger.w(e, "Automatic backup takeover failed")
      record(WebDavAutoBackupOutcome.Failed, e.message ?: "Backup takeover failed")
    }
  }

  private suspend fun takeOverLocked(
    fileName: String,
    expectedLocation: WebDavBackupLocation,
  ): WebDavAutoBackupOutcome {
    if (!isSafeTakeoverFileName(fileName)) {
      return record(WebDavAutoBackupOutcome.Failed, "This backup file name cannot be taken over safely.")
    }
    val label = WebDavBackup.labelOf(fileName)
    val settings = settingsStore.data.first()
    if (settings.scope.isEmpty) return record(WebDavAutoBackupOutcome.NothingSelected)
    when (backupService.targetStatus()) {
      WebDavBackupTargetStatus.Ready -> Unit
      WebDavBackupTargetStatus.NoServer -> return record(WebDavAutoBackupOutcome.NoServer)
      WebDavBackupTargetStatus.NoFolder -> return record(WebDavAutoBackupOutcome.NoFolder)
    }
    val target = targetStore.data.first()
    if (!target.matches(expectedLocation) || backupService.currentLocation() != expectedLocation) {
      return record(WebDavAutoBackupOutcome.Failed, "The backup destination changed. Choose the file again.")
    }
    val draft = when (val prepared = backupService.prepare(settings.scope, automatic = true)) {
      is WebDavBackupDraftResult.Ready -> prepared.draft
      WebDavBackupDraftResult.EmptyShelf -> return record(WebDavAutoBackupOutcome.EmptyShelf)
      is WebDavBackupDraftResult.BooksLoading -> return record(WebDavAutoBackupOutcome.BooksLoading)
      is WebDavBackupDraftResult.Failure -> return record(WebDavAutoBackupOutcome.Failed, prepared.reason)
    }
    if (settingsStore.data.first() != settings || !targetStore.data.first().matches(expectedLocation) ||
      backupService.currentLocation() != expectedLocation
    ) {
      return record(WebDavAutoBackupOutcome.NothingSelected)
    }

    var commitAllowed = true
    val result = backupService.upload(
      draft = draft,
      label = label,
      protectForeign = false,
      expectedLocation = expectedLocation,
      expectedFileName = fileName,
      beforeCommit = {
        commitAllowed = settingsStore.data.first() == settings &&
          targetStore.data.first().matches(expectedLocation) &&
          backupService.currentLocation() == expectedLocation
        commitAllowed
      },
    )
    if (!commitAllowed) return record(WebDavAutoBackupOutcome.NothingSelected)
    return when (result) {
      is WebDavBackupResult.Success -> saveTakeoverSettings(settings, target, expectedLocation, label, draft, result)
      is WebDavBackupResult.Protected -> record(WebDavAutoBackupOutcome.Protected)
      WebDavBackupResult.NoServer -> record(WebDavAutoBackupOutcome.NoServer)
      WebDavBackupResult.NoFolder -> record(WebDavAutoBackupOutcome.NoFolder)
      WebDavBackupResult.EmptyShelf -> record(WebDavAutoBackupOutcome.EmptyShelf)
      is WebDavBackupResult.BooksLoading -> record(WebDavAutoBackupOutcome.BooksLoading)
      is WebDavBackupResult.Failure -> record(WebDavAutoBackupOutcome.Failed, result.reason)
    }
  }

  private suspend fun saveTakeoverSettings(
    original: WebDavAutoBackupSettings,
    target: WebDavBackupTarget,
    expectedLocation: WebDavBackupLocation,
    label: String?,
    draft: WebDavBackupDraft,
    result: WebDavBackupResult.Success,
  ): WebDavAutoBackupOutcome {
    if (!targetStore.data.first().matches(expectedLocation) || backupService.currentLocation() != expectedLocation) {
      return record(WebDavAutoBackupOutcome.Failed, "The backup was uploaded, but its destination changed before settings were saved.")
    }
    val configured = original.copy(enabled = true, configured = true, label = label)
    val stored = settingsStore.updateData { current ->
      if (current == original) configured else current
    }
    if (stored != configured) {
      return record(
        WebDavAutoBackupOutcome.Failed,
        "The backup was uploaded, but automatic backup settings changed before they could be saved.",
      )
    }
    if (!targetStore.data.first().matches(expectedLocation) || backupService.currentLocation() != expectedLocation) {
      settingsStore.updateData { current -> if (current == configured) original else current }
      return record(WebDavAutoBackupOutcome.Failed, "The backup was uploaded, but its destination changed before settings were saved.")
    }
    val now = System.currentTimeMillis()
    val fingerprint = "${target.serverId}|${target.folderUrl}|${WebDavBackup.fileName(label)}|${draft.fingerprint}"
    try {
      stateStore.updateData { current ->
        current.copy(
          lastRunAt = now,
          lastOutcome = WebDavAutoBackupOutcome.Uploaded,
          lastUploadAt = now,
          lastBookCount = result.bookCount,
          lastSettingsCount = result.settingsCount,
          lastError = null,
          lastFingerprint = fingerprint,
        )
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Logger.w(e, "Could not record automatic takeover state")
    }
    return WebDavAutoBackupOutcome.Uploaded
  }

  private fun isSafeTakeoverFileName(fileName: String): Boolean {
    if (!isSafeBackupPathSegment(fileName)) return false
    if (fileName == WebDavBackup.FILE_NAME) return true
    val label = WebDavBackup.labelOf(fileName) ?: return false
    return WebDavBackup.fileName(label) == fileName
  }

  private fun WebDavBackupTarget.matches(location: WebDavBackupLocation): Boolean {
    return serverId == location.serverId && folderUrl?.trimEnd('/') == location.folderUrl
  }

  private suspend fun runLocked(force: Boolean): WebDavAutoBackupOutcome {
    val settings = settingsStore.data.first()
    if (!settings.enabled && !force) return WebDavAutoBackupOutcome.NothingSelected
    if (settings.scope.isEmpty) return record(WebDavAutoBackupOutcome.NothingSelected)
    when (backupService.targetStatus()) {
      WebDavBackupTargetStatus.Ready -> Unit
      WebDavBackupTargetStatus.NoServer -> return record(WebDavAutoBackupOutcome.NoServer)
      WebDavBackupTargetStatus.NoFolder -> return record(WebDavAutoBackupOutcome.NoFolder)
    }
    val target = targetStore.data.first()
    val expectedLocation = backupService.currentLocation()
      ?: return record(WebDavAutoBackupOutcome.NothingSelected)
    if (!target.matches(expectedLocation)) return record(WebDavAutoBackupOutcome.NothingSelected)
    val draft = when (val prepared = backupService.prepare(settings.scope, automatic = true)) {
      is WebDavBackupDraftResult.Ready -> prepared.draft
      WebDavBackupDraftResult.EmptyShelf -> return record(WebDavAutoBackupOutcome.EmptyShelf)
      is WebDavBackupDraftResult.BooksLoading -> return record(WebDavAutoBackupOutcome.BooksLoading)
      is WebDavBackupDraftResult.Failure -> return record(WebDavAutoBackupOutcome.Failed, prepared.reason)
    }
    // A settings edit while the snapshot was being built must not upload stale choices.
    if (settingsStore.data.first() != settings || !targetStore.data.first().matches(expectedLocation) ||
      backupService.currentLocation() != expectedLocation
    ) {
      return WebDavAutoBackupOutcome.NothingSelected
    }

    val fileName = WebDavBackup.fileName(settings.label)
    val fingerprint = "${target.serverId}|${target.folderUrl}|$fileName|${draft.fingerprint}"
    val state = stateStore.data.first()
    // Refresh daily even without changes, so a removed server-side file is eventually recreated.
    if (!force && state.lastFingerprint == fingerprint &&
      System.currentTimeMillis() - state.lastUploadAt in 0 until REFRESH_INTERVAL_MS
    ) {
      return record(WebDavAutoBackupOutcome.Unchanged)
    }
    var commitAllowed = true
    val result = backupService.upload(
      draft = draft,
      label = settings.label,
      protectForeign = !force,
      expectedLocation = expectedLocation,
      expectedFileName = fileName,
      beforeCommit = {
        val current = settingsStore.data.first()
        commitAllowed = current == settings && (force || current.enabled) &&
          targetStore.data.first().matches(expectedLocation) &&
          backupService.currentLocation() == expectedLocation
        commitAllowed
      },
    )
    if (!commitAllowed) return record(WebDavAutoBackupOutcome.NothingSelected)
    return when (result) {
      is WebDavBackupResult.Success -> {
        val now = System.currentTimeMillis()
        stateStore.updateData { current ->
          current.copy(
            lastRunAt = now,
            lastOutcome = WebDavAutoBackupOutcome.Uploaded,
            lastUploadAt = now,
            lastBookCount = result.bookCount,
            lastSettingsCount = result.settingsCount,
            lastError = null,
            lastFingerprint = fingerprint,
          )
        }
        WebDavAutoBackupOutcome.Uploaded
      }
      is WebDavBackupResult.Protected -> record(WebDavAutoBackupOutcome.Protected)
      WebDavBackupResult.NoServer -> record(WebDavAutoBackupOutcome.NoServer)
      WebDavBackupResult.NoFolder -> record(WebDavAutoBackupOutcome.NoFolder)
      WebDavBackupResult.EmptyShelf -> record(WebDavAutoBackupOutcome.EmptyShelf)
      is WebDavBackupResult.BooksLoading -> record(WebDavAutoBackupOutcome.BooksLoading)
      is WebDavBackupResult.Failure -> record(WebDavAutoBackupOutcome.Failed, result.reason)
    }
  }

  private suspend fun record(
    outcome: WebDavAutoBackupOutcome,
    error: String? = null,
  ): WebDavAutoBackupOutcome {
    stateStore.updateData { current ->
      current.copy(lastRunAt = System.currentTimeMillis(), lastOutcome = outcome, lastError = error)
    }
    return outcome
  }

  private companion object {
    const val REFRESH_INTERVAL_MS = 24 * 60 * 60 * 1_000L
  }
}
