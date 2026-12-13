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
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.session.MediaController
import android.os.Build
import android.os.SystemClock
import android.telephony.TelephonyManager
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

class AnimatedNotchWeatherView(
    context: Context,
    private val onRequestRefresh: () -> Unit
) : View(context) {

    private var baseWidthDp = 225
    private var baseHeightDp = 44
    private var topMarginDp = 8
    private var notchStyle = 0
    private var useFahrenheit = false
    private var batteryEdgeGlowEnabled = true
    private var optimizedChargingEnabled = true
    private var chargeLimit80Enabled = false
    private var mediaPillEnabled = true
    private var liveActivityEnabled = true
    private var smartPeekEnabled = true

    private var weatherCondition = "sunny"
    private var forcedWeather = ""
    private var statusNote = ""
    private var isExpanded = false
    private var expandProgress = 0f
    private var expandAnimator: ValueAnimator? = null
    private var activeTab = 0 // 0=Today, 1=14-Day, 2=Radar/Alerts, 3=Places, 4=Match
    private var screenActive = true

    // Notification Peek State & Timer
    private var activePeek: PeekAlert? = null
    private var peekStartMs = 0L
    private var peekDurationMs = 5500L
    private var peekAutoExpanded = false
    private var peekDismissOffsetX = 0f
    private val displayedPeekSignatures = LinkedHashSet<String>()

    // Battery Debounce State (prevents repeated charging pop-ups)
    private var lastChargingState: Boolean? = null
    private var lastChargingTriggerMs = 0L
    private var lastBatteryPct = -1

    private var mediaState = MediaState()
    private var activeMediaController: MediaController? = null
    private var isScrubbingMedia = false
    private var scrubPreviewPosMs = 0L

    private var callState = TelephonyManager.CALL_STATE_IDLE
    private var callStartTimeMs: Long? = null

    private var batteryInfo = BatteryTelemetry()
    private var phase = 0f
    private var frameCounter = 0L

    private var snapshot = WeatherSnapshot(
        areaAndCity = "Locating...",
        condition = "sunny",
        tempC = 25.0,
        feelsLikeC = 26.0,
        highC = 29.0,
        lowC = 18.0,
        humidity = 50,
        windKmh = 10.0,
        windGustKmh = 18.0,
        pressureHpa = 1013.0,
        dewPointC = 14.0,
        visibilityKm = 10.0,
        uvIndex = 3.0,
        precipChance = 10,
        precipSumMm = 0.0,
        aqiUs = 38,
        isDay = true,
        isGoldenHour = false,
        lunarAgeDays = 1.5,
        moonPhaseName = "Day 2 • Waxing Crescent",
        nowcastSummary = "Clear / Dry for next 60m",
        alerts = emptyList(),
        hourly = emptyList(),
        minutely = emptyList(),
        dailyForecast = emptyList()
    )

    private val quickPlaces = ArrayList<QuickLocationItem>()
    private var activeQuickIndex = 0
    private val placeDeleteRects = ArrayList<Pair<Int, RectF>>()
    private val placeSelectRects = ArrayList<Pair<Int, RectF>>()

    private val sports = SportsLive(
        context,
        onChange = { invalidate() },
        onFocusSports = {
            if (isExpanded) {
                activeTab = 4
            } else {
                compactPage = 1
            }
            invalidate()
        },
        isScreenActive = { screenActive }
    )
    private var compactPage = 0
    private var lastGoalTestMs = 0L
    private var touchStartX = 0f
    private var touchStartY = 0f
    private var touchMoved = false

    private val tabRects = Array(5) { RectF() }
    private val prevBtnRect = RectF()
    private val playPauseBtnRect = RectF()
    private val nextBtnRect = RectF()
    private val progressBarRect = RectF()
    private val openAppBtnRect = RectF()
    private val refreshBtnRect = RectF()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edgeBlendPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.0f
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glassLockPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val primaryTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private val secondaryTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#AEAEB2")
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val islandRect = RectF()
    private val leftSplitRect = RectF()
    private val rightSplitRect = RectF()
    private val clipPath = Path()
    private val leftSplitPath = Path()
    private val rightSplitPath = Path()
    private val cardRect = RectF()

    private data class Particle(
        var x: Float,
        var y: Float,
        var speedX: Float,
        var speedY: Float,
        var size: Float,
        var alpha: Int,
        var phaseOffset: Float
    )

    private data class CloudBody(
        var x: Float,
        var yRatio: Float,
        var scale: Float,
        var speed: Float,
        var alpha: Int
    )

    private val particles = ArrayList<Particle>()
    private val clouds = ArrayList<CloudBody>()
    private var lightningAlpha = 0f
    private val lightningBolt = Path()
    private var animator: ValueAnimator? = null

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            setLayerType(LAYER_TYPE_HARDWARE, null)
        }
        initParticles()
        initClouds()
        loadPrefsAndUpdate()
        startAnimator()
    }

    fun setScreenActive(active: Boolean) {
        screenActive = active
        if (!active) {
            animator?.pause()
        } else {
            if (animator == null) startAnimator()
            else if (animator?.isPaused == true) animator?.resume()
            invalidate()
        }
    }

    fun tickLiveActivity() {
        val now = System.currentTimeMillis()
        val peek = activePeek
        if (peek != null) {
            val deadline = min(peek.expiresAtMs, peekStartMs + peekDurationMs)
            if (now >= deadline) {
                dismissActivePeek(autoCollapse = true)
            } else {
                invalidate()
            }
        } else if (callState == TelephonyManager.CALL_STATE_OFFHOOK || (mediaState.active && mediaState.isPlaying)) {
            invalidate()
        }
    }

    private fun dismissActivePeek(autoCollapse: Boolean) {
        val shouldCollapse = autoCollapse || peekAutoExpanded
        activePeek = null
        peekDismissOffsetX = 0f
        peekAutoExpanded = false
        if (shouldCollapse && isExpanded) {
            setExpandedState(false)
        } else {
            invalidate()
        }
    }

    fun showPeekAlertOnce(peek: PeekAlert) {
        if (!smartPeekEnabled) return
        if (displayedPeekSignatures.contains(peek.signature)) {
            return
        }
        displayedPeekSignatures.add(peek.signature)
        if (displayedPeekSignatures.size > 150) {
            val iterator = displayedPeekSignatures.iterator()
            if (iterator.hasNext()) {
                iterator.next()
                iterator.remove()
            }
        }

        val now = System.currentTimeMillis()
        val rawDuration = (peek.expiresAtMs - now).coerceIn(2500L, 10000L)
        peekDurationMs = if (peek.expiresAtMs > now) rawDuration else 5500L
        activePeek = peek.copy(expiresAtMs = now + peekDurationMs)
        peekStartMs = now
        peekDismissOffsetX = 0f

        if (!isExpanded) {
            peekAutoExpanded = true
            setExpandedState(true)
        } else {
            peekAutoExpanded = false
            invalidate()
        }
    }

    fun applyMediaState(state: MediaState, controller: MediaController? = null) {
        mediaState = state
        activeMediaController = controller
        if (!isScrubbingMedia && state.durationMs > 0L) {
            scrubPreviewPosMs = getLiveMediaPositionMs()
        }
        invalidate()
    }

    fun updateCallState(state: Int, startTimeMs: Long?) {
        callState = state
        callStartTimeMs = startTimeMs
        invalidate()
    }

    fun applyBatteryTelemetry(telemetry: BatteryTelemetry) {
        val now = System.currentTimeMillis()
        val prevCharging = lastChargingState
        val chargingChanged = prevCharging == null || prevCharging != telemetry.isCharging
        val pctChanged = lastBatteryPct == -1 || abs(telemetry.percentage - lastBatteryPct) >= 1

        if (!chargingChanged && !pctChanged && (now - lastChargingTriggerMs) < 12000L) {
            batteryInfo = batteryInfo.copy(
                percentage = telemetry.percentage,
                isCharging = telemetry.isCharging
            )
            return
        }

        if (chargingChanged && (now - lastChargingTriggerMs) < 3500L) {
            batteryInfo = batteryInfo.copy(percentage = telemetry.percentage)
            return
        }

        if (chargingChanged) {
            lastChargingTriggerMs = now
        }
        lastChargingState = telemetry.isCharging
        lastBatteryPct = telemetry.percentage
        batteryInfo = telemetry
        invalidate()
    }

    fun setStatusNote(note: String) {
        statusNote = note
        invalidate()
    }

    fun applyWeatherSnapshot(newSnap: WeatherSnapshot) {
        snapshot = newSnap
        statusNote = if (newSnap.isFromOfflineCache) "Offline Cache" else ""
        if (forcedWeather.isEmpty()) {
            weatherCondition = if (newSnap.isGoldenHour && newSnap.condition in listOf("sunny", "partly_cloudy", "night_clear")) {
                "golden_hour"
            } else {
                newSnap.condition
            }
        }
        rebuildQuickPlacesList()
        invalidate()
    }

    private fun rebuildQuickPlacesList() {
        quickPlaces.clear()
        val prefs = context.getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
        val gpsLabel = prefs.getString("detected_location_label", "Current GPS") ?: "Current GPS"
        val gpsLat = prefs.getFloat("gps_cached_lat", 0f).toDouble()
        val gpsLon = prefs.getFloat("gps_cached_lon", 0f).toDouble()
        quickPlaces.add(QuickLocationItem(gpsLabel, gpsLat, gpsLon, isCurrentGps = true))

        val customCity = prefs.getString("custom_city_name", "") ?: ""
        val customLat = prefs.getString("custom_city_lat", "")?.toDoubleOrNull() ?: 0.0
        val customLon = prefs.getString("custom_city_lon", "")?.toDoubleOrNull() ?: 0.0
        if (customCity.isNotBlank() && (customLat != 0.0 || customLon != 0.0)) {
            quickPlaces.add(QuickLocationItem(customCity, customLat, customLon, isCurrentGps = false))
        }

        val presets = listOf(
            QuickLocationItem("Islamabad, PK", 33.6844, 73.0479),
            QuickLocationItem("Karachi, PK", 24.8607, 67.0011),
            QuickLocationItem("Murree Hills, PK", 33.9070, 73.3943),
            QuickLocationItem("London, UK", 51.5072, -0.1276)
        )
        for (p in presets) {
            if (quickPlaces.none { it.label.equals(p.label, ignoreCase = true) }) {
                quickPlaces.add(p)
            }
        }
    }

    fun loadPrefsAndUpdate() {
        try {
            val prefs = context.getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
            baseWidthDp = prefs.getInt("notch_width", 225)
            baseHeightDp = prefs.getInt("notch_height", 44)
            topMarginDp = prefs.getInt("notch_top_margin", 8)
            notchStyle = prefs.getInt("notch_style", 0)
            useFahrenheit = prefs.getBoolean("use_fahrenheit", false)
            batteryEdgeGlowEnabled = prefs.getBoolean("battery_edge_glow", true)
            optimizedChargingEnabled = prefs.getBoolean("optimized_battery_charging", true)
            chargeLimit80Enabled = prefs.getBoolean("charge_limit_80", false)
            mediaPillEnabled = prefs.getBoolean("media_pill_enabled", true)
            liveActivityEnabled = prefs.getBoolean("live_activity_enabled", true)
            smartPeekEnabled = prefs.getBoolean("smart_peek_enabled", true)
            forcedWeather = prefs.getString("forced_weather", "") ?: ""

            if (forcedWeather.isNotEmpty()) {
                weatherCondition = forcedWeather
            } else {
                weatherCondition = if (snapshot.isGoldenHour && snapshot.condition in listOf("sunny", "partly_cloudy", "night_clear")) {
                    "golden_hour"
                } else {
                    snapshot.condition
                }
            }
            val goalTest = prefs.getLong("goal_test_ms", 0L)
            if (goalTest > 0L && goalTest != lastGoalTestMs) {
                lastGoalTestMs = goalTest
                sports.testGoal()
            }
            sports.refresh()
            rebuildQuickPlacesList()
            requestLayout()
            invalidate()
        } catch (ignored: Exception) {
        }
    }

    private fun startAnimator() {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, (2.0 * PI).toFloat()).apply {
            duration = 3200
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                if (!screenActive) return@addUpdateListener
                phase = it.animatedValue as Float
                frameCounter++
                updatePhysics()
                if (activePeek != null && frameCounter % 3L == 0L) {
                    val now = System.currentTimeMillis()
                    val deadline = min(activePeek!!.expiresAtMs, peekStartMs + peekDurationMs)
                    if (now >= deadline) {
                        dismissActivePeek(autoCollapse = true)
                    }
                }
                invalidate()
            }
            start()
        }
    }

    fun stopAnimator() {
        expandAnimator?.cancel()
        animator?.cancel()
        animator = null
        sports.shutdown()
    }

    private fun setExpandedState(expand: Boolean) {
        if (isExpanded == expand && expandAnimator?.isRunning != true) return
        isExpanded = expand
        if (!expand) {
            peekAutoExpanded = false
            isScrubbingMedia = false
            peekDismissOffsetX = 0f
        }
        expandAnimator?.cancel()
        val target = if (isExpanded) 1f else 0f
        expandAnimator = ValueAnimator.ofFloat(expandProgress, target).apply {
            duration = 260
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                expandProgress = it.animatedValue as Float
                requestLayout()
                invalidate()
            }
            start()
        }
    }

    private fun toggleExpand() {
        setExpandedState(!isExpanded)
    }

    private fun formatTemp(tempC: Double): String {
        val v = if (useFahrenheit) (tempC * 9.0 / 5.0) + 32.0 else tempC
        return "${v.toInt()}°"
    }

    private fun formatTempWithUnit(tempC: Double): String {
        val v = if (useFahrenheit) (tempC * 9.0 / 5.0) + 32.0 else tempC
        val u = if (useFahrenheit) "F" else "C"
        return "${v.toInt()}°$u"
    }

    private fun getLiveMediaPositionMs(): Long {
        if (!mediaState.active) return 0L
        val base = mediaState.positionMs.coerceAtLeast(0L)
        if (!mediaState.isPlaying || mediaState.syncedAtElapsedMs <= 0L) {
            return if (mediaState.durationMs > 0L) base.coerceAtMost(mediaState.durationMs) else base
        }
        val elapsedSinceSync = (SystemClock.elapsedRealtime() - mediaState.syncedAtElapsedMs).coerceAtLeast(0L)
        val estimated = base + (elapsedSinceSync * mediaState.playbackSpeed).toLong()
        return if (mediaState.durationMs > 0L) estimated.coerceIn(0L, mediaState.durationMs) else estimated
    }

    private fun computeSeekPositionFromX(tx: Float): Long {
        if (mediaState.durationMs <= 0L || progressBarRect.width() <= 1f) return 0L
        val ratio = ((tx - progressBarRect.left) / progressBarRect.width()).coerceIn(0f, 1f)
        return (mediaState.durationMs * ratio).toLong()
    }

    private fun isSportsVisible(): Boolean = sports.isEnabled() && (sports.hasFollowedMatch() || sports.isBannerActive())

    private fun isNightModeActive(): Boolean {
        return when (weatherCondition) {
            "night_clear" -> true
            "sunny", "golden_hour" -> false
            else -> !snapshot.isDay
        }
    }

    private fun isGoldenHourVisual(): Boolean {
        return weatherCondition == "golden_hour" || (forcedWeather.isEmpty() && snapshot.isGoldenHour)
    }

    private fun backdropAlphaFactor(): Float {
        return (1f - 0.14f * expandProgress).coerceIn(0.84f, 1f)
    }

    private fun scaleColorAlpha(color: Int, factor: Float = backdropAlphaFactor()): Int {
        val a = (Color.alpha(color) * factor).toInt().coerceIn(0, 255)
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }

    private fun centeredTextBaseline(paint: Paint, centerY: Float): Float {
        val fm = paint.fontMetrics
        return centerY - (fm.ascent + fm.descent) / 2f
    }

    private fun initParticles() {
        particles.clear()
        for (i in 0 until 40) {
            particles.add(
                Particle(
                    x = Random.nextFloat(),
                    y = Random.nextFloat(),
                    speedX = Random.nextFloat() * 0.014f + 0.004f,
                    speedY = Random.nextFloat() * 0.024f + 0.012f,
                    size = Random.nextFloat() * 3.0f + 1.4f,
                    alpha = Random.nextInt(135, 250),
                    phaseOffset = Random.nextFloat() * 6.28f
                )
            )
        }
    }

    private fun initClouds() {
        clouds.clear()
        clouds.add(CloudBody(0.18f, 0.28f, 1.08f, 0.0014f, 185))
        clouds.add(CloudBody(0.55f, 0.36f, 1.28f, 0.0010f, 205))
        clouds.add(CloudBody(0.88f, 0.24f, 0.92f, 0.0017f, 165))
    }

    private fun updatePhysics() {
        val isMistOrFog = weatherCondition == "mist" || weatherCondition == "fog" || weatherCondition == "haze"
        for (c in clouds) {
            val speedMult = when {
                weatherCondition == "windy" -> 3.0f
                isMistOrFog -> 0.55f
                else -> 1.0f
            }
            c.x += c.speed * speedMult
            if (c.x > 1.28f) c.x = -0.28f
        }

        for (p in particles) {
            when (weatherCondition) {
                "rain", "thunder" -> {
                    p.y += p.speedY * 2.6f
                    p.x += 0.006f
                    if (p.y > 1.05f) {
                        p.y = -0.05f
                        p.x = Random.nextFloat()
                    }
                }
                "drizzle" -> {
                    p.y += p.speedY * 1.2f
                    p.x += sin(phase + p.phaseOffset) * 0.0022f
                    if (p.y > 1.05f) {
                        p.y = -0.05f
                        p.x = Random.nextFloat()
                    }
                }
                "snow" -> {
                    p.y += p.speedY * 0.55f
                    p.x += sin(phase + p.phaseOffset) * 0.006f
                    if (p.y > 1.05f) {
                        p.y = -0.05f
                        p.x = Random.nextFloat()
                    }
                }
                "hail" -> {
                    p.y += p.speedY * 2.8f
                    p.x -= 0.003f
                    if (p.y > 1.05f) {
                        p.y = -0.05f
                        p.x = Random.nextFloat()
                    }
                }
                "windy", "dust", "haze" -> {
                    p.x += p.speedX * 3.1f
                    p.y += sin(phase * 1.4f + p.phaseOffset) * 0.004f
                    if (p.x > 1.08f) {
                        p.x = -0.08f
                        p.y = Random.nextFloat()
                    }
                }
                "mist", "fog" -> {
                    p.x += p.speedX * 0.45f
                    p.y += sin(phase * 0.6f + p.phaseOffset) * 0.0012f
                    if (p.x > 1.08f) {
                        p.x = -0.08f
                        p.y = Random.nextFloat()
                    }
                }
                else -> {
                    p.y -= p.speedY * 0.22f
                    if (p.y < -0.05f) {
                        p.y = 1.05f
                        p.x = Random.nextFloat()
                    }
                }
            }
        }

        if (weatherCondition == "thunder") {
            if (lightningAlpha > 0.01f) {
                lightningAlpha *= 0.80f
            } else if (frameCounter % 48L == 0L && Random.nextFloat() < 0.55f) {
                lightningAlpha = 1.0f
                regenerateLightningBolt()
            }
        } else {
            lightningAlpha = 0f
        }
    }

    private fun regenerateLightningBolt() {
        lightningBolt.reset()
        val startX = width * (0.28f + Random.nextFloat() * 0.44f)
        lightningBolt.moveTo(startX, 4f)
        var curX = startX
        var curY = 4f
        val segs = 5
        val stepY = (height * 0.86f) / segs
        for (i in 0 until segs) {
            curX += (Random.nextFloat() - 0.5f) * 26f
            curY += stepY
            lightningBolt.lineTo(curX, curY)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val d = resources.displayMetrics.density
        val screenW = resources.displayMetrics.widthPixels
        val effectiveBaseW = if (notchStyle == 3) (baseWidthDp * 0.84f).toInt().coerceAtLeast(130) else baseWidthDp
        val effectiveBaseH = if (notchStyle == 3) (baseHeightDp * 0.82f).toInt().coerceAtLeast(28) else baseHeightDp

        val compactW = (effectiveBaseW * d).toInt()
        val compactH = (effectiveBaseH * d).toInt()

        val expandedW = min((screenW * 0.94f).toInt(), (392 * d).toInt())
        val hasPeek = activePeek != null && System.currentTimeMillis() < min(activePeek!!.expiresAtMs, peekStartMs + peekDurationMs)
        val expandedH = if (hasPeek) {
            (188 * d).toInt()
        } else if (activeTab == 2) {
            (254 * d).toInt()
        } else {
            (242 * d).toInt()
        }

        val w = (compactW + (expandedW - compactW) * expandProgress).toInt()
        val h = (compactH + (expandedH - compactH) * expandProgress).toInt()
        setMeasuredDimension(w, h)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val tx = event.x
        val ty = event.y
        val d = resources.displayMetrics.density
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                touchStartX = tx
                touchStartY = ty
                touchMoved = false
                peekDismissOffsetX = 0f

                val canScrubMedia = isExpanded &&
                    expandProgress > 0.85f &&
                    activePeek == null &&
                    mediaPillEnabled &&
                    mediaState.active &&
                    mediaState.durationMs > 0L

                if (canScrubMedia) {
                    val touchSlopRect = RectF(
                        progressBarRect.left - 8f * d,
                        progressBarRect.top - 12f * d,
                        progressBarRect.right + 8f * d,
                        progressBarRect.bottom + 12f * d
                    )
                    if (touchSlopRect.contains(tx, ty)) {
                        isScrubbingMedia = true
                        scrubPreviewPosMs = computeSeekPositionFromX(tx)
                        invalidate()
                        return true
                    }
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (isScrubbingMedia) {
                    scrubPreviewPosMs = computeSeekPositionFromX(tx)
                    invalidate()
                    return true
                }
                val dx = tx - touchStartX
                val dy = ty - touchStartY
                if (activePeek != null && abs(dx) > 10f * d && abs(dx) > abs(dy)) {
                    peekDismissOffsetX = dx
                    touchMoved = true
                    invalidate()
                    return true
                }
                if (abs(dx) > 20f || abs(dy) > 20f) {
                    touchMoved = true
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (isScrubbingMedia) {
                    val targetPos = computeSeekPositionFromX(tx)
                    scrubPreviewPosMs = targetPos
                    activeMediaController?.transportControls?.seekTo(targetPos)
                    mediaState = mediaState.copy(
                        positionMs = targetPos,
                        syncedAtElapsedMs = SystemClock.elapsedRealtime()
                    )
                    isScrubbingMedia = false
                    invalidate()
                    return true
                }

                val dx = tx - touchStartX
                val dy = ty - touchStartY

                // Left or right swipe immediately dismisses active notification peek
                if (activePeek != null && abs(dx) > 36f * d && abs(dx) > abs(dy)) {
                    dismissActivePeek(autoCollapse = true)
                    return true
                }
                peekDismissOffsetX = 0f

                if (!isExpanded && isSportsVisible() && abs(dx) > 40f && abs(dx) > abs(dy)) {
                    compactPage = if (compactPage == 0) 1 else 0
                    invalidate()
                    return true
                }
                if (touchMoved) {
                    invalidate()
                    return true
                }

                if (isExpanded && expandProgress > 0.85f) {
                    val peek = activePeek
                    if (peek != null && System.currentTimeMillis() < min(peek.expiresAtMs, peekStartMs + peekDurationMs)) {
                        if (openAppBtnRect.contains(tx, ty)) {
                            launchAppByPackage(peek.packageName)
                            dismissActivePeek(autoCollapse = true)
                            return true
                        }
                        return true
                    }

                    if (refreshBtnRect.contains(tx, ty)) {
                        statusNote = "Refreshing..."
                        invalidate()
                        onRequestRefresh()
                        return true
                    }

                    for (i in tabRects.indices) {
                        if (tabRects[i].contains(tx, ty)) {
                            activeTab = i
                            requestLayout()
                            invalidate()
                            return true
                        }
                    }

                    if (activeTab == 3) {
                        for ((idx, rect) in placeDeleteRects) {
                            if (rect.contains(tx, ty) && idx in quickPlaces.indices) {
                                removeQuickPlace(idx)
                                return true
                            }
                        }
                        for ((idx, rect) in placeSelectRects) {
                            if (rect.contains(tx, ty) && idx in quickPlaces.indices) {
                                selectQuickPlace(idx)
                                return true
                            }
                        }
                    }

                    if (mediaPillEnabled && mediaState.active) {
                        if (progressBarRect.contains(tx, ty) && mediaState.durationMs > 0L) {
                            val targetPos = computeSeekPositionFromX(tx)
                            activeMediaController?.transportControls?.seekTo(targetPos)
                            mediaState = mediaState.copy(
                                positionMs = targetPos,
                                syncedAtElapsedMs = SystemClock.elapsedRealtime()
                            )
                            invalidate()
                            return true
                        }
                        if (prevBtnRect.contains(tx, ty)) {
                            activeMediaController?.transportControls?.skipToPrevious()
                            return true
                        }
                        if (playPauseBtnRect.contains(tx, ty)) {
                            if (mediaState.isPlaying) {
                                activeMediaController?.transportControls?.pause()
                            } else {
                                activeMediaController?.transportControls?.play()
                            }
                            return true
                        }
                        if (nextBtnRect.contains(tx, ty)) {
                            activeMediaController?.transportControls?.skipToNext()
                            return true
                        }
                        if (openAppBtnRect.contains(tx, ty)) {
                            launchAppByPackage(mediaState.packageName)
                            return true
                        }
                    }
                }
                toggleExpand()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                peekDismissOffsetX = 0f
                if (isScrubbingMedia) {
                    isScrubbingMedia = false
                    invalidate()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun selectQuickPlace(index: Int) {
        val item = quickPlaces.getOrNull(index) ?: return
        activeQuickIndex = index
        val prefs = context.getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
        if (item.isCurrentGps) {
            prefs.edit()
                .remove("quick_loc_name")
                .remove("quick_loc_lat")
                .remove("quick_loc_lon")
                .putBoolean("use_custom_city", false)
                .apply()
        } else {
            prefs.edit()
                .putString("quick_loc_name", item.label)
                .putFloat("quick_loc_lat", item.lat.toFloat())
                .putFloat("quick_loc_lon", item.lon.toFloat())
                .apply()
        }
        statusNote = "Loading ${item.label}..."
        invalidate()
        onRequestRefresh()
    }

    private fun removeQuickPlace(index: Int) {
        if (index <= 0 || index >= quickPlaces.size) return
        val removed = quickPlaces[index]
        val prefs = context.getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
        if (prefs.getString("custom_city_name", "") == removed.label) {
            prefs.edit().remove("custom_city_name").remove("custom_city_lat").remove("custom_city_lon").apply()
        }
        quickPlaces.removeAt(index)
        if (activeQuickIndex >= quickPlaces.size) activeQuickIndex = 0
        selectQuickPlace(activeQuickIndex)
    }

    private fun launchAppByPackage(pkg: String) {
        if (pkg.isBlank()) return
        try {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (launchIntent != null) {
                context.startActivity(launchIntent)
            }
        } catch (ignored: Exception) {
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 4f) return

        val d = resources.displayMetrics.density
        val pad = 0f
        val isAppleNotch = notchStyle == 1 && expandProgress < 0.25f && topMarginDp <= 2
        val isSplitIsland = notchStyle == 2 && expandProgress < 0.20f

        if (isSplitIsland) {
            drawSplitIsland(canvas, w, h, d, pad)
            draw3DGlassLock(canvas, w / 2f, 2f * d, d)
            return
        }

        val radius = if (expandProgress > 0.25f) {
            (28f * d)
        } else {
            h / 2f
        }

        islandRect.set(0f, 0f, w, h)

        clipPath.reset()
        if (isAppleNotch) {
            val rBottom = 22f * d
            val ear = 10f * d
            clipPath.moveTo(0f, 0f)
            clipPath.lineTo(w, 0f)
            clipPath.quadTo(w - ear, 0f, w - ear, ear)
            clipPath.lineTo(w - ear, h - rBottom)
            clipPath.quadTo(w - ear, h, w - ear - rBottom, h)
            clipPath.lineTo(ear + rBottom, h)
            clipPath.quadTo(ear, h, ear, h - rBottom)
            clipPath.lineTo(ear, ear)
            clipPath.quadTo(ear, 0f, 0f, 0f)
            clipPath.close()
        } else {
            clipPath.addRoundRect(islandRect, radius, radius, Path.Direction.CW)
        }

        canvas.save()
        canvas.clipPath(clipPath)

        drawAtmosphericBackdrop(canvas, w, h)
        drawWeatherLayers(canvas, w, h, d)
        drawScreenEdgeBlend(canvas, w, h, d, radius)

        if (expandProgress < 0.35f) {
            drawCompactIslandContent(canvas, w, h, d)
        } else {
            drawExpandedDashboard(canvas, w, h, d)
        }

        canvas.restore()
        drawOutlineAndBatteryGlow(canvas, w, h, d, radius, isAppleNotch)
        draw3DGlassLock(canvas, w / 2f, 2f * d, d)
    }

    private fun drawScreenEdgeBlend(canvas: Canvas, w: Float, h: Float, d: Float, radius: Float) {
        val blendDepth = min(h * 0.24f, 9f * d)
        if (blendDepth <= 1f) return

        edgeBlendPaint.shader = LinearGradient(
            0f,
            0f,
            0f,
            blendDepth,
            intArrayOf(Color.argb(120, 0, 0, 0), Color.TRANSPARENT),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, blendDepth, edgeBlendPaint)

        edgeBlendPaint.shader = LinearGradient(
            0f,
            h - blendDepth,
            0f,
            h,
            intArrayOf(Color.TRANSPARENT, Color.argb(115, 0, 0, 0)),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, h - blendDepth, w, h, edgeBlendPaint)

        val sideBlend = min(w * 0.10f, max(radius * 0.65f, 14f * d))
        edgeBlendPaint.shader = LinearGradient(
            0f,
            0f,
            sideBlend,
            0f,
            intArrayOf(Color.argb(110, 0, 0, 0), Color.TRANSPARENT),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, sideBlend, h, edgeBlendPaint)

        edgeBlendPaint.shader = LinearGradient(
            w - sideBlend,
            0f,
            w,
            0f,
            intArrayOf(Color.TRANSPARENT, Color.argb(110, 0, 0, 0)),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(w - sideBlend, 0f, w, h, edgeBlendPaint)
        edgeBlendPaint.shader = null
    }

    private fun draw3DGlassLock(canvas: Canvas, centerX: Float, topY: Float, d: Float) {
        val lockW = 16f * d
        val lockH = 12.5f * d
        val bodyTop = topY + 5.2f * d
        val bodyRect = RectF(centerX - lockW / 2f, bodyTop, centerX + lockW / 2f, bodyTop + lockH)
        val bodyRadius = 4.2f * d

        glassLockPaint.style = Paint.Style.FILL
        glassLockPaint.shader = null
        glassLockPaint.color = Color.argb(120, 0, 0, 0)
        canvas.drawRoundRect(
            bodyRect.left,
            bodyRect.top + 1.5f * d,
            bodyRect.right,
            bodyRect.bottom + 1.5f * d,
            bodyRadius,
            bodyRadius,
            glassLockPaint
        )

        val shackleW = 8.4f * d
        val shackleH = 6.5f * d
        val shackleShiftX = if (isExpanded) 1.6f * d else 0f
        val shackleRect = RectF(
            centerX - shackleW / 2f + shackleShiftX,
            bodyTop - shackleH + 1.2f * d,
            centerX + shackleW / 2f + shackleShiftX,
            bodyTop + 2.5f * d
        )
        glassLockPaint.style = Paint.Style.STROKE
        glassLockPaint.strokeWidth = 2.0f * d
        glassLockPaint.strokeCap = Paint.Cap.ROUND
        glassLockPaint.shader = LinearGradient(
            shackleRect.left,
            shackleRect.top,
            shackleRect.right,
            shackleRect.bottom,
            intArrayOf(
                Color.argb(235, 255, 255, 255),
                Color.argb(135, 195, 225, 255),
                Color.argb(210, 255, 255, 255)
            ),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawArc(shackleRect, 180f, 180f, false, glassLockPaint)
        glassLockPaint.shader = null

        glassLockPaint.style = Paint.Style.FILL
        val accentTint = when {
            batteryInfo.isCharging -> Color.argb(145, 48, 209, 88)
            isExpanded -> Color.argb(150, 100, 210, 255)
            else -> Color.argb(125, 190, 215, 245)
        }
        glassLockPaint.shader = LinearGradient(
            bodyRect.left,
            bodyRect.top,
            bodyRect.right,
            bodyRect.bottom,
            intArrayOf(
                Color.argb(180, 255, 255, 255),
                accentTint,
                Color.argb(130, 14, 20, 32)
            ),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(bodyRect, bodyRadius, bodyRadius, glassLockPaint)
        glassLockPaint.shader = null

        glassLockPaint.color = Color.argb(170, 255, 255, 255)
        canvas.drawRoundRect(
            bodyRect.left + 2.2f * d,
            bodyRect.top + 1.4f * d,
            bodyRect.right - 2.2f * d,
            bodyRect.top + 4.2f * d,
            2f * d,
            2f * d,
            glassLockPaint
        )

        glassLockPaint.style = Paint.Style.STROKE
        glassLockPaint.strokeWidth = 0.8f * d
        glassLockPaint.color = Color.argb(110, 180, 205, 235)
        canvas.drawRoundRect(bodyRect, bodyRadius, bodyRadius, glassLockPaint)

        glassLockPaint.style = Paint.Style.FILL
        glassLockPaint.color = Color.argb(225, 10, 15, 24)
        val khCx = bodyRect.centerX()
        val khCy = bodyRect.centerY() + 0.5f * d
        canvas.drawCircle(khCx, khCy - 0.8f * d, 1.35f * d, glassLockPaint)
        canvas.drawRoundRect(
            khCx - 0.75f * d,
            khCy - 0.2f * d,
            khCx + 0.75f * d,
            khCy + 2.8f * d,
            0.5f * d,
            0.5f * d,
            glassLockPaint
        )
    }

    private fun drawSplitIsland(canvas: Canvas, w: Float, h: Float, d: Float, pad: Float) {
        val gap = 36f * d
        val sideW = ((w - gap) / 2f).coerceAtLeast(36f * d)
        val r = h / 2f

        leftSplitRect.set(pad, pad, sideW, h)
        rightSplitRect.set(w - sideW, pad, w, h)

        leftSplitPath.reset()
        leftSplitPath.addRoundRect(leftSplitRect, r, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(leftSplitPath)
        drawAtmosphericBackdrop(canvas, w, h)
        drawScreenEdgeBlend(canvas, w, h, d, r)
        val glyphR = (8.5f * d).coerceAtMost(h * 0.24f)
        drawMiniWeatherGlyph(canvas, leftSplitRect.left + 10f * d + glyphR, leftSplitRect.centerY(), glyphR)
        primaryTextPaint.textSize = (12.5f * d).coerceIn(11f, h * 0.36f)
        primaryTextPaint.textAlign = Paint.Align.LEFT
        val tStr = formatTemp(snapshot.tempC)
        canvas.drawText(
            tStr,
            leftSplitRect.left + 15f * d + glyphR * 2f,
            centeredTextBaseline(primaryTextPaint, leftSplitRect.centerY()),
            primaryTextPaint
        )
        canvas.restore()

        rightSplitPath.reset()
        rightSplitPath.addRoundRect(rightSplitRect, r, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(rightSplitPath)
        drawAtmosphericBackdrop(canvas, w, h)
        drawScreenEdgeBlend(canvas, w, h, d, r)
        primaryTextPaint.textSize = (11.5f * d).coerceIn(10f, h * 0.33f)
        primaryTextPaint.textAlign = Paint.Align.CENTER
        val rightLabel = when {
            callState == TelephonyManager.CALL_STATE_OFFHOOK -> "CALL"
            mediaPillEnabled && mediaState.active && mediaState.isPlaying -> "♫"
            else -> "${snapshot.humidity}%"
        }
        canvas.drawText(
            rightLabel,
            rightSplitRect.centerX(),
            centeredTextBaseline(primaryTextPaint, rightSplitRect.centerY()),
            primaryTextPaint
        )
        canvas.restore()
    }

    private fun applyBackdropTransparency(colors: IntArray): IntArray {
        val factor = backdropAlphaFactor()
        return IntArray(colors.size) { idx ->
            scaleColorAlpha(colors[idx], factor)
        }
    }

    private fun drawAtmosphericBackdrop(canvas: Canvas, w: Float, h: Float) {
        val isNight = isNightModeActive()
        val isGolden = isGoldenHourVisual()
        val alphaFactor = backdropAlphaFactor()

        val rawColors = when {
            isGolden -> intArrayOf(
                Color.parseColor("#FF7A18"),
                Color.parseColor("#AF3E4D"),
                Color.parseColor("#04060A")
            )
            weatherCondition == "sunny" -> intArrayOf(
                Color.parseColor("#1B82E6"),
                Color.parseColor("#0D47A1"),
                Color.parseColor("#03060C")
            )
            weatherCondition == "partly_cloudy" -> if (isNight) {
                intArrayOf(Color.parseColor("#040812"), Color.parseColor("#0D1526"), Color.parseColor("#020408"))
            } else {
                intArrayOf(Color.parseColor("#1E6EC7"), Color.parseColor("#19304F"), Color.parseColor("#04070E"))
            }
            weatherCondition == "night_clear" -> intArrayOf(
                Color.parseColor("#02040A"),
                Color.parseColor("#070E1F"),
                Color.parseColor("#010205")
            )
            weatherCondition == "thunder" -> intArrayOf(
                Color.parseColor("#0A0C16"),
                Color.parseColor("#161126"),
                Color.parseColor("#030408")
            )
            weatherCondition == "rain" || weatherCondition == "drizzle" -> intArrayOf(
                Color.parseColor("#08111C"),
                Color.parseColor("#101F30"),
                Color.parseColor("#03060B")
            )
            weatherCondition == "snow" || weatherCondition == "hail" -> intArrayOf(
                Color.parseColor("#101C2B"),
                Color.parseColor("#1C2E42"),
                Color.parseColor("#05090F")
            )
            weatherCondition == "mist" -> intArrayOf(
                Color.parseColor("#141E28"),
                Color.parseColor("#212F3D"),
                Color.parseColor("#05080C")
            )
            weatherCondition == "fog" -> intArrayOf(
                Color.parseColor("#191D24"),
                Color.parseColor("#262B33"),
                Color.parseColor("#06080B")
            )
            weatherCondition == "dust" || weatherCondition == "haze" -> intArrayOf(
                Color.parseColor("#2E1F0F"),
                Color.parseColor("#452F17"),
                Color.parseColor("#090603")
            )
            else -> if (isNight) {
                intArrayOf(Color.parseColor("#060A12"), Color.parseColor("#0D1420"), Color.parseColor("#020407"))
            } else {
                intArrayOf(Color.parseColor("#0D131D"), Color.parseColor("#172030"), Color.parseColor("#04060A"))
            }
        }

        val colors = applyBackdropTransparency(rawColors)
        bgPaint.shader = LinearGradient(0f, 0f, w, h, colors, null, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, bgPaint)
        bgPaint.shader = null

        if (lightningAlpha > 0.02f) {
            val flashAlpha = (lightningAlpha * 165f * alphaFactor).toInt().coerceIn(0, 255)
            particlePaint.color = Color.argb(flashAlpha, 215, 232, 255)
            canvas.drawRect(0f, 0f, w, h, particlePaint)
        }
    }

    private fun drawWeatherLayers(canvas: Canvas, w: Float, h: Float, d: Float) {
        val isNight = isNightModeActive()
        val isGolden = isGoldenHourVisual()
        val alphaFactor = backdropAlphaFactor()

        when {
            isGolden -> drawGoldenHourSun(canvas, w, h)
            weatherCondition == "sunny" -> drawSunAndRays(canvas, w, h)
            weatherCondition == "partly_cloudy" -> {
                if (isNight) {
                    drawTwinklingStars(canvas, w, h)
                    drawRealisticMoon(canvas, w * 0.22f, h * 0.34f, min(w, h) * 0.24f)
                } else {
                    drawSunAndRays(canvas, w * 0.85f, h * 0.85f)
                }
                drawMovingClouds(canvas, w, h, scaleColorAlpha(Color.argb(190, 244, 248, 255), alphaFactor))
            }
            weatherCondition == "night_clear" -> {
                drawTwinklingStars(canvas, w, h)
                drawRealisticMoon(canvas, w * 0.22f, h * 0.36f, min(w, h) * 0.25f)
            }
            weatherCondition == "clouds" || weatherCondition == "grey_sky" -> {
                if (isNight) {
                    drawTwinklingStars(canvas, w, h)
                    drawRealisticMoon(canvas, w * 0.20f, h * 0.32f, min(w, h) * 0.20f)
                }
                val cloudTint = if (isNight) Color.argb(165, 145, 160, 188) else Color.argb(205, 224, 232, 244)
                drawMovingClouds(canvas, w, h, scaleColorAlpha(cloudTint, alphaFactor))
            }
            weatherCondition == "rain" -> {
                drawMovingClouds(canvas, w, h, scaleColorAlpha(Color.argb(185, 88, 110, 136), alphaFactor))
                drawRainStreaks(canvas, w, h, heavy = true)
            }
            weatherCondition == "drizzle" -> {
                drawMovingClouds(canvas, w, h, scaleColorAlpha(Color.argb(165, 124, 145, 172), alphaFactor))
                drawRainStreaks(canvas, w, h, heavy = false)
            }
            weatherCondition == "thunder" -> {
                drawMovingClouds(canvas, w, h, scaleColorAlpha(Color.argb(205, 58, 65, 88), alphaFactor))
                drawRainStreaks(canvas, w, h, heavy = true)
                if (lightningAlpha > 0.05f) {
                    particlePaint.style = Paint.Style.STROKE
                    particlePaint.strokeWidth = 2.6f * d
                    particlePaint.color = Color.argb((lightningAlpha * 255f * alphaFactor).toInt().coerceIn(0, 255), 255, 250, 200)
                    canvas.drawPath(lightningBolt, particlePaint)
                    particlePaint.style = Paint.Style.FILL
                }
            }
            weatherCondition == "snow" -> {
                drawMovingClouds(canvas, w, h, scaleColorAlpha(Color.argb(120, 195, 215, 235), alphaFactor))
                drawSnowflakes(canvas, w, h)
            }
            weatherCondition == "hail" -> {
                drawMovingClouds(canvas, w, h, scaleColorAlpha(Color.argb(145, 130, 155, 180), alphaFactor))
                drawHailstones(canvas, w, h)
            }
            weatherCondition == "mist" -> {
                drawMistOrFogLayer(canvas, w, h, isDenseFog = false)
            }
            weatherCondition == "fog" -> {
                drawMistOrFogLayer(canvas, w, h, isDenseFog = true)
            }
            weatherCondition == "windy" -> {
                drawMovingClouds(canvas, w, h, scaleColorAlpha(Color.argb(155, 220, 232, 245), alphaFactor))
                drawWindRibbons(canvas, w, h, d)
            }
            weatherCondition == "dust" || weatherCondition == "haze" -> {
                drawDustSwirls(canvas, w, h)
            }
        }
    }

    private fun drawMistOrFogLayer(canvas: Canvas, w: Float, h: Float, isDenseFog: Boolean) {
        val alphaFactor = backdropAlphaFactor()
        val bandCount = if (isDenseFog) 5 else 3
        for (i in 0 until bandCount) {
            val yFrac = 0.22f + i * (0.65f / bandCount)
            val cy = h * yFrac + sin(phase * (if (isDenseFog) 0.55f else 0.9f) + i * 1.4f) * (h * 0.05f)
            val bandH = if (isDenseFog) h * 0.34f else h * 0.20f
            val alpha = ((if (isDenseFog) 125 else 72) * alphaFactor).toInt().coerceIn(0, 255)
            val mistColor = if (isDenseFog) {
                Color.argb(alpha, 215, 220, 226)
            } else {
                Color.argb(alpha, 195, 222, 242)
            }
            particlePaint.shader = LinearGradient(
                0f,
                cy - bandH / 2f,
                0f,
                cy + bandH / 2f,
                intArrayOf(Color.TRANSPARENT, mistColor, Color.TRANSPARENT),
                null,
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, cy - bandH / 2f, w, cy + bandH / 2f, particlePaint)
        }
        particlePaint.shader = null

        for (p in particles.take(if (isDenseFog) 24 else 14)) {
            val px = p.x * w
            val py = p.y * h
            val r = p.size * (if (isDenseFog) 4.2f else 2.5f)
            val a = ((if (isDenseFog) 55 else 42) * alphaFactor).toInt().coerceIn(0, 255)
            particlePaint.color = if (isDenseFog) {
                Color.argb(a, 228, 232, 238)
            } else {
                Color.argb(a, 200, 230, 250)
            }
            canvas.drawCircle(px, py, r, particlePaint)
        }
    }

    private fun drawGoldenHourSun(canvas: Canvas, w: Float, h: Float) {
        val alphaFactor = backdropAlphaFactor()
        val cx = w * 0.80f
        val cy = h * 0.68f
        val baseR = min(w, h) * 0.34f
        val pulse = 1.0f + 0.07f * sin(phase * 1.2f)

        particlePaint.shader = RadialGradient(
            cx,
            cy,
            baseR * 2.8f * pulse,
            intArrayOf(
                Color.argb((225f * alphaFactor).toInt().coerceIn(0, 255), 255, 214, 102),
                Color.argb((125f * alphaFactor).toInt().coerceIn(0, 255), 255, 118, 56),
                Color.TRANSPARENT
            ),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, baseR * 2.8f * pulse, particlePaint)
        particlePaint.shader = null

        particlePaint.shader = LinearGradient(
            cx,
            cy - baseR,
            cx,
            cy + baseR,
            intArrayOf(
                scaleColorAlpha(Color.parseColor("#FFF0A6"), alphaFactor),
                scaleColorAlpha(Color.parseColor("#FF8A3D"), alphaFactor)
            ),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, baseR * 0.90f, particlePaint)
        particlePaint.shader = null
    }

    private fun drawSunAndRays(canvas: Canvas, w: Float, h: Float) {
        val alphaFactor = backdropAlphaFactor()
        val cx = w * 0.82f
        val cy = h * 0.35f
        val sunR = min(w, h) * 0.25f
        val pulse = 1.0f + 0.05f * sin(phase * 1.4f)

        particlePaint.shader = RadialGradient(
            cx,
            cy,
            sunR * 2.6f * pulse,
            intArrayOf(
                Color.argb((185f * alphaFactor).toInt().coerceIn(0, 255), 255, 228, 115),
                Color.argb((72f * alphaFactor).toInt().coerceIn(0, 255), 255, 179, 0),
                Color.TRANSPARENT
            ),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, sunR * 2.6f * pulse, particlePaint)
        particlePaint.shader = null

        particlePaint.style = Paint.Style.STROKE
        particlePaint.strokeCap = Paint.Cap.ROUND
        particlePaint.strokeWidth = max(1.6f, sunR * 0.10f)
        particlePaint.color = Color.argb((120f * alphaFactor).toInt().coerceIn(0, 255), 255, 224, 102)
        for (i in 0 until 8) {
            val angle = phase * 0.35f + (i * PI / 4.0).toFloat()
            val innerR = sunR * 1.25f
            val outerR = sunR * 1.55f
            canvas.drawLine(
                cx + cos(angle) * innerR,
                cy + sin(angle) * innerR,
                cx + cos(angle) * outerR,
                cy + sin(angle) * outerR,
                particlePaint
            )
        }
        particlePaint.style = Paint.Style.FILL

        particlePaint.color = scaleColorAlpha(Color.parseColor("#FFD60A"), alphaFactor)
        canvas.drawCircle(cx, cy, sunR, particlePaint)
    }

    private fun drawTwinklingStars(canvas: Canvas, w: Float, h: Float) {
        val alphaFactor = backdropAlphaFactor()
        for (i in 0 until 18) {
            val sx = ((i * 73 + 19) % 100) / 100f * w
            val sy = ((i * 41 + 11) % 100) / 100f * h
            val twinkle = (0.35f + 0.65f * abs(sin(phase * 1.4f + i))).coerceIn(0.2f, 1.0f)
            particlePaint.color = Color.argb((twinkle * 225f * alphaFactor).toInt().coerceIn(0, 255), 235, 244, 255)
            canvas.drawCircle(sx, sy, if (i % 3 == 0) 2.2f else 1.4f, particlePaint)
        }
    }

    private fun drawRealisticMoon(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        val alphaFactor = backdropAlphaFactor()
        val age = snapshot.lunarAgeDays
        val frac = (age / 29.530588853).toFloat().coerceIn(0f, 1f)

        particlePaint.shader = RadialGradient(
            cx,
            cy,
            radius * 2.1f,
            intArrayOf(Color.argb((85f * alphaFactor).toInt().coerceIn(0, 255), 215, 232, 255), Color.TRANSPARENT),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius * 2.1f, particlePaint)
        particlePaint.shader = null

        val moonSave = canvas.save()
        val moonClip = Path().apply { addCircle(cx, cy, radius, Path.Direction.CW) }
        canvas.clipPath(moonClip)

        particlePaint.color = scaleColorAlpha(Color.parseColor("#F5F7FA"), alphaFactor)
        canvas.drawCircle(cx, cy, radius, particlePaint)

        particlePaint.color = Color.argb((34f * alphaFactor).toInt().coerceIn(0, 255), 145, 158, 178)
        canvas.drawCircle(cx - radius * 0.28f, cy - radius * 0.18f, radius * 0.22f, particlePaint)
        canvas.drawCircle(cx + radius * 0.22f, cy + radius * 0.24f, radius * 0.16f, particlePaint)

        val shadowShift = if (frac <= 0.5f) {
            -radius * 2.0f * (frac / 0.5f)
        } else {
            radius * 2.0f * ((1.0f - frac) / 0.5f)
        }
        particlePaint.color = Color.argb((235f * alphaFactor).toInt().coerceIn(0, 255), 8, 14, 28)
        canvas.drawCircle(cx + shadowShift, cy, radius * 1.03f, particlePaint)

        canvas.restoreToCount(moonSave)
    }

    private fun drawMovingClouds(canvas: Canvas, w: Float, h: Float, color: Int) {
        val baseR = Color.red(color)
        val baseG = Color.green(color)
        val baseB = Color.blue(color)
        val baseA = Color.alpha(color)

        for (c in clouds) {
            val cx = c.x * w
            val cy = c.yRatio * h
            val r = min(w, h) * 0.22f * c.scale
            val bob = sin(phase * 0.8f + c.x * 4f) * (r * 0.08f)
            val yPos = cy + bob

            particlePaint.shader = LinearGradient(
                cx,
                yPos - r * 1.1f,
                cx,
                yPos + r * 0.7f,
                intArrayOf(
                    Color.argb(baseA, min(255, baseR + 18), min(255, baseG + 18), min(255, baseB + 18)),
                    Color.argb((baseA * 0.85f).toInt(), max(0, baseR - 22), max(0, baseG - 22), max(0, baseB - 20))
                ),
                null,
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, yPos, r, particlePaint)
            canvas.drawCircle(cx - r * 0.72f, yPos + r * 0.18f, r * 0.76f, particlePaint)
            canvas.drawCircle(cx + r * 0.78f, yPos + r * 0.16f, r * 0.82f, particlePaint)
            canvas.drawCircle(cx + r * 0.22f, yPos - r * 0.32f, r * 0.68f, particlePaint)
            canvas.drawRoundRect(
                RectF(cx - r * 1.15f, yPos + r * 0.12f, cx + r * 1.25f, yPos + r * 0.76f),
                r * 0.34f,
                r * 0.34f,
                particlePaint
            )
            particlePaint.shader = null
        }
    }

    private fun drawRainStreaks(canvas: Canvas, w: Float, h: Float, heavy: Boolean) {
        val alphaFactor = backdropAlphaFactor()
        particlePaint.strokeCap = Paint.Cap.ROUND
        particlePaint.strokeWidth = if (heavy) 2.2f else 1.4f
        val windSlant = (snapshot.windKmh.coerceIn(0.0, 60.0) / 60.0).toFloat() * 5.5f + 2.5f
        val count = if (heavy) particles.size else 20
        for (i in 0 until count) {
            val p = particles[i]
            val sx = p.x * w
            val sy = p.y * h
            val len = if (heavy) 16f else 9f
            val ex = sx + windSlant
            val ey = sy + len
            val topAlpha = ((if (heavy) 65 else 40) * alphaFactor).toInt().coerceIn(0, 255)
            val botAlpha = ((if (heavy) 225 else 160) * alphaFactor).toInt().coerceIn(0, 255)
            particlePaint.shader = LinearGradient(
                sx,
                sy,
                ex,
                ey,
                intArrayOf(
                    Color.argb(topAlpha, 150, 215, 255),
                    Color.argb(botAlpha, 115, 198, 255)
                ),
                null,
                Shader.TileMode.CLAMP
            )
            canvas.drawLine(sx, sy, ex, ey, particlePaint)
        }
        particlePaint.shader = null
    }

    private fun drawSnowflakes(canvas: Canvas, w: Float, h: Float) {
        val alphaFactor = backdropAlphaFactor()
        for (p in particles) {
            val fx = p.x * w
            val fy = p.y * h
            val rad = p.size * 1.25f
            val a = (p.alpha * alphaFactor).toInt().coerceIn(0, 255)
            particlePaint.color = Color.argb((a * 0.32f).toInt(), 210, 235, 255)
            canvas.drawCircle(fx, fy, rad * 1.85f, particlePaint)
            particlePaint.color = Color.argb(a, 255, 255, 255)
            canvas.drawCircle(fx, fy, rad, particlePaint)
        }
    }

    private fun drawHailstones(canvas: Canvas, w: Float, h: Float) {
        val alphaFactor = backdropAlphaFactor()
        for (p in particles) {
            val hx = p.x * w
            val hy = p.y * h
            val rad = p.size * 1.35f
            particlePaint.color = Color.argb((235f * alphaFactor).toInt().coerceIn(0, 255), 195, 230, 255)
            canvas.drawCircle(hx, hy, rad, particlePaint)
            particlePaint.color = Color.argb((210f * alphaFactor).toInt().coerceIn(0, 255), 255, 255, 255)
            canvas.drawCircle(hx - rad * 0.28f, hy - rad * 0.28f, rad * 0.38f, particlePaint)
        }
    }

    private fun drawWindRibbons(canvas: Canvas, w: Float, h: Float, d: Float) {
        val alphaFactor = backdropAlphaFactor()
        particlePaint.style = Paint.Style.STROKE
        particlePaint.strokeWidth = 1.8f * d
        particlePaint.color = Color.argb((145f * alphaFactor).toInt().coerceIn(0, 255), 215, 238, 255)
        for (i in 0 until 4) {
            val yBase = h * (0.25f + i * 0.18f)
            val path = Path()
            path.moveTo(0f, yBase)
            var x = 0f
            while (x <= w) {
                val y = yBase + sin((x / w) * 8f + phase * 2.5f + i) * (3.5f * d)
                path.lineTo(x, y)
                x += 12f
            }
            canvas.drawPath(path, particlePaint)
        }
        particlePaint.style = Paint.Style.FILL
    }

    private fun drawDustSwirls(canvas: Canvas, w: Float, h: Float) {
        val alphaFactor = backdropAlphaFactor()
        for (p in particles) {
            particlePaint.color = Color.argb((150f * alphaFactor).toInt().coerceIn(0, 255), 235, 190, 120)
            canvas.drawCircle(p.x * w, p.y * h, p.size * 1.3f, particlePaint)
        }
    }

    private fun drawCompactIslandContent(canvas: Canvas, w: Float, h: Float, d: Float) {
        val padX = 12f * d
        val centerY = h / 2f

        if (sports.isBannerActive()) {
            sports.drawBanner(canvas, RectF(0f, 0f, w, h))
            return
        }
        if (isSportsVisible() && compactPage == 1) {
            sports.drawScorecard(canvas, RectF(0f, 0f, w, h))
            return
        }

        if (liveActivityEnabled && callState == TelephonyManager.CALL_STATE_OFFHOOK) {
            val elapsedSec = ((System.currentTimeMillis() - (callStartTimeMs ?: System.currentTimeMillis())) / 1000L).toInt()
            val mins = elapsedSec / 60
            val secs = elapsedSec % 60
            val timerStr = String.format(Locale.US, "%02d:%02d", mins, secs)

            primaryTextPaint.textSize = (12.5f * d).coerceIn(11f, h * 0.36f)
            primaryTextPaint.textAlign = Paint.Align.LEFT
            primaryTextPaint.color = Color.parseColor("#30D158")
            val baseY = centeredTextBaseline(primaryTextPaint, centerY)
            canvas.drawText("● $timerStr", padX, baseY, primaryTextPaint)
            primaryTextPaint.color = Color.WHITE

            primaryTextPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(formatTemp(snapshot.tempC), w - padX, baseY, primaryTextPaint)
            return
        }

        if (isSportsVisible() && mediaPillEnabled && mediaState.active) {
            sports.drawCompactText(canvas, RectF(0f, 0f, w, h), padX)
            drawMiniEqualizer(canvas, w - padX - 14f * d, centerY, d, mediaState.isPlaying)
            return
        }

        if (mediaPillEnabled && mediaState.active) {
            val artSize = (h - 14f * d).coerceAtLeast(16f * d)
            val artRect = RectF(padX, centerY - artSize / 2f, padX + artSize, centerY + artSize / 2f)
            val thumb = mediaState.artwork ?: mediaState.appIcon
            if (thumb != null) {
                val clip = Path().apply { addRoundRect(artRect, 6f * d, 6f * d, Path.Direction.CW) }
                canvas.save()
                canvas.clipPath(clip)
                canvas.drawBitmap(thumb, null, artRect, null)
                canvas.restore()
            } else {
                badgePaint.color = Color.parseColor("#FF2D55")
                canvas.drawRoundRect(artRect, 6f * d, 6f * d, badgePaint)
            }

            drawMiniEqualizer(canvas, w - padX - 14f * d, centerY, d, mediaState.isPlaying)

            val textLeft = artRect.right + 7f * d
            val textRight = w - padX - 20f * d
            val availW = (textRight - textLeft).coerceAtLeast(24f * d)
            primaryTextPaint.textSize = (12f * d).coerceIn(10.5f, h * 0.34f)
            primaryTextPaint.textAlign = Paint.Align.LEFT
            val trackLabel = ellipsizeText(mediaState.title.ifBlank { "Playing Media" }, primaryTextPaint, availW)
            canvas.drawText(trackLabel, textLeft, centeredTextBaseline(primaryTextPaint, centerY), primaryTextPaint)
            return
        }

        val iconR = (9.0f * d).coerceAtMost(h * 0.25f)
        val iconCx = padX + iconR
        drawMiniWeatherGlyph(canvas, iconCx, centerY, iconR)

        val tempStr = formatTemp(snapshot.tempC)
        primaryTextPaint.textSize = (13.5f * d).coerceIn(11f, h * 0.38f)
        primaryTextPaint.textAlign = Paint.Align.RIGHT
        primaryTextPaint.color = Color.WHITE
        val tempBaseline = centeredTextBaseline(primaryTextPaint, centerY)
        canvas.drawText(tempStr, w - padX, tempBaseline, primaryTextPaint)

        val tempWidth = primaryTextPaint.measureText(tempStr)
        val badgeRight = w - padX - tempWidth - 6f * d
        val badgeLeft = iconCx + iconR + 6f * d
        val topAlert = snapshot.alerts.firstOrNull()
        if (topAlert != null && badgeRight - badgeLeft >= 34f * d) {
            secondaryTextPaint.textSize = (10.5f * d).coerceIn(9.5f, h * 0.30f)
            secondaryTextPaint.color = topAlert.severityColor
            secondaryTextPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(topAlert.code, badgeRight, centeredTextBaseline(secondaryTextPaint, centerY), secondaryTextPaint)
        }
    }

    private fun drawMiniEqualizer(canvas: Canvas, startX: Float, centerY: Float, d: Float, isPlaying: Boolean) {
        val barW = 2.4f * d
        val gap = 2.2f * d
        particlePaint.color = if (isPlaying) Color.parseColor("#30D158") else Color.parseColor("#8E8E93")
        for (i in 0 until 3) {
            val amp = if (isPlaying) (0.35f + 0.65f * abs(sin(phase * 2.2f + i * 1.3f))) else 0.30f
            val barH = (12f * d) * amp
            val bx = startX + i * (barW + gap)
            canvas.drawRoundRect(
                bx,
                centerY - barH / 2f,
                bx + barW,
                centerY + barH / 2f,
                barW / 2f,
                barW / 2f,
                particlePaint
            )
        }
    }

    private fun drawMiniWeatherGlyph(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val alphaFactor = backdropAlphaFactor()
        particlePaint.shader = null
        particlePaint.style = Paint.Style.FILL

        when (weatherCondition) {
            "sunny", "golden_hour" -> {
                val c1 = if (weatherCondition == "golden_hour") Color.parseColor("#FF9F1C") else Color.parseColor("#FFD60A")
                val c2 = if (weatherCondition == "golden_hour") Color.parseColor("#FF5400") else Color.parseColor("#FF9F0A")

                particlePaint.shader = RadialGradient(
                    cx,
                    cy,
                    r * 1.45f,
                    intArrayOf(scaleColorAlpha(Color.argb(125, 255, 224, 102), alphaFactor), Color.TRANSPARENT),
                    null,
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(cx, cy, r * 1.45f, particlePaint)
                particlePaint.shader = null

                particlePaint.style = Paint.Style.STROKE
                particlePaint.strokeCap = Paint.Cap.ROUND
                particlePaint.strokeWidth = max(1.3f, r * 0.16f)
                particlePaint.color = scaleColorAlpha(Color.argb(215, 255, 224, 102), alphaFactor)
                for (i in 0 until 8) {
                    val ang = phase * 0.4f + (i * PI / 4.0).toFloat()
                    canvas.drawLine(
                        cx + cos(ang) * r * 0.88f,
                        cy + sin(ang) * r * 0.88f,
                        cx + cos(ang) * r * 1.18f,
                        cy + sin(ang) * r * 1.18f,
                        particlePaint
                    )
                }
                particlePaint.style = Paint.Style.FILL

                particlePaint.shader = LinearGradient(
                    cx,
                    cy - r * 0.68f,
                    cx,
                    cy + r * 0.68f,
                    intArrayOf(scaleColorAlpha(c1, alphaFactor), scaleColorAlpha(c2, alphaFactor)),
                    null,
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(cx, cy, r * 0.66f, particlePaint)
                particlePaint.shader = null
            }
            "night_clear" -> {
                particlePaint.shader = RadialGradient(
                    cx,
                    cy,
                    r * 1.35f,
                    intArrayOf(scaleColorAlpha(Color.argb(85, 186, 214, 255), alphaFactor), Color.TRANSPARENT),
                    null,
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(cx, cy, r * 1.35f, particlePaint)
                particlePaint.shader = null

                val saveId = canvas.save()
                val clip = Path().apply { addCircle(cx, cy, r * 0.68f, Path.Direction.CW) }
                canvas.clipPath(clip)
                particlePaint.color = scaleColorAlpha(Color.parseColor("#F8FAFC"), alphaFactor)
                canvas.drawCircle(cx, cy, r * 0.68f, particlePaint)
                particlePaint.color = scaleColorAlpha(Color.argb(38, 130, 145, 170), alphaFactor)
                canvas.drawCircle(cx - r * 0.22f, cy - r * 0.12f, r * 0.16f, particlePaint)
                particlePaint.color = scaleColorAlpha(Color.parseColor("#081124"), alphaFactor)
                canvas.drawCircle(cx + r * 0.34f, cy - r * 0.22f, r * 0.56f, particlePaint)
                canvas.restoreToCount(saveId)
            }
            "rain", "drizzle", "thunder" -> {
                val cloudTop = if (weatherCondition == "thunder") Color.parseColor("#64748B") else Color.parseColor("#CBD5E1")
                val cloudBot = if (weatherCondition == "thunder") Color.parseColor("#334155") else Color.parseColor("#94A3B8")
                particlePaint.shader = LinearGradient(
                    cx,
                    cy - r * 0.7f,
                    cx,
                    cy + r * 0.15f,
                    intArrayOf(scaleColorAlpha(cloudTop, alphaFactor), scaleColorAlpha(cloudBot, alphaFactor)),
                    null,
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(cx - r * 0.24f, cy - r * 0.18f, r * 0.42f, particlePaint)
                canvas.drawCircle(cx + r * 0.24f, cy - r * 0.14f, r * 0.36f, particlePaint)
                canvas.drawRoundRect(
                    RectF(cx - r * 0.58f, cy - r * 0.10f, cx + r * 0.58f, cy + r * 0.22f),
                    r * 0.16f,
                    r * 0.16f,
                    particlePaint
                )
                particlePaint.shader = null

                if (weatherCondition == "thunder") {
                    particlePaint.color = scaleColorAlpha(Color.parseColor("#FACC15"), alphaFactor)
                    val bolt = Path().apply {
                        moveTo(cx + r * 0.04f, cy + r * 0.14f)
                        lineTo(cx - r * 0.16f, cy + r * 0.52f)
                        lineTo(cx + r * 0.02f, cy + r * 0.52f)
                        lineTo(cx - r * 0.08f, cy + r * 0.85f)
                        lineTo(cx + r * 0.20f, cy + r * 0.42f)
                        lineTo(cx + r * 0.03f, cy + r * 0.42f)
                        close()
                    }
                    canvas.drawPath(bolt, particlePaint)
                } else {
                    particlePaint.style = Paint.Style.STROKE
                    particlePaint.strokeCap = Paint.Cap.ROUND
                    particlePaint.strokeWidth = max(1.2f, r * 0.14f)
                    particlePaint.color = scaleColorAlpha(Color.parseColor("#38BDF8"), alphaFactor)
                    val dropLen = if (weatherCondition == "drizzle") r * 0.25f else r * 0.40f
                    canvas.drawLine(cx - r * 0.26f, cy + r * 0.34f, cx - r * 0.34f, cy + r * 0.34f + dropLen, particlePaint)
                    canvas.drawLine(cx + r * 0.04f, cy + r * 0.38f, cx - r * 0.04f, cy + r * 0.38f + dropLen, particlePaint)
                    canvas.drawLine(cx + r * 0.30f, cy + r * 0.34f, cx + r * 0.22f, cy + r * 0.34f + dropLen, particlePaint)
                    particlePaint.style = Paint.Style.FILL
                }
            }
            "snow", "hail" -> {
                particlePaint.shader = LinearGradient(
                    cx,
                    cy - r * 0.7f,
                    cx,
                    cy + r * 0.15f,
                    intArrayOf(scaleColorAlpha(Color.parseColor("#E2E8F0"), alphaFactor), scaleColorAlpha(Color.parseColor("#94A3B8"), alphaFactor)),
                    null,
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(cx - r * 0.22f, cy - r * 0.22f, r * 0.38f, particlePaint)
                canvas.drawCircle(cx + r * 0.22f, cy - r * 0.18f, r * 0.34f, particlePaint)
                canvas.drawRoundRect(
                    RectF(cx - r * 0.54f, cy - r * 0.14f, cx + r * 0.54f, cy + r * 0.16f),
                    r * 0.15f,
                    r * 0.15f,
                    particlePaint
                )
                particlePaint.shader = null

                particlePaint.color = scaleColorAlpha(Color.parseColor("#E0F2FE"), alphaFactor)
                canvas.drawCircle(cx - r * 0.24f, cy + r * 0.46f, r * 0.16f, particlePaint)
                canvas.drawCircle(cx + r * 0.04f, cy + r * 0.62f, r * 0.18f, particlePaint)
                canvas.drawCircle(cx + r * 0.28f, cy + r * 0.44f, r * 0.15f, particlePaint)
            }
            "mist", "fog", "haze" -> {
                particlePaint.style = Paint.Style.STROKE
                particlePaint.strokeCap = Paint.Cap.ROUND
                particlePaint.strokeWidth = max(1.4f, r * 0.17f)
                particlePaint.color = scaleColorAlpha(Color.parseColor("#E2E8F0"), alphaFactor)
                canvas.drawLine(cx - r * 0.65f, cy - r * 0.34f, cx + r * 0.65f, cy - r * 0.34f, particlePaint)
                particlePaint.color = scaleColorAlpha(Color.parseColor("#CBD5E1"), alphaFactor)
                canvas.drawLine(cx - r * 0.48f, cy, cx + r * 0.55f, cy, particlePaint)
                particlePaint.color = scaleColorAlpha(Color.parseColor("#94A3B8"), alphaFactor)
                canvas.drawLine(cx - r * 0.60f, cy + r * 0.34f, cx + r * 0.45f, cy + r * 0.34f, particlePaint)
                particlePaint.style = Paint.Style.FILL
            }
            else -> {
                if (weatherCondition == "partly_cloudy" && !isNightModeActive()) {
                    particlePaint.color = scaleColorAlpha(Color.parseColor("#FBBF24"), alphaFactor)
                    canvas.drawCircle(cx + r * 0.28f, cy - r * 0.24f, r * 0.36f, particlePaint)
                }
                particlePaint.shader = LinearGradient(
                    cx,
                    cy - r * 0.45f,
                    cx,
                    cy + r * 0.55f,
                    intArrayOf(scaleColorAlpha(Color.parseColor("#F8FAFC"), alphaFactor), scaleColorAlpha(Color.parseColor("#CBD5E1"), alphaFactor)),
                    null,
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(cx - r * 0.22f, cy - r * 0.02f, r * 0.42f, particlePaint)
                canvas.drawCircle(cx + r * 0.22f, cy + r * 0.04f, r * 0.36f, particlePaint)
                canvas.drawRoundRect(
                    RectF(cx - r * 0.56f, cy + r * 0.04f, cx + r * 0.56f, cy + r * 0.38f),
                    r * 0.17f,
                    r * 0.17f,
                    particlePaint
                )
                particlePaint.shader = null
            }
        }
    }

    private fun drawExpandedDashboard(canvas: Canvas, w: Float, h: Float, d: Float) {
        val pad = 16f * d
        val now = System.currentTimeMillis()
        val peek = activePeek
        if (peek != null) {
            val deadline = min(peek.expiresAtMs, peekStartMs + peekDurationMs)
            if (now >= deadline) {
                dismissActivePeek(autoCollapse = true)
                return
            }
            drawSingleExpandPeekCard(canvas, w, h, d, pad, peek, now, deadline)
            return
        }

        primaryTextPaint.textSize = 14.5f * d
        primaryTextPaint.textAlign = Paint.Align.LEFT
        primaryTextPaint.color = Color.WHITE
        val titleAvailW = w - pad * 2f - 122f * d
        val locTitle = ellipsizeText(snapshot.areaAndCity, primaryTextPaint, titleAvailW)
        canvas.drawText(locTitle, pad, pad + 14f * d, primaryTextPaint)

        val dateFmt = SimpleDateFormat("EEE, d MMM • h:mm a", Locale.getDefault())
        secondaryTextPaint.textSize = 10.5f * d
        secondaryTextPaint.textAlign = Paint.Align.LEFT
        secondaryTextPaint.color = Color.parseColor("#CBD5E1")
        val subLine = if (statusNote.isNotBlank()) "${dateFmt.format(Date())} • $statusNote" else dateFmt.format(Date())
        canvas.drawText(ellipsizeText(subLine, secondaryTextPaint, titleAvailW + 20f * d), pad, pad + 28f * d, secondaryTextPaint)

        refreshBtnRect.set(w - pad - 110f * d, pad + 1f * d, w - pad - 72f * d, pad + 23f * d)
        badgePaint.color = Color.argb(65, 255, 255, 255)
        canvas.drawRoundRect(refreshBtnRect, 11f * d, 11f * d, badgePaint)
        primaryTextPaint.textSize = 9.5f * d
        primaryTextPaint.textAlign = Paint.Align.CENTER
        canvas.drawText("↻ Sync", refreshBtnRect.centerX(), refreshBtnRect.centerY() + 3.5f * d, primaryTextPaint)

        val batRect = RectF(w - pad - 66f * d, pad + 1f * d, w - pad, pad + 23f * d)
        badgePaint.color = when {
            batteryInfo.isCharging -> Color.argb(75, 48, 209, 88)
            batteryInfo.percentage <= 20 -> Color.argb(85, 255, 69, 58)
            else -> Color.argb(55, 255, 255, 255)
        }
        canvas.drawRoundRect(batRect, 11f * d, 11f * d, badgePaint)
        primaryTextPaint.textSize = 10f * d
        primaryTextPaint.textAlign = Paint.Align.CENTER
        val batText = if (batteryInfo.isCharging) "⚡${batteryInfo.percentage}%" else "${batteryInfo.percentage}%"
        canvas.drawText(batText, batRect.centerX(), batRect.centerY() + 3.5f * d, primaryTextPaint)

        val showSportsTab = sports.isEnabled()
        val tabTop = pad + 35f * d
        val tabH = 22f * d
        val tabLabels = if (showSportsTab) {
            arrayOf("Today", "14-Day", "Radar & Alerts", "Places", "Match")
        } else {
            arrayOf("Today", "14-Day", "Radar & Alerts", "Places")
        }
        val tabGap = 5f * d
        val tabW = (w - pad * 2f - tabGap * (tabLabels.size - 1)) / tabLabels.size
        for (i in tabRects.indices) {
            if (i < tabLabels.size) {
                val left = pad + i * (tabW + tabGap)
                tabRects[i].set(left, tabTop, left + tabW, tabTop + tabH)
                val selected = activeTab == i
                badgePaint.color = if (selected) Color.parseColor("#0A84FF") else Color.argb(42, 255, 255, 255)
                canvas.drawRoundRect(tabRects[i], 11f * d, 11f * d, badgePaint)

                primaryTextPaint.textSize = 9.5f * d
                primaryTextPaint.textAlign = Paint.Align.CENTER
                primaryTextPaint.color = if (selected) Color.WHITE else Color.parseColor("#D1D1D6")
                val label = if (i == 2 && snapshot.alerts.isNotEmpty()) "Alerts (${snapshot.alerts.size})" else tabLabels[i]
                canvas.drawText(label, tabRects[i].centerX(), tabRects[i].centerY() + 3.5f * d, primaryTextPaint)
            } else {
                tabRects[i].setEmpty()
            }
        }
        if (!showSportsTab && activeTab == 4) {
            activeTab = 0
        }

        val contentTop = tabTop + tabH + 8f * d
        val hasMedia = mediaPillEnabled && mediaState.active
        val hasSportsStrip = isSportsVisible() && activeTab != 4
        val stripReserve = (if (hasMedia) 36f * d else 0f) + (if (hasSportsStrip) 32f * d else 0f)
        val contentBottom = h - pad - stripReserve

        when (activeTab) {
            0 -> drawTodayTab(canvas, pad, contentTop, w - pad, contentBottom, d)
            1 -> drawFourteenDayTab(canvas, pad, contentTop, w - pad, contentBottom, d)
            2 -> drawRadarAndAlertsTab(canvas, pad, contentTop, w - pad, contentBottom, d)
            3 -> drawPlacesTab(canvas, pad, contentTop, w - pad, contentBottom, d)
            4 -> sports.drawExpanded(canvas, RectF(pad, contentTop, w - pad, contentBottom))
        }

        var bottomY = h - pad
        if (hasSportsStrip) {
            val stripH = 26f * d
            sports.drawStrip(canvas, RectF(pad, bottomY - stripH, w - pad, bottomY))
            bottomY -= stripH + 6f * d
        }
        if (hasMedia) {
            drawCompactExpandedMediaStrip(canvas, pad, bottomY - 30f * d, w - pad, bottomY, d)
        }
    }

    private fun drawSingleExpandPeekCard(
        canvas: Canvas,
        w: Float,
        h: Float,
        d: Float,
        pad: Float,
        peek: PeekAlert,
        nowMs: Long,
        deadlineMs: Long
    ) {
        val remainMs = (deadlineMs - nowMs).coerceAtLeast(0L)
        val totalSpan = max(1L, deadlineMs - peekStartMs)
        val progressRatio = (remainMs.toFloat() / totalSpan.toFloat()).coerceIn(0f, 1f)
        val remainSec = ((remainMs + 999L) / 1000L).toInt()

        canvas.save()
        canvas.translate(peekDismissOffsetX, 0f)

        badgePaint.color = Color.argb(65, 10, 132, 255)
        canvas.drawRoundRect(pad, pad, pad + 114f * d, pad + 22f * d, 11f * d, 11f * d, badgePaint)
        primaryTextPaint.textSize = 10f * d
        primaryTextPaint.textAlign = Paint.Align.CENTER
        primaryTextPaint.color = Color.parseColor("#64D2FF")
        canvas.drawText(ellipsizeText(peek.appLabel, primaryTextPaint, 100f * d), pad + 57f * d, pad + 14.5f * d, primaryTextPaint)

        secondaryTextPaint.textSize = 9.5f * d
        secondaryTextPaint.textAlign = Paint.Align.CENTER
        secondaryTextPaint.color = Color.parseColor("#94A3B8")
        canvas.drawText("← Swipe ${remainSec}s →", w / 2f, pad + 14.5f * d, secondaryTextPaint)

        openAppBtnRect.set(w - pad - 82f * d, pad, w - pad, pad + 22f * d)
        badgePaint.color = Color.parseColor("#0A84FF")
        canvas.drawRoundRect(openAppBtnRect, 11f * d, 11f * d, badgePaint)
        primaryTextPaint.color = Color.WHITE
        canvas.drawText("Open App", openAppBtnRect.centerX(), openAppBtnRect.centerY() + 3.5f * d, primaryTextPaint)

        cardRect.set(pad, pad + 30f * d, w - pad, h - pad - 18f * d)
        badgePaint.color = Color.argb(46, 255, 255, 255)
        canvas.drawRoundRect(cardRect, 16f * d, 16f * d, badgePaint)

        primaryTextPaint.textSize = 14f * d
        primaryTextPaint.textAlign = Paint.Align.LEFT
        primaryTextPaint.color = Color.WHITE
        canvas.drawText(
            ellipsizeText(peek.title.ifBlank { peek.appLabel }, primaryTextPaint, cardRect.width() - 24f * d),
            cardRect.left + 12f * d,
            cardRect.top + 22f * d,
            primaryTextPaint
        )

        secondaryTextPaint.textSize = 12f * d
        secondaryTextPaint.textAlign = Paint.Align.LEFT
        secondaryTextPaint.color = Color.parseColor("#E5E5EA")
        canvas.drawText(
            ellipsizeText(peek.text.ifBlank { "New message received" }, secondaryTextPaint, cardRect.width() - 24f * d),
            cardRect.left + 12f * d,
            cardRect.top + 42f * d,
            secondaryTextPaint
        )

        val barTop = h - pad - 10f * d
        badgePaint.color = Color.argb(45, 255, 255, 255)
        canvas.drawRoundRect(pad, barTop, w - pad, barTop + 4f * d, 2f * d, 2f * d, badgePaint)
        badgePaint.color = Color.parseColor("#30D158")
        canvas.drawRoundRect(pad, barTop, pad + (w - pad * 2f) * progressRatio, barTop + 4f * d, 2f * d, 2f * d, badgePaint)

        canvas.restore()
    }

    private fun drawTodayTab(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, d: Float) {
        val condLabel = formatConditionTitle(weatherCondition)
        val mainTemp = formatTempWithUnit(snapshot.tempC)

        primaryTextPaint.textSize = 26f * d
        primaryTextPaint.textAlign = Paint.Align.LEFT
        primaryTextPaint.color = Color.WHITE
        canvas.drawText(mainTemp, left, top + 24f * d, primaryTextPaint)

        val tempW = primaryTextPaint.measureText(mainTemp)
        primaryTextPaint.textSize = 12.5f * d
        canvas.drawText(condLabel, left + tempW + 10f * d, top + 13f * d, primaryTextPaint)

        secondaryTextPaint.textSize = 10.5f * d
        secondaryTextPaint.textAlign = Paint.Align.LEFT
        secondaryTextPaint.color = Color.parseColor("#E2E8F0")
        val hiLo = "H:${formatTemp(snapshot.highC)} L:${formatTemp(snapshot.lowC)} • Feels ${formatTemp(snapshot.feelsLikeC)}"
        canvas.drawText(hiLo, left + tempW + 10f * d, top + 26f * d, secondaryTextPaint)

        val metricsTop = top + 34f * d
        val metricsH = 26f * d
        cardRect.set(left, metricsTop, right, metricsTop + metricsH)
        badgePaint.color = Color.argb(40, 255, 255, 255)
        canvas.drawRoundRect(cardRect, 12f * d, 12f * d, badgePaint)

        val mItems = arrayOf(
            "Press ${snapshot.pressureHpa.toInt()}hPa",
            "Dew ${formatTemp(snapshot.dewPointC)}",
            "Vis ${String.format(Locale.US, "%.1f", snapshot.visibilityKm)}km",
            "Gust ${snapshot.windGustKmh.toInt()}km/h"
        )
        val mColW = cardRect.width() / 4f
        for (i in mItems.indices) {
            val cx = cardRect.left + mColW * (i + 0.5f)
            primaryTextPaint.textSize = 9.2f * d
            primaryTextPaint.textAlign = Paint.Align.CENTER
            primaryTextPaint.color = Color.WHITE
            canvas.drawText(mItems[i], cx, cardRect.centerY() + 3.2f * d, primaryTextPaint)
        }

        val hourlyTop = metricsTop + metricsH + 7f * d
        val hourlyH = (bottom - hourlyTop).coerceAtLeast(36f * d)
        val slots = snapshot.hourly
        if (slots.isNotEmpty()) {
            val gap = 4f * d
            val cardW = ((right - left) - gap * (slots.size - 1)) / slots.size
            for (i in slots.indices) {
                val slot = slots[i]
                val cLeft = left + i * (cardW + gap)
                cardRect.set(cLeft, hourlyTop, cLeft + cardW, hourlyTop + hourlyH)
                badgePaint.color = if (i == 0) Color.argb(68, 10, 132, 255) else Color.argb(34, 255, 255, 255)
                canvas.drawRoundRect(cardRect, 11f * d, 11f * d, badgePaint)

                secondaryTextPaint.textSize = 9f * d
                secondaryTextPaint.textAlign = Paint.Align.CENTER
                secondaryTextPaint.color = Color.parseColor("#CBD5E1")
                canvas.drawText(slot.hourLabel, cardRect.centerX(), cardRect.top + 11f * d, secondaryTextPaint)

                primaryTextPaint.textSize = 11f * d
                primaryTextPaint.textAlign = Paint.Align.CENTER
                primaryTextPaint.color = Color.WHITE
                canvas.drawText(formatTemp(slot.tempC), cardRect.centerX(), cardRect.top + 24f * d, primaryTextPaint)

                if (hourlyH >= 34f * d) {
                    secondaryTextPaint.textSize = 8.5f * d
                    secondaryTextPaint.color = Color.parseColor("#64D2FF")
                    canvas.drawText("${slot.precipProb}%", cardRect.centerX(), cardRect.bottom - 5f * d, secondaryTextPaint)
                }
            }
        }
    }

    private fun drawFourteenDayTab(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, d: Float) {
        val days = snapshot.dailyForecast
        if (days.isEmpty()) {
            primaryTextPaint.textSize = 12f * d
            primaryTextPaint.textAlign = Paint.Align.CENTER
            canvas.drawText("14-Day Forecast syncing...", (left + right) / 2f, (top + bottom) / 2f, primaryTextPaint)
            return
        }

        val cols = 7
        val rows = 2
        val gapX = 4f * d
        val gapY = 5f * d
        val cellW = ((right - left) - gapX * (cols - 1)) / cols
        val cellH = ((bottom - top) - gapY * (rows - 1)) / rows

        val count = min(14, days.size)
        for (i in 0 until count) {
            val r = i / cols
            val c = i % cols
            val item = days[i]
            val cLeft = left + c * (cellW + gapX)
            val cTop = top + r * (cellH + gapY)
            cardRect.set(cLeft, cTop, cLeft + cellW, cTop + cellH)
            badgePaint.color = if (i == 0) Color.argb(66, 10, 132, 255) else Color.argb(36, 255, 255, 255)
            canvas.drawRoundRect(cardRect, 10f * d, 10f * d, badgePaint)

            secondaryTextPaint.textSize = 8.5f * d
            secondaryTextPaint.textAlign = Paint.Align.CENTER
            secondaryTextPaint.color = Color.parseColor("#CBD5E1")
            canvas.drawText(item.dayLabel, cardRect.centerX(), cardRect.top + 10f * d, secondaryTextPaint)

            primaryTextPaint.textSize = 10f * d
            primaryTextPaint.textAlign = Paint.Align.CENTER
            primaryTextPaint.color = Color.WHITE
            canvas.drawText(formatTemp(item.highC), cardRect.centerX(), cardRect.top + 22f * d, primaryTextPaint)

            secondaryTextPaint.textSize = 8.5f * d
            secondaryTextPaint.color = if (item.precipProb >= 40) Color.parseColor("#64D2FF") else Color.parseColor("#94A3B8")
            val sub = if (item.precipProb >= 25) "${item.precipProb}%" else formatTemp(item.lowC)
            canvas.drawText(sub, cardRect.centerX(), cardRect.bottom - 4f * d, secondaryTextPaint)
        }
    }

    private fun drawRadarAndAlertsTab(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, d: Float) {
        val w = right - left
        val radarW = w * 0.44f
        val radarRect = RectF(left, top, left + radarW, bottom)
        badgePaint.color = Color.argb(46, 10, 22, 42)
        canvas.drawRoundRect(radarRect, 14f * d, 14f * d, badgePaint)

        val cx = radarRect.centerX()
        val cy = radarRect.centerY() + 4f * d
        val maxR = min(radarRect.width(), radarRect.height()) * 0.36f

        borderPaint.color = Color.argb(90, 48, 209, 88)
        borderPaint.strokeWidth = 1.2f * d
        canvas.drawCircle(cx, cy, maxR, borderPaint)
        canvas.drawCircle(cx, cy, maxR * 0.62f, borderPaint)
        canvas.drawCircle(cx, cy, maxR * 0.28f, borderPaint)

        val sweepDeg = ((phase / (2.0 * PI)) * 360.0).toFloat()
        particlePaint.shader = RadialGradient(
            cx,
            cy,
            maxR,
            intArrayOf(Color.argb(110, 48, 209, 88), Color.TRANSPARENT),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawArc(
            RectF(cx - maxR, cy - maxR, cx + maxR, cy + maxR),
            sweepDeg,
            52f,
            true,
            particlePaint
        )
        particlePaint.shader = null

        val rainIntensity = (snapshot.precipChance / 100f).coerceIn(0.15f, 1.0f)
        if (snapshot.precipChance >= 20 || weatherCondition in listOf("rain", "thunder", "drizzle")) {
            particlePaint.color = Color.argb((170 * rainIntensity).toInt(), 100, 210, 255)
            canvas.drawCircle(cx + maxR * 0.34f, cy - maxR * 0.24f, maxR * 0.24f, particlePaint)
            canvas.drawCircle(cx - maxR * 0.28f, cy + maxR * 0.22f, maxR * 0.18f, particlePaint)
        }

        primaryTextPaint.textSize = 9.5f * d
        primaryTextPaint.textAlign = Paint.Align.LEFT
        primaryTextPaint.color = Color.parseColor("#30D158")
        canvas.drawText("LIVE RADAR & NOWCAST", radarRect.left + 8f * d, radarRect.top + 13f * d, primaryTextPaint)

        secondaryTextPaint.textSize = 8.5f * d
        secondaryTextPaint.textAlign = Paint.Align.CENTER
        secondaryTextPaint.color = Color.WHITE
        canvas.drawText(
            ellipsizeText(snapshot.nowcastSummary, secondaryTextPaint, radarRect.width() - 10f * d),
            cx,
            radarRect.bottom - 6f * d,
            secondaryTextPaint
        )

        val alertLeft = radarRect.right + 8f * d
        val alertRect = RectF(alertLeft, top, right, bottom)
        badgePaint.color = Color.argb(40, 255, 255, 255)
        canvas.drawRoundRect(alertRect, 14f * d, 14f * d, badgePaint)

        primaryTextPaint.textSize = 10f * d
        primaryTextPaint.textAlign = Paint.Align.LEFT
        primaryTextPaint.color = Color.WHITE
        canvas.drawText("SEVERE WEATHER, FLOOD & LANDSLIDE", alertRect.left + 10f * d, alertRect.top + 14f * d, primaryTextPaint)

        if (snapshot.alerts.isEmpty()) {
            secondaryTextPaint.textSize = 10f * d
            secondaryTextPaint.textAlign = Paint.Align.LEFT
            secondaryTextPaint.color = Color.parseColor("#30D158")
            canvas.drawText("✓ No active flood, landslide or storm alerts", alertRect.left + 10f * d, alertRect.top + 34f * d, secondaryTextPaint)
            secondaryTextPaint.color = Color.parseColor("#CBD5E1")
            canvas.drawText("Rain sum: ${String.format(Locale.US, "%.1f", snapshot.precipSumMm)}mm • AQI ${snapshot.aqiUs}", alertRect.left + 10f * d, alertRect.top + 50f * d, secondaryTextPaint)
            canvas.drawText("Lunar: ${snapshot.moonPhaseName}", alertRect.left + 10f * d, alertRect.top + 66f * d, secondaryTextPaint)
        } else {
            var yCur = alertRect.top + 30f * d
            for (al in snapshot.alerts.take(3)) {
                badgePaint.color = Color.argb(65, Color.red(al.severityColor), Color.green(al.severityColor), Color.blue(al.severityColor))
                canvas.drawRoundRect(alertRect.left + 8f * d, yCur - 11f * d, alertRect.right - 8f * d, yCur + 13f * d, 8f * d, 8f * d, badgePaint)

                primaryTextPaint.textSize = 9.5f * d
                primaryTextPaint.textAlign = Paint.Align.LEFT
                primaryTextPaint.color = al.severityColor
                canvas.drawText(ellipsizeText(al.title, primaryTextPaint, alertRect.width() - 22f * d), alertRect.left + 12f * d, yCur, primaryTextPaint)

                secondaryTextPaint.textSize = 8.5f * d
                secondaryTextPaint.color = Color.WHITE
                canvas.drawText(ellipsizeText(al.detail, secondaryTextPaint, alertRect.width() - 22f * d), alertRect.left + 12f * d, yCur + 10f * d, secondaryTextPaint)
                yCur += 27f * d
            }
        }
    }

    private fun drawPlacesTab(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, d: Float) {
        placeDeleteRects.clear()
        placeSelectRects.clear()

        if (quickPlaces.isEmpty()) rebuildQuickPlacesList()

        val maxItems = min(4, quickPlaces.size)
        val gap = 5f * d
        val rowH = ((bottom - top) - gap * (maxItems - 1)) / maxItems.coerceAtLeast(1)

        for (i in 0 until maxItems) {
            val item = quickPlaces[i]
            val rTop = top + i * (rowH + gap)
            val rBot = rTop + rowH
            val rowRect = RectF(left, rTop, right, rBot)
            val isSelected = i == activeQuickIndex

            badgePaint.color = if (isSelected) Color.argb(72, 10, 132, 255) else Color.argb(38, 255, 255, 255)
            canvas.drawRoundRect(rowRect, 11f * d, 11f * d, badgePaint)

            val delSize = 20f * d
            val selectRight = if (!item.isCurrentGps) {
                val delRect = RectF(right - delSize - 6f * d, rowRect.centerY() - delSize / 2f, right - 6f * d, rowRect.centerY() + delSize / 2f)
                placeDeleteRects.add(Pair(i, delRect))
                badgePaint.color = Color.argb(70, 255, 69, 58)
                canvas.drawRoundRect(delRect, 10f * d, 10f * d, badgePaint)
                primaryTextPaint.textSize = 10f * d
                primaryTextPaint.textAlign = Paint.Align.CENTER
                primaryTextPaint.color = Color.parseColor("#FF453A")
                canvas.drawText("✕", delRect.centerX(), delRect.centerY() + 3.5f * d, primaryTextPaint)
                delRect.left - 6f * d
            } else {
                right - 8f * d
            }

            val selRect = RectF(left, rTop, selectRight, rBot)
            placeSelectRects.add(Pair(i, selRect))

            primaryTextPaint.textSize = 11f * d
            primaryTextPaint.textAlign = Paint.Align.LEFT
            primaryTextPaint.color = Color.WHITE
            val prefix = if (item.isCurrentGps) "📍 " else if (isSelected) "★ " else "• "
            canvas.drawText(
                ellipsizeText(prefix + item.label, primaryTextPaint, selRect.width() - 16f * d),
                left + 10f * d,
                rowRect.centerY() + 4f * d,
                primaryTextPaint
            )
        }
    }

    private fun drawCompactExpandedMediaStrip(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, d: Float) {
        cardRect.set(left, top, right, bottom)
        badgePaint.color = Color.argb(56, 255, 255, 255)
        canvas.drawRoundRect(cardRect, 14f * d, 14f * d, badgePaint)

        val btnSize = 22f * d
        val cy = cardRect.centerY()
        nextBtnRect.set(right - btnSize - 6f * d, cy - btnSize / 2f, right - 6f * d, cy + btnSize / 2f)
        playPauseBtnRect.set(nextBtnRect.left - btnSize - 4f * d, cy - btnSize / 2f, nextBtnRect.left - 4f * d, cy + btnSize / 2f)
        prevBtnRect.set(playPauseBtnRect.left - btnSize - 4f * d, cy - btnSize / 2f, playPauseBtnRect.left - 4f * d, cy + btnSize / 2f)
        openAppBtnRect.set(left + 6f * d, cy - btnSize / 2f, left + 6f * d + btnSize, cy + btnSize / 2f)

        val thumb = mediaState.artwork ?: mediaState.appIcon
        if (thumb != null) {
            val clip = Path().apply { addRoundRect(openAppBtnRect, 6f * d, 6f * d, Path.Direction.CW) }
            canvas.save()
            canvas.clipPath(clip)
            canvas.drawBitmap(thumb, null, openAppBtnRect, null)
            canvas.restore()
        }

        primaryTextPaint.textSize = 10.5f * d
        primaryTextPaint.textAlign = Paint.Align.LEFT
        primaryTextPaint.color = Color.WHITE
        val titleMaxW = (prevBtnRect.left - openAppBtnRect.right - 10f * d).coerceAtLeast(30f * d)
        canvas.drawText(
            ellipsizeText(mediaState.title.ifBlank { "Active Media" }, primaryTextPaint, titleMaxW),
            openAppBtnRect.right + 6f * d,
            cy + 2.5f * d,
            primaryTextPaint
        )

        primaryTextPaint.textAlign = Paint.Align.CENTER
        canvas.drawText("⏮", prevBtnRect.centerX(), cy + 3.5f * d, primaryTextPaint)
        canvas.drawText(if (mediaState.isPlaying) "⏸" else "▶", playPauseBtnRect.centerX(), cy + 3.5f * d, primaryTextPaint)
        canvas.drawText("⏭", nextBtnRect.centerX(), cy + 3.5f * d, primaryTextPaint)

        val pos = if (isScrubbingMedia) scrubPreviewPosMs else getLiveMediaPositionMs()
        val dur = mediaState.durationMs
        progressBarRect.set(openAppBtnRect.right + 6f * d, bottom - 5.5f * d, prevBtnRect.left - 6f * d, bottom - 2.2f * d)
        if (dur > 0L && progressBarRect.width() > 16f * d) {
            val ratio = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            val fillRight = progressBarRect.left + progressBarRect.width() * ratio
            badgePaint.color = Color.argb(65, 255, 255, 255)
            canvas.drawRoundRect(progressBarRect, 2f * d, 2f * d, badgePaint)
            badgePaint.color = if (isScrubbingMedia) Color.parseColor("#64D2FF") else Color.parseColor("#30D158")
            canvas.drawRoundRect(
                progressBarRect.left,
                progressBarRect.top,
                fillRight,
                progressBarRect.bottom,
                2f * d,
                2f * d,
                badgePaint
            )
            val knobR = if (isScrubbingMedia) 4.8f * d else 3.2f * d
            particlePaint.color = Color.WHITE
            canvas.drawCircle(fillRight, progressBarRect.centerY(), knobR, particlePaint)
        }
    }

    private fun drawOutlineAndBatteryGlow(
        canvas: Canvas,
        w: Float,
        h: Float,
        d: Float,
        radius: Float,
        isAppleNotch: Boolean
    ) {
        val topAlert = snapshot.alerts.firstOrNull()
        val showBatteryGlow = batteryEdgeGlowEnabled && (batteryInfo.isCharging || batteryInfo.percentage <= 20)

        if (showBatteryGlow) {
            val pulse = 0.60f + 0.40f * sin(phase * 1.8f)
            val glowColor = if (batteryInfo.isCharging) {
                Color.argb((195 * pulse).toInt(), 48, 209, 88)
            } else {
                Color.argb((210 * pulse).toInt(), 255, 69, 58)
            }
            glowPaint.color = glowColor
            glowPaint.strokeWidth = 2.0f * d
            if (isAppleNotch) {
                canvas.drawPath(clipPath, glowPaint)
            } else {
                canvas.drawRoundRect(islandRect, radius, radius, glowPaint)
            }
        } else if (topAlert != null) {
            borderPaint.color = topAlert.severityColor
            borderPaint.strokeWidth = 1.4f * d
            if (isAppleNotch) {
                canvas.drawPath(clipPath, borderPaint)
            } else {
                canvas.drawRoundRect(islandRect, radius, radius, borderPaint)
            }
        }
    }

    private fun formatConditionTitle(cond: String): String {
        return when (cond) {
            "sunny" -> "Sunny"
            "partly_cloudy" -> "Partly Cloudy"
            "golden_hour" -> "Golden Hour"
            "night_clear" -> "Clear Night"
            "clouds" -> "Cloudy"
            "grey_sky" -> "Overcast"
            "rain" -> "Rain"
            "drizzle" -> "Drizzle"
            "thunder" -> "Thunderstorm"
            "snow" -> "Snow"
            "hail" -> "Hail"
            "mist" -> "Mist"
            "fog" -> "Dense Fog"
            "windy" -> "Windy"
            "dust" -> "Dusty"
            "haze" -> "Haze"
            else -> cond.replaceFirstChar { it.uppercase() }
        }
    }

    private fun ellipsizeText(text: String, paint: Paint, maxWidth: Float): String {
        if (maxWidth <= 8f) return ""
        if (paint.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 1 && paint.measureText(text.substring(0, end) + "…") > maxWidth) {
            end--
        }
        return text.substring(0, end) + "…"
    }
}
