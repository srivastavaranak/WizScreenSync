package com.wizscreensync.app.service

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.wizscreensync.app.color.ColorEngine
import com.wizscreensync.app.color.SyncColor
import com.wizscreensync.app.color.SyncMode
import com.wizscreensync.app.network.WizUdpClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Handles MediaProjection plumbing: creating VirtualDisplay, zero-allocation frame
 * scanning, trailing-frame + lerp-convergence emission (never drops final frames),
 * and non-blocking UDP delivery with a keep-alive heartbeat.
 */
class ScreenCaptureEngine(private val context: Context) {

    companion object {
        private const val TAG = "ScreenCaptureEngine"
        private const val CAPTURE_WIDTH = 32
        private const val CAPTURE_HEIGHT = 32
        private const val HEARTBEAT_INTERVAL_MS = 1500L
    }

    // -------------------------------------------------------------------------
    // State observable by the UI
    // -------------------------------------------------------------------------
    private val _currentColor = MutableStateFlow(SyncColor.White)
    val currentColor: StateFlow<SyncColor> = _currentColor

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning

    // -------------------------------------------------------------------------
    // Internal state (only mutated on captureThread)
    // -------------------------------------------------------------------------
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null

    private var previousColor = SyncColor.White
    private var latestTargetColor = SyncColor.White
    private var lastSentColor: SyncColor? = null
    private var lastUdpSendMs = 0L
    private var convergeScheduled = false

    // Current config (can be changed live while running)
    @Volatile var bulbIp: String = ""
    @Volatile var syncMode: SyncMode = SyncMode.VIBRANT
    @Volatile var saturationBoost: Float = SyncMode.VIBRANT.saturationBoostDefault
    @Volatile var lerpAlpha: Float = SyncMode.VIBRANT.lerpAlphaDefault
    @Volatile var brightnessCap: Int = SyncMode.VIBRANT.maxBrightness
    @Volatile var minBrightness: Int = SyncMode.VIBRANT.minBrightness

    private val convergeRunnable = Runnable {
        convergeScheduled = false
        if (!_isRunning.value) return@Runnable
        emitColorIfDue(SystemClock.elapsedRealtime())
    }

    private val heartbeatRunnable = object : Runnable {
        override fun run() {
            if (!_isRunning.value) return
            val now = SystemClock.elapsedRealtime()
            val ip = bulbIp
            if (ip.isNotBlank() && now - lastUdpSendMs >= HEARTBEAT_INTERVAL_MS) {
                val color = _currentColor.value
                WizUdpClient.sendColor(
                    context = context,
                    bulbIp = ip,
                    r = color.r,
                    g = color.g,
                    b = color.b,
                    dimming = color.brightness
                )
                lastSentColor = color
                lastUdpSendMs = now
            }
            captureHandler?.postDelayed(this, HEARTBEAT_INTERVAL_MS)
        }
    }

    // -------------------------------------------------------------------------
    // Start
    // -------------------------------------------------------------------------
    fun start(projectionResultCode: Int, projectionData: Intent) {
        if (_isRunning.value) return

        val densityDpi = context.resources.displayMetrics.densityDpi

        val thread = HandlerThread("ScreenCaptureThread", Process.THREAD_PRIORITY_DISPLAY).also {
            it.start()
        }
        captureThread = thread
        val handler = Handler(thread.looper)
        captureHandler = handler

        val reader = ImageReader.newInstance(
            CAPTURE_WIDTH,
            CAPTURE_HEIGHT,
            PixelFormat.RGBA_8888,
            3
        )
        imageReader = reader

        val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = mpm.getMediaProjection(projectionResultCode, projectionData)
        if (projection == null) {
            Log.e(TAG, "getMediaProjection returned null")
            stop()
            return
        }
        mediaProjection = projection

        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                Log.w(TAG, "MediaProjection stopped by system/user")
                stop()
            }
        }, handler)

        virtualDisplay = projection.createVirtualDisplay(
            "WizSyncDisplay",
            CAPTURE_WIDTH,
            CAPTURE_HEIGHT,
            densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler
        )

        reader.setOnImageAvailableListener({ onImageAvailable(it) }, handler)

        if (bulbIp.isNotBlank()) {
            WizUdpClient.setPower(context, bulbIp, true)
        }

        previousColor = SyncColor.White
        latestTargetColor = SyncColor.White
        lastSentColor = null
        lastUdpSendMs = 0L
        convergeScheduled = false
        _isRunning.value = true

        handler.postDelayed(heartbeatRunnable, HEARTBEAT_INTERVAL_MS)
    }

    // -------------------------------------------------------------------------
    // Stop
    // -------------------------------------------------------------------------
    fun stop() {
        _isRunning.value = false
        convergeScheduled = false
        captureHandler?.removeCallbacksAndMessages(null)
        try {
            imageReader?.setOnImageAvailableListener(null, null)
        } catch (_: Exception) {
        }
        try {
            virtualDisplay?.release()
        } catch (_: Exception) {
        }
        virtualDisplay = null
        try {
            mediaProjection?.stop()
        } catch (_: Exception) {
        }
        mediaProjection = null
        try {
            imageReader?.close()
        } catch (_: Exception) {
        }
        imageReader = null
        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null
        WizUdpClient.closePersistentSocket()
        previousColor = SyncColor.White
        latestTargetColor = SyncColor.White
        lastSentColor = null
    }

    // -------------------------------------------------------------------------
    // Frame processing (never discards trailing frame; converges cleanly)
    // -------------------------------------------------------------------------
    private fun onImageAvailable(reader: ImageReader) {
        val image = try {
            reader.acquireLatestImage()
        } catch (e: Exception) {
            Log.w(TAG, "acquireLatestImage failed: ${e.message}")
            null
        } ?: return

        if (!_isRunning.value) {
            try {
                image.close()
            } catch (_: Exception) {
            }
            return
        }

        try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            buffer.rewind()

            val rawColor = ColorEngine.extractColorFromBuffer(
                buffer = buffer,
                width = image.width,
                height = image.height,
                pixelStride = plane.pixelStride,
                rowStride = plane.rowStride,
                saturationBoost = saturationBoost,
                minBrightness = minBrightness,
                maxBrightness = brightnessCap
            )
            latestTargetColor = ColorEngine.applyBrightnessCap(rawColor, brightnessCap)
        } catch (t: Throwable) {
            Log.w(TAG, "Frame extraction error: ${t.message}")
        } finally {
            try {
                image.close()
            } catch (_: Exception) {
            }
        }

        emitColorIfDue(SystemClock.elapsedRealtime())
    }

    private fun emitColorIfDue(nowMs: Long) {
        val minIntervalMs = 1000L / syncMode.fpsTarget.coerceAtLeast(1)
        val elapsed = nowMs - lastUdpSendMs

        if (elapsed >= minIntervalMs) {
            val target = latestTargetColor
            val smoothed = ColorEngine.lerp(previousColor, target, lerpAlpha)
            previousColor = smoothed
            _currentColor.value = smoothed

            val ip = bulbIp
            if (ip.isNotBlank() && smoothed != lastSentColor) {
                WizUdpClient.sendColor(
                    context = context,
                    bulbIp = ip,
                    r = smoothed.r,
                    g = smoothed.g,
                    b = smoothed.b,
                    dimming = smoothed.brightness
                )
                lastSentColor = smoothed
                lastUdpSendMs = nowMs
            }

            // If lerp hasn't reached target yet, keep ticking smoothly even if screen is static
            if (smoothed != target) {
                scheduleConverge(minIntervalMs)
            }
        } else {
            // Rate-limited right now — guarantee the trailing frame is emitted once interval opens
            val waitMs = (minIntervalMs - elapsed).coerceAtLeast(4L)
            scheduleConverge(waitMs)
        }
    }

    private fun scheduleConverge(delayMs: Long) {
        if (convergeScheduled) return
        val handler = captureHandler ?: return
        convergeScheduled = true
        handler.postDelayed(convergeRunnable, delayMs)
    }
}
