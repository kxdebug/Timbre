@file:Suppress("ktlint:standard:max-line-length")

package voice.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.View
import androidx.core.graphics.drawable.toBitmap
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil.ImageLoader
import coil.memory.MemoryCache
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import voice.features.cover.crop.CropOverlay
import voice.features.cover.crop.CropTransformation
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class CoverCropRegressionDeviceTest {
  @Test
  fun SET01_sameImageDifferentCropReturnsSelectedPixels() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    assertEquals("app.timbre.audiobook.validation", context.packageName)
    val input = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888)
    for (x in 0 until 200) for (y in 0 until 100) input.setPixel(x, y, if (x < 100) Color.RED else Color.BLUE)
    val file = File(context.cacheDir, "audit-crop-${UUID.randomUUID()}.png")
    file.outputStream().use { assertTrue(input.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    val overlays = withContext(Dispatchers.Main) {
      listOf(overlay(context, -100f), overlay(context, 100f))
    }
    assertEquals(0, overlays[0].selectedRect.left)
    assertEquals(200, overlays[1].selectedRect.right)
    assertTrue(overlays[0].selectedRect.right <= 100)
    assertTrue(overlays[1].selectedRect.left >= 100)
    val left = CropTransformation(overlays[0], 200, 100)
    val right = CropTransformation(overlays[1], 200, 100)
    val directLeft = left.transform(input, Size.ORIGINAL)
    val directRight = right.transform(input, Size.ORIGINAL)
    assertEquals(
      "Direct transform control must produce the left selection",
      Color.RED,
      directLeft.getPixel(
        directLeft.width / 2,
        directLeft.height / 2,
      ),
    )
    assertEquals(
      "Direct transform control must produce the right selection",
      Color.BLUE,
      directRight.getPixel(
        directRight.width / 2,
        directRight.height / 2,
      ),
    )
    val loader = ImageLoader.Builder(context).allowHardware(false)
      .memoryCache { MemoryCache.Builder(context).maxSizePercent(0.1).build() }
      .build()
    try {
      suspend fun execute(transformation: CropTransformation): SuccessResult {
        val request = ImageRequest.Builder(context).data(file).size(200, 100).transformations(transformation).build()
        return loader.execute(request) as SuccessResult
      }
      val first = execute(left)
      val second = execute(right)
      val firstPixel = first.drawable.toBitmap().getPixel(50, 50)
      val secondPixel = second.drawable.toBitmap().getPixel(50, 50)
      val evidence = "leftRect=${overlays[0].selectedRect}; rightRect=${overlays[1].selectedRect}; leftKey=${left.cacheKey}; rightKey=${right.cacheKey}; firstPixel=$firstPixel; secondPixel=$secondPixel; secondDataSource=${second.dataSource}"
      Log.i("AuditSET01", evidence)
      File(context.filesDir, "audit-evidence").apply { mkdirs() }.resolve("SET-01-crop.txt").writeText(evidence)
      assertEquals(Color.RED, firstPixel)
      assertEquals("The second crop must return the actual blue selection", Color.BLUE, secondPixel)
      assertNotEquals("Different crop selections require different cache identities", left.cacheKey, right.cacheKey)
    } finally {
      loader.shutdown()
      file.delete()
    }
  }

  private fun overlay(
    context: Context,
    delta: Float,
  ): CropOverlay {
    val overlay = CropOverlay(context).apply { selectionOn = true }
    val width = View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY)
    val height = View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY)
    overlay.measure(width, height)
    overlay.layout(0, 0, 200, 100)
    val down = SystemClock.uptimeMillis()
    listOf(
      Triple(MotionEvent.ACTION_DOWN, 0L, 100f),
      Triple(MotionEvent.ACTION_MOVE, 10L, 100f + delta),
      Triple(
        MotionEvent.ACTION_UP,
        20L,
        100f + delta,
      ),
    ).forEach { (action, elapsed, x) ->
      val event = MotionEvent.obtain(down, down + elapsed, action, x, 50f, 0)
      try {
        assertTrue(overlay.onTouchEvent(event))
      } finally {
        event.recycle()
      }
    }
    return overlay
  }
}
