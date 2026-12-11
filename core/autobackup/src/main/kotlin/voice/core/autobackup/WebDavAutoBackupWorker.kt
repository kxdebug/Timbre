package voice.core.autobackup

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import voice.core.common.rootGraphAs
import voice.core.logging.api.Logger

/** Framework-created worker; dependencies are resolved only after the app graph exists. */
public class WebDavAutoBackupWorker(
  appContext: Context,
  workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {

  override suspend fun doWork(): Result {
    if (runAttemptCount >= MAX_RETRY_ATTEMPTS) return Result.failure()
    return try {
      val outcome = rootGraphAs<AutoBackupProvider>().webDavAutoBackupRunner.run()
      if (outcome.retryable) Result.retry() else Result.success()
    } catch (cancellation: CancellationException) {
      throw cancellation
    } catch (exception: Exception) {
      Logger.w(exception, "Automatic backup worker failed; retrying")
      Result.retry()
    }
  }

  private companion object {
    const val MAX_RETRY_ATTEMPTS = 6
  }
}
