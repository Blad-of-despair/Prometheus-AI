package com.example.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import com.example.data.model.CaptureQuality
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Lightweight screen-frame sampler for Prometheus AI.
 * Keeps MediaProjection output scaled to 480p/720p so 4 GB RAM Android 8 devices
 * stay fast without allocating full-resolution framebuffers.
 */
class ScreenCaptureEngine(
    private val appContext: Context,
    private val onSessionEnded: () -> Unit
) {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private val uiHandler = Handler(Looper.getMainLooper())

    private var frameWidth = 360
    private var frameHeight = 640
    private var baselineLuma: IntArray? = null

    private val callback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(ENGINE_TAG, "Screen projection ended.")
            clearResources()
            onSessionEnded()
        }
    }

    val isRunning: Boolean
        get() = projection != null && reader != null

    fun start(activeProjection: MediaProjection, quality: CaptureQuality) {
        stop()
        projection = activeProjection
        activeProjection.registerCallback(callback, uiHandler)

        val metrics = readDisplayDimensions()
        val longestSide = max(metrics.width, metrics.height).coerceAtLeast(1)
        val downscaleFactor = (quality.maxDimensionPx.toFloat() / longestSide).coerceAtMost(1f)
        frameWidth = makeEven((metrics.width * downscaleFactor).roundToInt().coerceAtLeast(240))
        frameHeight = makeEven((metrics.height * downscaleFactor).roundToInt().coerceAtLeast(240))

        val localReader = ImageReader.newInstance(
            frameWidth,
            frameHeight,
            PixelFormat.RGBA_8888,
            2
        )
        reader = localReader

        display = activeProjection.createVirtualDisplay(
            "PrometheusLiveDisplay",
            frameWidth,
            frameHeight,
            metrics.dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            localReader.surface,
            null,
            uiHandler
        )
        baselineLuma = null
    }

    fun captureLatestBitmap(): Bitmap? {
        val localReader = reader ?: return null
        val frame = runCatching { localReader.acquireLatestImage() }.getOrNull() ?: return null
        return try {
            val rgbaPlane = frame.planes.firstOrNull() ?: return null
            val bytesPerPixel = rgbaPlane.pixelStride.coerceAtLeast(1)
            val totalRowBytes = rgbaPlane.rowStride
            val extraWidth = (totalRowBytes - bytesPerPixel * frameWidth) / bytesPerPixel
            val allocatedWidth = (frameWidth + extraWidth).coerceAtLeast(frameWidth)

            val rawBufferBitmap = Bitmap.createBitmap(
                allocatedWidth,
                frameHeight,
                Bitmap.Config.ARGB_8888
            )
            rawBufferBitmap.copyPixelsFromBuffer(rgbaPlane.buffer)

            if (allocatedWidth == frameWidth) {
                rawBufferBitmap
            } else {
                val trimmed = Bitmap.createBitmap(rawBufferBitmap, 0, 0, frameWidth, frameHeight)
                rawBufferBitmap.recycle()
                trimmed
            }
        } catch (oom: OutOfMemoryError) {
            Log.e(ENGINE_TAG, "Low memory while sampling screen frame", oom)
            null
        } catch (ex: Exception) {
            Log.w(ENGINE_TAG, "Unable to decode frame: ${ex.message}")
            null
        } finally {
            frame.close()
        }
    }

    /**
     * Measures how much the screen visually changed since the last narrated frame (0.0 to 1.0).
     */
    fun measureVisualDelta(bitmap: Bitmap, saveAsBaseline: Boolean): Float {
        val grid = 16
        val sample = Bitmap.createScaledBitmap(bitmap, grid, grid, false)
        val rawPixels = IntArray(grid * grid)
        sample.getPixels(rawPixels, 0, grid, 0, 0, grid, grid)
        sample.recycle()

        val currentLuma = IntArray(rawPixels.size) { i ->
            val argb = rawPixels[i]
            val r = (argb ushr 16) and 0xFF
            val g = (argb ushr 8) and 0xFF
            val b = argb and 0xFF
            (r * 299 + g * 587 + b * 114) / 1000
        }

        val previous = baselineLuma
        val delta = if (previous == null) {
            1f
        } else {
            var accumulated = 0L
            for (i in currentLuma.indices) {
                accumulated += abs(currentLuma[i] - previous[i])
            }
            (accumulated.toFloat() / (currentLuma.size * 255f)).coerceIn(0f, 1f)
        }

        if (saveAsBaseline) {
            baselineLuma = currentLuma
        }
        return delta
    }

    fun makeSmallPreview(source: Bitmap, maxEdge: Int = 220): Bitmap {
        val factor = (maxEdge.toFloat() / max(source.width, source.height).coerceAtLeast(1)).coerceAtMost(1f)
        val w = (source.width * factor).roundToInt().coerceAtLeast(64)
        val h = (source.height * factor).roundToInt().coerceAtLeast(64)
        return Bitmap.createScaledBitmap(source, w, h, true)
    }

    fun stop() {
        val active = projection
        clearResources()
        runCatching {
            active?.unregisterCallback(callback)
            active?.stop()
        }
    }

    private fun clearResources() {
        runCatching { display?.release() }
        display = null
        runCatching { reader?.close() }
        reader = null
        projection = null
        baselineLuma = null
    }

    private fun makeEven(value: Int): Int = if (value % 2 == 0) value else value - 1

    @Suppress("DEPRECATION")
    private fun readDisplayDimensions(): DisplaySpec {
        val manager = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val out = DisplayMetrics()
        manager.defaultDisplay?.getRealMetrics(out)
        return DisplaySpec(
            width = out.widthPixels.takeIf { it > 0 } ?: 1080,
            height = out.heightPixels.takeIf { it > 0 } ?: 1920,
            dpi = out.densityDpi.takeIf { it > 0 } ?: 320
        )
    }

    private data class DisplaySpec(val width: Int, val height: Int, val dpi: Int)

    companion object {
        private const val ENGINE_TAG = "ScreenCaptureEngine"
    }
}
