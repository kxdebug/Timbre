package android.hardware

class Sensor
class SensorEvent(@JvmField val values: FloatArray, @JvmField val timestamp: Long)
interface SensorEventListener {
  fun onSensorChanged(event: SensorEvent)
  fun onAccuracyChanged(sensor: Sensor, accuracy: Int)
}
class SensorManager {
  val listeners = linkedSetOf<SensorEventListener>()
  fun getDefaultSensor(type: Int): Sensor = Sensor()
  fun registerListener(listener: SensorEventListener, sensor: Sensor, delay: Int): Boolean {
    listeners += listener
    return true
  }
  fun unregisterListener(listener: SensorEventListener, sensor: Sensor) {
    listeners -= listener
  }
  companion object {
    const val SENSOR_DELAY_GAME: Int = 1
  }
}
