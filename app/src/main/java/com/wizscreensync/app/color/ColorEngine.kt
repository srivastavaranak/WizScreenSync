package com.wizscreensync.app.color

import android.graphics.Bitmap
import android.graphics.Color
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** All color analysis, hue-cluster matching, vibrancy boosting, and smoothing logic. */
object ColorEngine {

    private const val HUE_BINS = 24 // 15 degrees per bin

    private class HueScratch {
        val binR = FloatArray(HUE_BINS)
        val binG = FloatArray(HUE_BINS)
        val binB = FloatArray(HUE_BINS)
        val binW = FloatArray(HUE_BINS)

        fun reset() {
            binR.fill(0f)
            binG.fill(0f)
            binB.fill(0f)
            binW.fill(0f)
        }
    }

    private val threadScratch = ThreadLocal.withInitial { HueScratch() }

    // -------------------------------------------------------------------------
    // Public API
    // -------------------------------------------------------------------------

    /**
     * Zero-allocation dominant-hue color extraction directly from an ImageReader RGBA_8888 ByteBuffer.
     *
     * Uses 24-bin hue clustering instead of naive RGB averaging so opposing screen colors
     * (e.g. red + blue, or vivid color + white UI) don't cancel out into muddy grey/purple,
     * and boosts saturation cleanly while suppressing WiZ white-LED washout.
     */
    fun extractColorFromBuffer(
        buffer: ByteBuffer,
        width: Int,
        height: Int,
        pixelStride: Int,
        rowStride: Int,
        saturationBoost: Float,
        minBrightness: Int,
        maxBrightness: Int
    ): SyncColor {
        if (width <= 0 || height <= 0) return SyncColor.White

        // Trim status/nav bar fringes on standard capture heights (>= 16px)
        val barMarginY = if (height >= 16) (height / 12).coerceAtLeast(1) else 0
        val scanTop = barMarginY
        val scanBottom = (height - 1 - barMarginY).coerceAtLeast(scanTop)

        val (topRow, bottomRow) = findActiveBoundsFromBuffer(
            buffer = buffer,
            width = width,
            startY = scanTop,
            endY = scanBottom,
            pixelStride = pixelStride,
            rowStride = rowStride
        )

        val scratch = threadScratch.get()!!
        scratch.reset()

        val centerMinX = width / 6
        val centerMaxX = width - 1 - width / 6
        val activeH = (bottomRow - topRow + 1).coerceAtLeast(1)
        val centerMinY = topRow + activeH / 8
        val centerMaxY = bottomRow - activeH / 8

        var neutralR = 0f
        var neutralG = 0f
        var neutralB = 0f
        var neutralWeight = 0f
        var maxVSum = 0f
        var visibleCount = 0
        var chromaCount = 0
        var totalChromaWeight = 0f

        for (y in topRow..bottomRow) {
            val rowOffset = y * rowStride
            val inCenterY = y in centerMinY..centerMaxY
            for (x in 0 until width) {
                val offset = rowOffset + x * pixelStride
                val r = buffer.get(offset).toInt() and 0xFF
                val g = buffer.get(offset + 1).toInt() and 0xFF
                val b = buffer.get(offset + 2).toInt() and 0xFF

                val maxC = max(r, max(g, b))
                val minC = min(r, min(g, b))

                // Ignore near-black letterbox / dark background pixels
                if (maxC < 16) continue

                val posWeight = if (inCenterY && x in centerMinX..centerMaxX) 1.35f else 0.85f
                val vNorm = maxC / 255f
                val lumWeight = (0.30f + 0.70f * vNorm) * posWeight

                neutralR += r * lumWeight
                neutralG += g * lumWeight
                neutralB += b * lumWeight
                neutralWeight += lumWeight
                maxVSum += vNorm
                visibleCount++

                val chroma = maxC - minC
                // True HSV saturation = chroma / maxC (keeps deep reds/blues at S=1.0)
                val sat = chroma.toFloat() / maxC.toFloat()

                if (sat >= 0.16f && chroma >= 14) {
                    val bin = computeHueBin(r, g, b, maxC, chroma)
                    val cWeight = (sat * sat) * lumWeight
                    scratch.binR[bin] += r * cWeight
                    scratch.binG[bin] += g * cWeight
                    scratch.binB[bin] += b * cWeight
                    scratch.binW[bin] += cWeight
                    totalChromaWeight += cWeight
                    chromaCount++
                }
            }
        }

        if (visibleCount == 0 || neutralWeight <= 0f) {
            return SyncColor(r = 255, g = 220, b = 180, brightness = minBrightness.coerceIn(10, 100))
        }

        val avgSceneV = (maxVSum / visibleCount).coerceIn(0f, 1f)

        // Pick the strongest 3-bin hue cluster (handles hues straddling a 15° bin edge)
        var bestBin = 0
        var bestClusterScore = -1f
        for (i in 0 until HUE_BINS) {
            val prev = (i + HUE_BINS - 1) % HUE_BINS
            val next = (i + 1) % HUE_BINS
            val score = scratch.binW[prev] * 0.55f + scratch.binW[i] + scratch.binW[next] * 0.55f
            if (score > bestClusterScore) {
                bestClusterScore = score
                bestBin = i
            }
        }

        // Use the dominant hue cluster whenever there is genuine screen color
        // (avoids turning 99% white pages red from a tiny 1% badge, while ensuring
        // colorful scenes never get washed out by white/grey UI chrome).
        val hasSignificantColor = chromaCount > 0 &&
            (chromaCount >= visibleCount * 0.08f || bestClusterScore >= neutralWeight * 0.10f)

        val rawR: Int
        val rawG: Int
        val rawB: Int
        if (hasSignificantColor && bestClusterScore > 0f) {
            val prev = (bestBin + HUE_BINS - 1) % HUE_BINS
            val next = (bestBin + 1) % HUE_BINS
            val wSum = scratch.binW[prev] * 0.6f + scratch.binW[bestBin] + scratch.binW[next] * 0.6f
            val rSum = scratch.binR[prev] * 0.6f + scratch.binR[bestBin] + scratch.binR[next] * 0.6f
            val gSum = scratch.binG[prev] * 0.6f + scratch.binG[bestBin] + scratch.binG[next] * 0.6f
            val bSum = scratch.binB[prev] * 0.6f + scratch.binB[bestBin] + scratch.binB[next] * 0.6f

            rawR = (rSum / wSum).roundToInt().coerceIn(0, 255)
            rawG = (gSum / wSum).roundToInt().coerceIn(0, 255)
            rawB = (bSum / wSum).roundToInt().coerceIn(0, 255)
        } else {
            rawR = (neutralR / neutralWeight).roundToInt().coerceIn(0, 255)
            rawG = (neutralG / neutralWeight).roundToInt().coerceIn(0, 255)
            rawB = (neutralB / neutralWeight).roundToInt().coerceIn(0, 255)
        }

        return buildVibrantSyncColor(
            r = rawR,
            g = rawG,
            b = rawB,
            sceneValue = avgSceneV,
            saturationBoost = saturationBoost,
            minBrightness = minBrightness,
            maxBrightness = maxBrightness
        )
    }

    /**
     * Bitmap fallback (kept for previews / tests).
     */
    fun extractColor(
        bitmap: Bitmap,
        saturationBoost: Float,
        minBrightness: Int = 25,
        maxBrightness: Int = 100
    ): SyncColor {
        val width = bitmap.width
        val height = bitmap.height
        val buffer = ByteBuffer.allocateDirect(bitmap.byteCount)
        bitmap.copyPixelsToBuffer(buffer)
        buffer.rewind()
        return extractColorFromBuffer(
            buffer = buffer,
            width = width,
            height = height,
            pixelStride = 4,
            rowStride = width * 4,
            saturationBoost = saturationBoost,
            minBrightness = minBrightness,
            maxBrightness = maxBrightness
        )
    }

    /**
     * Fast, responsive interpolation with scene-cut snap and clean final convergence.
     */
    fun lerp(previous: SyncColor, next: SyncColor, alpha: Float): SyncColor {
        val baseAlpha = alpha.coerceIn(0.05f, 1f)
        val maxDelta = max(
            abs(next.r - previous.r),
            max(abs(next.g - previous.g), abs(next.b - previous.b))
        )
        val brightDelta = abs(next.brightness - previous.brightness)

        // Snap cleanly on final micro-step so convergence never stalls 1-2 units short
        if (maxDelta <= 3 && brightDelta <= 2) return next

        // Boost responsiveness automatically on sharp scene transitions
        val effectiveAlpha = when {
            baseAlpha >= 0.85f -> 1f
            baseAlpha >= 0.45f && maxDelta > 60 -> max(baseAlpha, 0.94f)
            baseAlpha >= 0.20f && maxDelta > 95 -> max(baseAlpha, 0.78f)
            else -> baseAlpha
        }

        return SyncColor(
            r = lerpi(previous.r, next.r, effectiveAlpha, 0, 255),
            g = lerpi(previous.g, next.g, effectiveAlpha, 0, 255),
            b = lerpi(previous.b, next.b, effectiveAlpha, 0, 255),
            brightness = lerpi(previous.brightness, next.brightness, effectiveAlpha, 10, 100)
        )
    }

    /**
     * Apply brightness cap (only clamps WiZ dimming, keeping RGB vibrant and full-scale).
     */
    fun applyBrightnessCap(color: SyncColor, capPercent: Int): SyncColor {
        val capped = color.brightness.coerceAtMost(capPercent.coerceIn(10, 100))
        return if (capped == color.brightness) color else color.copy(brightness = capped)
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    private fun computeHueBin(r: Int, g: Int, b: Int, maxC: Int, chroma: Int): Int {
        val h6 = when (maxC) {
            r -> ((g - b).toFloat() / chroma).let { if (it < 0f) it + 6f else it }
            g -> (b - r).toFloat() / chroma + 2f
            else -> (r - g).toFloat() / chroma + 4f
        }
        return ((h6 * 4f).toInt()).coerceIn(0, HUE_BINS - 1)
    }

    private fun findActiveBoundsFromBuffer(
        buffer: ByteBuffer,
        width: Int,
        startY: Int,
        endY: Int,
        pixelStride: Int,
        rowStride: Int
    ): Pair<Int, Int> {
        val threshold = 18 * width
        val midY = (startY + endY) / 2
        var topRow = startY
        var bottomRow = endY

        for (y in startY..midY) {
            val rowOffset = y * rowStride
            var rowSum = 0
            for (x in 0 until width) {
                val off = rowOffset + x * pixelStride
                rowSum += (buffer.get(off).toInt() and 0xFF) +
                    (buffer.get(off + 1).toInt() and 0xFF) +
                    (buffer.get(off + 2).toInt() and 0xFF)
            }
            if (rowSum > threshold) {
                topRow = y
                break
            }
        }

        for (y in endY downTo midY) {
            val rowOffset = y * rowStride
            var rowSum = 0
            for (x in 0 until width) {
                val off = rowOffset + x * pixelStride
                rowSum += (buffer.get(off).toInt() and 0xFF) +
                    (buffer.get(off + 1).toInt() and 0xFF) +
                    (buffer.get(off + 2).toInt() and 0xFF)
            }
            if (rowSum > threshold) {
                bottomRow = y
                break
            }
        }

        if (topRow > bottomRow) return Pair(startY, endY)
        return Pair(topRow, bottomRow)
    }

    private fun buildVibrantSyncColor(
        r: Int,
        g: Int,
        b: Int,
        sceneValue: Float,
        saturationBoost: Float,
        minBrightness: Int,
        maxBrightness: Int
    ): SyncColor {
        val hsv = FloatArray(3)
        Color.RGBToHSV(r, g, b, hsv)

        // 1. Gated non-linear saturation boost:
        //    - Keeps neutral whites/greys (S <= 0.08) clean without amplifying tint noise
        //    - Pushes genuine colors toward pure RGB (S -> 1.0) so WiZ bulbs don't bleed white LEDs
        val s = hsv[1]
        if (s > 0.08f && saturationBoost > 1.02f) {
            val gate = ((s - 0.08f) / 0.12f).coerceIn(0f, 1f)
            val powExp = (1f / (0.65f + 0.35f * saturationBoost)).coerceIn(0.45f, 1.0f)
            val mult = 0.55f + 0.45f * saturationBoost
            val boosted = (s.pow(powExp) * mult).coerceIn(0f, 1f)
            val finalS = s + (boosted - s) * gate
            // Snap high saturation (>= 0.88) to 1.0 to completely shut off WiZ white LED washout
            hsv[1] = if (finalS >= 0.88f && saturationBoost >= 1.8f) 1.0f else finalS
        }

        // 2. Keep RGB at full V (1.0) for colors so WiZ dimming alone controls intensity
        val originalV = max(hsv[2], sceneValue)
        hsv[2] = if (hsv[1] > 0.18f) 1.0f else max(originalV, 0.88f)

        val vividColor = Color.HSVToColor(hsv)

        // 3. Perceptual gamma-lifted brightness
        val liftedV = originalV.coerceIn(0.05f, 1f).pow(0.55f)
        val floor = minBrightness.coerceIn(10, 100)
        val ceiling = maxBrightness.coerceIn(floor, 100)
        val brightness = (floor + liftedV * (ceiling - floor)).roundToInt().coerceIn(floor, ceiling)

        return SyncColor(
            r = Color.red(vividColor),
            g = Color.green(vividColor),
            b = Color.blue(vividColor),
            brightness = brightness
        )
    }

    private fun lerpi(from: Int, to: Int, alpha: Float, minVal: Int, maxVal: Int): Int =
        (from + (to - from) * alpha).roundToInt().coerceIn(minVal, maxVal)
}

/** Color + brightness ready to send to a WiZ bulb. */
data class SyncColor(
    val r: Int,
    val g: Int,
    val b: Int,
    val brightness: Int  // WiZ dimming: 10–100
) {
    companion object {
        val White = SyncColor(255, 255, 255, 90)
        val Off = SyncColor(0, 0, 0, 10)
    }

    fun toAndroidColor(): Int = Color.rgb(r, g, b)
}

/** Sync mode presets affecting vibrancy, brightness, and responsiveness. */
enum class SyncMode(
    val label: String,
    val description: String,
    val saturationBoostDefault: Float,
    val lerpAlphaDefault: Float,
    val fpsTarget: Int,
    val maxBrightness: Int,
    val minBrightness: Int
) {
    CINEMATIC(
        label = "Cinematic",
        description = "Rich colors · smooth transitions · bright highlights",
        saturationBoostDefault = 1.9f,
        lerpAlphaDefault = 0.42f,
        fpsTarget = 24,
        maxBrightness = 100,
        minBrightness = 30
    ),
    VIBRANT(
        label = "Vibrant",
        description = "Super vibrant · punchy brightness · fast response",
        saturationBoostDefault = 2.5f,
        lerpAlphaDefault = 0.78f,
        fpsTarget = 25,
        maxBrightness = 100,
        minBrightness = 50
    ),
    HYPER(
        label = "Hyper",
        description = "Max neon saturation · instant snap · 30 FPS gaming",
        saturationBoostDefault = 3.0f,
        lerpAlphaDefault = 0.95f,
        fpsTarget = 30,
        maxBrightness = 100,
        minBrightness = 60
    ),
    RELAX(
        label = "Relax",
        description = "Gentle fade · warm glow · comfortable brightness",
        saturationBoostDefault = 1.5f,
        lerpAlphaDefault = 0.18f,
        fpsTarget = 15,
        maxBrightness = 75,
        minBrightness = 25
    )
}
