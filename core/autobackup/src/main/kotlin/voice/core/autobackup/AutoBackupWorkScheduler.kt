package voice.core.autobackup

import android.app.Application
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.first
import voice.core.webdav.WebDavAutoBackupRunner
import java.util.concurrent.TimeUnit

public const val AUTO_BACKUP_WORK_NAME: String = "webdav-automatic-backup"

/** Owns the unique durable WorkManager request used by all lifecycle triggers. */
@SingleIn(AppScope::class)
@Inject
public class AutoBackupWorkScheduler(
  private val application: Application,
  private val runner: WebDavAutoBackupRunner,
) {

  private val workManager: WorkManager
    get() = WorkManager.getInstance(application.applicationContext)

  /** Enqueues one request, preserving queued work unless its configuration changed. */
  public suspend fun schedule(
    replace: Boolean = false,
    initialDelayMillis: Long = 0L,
  ) {
    val settings = runner.currentSettings()
    if (!settings.enabled) {
      cancel()
      return
    }
    val constraints = Constraints.Builder()
      .setRequiredNetworkType(NetworkType.CONNECTED)
      .build()
    val request = OneTimeWorkRequestBuilder<WebDavAutoBackupWorker>()
      .setInitialDelay(initialDelayMillis, TimeUnit.MILLISECONDS)
      .setConstraints(constraints)
      .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, INITIAL_BACKOFF_SECONDS, TimeUnit.SECONDS)
      .build()
    workManager.enqueueUniqueWork(
      AUTO_BACKUP_WORK_NAME,
      if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
      request,
    )
  }

  public suspend fun migrateLegacyNetworkConstraint() {
    if (!runner.currentSettings().enabled) {
      cancel()
      return
    }
    val pending = workManager.getWorkInfosForUniqueWorkFlow(AUTO_BACKUP_WORK_NAME).first()
    if (pending.any {
        (it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED) &&
          it.constraints.requiredNetworkType == NetworkType.UNMETERED
      }
    ) {
      // KEEP would retain a pre-upgrade Wi-Fi constraint indefinitely on metered networks.
      schedule(replace = true)
    }
  }

  public fun cancel() {
    workManager.cancelUniqueWork(AUTO_BACKUP_WORK_NAME)
  }

  private companion object {
    const val INITIAL_BACKOFF_SECONDS = 30L
  }
}
