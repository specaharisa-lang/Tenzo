package com.tenzo.notch

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.session.MediaController
import android.os.SystemClock
import android.telephony.TelephonyManager
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

private data class DriftingCloud(
    var xRatio: Float,
    val yRatio: Float,
    val scale: Float,
    val dir: Float,
    val speed: Float,
    val stormTone: Boolean
)

private data class WindRibbon(
    var phaseOffset: Float,
    val yRatio: Float,
    val amp: Float,
    val speed: Float,
    val alpha: Int,
    val strokeW: Float
)

class AnimatedNotchWeatherView(
    context: Context,
    private val onRequestRefresh: (() -> Unit)? = null
) : View(context) {

    private val prefs = context.getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
    private var notchStyle = 0
    private var notchWidth = 580f
    private var notchHeight = 114f
    private var isExpanded = false
    private var isScreenActive = true
    private var statusNote: String? = null
    private var frameAnimator: ValueAnimator? = null
    private var battery = BatteryTelemetry()
    private var mediaState = MediaState()
    private var activeMediaController: MediaController? = null
    private var peekAlert: PeekAlert? = null
    private val shownNotificationSignatures = HashMap<String, Long>()
    private var callState: Int = TelephonyManager.CALL_STATE_IDLE
    private var callStartMs: Long? = null

    private val compactPageCount: Int get() = if (sports.hasFollowedMatch()) 3 else 2
    private var compactPageIndex = 0
    private val swipeMinPx = ViewConfiguration.get(context).scaledTouchSlop * 3
    private var lastGoalTestMs = prefs.getLong("goal_test_ms", 0L)
    private var lastLightningMs = 0L
    private var shootingStarStartMs = 0L
    private var nextShootingStarMs = 0L
    private val dayFormatter = SimpleDateFormat("EEE", Locale.ENGLISH)
    private val dateFormatter = SimpleDateFormat("d MMM", Locale.ENGLISH)

    private val nightStars: List<NightStar> by lazy {
        val rnd = Random(20261212)
        val palette = intArrayOf(
            Color.WHITE,
            Color.parseColor("#BFD9FF"),
            Color.parseColor("#FFF4D6"),
            Color.parseColor("#FFD59A"),
            Color.parseColor("#FFB4A2")
        )
        List(22) { i ->
            NightStar(
                xRatio = rnd.nextFloat(),
                yRatio = rnd.nextFloat(),
                radius = 0.75f + rnd.nextFloat() * 1.4f,
                color = palette[i % palette.size],
                phase = rnd.nextFloat() * 6.28f
            )
        }
    }

    private val moonCraters: List<MoonCrater> = listOf(
        MoonCrater(18f, 0.30f, 0.20f, true),
        MoonCrater(72f, 0.58f, 0.13f, false),
        MoonCrater(128f, 0.36f, 0.27f, true),
        MoonCrater(196f, 0.62f, 0.11f, false),
        MoonCrater(246f, 0.28f, 0.17f, true),
        MoonCrater(305f, 0.52f, 0.15f, false),
        MoonCrater(344f, 0.74f, 0.09f, true)
    )

    private data class NightStar(
        val xRatio: Float,
        val yRatio: Float,
        val radius: Float,
        val color: Int,
        val phase: Float
    )

    private data class MoonCrater(
        val angleDeg: Float,
        val distRatio: Float,
        val sizeRatio: Float,
        val darkSpot: Boolean
    )

    private var cardTabIndex = 0
    private var tipIndex = 0
    private var dailyPageOffset = 0

    private val tabOverviewRect = RectF()
    private val tabDailyRect = RectF()
    private val tabRadarTipsRect = RectF()
    private val tabPlacesRect = RectF()
    private val tipBoxRect = RectF()
    private val locationChipRects = ArrayList<Pair<RectF, QuickLocationItem>>()

    private var downRawX = 0f
    private var downRawY = 0f
    private val touchSlopPx = ViewConfiguration.get(context).scaledTouchSlop.coerceAtLeast(24)

    private var isScrubbingTimeline = false
    private var scrubTargetMs = 0L
    private var manualSeekGraceUntilElapsedMs = 0L

    private var prevBtnRect = RectF()
    private var playBtnRect = RectF()
    private var nextBtnRect = RectF()
    private var seekBarRect = RectF()
    private var iconSpinAngle = 0f

    private val clearSurfacePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(72, 14, 20, 30)
        style = Paint.Style.FILL
    }
    private val expandedClearCardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(228, 10, 14, 22)
        style = Paint.Style.FILL
    }
    private val earpieceSlotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(135, 30, 34, 42)
        style = Paint.Style.FILL
    }
    private val borderOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(130, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1.6f
    }
    private val batteryEdgeGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val weatherParticlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val windRibbonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val tempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setShadowLayer(8f, 0f, 2f, Color.argb(225, 0, 0, 0))
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.RIGHT
        setShadowLayer(8f, 0f, 2f, Color.argb(225, 0, 0, 0))
    }
    private val equalizerBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val bgArtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        isFilterBitmap = true
    }

    private val particles = ArrayList<Particle>()
    private val driftingClouds = ArrayList<DriftingCloud>()
    private val windRibbons = ArrayList<WindRibbon>()
    private val clipPath = Path()
    private var animPhase = 0f
    private var lightningFlashAlpha = 0

    private var snapshot = WeatherSnapshot(
        areaAndCity = "GPS Area Talash Ho Raha Hai...",
        condition = "sunny",
        tempC = 25.0,
        feelsLikeC = 26.0,
        highC = 28.0,
        lowC = 17.0,
        humidity = 54,
        windKmh = 12.0,
        windGustKmh = 18.0,
        pressureHpa = 1013.0,
        dewPointC = 15.0,
        visibilityKm = 10.0,
        uvIndex = 4.0,
        precipChance = 10,
        precipSumMm = 0.0,
        aqiUs = 42,
        isDay = true,
        isGoldenHour = false,
        lunarAgeDays = 1.4,
        moonPhaseName = "Day 2 • Waxing Crescent",
        nowcastSummary = "Agle 60 min khushk (10%)",
        alerts = emptyList(),
        hourly = listOf(
            HourlySlot("Now", 25.0, "sunny", 10),
            HourlySlot("+1h", 26.0, "sunny", 10),
            HourlySlot("+2h", 25.0, "partly_cloudy", 15),
            HourlySlot("+3h", 23.0, "clouds", 20),
            HourlySlot("+4h", 21.0, "night_clear", 5),
            HourlySlot("+5h", 19.0, "night_clear", 5)
        ),
        minutely = emptyList(),
        dailyForecast = emptyList(),
        isFromOfflineCache = false
    )

    private val sports = SportsLive(
        context,
        {
            syncSportsPages()
            requestLayout()
            invalidate()
        },
        {
            compactPageIndex = 1
            autoSportsSwitch = true
        },
        { isScreenActive }
    )
    private val tabMatchRect = RectF()
    private var lastBannerState = false
    private var autoSportsSwitch = false
    private val settingsBtnRect = RectF()

    init {
        initWindRibbons()
        loadPrefsAndUpdate()
        startAnimatorLoop()
        sports.refresh()
        syncSportsPages()
    }

    private fun syncSportsPages() {
        if (!sports.hasFollowedMatch()) {
            if (compactPageIndex >= compactPageCount) {
                compactPageIndex = 0
            }
            if (cardTabIndex == 4) {
                cardTabIndex = 0
            }
        }
    }

    private fun startAnimatorLoop() {
        if (frameAnimator != null) return
        frameAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 16
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                if (!isAttachedToWindow || !isScreenActive) return@addUpdateListener
                animPhase += 0.016f
                if (animPhase > 628f) animPhase = 0f
                if (mediaState.active && mediaState.isPlaying) {
                    iconSpinAngle = (iconSpinAngle + 2.4f) % 360f
                }
                updateCloudsMotion()
                updateWindRibbons()
                updateNaturalParticles()
                invalidate()
            }
            start()
        }
    }

    fun setScreenActive(active: Boolean) {
        isScreenActive = active
        if (!active) {
            frameAnimator?.pause()
        } else {
            if (frameAnimator == null) {
                startAnimatorLoop()
            } else if (frameAnimator?.isPaused == true) {
                frameAnimator?.resume()
            }
            invalidate()
        }
    }

    fun stopAnimator() {
        frameAnimator?.cancel()
        frameAnimator = null
        sports.shutdown()
    }

    fun applyMediaState(state: MediaState, controller: MediaController? = null) {
        val nowElapsed = SystemClock.elapsedRealtime()
        val prev = mediaState
        val trackChanged = prev.title != state.title || prev.artist != state.artist || prev.packageName != state.packageName

        if (isScrubbingTimeline) {
            mediaState = state.copy(
                positionMs = scrubTargetMs,
                syncedAtElapsedMs = nowElapsed
            )
            activeMediaController = if (state.active) controller else null
            return
        }

        if (!trackChanged && nowElapsed < manualSeekGraceUntilElapsedMs) {
            mediaState = state.copy(
                positionMs = prev.positionMs,
                syncedAtElapsedMs = prev.syncedAtElapsedMs,
                playbackSpeed = if (state.isPlaying) 1.0f else 0.0f
            )
            activeMediaController = if (state.active) controller else null
            invalidate()
            return
        }

        mediaState = if (trackChanged && state.durationMs > 0L && state.positionMs >= state.durationMs) {
            state.copy(positionMs = 0L, syncedAtElapsedMs = nowElapsed)
        } else {
            state
        }
        activeMediaController = if (state.active) controller else null
        invalidate()
    }

    private fun computeLivePositionMs(): Long {
        if (!mediaState.active) return 0L
        if (isScrubbingTimeline) {
            return if (mediaState.durationMs > 0L) {
                scrubTargetMs.coerceIn(0L, mediaState.durationMs)
            } else {
                scrubTargetMs.coerceAtLeast(0L)
            }
        }
        val basePos = mediaState.positionMs.coerceAtLeast(0L)
        val livePos = if (mediaState.isPlaying && mediaState.syncedAtElapsedMs > 0L) {
            val elapsed = (SystemClock.elapsedRealtime() - mediaState.syncedAtElapsedMs).coerceAtLeast(0L)
            basePos + (elapsed * mediaState.playbackSpeed).toLong()
        } else {
            basePos
        }
        return if (mediaState.durationMs > 0L) {
            livePos.coerceIn(0L, mediaState.durationMs)
        } else {
            livePos.coerceAtLeast(0L)
        }
    }

    private fun xToSeekPositionMs(touchX: Float): Long {
        if (mediaState.durationMs <= 0L || seekBarRect.width() <= 1f) return 0L
        val ratio = ((touchX - seekBarRect.left) / seekBarRect.width()).coerceIn(0f, 1f)
        return (ratio * mediaState.durationMs).toLong()
    }

    private fun commitSeekPosition(targetMs: Long) {
        val clamped = if (mediaState.durationMs > 0L) targetMs.coerceIn(0L, mediaState.durationMs) else targetMs.coerceAtLeast(0L)
        val nowElapsed = SystemClock.elapsedRealtime()
        activeMediaController?.transportControls?.seekTo(clamped)
        manualSeekGraceUntilElapsedMs = nowElapsed + 1200L
        mediaState = mediaState.copy(
            positionMs = clamped,
            syncedAtElapsedMs = nowElapsed
        )
        invalidate()
    }

    fun updateCallState(state: Int, startMs: Long?) {
        callState = state
        callStartMs = startMs
        invalidate()
    }

    fun showPeekAlertOnce(alert: PeekAlert) {
        val now = System.currentTimeMillis()
        val lastShownAt = shownNotificationSignatures[alert.signature] ?: 0L
        if (now - lastShownAt < 180_000L) {
            return
        }
        shownNotificationSignatures[alert.signature] = now
        if (shownNotificationSignatures.size > 150) {
            val cutoff = now - 600_000L
            shownNotificationSignatures.entries.removeAll { it.value < cutoff }
        }

        val prev = peekAlert
        peekAlert = alert
        if (prev == null && !isExpanded) {
            requestLayout()
        }
        invalidate()
    }

    private fun formatCallDuration(): String {
        val start = callStartMs ?: return "In Call"
        val elapsedSec = ((System.currentTimeMillis() - start) / 1000L).coerceAtLeast(0L)
        val mins = elapsedSec / 60L
        val secs = elapsedSec % 60L
        return String.format(Locale.US, "%02d:%02d", mins, secs)
    }

    private fun resolveSyncedAccentColor(): Int {
        val pkg = mediaState.packageName.lowercase(Locale.US)
        return when {
            pkg.contains("spotify") -> Color.parseColor("#1DB954")
            pkg.contains("youtube") || pkg.contains("ytmusic") -> Color.parseColor("#FF2D55")
            pkg.contains("soundcloud") -> Color.parseColor("#FF5500")
            pkg.contains("apple") -> Color.parseColor("#FA233B")
            else -> Color.parseColor("#32D74B")
        }
    }

    private fun initWindRibbons() {
        windRibbons.clear()
        windRibbons.add(WindRibbon(0.0f, 0.28f, 5.0f, 0.018f, 200, 2.6f))
        windRibbons.add(WindRibbon(1.7f, 0.50f, 6.5f, 0.022f, 240, 3.0f))
        windRibbons.add(WindRibbon(3.4f, 0.72f, 4.5f, 0.015f, 185, 2.4f))
        windRibbons.add(WindRibbon(4.9f, 0.38f, 5.5f, 0.020f, 210, 2.6f))
    }

    private fun rebuildCloudDeck(cond: String) {
        driftingClouds.clear()
        val storm = cond == "thunder"
        when (cond) {
            "grey_sky" -> {
                for (i in 0 until 9) {
                    val yRatio = 0.14f + (i * 0.09f)
                    val xRatio = ((i * 0.23f) % 1.25f) - 0.12f
                    val dir = if (i % 2 == 0) +1f else -1f
                    driftingClouds.add(
                        DriftingCloud(
                            xRatio = xRatio,
                            yRatio = yRatio,
                            scale = 1.15f + (i % 3) * 0.12f,
                            dir = dir,
                            speed = 0.0011f + (i * 0.00015f),
                            stormTone = false
                        )
                    )
                }
            }
            "clouds", "thunder" -> {
                driftingClouds.add(DriftingCloud(-0.12f, 0.44f, 1.24f, +1f, 0.0018f, storm))
                driftingClouds.add(DriftingCloud(0.32f, 0.58f, 1.32f, -1f, 0.0014f, storm))
                driftingClouds.add(DriftingCloud(0.72f, 0.38f, 1.16f, +1f, 0.0016f, storm))
                driftingClouds.add(DriftingCloud(1.10f, 0.52f, 1.26f, -1f, 0.0019f, storm))
                driftingClouds.add(DriftingCloud(0.18f, 0.28f, 1.02f, -1f, 0.0012f, storm))
            }
            "partly_cloudy" -> {
                driftingClouds.add(DriftingCloud(-0.08f, 0.56f, 1.12f, +1f, 0.0016f, false))
                driftingClouds.add(DriftingCloud(0.86f, 0.45f, 1.18f, -1f, 0.0014f, false))
                driftingClouds.add(DriftingCloud(0.46f, 0.66f, 1.04f, +1f, 0.0012f, false))
            }
            "rain", "drizzle", "snow", "hail" -> {
                driftingClouds.add(DriftingCloud(0.15f, 0.32f, 1.05f, +1f, 0.0015f, storm))
                driftingClouds.add(DriftingCloud(0.65f, 0.34f, 1.10f, -1f, 0.0013f, storm))
            }
            "fog", "mist" -> {
            }
            else -> {
                driftingClouds.add(DriftingCloud(0.15f, 0.42f, 0.96f, +1f, 0.0013f, false))
                driftingClouds.add(DriftingCloud(0.85f, 0.48f, 0.94f, -1f, 0.0012f, false))
            }
        }
    }

    fun loadPrefsAndUpdate() {
        checkGoalTestPref()
        sports.refresh()
        syncSportsPages()
        val density = resources.displayMetrics.density
        val prevW = notchWidth
        val prevH = notchHeight
        notchStyle = prefs.getInt("notch_style", 0)
        notchWidth = (prefs.getInt("notch_width", 225).coerceIn(130, 340)) * density
        notchHeight = (prefs.getInt("notch_height", 44).coerceIn(30, 72)) * density
        if (!prefs.getBoolean("smart_peek_enabled", true)) {
            peekAlert = null
        }
        particles.clear()
        rebuildCloudDeck(activeWeatherCondition())
        if (prevW != notchWidth || prevH != notchHeight) {
            requestLayout()
        }
        invalidate()
    }

    fun applyBatteryTelemetry(newBattery: BatteryTelemetry) {
        battery = newBattery
        invalidate()
    }

    fun applyWeatherSnapshot(newSnap: WeatherSnapshot) {
        snapshot = newSnap
        statusNote = null
        particles.clear()
        rebuildCloudDeck(activeWeatherCondition())
        invalidate()
    }

    fun setStatusNote(note: String) {
        statusNote = note
        invalidate()
    }

    private fun activeWeatherCondition(): String {
        val forced = (prefs.getString("forced_weather", "") ?: "").lowercase(Locale.US)
        return when {
            forced.isEmpty() -> {
                if (snapshot.condition == "sunny" && snapshot.isGoldenHour) "golden_hour" else snapshot.condition
            }
            forced == "clear" -> if (snapshot.isGoldenHour) "golden_hour" else "sunny"
            forced == "thunderstorm" -> "thunder"
            forced == "dusty" -> "dust"
            else -> forced
        }
    }

    private fun isGoldenHourActive(): Boolean {
        val cond = activeWeatherCondition()
        return cond == "golden_hour" || (cond == "sunny" && snapshot.isGoldenHour)
    }

    private fun formatTemp(tempC: Double): String {
        val useF = prefs.getBoolean("use_fahrenheit", false)
        val value = if (useF) (tempC * 9.0 / 5.0) + 32.0 else tempC
        return "${value.toInt()}°"
    }

    private fun buildActionableTips(): List<String> {
        val tips = ArrayList<String>()
        if (snapshot.alerts.isNotEmpty()) {
            val topAlert = snapshot.alerts.first()
            when (topAlert.code) {
                "FLOOD" -> tips.add("Mashwara: Nishibi raaston aur pani bharay ilaqon se bachen.")
                "SLIDE" -> tips.add("Mashwara: Pahari dhalanon aur raat ke safar mein ehtiyat karen.")
                "STORM" -> tips.add("Mashwara: Bijli chamakte waqt khuli jagah aur darakhton se door rahen.")
                "HEAT", "WARM" -> tips.add("Mashwara: Pani zyada piyen aur tez dhoop se bachne ki koshish karen.")
                "WIND" -> tips.add("Mashwara: Tez hawa mein khuli cheezein sambhalen aur ehtiyat se chalayen.")
                else -> tips.add("Mashwara: ${topAlert.title} — ${topAlert.detail}")
            }
        }
        tips.add("Nowcast: ${snapshot.nowcastSummary}")
        tips.add("Press ${snapshot.pressureHpa.toInt()} hPa • Dew ${formatTemp(snapshot.dewPointC)} • Vis ${String.format(Locale.US, "%.1f", snapshot.visibilityKm)} km")
        tips.add("Gusts ${snapshot.windGustKmh.toInt()} km/h • UV ${snapshot.uvIndex.toInt()} • ${snapshot.moonPhaseName}")
        return tips
    }

    private fun buildQuickLocations(): List<QuickLocationItem> {
        val list = ArrayList<QuickLocationItem>()
        val gpsLat = prefs.getFloat("gps_cached_lat", 0f).toDouble()
        val gpsLon = prefs.getFloat("gps_cached_lon", 0f).toDouble()
        val gpsLabel = prefs.getString("detected_location_label", "Current GPS") ?: "Current GPS"
        if (gpsLat != 0.0 || gpsLon != 0.0) {
            list.add(QuickLocationItem("GPS: ${gpsLabel.take(14)}", gpsLat, gpsLon, isCurrentGps = true))
        }
        list.add(QuickLocationItem("Karachi", 24.8607, 67.0011))
        list.add(QuickLocationItem("Islamabad", 33.6844, 73.0479))
        list.add(QuickLocationItem("Nathia Gali", 34.0736, 73.3834))
        list.add(QuickLocationItem("Muzaffarabad", 34.3700, 73.4711))
        list.add(QuickLocationItem("Lahore", 31.5204, 74.3587))
        return list.take(6)
    }

    private fun selectQuickLocation(item: QuickLocationItem) {
        if (item.isCurrentGps) {
            prefs.edit()
                .remove("quick_loc_name")
                .remove("quick_loc_lat")
                .remove("quick_loc_lon")
                .apply()
        } else {
            prefs.edit()
                .putString("quick_loc_name", item.label)
                .putFloat("quick_loc_lat", item.lat.toFloat())
                .putFloat("quick_loc_lon", item.lon.toFloat())
                .apply()
        }
        setStatusNote("${item.label} load ho raha hai...")
        onRequestRefresh?.invoke()
        invalidate()
    }

    private fun resolveEdgeGlowColor(): Int? {
        if (!prefs.getBoolean("battery_edge_glow", true)) return null
        val pulse = 0.72f + 0.28f * sin(animPhase * 3.0f)
        return when {
            battery.isCharging -> {
                val alpha = (235 * pulse).toInt().coerceIn(95, 255)
                Color.argb(alpha, 48, 209, 88)
            }
            battery.percentage <= 20 -> {
                val alpha = (235 * pulse).toInt().coerceIn(95, 255)
                Color.argb(alpha, 255, 59, 48)
            }
            else -> null
        }
    }

    private fun drawBatteryEdgeGlow(canvas: Canvas, rect: RectF, radius: Float, isClassicNotch: Boolean) {
        val glowColor = resolveEdgeGlowColor() ?: return
        val outerAlpha = (Color.alpha(glowColor) * 0.42f).toInt().coerceIn(25, 160)

        batteryEdgeGlowPaint.color = Color.argb(outerAlpha, Color.red(glowColor), Color.green(glowColor), Color.blue(glowColor))
        batteryEdgeGlowPaint.strokeWidth = 7.5f
        if (isClassicNotch) {
            canvas.drawPath(clipPath, batteryEdgeGlowPaint)
        } else {
            canvas.drawRoundRect(rect, radius, radius, batteryEdgeGlowPaint)
        }

        batteryEdgeGlowPaint.color = glowColor
        batteryEdgeGlowPaint.strokeWidth = 3.2f
        if (isClassicNotch) {
            canvas.drawPath(clipPath, batteryEdgeGlowPaint)
        } else {
            canvas.drawRoundRect(rect, radius, radius, batteryEdgeGlowPaint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val tx = event.x
        val ty = event.y

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY

                if (isExpanded && mediaState.active && mediaState.durationMs > 0L && seekBarRect.contains(tx, ty)) {
                    isScrubbingTimeline = true
                    scrubTargetMs = xToSeekPositionMs(tx)
                    parent?.requestDisallowInterceptTouchEvent(true)
                    invalidate()
                    return true
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (isScrubbingTimeline) {
                    scrubTargetMs = xToSeekPositionMs(tx)
                    invalidate()
                    return true
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (isScrubbingTimeline) {
                    val target = scrubTargetMs
                    isScrubbingTimeline = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    commitSeekPosition(target)
                    return true
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (isScrubbingTimeline) {
                    val target = xToSeekPositionMs(tx)
                    isScrubbingTimeline = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    commitSeekPosition(target)
                    return true
                }

                val rawDx = event.rawX - downRawX
                val dx = abs(rawDx)
                val dy = abs(event.rawY - downRawY)
                if (!isExpanded && dx >= swipeMinPx.toFloat() && dx > dy * 1.6f) {
                    compactPageIndex = if (rawDx < 0f) {
                        (compactPageIndex + 1) % compactPageCount
                    } else {
                        (compactPageIndex + compactPageCount - 1) % compactPageCount
                    }
                    invalidate()
                    return true
                }
                if (dx <= touchSlopPx && dy <= touchSlopPx) {
                    if (isExpanded) {
                        when {
                            settingsBtnRect.contains(tx, ty) -> {
                                openSettingsApp()
                                return true
                            }
                            tabOverviewRect.contains(tx, ty) -> {
                                cardTabIndex = 0
                                invalidate()
                                return true
                            }
                            tabDailyRect.contains(tx, ty) -> {
                                if (cardTabIndex == 1 && snapshot.dailyForecast.size > 6) {
                                    dailyPageOffset = if (dailyPageOffset == 0) 6 else 0
                                } else {
                                    cardTabIndex = 1
                                    dailyPageOffset = 0
                                }
                                invalidate()
                                return true
                            }
                            tabRadarTipsRect.contains(tx, ty) -> {
                                cardTabIndex = 2
                                invalidate()
                                return true
                            }
                            tabPlacesRect.contains(tx, ty) -> {
                                cardTabIndex = 3
                                invalidate()
                                return true
                            }
                            tabMatchRect.contains(tx, ty) && sports.hasFollowedMatch() -> {
                                cardTabIndex = 4
                                invalidate()
                                return true
                            }
                            tipBoxRect.contains(tx, ty) -> {
                                tipIndex++
                                invalidate()
                                return true
                            }
                        }

                        locationChipRects.firstOrNull { it.first.contains(tx, ty) }?.let {
                            selectQuickLocation(it.second)
                            return true
                        }
                    }

                    if (isExpanded && mediaState.active) {
                        val ctrl = activeMediaController
                        val tc = ctrl?.transportControls
                        if (tc != null) {
                            when {
                                prevBtnRect.contains(tx, ty) -> {
                                    tc.skipToPrevious()
                                    manualSeekGraceUntilElapsedMs = SystemClock.elapsedRealtime() + 800L
                                    mediaState = mediaState.copy(positionMs = 0L, syncedAtElapsedMs = SystemClock.elapsedRealtime())
                                    invalidate()
                                    return true
                                }
                                playBtnRect.contains(tx, ty) -> {
                                    val nowPos = computeLivePositionMs()
                                    if (mediaState.isPlaying) {
                                        tc.pause()
                                        mediaState = mediaState.copy(
                                            isPlaying = false,
                                            playbackSpeed = 0f,
                                            positionMs = nowPos,
                                            syncedAtElapsedMs = SystemClock.elapsedRealtime()
                                        )
                                    } else {
                                        tc.play()
                                        mediaState = mediaState.copy(
                                            isPlaying = true,
                                            playbackSpeed = 1.0f,
                                            positionMs = nowPos,
                                            syncedAtElapsedMs = SystemClock.elapsedRealtime()
                                        )
                                    }
                                    invalidate()
                                    return true
                                }
                                nextBtnRect.contains(tx, ty) -> {
                                    tc.skipToNext()
                                    manualSeekGraceUntilElapsedMs = SystemClock.elapsedRealtime() + 800L
                                    mediaState = mediaState.copy(positionMs = 0L, syncedAtElapsedMs = SystemClock.elapsedRealtime())
                                    invalidate()
                                    return true
                                }
                                seekBarRect.contains(tx, ty) && mediaState.durationMs > 0L -> {
                                    commitSeekPosition(xToSeekPositionMs(tx))
                                    return true
                                }
                            }
                        }
                    }
                    if (peekAlert != null) {
                        peekAlert = null
                        requestLayout()
                        invalidate()
                        return true
                    }
                    isExpanded = !isExpanded
                    if (isExpanded && sports.hasFollowedMatch() && !(prefs.getBoolean("media_pill_enabled", true) && mediaState.active)) {
                        cardTabIndex = 4
                    } else if (cardTabIndex == 4 && !sports.hasFollowedMatch()) {
                        cardTabIndex = 0
                    }
                    particles.clear()
                    requestLayout()
                    invalidate()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun drawExpandedMediaBackground(canvas: Canvas, rect: RectF) {
        if (!isExpanded || !prefs.getBoolean("media_pill_enabled", true) || !mediaState.active) return

        val art = mediaState.artwork
        if (art != null && !art.isRecycled) {
            val scale = maxOf(rect.width() / art.width.coerceAtLeast(1), rect.height() / art.height.coerceAtLeast(1))
            val drawW = art.width * scale
            val drawH = art.height * scale
            val dstRect = RectF(
                rect.centerX() - drawW / 2f,
                rect.centerY() - drawH / 2f,
                rect.centerX() + drawW / 2f,
                rect.centerY() + drawH / 2f
            )
            bgArtPaint.alpha = 92
            canvas.drawBitmap(art, Rect(0, 0, art.width, art.height), dstRect, bgArtPaint)

            val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    rect.left,
                    rect.top,
                    rect.left,
                    rect.bottom,
                    intArrayOf(
                        Color.argb(145, 10, 14, 22),
                        Color.argb(165, 12, 16, 26),
                        Color.argb(210, 8, 11, 18)
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(rect, scrimPaint)
        } else {
            val accent = resolveSyncedAccentColor()
            val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    rect.right - rect.width() * 0.22f,
                    rect.centerY(),
                    rect.width() * 0.55f,
                    intArrayOf(
                        Color.argb(90, Color.red(accent), Color.green(accent), Color.blue(accent)),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(rect, glowPaint)

            val icon = mediaState.appIcon
            if (icon != null && !icon.isRecycled) {
                bgArtPaint.alpha = 56
                val side = minOf(rect.width(), rect.height()) * 0.54f
                val bgIconRect = RectF(
                    rect.right - side - 26f,
                    rect.centerY() - side / 2f,
                    rect.right - 26f,
                    rect.centerY() + side / 2f
                )
                canvas.drawBitmap(icon, Rect(0, 0, icon.width, icon.height), bgIconRect, bgArtPaint)
            }
        }
        bgArtPaint.alpha = 255
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val rect = RectF(0f, 0f, w, h)
        val basePaint = if (isExpanded) expandedClearCardPaint else clearSurfacePaint

        clipPath.reset()
        when (notchStyle) {
            1 -> {
                val r = minOf(50f, h * 0.45f)
                clipPath.moveTo(0f, 0f)
                clipPath.lineTo(w, 0f)
                clipPath.lineTo(w, h - r)
                clipPath.quadTo(w, h, w - r, h)
                clipPath.lineTo(r, h)
                clipPath.quadTo(0f, h, 0f, h - r)
                clipPath.close()

                canvas.drawPath(clipPath, basePaint)
                drawIphoneEarpiece(canvas, w)
                canvas.save()
                canvas.clipPath(clipPath)
                drawSeamlessAtmosphere(canvas, rect)
                drawExpandedMediaBackground(canvas, rect)
                drawWeatherLayerForPage(canvas, rect)
                drawNaturalGlassFinish(canvas, rect, r, isClassicNotch = true)
                canvas.restore()
                drawBatteryEdgeGlow(canvas, rect, r, isClassicNotch = true)
            }
            2 -> {
                val gap = 14f
                val orbSize = minOf(h, 96f)
                val mainW = (w - orbSize - gap).coerceAtLeast(h)
                val mainRect = RectF(0f, 0f, mainW, h)
                val orbRect = RectF(mainW + gap, 0f, w, orbSize)

                canvas.drawRoundRect(mainRect, h / 2f, h / 2f, basePaint)
                canvas.drawRoundRect(mainRect, h / 2f, h / 2f, borderOutlinePaint)
                canvas.drawRoundRect(orbRect, orbSize / 2f, orbSize / 2f, basePaint)
                canvas.drawRoundRect(orbRect, orbSize / 2f, orbSize / 2f, borderOutlinePaint)

                clipPath.addRoundRect(mainRect, h / 2f, h / 2f, Path.Direction.CW)
                canvas.save()
                canvas.clipPath(clipPath)
                drawSeamlessAtmosphere(canvas, mainRect)
                drawExpandedMediaBackground(canvas, mainRect)
                drawWeatherLayerForPage(canvas, mainRect)
                drawNaturalGlassFinish(canvas, mainRect, h / 2f, isClassicNotch = false)
                canvas.restore()
                drawBatteryEdgeGlow(canvas, mainRect, h / 2f, isClassicNotch = false)
            }
            3 -> {
                val capW = if (isExpanded) w else w * 0.84f
                val capRect = RectF((w - capW) / 2f, 0f, (w + capW) / 2f, h)
                clipPath.addRoundRect(capRect, h / 2f, h / 2f, Path.Direction.CW)

                canvas.drawPath(clipPath, basePaint)
                canvas.save()
                canvas.clipPath(clipPath)
                drawSeamlessAtmosphere(canvas, capRect)
                drawExpandedMediaBackground(canvas, capRect)
                drawWeatherLayerForPage(canvas, capRect)
                drawNaturalGlassFinish(canvas, capRect, h / 2f, isClassicNotch = false)
                canvas.restore()
                canvas.drawRoundRect(capRect, h / 2f, h / 2f, borderOutlinePaint)
                drawBatteryEdgeGlow(canvas, capRect, h / 2f, isClassicNotch = false)
            }
            else -> {
                val r = if (isExpanded) 52f else h / 2f
                clipPath.addRoundRect(rect, r, r, Path.Direction.CW)

                canvas.drawPath(clipPath, basePaint)
                canvas.save()
                canvas.clipPath(clipPath)
                drawSeamlessAtmosphere(canvas, rect)
                drawExpandedMediaBackground(canvas, rect)
                drawWeatherLayerForPage(canvas, rect)
                drawNaturalGlassFinish(canvas, rect, r, isClassicNotch = false)
                canvas.restore()
                canvas.drawRoundRect(rect, r, r, borderOutlinePaint)
                drawBatteryEdgeGlow(canvas, rect, r, isClassicNotch = false)
            }
        }

        val currentPeek = peekAlert
        if (!isExpanded && currentPeek != null && prefs.getBoolean("smart_peek_enabled", true)) {
            drawSmartPeekBanner(canvas, w, h, currentPeek)
        } else if (isExpanded) {
            drawFullIosWeatherCard(canvas, w, h)
        } else {
            drawCompactPage(canvas, w, h)
        }
    }

    private fun drawSmartPeekBanner(canvas: Canvas, w: Float, h: Float, alert: PeekAlert) {
        val pad = 22f
        val appPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#64D2FF")
            textSize = 17f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(4f, 0f, 1f, Color.BLACK)
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 19.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(4f, 0f, 1f, Color.BLACK)
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F2F2F7")
            textSize = 16.5f
            setShadowLayer(3f, 0f, 1f, Color.BLACK)
        }

        canvas.drawText(alert.appLabel.take(20), pad, h * 0.30f, appPaint)
        val headerText = if (alert.title.isNotEmpty()) alert.title.take(28) else alert.text.take(28)
        canvas.drawText(headerText, pad, h * 0.60f, titlePaint)
        if (alert.title.isNotEmpty() && alert.text.isNotEmpty()) {
            canvas.drawText(alert.text.take(36), pad, h * 0.86f, bodyPaint)
        }
    }

    private fun drawSeamlessAtmosphere(canvas: Canvas, rect: RectF) {
        val cond = activeWeatherCondition()
        val golden = isGoldenHourActive()

        val centerGlow = when {
            golden -> Color.argb(95, 255, 165, 20)
            cond == "sunny" -> Color.argb(75, 255, 214, 10)
            cond == "partly_cloudy" -> Color.argb(75, 90, 165, 255)
            cond == "night_clear" -> Color.argb(80, 65, 105, 195)
            cond == "grey_sky" -> Color.argb(105, 92, 106, 124)
            cond == "clouds" -> Color.argb(85, 110, 128, 152)
            cond == "rain" || cond == "drizzle" -> Color.argb(85, 52, 122, 196)
            cond == "thunder" -> Color.argb(105, 78, 56, 130)
            cond == "snow" || cond == "hail" -> Color.argb(80, 120, 165, 215)
            cond == "fog" -> Color.argb(105, 175, 185, 196)
            cond == "mist" -> Color.argb(75, 140, 185, 215)
            cond == "haze" -> Color.argb(85, 188, 172, 145)
            cond == "smoke" -> Color.argb(90, 115, 120, 128)
            cond == "dust" -> Color.argb(95, 210, 132, 42)
            cond == "windy" -> Color.argb(75, 72, 152, 214)
            else -> Color.argb(55, 110, 135, 165)
        }

        val bgShader = RadialGradient(
            rect.centerX(),
            rect.centerY(),
            rect.width() * 0.56f,
            intArrayOf(centerGlow, Color.TRANSPARENT),
            floatArrayOf(0.15f, 1.0f),
            Shader.TileMode.CLAMP
        )
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = bgShader }
        canvas.drawRect(rect, paint)
    }

    private fun drawNaturalGlassFinish(canvas: Canvas, rect: RectF, radius: Float, isClassicNotch: Boolean) {
        val topSheen = LinearGradient(
            rect.left,
            rect.top,
            rect.left,
            rect.top + rect.height() * 0.36f,
            intArrayOf(
                Color.argb(48, 255, 255, 255),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 1.0f),
            Shader.TileMode.CLAMP
        )
        val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = topSheen }
        if (isClassicNotch) {
            canvas.drawRect(rect.left, rect.top, rect.right, rect.top + rect.height() * 0.36f, sheenPaint)
        } else {
            canvas.drawRoundRect(rect, radius, radius, sheenPaint)
        }
    }

    private fun drawRightEqualizerAndSpinningIcon(canvas: Canvas, rightEdgeX: Float, centerY: Float, pillHeight: Float) {
        val iconRadius = (pillHeight * 0.23f).coerceIn(9f, 16f)
        val iconCenterX = rightEdgeX - iconRadius - 2f

        val barCount = 4
        val barWidth = (pillHeight * 0.055f).coerceIn(2.5f, 4.4f)
        val barGap = barWidth * 0.8f
        val eqTotalW = barCount * barWidth + (barCount - 1) * barGap
        val eqStartX = iconCenterX - iconRadius - 8f - eqTotalW
        val maxBarH = (pillHeight * 0.42f).coerceIn(11f, 24f)

        equalizerBarPaint.color = resolveSyncedAccentColor()
        for (i in 0 until barCount) {
            val ampFactor = if (mediaState.isPlaying) {
                0.28f + 0.72f * abs(sin(animPhase * (5.2f + i * 1.1f) + i * 1.2f))
            } else {
                0.22f
            }
            val bh = (maxBarH * ampFactor).coerceAtLeast(4f)
            val bx = eqStartX + i * (barWidth + barGap)
            val barRect = RectF(bx, centerY - bh / 2f, bx + barWidth, centerY + bh / 2f)
            canvas.drawRoundRect(barRect, barWidth / 2f, barWidth / 2f, equalizerBarPaint)
        }

        val thumbBmp = mediaState.artwork ?: mediaState.appIcon
        canvas.save()
        canvas.translate(iconCenterX, centerY)
        if (mediaState.isPlaying) {
            canvas.rotate(iconSpinAngle)
        }
        val circleRect = RectF(-iconRadius, -iconRadius, iconRadius, iconRadius)
        if (thumbBmp != null && !thumbBmp.isRecycled) {
            val p = Path().apply { addCircle(0f, 0f, iconRadius, Path.Direction.CW) }
            canvas.clipPath(p)
            canvas.drawBitmap(thumbBmp, Rect(0, 0, thumbBmp.width, thumbBmp.height), circleRect, bgArtPaint)
        } else {
            val fallbackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0A84FF") }
            canvas.drawCircle(0f, 0f, iconRadius, fallbackPaint)
        }
        canvas.restore()

        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(180, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = 1.6f
        }
        canvas.drawCircle(iconCenterX, centerY, iconRadius, ringPaint)
    }

    private fun formatTimeMs(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        return String.format(Locale.US, "%d:%02d", mins, secs)
    }

    private fun drawRadarAndNowcastView(canvas: Canvas, pad: Float, w: Float, topY: Float) {
        val radarRect = RectF(pad, topY, w - pad, topY + 98f)
        val radarBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(155, 14, 24, 38)
        }
        val radarBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#64D2FF")
            style = Paint.Style.STROKE
            strokeWidth = 1.8f
        }
        canvas.drawRoundRect(radarRect, 16f, 16f, radarBg)
        canvas.drawRoundRect(radarRect, 16f, 16f, radarBorder)

        canvas.save()
        val rClip = Path().apply { addRoundRect(radarRect, 16f, 16f, Path.Direction.CW) }
        canvas.clipPath(rClip)

        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(55, 100, 210, 255)
            strokeWidth = 1f
        }
        for (g in 1..3) {
            val gx = radarRect.left + (radarRect.width() * g) / 4f
            canvas.drawLine(gx, radarRect.top, gx, radarRect.bottom, gridPaint)
        }
        val gy = radarRect.centerY()
        canvas.drawLine(radarRect.left, gy, radarRect.right, gy, gridPaint)

        val cellCount = if (snapshot.minutely.isNotEmpty()) snapshot.minutely.size else 6
        val rainIntensity = maxOf(snapshot.precipChance / 100f, (snapshot.precipSumMm / 25f).toFloat()).coerceIn(0.15f, 1.0f)
        for (i in 0 until cellCount) {
            val mPt = snapshot.minutely.getOrNull(i)
            val intensity = if (mPt != null) {
                maxOf(mPt.precipProb / 100f, (mPt.precipMm * 4f).toFloat()).coerceIn(0.12f, 1.0f)
            } else {
                rainIntensity
            }
            val driftX = sin(animPhase * 1.2f + i) * 14f
            val driftY = cos(animPhase * 0.9f + i * 1.3f) * 8f
            val cx = radarRect.left + radarRect.width() * ((i + 0.7f) / (cellCount + 0.5f)) + driftX
            val cy = radarRect.top + radarRect.height() * (0.35f + (i % 2) * 0.30f) + driftY
            val rad = 16f + intensity * 22f
            val blobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    cx, cy, rad,
                    intArrayOf(
                        Color.argb((95 + intensity * 120).toInt().coerceIn(80, 220), 50, 195, 255),
                        Color.argb((45 + intensity * 70).toInt().coerceIn(40, 140), 10, 132, 255),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0f, 0.65f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawCircle(cx, cy, rad, blobPaint)
        }

        val sweepX = radarRect.left + (((animPhase * 0.25f) % 1.0f) * radarRect.width())
        val sweepPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(150, 130, 240, 255)
            strokeWidth = 2.4f
        }
        canvas.drawLine(sweepX, radarRect.top, sweepX, radarRect.bottom, sweepPaint)

        val rTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 17f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(4f, 0f, 1f, Color.BLACK)
        }
        val rSubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#8CE8FF")
            textSize = 15.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(3f, 0f, 1f, Color.BLACK)
        }
        canvas.drawText("LIVE RADAR & NOWCAST", radarRect.left + 12f, radarRect.top + 24f, rTitlePaint)
        canvas.drawText(snapshot.nowcastSummary.take(44), radarRect.left + 12f, radarRect.top + 48f, rSubPaint)
        canvas.restore()

        val tips = buildActionableTips()
        val activeTip = tips[tipIndex % tips.size]
        val tipTop = radarRect.bottom + 8f
        tipBoxRect.set(pad, tipTop, w - pad, tipTop + 56f)
        val tipBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(85, 255, 214, 10)
        }
        val tipBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FFD60A")
            style = Paint.Style.STROKE
            strokeWidth = 1.6f
        }
        canvas.drawRoundRect(tipBoxRect, 14f, 14f, tipBg)
        canvas.drawRoundRect(tipBoxRect, 14f, 14f, tipBorder)

        val tipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 16f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(3f, 0f, 1f, Color.BLACK)
        }
        val tapHintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FFD60A")
            textSize = 14f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText(activeTip.take(48), tipBoxRect.left + 12f, tipBoxRect.top + 24f, tipPaint)
        canvas.drawText("Agla mashwara dekhne ke liye tap karen (${(tipIndex % tips.size) + 1}/${tips.size})", tipBoxRect.left + 12f, tipBoxRect.top + 46f, tapHintPaint)
    }

    private fun drawDaily14ForecastView(canvas: Canvas, pad: Float, w: Float, topY: Float) {
        val list = snapshot.dailyForecast
        if (list.isEmpty()) return
        val start = dailyPageOffset.coerceIn(0, max(0, list.size - 1))
        val slice = list.drop(start).take(6)

        val colW = (w - pad * 2f) / slice.size.coerceAtLeast(1)
        val dayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#8CE8FF")
            textSize = 17f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            setShadowLayer(3f, 0f, 1f, Color.BLACK)
        }
        val condPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 15.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            setShadowLayer(3f, 0f, 1f, Color.BLACK)
        }
        val hiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 20f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            setShadowLayer(4f, 0f, 1f, Color.BLACK)
        }
        val loPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#D1D1D6")
            textSize = 16.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }

        slice.forEachIndexed { idx, d ->
            val cx = pad + colW * idx + colW / 2f
            canvas.drawText(d.dayLabel, cx, topY + 22f, dayPaint)
            val tag = when (d.condition) {
                "sunny" -> "SUN"
                "partly_cloudy" -> "PCLD"
                "rain", "drizzle" -> "${d.precipProb}%"
                "thunder" -> "STRM"
                "windy" -> "WIND"
                else -> "CLD"
            }
            canvas.drawText(tag, cx, topY + 45f, condPaint)
            canvas.drawText(formatTemp(d.highC), cx, topY + 69f, hiPaint)
            canvas.drawText(formatTemp(d.lowC), cx, topY + 90f, loPaint)
        }

        val pageNotePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F2F2F7")
            textSize = 15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val rangeLabel = if (start == 0) {
            "Din 1–6 az ${list.size} • Agle dinon ke liye '14-Day' tap karen"
        } else {
            "Din ${start + 1}–${start + slice.size} az ${list.size} • Wapsi ke liye '14-Day' tap karen"
        }
        canvas.drawText(rangeLabel.take(52), pad, topY + 116f, pageNotePaint)
    }

    private fun drawQuickLocationsView(canvas: Canvas, pad: Float, w: Float, topY: Float) {
        locationChipRects.clear()
        val locs = buildQuickLocations()
        val gap = 10f
        val cols = 2
        val chipW = (w - pad * 2f - gap) / cols
        val chipH = 44f

        locs.forEachIndexed { idx, item ->
            val rIdx = idx / cols
            val cIdx = idx % cols
            val l = pad + cIdx * (chipW + gap)
            val t = topY + rIdx * (chipH + 8f)
            val rect = RectF(l, t, l + chipW, t + chipH)
            locationChipRects.add(Pair(rect, item))

            val active = snapshot.areaAndCity.contains(item.label.removePrefix("GPS: "), ignoreCase = true)
            val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (active) Color.argb(195, 48, 209, 88) else Color.argb(95, 255, 255, 255)
            }
            val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (active) Color.parseColor("#30D158") else Color.argb(135, 255, 255, 255)
                style = Paint.Style.STROKE
                strokeWidth = 1.5f
            }
            canvas.drawRoundRect(rect, 14f, 14f, bg)
            canvas.drawRoundRect(rect, 14f, 14f, border)

            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 16.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
                setShadowLayer(3f, 0f, 1f, Color.BLACK)
            }
            val fm = p.fontMetrics
            canvas.drawText(item.label.take(18), rect.centerX(), rect.centerY() - (fm.ascent + fm.descent) / 2f, p)
        }
    }

    private fun drawFullIosWeatherCard(canvas: Canvas, w: Float, h: Float) {
        val cond = activeWeatherCondition()
        val golden = isGoldenHourActive()

        val cityPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 27f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(5f, 0f, 1.5f, Color.BLACK)
        }
        val condPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (golden || cond == "sunny") Color.parseColor("#FFD60A") else Color.parseColor("#8CE8FF")
            textSize = 19.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(4f, 0f, 1.5f, Color.BLACK)
        }
        val bigTempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 50f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.RIGHT
            setShadowLayer(5f, 0f, 2f, Color.BLACK)
        }
        val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 17.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(4f, 0f, 1.5f, Color.BLACK)
        }
        val moonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E5B3FF")
            textSize = 17.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(4f, 0f, 1.5f, Color.BLACK)
        }
        val battColor = when {
            battery.isCharging -> Color.parseColor("#30D158")
            battery.percentage <= 20 -> Color.parseColor("#FF453A")
            else -> Color.WHITE
        }
        val battPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = battColor
            textSize = 17.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(4f, 0f, 1.5f, Color.BLACK)
        }
        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(120, 255, 255, 255)
            strokeWidth = 2f
        }

        val pad = 28f
        val cacheBadge = if (snapshot.isFromOfflineCache) " [Cache]" else ""
        val titleLabel = (statusNote ?: snapshot.areaAndCity) + cacheBadge
        canvas.drawText(titleLabel.take(28), pad, 40f, cityPaint)

        val prettyCond = when (cond) {
            "golden_hour" -> "Golden Hour"
            "partly_cloudy" -> "Partly Cloudy"
            "grey_sky" -> "Grey Sky Overcast"
            "night_clear" -> if (snapshot.isDay) "Clear Sky" else "Clear Night"
            "thunder" -> "Thunderstorm"
            else -> cond.replaceFirstChar { it.uppercase() }
        }
        val periodTag = if (snapshot.isDay) "Day" else "Night"
        val statusLine = if (golden) "Golden Hour • $prettyCond" else "$prettyCond • $periodTag"
        canvas.drawText(statusLine.take(32), pad, 63f, condPaint)
        canvas.drawText(formatTemp(snapshot.tempC), w - pad, 65f, bigTempPaint)

        val hlText = "H:${formatTemp(snapshot.highC)} L:${formatTemp(snapshot.lowC)} • Feels ${formatTemp(snapshot.feelsLikeC)} • Rain ${snapshot.precipChance}%"
        canvas.drawText(hlText.take(46), pad, 89f, metaPaint)

        val extraMetricsText = "Press ${snapshot.pressureHpa.toInt()}hPa • Dew ${formatTemp(snapshot.dewPointC)} • Vis ${String.format(Locale.US, "%.1f", snapshot.visibilityKm)}km • Gust ${snapshot.windGustKmh.toInt()}"
        canvas.drawText(extraMetricsText.take(48), pad, 111f, metaPaint)

        val primaryAlert = if (snapshot.alerts.isNotEmpty()) {
            val idx = ((System.currentTimeMillis() / 3500L) % snapshot.alerts.size).toInt()
            snapshot.alerts[idx]
        } else {
            null
        }
        val alertCountSuffix = if (snapshot.alerts.size > 1) " [${((System.currentTimeMillis() / 3500L) % snapshot.alerts.size).toInt() + 1}/${snapshot.alerts.size}]" else ""
        val moonAndAlertLine = if (primaryAlert != null) {
            "☾ ${snapshot.moonPhaseName} • ⚠ ${primaryAlert.title}$alertCountSuffix"
        } else {
            "☾ ${snapshot.moonPhaseName} • ${snapshot.nowcastSummary}"
        }
        moonPaint.color = primaryAlert?.severityColor ?: Color.parseColor("#E5B3FF")
        canvas.drawText(moonAndAlertLine.take(48), pad, 133f, moonPaint)

        val limit80 = prefs.getBoolean("charge_limit_80", false)
        val optOn = prefs.getBoolean("optimized_battery_charging", true)
        val modeLabel = if (limit80) "80% Limit" else if (optOn) "Optimized" else "Standard"
        val activityTag = if (callState == TelephonyManager.CALL_STATE_OFFHOOK) " • Call ${formatCallDuration()}" else ""
        val battLine = "Bat ${battery.percentage}% • $modeLabel • AQI ${snapshot.aqiUs}$activityTag"
        canvas.drawText(battLine.take(46), pad, 155f, battPaint)

        val mediaActive = prefs.getBoolean("media_pill_enabled", true) && mediaState.active

        if (mediaActive) {
            val accent = resolveSyncedAccentColor()
            val artSize = 68f
            val artLeft = pad
            val artTop = 165f
            val artRect = RectF(artLeft, artTop, artLeft + artSize, artTop + artSize)

            val artOrIcon = mediaState.artwork ?: mediaState.appIcon
            if (artOrIcon != null && !artOrIcon.isRecycled) {
                canvas.save()
                val clipArt = Path().apply { addRoundRect(artRect, 18f, 18f, Path.Direction.CW) }
                canvas.clipPath(clipArt)
                canvas.drawBitmap(artOrIcon, Rect(0, 0, artOrIcon.width, artOrIcon.height), artRect, bgArtPaint)
                canvas.restore()
            } else {
                val artBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(145, 30, 36, 48) }
                canvas.drawRoundRect(artRect, 18f, 18f, artBgPaint)
            }
            val artBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accent
                style = Paint.Style.STROKE
                strokeWidth = 2.4f
            }
            canvas.drawRoundRect(artRect, 18f, 18f, artBorderPaint)

            val infoLeft = artLeft + artSize + 16f
            val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 22f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setShadowLayer(4f, 0f, 1f, Color.BLACK)
            }
            val artistPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accent
                textSize = 19f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setShadowLayer(3f, 0f, 1f, Color.BLACK)
            }
            val subInfoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 16.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setShadowLayer(3f, 0f, 1f, Color.BLACK)
            }

            val trackName = if (mediaState.title.isNotBlank()) mediaState.title else "Now Playing"
            val artistName = if (mediaState.artist.isNotBlank()) mediaState.artist else mediaState.appLabel
            canvas.drawText(trackName.take(26), infoLeft, artTop + 23f, trackPaint)
            canvas.drawText(artistName.take(28), infoLeft, artTop + 46f, artistPaint)
            val subLine = if (mediaState.album.isNotBlank()) {
                "${mediaState.appLabel} • ${mediaState.album}"
            } else {
                mediaState.appLabel
            }
            canvas.drawText(subLine.take(32), infoLeft, artTop + 66f, subInfoPaint)

            val btnH = 54f
            val btnBottom = h - 18f
            val btnTop = btnBottom - btnH

            val barBottom = btnTop - 20f
            val barH = if (isScrubbingTimeline) 16f else 12f
            val barTop = barBottom - barH

            val livePosMs = computeLivePositionMs()
            val hasValidDuration = mediaState.durationMs > 0L

            val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (isScrubbingTimeline) accent else Color.WHITE
                textSize = 17.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val durPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 17.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val posText = formatTimeMs(livePosMs)
            val durText = if (hasValidDuration) formatTimeMs(mediaState.durationMs) else "--:--"
            val barLeft = pad + 58f
            val barRight = w - pad - 62f

            canvas.drawText(posText, pad, barTop + barH - 1f, timePaint)
            seekBarRect.set(barLeft, barTop - 22f, barRight, barBottom + 22f)

            val trackBgRect = RectF(barLeft, barTop, barRight, barBottom)
            val trackBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(120, 255, 255, 255) }
            canvas.drawRoundRect(trackBgRect, barH / 2f, barH / 2f, trackBgPaint)

            val progress = if (hasValidDuration) {
                (livePosMs.toFloat() / mediaState.durationMs.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
            val thumbX = barLeft + (barRight - barLeft) * progress
            if (thumbX > barLeft) {
                val trackFillRect = RectF(barLeft, barTop, thumbX, barBottom)
                val trackFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
                canvas.drawRoundRect(trackFillRect, barH / 2f, barH / 2f, trackFillPaint)
            }
            val thumbRadius = if (isScrubbingTimeline) 14f else 10.5f
            if (isScrubbingTimeline) {
                val thumbHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(95, Color.red(accent), Color.green(accent), Color.blue(accent))
                }
                canvas.drawCircle(thumbX.coerceIn(barLeft, barRight), barTop + barH / 2f, thumbRadius + 6f, thumbHaloPaint)
            }
            val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            canvas.drawCircle(thumbX.coerceIn(barLeft, barRight), barTop + barH / 2f, thumbRadius, thumbPaint)
            canvas.drawText(durText, barRight + 12f, barTop + barH - 1f, durPaint)

            val gap = 26f
            val totalBtnW = w - pad * 2f
            val singleBtnW = ((totalBtnW - gap * 2f) / 3f).coerceAtLeast(62f)

            val prevLeft = pad
            val playLeft = prevLeft + singleBtnW + gap
            val nextLeft = playLeft + singleBtnW + gap

            prevBtnRect.set(prevLeft, btnTop, prevLeft + singleBtnW, btnBottom)
            playBtnRect.set(playLeft, btnTop, playLeft + singleBtnW, btnBottom)
            nextBtnRect.set(nextLeft, btnTop, nextLeft + singleBtnW, btnBottom)

            val sideBtnPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(120, 255, 255, 255) }
            val sideStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(145, 255, 255, 255)
                style = Paint.Style.STROKE
                strokeWidth = 1.6f
            }
            val playBtnPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }

            canvas.drawRoundRect(prevBtnRect, 22f, 22f, sideBtnPaint)
            canvas.drawRoundRect(prevBtnRect, 22f, 22f, sideStrokePaint)

            canvas.drawRoundRect(playBtnRect, 22f, 22f, playBtnPaint)

            canvas.drawRoundRect(nextBtnRect, 22f, 22f, sideBtnPaint)
            canvas.drawRoundRect(nextBtnRect, 22f, 22f, sideStrokePaint)

            val ctrlIconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 26f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            val fmBtn = ctrlIconPaint.fontMetrics
            val btnTextY = btnTop + btnH / 2f - (fmBtn.ascent + fmBtn.descent) / 2f

            canvas.drawText("⏮", prevBtnRect.centerX(), btnTextY, ctrlIconPaint)
            canvas.drawText(if (mediaState.isPlaying) "⏸" else "▶", playBtnRect.centerX(), btnTextY, ctrlIconPaint)
            canvas.drawText("⏭", nextBtnRect.centerX(), btnTextY, ctrlIconPaint)
        } else {
            prevBtnRect.setEmpty()
            playBtnRect.setEmpty()
            nextBtnRect.setEmpty()
            seekBarRect.setEmpty()

            val divY = 166f
            canvas.drawLine(pad, divY, w - pad, divY, dividerPaint)

            val tabTopY = divY + 8f
            drawCardTabs(canvas, pad, w, tabTopY)

            val contentTopY = tabTopY + 40f
            when (cardTabIndex) {
                1 -> drawDaily14ForecastView(canvas, pad, w, contentTopY)
                2 -> drawRadarAndNowcastView(canvas, pad, w, contentTopY)
                3 -> drawQuickLocationsView(canvas, pad, w, contentTopY)
                4 -> sports.drawExpanded(canvas, RectF(pad, contentTopY, w - pad, h - 14f))
                else -> {
                    val slots = snapshot.hourly
                    if (slots.isNotEmpty()) {
                        val colWidth = (w - pad * 2f) / slots.size
                        val hrPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = Color.WHITE
                            textSize = 18.5f
                            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                            textAlign = Paint.Align.CENTER
                            setShadowLayer(3f, 0f, 1f, Color.BLACK)
                        }
                        val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            textSize = 17.5f
                            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                            textAlign = Paint.Align.CENTER
                            setShadowLayer(3f, 0f, 1f, Color.BLACK)
                        }
                        val slotTempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = Color.WHITE
                            textSize = 23f
                            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                            textAlign = Paint.Align.CENTER
                            setShadowLayer(4f, 0f, 1.5f, Color.BLACK)
                        }

                        slots.forEachIndexed { idx, slot ->
                            val cx = pad + colWidth * idx + (colWidth / 2f)
                            canvas.drawText(slot.hourLabel, cx, contentTopY + 21f, hrPaint)
                            val shortCond = when (slot.condition) {
                                "sunny" -> "SUN"
                                "partly_cloudy" -> "PCLD"
                                "grey_sky" -> "GREY"
                                "night_clear" -> "MOON"
                                "clouds" -> "CLD"
                                "rain", "drizzle" -> "${slot.precipProb}%"
                                "snow", "hail" -> "SNOW"
                                "thunder" -> "STRM"
                                "windy" -> "WIND"
                                "mist" -> "MIST"
                                "haze" -> "HAZE"
                                else -> "FOG"
                            }
                            iconPaint.color = when (slot.condition) {
                                "sunny", "partly_cloudy" -> Color.parseColor("#FFD60A")
                                "night_clear" -> Color.parseColor("#E5B3FF")
                                else -> Color.parseColor("#64D2FF")
                            }
                            canvas.drawText(shortCond, cx, contentTopY + 44f, iconPaint)
                            canvas.drawText(formatTemp(slot.tempC), cx, contentTopY + 68f, slotTempPaint)
                        }
                    }

                    val bannerTop = contentTopY + 80f
                    if (primaryAlert != null) {
                        val bannerRect = RectF(pad, bannerTop, w - pad, bannerTop + 56f)
                        val bannerBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = Color.argb(72, Color.red(primaryAlert.severityColor), Color.green(primaryAlert.severityColor), Color.blue(primaryAlert.severityColor))
                        }
                        val bannerBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = primaryAlert.severityColor
                            style = Paint.Style.STROKE
                            strokeWidth = 2f
                        }
                        canvas.drawRoundRect(bannerRect, 16f, 16f, bannerBg)
                        canvas.drawRoundRect(bannerRect, 16f, 16f, bannerBorder)

                        val alertTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = primaryAlert.severityColor
                            textSize = 18f
                            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                            setShadowLayer(3f, 0f, 1f, Color.BLACK)
                        }
                        val alertDetailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = Color.WHITE
                            textSize = 16f
                            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                            setShadowLayer(3f, 0f, 1f, Color.BLACK)
                        }
                        canvas.drawText("⚠ ${primaryAlert.title}$alertCountSuffix", pad + 14f, bannerTop + 22f, alertTitlePaint)
                        canvas.drawText(primaryAlert.detail.take(46), pad + 14f, bannerTop + 45f, alertDetailPaint)
                    } else {
                        val tips = buildActionableTips()
                        val tipLine = tips[tipIndex % tips.size]
                        tipBoxRect.set(pad, bannerTop, w - pad, bannerTop + 48f)
                        val tipBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(80, 100, 210, 255) }
                        canvas.drawRoundRect(tipBoxRect, 14f, 14f, tipBg)
                        val tipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = Color.WHITE
                            textSize = 16f
                            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                            setShadowLayer(3f, 0f, 1f, Color.BLACK)
                        }
                        canvas.drawText(tipLine.take(50), pad + 12f, bannerTop + 30f, tipPaint)
                    }
                }
            }
        }
        if (sports.hasFollowedMatch() && ((prefs.getBoolean("media_pill_enabled", true) && mediaState.active) || cardTabIndex != 4)) {
            val stripTop = (h - 84f).coerceAtLeast(360f)
            sports.drawStrip(canvas, RectF(pad, stripTop, w - pad, (h - 14f).coerceAtLeast(stripTop + 56f)))
        }
        drawSettingsGear(canvas, w, pad)
    }

    private fun compactPillRect(w: Float, h: Float): RectF {
        return when (notchStyle) {
            2 -> RectF(0f, 0f, (w - minOf(h, 96f) - 14f).coerceAtLeast(h), h)
            3 -> {
                val capW = w * 0.84f
                RectF((w - capW) / 2f, 0f, (w + capW) / 2f, h)
            }
            else -> RectF(0f, 0f, w, h)
        }
    }

    private fun drawCompactPair(
        canvas: Canvas,
        w: Float,
        h: Float,
        leftText: String,
        rightText: String,
        leftColor: Int,
        rightColor: Int
    ) {
        val pillRect = compactPillRect(w, h)
        val fontSize = (pillRect.height() * 0.40f).coerceIn(19f, 36f)
        val leftPaint = Paint(tempPaint).apply {
            color = leftColor
            textSize = fontSize
        }
        val rightPaint = Paint(badgePaint).apply {
            color = rightColor
            textSize = fontSize * 0.84f
        }
        val padX = (pillRect.width() * 0.05f).coerceIn(10f, 22f)
        val fm = leftPaint.fontMetrics
        val baselineY = pillRect.centerY() - (fm.ascent + fm.descent) / 2f
        canvas.drawText(leftText.take(10), pillRect.left + padX, baselineY, leftPaint)
        canvas.drawText(rightText.take(10), pillRect.right - padX, baselineY, rightPaint)
    }

    private fun drawDatePage(canvas: Canvas, w: Float, h: Float) {
        val now = Date()
        val dayText = dayFormatter.format(now).uppercase(Locale.ENGLISH)
        val dateText = dateFormatter.format(now).uppercase(Locale.ENGLISH)
        drawCompactPair(canvas, w, h, dayText, dateText, Color.parseColor("#64D2FF"), Color.WHITE)
    }

    private fun drawNightSky(canvas: Canvas, rect: RectF, moonX: Float, moonY: Float, moonR: Float) {
        val nowMs = System.currentTimeMillis()
        drawStarfield(canvas, rect)
        drawLunarAgeMoon(canvas, moonX, moonY, moonR, snapshot.lunarAgeDays)
        drawShootingStar(canvas, rect, nowMs)
    }

    private fun drawStarfield(canvas: Canvas, rect: RectF) {
        val starPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        nightStars.forEach { s ->
            val twinkle = 0.55f + 0.45f * sin(animPhase * 2.2f + s.phase)
            starPaint.color = s.color
            starPaint.alpha = (255f * twinkle).toInt().coerceIn(60, 255)
            canvas.drawCircle(
                rect.left + rect.width() * s.xRatio,
                rect.top + rect.height() * s.yRatio,
                s.radius,
                starPaint
            )
        }
    }

    private fun drawShootingStar(canvas: Canvas, rect: RectF, nowMs: Long) {
        if (nextShootingStarMs == 0L) nextShootingStarMs = nowMs + 3000L
        if (shootingStarStartMs == 0L && nowMs >= nextShootingStarMs) {
            shootingStarStartMs = nowMs
            nextShootingStarMs = nowMs + 6000L + Random.nextInt(0, 4000).toLong()
        }
        if (shootingStarStartMs == 0L) return
        val p = (nowMs - shootingStarStartMs) / 900f
        if (p >= 1f) {
            shootingStarStartMs = 0L
            return
        }
        val headX = rect.left + rect.width() * (0.12f + 0.62f * p)
        val headY = rect.top + rect.height() * (0.08f + 0.32f * p)
        val tailX = headX - rect.width() * 0.13f
        val tailY = headY - rect.height() * 0.28f
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeWidth = 1.4f
            strokeCap = Paint.Cap.ROUND
            shader = LinearGradient(
                tailX, tailY, headX, headY,
                intArrayOf(Color.TRANSPARENT, Color.argb(245, 255, 255, 255)),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawLine(tailX, tailY, headX, headY, linePaint)
    }

    private fun drawMoonCraters(canvas: Canvas, cx: Float, cy: Float, radius: Float, spinDeg: Float) {
        val spotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 0.9f
            color = Color.argb(70, 255, 255, 255)
        }
        moonCraters.forEach { c ->
            val angle = Math.toRadians((c.angleDeg + spinDeg).toDouble())
            val x = cx + cos(angle).toFloat() * radius * c.distRatio
            val y = cy + sin(angle).toFloat() * radius * c.distRatio
            val r = radius * c.sizeRatio
            spotPaint.color = if (c.darkSpot) Color.argb(120, 58, 64, 78) else Color.argb(70, 150, 158, 172)
            canvas.drawCircle(x, y, r, spotPaint)
            canvas.drawCircle(x + r * 0.2f, y + r * 0.2f, r, rimPaint)
        }
    }

    private fun spinAngleDeg(nowMs: Long): Float {
        val phase = nowMs % 7000L
        if (phase >= 1500L) return 0f
        val t = phase / 1500f
        val eased = 1f - (1f - t) * (1f - t) * (1f - t)
        return eased * 720f
    }

    private fun drawCardTabs(canvas: Canvas, pad: Float, w: Float, topY: Float) {
        val labels = if (sports.hasFollowedMatch()) {
            listOf("Now", "14-Day", "Radar", "Places", "Match")
        } else {
            listOf("Now", "14-Day", "Radar/Tip", "Places")
        }
        val rects = listOf(tabOverviewRect, tabDailyRect, tabRadarTipsRect, tabPlacesRect, tabMatchRect)
        val gap = 6f
        val tabH = 32f
        val tabW = (w - pad * 2f - gap * (labels.size - 1)) / labels.size
        labels.forEachIndexed { i, label ->
            val l = pad + i * (tabW + gap)
            val r = RectF(l, topY, l + tabW, topY + tabH)
            rects[i].set(r)
            val selected = cardTabIndex == i
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            bgPaint.color = if (selected) Color.argb(205, 10, 132, 255) else Color.argb(85, 255, 255, 255)
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            borderPaint.color = if (selected) Color.parseColor("#64D2FF") else Color.argb(110, 255, 255, 255)
            borderPaint.style = Paint.Style.STROKE
            borderPaint.strokeWidth = 1.4f
            canvas.drawRoundRect(r, 12f, 12f, bgPaint)
            canvas.drawRoundRect(r, 12f, 12f, borderPaint)
            val txtPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            txtPaint.color = Color.WHITE
            txtPaint.textSize = 14f
            txtPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            txtPaint.textAlign = Paint.Align.CENTER
            txtPaint.setShadowLayer(3f, 0f, 1f, Color.BLACK)
            val fm = txtPaint.fontMetrics
            val ty = r.centerY() - (fm.ascent + fm.descent) / 2f
            canvas.drawText(label, r.centerX(), ty, txtPaint)
        }
    }

    private fun pageKind(): Int {
        if (sports.hasFollowedMatch()) {
            return when (compactPageIndex) {
                1 -> 1
                2 -> 2
                else -> 0
            }
        }
        return if (compactPageIndex == 1) 2 else 0
    }

    private fun drawCompactPage(canvas: Canvas, w: Float, h: Float) {
        val kind = pageKind()
        if (kind == 1) {
            if (sports.isBannerActive()) {
                sports.drawBanner(canvas, RectF(0f, 0f, w, h))
            } else {
                sports.drawScorecard(canvas, compactPillRect(w, h))
            }
            return
        }
        if (kind == 2) {
            drawDatePage(canvas, w, h)
            return
        }
        drawEssentialReadout(canvas, w, h)
    }

    private fun compactCondBadge(): String {
        return when (activeWeatherCondition()) {
            "sunny", "golden_hour" -> "SUN"
            "partly_cloudy" -> "PCLD"
            "night_clear" -> "MOON"
            "rain", "drizzle" -> "RAIN"
            "thunder" -> "STRM"
            "snow", "hail" -> "SNOW"
            "windy" -> "WIND"
            "mist" -> "MIST"
            "fog" -> "FOG"
            else -> "CLD"
        }
    }

    private fun drawEssentialReadout(canvas: Canvas, w: Float, h: Float) {
        val pill = compactPillRect(w, h)
        val padX = (pill.width() * 0.05f).coerceIn(10f, 22f)
        val tempText = formatTemp(snapshot.tempC)
        val tempSize = (pill.height() * 0.42f).coerceIn(20f, 38f)
        val sideSize = (pill.height() * 0.30f).coerceIn(14f, 26f)
        val fm = tempPaint.fontMetrics

        if (prefs.getBoolean("media_pill_enabled", true) && mediaState.active) {
            drawRightEqualizerAndSpinningIcon(canvas, pill.right - padX, pill.centerY(), pill.height())
            val tPaint = Paint(tempPaint).apply {
                color = Color.WHITE
                textSize = tempSize
            }
            val tfm = tPaint.fontMetrics
            canvas.drawText(tempText, pill.left + padX, pill.centerY() - (tfm.ascent + tfm.descent) / 2f, tPaint)
            return
        }

        val leftPaint = Paint(tempPaint).apply {
            color = Color.WHITE
            textSize = tempSize
        }
        val rightPaint = Paint(badgePaint).apply {
            color = Color.parseColor("#FFD60A")
            textSize = sideSize
        }
        val lfm = leftPaint.fontMetrics
        val rfm = rightPaint.fontMetrics
        canvas.drawText(tempText, pill.left + padX, pill.centerY() - (lfm.ascent + lfm.descent) / 2f, leftPaint)

        val rightText = if (prefs.getBoolean("live_activity_enabled", true) && callState != TelephonyManager.CALL_STATE_IDLE) {
            rightPaint.color = Color.parseColor("#30D158")
            if (callState == TelephonyManager.CALL_STATE_OFFHOOK) formatCallDuration() else "CALL"
        } else {
            compactCondBadge()
        }
        canvas.drawText(rightText, pill.right - padX, pill.centerY() - (rfm.ascent + rfm.descent) / 2f, rightPaint)
    }

    private fun drawWeatherLayerForPage(canvas: Canvas, rect: RectF) {
        if (isExpanded || !sports.hasFollowedMatch() || pageKind() != 1) {
            drawWeatherLayer(canvas, rect)
            return
        }
        canvas.save()
        canvas.clipRect(rect.left + rect.width() * 0.3f, rect.top, rect.right - rect.width() * 0.3f, rect.bottom)
        drawWeatherLayer(canvas, rect)
        canvas.restore()
    }

    private fun openSettingsApp() {
        try {
            val intent = Intent(context, MainActivity::class.java)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            context.startActivity(intent)
        } catch (ignored: Exception) {
        }
    }

    private fun drawSettingsGear(canvas: Canvas, w: Float, pad: Float) {
        val cx = w - pad - 24f
        val cy = 148f
        val r = 24f
        settingsBtnRect.set(cx - r, cy - r, cx + r, cy + r)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG)
        bg.color = Color.argb(170, 44, 44, 46)
        canvas.drawCircle(cx, cy, r, bg)
        val line = Paint(Paint.ANTI_ALIAS_FLAG)
        line.color = Color.parseColor("#64D2FF")
        line.strokeWidth = 2.3f
        line.strokeCap = Paint.Cap.ROUND
        val knob = Paint(Paint.ANTI_ALIAS_FLAG)
        knob.color = Color.WHITE
        val knobX = floatArrayOf(cx - 5f, cx + 5f, cx - 2f)
        for (i in 0..2) {
            val y = cy - 8f + i * 8f
            canvas.drawLine(cx - 10f, y, cx + 10f, y, line)
            canvas.drawCircle(knobX[i], y, 3.2f, knob)
        }
    }

    private fun checkGoalTestPref() {
        val testMs = prefs.getLong("goal_test_ms", 0L)
        if (testMs != 0L && testMs != lastGoalTestMs) {
            lastGoalTestMs = testMs
            sports.testGoal()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val density = resources.displayMetrics.density
        val hasPeek = peekAlert != null && prefs.getBoolean("smart_peek_enabled", true)
        val hasBanner = !isExpanded && !hasPeek && sports.isBannerActive() && pageKind() == 1

        val w = if (isExpanded) {
            maxOf(notchWidth * 1.96f, 404f * density).toInt().coerceAtLeast(120)
        } else if (hasBanner) {
            maxOf(notchWidth * 1.7f, 300f * density).toInt().coerceAtLeast(120)
        } else if (hasPeek) {
            maxOf(notchWidth * 1.24f, 240f * density).toInt().coerceAtLeast(120)
        } else {
            notchWidth.toInt().coerceAtLeast(120)
        }

        val h = if (isExpanded) {
            maxOf(notchHeight * 8.6f, 496f * density).toInt().coerceAtLeast(48)
        } else if (hasBanner) {
            maxOf(notchHeight * 1.5f, 66f * density).toInt().coerceAtLeast(48)
        } else if (hasPeek) {
            maxOf(notchHeight * 1.38f, 64f * density).toInt().coerceAtLeast(48)
        } else {
            notchHeight.toInt().coerceAtLeast(48)
        }

        setMeasuredDimension(w, h)
    }

    fun tickLiveActivity() {
        val now = System.currentTimeMillis()
        val currentPeek = peekAlert
        if (currentPeek != null && now > currentPeek.expiresAtMs) {
            peekAlert = null
            if (!isExpanded) {
                requestLayout()
            }
        }
        val bannerNow = sports.isBannerActive()
        if (bannerNow != lastBannerState) {
            lastBannerState = bannerNow
            if (!bannerNow && autoSportsSwitch) {
                autoSportsSwitch = false
                if (compactPageIndex == 1) compactPageIndex = 0
            }
            requestLayout()
        }
        if (callState == TelephonyManager.CALL_STATE_OFFHOOK || currentPeek != null || mediaState.active || snapshot.alerts.size > 1) {
            invalidate()
        }
    }

    private fun drawIphoneEarpiece(canvas: Canvas, w: Float) {
        val slotW = (w * 0.22f).coerceIn(58f, 110f)
        val slotH = 7f
        val slotL = (w - slotW) / 2f
        val slotT = 7f
        val slotRect = RectF(slotL, slotT, slotL + slotW, slotT + slotH)
        canvas.drawRoundRect(slotRect, 3.5f, 3.5f, earpieceSlotPaint)
    }

    private fun drawLushCloud(canvas: Canvas, cx: Float, cy: Float, scale: Float, stormTone: Boolean) {
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (stormTone) Color.argb(215, 44, 53, 69) else Color.argb(185, 74, 85, 104)
        }
        val midPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (stormTone) Color.argb(235, 90, 101, 119) else Color.argb(235, 198, 212, 228)
        }
        val topRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (stormTone) Color.argb(210, 154, 165, 180) else Color.argb(245, 255, 255, 255)
        }

        val breathe = 1.0f + 0.04f * sin(animPhase * 1.3f + cx * 0.03f)
        val s = scale * breathe

        canvas.drawCircle(cx, cy + 5f * s, 16f * s, shadowPaint)
        canvas.drawCircle(cx - 13f * s, cy + 6f * s, 12f * s, shadowPaint)
        canvas.drawCircle(cx + 13f * s, cy + 6f * s, 12.5f * s, shadowPaint)

        canvas.drawCircle(cx, cy + 1.5f * s, 15f * s, midPaint)
        canvas.drawCircle(cx - 11.5f * s, cy + 3f * s, 11f * s, midPaint)
        canvas.drawCircle(cx + 11.5f * s, cy + 3f * s, 11.5f * s, midPaint)
        canvas.drawCircle(cx - 5.5f * s, cy - 3.5f * s, 11.5f * s, midPaint)
        canvas.drawCircle(cx + 6.5f * s, cy - 3f * s, 10.5f * s, midPaint)

        canvas.drawCircle(cx - 4.5f * s, cy - 4.5f * s, 10f * s, topRimPaint)
        canvas.drawCircle(cx + 6f * s, cy - 3.5f * s, 9f * s, topRimPaint)
    }

    private fun drawDiffusedCelestialBehindOvercast(canvas: Canvas, rect: RectF) {
        val cx = rect.left + rect.width() * 0.72f
        val cy = rect.top + rect.height() * 0.34f
        if (snapshot.isDay) {
            val sunGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    cx, cy, 44f,
                    intArrayOf(0x30FFF4D0.toInt(), 0x10FDE68A.toInt(), 0x00000000),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawCircle(cx, cy, 44f, sunGlow)
        } else {
            drawLunarAgeMoon(canvas, cx, cy, 14f, snapshot.lunarAgeDays)
        }
    }

    private fun drawLunarAgeMoon(canvas: Canvas, cx: Float, cy: Float, radius: Float, lunarAgeDays: Double) {
        val synodic = 29.530588853
        val phaseAngle = (lunarAgeDays / synodic) * 2.0 * Math.PI
        val illumination = (1.0 - cos(phaseAngle)) / 2.0
        val isWaxing = lunarAgeDays <= synodic * 0.5

        val glowAlpha = (35 + illumination * 95).toInt().coerceIn(25, 140)
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy, radius * 1.9f,
                intArrayOf(
                    Color.argb(glowAlpha, 235, 242, 255),
                    Color.argb(glowAlpha / 3, 175, 200, 255),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.6f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, radius * 1.9f, glowPaint)

        val unlitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(95, 36, 44, 62)
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, radius, unlitPaint)

        val litPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F8FAFC")
            style = Paint.Style.FILL
        }
        val litPath = Path()
        val steps = 32
        val topY = cy - radius
        val botY = cy + radius

        if (isWaxing) {
            litPath.moveTo(cx, topY)
            for (i in 0..steps) {
                val y = topY + (2f * radius * i) / steps
                val dy = y - cy
                val xCircle = cx + sqrt(max(0.0, (radius * radius - dy * dy).toDouble())).toFloat()
                litPath.lineTo(xCircle, y)
            }
            for (i in steps downTo 0) {
                val y = topY + (2f * radius * i) / steps
                val dy = y - cy
                val rAtY = sqrt(max(0.0, (radius * radius - dy * dy).toDouble())).toFloat()
                val terminatorOffset = cos(phaseAngle).toFloat() * rAtY
                val xTerm = cx + terminatorOffset
                litPath.lineTo(xTerm, y)
            }
            litPath.close()
        } else {
            litPath.moveTo(cx, topY)
            for (i in 0..steps) {
                val y = topY + (2f * radius * i) / steps
                val dy = y - cy
                val rAtY = sqrt(max(0.0, (radius * radius - dy * dy).toDouble())).toFloat()
                val terminatorOffset = cos(phaseAngle).toFloat() * rAtY
                val xTerm = cx - terminatorOffset
                litPath.lineTo(xTerm, y)
            }
            for (i in steps downTo 0) {
                val y = topY + (2f * radius * i) / steps
                val dy = y - cy
                val xCircle = cx - sqrt(max(0.0, (radius * radius - dy * dy).toDouble())).toFloat()
                litPath.lineTo(xCircle, y)
            }
            litPath.close()
        }

        canvas.save()
        val discClip = Path().apply { addCircle(cx, cy, radius, Path.Direction.CW) }
        canvas.clipPath(discClip)
        canvas.drawPath(litPath, litPaint)
        drawMoonCraters(canvas, cx, cy, radius, spinAngleDeg(System.currentTimeMillis()))
        canvas.restore()

        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(120, 226, 232, 240)
            style = Paint.Style.STROKE
            strokeWidth = 1.2f
        }
        canvas.drawCircle(cx, cy, radius, rimPaint)
    }

    private fun updateCloudsMotion() {
        val cond = activeWeatherCondition()
        if (cond == "fog" || cond == "mist") return
        if (driftingClouds.isEmpty()) {
            rebuildCloudDeck(cond)
        }
        driftingClouds.forEach { cloud ->
            cloud.xRatio += cloud.dir * cloud.speed
            if (cloud.dir > 0f && cloud.xRatio > 1.25f) {
                cloud.xRatio = -0.25f
            } else if (cloud.dir < 0f && cloud.xRatio < -0.25f) {
                cloud.xRatio = 1.25f
            }
        }
    }

    private fun updateWindRibbons() {
        windRibbons.forEach { ribbon ->
            ribbon.phaseOffset += ribbon.speed
            if (ribbon.phaseOffset > 628f) ribbon.phaseOffset = 0f
        }
    }

    private fun drawFlowingWind(canvas: Canvas, rect: RectF) {
        val leftX = rect.left + rect.width() * 0.16f
        val rightX = rect.left + rect.width() * 0.84f
        val spanW = (rightX - leftX).coerceAtLeast(40f)

        windRibbons.forEach { ribbon ->
            val baseY = rect.top + rect.height() * ribbon.yRatio
            val ribbonPath = Path()
            val steps = 28
            for (i in 0..steps) {
                val t = i.toFloat() / steps
                val px = leftX + t * spanW
                val wave = sin((t * Math.PI * 2.4) - ribbon.phaseOffset).toFloat() * ribbon.amp
                val py = baseY + wave
                if (i == 0) ribbonPath.moveTo(px, py) else ribbonPath.lineTo(px, py)
            }

            windRibbonPaint.shader = LinearGradient(
                leftX,
                baseY,
                rightX,
                baseY,
                intArrayOf(
                    Color.TRANSPARENT,
                    Color.argb(ribbon.alpha, 160, 228, 255),
                    Color.argb(ribbon.alpha, 255, 255, 255),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.25f, 0.75f, 1f),
                Shader.TileMode.CLAMP
            )
            windRibbonPaint.strokeWidth = ribbon.strokeW
            canvas.drawPath(ribbonPath, windRibbonPaint)
        }
        windRibbonPaint.shader = null

        weatherParticlePaint.style = Paint.Style.FILL
        particles.take(14).forEach { p ->
            val moteX = leftX + (((p.x / rect.width().coerceAtLeast(1f)) + animPhase * 0.18f) % 1.0f) * spanW
            val moteY = rect.top + rect.height() * (0.22f + p.depth * 0.56f) + sin(animPhase * 2.2f + p.swaySeed) * 3.5f
            weatherParticlePaint.color = Color.argb(210, 220, 245, 255)
            canvas.drawCircle(moteX, moteY, 1.6f + p.depth * 1.4f, weatherParticlePaint)
        }
    }

    private fun drawSunnySun(canvas: Canvas, sx: Float, sy: Float, radius: Float) {
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                sx,
                sy,
                radius * 2.1f,
                intArrayOf(
                    Color.argb(240, 255, 247, 194),
                    Color.argb(200, 255, 214, 10),
                    Color.argb(80, 255, 159, 10),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.35f, 0.7f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(sx, sy, radius * 2.1f, haloPaint)

        val rayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(145, 255, 230, 128)
            strokeWidth = 2.2f
            strokeCap = Paint.Cap.ROUND
        }
        for (i in 0 until 8) {
            val angle = Math.toRadians(spinAngleDeg(System.currentTimeMillis()).toDouble()) + (i * Math.PI / 4.0)
            val x1 = sx + (cos(angle) * (radius * 0.72f)).toFloat()
            val y1 = sy + (sin(angle) * (radius * 0.72f)).toFloat()
            val x2 = sx + (cos(angle) * (radius * 1.52f)).toFloat()
            val y2 = sy + (sin(angle) * (radius * 1.52f)).toFloat()
            canvas.drawLine(x1, y1, x2, y2, rayPaint)
        }
    }

    private fun drawGoldenHourScene(canvas: Canvas, rect: RectF) {
        val sunX = rect.left + rect.width() * 0.25f + sin(animPhase * 0.35f) * 7f
        val sunY = rect.bottom - 1f

        val skyWash = LinearGradient(
            rect.left,
            rect.top,
            rect.right,
            rect.bottom,
            intArrayOf(
                Color.argb(75, 255, 107, 53),
                Color.argb(105, 255, 159, 10),
                Color.argb(125, 255, 214, 10)
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        val washPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = skyWash }
        canvas.drawRect(rect, washPaint)

        val haloRadius = rect.height() * 0.90f
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                sunX,
                sunY,
                haloRadius,
                intArrayOf(
                    Color.argb(235, 255, 240, 184),
                    Color.argb(190, 255, 214, 10),
                    Color.argb(95, 255, 149, 0),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.25f, 0.6f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(sunX, sunY, haloRadius, haloPaint)

        driftingClouds.forEach { c ->
            val cx = rect.left + rect.width() * c.xRatio
            val cy = rect.top + rect.height() * c.yRatio
            drawLushCloud(canvas, cx, cy, c.scale * 0.95f, stormTone = false)
        }
    }

    private fun drawMistDistinctLayer(canvas: Canvas, rect: RectF) {
        val mistTint = LinearGradient(
            rect.left,
            rect.top,
            rect.right,
            rect.bottom,
            intArrayOf(
                Color.argb(45, 145, 200, 232),
                Color.argb(78, 185, 224, 242),
                Color.argb(42, 130, 188, 224)
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        weatherParticlePaint.shader = mistTint
        weatherParticlePaint.style = Paint.Style.FILL
        canvas.drawRect(rect, weatherParticlePaint)
        weatherParticlePaint.shader = null

        val mistLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 2.0f
        }
        for (i in 0 until 4) {
            val baseY = rect.top + rect.height() * (0.24f + i * 0.17f)
            val drift = sin(animPhase * 0.9f + i * 1.4f) * (rect.width() * 0.08f)
            val path = Path()
            val steps = 20
            for (s in 0..steps) {
                val t = s.toFloat() / steps
                val px = rect.left + rect.width() * (0.12f + t * 0.76f) + drift
                val py = baseY + sin(t * Math.PI * 2.0 + animPhase * 1.3f + i).toFloat() * 2.2f
                if (s == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            mistLinePaint.color = Color.argb(120, 215, 238, 250)
            canvas.drawPath(path, mistLinePaint)
        }

        weatherParticlePaint.style = Paint.Style.FILL
        particles.take(22).forEach { p ->
            val alpha = (95 + 65 * sin(animPhase * 1.8f + p.swaySeed)).toInt().coerceIn(45, 175)
            weatherParticlePaint.color = Color.argb(alpha, 218, 238, 250)
            canvas.drawCircle(p.x, p.y, 1.3f + p.depth * 1.1f, weatherParticlePaint)
        }
    }

    private fun drawDenseFogDistinctLayer(canvas: Canvas, rect: RectF) {
        val fogBase = LinearGradient(
            rect.left,
            rect.top,
            rect.left,
            rect.bottom,
            intArrayOf(
                Color.argb(125, 178, 188, 200),
                Color.argb(175, 206, 214, 224),
                Color.argb(145, 165, 176, 190)
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        weatherParticlePaint.shader = fogBase
        weatherParticlePaint.style = Paint.Style.FILL
        canvas.drawRect(rect, weatherParticlePaint)
        weatherParticlePaint.shader = null

        for (i in 0 until 6) {
            val dir = if (i % 2 == 0) 1f else -1f
            val cycle = (((animPhase * 0.045f * dir) + i * 0.21f) % 1.3f + 1.3f) % 1.3f - 0.15f
            val bx = rect.left + cycle * rect.width()
            val by = rect.top + rect.height() * (0.22f + (i % 3) * 0.26f)
            val bankW = rect.width() * 0.42f
            val bankH = rect.height() * 0.34f
            val bankRect = RectF(bx - bankW / 2f, by - bankH / 2f, bx + bankW / 2f, by + bankH / 2f)
            val bankPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(115, 222, 228, 236)
            }
            canvas.drawRoundRect(bankRect, bankH / 2f, bankH / 2f, bankPaint)
        }
    }

    private fun drawFogMistLayer(canvas: Canvas, rect: RectF, cond: String) {
        when (cond) {
            "mist" -> drawMistDistinctLayer(canvas, rect)
            "fog" -> drawDenseFogDistinctLayer(canvas, rect)
            "smoke" -> {
                val smokeGrad = LinearGradient(
                    rect.left,
                    rect.top,
                    rect.right,
                    rect.bottom,
                    intArrayOf(
                        Color.argb(115, 118, 122, 130),
                        Color.argb(155, 152, 156, 164),
                        Color.argb(110, 96, 100, 108)
                    ),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP
                )
                weatherParticlePaint.shader = smokeGrad
                weatherParticlePaint.style = Paint.Style.FILL
                canvas.drawRect(rect, weatherParticlePaint)
                weatherParticlePaint.shader = null
            }
            else -> {
                val hazeGrad = LinearGradient(
                    rect.left,
                    rect.top,
                    rect.right,
                    rect.bottom,
                    intArrayOf(
                        Color.argb(95, 185, 166, 134),
                        Color.argb(130, 214, 196, 162),
                        Color.argb(90, 168, 150, 120)
                    ),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP
                )
                weatherParticlePaint.shader = hazeGrad
                weatherParticlePaint.style = Paint.Style.FILL
                canvas.drawRect(rect, weatherParticlePaint)
                weatherParticlePaint.shader = null
            }
        }
    }

    private fun drawDustStormLayer(canvas: Canvas, rect: RectF) {
        val dustGradient = LinearGradient(
            rect.left,
            rect.top,
            rect.right,
            rect.bottom,
            intArrayOf(
                Color.argb(90, 198, 122, 42),
                Color.argb(120, 224, 152, 64),
                Color.argb(80, 166, 98, 32)
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        weatherParticlePaint.shader = dustGradient
        weatherParticlePaint.style = Paint.Style.FILL
        canvas.drawRect(rect, weatherParticlePaint)
        weatherParticlePaint.shader = null

        weatherParticlePaint.strokeCap = Paint.Cap.ROUND
        for (i in 0 until 7) {
            val sy = rect.top + rect.height() * (0.20f + i * 0.11f) + sin(animPhase * 2.5f + i) * 2f
            val sx = rect.left + (((i * 0.17f) + animPhase * 0.22f) % 1.15f - 0.10f) * rect.width()
            weatherParticlePaint.color = Color.argb(150, 245, 185, 105)
            weatherParticlePaint.strokeWidth = 2.0f
            canvas.drawLine(sx, sy, sx + 22f, sy - 2.5f, weatherParticlePaint)
        }
        weatherParticlePaint.style = Paint.Style.FILL
        particles.forEach { p ->
            val alpha = (130 + 90 * sin(animPhase * 2.0f + p.swaySeed)).toInt().coerceIn(60, 230)
            weatherParticlePaint.color = Color.argb(alpha, 242, 178, 92)
            canvas.drawCircle(p.x, p.y, 1.4f + p.depth * 1.8f, weatherParticlePaint)
        }
    }

    private fun drawThunderstormLayer(canvas: Canvas, rect: RectF) {
        driftingClouds.take(4).forEach { c ->
            val cx = rect.left + rect.width() * c.xRatio
            val cy = rect.top + rect.height() * 0.34f
            drawLushCloud(canvas, cx, cy, c.scale * 0.96f, stormTone = true)
        }

        weatherParticlePaint.strokeCap = Paint.Cap.ROUND
        particles.take(18).forEach { p ->
            weatherParticlePaint.color = Color.argb(180, 115, 205, 255)
            weatherParticlePaint.strokeWidth = 1.6f + p.depth * 1.1f
            val len = 7f + p.depth * 5f
            canvas.drawLine(p.x, p.y, p.x - len * 0.35f, p.y + len, weatherParticlePaint)
        }

        val nowLightning = System.currentTimeMillis()
        if (lightningFlashAlpha <= 0 && nowLightning - lastLightningMs >= 5000L) {
            lastLightningMs = nowLightning
            lightningFlashAlpha = 235
        }

        if (lightningFlashAlpha > 0) {
            val flashOverlay = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb((lightningFlashAlpha * 0.24f).toInt().coerceIn(0, 100), 255, 244, 170)
            }
            canvas.drawRect(rect, flashOverlay)

            val boltX = rect.left + rect.width() * (if (Random.nextBoolean()) 0.34f else 0.66f)
            val boltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(lightningFlashAlpha, 255, 224, 51)
                strokeWidth = 3.6f
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            val path = Path().apply {
                moveTo(boltX + 5f, rect.top + 4f)
                lineTo(boltX - 6f, rect.centerY() - 2f)
                lineTo(boltX + 6f, rect.centerY() + 1f)
                lineTo(boltX - 7f, rect.bottom - 4f)
            }
            canvas.drawPath(path, boltPaint)
            lightningFlashAlpha = (lightningFlashAlpha * 0.78f).toInt()
        }
    }

    private fun drawWeatherLayer(canvas: Canvas, rect: RectF) {
        val cond = activeWeatherCondition()
        val golden = isGoldenHourActive()

        val leftZoneX = rect.left + rect.width() * 0.26f
        val midY = rect.centerY()

        if (cond == "golden_hour" || (golden && cond == "sunny")) {
            drawGoldenHourScene(canvas, rect)
            return
        }

        when (cond) {
            "sunny" -> {
                val pulse = 1.0f + 0.06f * sin(animPhase * 1.4f)
                drawSunnySun(canvas, leftZoneX, midY, rect.height() * 0.34f * pulse)
            }
            "partly_cloudy" -> {
                drawSunnySun(canvas, leftZoneX - 6f, midY - 3f, rect.height() * 0.28f)
                driftingClouds.forEach { c ->
                    val cx = rect.left + rect.width() * c.xRatio
                    val cy = rect.top + rect.height() * c.yRatio
                    drawLushCloud(canvas, cx, cy, c.scale, stormTone = false)
                }
            }
            "grey_sky" -> {
                drawDiffusedCelestialBehindOvercast(canvas, rect)
                driftingClouds.forEach { c ->
                    val cx = rect.left + rect.width() * c.xRatio
                    val cy = rect.top + rect.height() * c.yRatio
                    drawLushCloud(canvas, cx, cy, c.scale, stormTone = false)
                }
            }
            "night_clear" -> {
                val r = rect.height() * 0.24f
                drawNightSky(canvas, rect, leftZoneX, midY, r)
            }
            "clouds" -> {
                driftingClouds.forEach { c ->
                    val cx = rect.left + rect.width() * c.xRatio
                    val cy = rect.top + rect.height() * c.yRatio
                    drawLushCloud(canvas, cx, cy, c.scale, stormTone = false)
                }
            }
            "rain", "drizzle" -> {
                driftingClouds.take(3).forEach { c ->
                    val cx = rect.left + rect.width() * c.xRatio
                    val cy = rect.top + rect.height() * c.yRatio
                    drawLushCloud(canvas, cx, cy, c.scale * 0.85f, stormTone = false)
                }
                weatherParticlePaint.strokeCap = Paint.Cap.ROUND
                particles.forEach { p ->
                    val alpha = if (p.depth > 0.6f) 245 else 155
                    weatherParticlePaint.color = Color.argb(alpha, 100, 210, 255)
                    weatherParticlePaint.strokeWidth = if (cond == "rain") 1.8f + p.depth * 1.3f else 1.2f + p.depth * 0.8f
                    val len = if (cond == "rain") 8f + p.depth * 6f else 5f + p.depth * 4f
                    canvas.drawLine(p.x, p.y, p.x - len * 0.25f, p.y + len, weatherParticlePaint)
                }
            }
            "snow", "hail" -> {
                driftingClouds.take(3).forEach { c ->
                    val cx = rect.left + rect.width() * c.xRatio
                    val cy = rect.top + rect.height() * c.yRatio
                    drawLushCloud(canvas, cx, cy, c.scale * 0.84f, stormTone = false)
                }
                weatherParticlePaint.style = Paint.Style.FILL
                particles.forEach { p ->
                    val alpha = if (p.depth > 0.6f) 250 else 165
                    if (cond == "hail") {
                        weatherParticlePaint.color = Color.argb(alpha, 191, 232, 255)
                        canvas.drawCircle(p.x, p.y, 2.0f + p.depth * 1.6f, weatherParticlePaint)
                    } else {
                        weatherParticlePaint.color = Color.argb(alpha, 255, 255, 255)
                        canvas.drawCircle(p.x, p.y, 1.5f + p.depth * 1.7f, weatherParticlePaint)
                    }
                }
            }
            "thunder" -> {
                drawThunderstormLayer(canvas, rect)
            }
            "fog", "mist", "smoke", "haze" -> {
                drawFogMistLayer(canvas, rect, cond)
            }
            "dust" -> {
                drawDustStormLayer(canvas, rect)
            }
            "windy" -> {
                drawFlowingWind(canvas, rect)
            }
        }
    }

    private fun updateNaturalParticles() {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return

        val cond = activeWeatherCondition()
        val targetCount = if (isExpanded) 42 else 26

        while (particles.size < targetCount) {
            val depth = Random.nextFloat()
            particles.add(
                Particle(
                    x = Random.nextFloat() * w,
                    y = Random.nextFloat() * h,
                    depth = depth,
                    swaySeed = Random.nextFloat() * 6.28f
                )
            )
        }

        particles.forEach { p ->
            when (cond) {
                "snow" -> {
                    val slowFall = 0.42f + p.depth * 0.58f
                    p.y += slowFall
                    p.x += sin(animPhase * 1.4f + p.swaySeed) * 0.45f
                }
                "hail" -> {
                    val hailFall = 1.8f + p.depth * 1.3f
                    p.y += hailFall
                    p.x -= 0.30f
                }
                "drizzle" -> {
                    val drizzleFall = 0.95f + p.depth * 0.80f
                    p.y += drizzleFall
                    p.x -= 0.22f
                }
                "mist" -> {
                    p.x += sin(animPhase * 1.1f + p.swaySeed) * 0.28f
                    p.y += cos(animPhase * 0.9f + p.swaySeed) * 0.18f
                }
                "dust" -> {
                    p.x += 1.5f + p.depth * 1.4f
                    p.y += sin(animPhase * 2.2f + p.swaySeed) * 0.55f
                }
                "windy" -> {
                    p.x += 1.6f + p.depth * 1.3f
                }
                else -> {
                    val rainFall = 1.45f + p.depth * 1.15f
                    p.y += rainFall
                    p.x -= 0.35f
                }
            }

            if (p.y > h) {
                p.y = 0f
                p.x = Random.nextFloat() * w
            }
            if (p.y < 0f) {
                p.y = h.toFloat()
            }
            if (p.x < 0f) p.x = w.toFloat()
            if (p.x > w) p.x = 0f
        }
    }

    data class Particle(var x: Float, var y: Float, val depth: Float, val swaySeed: Float)
}
