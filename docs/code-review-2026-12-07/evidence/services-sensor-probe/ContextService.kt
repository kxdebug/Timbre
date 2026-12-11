package androidx.core.content

inline fun <reified T> android.content.Context.getSystemService(): T? = sensorManager as? T
