package com.tenzo.notch

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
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
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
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
    val aqiUs: Int,
    val isDay: Boolean,
    val isGoldenHour: Boolean,
    val hourly: List<HourlySlot>
)

class NotchOverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private var overlayView: AnimatedNotchWeatherView? = null
    private var windowParams: WindowManager.LayoutParams? = null
    private val scope = CoroutineScope(Dispatchers.Main + Job())

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            updateWindowPosition()
            overlayView?.loadPrefsAndUpdate()
            if (intent?.action == "com.tenzo.notch.REFRESH_WEATHER") {
                fetchLiveGpsWeather()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createForegroundNotification()

        val filter = IntentFilter().apply {
            addAction("com.tenzo.notch.UPDATE_CONFIG")
            addAction("com.tenzo.notch.REFRESH_WEATHER")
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
        startWeatherEngine()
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
                windowManager.updateViewLayout(view, params)
            }
        }
    }

    private fun createForegroundNotification(): Notification {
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
        return NotificationCompat.Builder(this, channelId)
            .setContentTitle("Tenzo Weather Island")
            .setContentText("Live GPS weather & animated notch active")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .build()
    }

    private fun startWeatherEngine() {
        scope.launch {
            while (isActive) {
                fetchLiveGpsWeather()
                delay(600_000)
            }
        }
    }

    private fun fetchLiveGpsWeather() {
        scope.launch(Dispatchers.IO) {
            try {
                val coords = resolveFreshDeviceCoordinates()
                if (coords == null) {
                    withContext(Dispatchers.Main) {
                        overlayView?.setStatusNote("Enable GPS / Location Permission")
                    }
                    return@launch
                }

                val lat = coords.first
                val lon = coords.second
                val areaCityName = resolveExactAreaAndCity(lat, lon)

                getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
                    .edit()
                    .putString("detected_location_label", areaCityName)
                    .apply()

                val weatherUrl =
                    "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                        "&current=temperature_2m,relative_humidity_2m,apparent_temperature,is_day,weather_code,wind_speed_10m,uv_index" +
                        "&hourly=temperature_2m,weather_code,precipitation_probability" +
                        "&daily=temperature_2m_max,temperature_2m_min,sunrise,sunset,precipitation_probability_max" +
                        "&timezone=auto&forecast_days=2"

                val conn = (URL(weatherUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 8000
                }
                val root = JSONObject(conn.inputStream.bufferedReader().readText())

                var aqiUs = 42
                try {
                    val aqiUrl = "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=$lat&longitude=$lon&current=us_aqi"
                    val aqiConn = (URL(aqiUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 4000
                        readTimeout = 4000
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

                val daily = root.getJSONObject("daily")
                val highC = daily.getJSONArray("temperature_2m_max").getDouble(0)
                val lowC = daily.getJSONArray("temperature_2m_min").getDouble(0)
                val sunriseIso = daily.getJSONArray("sunrise").getString(0)
                val sunsetIso = daily.getJSONArray("sunset").getString(0)
                val precipChance = daily.getJSONArray("precipitation_probability_max").optInt(0, 0)
                val golden = checkIsGoldenHour(sunriseIso, sunsetIso)

                val hourlyObj = root.getJSONObject("hourly")
                val timesArr = hourlyObj.getJSONArray("time")
                val tempsArr = hourlyObj.getJSONArray("temperature_2m")
                val codesArr = hourlyObj.getJSONArray("weather_code")
                val probArr = hourlyObj.optJSONArray("precipitation_probability")

                val currentHourPrefix = SimpleDateFormat("yyyy-MM-dd'T'HH", Locale.US).format(Date())
                var startIdx = 0
                for (i in 0 until timesArr.length()) {
                    if (timesArr.getString(i).startsWith(currentHourPrefix)) {
                        startIdx = i
                        break
                    }
                }

                val slots = ArrayList<HourlySlot>()
                for (offset in 0 until 6) {
                    val idx = (startIdx + offset).coerceAtMost(timesArr.length() - 1)
                    val timeStr = timesArr.getString(idx)
                    val hrLabel = if (offset == 0) "Now" else timeStr.substringAfter("T").take(5)
                    slots.add(
                        HourlySlot(
                            hourLabel = hrLabel,
                            tempC = tempsArr.getDouble(idx),
                            condition = mapWmoCode(codesArr.getInt(idx), isDay),
                            precipProb = probArr?.optInt(idx, 0) ?: 0
                        )
                    )
                }

                val snapshot = WeatherSnapshot(
                    areaAndCity = areaCityName,
                    condition = mapWmoCode(code, isDay),
                    tempC = tempC,
                    feelsLikeC = feelsC,
                    highC = highC,
                    lowC = lowC,
                    humidity = humidity,
                    windKmh = windKmh,
                    uvIndex = uvIndex,
                    precipChance = precipChance,
                    aqiUs = aqiUs,
                    isDay = isDay,
                    isGoldenHour = golden,
                    hourly = slots
                )

                withContext(Dispatchers.Main) {
                    overlayView?.applyWeatherSnapshot(snapshot)
                }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    overlayView?.setStatusNote("Network Retry Pending")
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun resolveFreshDeviceCoordinates(): Pair<Double, Double>? {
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

        val isStale = bestLast == null || (System.currentTimeMillis() - bestLast.time) > 300_000L
        if (isStale) {
            val fresh = withContext(Dispatchers.Main) {
                withTimeoutOrNull(6000L) {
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
            val windowMs = 35 * 60 * 1000L
            abs(now - sr) <= windowMs || abs(now - ss) <= windowMs
        } catch (_: Exception) {
            false
        }
    }

    private fun mapWmoCode(code: Int, isDay: Boolean): String {
        return when (code) {
            0 -> if (isDay) "sunny" else "night_clear"
            1, 2 -> "partly_cloudy"
            3 -> "clouds"
            45, 48 -> "fog"
            51, 53, 55, 56, 57 -> "drizzle"
            61, 63, 65, 66, 67, 80, 81, 82 -> "rain"
            71, 73, 75, 77, 85, 86 -> "snow"
            95, 96, 99 -> "thunder"
            else -> "clouds"
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        unregisterReceiver(receiver)
        scope.cancel()
        overlayView?.let { windowManager.removeView(it) }
    }
}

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

class AnimatedNotchWeatherView(context: Context) : View(context) {

    private val prefs = context.getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
    private var notchStyle = 0
    private var notchWidth = 560f
    private var notchHeight = 108f
    private var isExpanded = false
    private var statusNote: String? = null

    private val oledBlackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.FILL
    }
    private val earpieceSlotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#111114")
        style = Paint.Style.FILL
    }
    private val subtleBezelBlendPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#24FFFFFF")
        style = Paint.Style.STROKE
        strokeWidth = 1.2f
    }
    private val weatherParticlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val windRibbonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val tempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setShadowLayer(7f, 0f, 2f, Color.BLACK)
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.RIGHT
        setShadowLayer(7f, 0f, 2f, Color.BLACK)
    }

    private val particles = ArrayList<Particle>()
    private val driftingClouds = ArrayList<DriftingCloud>()
    private val windRibbons = ArrayList<WindRibbon>()
    private val clipPath = Path()
    private var animPhase = 0f
    private var lightningFlashAlpha = 0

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
        aqiUs = 42,
        isDay = true,
        isGoldenHour = false,
        hourly = listOf(
            HourlySlot("Now", 25.0, "sunny", 10),
            HourlySlot("+1h", 26.0, "sunny", 10),
            HourlySlot("+2h", 25.0, "partly_cloudy", 15),
            HourlySlot("+3h", 23.0, "clouds", 20),
            HourlySlot("+4h", 21.0, "night_clear", 5),
            HourlySlot("+5h", 19.0, "night_clear", 5)
        )
    )

    init {
        initWindRibbons()
        loadPrefsAndUpdate()
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 16
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                animPhase += 0.016f
                if (animPhase > 628f) animPhase = 0f
                updateCloudsMotion()
                updateWindRibbons()
                updateNaturalParticles()
                invalidate()
            }
            start()
        }
    }

    private fun initWindRibbons() {
        windRibbons.clear()
        windRibbons.add(WindRibbon(0.0f, 0.28f, 5.0f, 0.018f, 190, 2.5f))
        windRibbons.add(WindRibbon(1.7f, 0.50f, 6.5f, 0.022f, 230, 3.0f))
        windRibbons.add(WindRibbon(3.4f, 0.72f, 4.5f, 0.015f, 175, 2.3f))
        windRibbons.add(WindRibbon(4.9f, 0.38f, 5.5f, 0.020f, 200, 2.5f))
    }

    private fun rebuildCloudDeck(cond: String) {
        driftingClouds.clear()
        val storm = cond == "thunder"
        when (cond) {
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
            else -> {
                driftingClouds.add(DriftingCloud(0.15f, 0.42f, 0.96f, +1f, 0.0013f, false))
                driftingClouds.add(DriftingCloud(0.85f, 0.48f, 0.94f, -1f, 0.0012f, false))
            }
        }
    }

    fun loadPrefsAndUpdate() {
        val density = resources.displayMetrics.density
        notchStyle = prefs.getInt("notch_style", 0)
        notchWidth = prefs.getInt("notch_width", 220) * density
        notchHeight = prefs.getInt("notch_height", 42) * density
        particles.clear()
        rebuildCloudDeck(activeWeatherCondition())
        requestLayout()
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
            forced.isEmpty() -> snapshot.condition
            forced == "clear" -> "sunny"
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

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val density = resources.displayMetrics.density
        val w = if (isExpanded) maxOf(notchWidth * 1.72f, 356f * density) else notchWidth
        val h = if (isExpanded) maxOf(notchHeight * 4.7f, 194f * density) else notchHeight
        setMeasuredDimension(w.toInt(), h.toInt())
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN) {
            isExpanded = !isExpanded
            particles.clear()
            requestLayout()
            invalidate()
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
                val r = minOf(50f, h * 0.45f)
                clipPath.moveTo(0f, 0f)
                clipPath.lineTo(w, 0f)
                clipPath.lineTo(w, h - r)
                clipPath.quadTo(w, h, w - r, h)
                clipPath.lineTo(r, h)
                clipPath.quadTo(0f, h, 0f, h - r)
                clipPath.close()

                canvas.drawPath(clipPath, oledBlackPaint)
                drawIphoneEarpiece(canvas, w)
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
                val mainW = (w - orbSize - gap).coerceAtLeast(h)
                val mainRect = RectF(0f, 0f, mainW, h)
                val orbRect = RectF(mainW + gap, 0f, w, orbSize)

                canvas.drawRoundRect(mainRect, h / 2f, h / 2f, oledBlackPaint)
                canvas.drawRoundRect(orbRect, orbSize / 2f, orbSize / 2f, oledBlackPaint)

                clipPath.addRoundRect(mainRect, h / 2f, h / 2f, Path.Direction.CW)
                canvas.save()
                canvas.clipPath(clipPath)
                drawSeamlessAtmosphere(canvas, mainRect)
                drawWeatherLayer(canvas, mainRect)
                drawNaturalGlassFinish(canvas, mainRect, h / 2f, isClassicNotch = false)
                canvas.restore()
            }
            3 -> {
                val capW = if (isExpanded) w else w * 0.84f
                val capRect = RectF((w - capW) / 2f, 0f, (w + capW) / 2f, h)
                clipPath.addRoundRect(capRect, h / 2f, h / 2f, Path.Direction.CW)

                canvas.drawPath(clipPath, oledBlackPaint)
                canvas.save()
                canvas.clipPath(clipPath)
                drawSeamlessAtmosphere(canvas, capRect)
                drawWeatherLayer(canvas, capRect)
                drawNaturalGlassFinish(canvas, capRect, h / 2f, isClassicNotch = false)
                canvas.restore()
            }
            else -> {
                val r = if (isExpanded) 56f else h / 2f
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

        if (isExpanded) {
            drawFullIosWeatherCard(canvas, w, h)
        } else {
            drawBoldAlignedReadout(canvas, w, h)
        }
    }

    private fun drawSeamlessAtmosphere(canvas: Canvas, rect: RectF) {
        val cond = activeWeatherCondition()
        val golden = isGoldenHourActive()

        val centerGlow = when {
            golden -> Color.parseColor("#55FF9F0A")
            cond == "sunny" -> Color.parseColor("#3BFFD60A")
            cond == "partly_cloudy" -> Color.parseColor("#334A90E2")
            cond == "night_clear" -> Color.parseColor("#33223666")
            cond == "clouds" -> Color.parseColor("#383E4A5C")
            cond == "rain" || cond == "drizzle" -> Color.parseColor("#3D1E3A5F")
            cond == "thunder" -> Color.parseColor("#4D231942")
            cond == "snow" || cond == "hail" -> Color.parseColor("#38344E68")
            cond == "fog" || cond == "mist" || cond == "haze" -> Color.parseColor("#366C7582")
            cond == "smoke" -> Color.parseColor("#3D45474A")
            cond == "dust" -> Color.parseColor("#47A65E19")
            cond == "windy" -> Color.parseColor("#332B547E")
            else -> Color.parseColor("#2E2C3036")
        }

        val bgShader = RadialGradient(
            rect.centerX(),
            rect.centerY(),
            rect.width() * 0.55f,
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
            rect.top + rect.height() * 0.34f,
            intArrayOf(
                Color.parseColor("#1CFFFFFF"),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 1.0f),
            Shader.TileMode.CLAMP
        )
        val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = topSheen }
        if (isClassicNotch) {
            canvas.drawRect(rect.left, rect.top, rect.right, rect.top + rect.height() * 0.34f, sheenPaint)
        } else {
            canvas.drawRoundRect(rect, radius, radius, sheenPaint)
        }

        if (isExpanded) {
            canvas.drawRoundRect(rect, radius, radius, subtleBezelBlendPaint)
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

        val fontSize = (pillRect.height() * 0.46f).coerceIn(26f, 42f)
        tempPaint.textSize = fontSize
        badgePaint.textSize = fontSize * 0.88f
        badgePaint.color = when {
            golden || cond == "sunny" -> Color.parseColor("#FFD60A")
            cond == "partly_cloudy" -> Color.parseColor("#FFE60A")
            cond == "night_clear" -> Color.parseColor("#D084FF")
            cond == "clouds" -> Color.parseColor("#E5E5EA")
            cond == "rain" || cond == "drizzle" -> Color.parseColor("#64D2FF")
            cond == "thunder" -> Color.parseColor("#FFCC00")
            cond == "snow" || cond == "hail" -> Color.parseColor("#FFFFFF")
            cond == "fog" || cond == "mist" || cond == "haze" -> Color.parseColor("#D1D1D6")
            cond == "dust" || cond == "smoke" -> Color.parseColor("#FFB340")
            cond == "windy" -> Color.parseColor("#70D7FF")
            else -> Color.parseColor("#32D74B")
        }

        val padX = (pillRect.width() * 0.06f).coerceIn(14f, 28f)
        val fm = tempPaint.fontMetrics
        val baselineY = pillRect.centerY() - (fm.ascent + fm.descent) / 2f

        canvas.drawText(formatTemp(snapshot.tempC), pillRect.left + padX, baselineY, tempPaint)

        val badgeText = when (cond) {
            "golden_hour" -> "GOLD"
            "sunny" -> "SUNNY"
            "partly_cloudy" -> "PCLD"
            "night_clear" -> "NIGHT"
            "clouds" -> "CLOUD"
            "thunder" -> "STORM"
            "drizzle" -> "DRZL"
            "mist" -> "MIST"
            "windy" -> "WIND"
            else -> cond.uppercase().take(6)
        }
        canvas.drawText(badgeText, pillRect.right - padX, baselineY, badgePaint)
    }

    private fun drawFullIosWeatherCard(canvas: Canvas, w: Float, h: Float) {
        val cond = activeWeatherCondition()
        val golden = isGoldenHourActive()

        val cityPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 33f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(4f, 0f, 1.5f, Color.BLACK)
        }
        val condPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (golden || cond == "sunny") Color.parseColor("#FFD60A") else Color.parseColor("#8CE8FF")
            textSize = 24f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(4f, 0f, 1.5f, Color.BLACK)
        }
        val bigTempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 60f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.RIGHT
            setShadowLayer(5f, 0f, 2f, Color.BLACK)
        }
        val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E5E5EA")
            textSize = 20f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(3f, 0f, 1f, Color.BLACK)
        }
        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#38383A")
            strokeWidth = 2.2f
        }

        val pad = 34f
        val titleLabel = statusNote ?: snapshot.areaAndCity
        canvas.drawText(titleLabel, pad, 56f, cityPaint)
        val prettyCond = when (cond) {
            "golden_hour" -> "Golden Hour"
            "partly_cloudy" -> "Partly Cloudy"
            "night_clear" -> "Clear Night"
            "thunder" -> "Thunderstorm"
            else -> cond.replaceFirstChar { it.uppercase() }
        }
        val statusLine = if (golden && cond == "sunny") "Golden Hour • $prettyCond" else prettyCond
        canvas.drawText(statusLine, pad, 90f, condPaint)
        canvas.drawText(formatTemp(snapshot.tempC), w - pad, 82f, bigTempPaint)

        val hlText = "H:${formatTemp(snapshot.highC)}  L:${formatTemp(snapshot.lowC)}  •  Feels ${formatTemp(snapshot.feelsLikeC)}  •  Rain ${snapshot.precipChance}%"
        canvas.drawText(hlText, pad, 126f, metaPaint)

        val envText = "AQI ${snapshot.aqiUs}  •  Hum ${snapshot.humidity}%  •  Wind ${snapshot.windKmh.toInt()} km/h  •  UV ${snapshot.uvIndex.toInt()}"
        canvas.drawText(envText, pad, 156f, metaPaint)

        val divY = 180f
        canvas.drawLine(pad, divY, w - pad, divY, dividerPaint)

        val slots = snapshot.hourly
        if (slots.isNotEmpty()) {
            val colWidth = (w - pad * 2f) / slots.size
            val hrPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#D1D1D6")
                textSize = 20f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 18f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            val slotTempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 24f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }

            slots.forEachIndexed { idx, slot ->
                val cx = pad + colWidth * idx + (colWidth / 2f)
                canvas.drawText(slot.hourLabel, cx, divY + 34f, hrPaint)
                val shortCond = when (slot.condition) {
                    "sunny" -> "SUN"
                    "partly_cloudy" -> "PCLD"
                    "night_clear" -> "MOON"
                    "clouds" -> "CLD"
                    "rain", "drizzle" -> "${slot.precipProb}%"
                    "snow", "hail" -> "SNOW"
                    "thunder" -> "STRM"
                    else -> "FOG"
                }
                iconPaint.color = when (slot.condition) {
                    "sunny", "partly_cloudy" -> Color.parseColor("#FFD60A")
                    "night_clear" -> Color.parseColor("#D084FF")
                    else -> Color.parseColor("#64D2FF")
                }
                canvas.drawText(shortCond, cx, divY + 64f, iconPaint)
                canvas.drawText(formatTemp(slot.tempC), cx, divY + 96f, slotTempPaint)
            }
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
            color = if (stormTone) Color.parseColor("#CC2C3545") else Color.parseColor("#B84A5568")
        }
        val midPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (stormTone) Color.parseColor("#E65A6577") else Color.parseColor("#F0B8C4D4")
        }
        val topRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (stormTone) Color.parseColor("#CC9AA5B4") else Color.parseColor("#FFFFFF")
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

    private fun updateCloudsMotion() {
        val cond = activeWeatherCondition()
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
            weatherParticlePaint.color = Color.argb(200, 220, 245, 255)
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
                    Color.parseColor("#FFFFF7C2"),
                    Color.parseColor("#CCFFD60A"),
                    Color.parseColor("#44FF9F0A"),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.35f, 0.7f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(sx, sy, radius * 2.1f, haloPaint)

        val rayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#77FFE680")
            strokeWidth = 2.2f
            strokeCap = Paint.Cap.ROUND
        }
        for (i in 0 until 8) {
            val angle = animPhase * 0.5f + (i * Math.PI / 4.0)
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
                Color.parseColor("#55FF6B35"),
                Color.parseColor("#77FF9F0A"),
                Color.parseColor("#99FFD60A")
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
            drawLushCloud(canvas, cx, cy, c.scale * 0.95f, stormTone = false)
        }
    }

    private fun drawFogMistLayer(canvas: Canvas, rect: RectF, cond: String) {
        val baseMist = when (cond) {
            "smoke" -> Color.argb(125, 145, 148, 154)
            "mist" -> Color.argb(115, 198, 214, 226)
            else -> Color.argb(135, 212, 218, 226)
        }
        val drift1 = sin(animPhase * 0.65f) * (rect.width() * 0.14f)
        val drift2 = cos(animPhase * 0.45f + 1.2f) * (rect.width() * 0.16f)

        val band1 = LinearGradient(
            rect.left + drift1,
            rect.top,
            rect.right + drift1,
            rect.top + rect.height() * 0.65f,
            intArrayOf(Color.TRANSPARENT, baseMist, Color.argb(155, 235, 240, 245), Color.TRANSPARENT),
            floatArrayOf(0f, 0.35f, 0.7f, 1f),
            Shader.TileMode.CLAMP
        )
        weatherParticlePaint.shader = band1
        weatherParticlePaint.style = Paint.Style.FILL
        canvas.drawRect(rect.left, rect.top, rect.right, rect.top + rect.height() * 0.65f, weatherParticlePaint)

        val band2 = LinearGradient(
            rect.left + drift2,
            rect.top + rect.height() * 0.35f,
            rect.right + drift2,
            rect.bottom,
            intArrayOf(Color.TRANSPARENT, baseMist, Color.TRANSPARENT),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        weatherParticlePaint.shader = band2
        canvas.drawRect(rect.left, rect.top + rect.height() * 0.35f, rect.right, rect.bottom, weatherParticlePaint)
        weatherParticlePaint.shader = null

        // Floating mist/fog wisps inside the notch
        weatherParticlePaint.style = Paint.Style.FILL
        for (i in 0 until 5) {
            val wx = rect.left + (((i * 0.24f) + animPhase * 0.05f) % 1.15f - 0.08f) * rect.width()
            val wy = rect.top + rect.height() * (0.28f + (i % 3) * 0.22f) + sin(animPhase * 1.4f + i) * 2.5f
            val wRadius = rect.height() * (0.24f + (i % 2) * 0.08f)
            weatherParticlePaint.color = Color.argb(if (cond == "smoke") 75 else 65, 230, 236, 242)
            canvas.drawCircle(wx, wy, wRadius, weatherParticlePaint)
        }
    }

    private fun drawDustStormLayer(canvas: Canvas, rect: RectF) {
        val dustGradient = LinearGradient(
            rect.left,
            rect.top,
            rect.right,
            rect.bottom,
            intArrayOf(
                Color.argb(95, 198, 122, 42),
                Color.argb(125, 224, 152, 64),
                Color.argb(85, 166, 98, 32)
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        weatherParticlePaint.shader = dustGradient
        weatherParticlePaint.style = Paint.Style.FILL
        canvas.drawRect(rect, weatherParticlePaint)
        weatherParticlePaint.shader = null

        // Wind-driven sand/dust streaks
        weatherParticlePaint.strokeCap = Paint.Cap.ROUND
        for (i in 0 until 7) {
            val sy = rect.top + rect.height() * (0.20f + i * 0.11f) + sin(animPhase * 2.5f + i) * 2f
            val sx = rect.left + (((i * 0.17f) + animPhase * 0.22f) % 1.15f - 0.10f) * rect.width()
            weatherParticlePaint.color = Color.argb(140, 245, 185, 105)
            weatherParticlePaint.strokeWidth = 2.0f
            canvas.drawLine(sx, sy, sx + 22f, sy - 2.5f, weatherParticlePaint)
        }

        // Swirling dust particles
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

        // Heavy storm rain streaks
        weatherParticlePaint.strokeCap = Paint.Cap.ROUND
        particles.take(18).forEach { p ->
            weatherParticlePaint.color = Color.argb(175, 115, 205, 255)
            weatherParticlePaint.strokeWidth = 1.6f + p.depth * 1.1f
            val len = 7f + p.depth * 5f
            canvas.drawLine(p.x, p.y, p.x - len * 0.35f, p.y + len, weatherParticlePaint)
        }

        if (lightningFlashAlpha <= 0 && Random.nextInt(28) == 0) {
            lightningFlashAlpha = 235
        }

        if (lightningFlashAlpha > 0) {
            val flashOverlay = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb((lightningFlashAlpha * 0.28f).toInt().coerceIn(0, 120), 255, 244, 170)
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
        val rightZoneX = rect.left + rect.width() * 0.74f
        val midY = rect.centerY()

        if (cond == "golden_hour") {
            drawGoldenHourScene(canvas, rect)
            return
        }

        if (golden && cond == "sunny") {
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
            "night_clear" -> {
                val moonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFF5F5F7") }
                val cutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
                val r = rect.height() * 0.26f
                canvas.drawCircle(leftZoneX, midY, r, moonPaint)
                canvas.drawCircle(leftZoneX + r * 0.45f, midY - r * 0.25f, r * 0.85f, cutPaint)

                val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
                val alpha1 = (150 + 105 * sin(animPhase * 2.4f)).toInt().coerceIn(70, 255)
                val alpha2 = (150 + 105 * cos(animPhase * 1.9f)).toInt().coerceIn(70, 255)
                starPaint.alpha = alpha1
                canvas.drawCircle(rightZoneX - 14f, midY - 8f, 2.4f, starPaint)
                starPaint.alpha = alpha2
                canvas.drawCircle(rightZoneX + 14f, midY + 7f, 2.0f, starPaint)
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
                    val cy = rect.top + rect.height() * 0.28f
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
                    val cy = rect.top + rect.height() * 0.28f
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

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED) {
            val prefs = context.getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
            if (prefs.getBoolean("overlay_enabled", false)) {
                val serviceIntent = Intent(context, NotchOverlayService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(serviceIntent)
                } else {
                    context.startService(serviceIntent)
                }
            }
        }
    }
}
