package voice.core.sleeptimer

import android.content.Context
import android.hardware.SensorManager
import androidx.core.content.getSystemService
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import com.squareup.seismic.ShakeDetector as SeismicShakeDetector

@ContributesBinding(AppScope::class)
class ShakeDetectorImpl(private val context: Context) : ShakeDetector {

  override suspend fun detect() {
    var shakeDetector: SeismicShakeDetector? = null
    try {
      suspendCancellableCoroutine { cont ->
        val sensorManager = context.getSystemService<SensorManager>()
          ?: return@suspendCancellableCoroutine
        val listener = SeismicShakeDetector.Listener {
          if (!cont.isCompleted) {
            cont.resume(Unit)
          }
        }
        val detector = SeismicShakeDetector(listener)
        shakeDetector = detector
        detector.start(sensorManager, SensorManager.SENSOR_DELAY_GAME)
      }
    } finally {
      shakeDetector?.stop()
    }
  }
}
