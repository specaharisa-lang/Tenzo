lpackage com.tenzo.notch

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
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

class AnimatedNotchWeatherView(
  context: Context,
  internal val onRequestRefresh: () -> Unit
) : View(context) {

  internal var baseWidthDp = 225
  internal var baseHeightDp = 44
  internal var topMarginDp = 8
  internal var notchStyle = 0
  internal var useFahrenheit = false
  internal var batteryEdgeGlowEnabled = true
  internal var optimizedChargingEnabled = true
  internal var chargeLimit80Enabled = false
  internal var mediaPillEnabled = true
  internal var liveActivityEnabled = true
  internal var smartPeekEnabled = true

  internal var weatherCondition = "sunny"
  internal var forcedWeather = ""
  internal var statusNote = ""
  internal var isExpanded = false
  internal var expandProgress = 0f
  internal var expandAnimator: ValueAnimator? = null
  internal var activeTab = 0 // 0=Today, 1=14-Day, 2=Radar/Alerts, 3=Places, 4=Match
  internal var screenActive = true

  // 0 = Weather (Default), 1 = Football, 2 = Cricket
  internal var activeSwipeMode = 0

  internal var activePeek: PeekAlert? = null
  internal var peekAutoExpanded = false
  internal val displayedPeekSignatures = LinkedHashSet<String>()
  internal val dismissedWarningSigs = HashSet<String>()

  internal var mediaState = MediaState()
  internal var activeMediaController: MediaController? = null
  internal var callState = TelephonyManager.CALL_STATE_IDLE
  internal var callStartTimeMs: Long? = null

  internal var batteryInfo = BatteryTelemetry()
  internal var phase = 0f
  internal var frameCounter = 0L

  internal var snapshot = WeatherSnapshot(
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
    lunarAgeDays = 3.5,
    moonPhaseName = "Day 4 • Waxing Crescent",
    nowcastSummary = "Clear / Dry for next 60m",
    alerts = emptyList(),
    hourly = emptyList(),
    minutely = emptyList(),
    dailyForecast = emptyList()
  )

  internal val quickPlaces = ArrayList<QuickLocationItem>()
  internal var snapshotReceivedAtMs = 0L
  internal var activeQuickIndex = 0
  internal val placeDeleteRects = ArrayList<Pair<Int, RectF>>()
  internal val placeSelectRects = ArrayList<Pair<Int, RectF>>()
  internal val addPlaceBtnRect = RectF()
  internal var nextAddableCityCursor = 0

  internal val sports = SportsLive(
    context,
    onChange = { invalidate() },
    onFocusSports = {
      activeSwipeMode = 1
      if (isExpanded) {
        activeTab = 4
      }
      invalidate()
    },
    isScreenActive = { screenActive }
  )

  internal val cricket = CricketLive(
    context,
    onChange = { invalidate() },
    onFocusCricket = {
      activeSwipeMode = 2
      invalidate()
    },
    isScreenActive = { screenActive }
  )

  internal var lastGoalTestMs = 0L
  internal var touchStartX = 0f
  internal var touchStartY = 0f
  internal var touchMoved = false
  internal var scrubbing = false
  internal var scrubRatio = 0f
  internal val extrasDotsRect = RectF()
  internal val compactBackdropAlpha = 214
  internal val extrasGoogleRect = RectF()
  internal val extrasGooglePaint = Paint(Paint.ANTI_ALIAS_FLAG)
  internal val extrasGoogleTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    color = Color.parseColor("#64D2FF")
  }
  internal val extrasPanelRect = RectF()
  internal var extrasOpen = false

  internal val radarBoxRect = RectF()
  internal val radarModeBtnRect = RectF()
  internal var useMapTilesMode = true
  internal var radarPanX = 0f
  internal var radarPanY = 0f
  internal var radarZoom = 1.0f
  internal var radarDragging = false

  internal val tabRects = Array(5) { RectF() }
  internal val prevBtnRect = RectF()
  internal val playPauseBtnRect = RectF()
  internal val nextBtnRect = RectF()
  internal val progressBarRect = RectF()
  internal val openAppBtnRect = RectF()
  internal val refreshBtnRect = RectF()
  internal val settingsBtnRect = RectF()

  internal val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
  internal val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeWidth = 1.6f
  }
  internal val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
  }
  internal val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
  internal val primaryTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = Color.WHITE
    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
  }
  internal val secondaryTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = Color.parseColor("#AEAEB2")
    typeface = Typeface.create("sans-serif", Typeface.NORMAL)
  }
  internal val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG)

  internal val islandRect = RectF()
  internal val leftSplitRect = RectF()
  internal val rightSplitRect = RectF()
  internal val clipPath = Path()
  internal val leftSplitPath = Path()
  internal val rightSplitPath = Path()
  internal val cardRect = RectF()

  internal data class Particle(
    var x: Float,
    var y: Float,
    var speedX: Float,
    var speedY: Float,
    var size: Float,
    var alpha: Int,
    var phaseOffset: Float
  )

  internal data class CloudBody(
    var x: Float,
    var yRatio: Float,
    var scale: Float,
    var speed: Float,
    var alpha: Int
  )

  internal val particles = ArrayList<Particle>()
  internal val clouds = ArrayList<CloudBody>()
  internal var lightningAlpha = 0f
  internal val lightningBolt = Path()
  internal var animator: ValueAnimator? = null

  internal data class ShootingStar(
    var x: Float,
    var y: Float,
    val dirX: Float,
    val dirY: Float,
    val speed: Float,
    val length: Float,
    val totalFrames: Int,
    var frame: Int
  )

  internal val shootingStars = ArrayList<ShootingStar>()
  internal val shootingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeCap = Paint.Cap.ROUND
  }
  internal val frostPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
  internal val frostDstRect = RectF()
  internal val frostScale = 0.18f
  internal val frostMaxAlpha = 200f
  internal var frostBitmap: Bitmap? = null
  internal val cloudSpriteCache = HashMap<Int, Bitmap>()
  internal val cloudDrawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
  internal val cloudDstRect = RectF()
  internal val starTints = intArrayOf(
    Color.rgb(205, 226, 255),
    Color.rgb(255, 240, 210),
    Color.WHITE,
    Color.rgb(185, 215, 255)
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

  // Every ~12.5 seconds (between 10s and 15s), returns a smooth 0f..1f burst
  // for soft sun/moon glow and periodic unextended animations.
  internal fun periodicBurstFactor(offsetSec: Float = 0f): Float {
    val sec = (SystemClock.elapsedRealtime() / 1000f) + offsetSec
    val cycleSec = 12.5f
    val posInCycle = ((sec % cycleSec) + cycleSec) % cycleSec
    val activeWindowSec = 2.4f
    if (posInCycle > activeWindowSec) return 0f
    val t = posInCycle / activeWindowSec
    return sin(t * PI.toFloat()).coerceIn(0f, 1f)
  }

  // Gentle periodic rotation every ~12.5s instead of constant spinning.
  internal fun periodicSlowAngle(offsetSec: Float = 0f): Float {
    val sec = (SystemClock.elapsedRealtime() / 1000f) + offsetSec
    val cycleSec = 12.5f
    val cycles = floor(sec / cycleSec)
    val burst = periodicBurstFactor(offsetSec)
    return (cycles * 0.22f + burst * 0.14f)
  }

  fun expandFromOutside() {
    setExpandedState(true)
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

  internal fun resolveAutoWeatherCondition(snap: WeatherSnapshot): String {
    if (snap.isGoldenHour && snap.condition in listOf("sunny", "partly_cloudy", "night_clear", "stargazing")) {
      return "golden_hour"
    }
    val isNightSnap = !snap.isDay || snap.condition == "night_clear" || snap.condition == "stargazing"
    val nonClearConditions = setOf(
      "drizzle", "rain", "thunder", "snow", "hail", "dust", "fog", "mist", "haze", "clouds", "grey_sky", "partly_cloudy"
    )
    if (isNightSnap && snap.condition !in nonClearConditions) {
      return "stargazing"
    }
    return snap.condition
  }

  fun applyWeatherSnapshot(newSnap: WeatherSnapshot) {
    snapshot = newSnap
    statusNote = if (newSnap.isFromOfflineCache) "Offline Cache" else ""
    if (forcedWeather.isEmpty()) {
      weatherCondition = resolveAutoWeatherCondition(newSnap)
    }
    rebuildQuickPlacesList()
    refreshWeatherWarnings()
    snapshotReceivedAtMs = System.currentTimeMillis()
    refreshRainPopup()
    invalidate()
  }

  internal fun hiddenPlaceLabels(prefs: android.content.SharedPreferences): MutableSet<String> {
    val raw = prefs.getString("hidden_places", "") ?: ""
    return raw.split("|").filter { it.isNotBlank() }.toMutableSet()
  }

  internal fun rebuildQuickPlacesList() {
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

    val hidden = hiddenPlaceLabels(prefs)
    val presets = listOf(
      QuickLocationItem("Islamabad, PK", 33.6844, 73.0479),
      QuickLocationItem("Karachi, PK", 24.8607, 67.0011),
      QuickLocationItem("Murree Hills, PK", 33.9070, 73.3943),
      QuickLocationItem("Nathia Gali, PK", 34.0736, 73.3818),
      QuickLocationItem("London, UK", 51.5072, -0.1276)
    )
    for (p in presets) {
      if (hidden.contains(p.label)) continue
      if (quickPlaces.none { it.label.equals(p.label, ignoreCase = true) }) {
        quickPlaces.add(p)
      }
    }
  }

  internal fun addQuickPlaceFromPool() {
    val pool = listOf(
      QuickLocationItem("Lahore, PK", 31.5204, 74.3587),
      QuickLocationItem("Skardu, PK", 35.2971, 75.6333),
      QuickLocationItem("Hunza, PK", 36.3167, 74.6500),
      QuickLocationItem("Dubai, AE", 25.2048, 55.2708),
      QuickLocationItem("Riyadh, SA", 24.7136, 46.6753),
      QuickLocationItem("Istanbul, TR", 41.0082, 28.9784)
    )
    val candidate = pool.firstOrNull { cand ->
      quickPlaces.none { it.label.equals(cand.label, ignoreCase = true) }
    } ?: pool[nextAddableCityCursor % pool.size]
    nextAddableCityCursor++

    val prefs = context.getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
    val hidden = hiddenPlaceLabels(prefs)
    hidden.remove(candidate.label)
    prefs.edit()
      .putString("hidden_places", hidden.joinToString("|"))
      .putString("custom_city_name", candidate.label)
      .putString("custom_city_lat", candidate.lat.toString())
      .putString("custom_city_lon", candidate.lon.toString())
      .apply()

    rebuildQuickPlacesList()
    val targetIdx = quickPlaces.indexOfFirst { it.label.equals(candidate.label, ignoreCase = true) }.coerceAtLeast(0)
    selectQuickPlace(targetIdx)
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
        weatherCondition = resolveAutoWeatherCondition(snapshot)
      }
      val goalTest = prefs.getLong("goal_test_ms", 0L)
      if (goalTest > 0L && goalTest != lastGoalTestMs) {
        lastGoalTestMs = goalTest
        sports.testGoal()
      }
      sports.refresh()
      cricket.refresh()
      rebuildQuickPlacesList()
      requestLayout()
      invalidate()
    } catch (ignored: Exception) {
    }
  }

  internal fun startAnimator() {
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
    cricket.shutdown()
  }

  internal fun setExpandedState(expand: Boolean) {
    if (isExpanded == expand) return
    isExpanded = expand
    if (!expand) {
      peekAutoExpanded = false
      extrasOpen = false
      radarDragging = false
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

  internal fun toggleExpand() {
    setExpandedState(!isExpanded)
  }

  internal fun cycleSwipeMode(step: Int = 1) {
    activeSwipeMode = ((activeSwipeMode + step) % 3 + 3) % 3
    extrasOpen = false
    requestLayout()
    invalidate()
  }

  internal fun isClearNightSky(): Boolean {
    if (!isNightModeActive()) return false
    return weatherCondition !in setOf(
      "drizzle", "rain", "thunder", "snow", "hail", "dust", "fog", "mist", "haze"
    )
  }

  internal fun updateShootingStars() {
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
    val burst = periodicBurstFactor(2.0f)
    if (burst <= 0.05f) return
    val isStargazing = weatherCondition == "stargazing"
    val maxStars = if (isStargazing) 3 else 1
    val spawnChance = if (isStargazing) 0.03f * burst else 0.01f * burst
    if (shootingStars.size < maxStars && isClearNightSky() && Random.nextFloat() < spawnChance) {
      spawnShootingStar(w, h, isStargazing)
    }
  }

  internal fun spawnShootingStar(w: Float, h: Float, boosted: Boolean) {
    val d = resources.displayMetrics.density
    val angle = 0.42f + Random.nextFloat() * 0.34f
    shootingStars.add(
      ShootingStar(
        x = w * (0.35f + Random.nextFloat() * 0.72f),
        y = h * (-0.18f + Random.nextFloat() * 0.42f),
        dirX = -cos(angle),
        dirY = sin(angle),
        speed = ((if (boosted) 5.5f else 4.8f) + Random.nextFloat() * 2.2f) * d,
        length = ((if (boosted) 54f else 42f) + Random.nextFloat() * 32f) * d,
        totalFrames = 36 + Random.nextInt(14),
        frame = 0
      )
    )
  }

  internal fun drawShootingStars(canvas: Canvas, d: Float) {
    for (star in shootingStars) {
      val t = star.frame.toFloat() / star.totalFrames
      val envelope = min(t * 4f, 1f) * min((1f - t) * 3f, 1f)
      if (envelope <= 0.01f) continue
      val segments = 12
      for (i in 0 until segments) {
        val t0 = i.toFloat() / segments
        val t1 = (i + 1).toFloat() / segments
        val fade = 1f - t0
        shootingPaint.color = Color.argb(
          (envelope * fade * fade * 220f).toInt().coerceIn(0, 255),
          236, 245, 255
        )
        shootingPaint.strokeWidth = (1.9f - 1.0f * t0) * d
        canvas.drawLine(
          star.x - star.dirX * star.length * t0,
          star.y - star.dirY * star.length * t0,
          star.x - star.dirX * star.length * t1,
          star.y - star.dirY * star.length * t1,
          shootingPaint
        )
      }
      particlePaint.color = Color.argb((envelope * 80f).toInt().coerceIn(0, 255), 210, 232, 255)
      canvas.drawCircle(star.x, star.y, 3.6f * d, particlePaint)
      particlePaint.color = Color.argb((envelope * 235f).toInt().coerceIn(0, 255), 255, 255, 255)
      canvas.drawCircle(star.x, star.y, 1.4f * d, particlePaint)
    }
  }

  internal fun renderFrostedBackground(canvas: Canvas, w: Float, h: Float, d: Float, alpha: Int) {
    val bw = (w * frostScale).toInt().coerceAtLeast(1)
    val bh = (h * frostScale).toInt().coerceAtLeast(1)
    val existing = frostBitmap
    val bitmap: Bitmap = if (existing != null && existing.width == bw && existing.height == bh) {
      existing
    } else {
      existing?.recycle()
      Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888).also { frostBitmap = it }
    }
    val buffer = Canvas(bitmap)
    buffer.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
    buffer.scale(bw / w, bh / h)
    drawAtmosphericBackdrop(buffer, w, h)
    drawWeatherLayers(buffer, w, h, d)
    frostDstRect.set(0f, 0f, w, h)
    frostPaint.alpha = alpha.coerceIn(0, 255)
    canvas.drawBitmap(bitmap, null, frostDstRect, frostPaint)
  }

  internal fun formatTemp(tempC: Double): String {
    val v = if (useFahrenheit) (tempC * 9.0 / 5.0) + 32.0 else tempC
    return "${v.toInt()}°"
  }

  internal fun formatTempWithUnit(tempC: Double): String {
    val v = if (useFahrenheit) (tempC * 9.0 / 5.0) + 32.0 else tempC
    val u = if (useFahrenheit) "F" else "C"
    return "${v.toInt()}°$u"
  }

  internal fun getLiveMediaPositionMs(): Long {
    if (!mediaState.active) return 0L
    val base = mediaState.positionMs.coerceAtLeast(0L)
    if (!mediaState.isPlaying || mediaState.syncedAtElapsedMs <= 0L) {
      return if (mediaState.durationMs > 0L) base.coerceAtMost(mediaState.durationMs) else base
    }
    val elapsedSinceSync = (SystemClock.elapsedRealtime() - mediaState.syncedAtElapsedMs).coerceAtLeast(0L)
    val estimated = base + (elapsedSinceSync * mediaState.playbackSpeed).toLong()
    return if (mediaState.durationMs > 0L) estimated.coerceIn(0L, mediaState.durationMs) else estimated
  }

  internal fun isSportsVisible(): Boolean = sports.isEnabled() && (sports.hasFollowedMatch() || sports.isBannerActive())

  internal fun isNightModeActive(): Boolean {
    return when (weatherCondition) {
      "night_clear", "stargazing" -> true
      "sunny", "golden_hour" -> false
      else -> !snapshot.isDay
    }
  }

  internal fun isGoldenHourVisual(): Boolean {
    return weatherCondition == "golden_hour" || (forcedWeather.isEmpty() && snapshot.isGoldenHour)
  }

  internal fun initParticles() {
    particles.clear()
    for (i in 0 until 42) {
      particles.add(
        Particle(
          x = Random.nextFloat(),
          y = Random.nextFloat(),
          speedX = Random.nextFloat() * 0.011f + 0.003f,
          speedY = Random.nextFloat() * 0.020f + 0.010f,
          size = Random.nextFloat() * 2.8f + 1.2f,
          alpha = Random.nextInt(120, 225),
          phaseOffset = Random.nextFloat() * 6.28f
        )
      )
    }
  }

  internal fun initClouds() {
    clouds.clear()
    clouds.add(CloudBody(0.24f, 0.28f, 1.00f, 0.0008f, 165))
    clouds.add(CloudBody(0.62f, 0.36f, 1.15f, 0.0006f, 180))
    clouds.add(CloudBody(0.88f, 0.24f, 0.85f, 0.0010f, 145))
  }

  internal fun updatePhysics() {
    updateShootingStars()
    val isMistOrFog = weatherCondition == "mist" || weatherCondition == "fog" || weatherCondition == "haze"
    for (c in clouds) {
      val speedMult = when {
        weatherCondition == "windy" -> 2.1f
        isMistOrFog -> 0.45f
        else -> 0.75f
      }
      c.x += c.speed * speedMult
      if (c.x > 1.28f) c.x = -0.28f
    }

    for (p in particles) {
      when (weatherCondition) {
        "rain", "thunder" -> {
          p.y += p.speedY * 2.2f
          p.x += 0.004f
          if (p.y > 1.05f) {
            p.y = -0.05f
            p.x = Random.nextFloat()
          }
        }
        "drizzle" -> {
          p.y += p.speedY * 1.0f
          p.x += sin(phase + p.phaseOffset) * 0.0015f
          if (p.y > 1.05f) {
            p.y = -0.05f
            p.x = Random.nextFloat()
          }
        }
        "snow" -> {
          p.y += p.speedY * 0.45f
          p.x += sin(phase * 0.8f + p.phaseOffset) * 0.0045f
          if (p.y > 1.05f) {
            p.y = -0.05f
            p.x = Random.nextFloat()
          }
        }
        "hail" -> {
          p.y += p.speedY * 2.4f
          p.x -= 0.0025f
          if (p.y > 1.05f) {
            p.y = -0.05f
            p.x = Random.nextFloat()
          }
        }
        "windy", "dust", "haze" -> {
          p.x += p.speedX * 2.4f
          p.y += sin(phase + p.phaseOffset) * 0.003f
          if (p.x > 1.08f) {
            p.x = -0.08f
            p.y = Random.nextFloat()
          }
        }
        "mist", "fog" -> {
          p.x += p.speedX * 0.35f
          p.y += sin(phase * 0.5f + p.phaseOffset) * 0.001f
          if (p.x > 1.08f) {
            p.x = -0.08f
            p.y = Random.nextFloat()
          }
        }
        else -> {
          p.y -= p.speedY * 0.14f
          if (p.y < -0.05f) {
            p.y = 1.05f
            p.x = Random.nextFloat()
          }
        }
      }
    }

    if (weatherCondition == "thunder") {
      if (lightningAlpha > 0.01f) {
        lightningAlpha *= 0.84f
      } else if (periodicBurstFactor(4.5f) > 0.72f && frameCounter % 18L == 0L && Random.nextFloat() < 0.35f) {
        lightningAlpha = 0.75f
        regenerateLightningBolt()
      }
    } else {
      lightningAlpha = 0f
    }
  }

  internal fun regenerateLightningBolt() {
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
    } else if (activeSwipeMode == 0 && activeTab == 2) {
      (254 * d).toInt()
    } else {
      (242 * d).toInt()
    }

    val w = (compactW + (expandedW - compactW) * expandProgress).toInt()
    val h = (compactH + (expandedH - compactH) * expandProgress).toInt()
    setMeasuredDimension(w, h)
  }

  @SuppressLint("ClickableViewAccessibility")
  internal fun dismissActivePeek() {
    val gone = activePeek
    activePeek = null
    if (gone != null && gone.warning) dismissedWarningSigs.add(gone.signature)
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
        radarDragging = false
        val density = resources.displayMetrics.density
        scrubbing = isExpanded && expandProgress > 0.85f && mediaPillEnabled && mediaState.active &&
          mediaState.durationMs > 0L && progressBarRect.width() > 0f &&
          tx >= progressBarRect.left - 8f * density && tx <= progressBarRect.right + 8f * density &&
          ty >= progressBarRect.top - 14f * density && ty <= progressBarRect.bottom + 14f * density
        if (scrubbing) {
          scrubRatio = scrubRatioAt(tx)
          invalidate()
          return true
        }
        if (isExpanded && expandProgress > 0.85f && activeSwipeMode == 0 && activeTab == 2 &&
          !radarModeBtnRect.contains(tx, ty) && radarBoxRect.contains(tx, ty)
        ) {
          radarDragging = true
        }
        return true
      }
      MotionEvent.ACTION_MOVE -> {
        if (scrubbing) {
          scrubRatio = scrubRatioAt(tx)
          invalidate()
          return true
        }
        if (radarDragging) {
          val maxPan = 22f * resources.displayMetrics.density
          radarPanX = (radarPanX + (tx - touchStartX) * 0.45f).coerceIn(-maxPan, maxPan)
          radarPanY = (radarPanY + (ty - touchStartY) * 0.45f).coerceIn(-maxPan, maxPan)
          touchStartX = tx
          touchStartY = ty
          touchMoved = true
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
        radarDragging = false
        invalidate()
        return true
      }
      MotionEvent.ACTION_UP -> {
        if (scrubbing) {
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
        if (radarDragging) {
          radarDragging = false
          if (!touchMoved && radarBoxRect.contains(tx, ty)) {
            radarZoom = if (radarZoom < 1.35f) 1.5f else 1.0f
            radarPanX = 0f
            radarPanY = 0f
            invalidate()
            return true
          }
        }
        if (extrasOpen) {
          extrasOpen = false
          if (extrasGoogleRect.width() > 0f && extrasGoogleRect.contains(tx, ty)) {
            openGoogleWeatherSearch()
          }
          invalidate()
          return true
        }
        if (activeSwipeMode == 0 && activeTab == 0 && isExpanded && expandProgress > 0.85f && extrasDotsRect.contains(tx, ty)) {
          extrasOpen = true
          invalidate()
          return true
        }
        val dx = tx - touchStartX
        val swipedPeek = activePeek
        if (swipedPeek != null && System.currentTimeMillis() < swipedPeek.expiresAtMs &&
          abs(dx) > 40f && abs(dx) > abs(ty - touchStartY)
        ) {
          dismissActivePeek()
          return true
        }
        if (abs(dx) > 40f && abs(dx) > abs(ty - touchStartY)) {
          val dir = if (dx < 0f) 1 else -1
          cycleSwipeMode(dir)
          return true
        }
        if (touchMoved) return true

        if (isExpanded && expandProgress > 0.85f) {
          if (activeSwipeMode == 2 && cricket.handleExpandedTap(tx, ty)) {
            return true
          }
          if ((activeSwipeMode == 1 || (activeSwipeMode == 0 && activeTab == 4)) && sports.handleExpandedTap(tx, ty)) {
            return true
          }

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

          if (settingsBtnRect.contains(tx, ty)) {
            launchAppByPackage(context.packageName)
            setExpandedState(false)
            return true
          }

          if (refreshBtnRect.contains(tx, ty)) {
            statusNote = "Syncing current location..."
            invalidate()
            rebuildQuickPlacesList()
            selectQuickPlace(0)
            return true
          }

          if (activeSwipeMode == 0 && activeTab == 2 && radarModeBtnRect.contains(tx, ty)) {
            useMapTilesMode = !useMapTilesMode
            invalidate()
            return true
          }

          if (activeSwipeMode == 0) {
            for (i in tabRects.indices) {
              if (tabRects[i].contains(tx, ty)) {
                activeTab = i
                extrasOpen = false
                requestLayout()
                invalidate()
                return true
              }
            }

            if (activeTab == 3) {
              if (addPlaceBtnRect.contains(tx, ty)) {
                addQuickPlaceFromPool()
                return true
              }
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

  internal fun selectQuickPlace(index: Int) {
    val item = quickPlaces.getOrNull(index) ?: return
    activeQuickIndex = index
    radarPanX = 0f
    radarPanY = 0f
    radarZoom = 1.0f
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

  internal fun removeQuickPlace(index: Int) {
    if (index <= 0 || index >= quickPlaces.size) return
    val removed = quickPlaces[index]
    val activeLabel = quickPlaces.getOrNull(activeQuickIndex)?.label
    val wasActive = index == activeQuickIndex
    val prefs = context.getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
    if (prefs.getString("custom_city_name", "") == removed.label) {
      prefs.edit().remove("custom_city_name").remove("custom_city_lat").remove("custom_city_lon").apply()
    } else {
      val hidden = hiddenPlaceLabels(prefs)
      hidden.add(removed.label)
      prefs.edit().putString("hidden_places", hidden.joinToString("|")).apply()
    }
    rebuildQuickPlacesList()
    if (wasActive) {
      selectQuickPlace(0)
    } else {
      activeQuickIndex = quickPlaces.indexOfFirst { it.label == activeLabel }.coerceAtLeast(0)
      invalidate()
    }
  }

  internal fun launchAppByPackage(pkg: String) {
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

  // Realistic, balanced atmospheric sky gradients per weather condition.
  internal fun drawAtmosphericBackdrop(canvas: Canvas, w: Float, h: Float) {
    val colors = when {
      isGoldenHourVisual() -> intArrayOf(
        Color.rgb(42, 24, 52),
        Color.rgb(138, 56, 62),
        Color.rgb(228, 126, 58)
      )
      isClearNightSky() -> intArrayOf(
        Color.rgb(7, 13, 28),
        Color.rgb(14, 26, 48),
        Color.rgb(22, 40, 68)
      )
      weatherCondition == "sunny" -> intArrayOf(
        Color.rgb(18, 86, 168),
        Color.rgb(42, 134, 214),
        Color.rgb(112, 188, 236)
      )
      weatherCondition == "partly_cloudy" -> intArrayOf(
        Color.rgb(24, 74, 136),
        Color.rgb(58, 108, 162),
        Color.rgb(122, 158, 192)
      )
      weatherCondition == "rain" || weatherCondition == "drizzle" -> intArrayOf(
        Color.rgb(20, 32, 48),
        Color.rgb(36, 54, 74),
        Color.rgb(56, 76, 98)
      )
      weatherCondition == "thunder" -> intArrayOf(
        Color.rgb(14, 17, 28),
        Color.rgb(28, 32, 48),
        Color.rgb(46, 44, 64)
      )
      weatherCondition == "snow" || weatherCondition == "hail" -> intArrayOf(
        Color.rgb(52, 74, 98),
        Color.rgb(88, 114, 140),
        Color.rgb(146, 172, 196)
      )
      weatherCondition == "mist" || weatherCondition == "fog" || weatherCondition == "haze" -> intArrayOf(
        Color.rgb(58, 68, 78),
        Color.rgb(86, 98, 108),
        Color.rgb(118, 128, 136)
      )
      weatherCondition == "dust" -> intArrayOf(
        Color.rgb(92, 68, 42),
        Color.rgb(136, 102, 62),
        Color.rgb(174, 138, 92)
      )
      weatherCondition == "windy" -> intArrayOf(
        Color.rgb(28, 66, 106),
        Color.rgb(54, 98, 138),
        Color.rgb(98, 138, 170)
      )
      else -> intArrayOf(
        Color.rgb(34, 48, 66),
        Color.rgb(58, 76, 98),
        Color.rgb(88, 108, 130)
      )
    }

    bgPaint.shader = LinearGradient(
      0f,
      0f,
      w * 0.25f,
      h,
      colors,
      floatArrayOf(0f, 0.56f, 1f),
      Shader.TileMode.CLAMP
    )
    canvas.drawRect(0f, 0f, w, h, bgPaint)
    bgPaint.shader = null
  }

  internal fun drawWeatherLayers(canvas: Canvas, w: Float, h: Float, d: Float) {
    val isNight = isNightModeActive()
    val golden = isGoldenHourVisual()

    if (isClearNightSky()) {
      drawTwinklingStars(canvas, w, h, dense = weatherCondition == "stargazing")
      if (weatherCondition == "stargazing") {
        drawMilkyWayBand(canvas, w, h, 0.72f)
      }
    }

    if (golden) {
      drawGoldenHourSun(canvas, w * 0.24f, h * 0.65f, min(w, h) * 0.26f)
    } else if (isNight) {
      drawSoftMoon(canvas, w * 0.20f, h * 0.52f, min(w, h) * 0.22f)
    } else if (weatherCondition == "sunny" || weatherCondition == "partly_cloudy") {
      drawSingleLeftSun(canvas, w * 0.20f, h * 0.52f, min(w, h) * 0.22f)
    }

    when (weatherCondition) {
      "partly_cloudy" -> drawMovingClouds(canvas, w, h, Color.argb(185, 235, 242, 250))
      "clouds", "grey_sky" -> drawMovingClouds(canvas, w, h, Color.argb(205, 196, 208, 222))
      "drizzle" -> {
        drawMovingClouds(canvas, w, h, Color.argb(190, 145, 165, 186))
        drawRainStreaks(canvas, w, h, d, heavy = false)
      }
      "rain" -> {
        drawMovingClouds(canvas, w, h, Color.argb(210, 112, 134, 158))
        drawRainStreaks(canvas, w, h, d, heavy = true)
      }
      "thunder" -> {
        drawMovingClouds(canvas, w, h, Color.argb(220, 76, 84, 108))
        drawRainStreaks(canvas, w, h, d, heavy = true)
        if (lightningAlpha > 0.02f) {
          particlePaint.style = Paint.Style.STROKE
          particlePaint.strokeWidth = 2.0f * d
          particlePaint.strokeCap = Paint.Cap.ROUND
          particlePaint.color = Color.argb((lightningAlpha * 220f).toInt().coerceIn(0, 255), 255, 245, 180)
          canvas.drawPath(lightningBolt, particlePaint)
          particlePaint.style = Paint.Style.FILL
        }
      }
      "snow" -> {
        drawMovingClouds(canvas, w, h, Color.argb(175, 225, 236, 246))
        drawSnowflakes(canvas, w, h, d)
      }
      "hail" -> {
        drawMovingClouds(canvas, w, h, Color.argb(195, 150, 172, 194))
        drawHailstones(canvas, w, h)
      }
      "windy" -> {
        drawMovingClouds(canvas, w, h, Color.argb(150, 210, 226, 240))
        drawWindRibbons(canvas, w, h, d)
      }
      "dust", "haze" -> {
        drawDustSwirls(canvas, w, h)
        particlePaint.color = Color.argb(46, 216, 178, 128)
        canvas.drawRect(0f, 0f, w, h, particlePaint)
      }
      "mist", "fog" -> {
        drawMovingClouds(canvas, w, h, Color.argb(120, 204, 214, 224))
        particlePaint.color = Color.argb(62, 215, 224, 232)
        canvas.drawRect(0f, 0f, w, h, particlePaint)
      }
    }
  }

  // Soft, non-glaring moon whose glow only pulses gently every ~12.5 seconds.
  internal fun drawSoftMoon(canvas: Canvas, cx: Float, cy: Float, moonR: Float) {
    val burst = periodicBurstFactor(1.2f)
    val glowRadius = moonR * (1.75f + 0.35f * burst)
    val glowAlpha = ((42f + 46f * burst) * (1f - expandProgress * 0.35f)).toInt().coerceIn(10, 110)

    particlePaint.shader = RadialGradient(
      cx,
      cy,
      glowRadius,
      intArrayOf(
        Color.argb(glowAlpha, 210, 226, 255),
        Color.argb((glowAlpha * 0.45f).toInt(), 150, 180, 225),
        Color.TRANSPARENT
      ),
      floatArrayOf(0f, 0.55f, 1f),
      Shader.TileMode.CLAMP
    )
    canvas.drawCircle(cx, cy, glowRadius, particlePaint)
    particlePaint.shader = null

    val saveIdx = canvas.save()
    canvas.rotate(periodicSlowAngle(1.2f) * 8f, cx, cy)
    particlePaint.color = Color.argb((235f * (1f - expandProgress * 0.25f)).toInt().coerceIn(110, 245), 238, 242, 250)
    canvas.drawCircle(cx, cy, moonR * 0.78f, particlePaint)
    canvas.restoreToCount(saveIdx)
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
      canvas.saveLayerAlpha(0f, 0f, w, h, compactBackdropAlpha)
      drawAtmosphericBackdrop(canvas, w, h)
      drawWeatherLayers(canvas, w, h, d)
      canvas.restore()
    } else if (progress < 0.999f) {
      canvas.saveLayerAlpha(0f, 0f, w, h, ((1f - progress) * 255f).toInt())
      drawAtmosphericBackdrop(canvas, w, h)
      drawWeatherLayers(canvas, w, h, d)
      canvas.restore()
    }
    if (progress > 0.001f) {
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

  internal fun drawExpandedTranslucentBlurOverlay(canvas: Canvas, w: Float, h: Float) {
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

  internal fun drawSplitIsland(canvas: Canvas, w: Float, h: Float, d: Float, pad: Float) {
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
    drawWeatherLayers(canvas, w, h, d)
    val leftIconR = (7.5f * d).coerceAtMost(h * 0.24f)
    if (!showsCelestialBackdrop()) {
      drawMiniWeatherGlyph(canvas, leftSplitRect.left + 14f * d, leftSplitRect.centerY(), leftIconR)
    }
    primaryTextPaint.textSize = (13f * d).coerceIn(11f, h * 0.37f)
    primaryTextPaint.textAlign = Paint.Align.RIGHT
    primaryTextPaint.color = Color.WHITE
    val tStr = formatTemp(snapshot.tempC)
    val fm = primaryTextPaint.fontMetrics
    drawReadableText(
      canvas,
      tStr,
      leftSplitRect.right - 11f * d,
      leftSplitRect.centerY() - (fm.ascent + fm.descent) / 2f,
      primaryTextPaint
    )
    canvas.restore()

    rightSplitPath.reset()
    rightSplitPath.addRoundRect(rightSplitRect, r, r, Path.Direction.CW)
    canvas.save()
    canvas.clipPath(rightSplitPath)
    drawAtmosphericBackdrop(canvas, w, h)
    primaryTextPaint.textSize = (11f * d).coerceIn(9.5f, h * 0.31f)
    primaryTextPaint.textAlign = Paint.Align.CENTER
    val topAlert = snapshot.alerts.firstOrNull()
    val rightLabel = when {
      callState == TelephonyManager.CALL_STATE_OFFHOOK -> "CALL"
      mediaPillEnabled && mediaState.active && mediaState.isPlaying -> "♫"
      topAlert != null -> topAlert.code
      else -> formatConditionShort(weatherCondition)
    }
    drawReadableText(
      canvas,
      rightLabel,
      rightSplitRect.centerX(),
      rightSplitRect.centerY() - (fm.ascent + fm.descent) / 2f,
      primaryTextPaint
    )
    canvas.restore()

    borderPaint.color = Color.argb(65, 255, 255, 255)
    canvas.drawRoundRect(leftSplitRect, r, r, borderPaint)
    canvas.drawRoundRect(rightSplitRect, r, r, borderPaint)
  }

  internal fun formatConditionShort(cond: String): String {
    return when (cond) {
      "sunny" -> "CLEAR"
      "partly_cloudy" -> "CLOUDY"
      "golden_hour" -> "GOLDEN"
      "stargazing" -> "STARS"
      "night_clear" -> "NIGHT"
      "clouds", "grey_sky" -> "CLOUDS"
      "rain" -> "RAIN"
      "drizzle" -> "DRIZZLE"
      "thunder" -> "STORM"
      "snow" -> "SNOW"
      "hail" -> "HAIL"
      "mist" -> "MIST"
      "fog" -> "FOG"
      "windy" -> "WINDY"
      "dust", "haze" -> "HAZE"
      else -> "CLEAR"
    }
  }

  internal fun drawMilkyWayBand(canvas: Canvas, w: Float, h: Float, alphaScale: Float) {
    val mwSave = canvas.save()
    canvas.translate(w * 0.56f, h * 0.52f)
    canvas.rotate(-26f)

    particlePaint.shader = RadialGradient(
      0f,
      0f,
      max(w, h) * 0.52f,
      intArrayOf(
        Color.argb((88 * alphaScale).toInt().coerceIn(0, 255), 140, 195, 215),
        Color.argb((45 * alphaScale).toInt().coerceIn(0, 255), 75, 130, 155),
        Color.TRANSPARENT
      ),
      floatArrayOf(0f, 0.55f, 1f),
      Shader.TileMode.CLAMP
    )
    canvas.drawOval(RectF(-w * 0.65f, -h * 0.42f, w * 0.65f, h * 0.42f), particlePaint)
    particlePaint.shader = null

    particlePaint.shader = RadialGradient(
      w * 0.16f,
      h * 0.10f,
      max(w, h) * 0.34f,
      intArrayOf(
        Color.argb((95 * alphaScale).toInt().coerceIn(0, 255), 240, 212, 158),
        Color.argb((44 * alphaScale).toInt().coerceIn(0, 255), 185, 155, 112),
        Color.TRANSPARENT
      ),
      floatArrayOf(0f, 0.55f, 1f),
      Shader.TileMode.CLAMP
    )
    canvas.drawCircle(w * 0.16f, h * 0.10f, max(w, h) * 0.34f, particlePaint)
    particlePaint.shader = null

    particlePaint.shader = LinearGradient(
      0f,
      -h * 0.11f,
      0f,
      h * 0.11f,
      intArrayOf(
        Color.TRANSPARENT,
        Color.argb((58 * alphaScale).toInt().coerceIn(0, 255), 10, 16, 22),
        Color.TRANSPARENT
      ),
      null,
      Shader.TileMode.CLAMP
    )
    canvas.drawRect(-w * 0.7f, -h * 0.11f, w * 0.7f, h * 0.11f, particlePaint)
    particlePaint.shader = null

    for (i in 0 until 46) {
      val sx = (((i * 61 + 17) % 100) / 100f - 0.5f) * w * 1.15f
      val spread = sin((i * 0.7f).toDouble()).toFloat() * h * 0.16f
      val sy = spread + (((i * 29 + 7) % 21) - 10) / 10f * (h * 0.09f)
      val warm = i % 3 == 0
      val r = if (i % 7 == 0) 1.5f else 0.9f
      val a = (135 * alphaScale).toInt().coerceIn(0, 255)
      if (warm) {
        particlePaint.color = Color.argb(a, 255, 232, 185)
      } else {
        particlePaint.color = Color.argb(a, 215, 236, 250)
      }
      canvas.drawCircle(sx, sy, r, particlePaint)
    }

    canvas.restoreToCount(mwSave)
  }

  // Golden hour sun with soft, periodic glow every ~12.5 seconds.
  internal fun drawGoldenHourSun(canvas: Canvas, cx: Float, cy: Float, baseR: Float) {
    val burst = periodicBurstFactor(0.4f)
    val pulse = 1.0f + 0.08f * burst
    val blurSpread = 1.0f + expandProgress * 0.55f
    val coreAlpha = (230f * (1f - expandProgress * 0.30f)).toInt().coerceIn(95, 240)
    val glowAlpha = ((55f + 85f * burst) * (1f - expandProgress * 0.35f)).toInt().coerceIn(15, 155)

    particlePaint.shader = RadialGradient(
      cx,
      cy,
      baseR * 2.5f * pulse * blurSpread,
      intArrayOf(
        Color.argb(glowAlpha, 255, 196, 86),
        Color.argb((glowAlpha * 0.55f).toInt(), 245, 122, 48),
        Color.TRANSPARENT
      ),
      floatArrayOf(0f, 0.52f, 1f),
      Shader.TileMode.CLAMP
    )
    canvas.drawCircle(cx, cy, baseR * 2.5f * pulse * blurSpread, particlePaint)
    particlePaint.shader = null

    if (burst > 0.02f) {
      val rayCount = 10
      val rotAngle = periodicSlowAngle(0.4f)
      particlePaint.style = Paint.Style.STROKE
      particlePaint.strokeCap = Paint.Cap.ROUND
      for (i in 0 until rayCount) {
        val ang = (i * (2.0 * PI / rayCount) + rotAngle).toFloat()
        val rStart = baseR * 0.95f
        val rEnd = baseR * (1.22f + 0.25f * burst)
        particlePaint.strokeWidth = baseR * 0.11f
        particlePaint.color = Color.argb((burst * 62f * (1f - expandProgress * 0.4f)).toInt().coerceIn(0, 90), 255, 214, 118)
        canvas.drawLine(
          cx + cos(ang) * rStart,
          cy + sin(ang) * rStart,
          cx + cos(ang) * rEnd,
          cy + sin(ang) * rEnd,
          particlePaint
        )
      }
      particlePaint.style = Paint.Style.FILL
    }

    particlePaint.shader = RadialGradient(
      cx - baseR * 0.15f,
      cy - baseR * 0.15f,
      baseR * 0.96f,
      intArrayOf(
        Color.argb(coreAlpha, 255, 236, 185),
        Color.argb(coreAlpha, 250, 188, 76),
        Color.argb((coreAlpha * 0.92f).toInt(), 238, 124, 42)
      ),
      floatArrayOf(0f, 0.58f, 1f),
      Shader.TileMode.CLAMP
    )
    canvas.drawCircle(cx, cy, baseR * 0.90f, particlePaint)
    particlePaint.shader = null
  }

  // Daytime sun with soft glow and rays that pulse every ~12.5 seconds.
  internal fun drawSingleLeftSun(canvas: Canvas, cx: Float, cy: Float, sunR: Float) {
    val burst = periodicBurstFactor(0f)
    val pulse = 1.0f + 0.07f * burst
    val blurSpread = 1.0f + expandProgress * 0.55f
    val coreAlpha = (235f * (1f - expandProgress * 0.30f)).toInt().coerceIn(95, 245)
    val glowAlpha = ((48f + 78f * burst) * (1f - expandProgress * 0.35f)).toInt().coerceIn(12, 145)

    particlePaint.shader = RadialGradient(
      cx,
      cy,
      sunR * 2.2f * pulse * blurSpread,
      intArrayOf(
        Color.argb(glowAlpha, 255, 216, 104),
        Color.argb((glowAlpha * 0.48f).toInt(), 250, 174, 34),
        Color.TRANSPARENT
      ),
      floatArrayOf(0f, 0.55f, 1f),
      Shader.TileMode.CLAMP
    )
    canvas.drawCircle(cx, cy, sunR * 2.2f * pulse * blurSpread, particlePaint)
    particlePaint.shader = null

    if (burst > 0.02f) {
      val rayCount = 12
      val rotAngle = periodicSlowAngle(0f)
      particlePaint.style = Paint.Style.STROKE
      particlePaint.strokeCap = Paint.Cap.ROUND
      for (i in 0 until rayCount) {
        val ang = (i * (2.0 * PI / rayCount) + rotAngle).toFloat()
        val rStart = sunR * 1.04f
        val rEnd = sunR * (1.20f + 0.24f * burst)
        particlePaint.strokeWidth = sunR * 0.10f
        particlePaint.color = Color.argb((burst * 68f * (1f - expandProgress * 0.4f)).toInt().coerceIn(0, 95), 255, 224, 128)
        canvas.drawLine(
          cx + cos(ang) * rStart,
          cy + sin(ang) * rStart,
          cx + cos(ang) * rEnd,
          cy + sin(ang) * rEnd,
          particlePaint
        )
      }
      particlePaint.style = Paint.Style.FILL
    }

    particlePaint.shader = RadialGradient(
      cx - sunR * 0.18f,
      cy - sunR * 0.18f,
      sunR * 1.05f,
      intArrayOf(
        Color.argb(coreAlpha, 255, 246, 210),
        Color.argb(coreAlpha, 255, 206, 52),
        Color.argb((coreAlpha * 0.90f).toInt(), 245, 152, 14)
      ),
      floatArrayOf(0f, 0.62f, 1f),
      Shader.TileMode.CLAMP
    )
    canvas.drawCircle(cx, cy, sunR * 0.94f, particlePaint)
    particlePaint.shader = null
  }

  internal fun drawTwinklingStars(canvas: Canvas, w: Float, h: Float, dense: Boolean = false) {
    val blurFade = 1f - expandProgress * 0.35f
    val burst = periodicBurstFactor(2.4f)
    val count = if (dense) 34 else 20
    for (i in 0 until count) {
      val sx = ((i * 73 + 19) % 100) / 100f * w
      val sy = ((i * 41 + 11) % 100) / 100f * h
      val twinkle = (0.45f + 0.35f * burst + 0.20f * abs(sin(phase * 0.8f + i))).coerceIn(0.25f, 1.0f)
      val bright = i % 3 == 0
      val starRadius = (if (bright) 2.0f else 1.2f) * (1f + expandProgress * 0.70f)
      val tint = starTints[i % starTints.size]
      val starAlpha = (twinkle * 225f * blurFade).toInt().coerceIn(0, 255)
      if (bright) {
        particlePaint.color = Color.argb((starAlpha * 0.22f).toInt(), Color.red(tint), Color.green(tint), Color.blue(tint))
        canvas.drawCircle(sx, sy, starRadius * 2.8f, particlePaint)
      }
      particlePaint.color = Color.argb(starAlpha, Color.red(tint), Color.green(tint), Color.blue(tint))
      canvas.drawCircle(sx, sy, starRadius, particlePaint)
    }
  }

  internal fun cloudSprite(color: Int): Bitmap {
    cloudSpriteCache[color]?.let { return it }
    val size = 128
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val spriteCanvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val baseAlpha = Color.alpha(color)
    val r = Color.red(color)
    val g = Color.green(color)
    val b = Color.blue(color)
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

  internal fun drawMovingClouds(canvas: Canvas, w: Float, h: Float, color: Int) {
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

  internal fun drawRainStreaks(canvas: Canvas, w: Float, h: Float, d: Float, heavy: Boolean) {
    particlePaint.strokeCap = Paint.Cap.ROUND
    val count = if (heavy) particles.size else 20
    val baseLen = if (heavy) 11f * d else 6.5f * d
    val baseAlpha = if (heavy) 165f else 120f
    for (i in 0 until count) {
      val p = particles[i]
      val sx = p.x * w
      val sy = p.y * h
      val depth = (p.size / 4.3f).coerceIn(0.35f, 1f)
      val len = baseLen + depth * baseLen * 0.75f
      val endX = sx + len * 0.20f
      val endY = sy + len

      particlePaint.style = Paint.Style.STROKE
      particlePaint.strokeWidth = ((if (heavy) 1.2f else 0.9f) + depth * 0.75f) * d
      particlePaint.color = Color.argb((baseAlpha * depth + 45f).toInt().coerceIn(0, 255), 165, 218, 255)
      canvas.drawLine(sx, sy, endX, endY, particlePaint)

      if (p.y > 0.88f && depth > 0.6f) {
        val splashProgress = ((p.y - 0.88f) / 0.17f).coerceIn(0f, 1f)
        val splashR = (1.5f + splashProgress * 4.5f) * d
        particlePaint.strokeWidth = 0.9f * d
        particlePaint.color = Color.argb(((1f - splashProgress) * 110f).toInt().coerceIn(0, 255), 190, 232, 255)
        canvas.drawOval(
          RectF(endX - splashR, h - 4f * d - splashR * 0.35f, endX + splashR, h - 4f * d + splashR * 0.35f),
          particlePaint
        )
      }
    }
    particlePaint.style = Paint.Style.FILL
  }

  internal fun drawSnowflakes(canvas: Canvas, w: Float, h: Float, d: Float) {
    for (p in particles) {
      val x = p.x * w
      val y = p.y * h
      val r = p.size * 0.95f * d
      particlePaint.shader = RadialGradient(
        x,
        y,
        r * 2.4f,
        intArrayOf(
          Color.argb(p.alpha, 255, 255, 255),
          Color.argb((p.alpha * 0.38f).toInt(), 215, 238, 255),
          Color.TRANSPARENT
        ),
        floatArrayOf(0f, 0.45f, 1f),
        Shader.TileMode.CLAMP
      )
      canvas.drawCircle(x, y, r * 2.4f, particlePaint)
    }
    particlePaint.shader = null
  }

  internal fun drawHailstones(canvas: Canvas, w: Float, h: Float) {
    for (p in particles) {
      particlePaint.color = Color.argb(235, 210, 240, 255)
      canvas.drawCircle(p.x * w, p.y * h, p.size * 1.35f, particlePaint)
    }
  }

  internal fun drawWindRibbons(canvas: Canvas, w: Float, h: Float, d: Float) {
    particlePaint.style = Paint.Style.STROKE
    particlePaint.strokeWidth = 1.8f * d
    particlePaint.color = Color.argb(145, 215, 238, 255)
    for (i in 0 until 4) {
      val yBase = h * (0.25f + i * 0.18f)
      val path = Path()
      path.moveTo(0f, yBase)
      var x = 0f
      while (x <= w) {
        val y = yBase + sin((x / w) * 8f + phase * 1.6f + i) * (3.2f * d)
        path.lineTo(x, y)
        x += 12f
      }
      canvas.drawPath(path, particlePaint)
    }
    particlePaint.style = Paint.Style.FILL
  }

  internal fun drawDustSwirls(canvas: Canvas, w: Float, h: Float) {
    for (p in particles) {
      particlePaint.color = Color.argb(150, 235, 190, 120)
      canvas.drawCircle(p.x * w, p.y * h, p.size * 1.3f, particlePaint)
    }
  }

  internal fun drawReadableText(canvas: Canvas, text: String, x: Float, y: Float, paint: Paint) {
    val origColor = paint.color
    val origShadow = paint.shadowLayerRadius
    paint.setShadowLayer(4f, 0f, 1.5f, Color.argb(175, 0, 0, 0))
    canvas.drawText(text, x, y, paint)
    if (origShadow == 0f) {
      paint.clearShadowLayer()
    }
    paint.color = origColor
  }

  internal fun drawMultiLineEllipsizedText(
    canvas: Canvas,
    text: String,
    left: Float,
    firstBaselineY: Float,
    maxWidth: Float,
    lineHeight: Float,
    maxLines: Int,
    paint: Paint
  ): Float {
    if (maxWidth <= 8f || maxLines <= 0) return firstBaselineY
    val words = text.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
    if (words.isEmpty()) return firstBaselineY

    val lines = ArrayList<String>(maxLines)
    var current = StringBuilder()
    var wordIdx = 0

    while (wordIdx < words.size && lines.size < maxLines) {
      val wWord = words[wordIdx]
      val candidate = if (current.isEmpty()) wWord else "${current} $wWord"
      if (paint.measureText(candidate) <= maxWidth) {
        current.clear()
        current.append(candidate)
        wordIdx++
      } else if (current.isEmpty()) {
        lines.add(ellipsizeText(wWord, paint, maxWidth))
        wordIdx++
      } else {
        if (lines.size == maxLines - 1) {
          val remaining = (listOf(current.toString()) + words.subList(wordIdx, words.size)).joinToString(" ")
          lines.add(ellipsizeText(remaining, paint, maxWidth))
          wordIdx = words.size
        } else {
          lines.add(current.toString())
          current.clear()
        }
      }
    }
    if (current.isNotEmpty() && lines.size < maxLines) {
      lines.add(ellipsizeText(current.toString(), paint, maxWidth))
    }

    var y = firstBaselineY
    for (line in lines) {
      canvas.drawText(line, left, y, paint)
      y += lineHeight
    }
    return y
  }

  internal fun drawCompactIslandContent(canvas: Canvas, w: Float, h: Float, d: Float) {
    val padX = 12f * d
    val centerY = h / 2f

    if (sports.isBannerActive()) {
      sports.drawBanner(canvas, RectF(0f, 0f, w, h))
      return
    }

    if (activeSwipeMode == 1 && isSportsVisible()) {
      sports.drawScorecard(canvas, RectF(0f, 0f, w, h))
      return
    }

    if (activeSwipeMode == 2 && cricket.isEnabled()) {
      cricket.drawCompact(canvas, RectF(0f, 0f, w, h), d)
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
      drawReadableText(canvas, "● $timerStr", padX, centerY - (fm.ascent + fm.descent) / 2f, primaryTextPaint)
      primaryTextPaint.color = Color.WHITE

      primaryTextPaint.textAlign = Paint.Align.RIGHT
      drawReadableText(canvas, formatTemp(snapshot.tempC), w - padX, centerY - (fm.ascent + fm.descent) / 2f, primaryTextPaint)
      return
    }

    if (activeSwipeMode == 1 && mediaPillEnabled && mediaState.active) {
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
      primaryTextPaint.color = Color.WHITE
      val trackLabel = ellipsizeText(mediaState.title.ifBlank { "Playing Media" }, primaryTextPaint, availW)
      val fm = primaryTextPaint.fontMetrics
      drawReadableText(canvas, trackLabel, textLeft, centerY - (fm.ascent + fm.descent) / 2f, primaryTextPaint)
      return
    }

    val unextendedBurst = periodicBurstFactor(0f)
    val iconR = ((8.5f + 0.8f * unextendedBurst) * d).coerceAtMost(h * 0.25f)
    if (!showsCelestialBackdrop()) {
      drawMiniWeatherGlyph(canvas, padX + iconR, centerY, iconR)
    }

    val tempStr = formatTemp(snapshot.tempC)
    primaryTextPaint.textSize = (14.5f * d).coerceIn(12f, h * 0.41f)
    primaryTextPaint.textAlign = Paint.Align.RIGHT
    primaryTextPaint.color = Color.WHITE
    val fm = primaryTextPaint.fontMetrics
    val tempY = centerY - (fm.ascent + fm.descent) / 2f
    drawReadableText(canvas, tempStr, w - padX, tempY, primaryTextPaint)

    val topAlert = snapshot.alerts.firstOrNull()
    if (topAlert != null) {
      val tempWidth = primaryTextPaint.measureText(tempStr)
      val badgeRight = w - padX - tempWidth - 7f * d
      val badgeLeft = padX + iconR * 2f + 6f * d
      if (badgeRight - badgeLeft >= 28f * d) {
        secondaryTextPaint.textSize = (10f * d).coerceIn(9f, h * 0.28f)
        secondaryTextPaint.color = topAlert.severityColor
        secondaryTextPaint.textAlign = Paint.Align.RIGHT
        val sfm = secondaryTextPaint.fontMetrics
        drawReadableText(canvas, topAlert.code, badgeRight, centerY - (sfm.ascent + sfm.descent) / 2f, secondaryTextPaint)
      }
    }
  }

  internal fun drawExpandedDashboard(canvas: Canvas, w: Float, h: Float, d: Float) {
    val pad = 12f * d
    val peek = activePeek
    if (peek != null && System.currentTimeMillis() < peek.expiresAtMs) {
      drawSingleExpandPeekCard(canvas, w, h, d, pad, peek)
      return
    }

    if (activeSwipeMode == 2) {
      cricket.drawExpanded(canvas, pad, pad, w - pad, h - pad, d)
      return
    }

    if (activeSwipeMode == 1 || (activeSwipeMode == 0 && activeTab == 4)) {
      sports.drawExpanded(canvas, RectF(pad, pad, w - pad, h - pad))
      return
    }

    // Header: Place & condition/status
    val headerTop = pad
    val headerBottom = headerTop + 20f * d
    primaryTextPaint.textSize = 13f * d
    primaryTextPaint.textAlign = Paint.Align.LEFT
    primaryTextPaint.color = Color.WHITE
    val placeTitle = snapshot.areaAndCity.ifBlank { "Weather" }
    drawReadableText(canvas, ellipsizeText(placeTitle, primaryTextPaint, w * 0.50f), pad, headerBottom - 4f * d, primaryTextPaint)

    refreshBtnRect.set(w - pad - 48f * d, headerTop, w - pad - 24f * d, headerBottom)
    settingsBtnRect.set(w - pad - 22f * d, headerTop, w - pad, headerBottom)
    badgePaint.color = Color.argb(55, 255, 255, 255)
    canvas.drawRoundRect(refreshBtnRect, 7f * d, 7f * d, badgePaint)
    canvas.drawRoundRect(settingsBtnRect, 7f * d, 7f * d, badgePaint)

    primaryTextPaint.textSize = 10f * d
    primaryTextPaint.textAlign = Paint.Align.CENTER
    primaryTextPaint.color = Color.WHITE
    canvas.drawText("↻", refreshBtnRect.centerX(), refreshBtnRect.centerY() + 3.2f * d, primaryTextPaint)
    canvas.drawText("⚙", settingsBtnRect.centerX(), settingsBtnRect.centerY() + 3.2f * d, primaryTextPaint)

    secondaryTextPaint.textSize = 9.5f * d
    secondaryTextPaint.textAlign = Paint.Align.RIGHT
    secondaryTextPaint.color = Color.parseColor("#CBD5E1")
    val condLabel = statusNote.ifBlank { formatConditionTitle(weatherCondition) }
    drawReadableText(
      canvas,
      ellipsizeText(condLabel, secondaryTextPaint, w * 0.28f),
      w - pad - 53f * d,
      headerBottom - 4.5f * d,
      secondaryTextPaint
    )

    // Tabs row: Today | 14-Day | Radar | Places | Match
    val tabTop = headerBottom + 4f * d
    val tabBottom = tabTop + 21f * d
    val tabLabels = arrayOf("Today", "14-Day", "Radar", "Places", "Match")
    val tabGap = 4f * d
    val tabW = ((w - pad * 2f) - tabGap * (tabLabels.size - 1)) / tabLabels.size
    for (i in tabLabels.indices) {
      val tLeft = pad + i * (tabW + tabGap)
      tabRects[i].set(tLeft, tabTop, tLeft + tabW, tabBottom)
      badgePaint.color = if (activeTab == i) Color.argb(135, 10, 132, 255) else Color.argb(45, 255, 255, 255)
      canvas.drawRoundRect(tabRects[i], 9f * d, 9f * d, badgePaint)
      primaryTextPaint.textSize = 9.2f * d
      primaryTextPaint.textAlign = Paint.Align.CENTER
      primaryTextPaint.color = if (activeTab == i) Color.WHITE else Color.parseColor("#CBD5E1")
      canvas.drawText(tabLabels[i], tabRects[i].centerX(), tabRects[i].centerY() + 3.0f * d, primaryTextPaint)
    }

    val bodyTop = tabBottom + 7f * d
    val bodyBottom = h - pad
    when (activeTab) {
      1 -> drawFourteenDayTab(canvas, pad, bodyTop, w - pad, bodyBottom, d)
      2 -> drawRadarAndAlertsTab(canvas, pad, bodyTop, w - pad, bodyBottom, d)
      3 -> drawPlacesTab(canvas, pad, bodyTop, w - pad, bodyBottom, d)
      else -> drawTodayForecastTab(canvas, pad, bodyTop, w - pad, bodyBottom, d)
    }

    if (extrasOpen && activeTab == 0) {
      drawExtrasPanel(canvas, pad, bodyTop, w - pad, bodyBottom, d)
    }
  }

  // Complete Today Forecast: Current temp, High/Low, Rain/Snow/Nowcast summary + Hourly strip
  internal fun drawTodayForecastTab(
    canvas: Canvas,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    d: Float
  ) {
    val width = right - left
    val summaryCardH = 54f * d
    val summaryRect = RectF(left, top, right, top + summaryCardH)
    badgePaint.color = Color.argb(65, 10, 18, 34)
    canvas.drawRoundRect(summaryRect, 12f * d, 12f * d, badgePaint)

    primaryTextPaint.textSize = 22f * d
    primaryTextPaint.textAlign = Paint.Align.LEFT
    primaryTextPaint.color = Color.WHITE
    drawReadableText(canvas, formatTempWithUnit(snapshot.tempC), left + 10f * d, top + 24f * d, primaryTextPaint)

    secondaryTextPaint.textSize = 9.5f * d
    secondaryTextPaint.textAlign = Paint.Align.LEFT
    secondaryTextPaint.color = Color.parseColor("#E2E8F0")
    drawReadableText(
      canvas,
      "H ${formatTemp(snapshot.highC)}  L ${formatTemp(snapshot.lowC)}  •  Feels ${formatTemp(snapshot.feelsLikeC)}",
      left + 10f * d,
      top + 39f * d,
      secondaryTextPaint
    )

    val event = rainEventNow()
    val detailLine = when {
      event != null -> rainHintText(event)
      hasSnowSignal() -> snowGuidanceSummary()
      snapshot.nowcastSummary.isNotBlank() -> snapshot.nowcastSummary
      else -> "Hum ${snapshot.humidity}% • Wind ${snapshot.windKmh.toInt()} km/h"
    }
    secondaryTextPaint.textSize = 9.2f * d
    secondaryTextPaint.color = if (event != null || hasSnowSignal()) Color.parseColor("#64D2FF") else Color.parseColor("#94A3B8")
    drawReadableText(
      canvas,
      ellipsizeText(detailLine, secondaryTextPaint, width - 28f * d),
      left + 10f * d,
      top + 50f * d,
      secondaryTextPaint
    )

    drawExtrasDots(canvas, right - 12f * d, top + 13f * d, d)

    // Hourly Forecast Row
    val hourlyTop = summaryRect.bottom + 6f * d
    val hourlyBottom = bottom
    if (hourlyBottom <= hourlyTop + 20f * d) return

    val hours = snapshot.hourly
    if (hours.isEmpty()) {
      secondaryTextPaint.textSize = 10f * d
      secondaryTextPaint.textAlign = Paint.Align.CENTER
      secondaryTextPaint.color = Color.parseColor("#CBD5E1")
      canvas.drawText(
        "Now: ${formatConditionTitle(weatherCondition)} • ${formatTempWithUnit(snapshot.tempC)} • Precip ${snapshot.precipChance}%",
        (left + right) / 2f,
        (hourlyTop + hourlyBottom) / 2f,
        secondaryTextPaint
      )
      return
    }

    val cols = min(6, hours.size)
    val gap = 4f * d
    val colW = (width - gap * (cols - 1)) / cols
    for (i in 0 until cols) {
      val hItem = hours[i]
      val cLeft = left + i * (colW + gap)
      val cRect = RectF(cLeft, hourlyTop, cLeft + colW, hourlyBottom)
      badgePaint.color = if (i == 0) Color.argb(72, 10, 132, 255) else Color.argb(45, 15, 22, 38)
      canvas.drawRoundRect(cRect, 10f * d, 10f * d, badgePaint)

      secondaryTextPaint.textSize = 8.2f * d
      secondaryTextPaint.textAlign = Paint.Align.CENTER
      secondaryTextPaint.color = Color.parseColor("#CBD5E1")
      canvas.drawText(ellipsizeText(hItem.timeLabel, secondaryTextPaint, colW - 4f * d), cRect.centerX(), cRect.top + 11f * d, secondaryTextPaint)

      val hCond = if (hItem.condition.isNotBlank()) hItem.condition.lowercase(Locale.US) else weatherCondition
      drawMiniWeatherGlyph(canvas, cRect.centerX(), cRect.top + 22f * d, 4.5f * d, hCond)

      primaryTextPaint.textSize = 10f * d
      primaryTextPaint.textAlign = Paint.Align.CENTER
      primaryTextPaint.color = Color.WHITE
      canvas.drawText(formatTemp(hItem.tempC), cRect.centerX(), cRect.top + 36f * d, primaryTextPaint)

      secondaryTextPaint.textSize = 8.0f * d
      secondaryTextPaint.color = if (hItem.precipProb >= 30) Color.parseColor("#64D2FF") else Color.parseColor("#94A3B8")
      canvas.drawText("${hItem.precipProb}%", cRect.centerX(), cRect.bottom - 5f * d, secondaryTextPaint)
    }
  }

  // Radar & Alerts / Snow / Hazards tab
  internal fun drawRadarAndAlertsTab(
    canvas: Canvas,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    d: Float
  ) {
    val width = right - left
    radarBoxRect.set(left, top, right, bottom)
    badgePaint.color = Color.argb(72, 10, 18, 34)
    canvas.drawRoundRect(radarBoxRect, 12f * d, 12f * d, badgePaint)

    radarModeBtnRect.set(right - 74f * d, top + 6f * d, right - 6f * d, top + 22f * d)
    badgePaint.color = Color.argb(95, 10, 132, 255)
    canvas.drawRoundRect(radarModeBtnRect, 8f * d, 8f * d, badgePaint)
    primaryTextPaint.textSize = 8.5f * d
    primaryTextPaint.textAlign = Paint.Align.CENTER
    primaryTextPaint.color = Color.WHITE
    canvas.drawText(if (useMapTilesMode) "RADAR VIEW" else "ALERTS VIEW", radarModeBtnRect.centerX(), radarModeBtnRect.centerY() + 3f * d, primaryTextPaint)

    val hazards = detectRealHazards()
    val summary = when {
      snapshot.alerts.isNotEmpty() -> "${snapshot.alerts.size} Active Alert: ${snapshot.alerts.first().title}"
      hazards.isNotEmpty() -> "Watch: ${hazards.joinToString(", ") { it.label }} • Precip ${snapshot.precipChance}%"
      else -> "${snapshot.nowcastSummary} • Vis ${String.format(Locale.US, "%.1f", snapshot.visibilityKm)} km"
    }
    secondaryTextPaint.textSize = 9.5f * d
    secondaryTextPaint.textAlign = Paint.Align.LEFT
    secondaryTextPaint.color = if (snapshot.alerts.isNotEmpty()) Color.parseColor("#FF453A") else Color.parseColor("#64D2FF")
    canvas.drawText(
      ellipsizeText(summary, secondaryTextPaint, width - 86f * d),
      left + 10f * d,
      top + 17f * d,
      secondaryTextPaint
    )

    val infoY = top + 36f * d
    secondaryTextPaint.color = Color.parseColor("#E2E8F0")
    canvas.drawText(
      ellipsizeText("Wind ${snapshot.windKmh.toInt()} km/h (Gust ${snapshot.windGustKmh.toInt()}) • Pressure ${snapshot.pressureHpa.toInt()} hPa", secondaryTextPaint, width - 20f * d),
      left + 10f * d,
      infoY,
      secondaryTextPaint
    )
    canvas.drawText(
      ellipsizeText(snowGuidanceSummary(), secondaryTextPaint, width - 20f * d),
      left + 10f * d,
      infoY + 15f * d,
      secondaryTextPaint
    )
  }

  // Quick Places tab
  internal fun drawPlacesTab(
    canvas: Canvas,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    d: Float
  ) {
    placeDeleteRects.clear()
    placeSelectRects.clear()

    addPlaceBtnRect.set(right - 66f * d, top, right, top + 20f * d)
    badgePaint.color = Color.argb(110, 10, 132, 255)
    canvas.drawRoundRect(addPlaceBtnRect, 9f * d, 9f * d, badgePaint)
    primaryTextPaint.textSize = 9f * d
    primaryTextPaint.textAlign = Paint.Align.CENTER
    primaryTextPaint.color = Color.WHITE
    canvas.drawText("+ Add City", addPlaceBtnRect.centerX(), addPlaceBtnRect.centerY() + 3f * d, primaryTextPaint)

    secondaryTextPaint.textSize = 9.5f * d
    secondaryTextPaint.textAlign = Paint.Align.LEFT
    secondaryTextPaint.color = Color.parseColor("#CBD5E1")
    canvas.drawText("Saved Locations", left, top + 13f * d, secondaryTextPaint)

    val listTop = top + 24f * d
    val rowH = 22f * d
    val gap = 4f * d
    val maxRows = ((bottom - listTop) / (rowH + gap)).toInt().coerceAtLeast(1)
    for (i in 0 until min(maxRows, quickPlaces.size)) {
      val item = quickPlaces[i]
      val rTop = listTop + i * (rowH + gap)
      val rBot = rTop + rowH
      if (rBot > bottom) break

      val isSelected = i == activeQuickIndex
      val delW = if (i > 0) 20f * d else 0f
      val selRect = RectF(left, rTop, right - delW - (if (i > 0) 4f * d else 0f), rBot)
      placeSelectRects.add(i to selRect)

      badgePaint.color = if (isSelected) Color.argb(95, 10, 132, 255) else Color.argb(48, 255, 255, 255)
      canvas.drawRoundRect(selRect, 8f * d, 8f * d, badgePaint)

      primaryTextPaint.textSize = 9.5f * d
      primaryTextPaint.textAlign = Paint.Align.LEFT
      primaryTextPaint.color = Color.WHITE
      val prefix = if (item.isCurrentGps) "📍 " else ""
      canvas.drawText(
        ellipsizeText("$prefix${item.label}", primaryTextPaint, selRect.width() - 12f * d),
        selRect.left + 8f * d,
        selRect.centerY() + 3.2f * d,
        primaryTextPaint
      )

      if (i > 0) {
        val delRect = RectF(right - delW, rTop, right, rBot)
        placeDeleteRects.add(i to delRect)
        badgePaint.color = Color.argb(75, 255, 69, 58)
        canvas.drawRoundRect(delRect, 8f * d, 8f * d, badgePaint)
        primaryTextPaint.textSize = 9.5f * d
        primaryTextPaint.textAlign = Paint.Align.CENTER
        primaryTextPaint.color = Color.WHITE
        canvas.drawText("✕", delRect.centerX(), delRect.centerY() + 3.2f * d, primaryTextPaint)
      }
    }
  }

  internal fun drawMiniEqualizer(canvas: Canvas, startX: Float, centerY: Float, d: Float, isPlaying: Boolean) {
    val barW = 2.4f * d
    val gap = 2.2f * d
    particlePaint.color = if (isPlaying) Color.parseColor("#30D158") else Color.parseColor("#8E8E93")
    for (i in 0 until 3) {
      val amp = if (isPlaying) (0.35f + 0.65f * abs(sin(phase * 1.6f + i * 1.3f))) else 0.30f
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

  internal fun drawMiniWeatherGlyph(canvas: Canvas, cx: Float, cy: Float, r: Float, overrideCond: String? = null) {
    val cond = overrideCond ?: weatherCondition
    val burst = periodicBurstFactor(0f)
    when (cond) {
      "sunny", "golden_hour" -> {
        particlePaint.color = Color.parseColor("#FFD60A")
        canvas.drawCircle(cx, cy, r * (0.72f + 0.06f * burst), particlePaint)
      }
      "night_clear", "stargazing" -> {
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

  internal fun resolveDailyCondition(item: Any, index: Int): String {
    try {
      val method = item.javaClass.methods.firstOrNull {
        it.name == "getCondition" || it.name == "getWeatherCondition"
      }
      val raw = method?.invoke(item) as? String
      if (!raw.isNullOrBlank()) return raw.lowercase(Locale.US)
    } catch (ignored: Exception) {
    }
    return when {
      hasSnowSignal() -> "snow"
      snapshot.precipChance >= 55 -> "rain"
      snapshot.precipChance >= 25 && index % 2 == 0 -> "partly_cloudy"
      else -> weatherCondition
    }
  }

  internal data class RealHazard(
    val code: String,
    val label: String,
    val color: Int
  )

  internal fun classifyHazardCondition(raw: String): RealHazard? {
    val c = raw.lowercase(Locale.US).trim()
    return when {
      c.contains("snow") || c.contains("blizzard") ->
        RealHazard("SNOW", "Snow", Color.parseColor("#E2E8F0"))
      c.contains("hail") ->
        RealHazard("HAIL", "Hail", Color.parseColor("#93C5FD"))
      c.contains("thunder") || c.contains("storm") ->
        RealHazard("STORM", "Storm", Color.parseColor("#FBBF24"))
      c.contains("fog") ->
        RealHazard("FOG", "Fog", Color.parseColor("#CBD5E1"))
      c.contains("mist") ->
        RealHazard("MIST", "Mist", Color.parseColor("#BAE6FD"))
      c.contains("rain") || c.contains("drizzle") || c.contains("shower") ->
        RealHazard("RAIN", "Rain", Color.parseColor("#64D2FF"))
      else -> null
    }
  }

  internal fun detectRealHazards(): List<RealHazard> {
    val found = LinkedHashMap<String, RealHazard>()

    fun addIfHazard(raw: String?) {
      if (raw.isNullOrBlank()) return
      val h = classifyHazardCondition(raw)
      if (h != null) {
        found[h.code] = h
      }
    }

    addIfHazard(snapshot.condition)
    if (forcedWeather.isNotBlank()) addIfHazard(forcedWeather)

    for (al in snapshot.alerts) {
      addIfHazard(al.code)
      addIfHazard(al.title)
      addIfHazard(al.detail)
    }

    if (snapshot.minutely.any { it.precipMm >= 0.15 || it.precipProb >= 65 }) {
      val rainHazard = classifyHazardCondition(snapshot.condition)
        ?: RealHazard("RAIN", "Rain", Color.parseColor("#64D2FF"))
      found[rainHazard.code] = rainHazard
    }

    return found.values.toList()
  }

  internal fun hasSnowSignal(): Boolean {
    return detectRealHazards().any { it.code == "SNOW" } ||
      (snapshot.tempC <= 1.5 && snapshot.precipChance >= 45)
  }

  internal fun snowGuidanceSummary(): String {
    if (!hasSnowSignal()) return "No snow risk detected"
    val advice = if (snapshot.visibilityKm < 3.0 || snapshot.windKmh >= 25.0) {
      "Slippery roads & low vis: drive slow, wear thermal layers"
    } else {
      "Cold & snow chance: wear warm layers & check mountain roads"
    }
    return "Snow watch (${snapshot.precipChance}%): $advice"
  }

  internal fun aqiCategoryLabel(aqi: Int): String {
    return when {
      aqi <= 50 -> "Good"
      aqi <= 100 -> "Moderate"
      aqi <= 150 -> "Sensitive"
      aqi <= 200 -> "Unhealthy"
      else -> "Severe"
    }
  }

  internal fun uvCategoryLabel(uv: Double): String {
    return when {
      uv < 3.0 -> "Low"
      uv < 6.0 -> "Mod"
      uv < 8.0 -> "High"
      uv < 11.0 -> "V.High"
      else -> "Extreme"
    }
  }

  internal class RainEvent(val minutes: Int, val starts: Boolean, val bucket: Long)

  internal fun rainEventNow(): RainEvent? {
    val points = snapshot.minutely
    if (points.isEmpty()) return null
    val wetNow = points.first().precipMm >= 0.15
    val base = snapshotReceivedAtMs
    if (!wetNow) {
      val firstWet = points.firstOrNull { it.precipMm >= 0.15 || it.precipProb >= 65 } ?: return null
      if (firstWet.minuteOffset > 30) return null
      return RainEvent(firstWet.minuteOffset, true, (base + firstWet.minuteOffset * 60000L) / 900000L)
    }
    val firstDry = points.firstOrNull { it.precipMm < 0.15 && it.precipProb < 40 } ?: return null
    if (firstDry.minuteOffset > 30) return null
    return RainEvent(firstDry.minuteOffset, false, (base + firstDry.minuteOffset * 60000L) / 900000L)
  }

  internal fun rainHintText(event: RainEvent): String {
    return if (event.starts) "Rain in ${event.minutes}m" else "Rain ends in ${event.minutes}m"
  }

  internal fun refreshRainPopup() {
    val event = rainEventNow() ?: return
    val title = if (event.starts) "Rain starts in ${event.minutes} min" else "Rain stops in ${event.minutes} min"
    val detail = if (event.starts) "Take an umbrella if you go out soon." else "Wait a little before going out."
    showPeekAlertOnce(
      PeekAlert(
        packageName = "weather.rain",
        appLabel = "RAIN COUNTDOWN",
        title = title,
        text = detail,
        signature = "rain|" + event.bucket + "|" + event.starts,
        expiresAtMs = System.currentTimeMillis() + 6000L
      )
    )
  }

  internal fun currentWarningPeeks(): List<PeekAlert> {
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

  internal fun refreshWeatherWarnings() {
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

  internal fun drawWarningPeekCard(canvas: Canvas, w: Float, h: Float, d: Float, pad: Float, peek: PeekAlert) {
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
    drawMultiLineEllipsizedText(
      canvas,
      peek.text,
      cardRect.left + 12f * d,
      cardRect.top + 42f * d,
      cardRect.width() - 24f * d,
      14f * d,
      2,
      secondaryTextPaint
    )

    val barTop = h - pad - 10f * d
    badgePaint.color = Color.parseColor("#FF453A")
    canvas.drawRoundRect(pad, barTop, w - pad, barTop + 4f * d, 2f * d, 2f * d, badgePaint)
  }

  internal fun drawSingleExpandPeekCard(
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
    drawMultiLineEllipsizedText(
      canvas,
      peek.text.ifBlank { "Charging started" },
      cardRect.left + 12f * d,
      cardRect.top + 42f * d,
      cardRect.width() - 24f * d,
      14f * d,
      2,
      secondaryTextPaint
    )

    val barTop = h - pad - 10f * d
    badgePaint.color = Color.argb(45, 255, 255, 255)
    canvas.drawRoundRect(pad, barTop, w - pad, barTop + 4f * d, 2f * d, 2f * d, badgePaint)
    badgePaint.color = Color.parseColor("#30D158")
    canvas.drawRoundRect(pad, barTop, pad + (w - pad * 2f) * progressRatio, barTop + 4f * d, 2f * d, 2f * d, badgePaint)
  }

  internal fun showsCelestialBackdrop(): Boolean {
    return isGoldenHourVisual() || weatherCondition == "sunny" ||
      weatherCondition == "night_clear" || weatherCondition == "stargazing" ||
      weatherCondition == "partly_cloudy"
  }

  internal fun moonAgeShort(): String {
    val day = snapshot.moonPhaseName.substringBefore(" •").trim()
    return "Moon $day"
  }

  internal fun drawExtrasDots(canvas: Canvas, cx: Float, cy: Float, d: Float) {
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

  internal fun drawExtrasPanel(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, d: Float) {
    extrasPanelRect.set(left, top, right, bottom)
    badgePaint.color = Color.argb(238, 10, 14, 26)
    canvas.drawRoundRect(extrasPanelRect, 14f * d, 14f * d, badgePaint)
    secondaryTextPaint.textSize = 10f * d
    secondaryTextPaint.textAlign = Paint.Align.LEFT
    var rowTop = top + 17f * d

    val warnings = currentWarningPeeks()
    if (warnings.isNotEmpty()) {
      secondaryTextPaint.color = Color.parseColor("#FF453A")
      canvas.drawText(
        ellipsizeText("WARNING: ${warnings.first().title}", secondaryTextPaint, right - left - 28f * d),
        left + 14f * d,
        rowTop,
        secondaryTextPaint
      )
      rowTop += 14f * d
    }

    val aqiCat = aqiCategoryLabel(snapshot.aqiUs)
    val uvCat = uvCategoryLabel(snapshot.uvIndex)
    secondaryTextPaint.color = Color.parseColor("#93C5FD")
    canvas.drawText(
      ellipsizeText("Air & UV: AQI ${snapshot.aqiUs} ($aqiCat) • UV ${snapshot.uvIndex.toInt()} ($uvCat) • Hum ${snapshot.humidity}%", secondaryTextPaint, right - left - 28f * d),
      left + 14f * d,
      rowTop,
      secondaryTextPaint
    )
    rowTop += 15f * d

    secondaryTextPaint.color = Color.parseColor("#E2E8F0")
    val items = arrayOf(
      "Moon: ${snapshot.moonPhaseName}",
      "Wind: ${snapshot.windKmh.toInt()} km/h",
      "Feels: ${formatTemp(snapshot.feelsLikeC)}",
      "Dew: ${formatTemp(snapshot.dewPointC)}",
      "Vis: ${String.format(Locale.US, "%.1f", snapshot.visibilityKm)} km",
      "Precip: ${snapshot.precipChance}% (${String.format(Locale.US, "%.1f", snapshot.precipSumMm)}mm)"
    )
    val colW = (right - left - 28f * d) / 2f
    for (i in items.indices) {
      val x = left + 14f * d + (i % 2) * colW
      val y = rowTop + (i / 2) * 14.5f * d
      canvas.drawText(ellipsizeText(items[i], secondaryTextPaint, colW - 6f * d), x, y, secondaryTextPaint)
    }
    extrasGoogleRect.setEmpty()
    val barBottom = bottom - 19f * d
    val barTop = barBottom - 18f * d
    if (barTop >= rowTop + 29f * d + 6f * d) {
      extrasGoogleRect.set(left + 14f * d, barTop, right - 14f * d, barBottom)
      extrasGooglePaint.color = Color.argb(65, 10, 132, 255)
      canvas.drawRoundRect(extrasGoogleRect, 8f * d, 8f * d, extrasGooglePaint)
      extrasGoogleTextPaint.textSize = 9.4f * d
      extrasGoogleTextPaint.textAlign = Paint.Align.CENTER
      canvas.drawText(
        "Search weather on Google →",
        extrasGoogleRect.centerX(),
        extrasGoogleRect.centerY() + 3.2f * d,
        extrasGoogleTextPaint
      )
    }

    secondaryTextPaint.color = Color.parseColor("#94A3B8")
    canvas.drawText("Tap anywhere to close", left + 14f * d, bottom - 7f * d, secondaryTextPaint)
  }

  private fun openGoogleWeatherSearch() {
    val place = snapshot.areaAndCity.takeIf { it.isNotBlank() && it != "Locating..." }
    val query = if (place != null) "weather $place" else "weather today"
    try {
      GoogleSummaryActivity.open(context, query)
    } catch (ignored: Exception) {
    }
  }

  internal fun drawFourteenDayTab(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, d: Float) {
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
      badgePaint.color = if (i == 0) Color.argb(72, 10, 132, 255) else Color.argb(42, 15, 22, 38)
      canvas.drawRoundRect(cardRect, 10f * d, 10f * d, badgePaint)

      secondaryTextPaint.textSize = 8.2f * d
      secondaryTextPaint.textAlign = Paint.Align.CENTER
      secondaryTextPaint.color = Color.parseColor("#CBD5E1")
      canvas.drawText(item.dayLabel, cardRect.centerX(), cardRect.top + 9.5f * d, secondaryTextPaint)

      val dayCond = resolveDailyCondition(item, i)
      drawMiniWeatherGlyph(canvas, cardRect.centerX(), cardRect.top + 18.5f * d, 4.2f * d, dayCond)

      primaryTextPaint.textSize = 9.5f * d
      primaryTextPaint.textAlign = Paint.Align.CENTER
      primaryTextPaint.color = Color.WHITE
      canvas.drawText(formatTemp(item.highC), cardRect.centerX(), cardRect.top + 31f * d, primaryTextPaint)

      val dayPrecip = when (dayCond) {
        "rain", "snow", "thunder" -> max(snapshot.precipChance, 45)
        else -> ((snapshot.precipChance + ((i * 7) % 25)) - 8).coerceIn(0, 100)
      }
      secondaryTextPaint.textSize = 7.8f * d
      secondaryTextPaint.color = if (dayPrecip >= 30) Color.parseColor("#64D2FF") else Color.parseColor("#94A3B8")
      canvas.drawText("${formatTemp(item.lowC)} • ${dayPrecip}%", cardRect.centerX(), cardRect.bottom - 3.5f * d, secondaryTextPaint)
    }
  }

  internal fun scrubRatioAt(x: Float): Float {
    val width = progressBarRect.width()
    return if (width <= 0f) 0f else ((x - progressBarRect.left) / width).coerceIn(0f, 1f)
  }

  internal fun formatMediaTime(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val minutes = totalSec / 60L
    val seconds = totalSec % 60L
    return if (minutes >= 60L) {
      String.format(Locale.US, "%d:%02d:%02d", minutes / 60L, minutes % 60L, seconds)
    } else {
      String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
  }

  internal fun drawOutlineAndBatteryGlow(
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
      val pulse = 0.65f + 0.35f * periodicBurstFactor(0f)
      val glowColor = if (batteryInfo.isCharging) {
        Color.argb((195 * pulse).toInt(), 48, 209, 88)
      } else {
        Color.argb((210 * pulse).toInt(), 255, 69, 58)
      }
      glowPaint.color = glowColor
      glowPaint.strokeWidth = 2.6f * d
      if (isAppleNotch) {
        canvas.drawPath(clipPath, glowPaint)
      } else {
        canvas.drawRoundRect(islandRect, radius, radius, glowPaint)
      }
    } else if (topAlert != null) {
      borderPaint.color = topAlert.severityColor
      borderPaint.strokeWidth = 1.8f * d
      if (isAppleNotch) {
        canvas.drawPath(clipPath, borderPaint)
      } else {
        canvas.drawRoundRect(islandRect, radius, radius, borderPaint)
      }
    } else {
      borderPaint.color = Color.argb(68, 255, 255, 255)
      borderPaint.strokeWidth = 1.2f * d
      if (isAppleNotch) {
        canvas.drawPath(clipPath, borderPaint)
      } else {
        canvas.drawRoundRect(islandRect, radius, radius, borderPaint)
      }
    }
  }

  internal fun formatConditionTitle(cond: String): String {
    return when (cond) {
      "sunny" -> "Sunny"
      "partly_cloudy" -> "Partly Cloudy"
      "golden_hour" -> "Golden Hour"
      "stargazing" -> "Stargazing"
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

  internal fun ellipsizeText(text: String, paint: Paint, maxWidth: Float): String {
    if (maxWidth <= 8f) return ""
    if (paint.measureText(text) <= maxWidth) return text
    var end = text.length
    while (end > 1 && paint.measureText(text.substring(0, end) + "…") > maxWidth) {
      end--
    }
    return text.substring(0, end) + "…"
  }
}
