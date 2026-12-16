package com.tenzo.notch

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class MediaAccentPalette(
    val accentColor: Int = Color.parseColor("#64D2FF"),
    val secondaryColor: Int = Color.parseColor("#30D158"),
    val tintOverlayColor: Int = Color.argb(55, 15, 28, 52),
    val hasArtworkColors: Boolean = false
)

data class DynamicMediaSnapshot(
    val hasActiveMedia: Boolean = false,
    val isPlaying: Boolean = false,
    val title: String = "",
    val artist: String = "",
    val packageName: String = "",
    val artwork: Bitmap? = null,
    val palette: MediaAccentPalette = MediaAccentPalette()
)

class SpringFloat(
    initialValue: Float = 0f,
    var stiffness: Float = 270f,
    var dampingRatio: Float = 0.74f,
    private val epsilon: Float = 0.002f
) {
    var value: Float = initialValue
        private set
    var target: Float = initialValue
        private set
    var velocity: Float = 0f
        private set

    fun snapTo(v: Float) {
        value = v
        target = v
        velocity = 0f
    }

    fun setTarget(newTarget: Float) {
        target = newTarget
    }

    fun isSettled(): Boolean {
        return abs(target - value) <= epsilon && abs(velocity) <= epsilon
    }

    fun step(dtSeconds: Float): Boolean {
        val dt = dtSeconds.coerceIn(0.001f, 0.05f)
        val omega = sqrt(max(1f, stiffness))
        val damping = 2f * dampingRatio * omega

        val displacement = value - target
        val accel = (-stiffness * displacement) - (damping * velocity)

        velocity += accel * dt
        value += velocity * dt

        if (isSettled()) {
            value = target
            velocity = 0f
            return false
        }
        return true
    }
}

object DynamicMediaHelper {

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun extractPalette(artwork: Bitmap?): MediaAccentPalette {
        if (artwork == null || artwork.isRecycled || artwork.width <= 0 || artwork.height <= 0) {
            return MediaAccentPalette()
        }

        return try {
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
                val calm = 0.5f + 0.5f * sin(i * (PI.toFloat() / 3f))
                0.22f + 0.22f * calm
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

class SpringDynamicMediaEngine(
    private val context: Context,
    private val onVisualTick: () -> Unit,
    private val isScreenActive: () -> Boolean
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val density: Float = context.resources.displayMetrics.density

    val expandSpring = SpringFloat(initialValue = 0f, stiffness = 280f, dampingRatio = 0.72f)
    val pageSpring = SpringFloat(initialValue = 0f, stiffness = 310f, dampingRatio = 0.78f)
    val pulseSpring = SpringFloat(initialValue = 0f, stiffness = 220f, dampingRatio = 0.68f)

    private var lastFrameMs: Long = 0L
    private var animLoopRunning: Boolean = false
    private var visualizerPhaseSec: Float = 0f

    private var currentSnapshot: DynamicMediaSnapshot = DynamicMediaSnapshot()
    private var lastArtworkBitmap: Bitmap? = null
    private var cachedPalette: MediaAccentPalette = MediaAccentPalette()

    private val cardTintPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val frameRunnable = object : Runnable {
        override fun run() {
            animLoopRunning = false
            if (!isScreenActive()) {
                lastFrameMs = 0L
                return
            }

            val now = SystemClock.uptimeMillis()
            val dtSec = if (lastFrameMs == 0L) {
                0.016f
            } else {
                ((now - lastFrameMs) / 1000f).coerceIn(0.001f, 0.05f)
            }
            lastFrameMs = now

            val movingExpand = expandSpring.step(dtSec)
            val movingPage = pageSpring.step(dtSec)
            val movingPulse = pulseSpring.step(dtSec)

            val playingVisualizer = currentSnapshot.hasActiveMedia && currentSnapshot.isPlaying
            if (playingVisualizer) {
                visualizerPhaseSec += dtSec
            }

            onVisualTick()

            if (movingExpand || movingPage || movingPulse || playingVisualizer) {
                scheduleNextFrame()
            } else {
                lastFrameMs = 0L
            }
        }
    }

    fun snapshot(): DynamicMediaSnapshot = currentSnapshot

    fun setExpandedTarget(expanded: Boolean) {
        expandSpring.setTarget(if (expanded) 1f else 0f)
        ensureAnimLoop()
    }

    fun setPageIndexTarget(index: Float) {
        pageSpring.setTarget(index)
        ensureAnimLoop()
    }

    fun snapPageIndex(index: Float) {
        pageSpring.snapTo(index)
    }

    fun nudgeInteraction() {
        pulseOnTouch()
    }

    /** One tap: the pulse springs up and comes back down, which the view draws as a short squeeze. */
    fun pulseOnTouch() {
        pulseSpring.setTarget(1f)
        ensureAnimLoop()
        mainHandler.removeCallbacks(pulseReleaseRunnable)
        mainHandler.postDelayed(pulseReleaseRunnable, 140L)
    }

    private val pulseReleaseRunnable = Runnable {
        pulseSpring.setTarget(0f)
        ensureAnimLoop()
    }

    fun onScreenStateChanged(active: Boolean) {
        if (active) {
            syncActiveMediaSafe()
            ensureAnimLoop()
        } else {
            lastFrameMs = 0L
            mainHandler.removeCallbacks(frameRunnable)
            animLoopRunning = false
        }
    }

    fun syncActiveMediaSafe() {
        try {
            val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
                ?: return
            val listenerComponent = ComponentName(context, NotchNotificationListenerService::class.java)
            val controllers: List<MediaController> = try {
                manager.getActiveSessions(listenerComponent)
            } catch (_: SecurityException) {
                emptyList()
            }

            val activeController = controllers.firstOrNull { ctrl ->
                val state = ctrl.playbackState?.state
                state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING
            } ?: controllers.firstOrNull()

            if (activeController == null) {
                if (currentSnapshot.hasActiveMedia) {
                    currentSnapshot = DynamicMediaSnapshot(palette = cachedPalette)
                    onVisualTick()
                }
                return
            }

            val stateCode = activeController.playbackState?.state ?: PlaybackState.STATE_NONE
            val playing = stateCode == PlaybackState.STATE_PLAYING || stateCode == PlaybackState.STATE_BUFFERING
            val meta = activeController.metadata
            val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
            val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
                ?: ""
            val art = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)

            val palette = resolvePalette(art)
            currentSnapshot = DynamicMediaSnapshot(
                hasActiveMedia = title.isNotBlank() || artist.isNotBlank() || art != null || playing,
                isPlaying = playing,
                title = title,
                artist = artist,
                packageName = activeController.packageName.orEmpty(),
                artwork = art,
                palette = palette
            )
            if (playing) {
                ensureAnimLoop()
            } else {
                onVisualTick()
            }
        } catch (_: Exception) {
        }
    }

    fun updateMediaFromBitmap(
        title: String,
        artist: String = "",
        isPlaying: Boolean = true,
        artwork: Bitmap? = null
    ) {
        val palette = resolvePalette(artwork)
        currentSnapshot = DynamicMediaSnapshot(
            hasActiveMedia = true,
            isPlaying = isPlaying,
            title = title,
            artist = artist,
            artwork = artwork,
            palette = palette
        )
        ensureAnimLoop()
    }

    fun clearMediaState() {
        if (currentSnapshot.hasActiveMedia) {
            currentSnapshot = DynamicMediaSnapshot(palette = cachedPalette)
            onVisualTick()
        }
    }

    fun drawDynamicTint(canvas: Canvas, rect: RectF, radiusDp: Float = 13f) {
        val snap = currentSnapshot
        if (!snap.hasActiveMedia || !snap.palette.hasArtworkColors) return
        cardTintPaint.color = snap.palette.tintOverlayColor
        canvas.drawRoundRect(rect, radiusDp * density, radiusDp * density, cardTintPaint)
    }

    fun drawMediaEqualizer(canvas: Canvas, rect: RectF, barCount: Int = 5) {
        val snap = currentSnapshot
        if (!snap.hasActiveMedia) return
        DynamicMediaHelper.drawVisualizerBars(
            canvas = canvas,
            rect = rect,
            density = density,
            palette = snap.palette,
            isPlaying = snap.isPlaying,
            phaseSeconds = visualizerPhaseSec,
            barCount = barCount
        )
    }

    fun shutdown() {
        mainHandler.removeCallbacks(frameRunnable)
        mainHandler.removeCallbacks(pulseReleaseRunnable)
        animLoopRunning = false
        lastArtworkBitmap = null
        currentSnapshot = DynamicMediaSnapshot()
    }

    private fun resolvePalette(artwork: Bitmap?): MediaAccentPalette {
        if (artwork == null || artwork.isRecycled) {
            return MediaAccentPalette()
        }
        if (artwork === lastArtworkBitmap) {
            return cachedPalette
        }
        lastArtworkBitmap = artwork
        cachedPalette = DynamicMediaHelper.extractPalette(artwork)
        return cachedPalette
    }

    private fun ensureAnimLoop() {
        if (!isScreenActive()) return
        if (!animLoopRunning) {
            scheduleNextFrame()
        }
    }

    private fun scheduleNextFrame() {
        if (animLoopRunning) return
        animLoopRunning = true
        mainHandler.postDelayed(frameRunnable, 16L)
    }

    @Suppress("DEPRECATION")
    fun isLowRamDevice(): Boolean {
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            am?.isLowRamDevice == true
        } catch (_: Exception) {
            false
        }
    }
}
