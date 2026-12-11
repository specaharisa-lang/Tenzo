package com.tenzo.notch

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

data class HourlySlot(
    val hourLabel: String,
    val tempC: Double,
    val condition: String,
    val precipProb: Int
)

data class WeatherSnapshot(
    val areaAndCity: String,
    val condition: String,
    val tempC: Double,
    val feelsLikeC: Double,
    val highC: Double,
    val lowC: Double,
    val humidity: Int,
    val windKmh: Double,
    val uvIndex: Double,
    val precipChance: Int,
    val cloudCoverPct: Int,
    val aqiUs: Int,
    val isDay: Boolean,
    val isGoldenHour: Boolean,
    val sunriseTimeLabel: String,
    val sunsetTimeLabel: String,
    val dayProgress: Float,
    val hourly: List<HourlySlot>
)

class NotchOverlayService : Service() {

    companion object {
        const val ACTION_APPLY_CONFIG = "com.tenzo.notch.ACTION_APPLY_CONFIG"
        const val ACTION_FORCE_LIVE_SYNC = "com.tenzo.notch.ACTION_FORCE_LIVE_SYNC"
    }

    private lateinit var windowManager: WindowManager
    private var overlayView: AnimatedNotchWeatherView? = null
    private var windowParams: WindowManager.LayoutParams? = null
    private val scope = CoroutineScope(Dispatchers.Main + Job())

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            updateWindowPosition()
            overlayView?.loadPrefsAndUpdate()
            if (intent?.action == "com.tenzo.notch.REFRESH_WEATHER" || intent?.action == ACTION_FORCE_LIVE_SYNC) {
                fetchLiveGpsWeather(forceFreshFix = true)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        updateWindowPosition()
        overlayView?.loadPrefsAndUpdate()
        if (intent?.action == ACTION_FORCE_LIVE_SYNC || intent?.action == "com.tenzo.notch.REFRESH_WEATHER") {
            fetchLiveGpsWeather(forceFreshFix = true)
        }
        return START_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createForegroundNotification()

        val filter = IntentFilter().apply {
            addAction("com.tenzo.notch.UPDATE_CONFIG")
            addAction("com.tenzo.notch.REFRESH_WEATHER")
            addAction(ACTION_APPLY_CONFIG)
            addAction(ACTION_FORCE_LIVE_SYNC)
        }
        ContextCompat.registerReceiver(
            this,
            receiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        overlayView = AnimatedNotchWeatherView(this)
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_SYSTEM_ALERT
        }

        val prefs = getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
        val density = resources.displayMetrics.density
        val topMarginPx = (prefs.getInt("notch_top_margin", 9) * density).toInt()
        val offsetXPx = (prefs.getInt("notch_offset_x", 0) * density).toInt()

        windowParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = offsetXPx
            y = topMarginPx
        }

        windowManager.addView(overlayView, windowParams)
        startBackgroundWeatherSyncEngine()
    }

    private fun updateWindowPosition() {
        val prefs = getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
        val density = resources.displayMetrics.density
        val topMarginPx = (prefs.getInt("notch_top_margin", 9) * density).toInt()
        val offsetXPx = (prefs.getInt("notch_offset_x", 0) * density).toInt()
        windowParams?.let { params ->
            params.x = offsetXPx
            params.y = topMarginPx
            overlayView?.let { view ->
                try {
                    windowManager.updateViewLayout(view, params)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun createForegroundNotification() {
        val channelId = "tenzo_notch_service"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Tenzo Weather Island",
                NotificationManager.IMPORTANCE_MIN
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Tenzo Weather Island")
            .setContentText("Background Weather Sync, Auto Golden Hour & Smooth Atmosphere Active")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(7001, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(7001, notification)
        }
    }

    private fun startBackgroundWeatherSyncEngine() {
        scope.launch {
            while (isActive) {
                fetchLiveGpsWeather(forceFreshFix = false)
                delay(300_000)
            }
        }
    }

    private fun fetchLiveGpsWeather(forceFreshFix: Boolean) {
        scope.launch(Dispatchers.IO) {
            try {
                val coords = resolveFreshDeviceCoordinates(forceFreshFix) ?: return@launch
                val lat = coords.first
                val lon = coords.second
                val areaCityName = resolveExactAreaAndCity(lat, lon)

                getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
                    .edit()
                    .putString("detected_location_label", areaCityName)
                    .apply()

                val weatherUrl =
                    "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                        "&current=temperature_2m,relative_humidity_2m,apparent_temperature,is_day,weather_code,cloud_cover,precipitation,rain,showers,wind_speed_10m,uv_index" +
                        "&hourly=temperature_2m,weather_code,cloud_cover,precipitation,precipitation_probability" +
                        "&daily=temperature_2m_max,temperature_2m_min,sunrise,sunset,precipitation_probability_max" +
                        "&timezone=auto&forecast_days=2"

                val conn = (URL(weatherUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 7500
                    readTimeout = 7500
                    useCaches = false
                    setRequestProperty("Cache-Control", "no-cache")
                }
                val root = JSONObject(conn.inputStream.bufferedReader().readText())

                var aqiUs = 42
                try {
                    val aqiUrl = "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=$lat&longitude=$lon&current=us_aqi"
                    val aqiConn = (URL(aqiUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 4500
                        readTimeout = 4500
                        useCaches = false
                    }
                    val aqiRoot = JSONObject(aqiConn.inputStream.bufferedReader().readText())
                    aqiUs = aqiRoot.getJSONObject("current").optInt("us_aqi", 42)
                } catch (_: Exception) {
                }

                val current = root.getJSONObject("current")
                val tempC = current.getDouble("temperature_2m")
                val feelsC = current.getDouble("apparent_temperature")
                val humidity = current.getInt("relative_humidity_2m")
                val windKmh = current.getDouble("wind_speed_10m")
                val uvIndex = current.optDouble("uv_index", 3.0)
                val isDay = current.optInt("is_day", 1) == 1
                val code = current.getInt("weather_code")
                val cloudCoverPct = current.optInt("cloud_cover", 0)
                val precipMm = current.optDouble("precipitation", 0.0)
                val rainMm = current.optDouble("rain", 0.0)
                val showersMm = current.optDouble("showers", 0.0)
                val totalMoistureMm = maxOf(precipMm, maxOf(rainMm, showersMm))

                val hourlyObj = root.getJSONObject("hourly")
                val timesArr = hourlyObj.getJSONArray("time")
                val tempsArr = hourlyObj.getJSONArray("temperature_2m")
                val codesArr = hourlyObj.getJSONArray("weather_code")
                val cloudArr = hourlyObj.optJSONArray("cloud_cover")
                val hourlyPrecipArr = hourlyObj.optJSONArray("precipitation")
                val probArr = hourlyObj.optJSONArray("precipitation_probability")

                val currentHourPrefix = SimpleDateFormat("yyyy-MM-dd'T'HH", Locale.US).format(Date())
                var startIdx = 0
                for (i in 0 until timesArr.length()) {
                    if (timesArr.getString(i).startsWith(currentHourPrefix)) {
                        startIdx = i
                        break
                    }
                }

                val hourlyCloudNow = cloudArr?.optInt(startIdx, cloudCoverPct) ?: cloudCoverPct
                val effectiveCloudPct = maxOf(cloudCoverPct, hourlyCloudNow)

                val daily = root.getJSONObject("daily")
                val highC = daily.getJSONArray("temperature_2m_max").getDouble(0)
                val lowC = daily.getJSONArray("temperature_2m_min").getDouble(0)
                val sunriseIso = daily.getJSONArray("sunrise").getString(0)
                val sunsetIso = daily.getJSONArray("sunset").getString(0)
                val precipChance = daily.getJSONArray("precipitation_probability_max").optInt(0, 0)
                val golden = checkIsGoldenHour(sunriseIso, sunsetIso)
                val dayProg = computeDayArcProgress(sunriseIso, sunsetIso)

                val resolvedCurrentCondition = resolveAccurateCondition(
                    code = code,
                    isDay = isDay,
                    cloudCover = effectiveCloudPct,
                    precipMm = totalMoistureMm,
                    windKmh = windKmh,
                    isGoldenHour = golden
                )

                val srLabel = sunriseIso.substringAfter("T").take(5)
                val ssLabel = sunsetIso.substringAfter("T").take(5)

                val slots = ArrayList<HourlySlot>()
                for (offset in 0 until 6) {
                    val idx = (startIdx + offset).coerceAtMost(timesArr.length() - 1)
                    val timeStr = timesArr.getString(idx)
                    val hrLabel = if (offset == 0) "Now" else timeStr.substringAfter("T").take(5)
                    val slotCloud = cloudArr?.optInt(idx, effectiveCloudPct) ?: effectiveCloudPct
                    val slotPrecip = hourlyPrecipArr?.optDouble(idx, 0.0) ?: 0.0
                    val slotCond = if (offset == 0) {
                        resolvedCurrentCondition
                    } else {
                        resolveAccurateCondition(
                            code = codesArr.getInt(idx),
                            isDay = isDay,
                            cloudCover = slotCloud,
                            precipMm = slotPrecip,
                            windKmh = windKmh,
                            isGoldenHour = false
                        )
                    }
                    slots.add(
                        HourlySlot(
                            hourLabel = hrLabel,
                            tempC = tempsArr.getDouble(idx),
                            condition = slotCond,
                            precipProb = probArr?.optInt(idx, 0) ?: 0
                        )
                    )
                }

                val snapshot = WeatherSnapshot(
                    areaAndCity = areaCityName,
                    condition = resolvedCurrentCondition,
                    tempC = tempC,
                    feelsLikeC = feelsC,
                    highC = highC,
                    lowC = lowC,
                    humidity = humidity,
                    windKmh = windKmh,
                    uvIndex = uvIndex,
                    precipChance = precipChance,
                    cloudCoverPct = effectiveCloudPct,
                    aqiUs = aqiUs,
                    isDay = isDay,
                    isGoldenHour = golden,
                    sunriseTimeLabel = srLabel,
                    sunsetTimeLabel = ssLabel,
                    dayProgress = dayProg,
                    hourly = slots
                )

                withContext(Dispatchers.Main) {
                    overlayView?.applyWeatherSnapshot(snapshot)
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun resolveAccurateCondition(
        code: Int,
        isDay: Boolean,
        cloudCover: Int,
        precipMm: Double,
        windKmh: Double,
        isGoldenHour: Boolean
    ): String {
        if (code in listOf(95, 96, 99)) return "thunder"
        if (code in listOf(71, 73, 75, 77, 85, 86)) return "snow"
        if (code in listOf(56, 57, 66, 67)) return "sleet"
        if (code == 48) return "mist"
        if (code == 45) return "fog"

        if (code in listOf(51, 53, 55, 61, 63, 65, 80, 81, 82)) {
            if (precipMm <= 0.15) {
                return when {
                    cloudCover >= 80 -> "overcast"
                    cloudCover >= 55 -> "clouds"
                    cloudCover >= 25 -> "partly_cloudy"
                    else -> if (isDay) "sunny" else "night_clear"
                }
            }
            if (code in listOf(80, 81, 82)) return "showers"
            return if (code in listOf(51, 53, 55) && precipMm < 0.7) "drizzle" else "rain"
        }

        if (windKmh >= 45.0 && precipMm <= 0.05 && cloudCover < 60) {
            return "windy"
        }

        if (isGoldenHour && precipMm <= 0.05 && cloudCover < 75) {
            return "golden_hour"
        }

        return when {
            code == 3 || cloudCover >= 85 -> "overcast"
            cloudCover >= 60 -> "clouds"
            code in listOf(1, 2) || cloudCover in 25..59 -> "partly_cloudy"
            else -> if (isDay) "sunny" else "night_clear"
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun resolveFreshDeviceCoordinates(forceFreshFix: Boolean): Pair<Double, Double>? {
        val hasFine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return null

        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )

        var bestLast: Location? = null
        for (p in providers) {
            val loc = try {
                lm.getLastKnownLocation(p)
            } catch (_: Exception) {
                null
            }
            if (loc != null && (bestLast == null || loc.time > bestLast.time)) {
                bestLast = loc
            }
        }

        val isStale = forceFreshFix || bestLast == null || (System.currentTimeMillis() - bestLast.time) > 120_000L
        if (isStale) {
            val fresh = withContext(Dispatchers.Main) {
                withTimeoutOrNull(4500L) {
                    suspendCancellableCoroutine<Location?> { cont ->
                        val activeProvider = when {
                            lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
                            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
                            else -> null
                        }
                        if (activeProvider == null) {
                            cont.resume(null)
                            return@suspendCancellableCoroutine
                        }
                        val listener = object : LocationListener {
                            override fun onLocationChanged(location: Location) {
                                lm.removeUpdates(this)
                                if (cont.isActive) cont.resume(location)
                            }
                            @Deprecated("Deprecated in Java")
                            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                            override fun onProviderEnabled(provider: String) {}
                            override fun onProviderDisabled(provider: String) {}
                        }
                        try {
                            lm.requestLocationUpdates(activeProvider, 0L, 0f, listener, Looper.getMainLooper())
                            cont.invokeOnCancellation { lm.removeUpdates(listener) }
                        } catch (_: Exception) {
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                }
            }
            if (fresh != null) {
                return Pair(fresh.latitude, fresh.longitude)
            }
        }

        return bestLast?.let { Pair(it.latitude, it.longitude) }
    }

    @Suppress("DEPRECATION")
    private fun resolveExactAreaAndCity(lat: Double, lon: Double): String {
        return try {
            val geocoder = Geocoder(this, Locale.getDefault())
            val list = geocoder.getFromLocation(lat, lon, 1)
            if (!list.isNullOrEmpty()) {
                val addr = list[0]
                val area = addr.subLocality ?: addr.thoroughfare ?: addr.subAdminArea
                val city = addr.locality ?: addr.adminArea ?: addr.countryName
                when {
                    !area.isNullOrBlank() && !city.isNullOrBlank() && !area.equals(city, ignoreCase = true) -> "$area, $city"
                    !city.isNullOrBlank() -> city
                    !area.isNullOrBlank() -> area
                    else -> String.format(Locale.US, "%.2f°, %.2f°", lat, lon)
                }
            } else {
                String.format(Locale.US, "%.2f°, %.2f°", lat, lon)
            }
        } catch (_: Exception) {
            String.format(Locale.US, "%.2f°, %.2f°", lat, lon)
        }
    }

    private fun checkIsGoldenHour(sunriseIso: String, sunsetIso: String): Boolean {
        return try {
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US)
            val now = System.currentTimeMillis()
            val sr = fmt.parse(sunriseIso)?.time ?: return false
            val ss = fmt.parse(sunsetIso)?.time ?: return false
            val windowMs = 45 * 60 * 1000L
            abs(now - sr) <= windowMs || abs(now - ss) <= windowMs
        } catch (_: Exception) {
            false
        }
    }

    private fun computeDayArcProgress(sunriseIso: String, sunsetIso: String): Float {
        return try {
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US)
            val now = System.currentTimeMillis()
            val sr = fmt.parse(sunriseIso)?.time ?: return 0.5f
            val ss = fmt.parse(sunsetIso)?.time ?: return 0.5f
            if (ss <= sr) return 0.5f
            ((now - sr).toFloat() / (ss - sr).toFloat()).coerceIn(0f, 1f)
        } catch (_: Exception) {
            0.5f
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        unregisterReceiver(receiver)
        scope.cancel()
        overlayView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
    }
}

private data class DriftingCloud(
    var xRatio: Float,
    val yRatio: Float,
    val scale: Float,
    val dir: Float,
    val speed: Float,
    val warm: Boolean
)

private data class WindRibbon(
    var phaseOffset: Float,
    val yRatio: Float,
    val amp: Float,
    val speed: Float,
    val alpha: Int,
    val strokeW: Float
)

private data class SmokePlume(
    var xRatio: Float,
    var yRatio: Float,
    val radius: Float,
    val riseSpeed: Float,
    val driftSpeed: Float,
    val phase: Float
)

private data class DustStreak(
    var xRatio: Float,
    val yRatio: Float,
    val lengthRatio: Float,
    val speed: Float,
    val alpha: Int
)

class AnimatedNotchWeatherView(context: Context) : View(context) {

    private val prefs = context.getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
    private var notchStyle = 0
    private var notchWidth = 560f
    private var notchHeight = 104f
    private var isExpanded = false
    private var expandFraction = 0f
    private var expandAnimator: ValueAnimator? = null
    private val autoCollapseHandler = Handler(Looper.getMainLooper())
    private val autoCollapseRunnable = Runnable {
        if (isExpanded) toggleExpandedState(false)
    }

    private var currentConditionKey = "sunny"
    private var prevConditionKey = "sunny"
    private var transitionBlend = 1.0f
    private var transitionAnimator: ValueAnimator? = null

    private val oledBlackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.FILL
    }
    private val subtleBezelBlendPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#33FFFFFF")
        style = Paint.Style.STROKE
        strokeWidth = 1.4f
    }
    private val weatherParticlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val windRibbonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val tempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setShadowLayer(4f, 0f, 1.5f, Color.parseColor("#66000000"))
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.RIGHT
        setShadowLayer(4f, 0f, 1.5f, Color.parseColor("#66000000"))
    }

    private val particles = ArrayList<Particle>()
    private val driftingClouds = ArrayList<DriftingCloud>()
    private val windRibbons = ArrayList<WindRibbon>()
    private val smokePlumes = ArrayList<SmokePlume>()
    private val dustStreaks = ArrayList<DustStreak>()
    private val clipPath = Path()
    private var animPhase = 0f

    private var snapshot = WeatherSnapshot(
        areaAndCity = "Detecting GPS Area...",
        condition = "sunny",
        tempC = 25.0,
        feelsLikeC = 26.0,
        highC = 28.0,
        lowC = 17.0,
        humidity = 54,
        windKmh = 12.0,
        uvIndex = 4.0,
        precipChance = 10,
        cloudCoverPct = 15,
        aqiUs = 42,
        isDay = true,
        isGoldenHour = false,
        sunriseTimeLabel = "06:48",
        sunsetTimeLabel = "17:45",
        dayProgress = 0.55f,
        hourly = listOf(
            HourlySlot("Now", 25.0, "sunny", 0),
            HourlySlot("+1h", 26.0, "sunny", 0),
            HourlySlot("+2h", 25.0, "partly_cloudy", 10),
            HourlySlot("+3h", 23.0, "clouds", 15),
            HourlySlot("+4h", 21.0, "night_clear", 5),
            HourlySlot("+5h", 19.0, "night_clear", 5)
        )
    )

    init {
        initWindRibbons()
        initSmokeAndDust()
        loadPrefsAndUpdate()
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 16
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                animPhase += 0.015f
                if (animPhase > 628f) animPhase = 0f
                updateCloudsMotion()
                updateWindRibbons()
                updateSmokeAndDustMotion()
                updateNaturalParticles()
                invalidate()
            }
            start()
        }
    }

    private fun toggleExpandedState(targetExpand: Boolean) {
        isExpanded = targetExpand
        particles.clear()
        autoCollapseHandler.removeCallbacks(autoCollapseRunnable)
        if (isExpanded) {
            autoCollapseHandler.postDelayed(autoCollapseRunnable, 8500L)
        }
        expandAnimator?.cancel()
        val endVal = if (targetExpand) 1f else 0f
        expandAnimator = ValueAnimator.ofFloat(expandFraction, endVal).apply {
            duration = 320L
            interpolator = OvershootInterpolator(0.85f)
            addUpdateListener {
                expandFraction = it.animatedValue as Float
                requestLayout()
                invalidate()
            }
            start()
        }
    }

    private fun initWindRibbons() {
        windRibbons.clear()
        windRibbons.add(WindRibbon(0.0f, 0.28f, 4.5f, 0.014f, 165, 2.2f))
        windRibbons.add(WindRibbon(1.7f, 0.50f, 6.0f, 0.018f, 205, 2.6f))
        windRibbons.add(WindRibbon(3.4f, 0.72f, 4.0f, 0.012f, 145, 2.0f))
        windRibbons.add(WindRibbon(4.9f, 0.38f, 5.2f, 0.016f, 175, 2.2f))
    }

    private fun initSmokeAndDust() {
        smokePlumes.clear()
        for (i in 0 until 10) {
            smokePlumes.add(
                SmokePlume(
                    xRatio = 0.12f + (i * 0.09f),
                    yRatio = 0.20f + ((i % 4) * 0.22f),
                    radius = 12f + (i % 3) * 6f,
                    riseSpeed = 0.0022f + (i % 3) * 0.0007f,
                    driftSpeed = if (i % 2 == 0) 0.0012f else -0.0010f,
                    phase = i * 0.8f
                )
            )
        }

        dustStreaks.clear()
        for (i in 0 until 8) {
            dustStreaks.add(
                DustStreak(
                    xRatio = (i * 0.15f) % 1.2f,
                    yRatio = 0.18f + (i * 0.10f) % 0.68f,
                    lengthRatio = 0.14f + (i % 3) * 0.07f,
                    speed = 0.011f + (i % 3) * 0.004f,
                    alpha = 110 + (i % 3) * 35
                )
            )
        }
    }

    private fun rebuildCloudDeck(cond: String, warm: Boolean) {
        driftingClouds.clear()
        when (cond) {
            "clouds", "overcast" -> {
                driftingClouds.add(DriftingCloud(-0.15f, 0.42f, 1.15f, +1f, 0.0014f, warm))
                driftingClouds.add(DriftingCloud(0.35f, 0.60f, 1.25f, -1f, 0.0011f, warm))
                driftingClouds.add(DriftingCloud(0.75f, 0.36f, 1.05f, +1f, 0.0013f, warm))
                driftingClouds.add(DriftingCloud(1.12f, 0.54f, 1.18f, -1f, 0.0015f, warm))
                driftingClouds.add(DriftingCloud(0.15f, 0.28f, 0.92f, -1f, 0.0010f, warm))
            }
            "partly_cloudy" -> {
                driftingClouds.add(DriftingCloud(-0.08f, 0.56f, 1.05f, +1f, 0.0013f, true))
                driftingClouds.add(DriftingCloud(0.84f, 0.44f, 1.12f, -1f, 0.0012f, true))
                driftingClouds.add(DriftingCloud(0.48f, 0.68f, 0.95f, +1f, 0.0010f, true))
            }
            "sunny" -> {
                driftingClouds.add(DriftingCloud(0.68f, 0.64f, 0.86f, +1f, 0.0009f, true))
                driftingClouds.add(DriftingCloud(0.92f, 0.38f, 0.78f, -1f, 0.0008f, true))
            }
            else -> {
                driftingClouds.add(DriftingCloud(0.10f, 0.35f, 0.88f, +1f, 0.0012f, warm))
                driftingClouds.add(DriftingCloud(0.85f, 0.45f, 0.85f, -1f, 0.0011f, warm))
            }
        }
    }

    private fun triggerSmoothConditionMerge(nextCond: String) {
        if (nextCond == currentConditionKey) return
        prevConditionKey = currentConditionKey
        currentConditionKey = nextCond
        transitionBlend = 0f
        transitionAnimator?.cancel()
        transitionAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 650L
            addUpdateListener {
                transitionBlend = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun loadPrefsAndUpdate() {
        val density = resources.displayMetrics.density
        notchStyle = prefs.getInt("notch_style", 0)
        notchWidth = prefs.getInt("notch_width", 212) * density
        notchHeight = prefs.getInt("notch_height", 38) * density
        particles.clear()
        val resolved = activeWeatherCondition()
        triggerSmoothConditionMerge(resolved)
        rebuildCloudDeck(resolved, isGoldenHourActive())
        requestLayout()
        invalidate()
    }

    fun applyWeatherSnapshot(newSnap: WeatherSnapshot) {
        snapshot = newSnap
        particles.clear()
        val resolved = activeWeatherCondition()
        triggerSmoothConditionMerge(resolved)
        rebuildCloudDeck(resolved, isGoldenHourActive())
        invalidate()
    }

    private fun activeWeatherCondition(): String {
        val forced = prefs.getString("forced_weather", "") ?: ""
        return if (forced.isNotEmpty()) {
            when (forced) {
                "clear" -> "sunny"
                "thunderstorm" -> "thunder"
                else -> forced
            }
        } else {
            if (snapshot.isGoldenHour && snapshot.condition in listOf("sunny", "partly_cloudy", "clouds")) {
                "golden_hour"
            } else {
                snapshot.condition
            }
        }
    }

    private fun isGoldenHourActive(): Boolean {
        val forced = prefs.getString("forced_weather", "") ?: ""
        if (forced.isNotEmpty()) {
            return forced == "golden_hour"
        }
        return snapshot.isGoldenHour
    }

    private fun formatTemp(tempC: Double): String {
        val useF = prefs.getBoolean("use_fahrenheit", false)
        val value = if (useF) (tempC * 9.0 / 5.0) + 32.0 else tempC
        return "${value.toInt()}°"
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val density = resources.displayMetrics.density
        val targetW = maxOf(notchWidth * 1.68f, 352f * density)
        val targetH = maxOf(notchHeight * 5.2f, 218f * density)
        val f = expandFraction.coerceIn(0f, 1.08f)
        val w = notchWidth + (targetW - notchWidth) * f
        val h = notchHeight + (targetH - notchHeight) * f
        setMeasuredDimension(w.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1))
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN) {
            toggleExpandedState(!isExpanded)
            return true
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val rect = RectF(0f, 0f, w, h)

        clipPath.reset()
        when (notchStyle) {
            1 -> {
                val r = minOf(48f, h * 0.45f)
                clipPath.moveTo(0f, 0f)
                clipPath.lineTo(w, 0f)
                clipPath.lineTo(w, h - r)
                clipPath.quadTo(w, h, w - r, h)
                clipPath.lineTo(r, h)
                clipPath.quadTo(0f, h, 0f, h - r)
                clipPath.close()

                canvas.drawPath(clipPath, oledBlackPaint)
                canvas.save()
                canvas.clipPath(clipPath)
                drawSeamlessAtmosphere(canvas, rect)
                drawWeatherLayer(canvas, rect)
                drawNaturalGlassFinish(canvas, rect, r, isClassicNotch = true)
                canvas.restore()
            }
            2 -> {
                val gap = 14f
                val orbSize = minOf(h, 96f)
                val mainW = if (expandFraction > 0.35f) w else (w - orbSize - gap).coerceAtLeast(h)
                val mainRect = RectF(0f, 0f, mainW, h)

                canvas.drawRoundRect(mainRect, if (expandFraction > 0.35f) 56f else h / 2f, if (expandFraction > 0.35f) 56f else h / 2f, oledBlackPaint)
                if (expandFraction <= 0.35f) {
                    val orbRect = RectF(mainW + gap, 0f, w, orbSize)
                    canvas.drawRoundRect(orbRect, orbSize / 2f, orbSize / 2f, oledBlackPaint)
                }

                val r = if (expandFraction > 0.35f) 56f else h / 2f
                clipPath.addRoundRect(mainRect, r, r, Path.Direction.CW)
                canvas.save()
                canvas.clipPath(clipPath)
                drawSeamlessAtmosphere(canvas, mainRect)
                drawWeatherLayer(canvas, mainRect)
                drawNaturalGlassFinish(canvas, mainRect, r, isClassicNotch = false)
                canvas.restore()
            }
            3 -> {
                val capW = if (expandFraction > 0.2f) w else w * 0.84f
                val capRect = RectF((w - capW) / 2f, 0f, (w + capW) / 2f, h)
                val r = if (expandFraction > 0.35f) 56f else h / 2f
                clipPath.addRoundRect(capRect, r, r, Path.Direction.CW)

                canvas.drawPath(clipPath, oledBlackPaint)
                canvas.save()
                canvas.clipPath(clipPath)
                drawSeamlessAtmosphere(canvas, capRect)
                drawWeatherLayer(canvas, capRect)
                drawNaturalGlassFinish(canvas, capRect, r, isClassicNotch = false)
                canvas.restore()
            }
            else -> {
                val r = if (expandFraction > 0.35f) 56f else h / 2f
                clipPath.addRoundRect(rect, r, r, Path.Direction.CW)

                canvas.drawPath(clipPath, oledBlackPaint)
                canvas.save()
                canvas.clipPath(clipPath)
                drawSeamlessAtmosphere(canvas, rect)
                drawWeatherLayer(canvas, rect)
                drawNaturalGlassFinish(canvas, rect, r, isClassicNotch = false)
                canvas.restore()
            }
        }

        if (expandFraction > 0.55f) {
            drawFullIosWeatherCard(canvas, w, h)
        } else {
            drawBoldAlignedReadout(canvas, w, h)
        }
    }

    private fun drawAtmosphereForCondition(canvas: Canvas, rect: RectF, cond: String, alphaFactor: Float) {
        val clampedAlpha = alphaFactor.coerceIn(0f, 1f)
        if (clampedAlpha <= 0.01f) return

        when (cond) {
            "sunny" -> {
                val skyGrad = LinearGradient(
                    rect.left,
                    rect.top,
                    rect.right,
                    rect.bottom,
                    intArrayOf(
                        Color.parseColor("#0A84FF"),
                        Color.parseColor("#38B2FF"),
                        Color.parseColor("#7FD1FF")
                    ),
                    floatArrayOf(0f, 0.52f, 1f),
                    Shader.TileMode.CLAMP
                )
                val skyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = skyGrad
                    alpha = (255 * clampedAlpha).toInt()
                }
                canvas.drawRect(rect, skyPaint)
            }
            "partly_cloudy" -> {
                val partlyGrad = LinearGradient(
                    rect.left,
                    rect.top,
                    rect.right,
                    rect.bottom,
                    intArrayOf(
                        Color.parseColor("#1874D2"),
                        Color.parseColor("#3E98EB"),
                        Color.parseColor("#78B8F2")
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
                val skyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = partlyGrad
                    alpha = (255 * clampedAlpha).toInt()
                }
                canvas.drawRect(rect, skyPaint)
            }
            "clouds", "overcast" -> {
                val cloudyGrad = LinearGradient(
                    rect.left,
                    rect.top,
                    rect.left,
                    rect.bottom,
                    intArrayOf(
                        Color.parseColor("#35475C"),
                        Color.parseColor("#4B6078"),
                        Color.parseColor("#2A3747")
                    ),
                    floatArrayOf(0f, 0.50f, 1f),
                    Shader.TileMode.CLAMP
                )
                val cloudBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = cloudyGrad
                    alpha = (255 * clampedAlpha).toInt()
                }
                canvas.drawRect(rect, cloudBgPaint)
            }
            "golden_hour" -> {
                val goldGrad = LinearGradient(
                    rect.left,
                    rect.top,
                    rect.right,
                    rect.bottom,
                    intArrayOf(
                        Color.parseColor("#A84B1B"),
                        Color.parseColor("#D9771C"),
                        Color.parseColor("#F5B027")
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
                val goldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = goldGrad
                    alpha = (245 * clampedAlpha).toInt()
                }
                canvas.drawRect(rect, goldPaint)
            }
            else -> {
                val glowHex = when (cond) {
                    "night_clear" -> "#661C2B4D"
                    "rain", "drizzle", "showers", "sleet", "thunder" -> "#77142842"
                    "snow", "hail" -> "#66243B52"
                    "dust", "sand" -> "#888C5219"
                    "smoke" -> "#883A3A3C"
                    "fog", "mist", "haze" -> "#775C6670"
                    "squall", "tornado", "windy" -> "#771F3A4D"
                    else -> "#552A303B"
                }
                val bgShader = RadialGradient(
                    rect.centerX(),
                    rect.centerY(),
                    rect.width() * 0.58f,
                    intArrayOf(Color.parseColor(glowHex), Color.TRANSPARENT),
                    floatArrayOf(0.18f, 1.0f),
                    Shader.TileMode.CLAMP
                )
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = bgShader
                    alpha = (255 * clampedAlpha).toInt()
                }
                canvas.drawRect(rect, paint)
            }
        }
    }

    private fun drawSeamlessAtmosphere(canvas: Canvas, rect: RectF) {
        val cond = activeWeatherCondition()
        if (transitionBlend < 0.99f && prevConditionKey != cond) {
            drawAtmosphereForCondition(canvas, rect, prevConditionKey, 1f - transitionBlend)
            drawAtmosphereForCondition(canvas, rect, cond, transitionBlend)
        } else {
            drawAtmosphereForCondition(canvas, rect, cond, 1f)
        }

        if (isExpanded && (cond == "sunny" || cond == "partly_cloudy" || cond == "golden_hour")) {
            val cardScrim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#3806203B")
            }
            canvas.drawRect(rect, cardScrim)
        }
    }

    private fun drawNaturalGlassFinish(canvas: Canvas, rect: RectF, radius: Float, isClassicNotch: Boolean) {
        val topSheen = LinearGradient(
            rect.left,
            rect.top,
            rect.left,
            rect.top + rect.height() * 0.36f,
            intArrayOf(
                Color.parseColor("#33FFFFFF"),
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

        if (isExpanded) {
            canvas.drawRoundRect(rect, radius, radius, subtleBezelBlendPaint)
        }
    }

    private fun drawWeatherMiniIcon(canvas: Canvas, cx: Float, cy: Float, radius: Float, cond: String, golden: Boolean) {
        val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        when {
            cond == "sunny" || cond == "golden_hour" || golden -> {
                iconPaint.color = Color.parseColor("#FFD60A")
                canvas.drawCircle(cx, cy, radius * 0.65f, iconPaint)
                iconPaint.strokeWidth = 2.2f
                iconPaint.strokeCap = Paint.Cap.ROUND
                for (i in 0 until 8) {
                    val a = i * Math.PI / 4.0
                    canvas.drawLine(
                        cx + (cos(a) * radius * 0.82f).toFloat(),
                        cy + (sin(a) * radius * 0.82f).toFloat(),
                        cx + (cos(a) * radius * 1.12f).toFloat(),
                        cy + (sin(a) * radius * 1.12f).toFloat(),
                        iconPaint
                    )
                }
            }
            cond == "partly_cloudy" -> {
                iconPaint.color = Color.parseColor("#FFD60A")
                canvas.drawCircle(cx - radius * 0.25f, cy - radius * 0.22f, radius * 0.48f, iconPaint)
                iconPaint.color = Color.WHITE
                canvas.drawCircle(cx + radius * 0.10f, cy + radius * 0.15f, radius * 0.45f, iconPaint)
                canvas.drawCircle(cx - radius * 0.25f, cy + radius * 0.22f, radius * 0.35f, iconPaint)
                canvas.drawCircle(cx + radius * 0.42f, cy + radius * 0.22f, radius * 0.35f, iconPaint)
            }
            cond == "night_clear" -> {
                iconPaint.color = Color.parseColor("#F5F5F7")
                canvas.drawCircle(cx, cy, radius * 0.68f, iconPaint)
                iconPaint.color = Color.parseColor("#1C2B4D")
                canvas.drawCircle(cx + radius * 0.32f, cy - radius * 0.22f, radius * 0.56f, iconPaint)
            }
            cond == "rain" || cond == "drizzle" || cond == "showers" || cond == "sleet" -> {
                iconPaint.color = Color.parseColor("#D1D1D6")
                canvas.drawCircle(cx, cy - radius * 0.15f, radius * 0.48f, iconPaint)
                canvas.drawCircle(cx - radius * 0.36f, cy - radius * 0.05f, radius * 0.36f, iconPaint)
                canvas.drawCircle(cx + radius * 0.36f, cy - radius * 0.05f, radius * 0.36f, iconPaint)
                iconPaint.color = Color.parseColor("#64D2FF")
                iconPaint.strokeWidth = 2.4f
                iconPaint.strokeCap = Paint.Cap.ROUND
                canvas.drawLine(cx - radius * 0.20f, cy + radius * 0.38f, cx - radius * 0.32f, cy + radius * 0.72f, iconPaint)
                canvas.drawLine(cx + radius * 0.18f, cy + radius * 0.38f, cx + radius * 0.06f, cy + radius * 0.72f, iconPaint)
            }
            cond == "thunder" || cond == "squall" || cond == "tornado" -> {
                iconPaint.color = Color.parseColor("#8E8E93")
                canvas.drawCircle(cx, cy - radius * 0.15f, radius * 0.50f, iconPaint)
                iconPaint.color = Color.parseColor("#FFD60A")
                val bolt = Path().apply {
                    moveTo(cx + 2f, cy + 2f)
                    lineTo(cx - 5f, cy + radius * 0.50f)
                    lineTo(cx + 2f, cy + radius * 0.50f)
                    lineTo(cx - 3f, cy + radius * 0.92f)
                }
                iconPaint.style = Paint.Style.STROKE
                iconPaint.strokeWidth = 2.6f
                canvas.drawPath(bolt, iconPaint)
            }
            cond == "dust" || cond == "sand" -> {
                iconPaint.color = Color.parseColor("#FF9F0A")
                iconPaint.strokeWidth = 2.3f
                iconPaint.strokeCap = Paint.Cap.ROUND
                canvas.drawLine(cx - radius * 0.6f, cy - radius * 0.25f, cx + radius * 0.6f, cy - radius * 0.25f, iconPaint)
                canvas.drawLine(cx - radius * 0.45f, cy + radius * 0.15f, cx + radius * 0.55f, cy + radius * 0.15f, iconPaint)
                canvas.drawLine(cx - radius * 0.55f, cy + radius * 0.55f, cx + radius * 0.35f, cy + radius * 0.55f, iconPaint)
            }
            cond == "smoke" || cond == "fog" || cond == "mist" || cond == "haze" -> {
                iconPaint.color = Color.parseColor("#E5E5EA")
                iconPaint.strokeWidth = 2.3f
                iconPaint.strokeCap = Paint.Cap.ROUND
                canvas.drawLine(cx - radius * 0.65f, cy - radius * 0.28f, cx + radius * 0.65f, cy - radius * 0.28f, iconPaint)
                canvas.drawLine(cx - radius * 0.50f, cy + radius * 0.10f, cx + radius * 0.60f, cy + radius * 0.10f, iconPaint)
                canvas.drawLine(cx - radius * 0.60f, cy + radius * 0.48f, cx + radius * 0.45f, cy + radius * 0.48f, iconPaint)
            }
            else -> {
                iconPaint.color = Color.WHITE
                canvas.drawCircle(cx, cy - radius * 0.05f, radius * 0.52f, iconPaint)
                canvas.drawCircle(cx - radius * 0.38f, cy + radius * 0.08f, radius * 0.38f, iconPaint)
                canvas.drawCircle(cx + radius * 0.38f, cy + radius * 0.08f, radius * 0.38f, iconPaint)
            }
        }
    }

    private fun drawBoldAlignedReadout(canvas: Canvas, w: Float, h: Float) {
        val cond = activeWeatherCondition()
        val golden = isGoldenHourActive()

        val pillRect = when (notchStyle) {
            2 -> RectF(0f, 0f, (w - minOf(h, 96f) - 14f).coerceAtLeast(h), h)
            3 -> {
                val capW = w * 0.84f
                RectF((w - capW) / 2f, 0f, (w + capW) / 2f, h)
            }
            else -> RectF(0f, 0f, w, h)
        }

        val fontSize = (pillRect.height() * 0.42f).coerceIn(24f, 38f)
        tempPaint.textSize = fontSize
        badgePaint.textSize = fontSize * 0.78f
        badgePaint.color = when {
            cond == "sunny" || cond == "partly_cloudy" -> Color.WHITE
            cond == "golden_hour" || golden -> Color.parseColor("#FFD60A")
            cond == "night_clear" -> Color.parseColor("#BF5AF2")
            cond == "rain" || cond == "drizzle" || cond == "showers" || cond == "sleet" || cond == "thunder" -> Color.parseColor("#64D2FF")
            cond == "dust" || cond == "sand" -> Color.parseColor("#FFD60A")
            else -> Color.parseColor("#E5E5EA")
        }

        val padX = (pillRect.width() * 0.065f).coerceIn(14f, 28f)
        val iconR = (pillRect.height() * 0.24f).coerceIn(11f, 18f)
        val iconCx = pillRect.left + padX + iconR
        drawWeatherMiniIcon(canvas, iconCx, pillRect.centerY(), iconR, cond, golden)

        val fm = tempPaint.fontMetrics
        val baselineY = pillRect.centerY() - (fm.ascent + fm.descent) / 2f

        canvas.drawText(formatTemp(snapshot.tempC), iconCx + iconR + 10f, baselineY, tempPaint)

        val badgeText = when (cond) {
            "golden_hour" -> "GOLD"
            "sunny" -> "SUNNY"
            "partly_cloudy" -> "PARTLY"
            "night_clear" -> "NIGHT"
            "clouds", "overcast" -> "CLOUDY"
            "thunder", "squall", "tornado" -> "STORM"
            "drizzle" -> "DRZL"
            "showers" -> "SHWR"
            "sleet" -> "SLEET"
            "mist" -> "MIST"
            "sand" -> "SAND"
            else -> cond.uppercase().take(6)
        }
        canvas.drawText(badgeText, pillRect.right - padX, baselineY, badgePaint)
    }

    private fun drawFullIosWeatherCard(canvas: Canvas, w: Float, h: Float) {
        val cond = activeWeatherCondition()
        val golden = isGoldenHourActive()

        val cityPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 30f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(4f, 0f, 1f, Color.parseColor("#66000000"))
        }
        val condPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (golden || cond == "sunny" || cond == "golden_hour") Color.parseColor("#FFD60A") else Color.parseColor("#E5E5EA")
            textSize = 21f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val bigTempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 54f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.RIGHT
            setShadowLayer(4f, 0f, 1f, Color.parseColor("#66000000"))
        }
        val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E5E5EA")
            textSize = 18f
        }
        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#33FFFFFF")
            strokeWidth = 2f
        }

        val pad = 32f
        canvas.drawText(snapshot.areaAndCity, pad, 54f, cityPaint)
        val prettyCond = when (cond) {
            "golden_hour" -> "Golden Hour"
            "partly_cloudy" -> "Partly Cloudy (${snapshot.cloudCoverPct}%)"
            "night_clear" -> "Clear Night"
            "clouds" -> "Cloudy (${snapshot.cloudCoverPct}%)"
            "overcast" -> "Overcast (${snapshot.cloudCoverPct}%)"
            else -> cond.replace("_", " ").replaceFirstChar { it.uppercase() }
        }
        canvas.drawText(prettyCond, pad, 84f, condPaint)
        canvas.drawText(formatTemp(snapshot.tempC), w - pad, 76f, bigTempPaint)

        val hlText = "H:${formatTemp(snapshot.highC)}  L:${formatTemp(snapshot.lowC)}  •  Feels ${formatTemp(snapshot.feelsLikeC)}  •  Rain ${snapshot.precipChance}%"
        canvas.drawText(hlText, pad, 118f, metaPaint)

        val aqiColor = when {
            snapshot.aqiUs <= 50 -> Color.parseColor("#30D158")
            snapshot.aqiUs <= 100 -> Color.parseColor("#FFD60A")
            snapshot.aqiUs <= 150 -> Color.parseColor("#FF9F0A")
            else -> Color.parseColor("#FF453A")
        }
        val aqiPaint = Paint(metaPaint).apply {
            color = aqiColor
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val aqiLabel = "AQI ${snapshot.aqiUs}"
        canvas.drawText(aqiLabel, pad, 146f, aqiPaint)
        val aqiWidth = aqiPaint.measureText(aqiLabel)
        val envRest = "  •  Humidity ${snapshot.humidity}%  •  Wind ${snapshot.windKmh.toInt()} km/h  •  UV ${snapshot.uvIndex.toInt()}"
        canvas.drawText(envRest, pad + aqiWidth, 146f, metaPaint)

        val arcY = 186f
        val arcLeft = pad + 56f
        val arcRight = w - pad - 56f
        val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#44FFFFFF")
            style = Paint.Style.STROKE
            strokeWidth = 3f
            strokeCap = Paint.Cap.ROUND
        }
        val arcRect = RectF(arcLeft, arcY - 22f, arcRight, arcY + 22f)
        canvas.drawArc(arcRect, 180f, 180f, false, arcPaint)

        val prog = snapshot.dayProgress.coerceIn(0f, 1f)
        val angleRad = Math.toRadians((180.0 + prog * 180.0))
        val sunDotX = arcRect.centerX() + (cos(angleRad) * (arcRect.width() / 2f)).toFloat()
        val sunDotY = arcRect.centerY() + (sin(angleRad) * (arcRect.height() / 2f)).toFloat()
        val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (snapshot.isDay) Color.parseColor("#FFD60A") else Color.parseColor("#BF5AF2")
        }
        canvas.drawCircle(sunDotX, sunDotY, 7f, orbPaint)

        val sunTimePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#D1D1D6")
            textSize = 15.5f
        }
        canvas.drawText("↑${snapshot.sunriseTimeLabel}", pad, arcY + 4f, sunTimePaint)
        sunTimePaint.textAlign = Paint.Align.RIGHT
        canvas.drawText("↓${snapshot.sunsetTimeLabel}", w - pad, arcY + 4f, sunTimePaint)

        val divY = 204f
        canvas.drawLine(pad, divY, w - pad, divY, dividerPaint)

        val slots = snapshot.hourly
        if (slots.isNotEmpty()) {
            val colWidth = (w - pad * 2f) / slots.size
            val hrPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#D1D1D6")
                textSize = 18f
                textAlign = Paint.Align.CENTER
            }
            val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 16.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            val slotTempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 21f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }

            slots.forEachIndexed { idx, slot ->
                val cx = pad + colWidth * idx + (colWidth / 2f)
                canvas.drawText(slot.hourLabel, cx, divY + 30f, hrPaint)
                val shortCond = when (slot.condition) {
                    "sunny" -> "SUN"
                    "partly_cloudy" -> "PCLD"
                    "night_clear" -> "MOON"
                    "clouds", "overcast" -> "CLD"
                    "rain", "drizzle", "showers", "sleet" -> "${slot.precipProb}%"
                    "snow", "hail" -> "SNOW"
                    "thunder", "squall", "tornado" -> "STRM"
                    "dust", "sand" -> "DUST"
                    "smoke" -> "SMK"
                    else -> "FOG"
                }
                iconPaint.color = when (slot.condition) {
                    "sunny", "partly_cloudy", "golden_hour" -> Color.parseColor("#FFD60A")
                    "night_clear" -> Color.parseColor("#BF5AF2")
                    "dust", "sand" -> Color.parseColor("#FF9F0A")
                    else -> Color.parseColor("#64D2FF")
                }
                canvas.drawText(shortCond, cx, divY + 58f, iconPaint)
                canvas.drawText(formatTemp(slot.tempC), cx, divY + 88f, slotTempPaint)
            }
        }
    }

    private fun drawLushCloud(canvas: Canvas, cx: Float, cy: Float, scale: Float, warmRim: Boolean, brightSunny: Boolean = false) {
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = when {
                brightSunny -> Color.parseColor("#88B8E0FA")
                warmRim -> Color.parseColor("#AA6E4226")
                else -> Color.parseColor("#AA424C5C")
            }
        }
        val midPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = when {
                brightSunny -> Color.parseColor("#F0F4FAFF")
                warmRim -> Color.parseColor("#E6BA8456")
                else -> Color.parseColor("#E698A7BA")
            }
        }
        val topRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (warmRim && !brightSunny) Color.parseColor("#FFFFE8B3") else Color.parseColor("#FFFFFFFF")
        }

        canvas.drawCircle(cx, cy + 4.5f * scale, 15f * scale, shadowPaint)
        canvas.drawCircle(cx - 12f * scale, cy + 5.5f * scale, 11f * scale, shadowPaint)
        canvas.drawCircle(cx + 12f * scale, cy + 5.5f * scale, 12f * scale, shadowPaint)

        canvas.drawCircle(cx, cy + 1.5f * scale, 14f * scale, midPaint)
        canvas.drawCircle(cx - 11f * scale, cy + 3f * scale, 10f * scale, midPaint)
        canvas.drawCircle(cx + 11f * scale, cy + 3f * scale, 11f * scale, midPaint)
        canvas.drawCircle(cx - 5f * scale, cy - 3f * scale, 10.5f * scale, midPaint)
        canvas.drawCircle(cx + 6f * scale, cy - 2.5f * scale, 9.5f * scale, midPaint)

        canvas.drawCircle(cx - 4f * scale, cy - 4f * scale, 9.5f * scale, topRimPaint)
        canvas.drawCircle(cx + 5.5f * scale, cy - 3f * scale, 8.5f * scale, topRimPaint)
    }

    private fun updateCloudsMotion() {
        val cond = activeWeatherCondition()
        val warm = isGoldenHourActive() || cond == "partly_cloudy" || cond == "golden_hour"
        if (driftingClouds.isEmpty()) {
            rebuildCloudDeck(cond, warm)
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

    private fun updateSmokeAndDustMotion() {
        smokePlumes.forEach { plume ->
            plume.yRatio -= plume.riseSpeed
            plume.xRatio += plume.driftSpeed + sin(animPhase * 1.4f + plume.phase).toFloat() * 0.0008f
            if (plume.yRatio < -0.20f) {
                plume.yRatio = 1.15f
                plume.xRatio = 0.10f + Random.nextFloat() * 0.80f
            }
            if (plume.xRatio < -0.15f) plume.xRatio = 1.15f
            if (plume.xRatio > 1.15f) plume.xRatio = -0.15f
        }

        dustStreaks.forEach { streak ->
            streak.xRatio += streak.speed
            if (streak.xRatio > 1.25f) {
                streak.xRatio = -0.25f
            }
        }
    }

    private fun drawRealFogOrMist(canvas: Canvas, rect: RectF, isMist: Boolean, isHaze: Boolean) {
        val baseRgb = when {
            isHaze -> Triple(229, 229, 234)
            isMist -> Triple(210, 225, 240)
            else -> Triple(220, 226, 234)
        }
        val baseAlpha = if (isMist) 95 else 135
        val fogPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        for (layer in 0 until 3) {
            val shiftX = sin(animPhase * (0.45f + layer * 0.18f) + layer * 1.7f) * (rect.width() * 0.22f)
            val cy = rect.top + rect.height() * (0.28f + layer * 0.22f)
            val rx = rect.width() * (0.48f + layer * 0.08f)
            val ry = rect.height() * 0.34f
            val bankRect = RectF(
                rect.centerX() + shiftX - rx,
                cy - ry,
                rect.centerX() + shiftX + rx,
                cy + ry
            )
            fogPaint.shader = RadialGradient(
                bankRect.centerX(),
                bankRect.centerY(),
                rx,
                intArrayOf(
                    Color.argb(baseAlpha, baseRgb.first, baseRgb.second, baseRgb.third),
                    Color.argb((baseAlpha * 0.45f).toInt(), baseRgb.first, baseRgb.second, baseRgb.third),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawOval(bankRect, fogPaint)
        }
        fogPaint.shader = null
    }

    private fun drawRealSmoke(canvas: Canvas, rect: RectF) {
        val smokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        smokePlumes.forEach { plume ->
            val cx = rect.left + rect.width() * plume.xRatio
            val cy = rect.top + rect.height() * plume.yRatio
            val swirlR = plume.radius * (0.85f + 0.25f * sin(animPhase * 2.0f + plume.phase).toFloat())
            val alpha = ((1.0f - abs(plume.yRatio - 0.5f) * 1.3f).coerceIn(0.18f, 0.72f) * 155f).toInt()

            smokePaint.shader = RadialGradient(
                cx,
                cy,
                swirlR,
                intArrayOf(
                    Color.argb(alpha, 128, 128, 134),
                    Color.argb((alpha * 0.5f).toInt(), 90, 90, 96),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, swirlR, smokePaint)
        }
        smokePaint.shader = null
    }

    private fun drawRealDustOrSand(canvas: Canvas, rect: RectF, isSand: Boolean) {
        val rgb = if (isSand) Triple(224, 152, 58) else Triple(235, 178, 92)
        val streakPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }

        dustStreaks.forEach { streak ->
            val startX = rect.left + rect.width() * streak.xRatio
            val endX = startX + rect.width() * streak.lengthRatio
            val baseY = rect.top + rect.height() * streak.yRatio + sin(animPhase * 2.5f + streak.yRatio * 10f).toFloat() * 3.5f

            streakPaint.strokeWidth = if (isSand) 2.6f else 2.0f
            streakPaint.shader = LinearGradient(
                startX,
                baseY,
                endX,
                baseY,
                intArrayOf(
                    Color.TRANSPARENT,
                    Color.argb(streak.alpha, rgb.first, rgb.second, rgb.third),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawLine(startX, baseY, endX, baseY, streakPaint)
        }
        streakPaint.shader = null

        weatherParticlePaint.style = Paint.Style.FILL
        particles.forEach { p ->
            val dx = ((p.x + animPhase * 38f) % rect.width().coerceAtLeast(1f))
            val dy = p.y + sin(animPhase * 3.2f + p.swaySeed).toFloat() * 2.8f
            val pAlpha = (115 + p.depth * 115).toInt().coerceIn(70, 235)
            weatherParticlePaint.color = Color.argb(pAlpha, rgb.first, rgb.second, rgb.third)
            canvas.drawCircle(rect.left + dx, dy, 1.3f + p.depth * 1.7f, weatherParticlePaint)
        }
    }

    private fun drawFlowingWind(canvas: Canvas, rect: RectF) {
        val leftX = rect.left + rect.width() * 0.20f
        val rightX = rect.left + rect.width() * 0.80f
        val spanW = (rightX - leftX).coerceAtLeast(40f)

        windRibbons.forEach { ribbon ->
            val baseY = rect.top + rect.height() * ribbon.yRatio
            val ribbonPath = Path()
            val steps = 24
            for (i in 0..steps) {
                val t = i.toFloat() / steps
                val px = leftX + t * spanW
                val wave = sin((t * Math.PI * 2.2) - ribbon.phaseOffset).toFloat() * ribbon.amp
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
                    Color.argb(ribbon.alpha, 196, 236, 255),
                    Color.argb(ribbon.alpha, 255, 255, 255),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.30f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
            windRibbonPaint.strokeWidth = ribbon.strokeW
            canvas.drawPath(ribbonPath, windRibbonPaint)
        }
        windRibbonPaint.shader = null
    }

    private fun drawSunnySun(canvas: Canvas, sx: Float, sy: Float, radius: Float) {
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                sx,
                sy,
                radius * 2.4f,
                intArrayOf(
                    Color.parseColor("#FFFFFBE0"),
                    Color.parseColor("#EEFFE047"),
                    Color.parseColor("#66FFD60A"),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.38f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(sx, sy, radius * 2.4f, haloPaint)

        val rayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#88FFF3B0")
            strokeWidth = 2.2f
            strokeCap = Paint.Cap.ROUND
        }
        for (i in 0 until 8) {
            val angle = animPhase * 0.45f + (i * Math.PI / 4.0)
            val x1 = sx + (cos(angle) * (radius * 0.75f)).toFloat()
            val y1 = sy + (sin(angle) * (radius * 0.75f)).toFloat()
            val x2 = sx + (cos(angle) * (radius * 1.55f)).toFloat()
            val y2 = sy + (sin(angle) * (radius * 1.55f)).toFloat()
            canvas.drawLine(x1, y1, x2, y2, rayPaint)
        }
    }

    private fun drawGoldenHourScene(canvas: Canvas, rect: RectF) {
        val sunX = rect.left + rect.width() * 0.28f + sin(animPhase * 0.3f) * 6f
        val sunY = rect.bottom - 2f

        val haloRadius = rect.height() * 0.85f
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                sunX,
                sunY,
                haloRadius,
                intArrayOf(
                    Color.parseColor("#FFFFF0B8"),
                    Color.parseColor("#CCFFD60A"),
                    Color.parseColor("#66FF9500"),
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
            drawLushCloud(canvas, cx, cy, c.scale * 0.95f, warmRim = true)
        }
    }

    private fun drawWeatherLayer(canvas: Canvas, rect: RectF) {
        val cond = activeWeatherCondition()
        val golden = isGoldenHourActive()

        val leftZoneX = rect.left + rect.width() * 0.28f
        val rightZoneX = rect.left + rect.width() * 0.72f
        val midY = rect.centerY()

        if (cond == "golden_hour") {
            drawGoldenHourScene(canvas, rect)
            return
        }

        when (cond) {
            "sunny" -> {
                val pulse = 1.0f + 0.06f * sin(animPhase * 1.4f)
                drawSunnySun(canvas, leftZoneX, midY, rect.height() * 0.36f * pulse)
                driftingClouds.forEach { c ->
                    val cx = rect.left + rect.width() * c.xRatio
                    val cy = rect.top + rect.height() * c.yRatio
                    drawLushCloud(canvas, cx, cy, c.scale, warmRim = false, brightSunny = true)
                }
            }
            "partly_cloudy" -> {
                drawSunnySun(canvas, leftZoneX - 4f, midY - 3f, rect.height() * 0.32f)
                driftingClouds.forEach { c ->
                    val cx = rect.left + rect.width() * c.xRatio
                    val cy = rect.top + rect.height() * c.yRatio
                    drawLushCloud(canvas, cx, cy, c.scale, warmRim = false, brightSunny = true)
                }
            }
            "night_clear" -> {
                val moonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFF5F5F7") }
                val cutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
                val r = rect.height() * 0.26f
                canvas.drawCircle(leftZoneX, midY, r, moonPaint)
                canvas.drawCircle(leftZoneX + r * 0.45f, midY - r * 0.25f, r * 0.85f, cutPaint)

                val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
                val alpha1 = (140 + 115 * sin(animPhase * 2.2f)).toInt().coerceIn(60, 255)
                val alpha2 = (140 + 115 * cos(animPhase * 1.8f)).toInt().coerceIn(60, 255)
                starPaint.alpha = alpha1
                canvas.drawCircle(rightZoneX - 12f, midY - 8f, 2.2f, starPaint)
                starPaint.alpha = alpha2
                canvas.drawCircle(rightZoneX + 14f, midY + 7f, 1.8f, starPaint)
            }
            "clouds", "overcast" -> {
                driftingClouds.forEach { c ->
                    val cx = rect.left + rect.width() * c.xRatio
                    val cy = rect.top + rect.height() * c.yRatio
                    drawLushCloud(canvas, cx, cy, c.scale, warmRim = golden)
                }
            }
            "rain", "drizzle", "showers", "sleet" -> {
                driftingClouds.take(3).forEach { c ->
                    val cx = rect.left + rect.width() * c.xRatio
                    val cy = rect.top + rect.height() * 0.30f
                    drawLushCloud(canvas, cx, cy, c.scale * 0.82f, warmRim = false)
                }
                weatherParticlePaint.strokeCap = Paint.Cap.ROUND
                particles.forEach { p ->
                    val alpha = if (p.depth > 0.6f) 240 else 145
                    weatherParticlePaint.color = Color.argb(alpha, 100, 210, 255)
                    weatherParticlePaint.strokeWidth = when (cond) {
                        "rain", "showers" -> 1.6f + p.depth * 1.3f
                        else -> 1.1f + p.depth * 0.7f
                    }
                    val len = when (cond) {
                        "rain", "showers" -> 7f + p.depth * 6f
                        else -> 5f + p.depth * 4f
                    }
                    canvas.drawLine(p.x, p.y, p.x - len * 0.25f, p.y + len, weatherParticlePaint)
                }
            }
            "snow", "hail" -> {
                driftingClouds.take(3).forEach { c ->
                    val cx = rect.left + rect.width() * c.xRatio
                    val cy = rect.top + rect.height() * 0.30f
                    drawLushCloud(canvas, cx, cy, c.scale * 0.80f, warmRim = false)
                }
                weatherParticlePaint.style = Paint.Style.FILL
                particles.forEach { p ->
                    val alpha = if (p.depth > 0.6f) 245 else 155
                    if (cond == "hail") {
                        weatherParticlePaint.color = Color.argb(alpha, 191, 232, 255)
                        canvas.drawCircle(p.x, p.y, 1.8f + p.depth * 1.5f, weatherParticlePaint)
                    } else {
                        weatherParticlePaint.color = Color.argb(alpha, 255, 255, 255)
                        canvas.drawCircle(p.x, p.y, 1.3f + p.depth * 1.5f, weatherParticlePaint)
                    }
                }
            }
            "thunder", "squall", "tornado" -> {
                driftingClouds.take(3).forEach { c ->
                    val cx = rect.left + rect.width() * c.xRatio
                    val cy = rect.top + rect.height() * 0.36f
                    drawLushCloud(canvas, cx, cy, c.scale * 0.90f, warmRim = false)
                }
                if (cond == "squall" || cond == "tornado") {
                    drawFlowingWind(canvas, rect)
                }
                if (cond == "thunder" && Random.nextInt(22) == 1) {
                    val boltX = if (Random.nextBoolean()) leftZoneX else rightZoneX
                    val boltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.parseColor("#FFD60A")
                        strokeWidth = 3.2f
                        style = Paint.Style.STROKE
                        strokeCap = Paint.Cap.ROUND
                    }
                    val path = Path().apply {
                        moveTo(boltX + 4f, rect.top + 6f)
                        lineTo(boltX - 5f, midY)
                        lineTo(boltX + 6f, midY + 2f)
                        lineTo(boltX - 5f, rect.bottom - 5f)
                    }
                    canvas.drawPath(path, boltPaint)
                }
            }
            "smoke" -> drawRealSmoke(canvas, rect)
            "dust", "sand" -> drawRealDustOrSand(canvas, rect, isSand = cond == "sand")
            "fog", "mist", "haze" -> drawRealFogOrMist(canvas, rect, isMist = cond == "mist", isHaze = cond == "haze")
            "windy" -> drawFlowingWind(canvas, rect)
        }
    }

    private fun updateNaturalParticles() {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return

        val cond = activeWeatherCondition()
        val targetCount = if (isExpanded) 38 else 22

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
                    val slowFall = 0.35f + p.depth * 0.55f
                    p.y += slowFall
                    p.x += sin(animPhase + p.swaySeed) * 0.35f
                }
                "hail", "sleet" -> {
                    val hailFall = 1.6f + p.depth * 1.2f
                    p.y += hailFall
                    p.x -= 0.25f
                }
                "drizzle" -> {
                    val drizzleFall = 0.85f + p.depth * 0.75f
                    p.y += drizzleFall
                    p.x -= 0.2f
                }
                "windy", "squall", "tornado", "dust", "sand" -> {
                    p.x += 1.5f + p.depth * 1.3f
                }
                else -> {
                    val rainFall = 1.25f + p.depth * 1.05f
                    p.y += rainFall
                    p.x -= 0.32f
                }
            }

            if (p.y > h) {
                p.y = 0f
                p.x = Random.nextFloat() * w
            }
            if (p.x < 0f) p.x = w.toFloat()
            if (p.x > w) p.x = 0f
        }
    }

    data class Particle(var x: Float, var y: Float, val depth: Float, val swaySeed: Float)
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED) {
            val prefs = context.getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
            if (prefs.getBoolean("overlay_enabled", false)) {
                val serviceIntent = Intent(context, NotchOverlayService::class.java).apply {
                    action = NotchOverlayService.ACTION_FORCE_LIVE_SYNC
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(serviceIntent)
                } else {
                    context.startService(serviceIntent)
                }
            }
        }
    }
}
