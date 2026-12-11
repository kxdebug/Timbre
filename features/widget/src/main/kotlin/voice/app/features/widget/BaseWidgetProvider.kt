package voice.app.features.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import voice.core.common.rootGraph
import voice.features.widget.WidgetGraph
import voice.features.widget.WidgetUpdater

class BaseWidgetProvider : AppWidgetProvider() {

  private val scope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.IO) }

  @Inject
  lateinit var widgetUpdater: WidgetUpdater

  override fun onReceive(
    context: Context,
    intent: Intent?,
  ) {
    (rootGraph as WidgetGraph).inject(this)
    super.onReceive(context, intent)
  }

  override fun onUpdate(
    context: Context,
    appWidgetManager: AppWidgetManager,
    appWidgetIds: IntArray,
  ) {
    updateForBroadcast()
  }

  override fun onAppWidgetOptionsChanged(
    context: Context,
    appWidgetManager: AppWidgetManager,
    appWidgetId: Int,
    newOptions: Bundle,
  ) {
    updateForBroadcast()
  }

  private fun updateForBroadcast() {
    val result = goAsync()
    scope.launch {
      try {
        withTimeout(8_000L) { widgetUpdater.updateAndWait() }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        val _ = Log.w("WidgetProvider", "Could not update the widget", e)
      } finally {
        result.finish()
      }
    }
  }
}
