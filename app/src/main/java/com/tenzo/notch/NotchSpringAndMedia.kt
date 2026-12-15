package com.tenzo.notch

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Clamped damped-spring solver so animations feel elastic without exploding
 * after frame drops or background pauses.
 */
class DampedSpring(
    initialValue: Float = 0f,
    var stiffness: Float = 260f,
    var dampingRatio: Float = 0.72f,
    private val epsilon: Float = 0.002f
) {
    var current: Float = initialValue
        private set
    var target: Float = initialValue
        private set
    var velocity: Float = 0f
        private set

    fun snapTo(value: Float) {
        current = value
        target = value
        velocity = 0f
    }

    fun animateTo(newTarget: Float) {
        target = newTarget
    }

    fun isSettled(): Boolean {
        return abs(target - current) <= epsilon && abs(velocity) <= epsilon
    }

    /**
     * Advances the spring by [dtSeconds] (clamped to 0.05s for stability).
     * Returns true while still moving.
     */
    fun step(dtSeconds: Float): Boolean {
        val dt = dtSeconds.coerceIn(0.001f, 0.05f)
        val omega = sqrt(max(1f, stiffness))
        val damping = 2f * dampingRatio * omega

        val displacement = current - target
        val accel = (-stiffness * displacement) - (damping * velocity)

        velocity += accel * dt
        current += velocity * dt

        if (isSettled()) {
            current = target
            velocity = 0f
            return false
        }
        return true
    }
}

data class MediaAccentPalette(
    val accentColor: Int = Color.parseColor("#64D2FF"),
    val secondaryColor: Int = Color.parseColor("#30D158"),
    val tintOverlayColor: Int = Color.argb(55, 15, 28, 52),
    val hasArtworkColors: Boolean = false
)

/**
 * Safely derives accent colors from album artwork and draws subtle dynamic
 * visualizer bars without mutating existing view/service state.
 */
object DynamicMediaHelper {

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun extractPalette(artwork: Bitmap?): MediaAccentPalette {
        if (artwork == null || artwork.isRecycled || artwork.width <= 0 || artwork.height <= 0) {
            return MediaAccentPalette()
        }

        return try {
            // Sample a tiny 16x16 grid so it never stalls UI or allocation budgets.
            val sampleW = min(16, artwork.width)
            val sampleH = min(16, artwork.height)
            val stepX = max(1, artwork.width / sampleW)
            val stepY = max(1, artwork.height / sampleH)

            var rSum = 0f
            var gSum = 0f
            var bSum = 0f
            var count = 0

            var bestColor = 0
            var bestScore = -1f

            val hsv = FloatArray(3)
            for (y in 0 until artwork.height step stepY) {
                for (x in 0 until artwork.width step stepX) {
                    val px = artwork.getPixel(x, y)
                    if (Color.alpha(px) < 40) continue
                    rSum += Color.red(px)
                    gSum += Color.green(px)
                    bSum += Color.blue(px)
                    count++

                    Color.colorToHSV(px, hsv)
                    val sat = hsv[1]
                    val valBright = hsv[2]
                    // Prefer vivid, legible colors over near-black or washed-out white.
                    val score = sat * 1.4f + (1f - abs(valBright - 0.72f))
                    if (valBright > 0.22f && score > bestScore) {
                        bestScore = score
                        bestColor = px
                    }
                }
            }

            if (count == 0) return MediaAccentPalette()

            val avgR = (rSum / count).toInt().coerceIn(0, 255)
            val avgG = (gSum / count).toInt().coerceIn(0, 255)
            val avgB = (bSum / count).toInt().coerceIn(0, 255)

            val primary = if (bestScore > 0.25f) {
                ensureReadableOnDark(bestColor)
            } else {
                ensureReadableOnDark(Color.rgb(avgR, avgG, avgB))
            }

            val secondary = shiftHueSlightly(primary, 36f)
            val tintOverlay = Color.argb(
                68,
                (avgR * 0.45f).toInt().coerceIn(8, 90),
                (avgG * 0.45f).toInt().coerceIn(12, 95),
                (avgB * 0.45f).toInt().coerceIn(18, 110)
            )

            MediaAccentPalette(
                accentColor = primary,
                secondaryColor = secondary,
                tintOverlayColor = tintOverlay,
                hasArtworkColors = true
            )
        } catch (_: Exception) {
            MediaAccentPalette()
        }
    }

    fun drawVisualizerBars(
        canvas: Canvas,
        rect: RectF,
        density: Float,
        palette: MediaAccentPalette,
        isPlaying: Boolean,
        phaseSeconds: Float,
        barCount: Int = 5
    ) {
        if (rect.width() <= 0f || rect.height() <= 0f || barCount <= 0) return
        val d = density
        val gap = max(1.5f * d, rect.width() * 0.08f)
        val totalGap = gap * (barCount - 1)
        val barWidth = ((rect.width() - totalGap) / barCount).coerceAtLeast(1.5f * d)
        val maxH = rect.height()
        val minH = max(2.5f * d, maxH * 0.22f)

        val startX = rect.left + (rect.width() - (barWidth * barCount + totalGap)) / 2f
        val bottomY = rect.bottom

        for (i in 0 until barCount) {
            val level = if (isPlaying) {
                val wave = 0.5f + 0.5f * sin((phaseSeconds * 7.5f) + (i * 1.15f))
                val pulse = 0.5f + 0.5f * cos((phaseSeconds * 3.7f) - (i * 0.7f))
                (0.25f + 0.75f * (0.65f * wave + 0.35f * pulse)).coerceIn(0.2f, 1f)
            } else {
                // Calm resting heights when paused so UI still looks intentional.
                val calm = 0.5f + 0.5f * sin(i * (PI.toFloat() / 3f))
                (0.22f + 0.22f * calm)
            }

            val h = minH + (maxH - minH) * level
            val left = startX + i * (barWidth + gap)
            val top = bottomY - h
            barPaint.color = if (i % 2 == 0) palette.accentColor else palette.secondaryColor
            canvas.drawRoundRect(RectF(left, top, left + barWidth, bottomY), barWidth / 2f, barWidth / 2f, barPaint)
        }
    }

    private fun ensureReadableOnDark(color: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        hsv[1] = hsv[1].coerceIn(0.35f, 0.9f)
        hsv[2] = hsv[2].coerceIn(0.65f, 1.0f)
        return Color.HSVToColor(hsv)
    }

    private fun shiftHueSlightly(color: Int, deltaDeg: Float): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        hsv[0] = (hsv[0] + deltaDeg + 360f) % 360f
        hsv[1] = hsv[1].coerceIn(0.35f, 0.85f)
        hsv[2] = hsv[2].coerceIn(0.65f, 1.0f)
        return Color.HSVToColor(hsv)
    }
}
