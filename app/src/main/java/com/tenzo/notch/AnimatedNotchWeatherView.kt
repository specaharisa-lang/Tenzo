package com.tenzo.notch

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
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

    private var activePeek: PeekAlert? = null
    private var peekAutoExpanded = false
    private val displayedPeekSignatures = LinkedHashSet<String>()
    private val dismissedWarningSigs = HashSet<String>()

    private var mediaState = MediaState()
    private var activeMediaController: MediaController? = null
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
    private var scrubbing = false
    private var scrubRatio = 0f
    private val extrasDotsRect = RectF()
    private val extrasPanelRect = RectF()
    private var extrasOpen = false

    private val tabRects = Array(5) { RectF() }
    private val prevBtnRect = RectF()
    private val playPauseBtnRect = RectF()
    private val nextBtnRect = RectF()
    private val progressBarRect = RectF()
    private val openAppBtnRect = RectF()
    private val refreshBtnRect = RectF()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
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
    private data class ShootingStar(
        var x: Float,
        var y: Float,
        val dirX: Float,
        val dirY: Float,
        val speed: Float,
        val length: Float,
        val totalFrames: Int,
        var frame: Int
    )

    private val shootingStars = ArrayList<ShootingStar>()
    private val shootingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val frostPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val frostDstRect = RectF()
    private val frostScale = 0.18f
    private val frostMaxAlpha = 200f
    private var frostBitmap: Bitmap? = null
    private val cloudSpriteCache = HashMap<Int, Bitmap>()
    private val cloudDrawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val cloudDstRect = RectF()
    private val starTints = intArrayOf(
        Color.rgb(200, 220, 255),
        Color.rgb(255, 244, 225),
        Color.WHITE,
        Color.rgb(190, 210, 255)
    )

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
        val peek = activePeek
        if (peek != null && System.currentTimeMillis() > peek.expiresAtMs) {
            activePeek = null
            if (peekAutoExpanded && isExpanded) {
                peekAutoExpanded = false
                setExpandedState(false)
            }
            invalidate()
        } else if (callState == TelephonyManager.CALL_STATE_OFFHOOK || (mediaState.active && mediaState.isPlaying)) {
            invalidate()
        }
        refreshWeatherWarnings()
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

        activePeek = peek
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
        invalidate()
    }

    fun updateCallState(state: Int, startTimeMs: Long?) {
        callState = state
        callStartTimeMs = startTimeMs
        invalidate()
    }

    fun applyBatteryTelemetry(telemetry: BatteryTelemetry) {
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
        refreshWeatherWarnings()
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
        if (isExpanded == expand) return
        isExpanded = expand
        if (!expand) {
            peekAutoExpanded = false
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

    private fun isClearNightSky(): Boolean {
        if (!isNightModeActive()) return false
        return weatherCondition !in setOf(
            "drizzle", "rain", "thunder", "snow", "hail", "dust", "fog", "mist", "haze"
        )
    }

    private fun updateShootingStars() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 4f) {
            shootingStars.clear()
            return
        }
        val iterator = shootingStars.iterator()
        while (iterator.hasNext()) {
            val star = iterator.next()
            star.x += star.dirX * star.speed
            star.y += star.dirY * star.speed
            star.frame++
            if (star.frame >= star.totalFrames) iterator.remove()
        }
        if (shootingStars.size < 2 && isClearNightSky() && Random.nextFloat() < 0.004f) {
            spawnShootingStar(w, h)
        }
    }

    private fun spawnShootingStar(w: Float, h: Float) {
        val d = resources.displayMetrics.density
        val angle = 0.45f + Random.nextFloat() * 0.30f
        shootingStars.add(
            ShootingStar(
                x = w * (0.40f + Random.nextFloat() * 0.65f),
                y = h * (-0.20f + Random.nextFloat() * 0.45f),
                dirX = -cos(angle),
                dirY = sin(angle),
                speed = (5.5f + Random.nextFloat() * 3.0f) * d,
                length = (46f + Random.nextFloat() * 40f) * d,
                totalFrames = 34 + Random.nextInt(18),
                frame = 0
            )
        )
    }

    private fun drawShootingStars(canvas: Canvas, d: Float) {
        for (star in shootingStars) {
            val t = star.frame.toFloat() / star.totalFrames
            // Fade in quickly, then fade out toward the end of the streak.
            val envelope = min(t * 4f, 1f) * min((1f - t) * 3f, 1f)
            if (envelope <= 0.01f) continue
            val segments = 10
            for (i in 0 until segments) {
                val t0 = i.toFloat() / segments
                val t1 = (i + 1).toFloat() / segments
                val fade = 1f - t0
                shootingPaint.color = Color.argb(
                    (envelope * fade * fade * 255f).toInt().coerceIn(0, 255),
                    232, 242, 255
                )
                shootingPaint.strokeWidth = (1.7f - 1.0f * t0) * d
                canvas.drawLine(
                    star.x - star.dirX * star.length * t0,
                    star.y - star.dirY * star.length * t0,
                    star.x - star.dirX * star.length * t1,
                    star.y - star.dirY * star.length * t1,
                    shootingPaint
                )
            }
            // Bright head with a soft halo.
            particlePaint.color = Color.argb((envelope * 70f).toInt().coerceIn(0, 255), 200, 225, 255)
            canvas.drawCircle(star.x, star.y, 3.4f * d, particlePaint)
            particlePaint.color = Color.argb((envelope * 255f).toInt().coerceIn(0, 255), 255, 255, 255)
            canvas.drawCircle(star.x, star.y, 1.3f * d, particlePaint)
        }
    }

    private fun renderFrostedBackground(canvas: Canvas, w: Float, h: Float, d: Float, alpha: Int) {
        val bw = (w * frostScale).toInt().coerceAtLeast(1)
        val bh = (h * frostScale).toInt().coerceAtLeast(1)
        val existing = frostBitmap
        val bitmap: Bitmap = if (existing != null && existing.width == bw && existing.height == bh) {
            existing
        } else {
            existing?.recycle()
            Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888).also { frostBitmap = it }
        }
        // Draw the sky at low resolution, then stretch it back up. This gives a soft blur.
        val buffer = Canvas(bitmap)
        buffer.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        buffer.scale(bw / w, bh / h)
        drawAtmosphericBackdrop(buffer, w, h)
        drawWeatherLayers(buffer, w, h, d)
        frostDstRect.set(0f, 0f, w, h)
        frostPaint.alpha = alpha.coerceIn(0, 255)
        canvas.drawBitmap(bitmap, null, frostDstRect, frostPaint)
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

    private fun initParticles() {
        particles.clear()
        for (i in 0 until 34) {
            particles.add(
                Particle(
                    x = Random.nextFloat(),
                    y = Random.nextFloat(),
                    speedX = Random.nextFloat() * 0.014f + 0.004f,
                    speedY = Random.nextFloat() * 0.024f + 0.012f,
                    size = Random.nextFloat() * 3.0f + 1.4f,
                    alpha = Random.nextInt(125, 245),
                    phaseOffset = Random.nextFloat() * 6.28f
                )
            )
        }
    }

    private fun initClouds() {
        clouds.clear()
        clouds.add(CloudBody(0.24f, 0.28f, 1.00f, 0.0014f, 175))
        clouds.add(CloudBody(0.62f, 0.36f, 1.15f, 0.0010f, 195))
        clouds.add(CloudBody(0.88f, 0.24f, 0.85f, 0.0017f, 155))
    }

    private fun updatePhysics() {
        updateShootingStars()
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
                    p.y += p.speedY * 2.5f
                    p.x += 0.005f
                    if (p.y > 1.05f) {
                        p.y = -0.05f
                        p.x = Random.nextFloat()
                    }
                }
                "drizzle" -> {
                    p.y += p.speedY * 1.15f
                    p.x += sin(phase + p.phaseOffset) * 0.002f
                    if (p.y > 1.05f) {
                        p.y = -0.05f
                        p.x = Random.nextFloat()
                    }
                }
                "snow" -> {
                    p.y += p.speedY * 0.55f
                    p.x += sin(phase + p.phaseOffset) * 0.0055f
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
        val currentPeek = activePeek
        val expandedH = if (currentPeek != null && System.currentTimeMillis() < currentPeek.expiresAtMs) {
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
    private fun dismissActivePeek() {
        val gone = activePeek
        activePeek = null
        if (gone != null && gone.warning) dismissedWarningSigs.add(gone.signature)
        // Shows the next weather warning, or collapses the notch when none is left.
        refreshWeatherWarnings()
        if (activePeek == null && peekAutoExpanded && isExpanded) {
            peekAutoExpanded = false
            setExpandedState(false)
        }
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val tx = event.x
        val ty = event.y
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                touchStartX = tx
                touchStartY = ty
                touchMoved = false
                // Touching the media progress bar starts a seek drag.
                val density = resources.displayMetrics.density
                scrubbing = isExpanded && expandProgress > 0.85f && mediaPillEnabled && mediaState.active &&
                    mediaState.durationMs > 0L && progressBarRect.width() > 0f &&
                    tx >= progressBarRect.left - 8f * density && tx <= progressBarRect.right + 8f * density &&
                    ty >= progressBarRect.top - 14f * density && ty <= progressBarRect.bottom + 14f * density
                if (scrubbing) {
                    scrubRatio = scrubRatioAt(tx)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (scrubbing) {
                    scrubRatio = scrubRatioAt(tx)
                    invalidate()
                    return true
                }
                if (abs(tx - touchStartX) > 20f || abs(ty - touchStartY) > 20f) {
                    touchMoved = true
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                scrubbing = false
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (scrubbing) {
                    // Release the drag: jump the player to the chosen point.
                    scrubbing = false
                    val target = (mediaState.durationMs * scrubRatio).toLong()
                    activeMediaController?.transportControls?.seekTo(target)
                    mediaState = mediaState.copy(
                        positionMs = target,
                        syncedAtElapsedMs = SystemClock.elapsedRealtime()
                    )
                    invalidate()
                    return true
                }
                if (extrasOpen) {
                    extrasOpen = false
                    invalidate()
                    return true
                }
                if (activeTab == 0 && isExpanded && expandProgress > 0.85f && extrasDotsRect.contains(tx, ty)) {
                    extrasOpen = true
                    invalidate()
                    return true
                }
                val dx = tx - touchStartX
                val swipedPeek = activePeek
                if (swipedPeek != null && System.currentTimeMillis() < swipedPeek.expiresAtMs &&
                    abs(dx) > 40f && abs(dx) > abs(ty - touchStartY)
                ) {
                    // A left or right swipe on a popup dismisses it at once.
                    dismissActivePeek()
                    return true
                }
                if (!isExpanded && isSportsVisible() && abs(dx) > 40f && abs(dx) > abs(ty - touchStartY)) {
                    compactPage = if (compactPage == 0) 1 else 0
                    invalidate()
                    return true
                }
                if (touchMoved) return true

                if (isExpanded && expandProgress > 0.85f) {
                    val peek = activePeek
                    if (peek != null && System.currentTimeMillis() < peek.expiresAtMs) {
                        if (peek.warning) {
                            dismissActivePeek()
                            return true
                        }
                        if (openAppBtnRect.contains(tx, ty)) {
                            launchAppByPackage(peek.packageName)
                            activePeek = null
                            setExpandedState(false)
                            return true
                        }
                        activePeek = null
                        setExpandedState(false)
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
                            val ratio = ((tx - progressBarRect.left) / progressBarRect.width()).coerceIn(0f, 1f)
                            val targetPos = (mediaState.durationMs * ratio).toLong()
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
        val pad = 3f * d
        val isAppleNotch = notchStyle == 1 && expandProgress < 0.25f && topMarginDp <= 2
        val isSplitIsland = notchStyle == 2 && expandProgress < 0.20f

        if (isSplitIsland) {
            drawSplitIsland(canvas, w, h, d, pad)
            return
        }

        val radius = if (expandProgress > 0.25f) {
            (28f * d)
        } else {
            (h - pad * 2f) / 2f
        }

        islandRect.set(pad, pad, w - pad, h - pad)

        clipPath.reset()
        if (isAppleNotch) {
            val rBottom = 22f * d
            val ear = 10f * d
            clipPath.moveTo(pad, 0f)
            clipPath.lineTo(w - pad, 0f)
            clipPath.quadTo(w - pad - ear, 0f, w - pad - ear, ear)
            clipPath.lineTo(w - pad - ear, h - pad - rBottom)
            clipPath.quadTo(w - pad - ear, h - pad, w - pad - ear - rBottom, h - pad)
            clipPath.lineTo(pad + ear + rBottom, h - pad)
            clipPath.quadTo(pad + ear, h - pad, pad + ear, h - pad - rBottom)
            clipPath.lineTo(pad + ear, ear)
            clipPath.quadTo(pad + ear, 0f, pad, 0f)
            clipPath.close()
        } else {
            clipPath.addRoundRect(islandRect, radius, radius, Path.Direction.CW)
        }

        canvas.save()
        canvas.clipPath(clipPath)

        val progress = expandProgress.coerceIn(0f, 1f)
        if (progress <= 0.001f) {
            drawAtmosphericBackdrop(canvas, w, h)
            drawWeatherLayers(canvas, w, h, d)
        } else if (progress < 0.999f) {
            // The sharp sky fades out while the frosted layer fades in.
            canvas.saveLayerAlpha(0f, 0f, w, h, ((1f - progress) * 255f).toInt())
            drawAtmosphericBackdrop(canvas, w, h)
            drawWeatherLayers(canvas, w, h, d)
            canvas.restore()
        }
        if (progress > 0.001f) {
            // Frosted, translucent background: sky, sun and moon are blurred.
            renderFrostedBackground(canvas, w, h, d, (progress * frostMaxAlpha).toInt())
        }
        drawExpandedTranslucentBlurOverlay(canvas, w, h)
        drawShootingStars(canvas, d)

        if (expandProgress < 0.35f) {
            drawCompactIslandContent(canvas, w, h, d)
        } else {
            drawExpandedDashboard(canvas, w, h, d)
        }

        canvas.restore()
        drawOutlineAndBatteryGlow(canvas, w, h, d, radius, isAppleNotch)
    }

    private fun drawExpandedTranslucentBlurOverlay(canvas: Canvas, w: Float, h: Float) {
        if (expandProgress <= 0.02f) return
        val veilAlpha = (expandProgress * 92f).toInt().coerceIn(0, 52)
        bgPaint.shader = LinearGradient(
            0f,
            0f,
            0f,
            h,
            intArrayOf(
                Color.argb(veilAlpha, 12, 18, 30),
                Color.argb((veilAlpha * 0.78f).toInt(), 18, 26, 42),
                Color.argb((veilAlpha * 0.92f).toInt(), 8, 12, 22)
            ),
            null,
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, bgPaint)
        bgPaint.shader = null
    }

    private fun drawSplitIsland(canvas: Canvas, w: Float, h: Float, d: Float, pad: Float) {
        val gap = 36f * d
        val sideW = ((w - gap - pad * 2f) / 2f).coerceAtLeast(36f * d)
        val r = (h - pad * 2f) / 2f

        leftSplitRect.set(pad, pad, pad + sideW, h - pad)
        rightSplitRect.set(w - pad - sideW, pad, w - pad, h - pad)

        leftSplitPath.reset()
        leftSplitPath.addRoundRect(leftSplitRect, r, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(leftSplitPath)
        drawAtmosphericBackdrop(canvas, w, h)
        if (!showsCelestialBackdrop()) drawMiniWeatherGlyph(canvas, leftSplitRect.left + 16f * d, leftSplitRect.centerY(), 8f * d)
        primaryTextPaint.textSize = (12.5f * d).coerceIn(11f, h * 0.36f)
        primaryTextPaint.textAlign = Paint.Align.LEFT
        val tStr = formatTemp(snapshot.tempC)
        val fm = primaryTextPaint.fontMetrics
        canvas.drawText(tStr, leftSplitRect.left + 28f * d, leftSplitRect.centerY() - (fm.ascent + fm.descent) / 2f, primaryTextPaint)
        canvas.restore()

        rightSplitPath.reset()
        rightSplitPath.addRoundRect(rightSplitRect, r, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(rightSplitPath)
        drawAtmosphericBackdrop(canvas, w, h)
        primaryTextPaint.textSize = (11.5f * d).coerceIn(10f, h * 0.33f)
        primaryTextPaint.textAlign = Paint.Align.CENTER
        val rightLabel = when {
            callState == TelephonyManager.CALL_STATE_OFFHOOK -> "CALL"
            mediaPillEnabled && mediaState.active && mediaState.isPlaying -> "♫"
            else -> "${snapshot.humidity}%"
        }
        canvas.drawText(rightLabel, rightSplitRect.centerX(), rightSplitRect.centerY() - (fm.ascent + fm.descent) / 2f, primaryTextPaint)
        canvas.restore()

        borderPaint.color = Color.argb(65, 255, 255, 255)
        canvas.drawRoundRect(leftSplitRect, r, r, borderPaint)
        canvas.drawRoundRect(rightSplitRect, r, r, borderPaint)
    }

    private fun drawAtmosphericBackdrop(canvas: Canvas, w: Float, h: Float) {
        val isNight = isNightModeActive()
        val isGolden = isGoldenHourVisual()
        val blurFactor = expandProgress.coerceIn(0f, 1f)
        val alphaScale = 1f - (blurFactor * 0.24f)

        fun scaleAlpha(colorInt: Int): Int {
            val a = (Color.alpha(colorInt) * alphaScale).toInt().coerceIn(75, 255)
            return Color.argb(a, Color.red(colorInt), Color.green(colorInt), Color.blue(colorInt))
        }

        val rawColors = when {
            isGolden -> intArrayOf(
                Color.parseColor("#FF7A18"),
                Color.parseColor("#AF3E4D"),
                Color.parseColor("#2A1538")
            )
            weatherCondition == "sunny" -> intArrayOf(
                Color.parseColor("#1B82E6"),
                Color.parseColor("#0D47A1"),
                Color.parseColor("#071733")
            )
            weatherCondition == "partly_cloudy" -> if (isNight) {
                intArrayOf(Color.parseColor("#091124"), Color.parseColor("#13203B"), Color.parseColor("#050811"))
            } else {
                intArrayOf(Color.parseColor("#1E6EC7"), Color.parseColor("#294C7A"), Color.parseColor("#0B1628"))
            }
            weatherCondition == "night_clear" -> intArrayOf(
                Color.parseColor("#040814"),
                Color.parseColor("#0C1633"),
                Color.parseColor("#03050C")
            )
            weatherCondition == "thunder" -> intArrayOf(
                Color.parseColor("#131524"),
                Color.parseColor("#241B3D"),
                Color.parseColor("#090A12")
            )
            weatherCondition == "rain" || weatherCondition == "drizzle" -> intArrayOf(
                Color.parseColor("#0F1D2E"),
                Color.parseColor("#1D334A"),
                Color.parseColor("#09111C")
            )
            weatherCondition == "snow" || weatherCondition == "hail" -> intArrayOf(
                Color.parseColor("#1D324A"),
                Color.parseColor("#355270"),
                Color.parseColor("#132030")
            )
            weatherCondition == "mist" -> intArrayOf(
                Color.parseColor("#2A3B4C"),
                Color.parseColor("#445A6E"),
                Color.parseColor("#1D2A36")
            )
            weatherCondition == "fog" -> intArrayOf(
                Color.parseColor("#3A3F47"),
                Color.parseColor("#555C66"),
                Color.parseColor("#24282E")
            )
            weatherCondition == "dust" || weatherCondition == "haze" -> intArrayOf(
                Color.parseColor("#543A1E"),
                Color.parseColor("#78552E"),
                Color.parseColor("#2B1D0E")
            )
            else -> if (isNight) {
                intArrayOf(Color.parseColor("#0D1322"), Color.parseColor("#182236"), Color.parseColor("#070A12"))
            } else {
                intArrayOf(Color.parseColor("#1E293B"), Color.parseColor("#334155"), Color.parseColor("#0F172A"))
            }
        }

        val colors = IntArray(rawColors.size) { idx -> scaleAlpha(rawColors[idx]) }

        bgPaint.shader = LinearGradient(0f, 0f, w, h, colors, null, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, bgPaint)
        bgPaint.shader = null

        if (lightningAlpha > 0.02f) {
            val lAlpha = (lightningAlpha * 165 * (1f - blurFactor * 0.4f)).toInt().coerceIn(0, 255)
            particlePaint.color = Color.argb(lAlpha, 215, 232, 255)
            canvas.drawRect(0f, 0f, w, h, particlePaint)
        }
    }

    private fun drawWeatherLayers(canvas: Canvas, w: Float, h: Float, d: Float) {
        val isNight = isNightModeActive()
        val isGolden = isGoldenHourVisual()

        when {
            isGolden -> drawGoldenHourSun(canvas, w * 0.22f, h * 0.65f, min(w, h) * 0.30f)
            weatherCondition == "sunny" -> drawSingleLeftSun(canvas, w * 0.22f, h * 0.42f, min(w, h) * 0.25f)
            weatherCondition == "partly_cloudy" -> {
                if (isNight) {
                    drawTwinklingStars(canvas, w, h)
                    drawRealisticMoon(canvas, w * 0.22f, h * 0.36f, min(w, h) * 0.24f)
                } else {
                    drawSingleLeftSun(canvas, w * 0.20f, h * 0.38f, min(w, h) * 0.22f)
                }
                drawMovingClouds(canvas, w, h, Color.argb(175, 240, 246, 255))
            }
            weatherCondition == "night_clear" -> {
                drawTwinklingStars(canvas, w, h)
                drawRealisticMoon(canvas, w * 0.22f, h * 0.38f, min(w, h) * 0.25f)
            }
            weatherCondition == "clouds" || weatherCondition == "grey_sky" -> {
                if (isNight) {
                    drawTwinklingStars(canvas, w, h)
                    drawRealisticMoon(canvas, w * 0.22f, h * 0.34f, min(w, h) * 0.20f)
                }
                val cloudTint = if (isNight) Color.argb(150, 140, 155, 180) else Color.argb(190, 215, 224, 236)
                drawMovingClouds(canvas, w, h, cloudTint)
            }
            weatherCondition == "rain" -> {
                drawMovingClouds(canvas, w, h, Color.argb(170, 95, 115, 140))
                drawRainStreaks(canvas, w, h, heavy = true)
            }
            weatherCondition == "drizzle" -> {
                drawMovingClouds(canvas, w, h, Color.argb(155, 130, 150, 175))
                drawRainStreaks(canvas, w, h, heavy = false)
            }
            weatherCondition == "thunder" -> {
                drawMovingClouds(canvas, w, h, Color.argb(195, 65, 72, 95))
                drawRainStreaks(canvas, w, h, heavy = true)
                if (lightningAlpha > 0.05f) {
                    particlePaint.style = Paint.Style.STROKE
                    particlePaint.strokeWidth = 2.4f * d
                    particlePaint.color = Color.argb((lightningAlpha * 255).toInt(), 255, 250, 200)
                    canvas.drawPath(lightningBolt, particlePaint)
                    particlePaint.style = Paint.Style.FILL
                }
            }
            weatherCondition == "snow" -> {
                drawSnowflakes(canvas, w, h)
            }
            weatherCondition == "hail" -> {
                drawHailstones(canvas, w, h)
            }
            weatherCondition == "mist" -> {
                drawMistOrFogLayer(canvas, w, h, isDenseFog = false)
            }
            weatherCondition == "fog" -> {
                drawMistOrFogLayer(canvas, w, h, isDenseFog = true)
            }
            weatherCondition == "windy" -> {
                drawMovingClouds(canvas, w, h, Color.argb(145, 220, 232, 245))
                drawWindRibbons(canvas, w, h, d)
            }
            weatherCondition == "dust" || weatherCondition == "haze" -> {
                drawDustSwirls(canvas, w, h)
            }
        }
    }

    private fun drawMistOrFogLayer(canvas: Canvas, w: Float, h: Float, isDenseFog: Boolean) {
        val bandCount = if (isDenseFog) 5 else 3
        for (i in 0 until bandCount) {
            val yFrac = 0.22f + i * (0.65f / bandCount)
            val cy = h * yFrac + sin(phase * (if (isDenseFog) 0.55f else 0.9f) + i * 1.4f) * (h * 0.05f)
            val bandH = if (isDenseFog) h * 0.34f else h * 0.20f
            val alpha = if (isDenseFog) 125 else 72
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
            particlePaint.color = if (isDenseFog) {
                Color.argb(55, 228, 232, 238)
            } else {
                Color.argb(42, 200, 230, 250)
            }
            canvas.drawCircle(px, py, r, particlePaint)
        }
    }

    private fun drawGoldenHourSun(canvas: Canvas, cx: Float, cy: Float, baseR: Float) {
        val pulse = 1.0f + 0.05f * sin(phase)
        val blurSpread = 1.0f + expandProgress * 0.65f
        val coreAlpha = (255f * (1f - expandProgress * 0.42f)).toInt().coerceIn(90, 255)

        particlePaint.shader = RadialGradient(
            cx,
            cy,
            baseR * 2.3f * pulse * blurSpread,
            intArrayOf(
                Color.argb(215, 255, 214, 102),
                Color.argb(125, 255, 118, 56),
                Color.argb(40, 255, 100, 45),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.45f, 0.78f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, baseR * 2.3f * pulse * blurSpread, particlePaint)
        particlePaint.shader = null

        particlePaint.color = Color.argb(coreAlpha, 255, 224, 130)
        canvas.drawCircle(cx, cy, baseR * 0.88f, particlePaint)
    }

    private fun drawSingleLeftSun(canvas: Canvas, cx: Float, cy: Float, sunR: Float) {
        val pulse = 1.0f + 0.04f * sin(phase)
        val blurSpread = 1.0f + expandProgress * 0.65f
        val coreAlpha = (255f * (1f - expandProgress * 0.42f)).toInt().coerceIn(90, 255)

        particlePaint.shader = RadialGradient(
            cx,
            cy,
            sunR * 2.2f * pulse * blurSpread,
            intArrayOf(
                Color.argb(180, 255, 224, 102),
                Color.argb(75, 255, 179, 0),
                Color.argb(28, 255, 160, 0),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.48f, 0.8f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, sunR * 2.2f * pulse * blurSpread, particlePaint)
        particlePaint.shader = null

        particlePaint.shader = RadialGradient(
            cx,
            cy,
            sunR,
            intArrayOf(
                Color.argb(coreAlpha, 255, 252, 236),
                Color.argb(coreAlpha, 255, 214, 10),
                Color.argb((coreAlpha * 0.8f).toInt(), 255, 165, 0)
            ),
            floatArrayOf(0f, 0.6f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, sunR, particlePaint)
        particlePaint.shader = null
    }

    private fun drawTwinklingStars(canvas: Canvas, w: Float, h: Float) {
        val blurFade = 1f - expandProgress * 0.35f
        for (i in 0 until 18) {
            val sx = ((i * 73 + 19) % 100) / 100f * w
            val sy = ((i * 41 + 11) % 100) / 100f * h
            val twinkle = (0.35f + 0.65f * abs(sin(phase * 1.4f + i))).coerceIn(0.2f, 1.0f)
            val bright = i % 3 == 0
            val starRadius = (if (bright) 2.2f else 1.4f) * (1f + expandProgress * 0.75f)
            val tint = starTints[i % starTints.size]
            val starAlpha = (twinkle * 225f * blurFade).toInt().coerceIn(0, 255)
            if (bright) {
                // Soft glow around the brighter stars.
                particlePaint.color = Color.argb((starAlpha * 0.22f).toInt(), Color.red(tint), Color.green(tint), Color.blue(tint))
                canvas.drawCircle(sx, sy, starRadius * 3.2f, particlePaint)
            }
            particlePaint.color = Color.argb(starAlpha, Color.red(tint), Color.green(tint), Color.blue(tint))
            canvas.drawCircle(sx, sy, starRadius, particlePaint)
        }
    }

    private fun drawRealisticMoon(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        val age = snapshot.lunarAgeDays
        val frac = (age / 29.530588853).toFloat().coerceIn(0f, 1f)
        val blurSpread = 1.0f + expandProgress * 0.65f
        val fade = 1f - expandProgress * 0.42f

        // Cool halo around the moon.
        particlePaint.shader = RadialGradient(
            cx,
            cy,
            radius * 2.4f * blurSpread,
            intArrayOf(
                Color.argb((110 * fade).toInt(), 205, 222, 255),
                Color.argb((40 * fade).toInt(), 170, 200, 255),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius * 2.4f * blurSpread, particlePaint)
        particlePaint.shader = null

        val moonSave = canvas.save()
        val moonClip = Path().apply { addCircle(cx, cy, radius, Path.Direction.CW) }
        canvas.clipPath(moonClip)

        // Lit surface: brightest toward the upper left, cooler grey toward the edge.
        particlePaint.shader = RadialGradient(
            cx - radius * 0.35f,
            cy - radius * 0.35f,
            radius * 1.9f,
            intArrayOf(
                Color.argb((255 * fade).toInt(), 252, 252, 255),
                Color.argb((255 * fade).toInt(), 222, 228, 238),
                Color.argb((255 * fade).toInt(), 150, 160, 178)
            ),
            floatArrayOf(0f, 0.6f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius, particlePaint)
        particlePaint.shader = null

        // Dark maria (seas) as soft blobs.
        val maria = arrayOf(
            floatArrayOf(-0.30f, -0.20f, 0.30f),
            floatArrayOf(0.18f, -0.04f, 0.24f),
            floatArrayOf(-0.10f, 0.30f, 0.20f),
            floatArrayOf(0.30f, 0.26f, 0.14f)
        )
        for (m in maria) {
            val mx = cx + m[0] * radius
            val my = cy + m[1] * radius
            val mr = m[2] * radius
            particlePaint.shader = RadialGradient(
                mx,
                my,
                mr,
                intArrayOf(Color.argb((70 * fade).toInt(), 120, 132, 152), Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(mx, my, mr, particlePaint)
        }
        particlePaint.shader = null

        // Craters: a dark bowl with a light rim on its lower right edge.
        val craters = arrayOf(
            floatArrayOf(-0.46f, 0.10f, 0.10f),
            floatArrayOf(0.44f, -0.42f, 0.09f),
            floatArrayOf(0.22f, 0.48f, 0.07f),
            floatArrayOf(-0.20f, 0.56f, 0.06f)
        )
        for (k in craters) {
            val kx = cx + k[0] * radius
            val ky = cy + k[1] * radius
            val kr = k[2] * radius
            particlePaint.color = Color.argb((46 * fade).toInt(), 255, 255, 255)
            canvas.drawCircle(kx + kr * 0.22f, ky + kr * 0.22f, kr, particlePaint)
            particlePaint.color = Color.argb((58 * fade).toInt(), 110, 120, 140)
            canvas.drawCircle(kx, ky, kr, particlePaint)
        }

        // Shadow that forms the phase, with a soft edge along the terminator.
        val shadowShift = if (frac <= 0.5f) {
            -radius * 2.0f * (frac / 0.5f)
        } else {
            radius * 2.0f * ((1.0f - frac) / 0.5f)
        }
        particlePaint.shader = RadialGradient(
            cx + shadowShift,
            cy,
            radius * 1.08f,
            intArrayOf(
                Color.argb(238, 8, 14, 28),
                Color.argb(232, 8, 14, 28),
                Color.argb(0, 8, 14, 28)
            ),
            floatArrayOf(0f, 0.86f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx + shadowShift, cy, radius * 1.08f, particlePaint)
        particlePaint.shader = null

        canvas.restoreToCount(moonSave)
    }

    private fun cloudSprite(color: Int): Bitmap {
        cloudSpriteCache[color]?.let { return it }
        val size = 128
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val spriteCanvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val baseAlpha = Color.alpha(color)
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        // Puffs as (x, y, radius) fractions of the sprite.
        val puffs = arrayOf(
            floatArrayOf(0.50f, 0.50f, 0.28f),
            floatArrayOf(0.28f, 0.60f, 0.20f),
            floatArrayOf(0.72f, 0.60f, 0.20f),
            floatArrayOf(0.40f, 0.42f, 0.22f),
            floatArrayOf(0.62f, 0.40f, 0.19f)
        )
        for (puff in puffs) {
            val px = puff[0] * size
            val py = puff[1] * size
            val pr = puff[2] * size
            paint.shader = RadialGradient(
                px,
                py,
                pr,
                intArrayOf(
                    Color.argb(baseAlpha, r, g, b),
                    Color.argb((baseAlpha * 0.6f).toInt(), r, g, b),
                    Color.argb(0, r, g, b)
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            spriteCanvas.drawCircle(px, py, pr, paint)
        }
        cloudSpriteCache[color] = bitmap
        return bitmap
    }

    private fun drawMovingClouds(canvas: Canvas, w: Float, h: Float, color: Int) {
        val sprite = cloudSprite(color)
        cloudDrawPaint.alpha = (255f * (1f - expandProgress * 0.28f)).toInt().coerceIn(0, 255)
        for (c in clouds) {
            val cx = c.x * w
            val cy = c.yRatio * h
            val r = min(w, h) * 0.20f * c.scale
            cloudDstRect.set(cx - r * 1.45f, cy - r * 1.05f, cx + r * 1.45f, cy + r * 0.95f)
            canvas.drawBitmap(sprite, null, cloudDstRect, cloudDrawPaint)
        }
    }

    private fun drawRainStreaks(canvas: Canvas, w: Float, h: Float, heavy: Boolean) {
        particlePaint.strokeCap = Paint.Cap.ROUND
        val count = if (heavy) particles.size else 18
        val baseLen = if (heavy) 12f else 7f
        val baseAlpha = if (heavy) 150f else 110f
        for (i in 0 until count) {
            val p = particles[i]
            val sx = p.x * w
            val sy = p.y * h
            // Nearer drops (bigger size) are longer, thicker and brighter.
            val depth = (p.size / 4.4f).coerceIn(0.35f, 1f)
            val len = baseLen + depth * baseLen
            particlePaint.strokeWidth = (if (heavy) 1.4f else 1.0f) + depth * 0.9f
            particlePaint.color = Color.argb((baseAlpha * depth + 40f).toInt().coerceIn(0, 255), 150, 210, 255)
            canvas.drawLine(sx, sy, sx + len * 0.18f, sy + len, particlePaint)
        }
    }

    private fun drawSnowflakes(canvas: Canvas, w: Float, h: Float) {
        for (p in particles) {
            val x = p.x * w
            val y = p.y * h
            val r = p.size * 1.25f
            // Soft glow around each flake, then the bright core.
            particlePaint.color = Color.argb(p.alpha / 4, 225, 240, 255)
            canvas.drawCircle(x, y, r * 2.1f, particlePaint)
            particlePaint.color = Color.argb(p.alpha, 255, 255, 255)
            canvas.drawCircle(x, y, r, particlePaint)
        }
    }

    private fun drawHailstones(canvas: Canvas, w: Float, h: Float) {
        for (p in particles) {
            particlePaint.color = Color.argb(235, 210, 240, 255)
            canvas.drawCircle(p.x * w, p.y * h, p.size * 1.35f, particlePaint)
        }
    }

    private fun drawWindRibbons(canvas: Canvas, w: Float, h: Float, d: Float) {
        particlePaint.style = Paint.Style.STROKE
        particlePaint.strokeWidth = 1.8f * d
        particlePaint.color = Color.argb(145, 215, 238, 255)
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
        for (p in particles) {
            particlePaint.color = Color.argb(150, 235, 190, 120)
            canvas.drawCircle(p.x * w, p.y * h, p.size * 1.3f, particlePaint)
        }
    }

    private fun drawCompactIslandContent(canvas: Canvas, w: Float, h: Float, d: Float) {
        val padX = 11f * d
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
            val fm = primaryTextPaint.fontMetrics
            canvas.drawText("● $timerStr", padX, centerY - (fm.ascent + fm.descent) / 2f, primaryTextPaint)
            primaryTextPaint.color = Color.WHITE

            primaryTextPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(formatTemp(snapshot.tempC), w - padX, centerY - (fm.ascent + fm.descent) / 2f, primaryTextPaint)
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
            val fm = primaryTextPaint.fontMetrics
            canvas.drawText(trackLabel, textLeft, centerY - (fm.ascent + fm.descent) / 2f, primaryTextPaint)
            return
        }

        val iconR = (8.5f * d).coerceAtMost(h * 0.25f)
        if (!showsCelestialBackdrop()) drawMiniWeatherGlyph(canvas, padX + iconR, centerY, iconR)

        val tempStr = formatTemp(snapshot.tempC)
        primaryTextPaint.textSize = (13.5f * d).coerceIn(11f, h * 0.38f)
        primaryTextPaint.textAlign = Paint.Align.RIGHT
        val fm = primaryTextPaint.fontMetrics
        val tempY = centerY - (fm.ascent + fm.descent) / 2f
        canvas.drawText(tempStr, w - padX, tempY, primaryTextPaint)

        val tempWidth = primaryTextPaint.measureText(tempStr)
        val badgeRight = w - padX - tempWidth - 6f * d
        val badgeLeft = padX + iconR * 2f + 6f * d
        if (badgeRight - badgeLeft >= 34f * d) {
            val topAlert = snapshot.alerts.firstOrNull()
            val badgeText = when {
                topAlert != null -> topAlert.code
                else -> "${snapshot.humidity}%"
            }
            secondaryTextPaint.textSize = (10.5f * d).coerceIn(9.5f, h * 0.30f)
            secondaryTextPaint.color = when {
                topAlert != null -> topAlert.severityColor
                else -> Color.parseColor("#D1D1D6")
            }
            secondaryTextPaint.textAlign = Paint.Align.RIGHT
            val sfm = secondaryTextPaint.fontMetrics
            canvas.drawText(badgeText, badgeRight, centerY - (sfm.ascent + sfm.descent) / 2f, secondaryTextPaint)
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
        when (weatherCondition) {
            "sunny", "golden_hour" -> {
                particlePaint.color = Color.parseColor("#FFD60A")
                canvas.drawCircle(cx, cy, r * 0.72f, particlePaint)
            }
            "night_clear" -> {
                particlePaint.color = Color.parseColor("#E5E5EA")
                canvas.drawCircle(cx, cy, r * 0.68f, particlePaint)
                particlePaint.color = Color.parseColor("#0A1328")
                canvas.drawCircle(cx + r * 0.30f, cy - r * 0.22f, r * 0.56f, particlePaint)
            }
            "rain", "drizzle", "thunder" -> {
                particlePaint.color = Color.parseColor("#64D2FF")
                canvas.drawCircle(cx - r * 0.25f, cy - r * 0.1f, r * 0.48f, particlePaint)
                canvas.drawCircle(cx + r * 0.28f, cy - r * 0.05f, r * 0.42f, particlePaint)
            }
            "snow", "hail" -> {
                particlePaint.color = Color.WHITE
                canvas.drawCircle(cx, cy, r * 0.65f, particlePaint)
            }
            "mist", "fog" -> {
                particlePaint.color = Color.parseColor("#CBD5E1")
                canvas.drawRoundRect(cx - r * 0.8f, cy - r * 0.35f, cx + r * 0.8f, cy - r * 0.12f, 3f, 3f, particlePaint)
                canvas.drawRoundRect(cx - r * 0.6f, cy + r * 0.10f, cx + r * 0.9f, cy + r * 0.33f, 3f, 3f, particlePaint)
            }
            else -> {
                particlePaint.color = Color.parseColor("#E2E8F0")
                canvas.drawCircle(cx - r * 0.2f, cy, r * 0.52f, particlePaint)
                canvas.drawCircle(cx + r * 0.28f, cy + r * 0.08f, r * 0.44f, particlePaint)
            }
        }
    }

    private fun drawExpandedDashboard(canvas: Canvas, w: Float, h: Float, d: Float) {
        val pad = 16f * d

        val peek = activePeek
        if (peek != null && System.currentTimeMillis() < peek.expiresAtMs) {
            drawSingleExpandPeekCard(canvas, w, h, d, pad, peek)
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
        if (extrasOpen && activeTab == 0) drawExtrasPanel(canvas, pad, contentTop, w - pad, contentBottom, d)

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

    // Weather warnings from the alert list. They show in the notch as red popups until swiped away.
    private fun currentWarningPeeks(): List<PeekAlert> {
        return snapshot.alerts.map { alert ->
            PeekAlert(
                packageName = "weather.warning",
                appLabel = "WEATHER WARNING",
                title = alert.title,
                text = alert.detail,
                signature = "wx|" + alert.code,
                expiresAtMs = Long.MAX_VALUE,
                warning = true
            )
        }
    }

    // Shows the next weather warning the user has not dismissed. Notification peeks always go first.
    private fun refreshWeatherWarnings() {
        val warnings = currentWarningPeeks()
        val liveSigs = warnings.map { it.signature }.toSet()
        dismissedWarningSigs.retainAll(liveSigs)
        val current = activePeek
        if (current != null) {
            if (!current.warning) return
            if (current.signature in liveSigs) return
            activePeek = null
        }
        val next = warnings.firstOrNull { it.signature !in dismissedWarningSigs }
        if (next == null) {
            if (peekAutoExpanded && isExpanded) {
                peekAutoExpanded = false
                setExpandedState(false)
            }
            return
        }
        activePeek = next
        if (!isExpanded) {
            peekAutoExpanded = true
            setExpandedState(true)
        } else {
            peekAutoExpanded = false
            invalidate()
        }
    }

    private fun drawWarningPeekCard(canvas: Canvas, w: Float, h: Float, d: Float, pad: Float, peek: PeekAlert) {
        badgePaint.color = Color.argb(70, 255, 69, 58)
        canvas.drawRoundRect(pad, pad, pad + 130f * d, pad + 22f * d, 11f * d, 11f * d, badgePaint)
        primaryTextPaint.textSize = 10f * d
        primaryTextPaint.textAlign = Paint.Align.CENTER
        primaryTextPaint.color = Color.parseColor("#FF453A")
        canvas.drawText("WEATHER WARNING", pad + 65f * d, pad + 14.5f * d, primaryTextPaint)

        primaryTextPaint.textAlign = Paint.Align.RIGHT
        primaryTextPaint.color = Color.parseColor("#E5E5EA")
        canvas.drawText("Swipe to dismiss", w - pad, pad + 14.5f * d, primaryTextPaint)

        cardRect.set(pad, pad + 30f * d, w - pad, h - pad - 18f * d)
        badgePaint.color = Color.argb(60, 255, 69, 58)
        canvas.drawRoundRect(cardRect, 16f * d, 16f * d, badgePaint)

        primaryTextPaint.textSize = 14f * d
        primaryTextPaint.textAlign = Paint.Align.LEFT
        primaryTextPaint.color = Color.parseColor("#FF453A")
        canvas.drawText(
            ellipsizeText(peek.title, primaryTextPaint, cardRect.width() - 24f * d),
            cardRect.left + 12f * d,
            cardRect.top + 22f * d,
            primaryTextPaint
        )

        secondaryTextPaint.textSize = 12f * d
        secondaryTextPaint.textAlign = Paint.Align.LEFT
        secondaryTextPaint.color = Color.WHITE
        canvas.drawText(
            ellipsizeText(peek.text, secondaryTextPaint, cardRect.width() - 24f * d),
            cardRect.left + 12f * d,
            cardRect.top + 42f * d,
            secondaryTextPaint
        )

        val barTop = h - pad - 10f * d
        badgePaint.color = Color.parseColor("#FF453A")
        canvas.drawRoundRect(pad, barTop, w - pad, barTop + 4f * d, 2f * d, 2f * d, badgePaint)
    }

    private fun drawSingleExpandPeekCard(
        canvas: Canvas,
        w: Float,
        h: Float,
        d: Float,
        pad: Float,
        peek: PeekAlert
    ) {
        if (peek.warning) {
            drawWarningPeekCard(canvas, w, h, d, pad, peek)
            return
        }
        val remainMs = (peek.expiresAtMs - System.currentTimeMillis()).coerceAtLeast(0L)
        val progressRatio = (remainMs / 4500f).coerceIn(0f, 1f)

        badgePaint.color = Color.argb(65, 10, 132, 255)
        canvas.drawRoundRect(pad, pad, pad + 110f * d, pad + 22f * d, 11f * d, 11f * d, badgePaint)
        primaryTextPaint.textSize = 10f * d
        primaryTextPaint.textAlign = Paint.Align.CENTER
        primaryTextPaint.color = Color.parseColor("#64D2FF")
        canvas.drawText(ellipsizeText(peek.appLabel, primaryTextPaint, 96f * d), pad + 55f * d, pad + 14.5f * d, primaryTextPaint)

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
            ellipsizeText(peek.text.ifBlank { "Charging started" }, secondaryTextPaint, cardRect.width() - 24f * d),
            cardRect.left + 12f * d,
            cardRect.top + 42f * d,
            secondaryTextPaint
        )

        val barTop = h - pad - 10f * d
        badgePaint.color = Color.argb(45, 255, 255, 255)
        canvas.drawRoundRect(pad, barTop, w - pad, barTop + 4f * d, 2f * d, 2f * d, badgePaint)
        badgePaint.color = Color.parseColor("#30D158")
        canvas.drawRoundRect(pad, barTop, pad + (w - pad * 2f) * progressRatio, barTop + 4f * d, 2f * d, 2f * d, badgePaint)
    }

    // The big sun or moon in the sky already shows for these, so the small icon is skipped.
    private fun showsCelestialBackdrop(): Boolean {
        return isGoldenHourVisual() || weatherCondition == "sunny" ||
            weatherCondition == "night_clear" || weatherCondition == "partly_cloudy"
    }

    // "Day 2 • Waxing Crescent" becomes "Moon Day 2".
    private fun moonAgeShort(): String {
        val day = snapshot.moonPhaseName.substringBefore(" •").trim()
        return "Moon $day"
    }

    // Three dots in the top right of the Today tab. Tapping them opens the extra info panel.
    // Three dots in the top right of the Today tab. They turn red while a weather warning is active.
    private fun drawExtrasDots(canvas: Canvas, cx: Float, cy: Float, d: Float) {
        extrasDotsRect.set(cx - 10f * d, cy - 10f * d, cx + 10f * d, cy + 10f * d)
        particlePaint.color = when {
            snapshot.alerts.isNotEmpty() -> Color.parseColor("#FF453A")
            extrasOpen -> Color.WHITE
            else -> Color.argb(190, 255, 255, 255)
        }
        for (i in -1..1) {
            canvas.drawCircle(cx + i * 4.5f * d, cy, 1.6f * d, particlePaint)
        }
    }

    // Extra info panel with the same text size as the Today header. Tap anywhere to close.
    private fun drawExtrasPanel(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, d: Float) {
        extrasPanelRect.set(left, top, right, bottom)
        badgePaint.color = Color.argb(235, 10, 14, 26)
        canvas.drawRoundRect(extrasPanelRect, 14f * d, 14f * d, badgePaint)
        secondaryTextPaint.textSize = 10.5f * d
        secondaryTextPaint.textAlign = Paint.Align.LEFT
        var rowTop = top + 20f * d
        val warnings = currentWarningPeeks()
        if (warnings.isEmpty()) {
            secondaryTextPaint.color = Color.parseColor("#8E8E93")
            canvas.drawText("No active weather warnings", left + 14f * d, rowTop, secondaryTextPaint)
        } else {
            secondaryTextPaint.color = Color.parseColor("#FF453A")
            for (warning in warnings.take(2)) {
                canvas.drawText(
                    ellipsizeText("WARNING: ${warning.title}", secondaryTextPaint, right - left - 28f * d),
                    left + 14f * d,
                    rowTop,
                    secondaryTextPaint
                )
                rowTop += 15f * d
            }
        }
        rowTop += 6f * d
        secondaryTextPaint.color = Color.parseColor("#E2E8F0")
        val items = arrayOf(
            "Moon age: ${snapshot.moonPhaseName}",
            "Air quality (US AQI): ${snapshot.aqiUs}",
            "UV index: ${snapshot.uvIndex.toInt()}",
            "Feels like: ${formatTemp(snapshot.feelsLikeC)}",
            "Dew point: ${formatTemp(snapshot.dewPointC)}",
            "Visibility: ${String.format(Locale.US, "%.1f", snapshot.visibilityKm)} km"
        )
        val colW = (right - left - 28f * d) / 2f
        for (i in items.indices) {
            val x = left + 14f * d + (i % 2) * colW
            val y = rowTop + (i / 2) * 16f * d
            canvas.drawText(items[i], x, y, secondaryTextPaint)
        }
        canvas.drawText("Tap anywhere to close", left + 14f * d, bottom - 8f * d, secondaryTextPaint)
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
        // Night moon age and air quality go on the same line in the same size, only when they fit.
        val infoPrefs = context.getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
        val infoRoom = (right - (left + tempW + 10f * d)) - 30f * d
        var infoLine = hiLo
        if (isNightModeActive() && infoPrefs.getBoolean("show_moon_expanded", true)) {
            val withMoon = "$infoLine • ${moonAgeShort()}"
            if (secondaryTextPaint.measureText(withMoon) <= infoRoom) infoLine = withMoon
        }
        if (infoPrefs.getBoolean("show_aqi_expanded", true)) {
            val withAqi = "$infoLine • AQI ${snapshot.aqiUs}"
            if (secondaryTextPaint.measureText(withAqi) <= infoRoom) infoLine = withAqi
        }
        canvas.drawText(infoLine, left + tempW + 10f * d, top + 26f * d, secondaryTextPaint)
        drawExtrasDots(canvas, right - 10f * d, top + 10f * d, d)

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
            val prefix = if (item.isCurrentGps) "GPS • " else if (isSelected) "★ " else "• "
            canvas.drawText(
                ellipsizeText(prefix + item.label, primaryTextPaint, selRect.width() - 16f * d),
                left + 10f * d,
                rowRect.centerY() + 4f * d,
                primaryTextPaint
            )
        }
    }

    // Position on the progress bar under a touch point, from 0 to 1.
    private fun scrubRatioAt(x: Float): Float {
        val width = progressBarRect.width()
        return if (width <= 0f) 0f else ((x - progressBarRect.left) / width).coerceIn(0f, 1f)
    }

    private fun formatMediaTime(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val minutes = totalSec / 60L
        val seconds = totalSec % 60L
        return if (minutes >= 60L) {
            String.format(Locale.US, "%d:%02d:%02d", minutes / 60L, minutes % 60L, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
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
        // While dragging, the title line shows the position being chosen.
        val titleLabel = if (scrubbing) {
            formatMediaTime((mediaState.durationMs * scrubRatio).toLong()) + " / " + formatMediaTime(mediaState.durationMs)
        } else {
            ellipsizeText(mediaState.title.ifBlank { "Active Media" }, primaryTextPaint, titleMaxW)
        }
        canvas.drawText(titleLabel, openAppBtnRect.right + 6f * d, cy + 3.5f * d, primaryTextPaint)

        primaryTextPaint.textAlign = Paint.Align.CENTER
        canvas.drawText("⏮", prevBtnRect.centerX(), cy + 3.5f * d, primaryTextPaint)
        canvas.drawText(if (mediaState.isPlaying) "⏸" else "▶", playPauseBtnRect.centerX(), cy + 3.5f * d, primaryTextPaint)
        canvas.drawText("⏭", nextBtnRect.centerX(), cy + 3.5f * d, primaryTextPaint)

        val pos = getLiveMediaPositionMs()
        val dur = mediaState.durationMs
        progressBarRect.set(openAppBtnRect.right + 6f * d, bottom - 4f * d, prevBtnRect.left - 6f * d, bottom - 1.5f * d)
        if (dur > 0L && progressBarRect.width() > 16f * d) {
            val ratio = if (scrubbing) scrubRatio else (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            badgePaint.color = Color.argb(55, 255, 255, 255)
            canvas.drawRoundRect(progressBarRect, 1.5f * d, 1.5f * d, badgePaint)
            badgePaint.color = Color.parseColor("#30D158")
            canvas.drawRoundRect(
                progressBarRect.left,
                progressBarRect.top,
                progressBarRect.left + progressBarRect.width() * ra
