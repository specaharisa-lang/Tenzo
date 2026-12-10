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
            .setContentText("Live worldwide area weather & hourly forecast active")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(7001, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(7001, notification)
        }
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
                val coords = resolveFreshDeviceCoordinates() ?: return@launch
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
                    connectTimeout = 7000
                    readTimeout = 7000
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
                withTimeoutOrNull(5000L) {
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
    val dir: Float,     // +1f = left-to-right, -1f = right-to-left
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

class AnimatedNotchWeatherView(context: Context) : View(context) {

    private val prefs = context.getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
    private var notchStyle = 0
    private var notchWidth = 560f
    private var notchHeight = 104f
    private var isExpanded = false

    private val oledBlackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.FILL
    }
    private val earpieceSlotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0D0D0F")
        style = Paint.Style.FILL
    }
    private val subtleBezelBlendPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1AFFFFFF")
        style = Paint.Style.STROKE
        strokeWidth = 1.0f
    }
    private val weatherParticlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val windRibbonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val tempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setShadowLayer(5f, 0f, 1.5f, Color.BLACK)
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.RIGHT
        setShadowLayer(5f, 0f, 1.5f, Color.BLACK)
    }

    private val particles = ArrayList<Particle>()
    private val driftingClouds = ArrayList<DriftingCloud>()
    private val windRibbons = ArrayList<WindRibbon>()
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
                animPhase += 0.015f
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
        windRibbons.add(WindRibbon(0.0f, 0.28f, 4.5f, 0.014f, 165, 2.2f))
        windRibbons.add(WindRibbon(1.7f, 0.50f, 6.0f, 0.018f, 205, 2.6f))
        windRibbons.add(WindRibbon(3.4f, 0.72f, 4.0f, 0.012f, 145, 2.0f))
        windRibbons.add(WindRibbon(4.9f, 0.38f, 5.2f, 0.016f, 175, 2.2f))
    }

    private fun rebuildCloudDeck(cond: String, warm: Boolean) {
        driftingClouds.clear()
        when (cond) {
            "clouds" -> {
                // Rich, abundant multi-cloud deck drifting slowly left-to-right and right-to-left
                driftingClouds.add(DriftingCloud(-0.15f, 0.42f, 1.15f, +1f, 0.0014f, warm))
                driftingClouds.add(DriftingCloud(0.35f, 0.60f, 1.25f, -1f, 0.0011f, warm))
                driftingClouds.add(DriftingCloud(0.75f, 0.36f, 1.05f, +1f, 0.0013f, warm))
                driftingClouds.add(DriftingCloud(1.12f, 0.54f, 1.18f, -1f, 0.0015f, warm))
                driftingClouds.add(DriftingCloud(0.15f, 0.28f, 0.92f, -1f, 0.0010f, warm))
            }
            "partly_cloudy" -> {
                // Sun + lush clouds drifting gracefully across the scene
                driftingClouds.add(DriftingCloud(-0.10f, 0.54f, 1.05f, +1f, 0.0013f, true))
                driftingClouds.add(DriftingCloud(0.88f, 0.44f, 1.12f, -1f, 0.0012f, true))
                driftingClouds.add(DriftingCloud(0.45f, 0.66f, 0.95f, +1f, 0.0010f, true))
            }
            else -> {
                driftingClouds.add(DriftingCloud(0.10f, 0.35f, 0.88f, +1f, 0.0012f, warm))
                driftingClouds.add(DriftingCloud(0.85f, 0.45f, 0.85f, -1f, 0.0011f, warm))
            }
        }
    }

    fun loadPrefsAndUpdate() {
        val density = resources.displayMetrics.density
        notchStyle = prefs.getInt("notch_style", 0)
        notchWidth = prefs.getInt("notch_width", 212) * density
        notchHeight = prefs.getInt("notch_height", 38) * density
        particles.clear()
        rebuildCloudDeck(activeWeatherCondition(), isGoldenHourActive())
        requestLayout()
        invalidate()
    }

    fun applyWeatherSnapshot(newSnap: WeatherSnapshot) {
        snapshot = newSnap
        particles.clear()
        rebuildCloudDeck(activeWeatherCondition(), isGoldenHourActive())
        invalidate()
    }

    private fun activeWeatherCondition(): String {
        val forced = prefs.getString("forced_weather", "") ?: ""
        return if (forced.isNotEmpty()) {
            if (forced == "clear") "sunny" else forced
        } else {
            snapshot.condition
        }
    }

    private fun isGoldenHourActive(): Boolean {
        val cond = activeWeatherCondition()
        return cond == "golden_hour" || snapshot.isGoldenHour
    }

    private fun formatTemp(tempC: Double): String {
        val useF = prefs.getBoolean("use_fahrenheit", false)
        val value = if (useF) (tempC * 9.0 / 5.0) + 32.0 else tempC
        return "${value.toInt()}°"
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val density = resources.displayMetrics.density
        val w = if (isExpanded) maxOf(notchWidth * 1.65f, 344f * density) else notchWidth
        val h = if (isExpanded) maxOf(notchHeight * 4.5f, 184f * density) else notchHeight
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
                val r = minOf(48f, h * 0.45f)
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
                val capW = if (isExpanded) w else w * 0.82f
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
            golden -> Color.parseColor("#66FF9F0A")
            cond == "sunny" -> Color.parseColor("#44FFD60A")
            cond == "partly_cloudy" -> Color.parseColor("#3B0A84FF")
            cond == "night_clear" -> Color.parseColor("#331C2B4D")
            cond == "rain" || cond == "drizzle" || cond == "thunder" -> Color.parseColor("#44142842")
            cond == "snow" || cond == "hail" -> Color.parseColor("#3D243B52")
            cond == "dust" -> Color.parseColor("#4DA35E18")
            else -> Color.parseColor("#332A303B")
        }

        val bgShader = RadialGradient(
            rect.centerX(),
            rect.centerY(),
            rect.width() * 0.52f,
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
                Color.parseColor("#22FFFFFF"),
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

    private fun drawBoldAlignedReadout(canvas: Canvas, w: Float, h: Float) {
        val cond = activeWeatherCondition()
        val golden = isGoldenHourActive()

        val pillRect = when (notchStyle) {
            2 -> RectF(0f, 0f, (w - minOf(h, 96f) - 14f).coerceAtLeast(h), h)
            3 -> {
                val capW = w * 0.82f
                RectF((w - capW) / 2f, 0f, (w + capW) / 2f, h)
            }
            else -> RectF(0f, 0f, w, h)
        }

        val fontSize = (pillRect.height() * 0.42f).coerceIn(24f, 38f)
        tempPaint.textSize = fontSize
        badgePaint.textSize = fontSize * 0.82f
        badgePaint.color = when {
            golden || cond == "sunny" -> Color.parseColor("#FFD60A")
            cond == "partly_cloudy" -> Color.parseColor("#FFCC00")
            cond == "night_clear" -> Color.parseColor("#BF5AF2")
            cond == "rain" || cond == "drizzle" || cond == "thunder" -> Color.parseColor("#64D2FF")
            cond == "dust" || cond == "smoke" -> Color.parseColor("#FF9F0A")
            else -> Color.parseColor("#30D158")
        }

        val padX = (pillRect.width() * 0.065f).coerceIn(14f, 30f)
        val fm = tempPaint.fontMetrics
        val baselineY = pillRect.centerY() - (fm.ascent + fm.descent) / 2f

        canvas.drawText(formatTemp(snapshot.tempC), pillRect.left + padX, baselineY, tempPaint)

        val badgeText = when (cond) {
            "golden_hour" -> "GOLD"
            "sunny" -> "SUNNY"
            "partly_cloudy" -> "PARTLY"
            "night_clear" -> "NIGHT"
            "thunder" -> "STORM"
            "drizzle" -> "DRZL"
            else -> if (golden) "GOLD" else cond.uppercase().take(6)
        }
        canvas.drawText(badgeText, pillRect.right - padX, baselineY, badgePaint)
    }

    private fun drawFullIosWeatherCard(canvas: Canvas, w: Float, h: Float) {
        val cond = activeWeatherCondition()
        val golden = isGoldenHourActive()

        val cityPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 31f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val condPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (golden || cond == "sunny") Color.parseColor("#FFD60A") else Color.parseColor("#8E8E93")
            textSize = 22f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val bigTempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 56f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.RIGHT
        }
        val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#AEAEB2")
            textSize = 18.5f
        }
        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#242426")
            strokeWidth = 2f
        }

        val pad = 34f
        canvas.drawText(snapshot.areaAndCity, pad, 56f, cityPaint)
        val prettyCond = when (cond) {
            "golden_hour" -> "Golden Hour"
            "partly_cloudy" -> "Partly Cloudy"
            "night_clear" -> "Clear Night"
            else -> cond.replaceFirstChar { it.uppercase() }
        }
        val statusLine = if (golden && cond != "golden_hour") "Golden Hour • $prettyCond" else prettyCond
        canvas.drawText(statusLine, pad, 88f, condPaint)
        canvas.drawText(formatTemp(snapshot.tempC), w - pad, 80f, bigTempPaint)

        val hlText = "H:${formatTemp(snapshot.highC)}  L:${formatTemp(snapshot.lowC)}  •  Feels ${formatTemp(snapshot.feelsLikeC)}  •  Rain ${snapshot.precipChance}%"
        canvas.drawText(hlText, pad, 124f, metaPaint)

        val envText = "AQI ${snapshot.aqiUs}  •  Humidity ${snapshot.humidity}%  •  Wind ${snapshot.windKmh.toInt()} km/h  •  UV ${snapshot.uvIndex.toInt()}"
        canvas.drawText(envText, pad, 154f, metaPaint)

        val divY = 178f
        canvas.drawLine(pad, divY, w - pad, divY, dividerPaint)

        val slots = snapshot.hourly
        if (slots.isNotEmpty()) {
            val colWidth = (w - pad * 2f) / slots.size
            val hrPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#8E8E93")
                textSize = 19f
                textAlign = Paint.Align.CENTER
            }
            val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 17f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            val slotTempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 22f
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
                    "night_clear" -> Color.parseColor("#BF5AF2")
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

    private fun drawLushCloud(canvas: Canvas, cx: Float, cy: Float, scale: Float, warmRim: Boolean) {
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (warmRim) Color.parseColor("#AA6E4226") else Color.parseColor("#AA424C5C")
        }
        val midPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (warmRim) Color.parseColor("#E6BA8456") else Color.parseColor("#E698A7BA")
        }
        val topRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (warmRim) Color.parseColor("#FFFFE8B3") else Color.parseColor("#FFFFFF")
        }

        // Rich multi-lobed cumulus volume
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
        val warm = isGoldenHourActive() || cond == "partly_cloudy"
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

        // Soft wind-borne breeze motes drifting smoothly from left to right
        weatherParticlePaint.style = Paint.Style.FILL
        particles.take(10).forEach { p ->
            val moteX = leftX + (((p.x / rect.width().coerceAtLeast(1f)) + animPhase * 0.14f) % 1.0f) * spanW
            val moteY = rect.top + rect.height() * (0.25f + p.depth * 0.50f) + sin(animPhase * 1.8f + p.swaySeed) * 3f
            weatherParticlePaint.color = Color.argb(175, 225, 245, 255)
            canvas.drawCircle(moteX, moteY, 1.5f + p.depth * 1.2f, weatherParticlePaint)
        }
    }

    private fun drawSunnySun(canvas: Canvas, sx: Float, sy: Float, radius: Float) {
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                sx,
                sy,
                radius * 2.0f,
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
        canvas.drawCircle(sx, sy, radius * 2.0f, haloPaint)

        val rayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#66FFE680")
            strokeWidth = 2.0f
            strokeCap = Paint.Cap.ROUND
        }
        for (i in 0 until 8) {
            val angle = animPhase * 0.45f + (i * Math.PI / 4.0)
            val x1 = sx + (cos(angle) * (radius * 0.75f)).toFloat()
            val y1 = sy + (sin(angle) * (radius * 0.75f)).toFloat()
            val x2 = sx + (cos(angle) * (radius * 1.48f)).toFloat()
            val y2 = sy + (sin(angle) * (radius * 1.48f)).toFloat()
            canvas.drawLine(x1, y1, x2, y2, rayPaint)
        }
    }

    private fun drawGoldenHourScene(canvas: Canvas, rect: RectF) {
        val sunX = rect.left + rect.width() * 0.28f + sin(animPhase * 0.3f) * 6f
        val sunY = rect.bottom - 2f

        val skyWash = LinearGradient(
            rect.left,
            rect.top,
            rect.right,
            rect.bottom,
            intArrayOf(
                Color.parseColor("#66FF6B35"),
                Color.parseColor("#88FF9F0A"),
                Color.parseColor("#AAFFD60A")
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        val washPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = skyWash }
        canvas.drawRect(rect, washPaint)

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

        val rayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#55FFE58F")
            strokeWidth = 2.0f
            strokeCap = Paint.Cap.ROUND
        }
        for (i in -3..3) {
            val angle = (-Math.PI / 2.0) + i * 0.25 + sin(animPhase * 0.6f) * 0.04
            val r1 = rect.height() * 0.20f
            val r2 = rect.height() * 0.62f
            canvas.drawLine(
                sunX + (cos(angle) * r1).toFloat(),
                sunY + (sin(angle) * r1).toFloat(),
                sunX + (cos(angle) * r2).toFloat(),
                sunY + (sin(angle) * r2).toFloat(),
                rayPaint
            )
        }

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

        if (golden) {
            val warmEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    leftZoneX,
                    rect.bottom,
                    rect.width() * 0.48f,
                    intArrayOf(
                        Color.parseColor("#B3FF9F0A"),
                        Color.parseColor("#4DFFD60A"),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawCircle(leftZoneX, rect.bottom, rect.width() * 0.48f, warmEdge)
        }

        when (cond) {
            "sunny" -> {
                val pulse = 1.0f + 0.06f * sin(animPhase * 1.4f)
                drawSunnySun(canvas, leftZoneX, midY, rect.height() * 0.34f * pulse)
            }
            "partly_cloudy" -> {
                drawSunnySun(canvas, leftZoneX - 4f, midY - 3f, rect.height() * 0.30f)
                driftingClouds.forEach { c ->
                    val cx = rect.left + rect.width() * c.xRatio
                    val cy = rect.top + rect.height() * c.yRatio
                    drawLushCloud(canvas, cx, cy, c.scale, warmRim = true)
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
            "clouds", "haze" -> {
                driftingClouds.forEach { c ->
                    val cx = rect.left + rect.width() * c.xRatio
                    val cy = rect.top + rect.height() * c.yRatio
                    drawLushCloud(canvas, cx, cy, c.scale, warmRim = golden)
                }
                if (cond == "haze") {
                    val hazePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.parseColor("#55E5E5EA")
                    }
                    canvas.drawRect(rect, hazePaint)
                }
            }
            "rain", "drizzle" -> {
                driftingClouds.take(3).forEach { c ->
                    val cx = rect.left + rect.width() * c.xRatio
                    val cy = rect.top + rect.height() * 0.30f
                    drawLushCloud(canvas, cx, cy, c.scale * 0.82f, warmRim = false)
                }
                weatherParticlePaint.strokeCap = Paint.Cap.ROUND
                particles.forEach { p ->
                    val alpha = if (p.depth > 0.6f) 240 else 145
                    weatherParticlePaint.color = Color.argb(alpha, 100, 210, 255)
                    weatherParticlePaint.strokeWidth = if (cond == "rain") 1.5f + p.depth * 1.3f else 1.1f + p.depth * 0.7f
                    val len = if (cond == "rain") 7f + p.depth * 6f else 5f + p.depth * 4f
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
            "thunder" -> {
                driftingClouds.take(3).forEach { c ->
                    val cx = rect.left + rect.width() * c.xRatio
                    val cy = rect.top + rect.height() * 0.36f
                    drawLushCloud(canvas, cx, cy, c.scale * 0.90f, warmRim = false)
                }
                if (Random.nextInt(22) == 1) {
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
            "fog", "smoke", "dust" -> {
                val baseColor = when (cond) {
                    "smoke" -> Color.parseColor("#888E8E93")
                    "dust" -> Color.parseColor("#88FF9F0A")
                    else -> Color.parseColor("#88AEAEB2")
                }
                val mistShift = sin(animPhase * 0.55f) * 32f
                val mistShader = LinearGradient(
                    rect.left + mistShift,
                    rect.top,
                    rect.right + mistShift,
                    rect.bottom,
                    intArrayOf(Color.TRANSPARENT, baseColor, Color.TRANSPARENT),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP
                )
                weatherParticlePaint.shader = mistShader
                weatherParticlePaint.style = Paint.Style.FILL
                canvas.drawRect(rect, weatherParticlePaint)
                weatherParticlePaint.shader = null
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
                "hail" -> {
                    val hailFall = 1.6f + p.depth * 1.2f
                    p.y += hailFall
                    p.x -= 0.25f
                }
                "drizzle" -> {
                    val drizzleFall = 0.85f + p.depth * 0.75f
                    p.y += drizzleFall
                    p.x -= 0.2f
                }
                "windy" -> {
                    p.x += 1.4f + p.depth * 1.2f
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
