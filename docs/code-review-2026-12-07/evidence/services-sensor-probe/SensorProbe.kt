@file:JvmName("SensorProbe")
package voice.core.review

import android.content.Context
import android.hardware.SensorManager
import com.squareup.seismic.ShakeDetector as SeismicShakeDetector
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import voice.core.sleeptimer.ShakeDetectorImpl

fun main() = runBlocking {
  val manager = SensorManager()
  val request = async { ShakeDetectorImpl(Context(manager)).detect() }
  yield()
  println("sensorRegistrationsBeforeShake=${manager.listeners.size}")
  val actualLibraryDetector = manager.listeners.single() as SeismicShakeDetector
  val listenerField = SeismicShakeDetector::class.java.getDeclaredField("listener").apply { isAccessible = true }
  val callback = listenerField.get(actualLibraryDetector) as SeismicShakeDetector.Listener
  callback.hearShake()
  request.await()
  println("sensorRegistrationsAfterSuccessfulDetect=${manager.listeners.size}")
  request.cancel()
  println("sensorRegistrationsAfterCompletedJobCancel=${manager.listeners.size}")
  check(manager.listeners.size == 1)
  actualLibraryDetector.stop()
  println("sensorRegistrationsAfterExplicitLibraryStop=${manager.listeners.size}")
  check(manager.listeners.isEmpty())
}
