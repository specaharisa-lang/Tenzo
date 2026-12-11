package com.tenzo.notch

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.bluetooth.BluetoothDevice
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
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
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

data class BatteryTelemetry(
    val percentage: Int = 100,
    val isCharging: Boolean = false
)

data class SystemCapsuleAlert(
    val title: String,
    val detail: String,
    val accentColor: Int,
    val expiresAtMs: Long
)

class NotchOverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var overlayView: AnimatedNotchWeatherView? = null
    private var windowParams: WindowManager.LayoutParams? = null
    private val scope = CoroutineScope(Dispatchers.Main + Job())
    private var isReceiverRegistered = false
    private var lastChargingState: Boolean? = null
    private var lastRingerMode: Int? = null
    private var lastSystemStateLabel: String = "Ringer Normal"

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            try {
                when (intent?.action) {
                    Intent.ACTION_BATTERY_CHANGED -> {
                        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                        val pct = if (level >= 0 && scale > 0) {
                            ((level * 100f) / scale).toInt().coerceIn(0, 100)
                        } else {
                            100
                        }
                        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
                        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                            status == BatteryManager.BATTERY_STATUS_FULL ||
                            plugged != 0

                        val prevCharging = lastChargingState
                        lastChargingState = charging
                        if (prevCharging != null && !prevCharging && charging) {
                            overlayView?.triggerSystemCapsule(
                                title = "CHARGING",
                                detail = "$pct% ⚡",
                                accentColor = Color.parseColor("#30D158"),
                                durationMs = 3000L
                            )
                        }

                        overlayView?.applyBatteryTelemetry(
                            BatteryTelemetry(percentage = pct, isCharging = charging)
                        )
                    }
                    AudioManager.RINGER_MODE_CHANGED_ACTION -> {
                        val mode = intent.getIntExtra(AudioManager.EXTRA_RINGER_MODE, AudioManager.RINGER_MODE_NORMAL)
                        val prevMode = lastRingerMode
                        lastRingerMode = mode
                        val (label, shortTag, colorHex) = when (mode) {
                            AudioManager.RINGER_MODE_SILENT -> Triple("Silent Mode", "SILENT", "#FF453A")
                            AudioManager.RINGER_MODE_VIBRATE -> Triple("Vibrate Only", "VIBRATE", "#FF9F0A")
                            else -> Triple("Ringer Normal", "SOUND ON", "#30D158")
                        }
                        lastSystemStateLabel = label
                        overlayView?.updateSystemStatusSummary(lastSystemStateLabel)
                        if (prevMode != null && prevMode != mode) {
                            overlayView?.triggerSystemCapsule(
                                title = shortTag,
                                detail = "AUDIO",
                                accentColor = Color.parseColor(colorHex),
                                durationMs = 2600L
                            )
                        }
                    }
                    BluetoothDevice.ACTION_ACL_CONNECTED -> {
                        lastSystemStateLabel = "Bluetooth Connected"
                        overlayView?.updateSystemStatusSummary(lastSystemStateLabel)
                        overlayView?.triggerSystemCapsule(
                            title = "BT CONNECTED",
                            detail = "AUDIO",
                            accentColor = Color.parseColor("#0A84FF"),
                            durationMs = 2800L
                        )
                    }
                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                        lastSystemStateLabel = "Bluetooth Off"
                        overlayView?.updateSystemStatusSummary(lastSystemStateLabel)
                        overlayView?.triggerSystemCapsule(
                            title = "BT DISCONNECTED",
                            detail = "DEVICE",
                            accentColor = Color.parseColor("#8E8E93"),
                            durationMs = 2400L
                        )
                    }
                    "com.tenzo.notch.TEST_CAPSULE" -> {
                        overlayView?.triggerSystemCapsule(
                            title = "CAPSULE ACTIVE",
                            detail = "TENZO 9",
                            accentColor = Color.parseColor("#30D158"),
                            durationMs = 3000L
                        )
                    }
                    "com.tenzo.notch.REFRESH_WEATHER" -> {
                        updateWindowPosition()
                        overlayView?.loadPrefsAndUpdate()
                        fetchLiveGpsWeather()
                    }
                    else -> {
                        updateWindowPosition()
                        overlayView?.loadPrefsAndUpdate()
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        try {
            windowManager = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            createForegroundNotification()

            val view = AnimatedNotchWeatherView(this)
            overlayView = view

            val audioMgr = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val initialMode = audioMgr?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL
            lastRingerMode = initialMode
            lastSystemStateLabel = when (initialMode) {
                AudioManager.RINGER_MODE_SILENT -> "Silent Mode"
                AudioManager.RINGER_MODE_VIBRATE -> "Vibrate Only"
                else -> "Ringer Normal"
            }
            view.updateSystemStatusSummary(lastSystemStateLabel)

            val filter = IntentFilter().apply {
                addAction("com.tenzo.notch.UPDATE_CONFIG")
                addAction("com.tenzo.notch.REFRESH_WEATHER")
                addAction("com.tenzo.notch.TEST_CAPSULE")
                addAction(Intent.ACTION_BATTERY_CHANGED)
                addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
                addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
                addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                registerReceiver(receiver, filter)
            }
            isReceiverRegistered = true

            val initialBattery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (initialBattery != null) {
                receiver.onReceive(this, initialBattery)
            }

            val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_SYSTEM_ALERT
            }

            val prefs = getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
            val density = resources.displayMetrics.density
            val topMarginPx = (prefs.getInt("notch_top_margin", 8) * density).toInt()
            val offsetXPx = (prefs.getInt("notch_offset_x", 0) * density).toInt()

            val params = WindowManager.LayoutParams(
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
            windowParams = params

            windowManager?.addView(view, params)
            startWeatherEngine()
        } catch (_: Exception) {
            stopSelf()
        }
    }

    private fun updateWindowPosition() {
        val wm = windowManager ?: return
        val view = overlayView ?: return
        val params = windowParams ?: return
        try {
            val prefs = getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
            val density = resources.displayMetrics.density
            params.x = (prefs.getInt("notch_offset_x", 0) * density).toInt()
            params.y = (prefs.getInt("notch_top_margin", 8) * density).toInt()
            if (view.isAttachedToWindow) {
                wm.updateViewLayout(view, params)
            }
        } catch (_: Exception) {
        }
    }

    private fun createForegroundNotification() {
        val channelId = "tenzo_notch_service"
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    channelId,
                    "Tenzo Dynamic Island",
                    NotificationManager.IMPORTANCE_LOW
                )
                val manager = getSystemService(NotificationManager::class.java)
                manager?.createNotificationChannel(channel)
            }
            val notification: Notification = NotificationCompat.Builder(this, channelId)
                .setContentTitle("Tenzo Dynamic Island")
                .setContentText("Smart capsules, battery care & live GPS active")
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOngoing(true)
                .build()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(7001, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(7001, notification)
            }
        } catch (_: Exception) {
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
                val coords = resolveFreshDeviceCoordinates()
                if (coords == null) {
                    withContext(Dispatchers.Main) {
                        overlayView?.setStatusNote("Location Off / Permission Needed")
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
                conn.disconnect()

                var aqiUs = 42
                try {
                    val aqiUrl = "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=$lat&longitude=$lon&current=us_aqi"
                    val aqiConn = (URL(aqiUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 4000
                        readTimeout = 4000
                    }
                    val aqiRoot = JSONObject(aqiConn.inputStream.bufferedReader().readText())
                    aqiConn.disconnect()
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
                    overlayView?.setStatusNote("Sync Retry Pending")
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun resolveFreshDeviceCoordinates(): Pair<Double, Double>? {
        val hasFine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return null

        val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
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
                                try {
                                    lm.removeUpdates(this)
                                } catch (_: Exception) {
                                }
                                if (cont.isActive) cont.resume(location)
                            }
                            @Deprecated("Deprecated in Java")
                            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                            override fun onProviderEnabled(provider: String) {}
                            override fun onProviderDisabled(provider: String) {}
                        }
                        try {
                            lm.requestLocationUpdates(activeProvider, 0L, 0f, listener, Looper.getMainLooper())
                            cont.invokeOnCancellation {
                                try {
                                    lm.removeUpdates(listener)
                                } catch (_: Exception) {
                                }
                            }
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
            val windowMs = 30 * 60 * 1000L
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
        if (isReceiverRegistered) {
            try {
                unregisterReceiver(receiver)
            } catch (_: Exception) {
            }
            isReceiverRegistered = false
        }
        scope.cancel()
        overlayView?.stopAnimator()
        overlayView?.let { v ->
            try {
                if (v.isAttachedToWindow) {
                    windowManager?.removeView(v)
                }
            } catch (_: Exception) {
            }
        }
        overlayView = null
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
    private var notchWidth = 580f
    private var notchHeight = 114f
    private var isExpanded = false
    private var expandProgress = 0f
    private var expandAnimator: ValueAnimator? = null
    private var downX = 0f
    private var downY = 0f

    private var statusNote: String? = null
    private var systemStateSummary: String = "Ringer Normal"
    private var activeCapsule: SystemCapsuleAlert? = null
    private var frameAnimator: ValueAnimator? = null
    private var battery = BatteryTelemetry()

    private val clearSurfacePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(65, 16, 22, 32)
        style = Paint.Style.FILL
    }
    private val expandedClearCardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(192, 14, 19, 28)
        style = Paint.Style.FILL
    }
    private val earpieceSlotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(130, 30, 34, 42)
        style = Paint.Style.FILL
    }
    private val borderOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 255, 255, 255)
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
        setShadowLayer(8f, 0f, 2f, Color.argb(210, 0, 0, 0))
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.RIGHT
        setShadowLayer(8f, 0f, 2f, Color.argb(210, 0, 0, 0))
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
        frameAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 16
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                if (!isAttachedToWindow) return@addUpdateListener
                animPhase += 0.016f
                if (animPhase > 628f) animPhase = 0f
                val cap = activeCapsule
                if (cap != null && System.currentTimeMillis() > cap.expiresAtMs) {
                    activeCapsule = null
                }
                updateCloudsMotion()
                updateWindRibbons()
                updateNaturalParticles()
                invalidate()
            }
            start()
        }
    }

    fun stopAnimator() {
        expandAnimator?.cancel()
        expandAnimator = null
        frameAnimator?.cancel()
        frameAnimator = null
    }

    fun triggerSystemCapsule(title: String, detail: String, accentColor: Int, durationMs: Long = 2800L) {
        if (!prefs.getBoolean("system_capsules_enabled", true)) return
        activeCapsule = SystemCapsuleAlert(
            title = title,
            detail = detail,
            accentColor = accentColor,
            expiresAtMs = System.currentTimeMillis() + durationMs
        )
        invalidate()
    }

    fun updateSystemStatusSummary(summary: String) {
        systemStateSummary = summary
        invalidate()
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
        notchWidth = (prefs.getInt("notch_width", 225).coerceIn(130, 340)) * density
        notchHeight = (prefs.getInt("notch_height", 44).coerceIn(30, 72)) * density
        particles.clear()
        rebuildCloudDeck(activeWeatherCondition())
        requestLayout()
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

    private fun resolveEdgeGlowColor(): Int? {
        val cap = activeCapsule
        if (cap != null && System.currentTimeMillis() <= cap.expiresAtMs) {
            val pulse = 0.78f + 0.22f * sin(animPhase * 4.5f)
            val alpha = (245 * pulse).toInt().coerceIn(120, 255)
            return Color.argb(alpha, Color.red(cap.accentColor), Color.green(cap.accentColor), Color.blue(cap.accentColor))
        }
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

    private fun animateExpandState(targetExpanded: Boolean) {
        isExpanded = targetExpanded
        expandAnimator?.cancel()
        val target = if (targetExpanded) 1f else 0f
        expandAnimator = ValueAnimator.ofFloat(expandProgress, target).apply {
            duration = 160L
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                expandProgress = it.animatedValue as Float
                requestLayout()
                invalidate()
            }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val density = resources.displayMetrics.density
        val capActive = activeCapsule != null && System.currentTimeMillis() <= (activeCapsule?.expiresAtMs ?: 0L)
        val baseW = if (capActive && expandProgress < 0.1f) notchWidth * 1.14f else notchWidth
        val targetW = maxOf(notchWidth * 1.72f, 356f * density)
        val targetH = maxOf(notchHeight * 5.2f, 224f * density)

        val w = (baseW + (targetW - baseW) * expandProgress).toInt().coerceAtLeast(120)
        val h = (notchHeight + (targetH - notchHeight) * expandProgress).toInt().coerceAtLeast(48)
        setMeasuredDimension(w, h)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val density = resources.displayMetrics.density
        val slopPx = 18f * density
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                return true
            }
            MotionEvent.ACTION_UP -> {
                val dx = event.x - downX
                val dy = event.y - downY
                if (isExpanded && dy < -28f * density) {
                    particles.clear()
                    animateExpandState(false)
                    return true
                }
                if (abs(dx) <= slopPx && abs(dy) <= slopPx) {
                    particles.clear()
                    animateExpandState(!isExpanded)
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val rect = RectF(0f, 0f, w, h)
        val basePaint = if (expandProgress > 0.35f) expandedClearCardPaint else clearSurfacePaint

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
                drawWeatherLayer(canvas, rect)
                drawNaturalGlassFinish(canvas, rect, r, isClassicNotch = true)
                canvas.restore()
                drawBatteryEdgeGlow(canvas, rect, r, isClassicNotch = true)
            }
            2 -> {
                val gap = 14f
                val orbSize = minOf(h, 96f)
                val mainW = if (expandProgress > 0.5f) w else (w - orbSize - gap).coerceAtLeast(h)
                val mainRect = RectF(0f, 0f, mainW, h)
                val cornerR = (h / 2f) * (1f - expandProgress) + 50f * expandProgress

                canvas.drawRoundRect(mainRect, cornerR, cornerR, basePaint)
                canvas.drawRoundRect(mainRect, cornerR, cornerR, borderOutlinePaint)
                if (expandProgress < 0.25f) {
                    val orbRect = RectF(mainW + gap, 0f, w, orbSize)
                    canvas.drawRoundRect(orbRect, orbSize / 2f, orbSize / 2f, basePaint)
                    canvas.drawRoundRect(orbRect, orbSize / 2f, orbSize / 2f, borderOutlinePaint)
                }

                clipPath.addRoundRect(mainRect, cornerR, cornerR, Path.Direction.CW)
                canvas.save()
                canvas.clipPath(clipPath)
                drawSeamlessAtmosphere(canvas, mainRect)
                drawWeatherLayer(canvas, mainRect)
                drawNaturalGlassFinish(canvas, mainRect, cornerR, isClassicNotch = false)
                canvas.restore()
                drawBatteryEdgeGlow(canvas, mainRect, cornerR, isClassicNotch = false)
            }
            3 -> {
                val capW = w * (0.84f + 0.16f * expandProgress)
                val capRect = RectF((w - capW) / 2f, 0f, (w + capW) / 2f, h)
                val cornerR = (h / 2f) * (1f - expandProgress) + 50f * expandProgress
                clipPath.addRoundRect(capRect, cornerR, cornerR, Path.Direction.CW)

                canvas.drawPath(clipPath, basePaint)
                canvas.save()
                canvas.clipPath(clipPath)
                drawSeamlessAtmosphere(canvas, capRect)
                drawWeatherLayer(canvas, capRect)
                drawNaturalGlassFinish(canvas, capRect, cornerR, isClassicNotch = false)
                canvas.restore()
                canvas.drawRoundRect(capRect, cornerR, cornerR, borderOutlinePaint)
                drawBatteryEdgeGlow(canvas, capRect, cornerR, isClassicNotch = false)
            }
            else -> {
                val r = (h / 2f) * (1f - expandProgress) + 52f * expandProgress
                clipPath.addRoundRect(rect, r, r, Path.Direction.CW)

                canvas.drawPath(clipPath, basePaint)
                canvas.save()
                canvas.clipPath(clipPath)
                drawSeamlessAtmosphere(canvas, rect)
                drawWeatherLayer(canvas, rect)
                drawNaturalGlassFinish(canvas, rect, r, isClassicNotch = false)
                canvas.restore()
                canvas.drawRoundRect(rect, r, r, borderOutlinePaint)
                drawBatteryEdgeGlow(canvas, rect, r, isClassicNotch = false)
            }
        }

        if (expandProgress >= 0.55f) {
            drawFullIosWeatherCard(canvas, w, h)
        } else if (expandProgress <= 0.45f) {
            drawBoldAlignedReadout(canvas, w, h)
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
            cond == "clouds" -> Color.argb(85, 110, 128, 152)
            cond == "rain" || cond == "drizzle" -> Color.argb(85, 52, 122, 196)
            cond == "thunder" -> Color.argb(105, 78, 56, 130)
            cond == "snow" || cond == "hail" -> Color.argb(80, 120, 165, 215)
            cond == "fog" || cond == "mist" || cond == "haze" -> Color.argb(85, 165, 180, 198)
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

    private fun drawBoldAlignedReadout(canvas: Canvas, w: Float, h: Float) {
        val pillRect = when (notchStyle) {
            2 -> RectF(0f, 0f, (w - minOf(h, 96f) - 14f).coerceAtLeast(h), h)
            3 -> {
                val capW = w * 0.84f
                RectF((w - capW) / 2f, 0f, (w + capW) / 2f, h)
            }
            else -> RectF(0f, 0f, w, h)
        }

        val padX = (pillRect.width() * 0.06f).coerceIn(14f, 28f)
        val cap = activeCapsule
        if (cap != null && System.currentTimeMillis() <= cap.expiresAtMs) {
            val capFont = (pillRect.height() * 0.36f).coerceIn(22f, 34f)
            tempPaint.textSize = capFont
            badgePaint.textSize = capFont
            badgePaint.color = cap.accentColor

            val fm = tempPaint.fontMetrics
            val baselineY = pillRect.centerY() - (fm.ascent + fm.descent) / 2f
            canvas.drawText(cap.title, pillRect.left + padX, baselineY, tempPaint)
            canvas.drawText(cap.detail, pillRect.right - padX, baselineY, badgePaint)
            return
        }

        val fontSize = (pillRect.height() * 0.48f).coerceIn(28f, 44f)
        tempPaint.textSize = fontSize
        badgePaint.textSize = fontSize * 0.90f
        badgePaint.color = when {
            battery.isCharging -> Color.parseColor("#32D74B")
            battery.percentage <= 20 -> Color.parseColor("#FF453A")
            else -> Color.parseColor("#F2F2F7")
        }

        val fm = tempPaint.fontMetrics
        val baselineY = pillRect.centerY() - (fm.ascent + fm.descent) / 2f

        canvas.drawText(formatTemp(snapshot.tempC), pillRect.left + padX, baselineY, tempPaint)

        val badgeText = when {
            battery.isCharging -> "${battery.percentage}%⚡"
            battery.percentage <= 20 -> "${battery.percentage}% LOW"
            else -> "${battery.percentage}%"
        }
        canvas.drawText(badgeText, pillRect.right - padX, baselineY, badgePaint)
    }

    private fun drawFullIosWeatherCard(canvas: Canvas, w: Float, h: Float) {
        val cond = activeWeatherCondition()
        val golden = isGoldenHourActive()

        val cityPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 34f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(5f, 0f, 1.5f, Color.BLACK)
        }
        val condPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (golden || cond == "sunny") Color.parseColor("#FFD60A") else Color.parseColor("#8CE8FF")
            textSize = 24f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(4f, 0f, 1.5f, Color.BLACK)
        }
        val bigTempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 62f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.RIGHT
            setShadowLayer(5f, 0f, 2f, Color.BLACK)
        }
        val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F2F2F7")
            textSize = 20.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(3f, 0f, 1f, Color.BLACK)
        }
        val battColor = when {
            battery.isCharging -> Color.parseColor("#30D158")
            battery.percentage <= 20 -> Color.parseColor("#FF453A")
            else -> Color.parseColor("#E5E5EA")
        }
        val battPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = battColor
            textSize = 20.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(3f, 0f, 1f, Color.BLACK)
        }
        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(110, 255, 255, 255)
            strokeWidth = 2f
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
        val statusLine = if (golden && cond == "sunny") "Golden Hour • $prettyCond" else "$prettyCond • $systemStateSummary"
        canvas.drawText(statusLine, pad, 90f, condPaint)
        canvas.drawText(formatTemp(snapshot.tempC), w - pad, 82f, bigTempPaint)

        val hlText = "H:${formatTemp(snapshot.highC)}  L:${formatTemp(snapshot.lowC)}  •  Feels ${formatTemp(snapshot.feelsLikeC)}  •  Rain ${snapshot.precipChance}%"
        canvas.drawText(hlText, pad, 124f, metaPaint)

        val envText = "AQI ${snapshot.aqiUs}  •  Hum ${snapshot.humidity}%  •  Wind ${snapshot.windKmh.toInt()} km/h  •  UV ${snapshot.uvIndex.toInt()}"
        canvas.drawText(envText, pad, 152f, metaPaint)

        val limit80 = prefs.getBoolean("charge_limit_80", false)
        val optOn = prefs.getBoolean("optimized_battery_charging", true)
        val modeLabel = if (limit80) "80% Charge Limit" else if (optOn) "Optimized Charging" else "Standard Charge"
        val chargeStateLabel = if (battery.isCharging) "Charging" else if (battery.percentage <= 20) "Low Battery" else "Normal"
        val battLine = "Battery ${battery.percentage}% ($chargeStateLabel)  •  iPhone Care: $modeLabel"
        canvas.drawText(battLine, pad, 179f, battPaint)

        val divY = 196f
        canvas.drawLine(pad, divY, w - pad, divY, dividerPaint)

        val slots = snapshot.hourly
        if (slots.isNotEmpty()) {
            val colWidth = (w - pad * 2f) / slots.size
            val hrPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#E5E5EA")
                textSize = 20.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 18.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            val slotTempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 24.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }

            slots.forEachIndexed { idx, slot ->
                val cx = pad + colWidth * idx + (colWidth / 2f)
                canvas.drawText(slot.hourLabel, cx, divY + 32f, hrPaint)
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
                    "night_clear" -> Color.parseColor("#D896FF")
                    else -> Color.parseColor("#64D2FF")
                }
                canvas.drawText(shortCond, cx, divY + 60f, iconPaint)
                canvas.drawText(formatTemp(slot.tempC), cx, divY + 90f, slotTempPaint)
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

        weatherParticlePaint.style = Paint.Style.FILL
        for (i in 0 until 5) {
            val wx = rect.left + (((i * 0.24f) + animPhase * 0.05f) % 1.15f - 0.08f) * rect.width()
            val wy = rect.top + rect.height() * (0.28f + (i % 3) * 0.22f) + sin(animPhase * 1.4f + i) * 2.5f
            val wRadius = rect.height() * (0.24f + (i % 2) * 0.08f)
            weatherParticlePaint.color = Color.argb(if (cond == "smoke") 80 else 70, 235, 240, 246)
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

        if (lightningFlashAlpha <= 0 && Random.nextInt(28) == 0) {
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
        val rightZoneX = rect.left + rect.width() * 0.74f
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
            "night_clear" -> {
                val moonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFF5F5F7") }
                val cutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(180, 16, 22, 36) }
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
    override fun onReceive(context: Context?, intent: Intent?) {
        try {
            if (context != null && intent?.action == Intent.ACTION_BOOT_COMPLETED) {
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
        } catch (_: Exception) {
        }
    }
}
