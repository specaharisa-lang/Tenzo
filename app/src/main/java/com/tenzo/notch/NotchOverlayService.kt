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
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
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
import java.util.TimeZone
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

data class DailyForecastDay(
    val dayLabel: String,
    val highC: Double,
    val lowC: Double,
    val precipProb: Int,
    val condition: String
)

data class WeatherSnapshot(
    val areaAndCity: String,
    val cityLocalTime: String = "",
    val alertBannerText: String = "",
    val smartAdviceText: String = "Carry light comfort layers",
    val peakWindowText: String = "Peak Wind: 18 km/h NW",
    val condition: String,
    val tempC: Double,
    val feelsLikeC: Double,
    val highC: Double,
    val lowC: Double,
    val humidity: Int,
    val dewPointC: Double = 14.0,
    val windKmh: Double,
    val windDirLabel: String = "NW",
    val windGustKmh: Double = 18.0,
    val uvIndex: Double,
    val precipChance: Int,
    val precipIntensityLabel: String = "Dry Sky",
    val precipTrendLabel: String = "Steady",
    val comfortNote: String = "Pleasant",
    val daylightProgressPct: Int = 50,
    val aqiUs: Int,
    val pressureHpa: Int = 1013,
    val visibilityKm: Double = 10.0,
    val cloudCoverPct: Int = 15,
    val sunriseTime: String = "06:45",
    val sunsetTime: String = "17:40",
    val moonPhaseLabel: String = "Waxing",
    val moonAgeDays: Double = 2.0,
    val isDay: Boolean,
    val isGoldenHour: Boolean,
    val isStarGazingPossible: Boolean = false,
    val isHeatWave: Boolean = false,
    val hourly: List<HourlySlot>,
    val dailyDays: List<DailyForecastDay> = emptyList()
)

data class BatteryTelemetry(
    val percentage: Int = 100,
    val isCharging: Boolean = false
)

class NotchOverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var overlayView: AnimatedNotchWeatherView? = null
    private var windowParams: WindowManager.LayoutParams? = null
    private val scope = CoroutineScope(Dispatchers.Main + Job())
    private var weatherCycleJob: Job? = null
    private var liveFetchJob: Job? = null
    private var isReceiverRegistered = false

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
                        overlayView?.applyBatteryTelemetry(
                            BatteryTelemetry(percentage = pct, isCharging = charging)
                        )
                    }
                    "com.tenzo.notch.REFRESH_WEATHER" -> {
                        updateWindowPosition()
                        overlayView?.loadPrefsAndUpdate()
                        triggerImmediateLiveSync()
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

            val filter = IntentFilter().apply {
                addAction("com.tenzo.notch.UPDATE_CONFIG")
                addAction("com.tenzo.notch.REFRESH_WEATHER")
                addAction(Intent.ACTION_BATTERY_CHANGED)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                registerReceiver(receiver, filter)
            }
            isReceiverRegistered = true

            val view = AnimatedNotchWeatherView(this) {
                triggerImmediateLiveSync()
            }
            overlayView = view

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
                    "Tenzo Weather Island",
                    NotificationManager.IMPORTANCE_LOW
                )
                val manager = getSystemService(NotificationManager::class.java)
                manager?.createNotificationChannel(channel)
            }
            val notification: Notification = NotificationCompat.Builder(this, channelId)
                .setContentTitle("Tenzo Weather Island")
                .setContentText("Auto 5-min sync, realistic lunar & golden hour active")
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOngoing(true)
                .build()

            startForeground(7001, notification)
        } catch (_: Exception) {
        }
    }

    private fun startWeatherEngine() {
        weatherCycleJob?.cancel()
        weatherCycleJob = scope.launch {
            while (isActive) {
                runLiveWeatherFetch()
                delay(300_000L) // Every 5 minutes
            }
        }
    }

    fun triggerImmediateLiveSync() {
        overlayView?.setStatusNote("Syncing Live...")
        liveFetchJob?.cancel()
        liveFetchJob = scope.launch {
            runLiveWeatherFetch()
        }
    }

    private suspend fun runLiveWeatherFetch() {
        withContext(Dispatchers.IO) {
            try {
                val prefs = getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
                val useCustomCity = prefs.getBoolean("use_custom_location", false)

                val lat: Double
                val lon: Double
                val areaCityName: String

                if (useCustomCity && prefs.contains("custom_lat") && prefs.contains("custom_lon")) {
                    lat = prefs.getFloat("custom_lat", 24.8607f).toDouble()
                    lon = prefs.getFloat("custom_lon", 67.0011f).toDouble()
                    areaCityName = prefs.getString("custom_location_label", "Custom City") ?: "Custom City"
                } else {
                    val coords = resolveFreshDeviceCoordinates()
                    if (coords == null) {
                        withContext(Dispatchers.Main) {
                            overlayView?.setStatusNote("Location Off / Permission Needed")
                        }
                        return@withContext
                    }
                    lat = coords.first
                    lon = coords.second
                    areaCityName = resolveExactAreaAndCity(lat, lon)
                    prefs.edit().putString("detected_location_label", areaCityName).apply()
                }

                val weatherUrl =
                    "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                        "&current=temperature_2m,relative_humidity_2m,dew_point_2m,apparent_temperature,is_day,weather_code,wind_speed_10m,wind_direction_10m,wind_gusts_10m,precipitation,uv_index,cloud_cover,pressure_msl,visibility" +
                        "&hourly=temperature_2m,weather_code,precipitation_probability,cloud_cover" +
                        "&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset,precipitation_probability_max" +
                        "&timezone=auto&forecast_days=3"

                val conn = (URL(weatherUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 8000
                }
                val root = JSONObject(conn.inputStream.bufferedReader().readText())
                conn.disconnect()

                val tzId = root.optString("timezone", "")
                val cityClockStr = formatCityLocalTime(tzId)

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
                val dewPointC = current.optDouble("dew_point_2m", tempC - ((100 - humidity) / 5.0))
                val windKmh = current.getDouble("wind_speed_10m")
                val windDirDeg = current.optInt("wind_direction_10m", 315)
                val windGustKmh = current.optDouble("wind_gusts_10m", windKmh * 1.35)
                val precipMm = current.optDouble("precipitation", 0.0)
                val uvIndex = current.optDouble("uv_index", 3.0)
                val cloudCover = current.optInt("cloud_cover", 15)
                val pressureHpa = current.optDouble("pressure_msl", 1013.0).toInt()
                val visibilityKm = (current.optDouble("visibility", 10000.0) / 1000.0).coerceIn(0.1, 50.0)
                val isDay = current.optInt("is_day", 1) == 1
                val code = current.getInt("weather_code")

                val daily = root.getJSONObject("daily")
                val highC = daily.getJSONArray("temperature_2m_max").getDouble(0)
                val lowC = daily.getJSONArray("temperature_2m_min").getDouble(0)
                val sunriseIso = daily.getJSONArray("sunrise").getString(0)
                val sunsetIso = daily.getJSONArray("sunset").getString(0)
                val precipChance = daily.getJSONArray("precipitation_probability_max").optInt(0, 0)
                val golden = checkIsGoldenHour(sunriseIso, sunsetIso)
                val sunriseShort = sunriseIso.substringAfter("T").take(5)
                val sunsetShort = sunsetIso.substringAfter("T").take(5)
                val moonAge = computeMoonAgeDays()
                val moonPhase = moonAgeToLabel(moonAge)
                val windDir = degreesToCompass(windDirDeg)
                val precipLabel = classifyPrecipIntensity(precipMm, code)
                val daylightPct = computeDaylightProgressPct(sunriseIso, sunsetIso)

                val dailyDates = daily.getJSONArray("time")
                val dailyCodes = daily.getJSONArray("weather_code")
                val dailyMaxs = daily.getJSONArray("temperature_2m_max")
                val dailyMins = daily.getJSONArray("temperature_2m_min")
                val dailyProbs = daily.optJSONArray("precipitation_probability_max")
                val threeDays = ArrayList<DailyForecastDay>()
                for (dIdx in 0 until minOf(3, dailyDates.length())) {
                    val dLabel = if (dIdx == 0) "Today" else formatShortDayName(dailyDates.getString(dIdx))
                    val dCond = resolveSmartCondition(
                        wmoCode = dailyCodes.getInt(dIdx),
                        isDay = true,
                        cloudCoverPct = 30,
                        precipMm = 0.0,
                        visibilityKm = visibilityKm,
                        humidity = humidity
                    )
                    threeDays.add(
                        DailyForecastDay(
                            dayLabel = dLabel,
                            highC = dailyMaxs.getDouble(dIdx),
                            lowC = dailyMins.getDouble(dIdx),
                            precipProb = dailyProbs?.optInt(dIdx, 0) ?: 0,
                            condition = dCond
                        )
                    )
                }

                val hourlyObj = root.getJSONObject("hourly")
                val timesArr = hourlyObj.getJSONArray("time")
                val tempsArr = hourlyObj.getJSONArray("temperature_2m")
                val codesArr = hourlyObj.getJSONArray("weather_code")
                val probArr = hourlyObj.optJSONArray("precipitation_probability")
                val hrCloudsArr = hourlyObj.optJSONArray("cloud_cover")

                val currentHourPrefix = SimpleDateFormat("yyyy-MM-dd'T'HH", Locale.US).format(Date())
                var startIdx = 0
                for (i in 0 until timesArr.length()) {
                    if (timesArr.getString(i).startsWith(currentHourPrefix)) {
                        startIdx = i
                        break
                    }
                }

                val slots = ArrayList<HourlySlot>()
                var peakProb = -1
                var peakHourStr = ""
                for (offset in 0 until 6) {
                    val idx = (startIdx + offset).coerceAtMost(timesArr.length() - 1)
                    val timeStr = timesArr.getString(idx)
                    val hrLabel = if (offset == 0) "Now" else timeStr.substringAfter("T").take(5)
                    val probVal = probArr?.optInt(idx, 0) ?: 0
                    if (probVal > peakProb) {
                        peakProb = probVal
                        peakHourStr = hrLabel
                    }
                    val hrCloud = hrCloudsArr?.optInt(idx, cloudCover) ?: cloudCover
                    val hrCond = resolveSmartCondition(
                        wmoCode = codesArr.getInt(idx),
                        isDay = isDay,
                        cloudCoverPct = hrCloud,
                        precipMm = if (offset == 0) precipMm else 0.0,
                        visibilityKm = visibilityKm,
                        humidity = humidity
                    )
                    slots.add(
                        HourlySlot(
                            hourLabel = hrLabel,
                            tempC = tempsArr.getDouble(idx),
                            condition = hrCond,
                            precipProb = probVal
                        )
                    )
                }

                val peakWindowStr = if (peakProb >= 35) {
                    "Peak Rain: $peakProb% around $peakHourStr"
                } else {
                    "Peak Wind: ${windGustKmh.toInt()} km/h $windDir"
                }

                val effectiveCloud = maxOf(cloudCover, hrCloudsArr?.optInt(startIdx, cloudCover) ?: cloudCover)
                val mappedCond = resolveSmartCondition(
                    wmoCode = code,
                    isDay = isDay,
                    cloudCoverPct = effectiveCloud,
                    precipMm = precipMm,
                    visibilityKm = visibilityKm,
                    humidity = humidity
                )
                val starGazingLive = !isDay && effectiveCloud <= 20 && (code == 0 || code == 1)
                val heatWaveLive = tempC >= 38.0 || feelsC >= 40.0 || highC >= 40.0
                val finalCond = if (starGazingLive) "star_gazing" else mappedCond

                val alertBanner = when {
                    heatWaveLive -> "ALERT: Extreme Heat • Hydrate & avoid midday sun"
                    code in 95..99 -> "ALERT: Thunderstorm • Stay indoors & clear of tall trees"
                    precipMm >= 7.5 || code in listOf(65, 82) -> "ALERT: Heavy Rain • Watch for slippery roads"
                    windGustKmh >= 45.0 -> "ALERT: Strong Gusts (${windGustKmh.toInt()} km/h)"
                    visibilityKm < 1.0 -> "ALERT: Dense Fog • Low visibility (<1 km)"
                    uvIndex >= 8.0 && isDay -> "ALERT: High UV (${uvIndex.toInt()}) • Wear sunglasses & SPF"
                    aqiUs >= 151 -> "ALERT: Poor Air Quality (AQI $aqiUs)"
                    else -> ""
                }

                val smartAdvice = when {
                    finalCond == "rain" || finalCond == "drizzle" || precipChance >= 50 -> "Carry umbrella & allow extra commute time"
                    finalCond == "fog" || finalCond == "mist" -> "Low beam lights & gentle speed advised"
                    heatWaveLive -> "Drink water regularly & stay in shade"
                    tempC < 15.0 -> "Warm jacket recommended"
                    windKmh >= 24.0 -> "Breezy conditions • Secure loose items"
                    else -> "Great conditions • Enjoy your day"
                }

                val firstProb = slots.firstOrNull()?.precipProb ?: precipChance
                val nextProb = slots.getOrNull(2)?.precipProb ?: firstProb
                val precipTrend = when {
                    nextProb - firstProb >= 20 -> "Rising"
                    firstProb - nextProb >= 20 -> "Easing"
                    firstProb >= 50 -> "Likely"
                    else -> "Steady"
                }

                val comfortNote = when {
                    heatWaveLive -> "Extreme Heat"
                    humidity >= 75 && feelsC >= 30.0 -> "Warm & Humid"
                    windKmh >= 24.0 -> "Breezy ($windDir)"
                    effectiveCloud >= 65 -> "Overcast ($effectiveCloud%)"
                    tempC in 18.0..29.0 -> "Pleasant"
                    tempC < 18.0 -> "Cool Air"
                    else -> "Warm & Clear"
                }

                val snapshot = WeatherSnapshot(
                    areaAndCity = areaCityName,
                    cityLocalTime = cityClockStr,
                    alertBannerText = alertBanner,
                    smartAdviceText = smartAdvice,
                    peakWindowText = peakWindowStr,
                    condition = finalCond,
                    tempC = tempC,
                    feelsLikeC = feelsC,
                    highC = highC,
                    lowC = lowC,
                    humidity = humidity,
                    dewPointC = dewPointC,
                    windKmh = windKmh,
                    windDirLabel = windDir,
                    windGustKmh = windGustKmh,
                    uvIndex = uvIndex,
                    precipChance = precipChance,
                    precipIntensityLabel = precipLabel,
                    precipTrendLabel = precipTrend,
                    comfortNote = comfortNote,
                    daylightProgressPct = daylightPct,
                    aqiUs = aqiUs,
                    pressureHpa = pressureHpa,
                    visibilityKm = visibilityKm,
                    cloudCoverPct = effectiveCloud,
                    sunriseTime = sunriseShort,
                    sunsetTime = sunsetShort,
                    moonPhaseLabel = moonPhase,
                    moonAgeDays = moonAge,
                    isDay = isDay,
                    isGoldenHour = golden && effectiveCloud < 50,
                    isStarGazingPossible = starGazingLive,
                    isHeatWave = heatWaveLive,
                    hourly = slots,
                    dailyDays = threeDays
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

    private fun formatCityLocalTime(tzId: String): String {
        return try {
            if (tzId.isBlank()) return ""
            val tz = TimeZone.getTimeZone(tzId)
            val sdf = SimpleDateFormat("hh:mm a", Locale.US).apply {
                timeZone = tz
            }
            sdf.format(Date())
        } catch (_: Exception) {
            ""
        }
    }

    private fun formatShortDayName(isoDate: String): String {
        return try {
            val inFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            val parsed = inFmt.parse(isoDate) ?: return isoDate
            SimpleDateFormat("EEE", Locale.US).format(parsed)
        } catch (_: Exception) {
            isoDate
        }
    }

    private fun resolveSmartCondition(
        wmoCode: Int,
        isDay: Boolean,
        cloudCoverPct: Int,
        precipMm: Double,
        visibilityKm: Double = 10.0,
        humidity: Int = 55
    ): String {
        return when {
            wmoCode in 95..99 -> "thunder"
            wmoCode in 71..77 || wmoCode in 85..86 -> "snow"
            precipMm > 0.0 || wmoCode in 61..67 || wmoCode in 80..82 -> "rain"
            wmoCode in 51..57 -> "drizzle"
            wmoCode in 45..48 -> if (visibilityKm < 1.2) "fog" else "mist"
            humidity >= 85 && visibilityKm in 1.2..4.5 -> "mist"
            cloudCoverPct >= 65 || wmoCode == 3 -> "clouds"
            cloudCoverPct >= 22 || wmoCode in 1..2 -> "partly_cloudy"
            wmoCode == 0 -> if (isDay) "sunny" else "night_clear"
            else -> if (cloudCoverPct >= 50) "clouds" else if (isDay) "sunny" else "night_clear"
        }
    }

    private fun degreesToCompass(deg: Int): String {
        val dirs = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        val idx = (((deg % 360) + 360) % 360 / 45.0).toInt() % 8
        return dirs[idx]
    }

    private fun classifyPrecipIntensity(mm: Double, code: Int): String {
        return when {
            code in 71..77 || code in 85..86 -> "Snowfall"
            code in 95..99 -> "Storm Rain"
            mm >= 7.5 || code in listOf(65, 82) -> "Heavy Rain"
            mm >= 2.0 || code in listOf(63, 81) -> "Moderate Rain"
            mm > 0.0 || code in listOf(51, 53, 55, 61, 80) -> "Light Rain"
            else -> "Dry Sky"
        }
    }

    private fun computeDaylightProgressPct(sunriseIso: String, sunsetIso: String): Int {
        return try {
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US)
            val now = System.currentTimeMillis()
            val sr = fmt.parse(sunriseIso)?.time ?: return 50
            val ss = fmt.parse(sunsetIso)?.time ?: return 50
            if (ss <= sr) return 50
            (((now - sr).toDouble() / (ss - sr).toDouble()) * 100.0).toInt().coerceIn(0, 100)
        } catch (_: Exception) {
            50
        }
    }

    private fun computeMoonAgeDays(): Double {
        val synodicDays = 29.53058867
        val knownNewMoonMs = 947182440000L
        val daysSince = ((System.currentTimeMillis() - knownNewMoonMs) / 86_400_000.0) % synodicDays
        return if (daysSince < 0) daysSince + synodicDays else daysSince
    }

    private fun moonAgeToLabel(age: Double): String {
        val d = age.toInt()
        return when {
            age < 1.85 -> "Day $d • New"
            age < 7.38 -> "Day $d • Crescent"
            age < 9.23 -> "Day $d • 1st Qtr"
            age < 14.77 -> "Day $d • Gibbous"
            age < 16.61 -> "Day $d • Full"
            age < 22.15 -> "Day $d • Waning Gib"
            age < 23.99 -> "Day $d • Last Qtr"
            else -> "Day $d • Waning"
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

        val isStale = bestLast == null || (System.currentTimeMillis() - bestLast.time) > 120_000L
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

    override fun onDestroy() {
        super.onDestroy()
        if (isReceiverRegistered) {
            try {
                unregisterReceiver(receiver)
            } catch (_: Exception) {
            }
            isReceiverRegistered = false
        }
        weatherCycleJob?.cancel()
        liveFetchJob?.cancel()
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

private data class NaturalCloud(
    var xRatio: Float,
    val yRatio: Float,
    val scale: Float,
    val dir: Float,
    val speed: Float,
    val stormTone: Boolean
)

private data class StarNode(
    val xRatio: Float,
    val yRatio: Float,
    val radius: Float,
    val phase: Float,
    val speed: Float
)

private data class ShootingStar(
    var active: Boolean = false,
    var x: Float = 0f,
    var y: Float = 0f,
    var vx: Float = 0f,
    var vy: Float = 0f,
    var life: Float = 0f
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
    private val onLiveSyncRequested: (() -> Unit)? = null
) : View(context) {

    private val prefs = context.getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
    private var notchStyle = 0
    private var notchWidth = 580f
    private var notchHeight = 114f
    private var isExpanded = false
    private var expandAnimProgress = 0f
    private var expandAnimator: ValueAnimator? = null
    private var statusNote: String? = null
    private var frameAnimator: ValueAnimator? = null
    private var battery = BatteryTelemetry()

    private val clearSurfacePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(168, 10, 15, 24)
        style = Paint.Style.FILL
    }
    private val expandedClearCardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(242, 10, 15, 24)
        style = Paint.Style.FILL
    }
    private val earpieceSlotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(165, 36, 42, 54)
        style = Paint.Style.FILL
    }
    private val borderOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(175, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1.8f
    }
    private val innerRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(55, 190, 220, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1.0f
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
        setShadowLayer(9f, 0f, 2f, Color.argb(235, 0, 0, 0))
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.RIGHT
        setShadowLayer(9f, 0f, 2f, Color.argb(235, 0, 0, 0))
    }

    private val particles = ArrayList<Particle>()
    private val naturalClouds = ArrayList<NaturalCloud>()
    private val windRibbons = ArrayList<WindRibbon>()
    private val starField = ArrayList<StarNode>()
    private val shootingStar = ShootingStar()
    private val clipPath = Path()
    private var animPhase = 0f
    private var lightningFlashAlpha = 0

    private var snapshot = WeatherSnapshot(
        areaAndCity = "Detecting GPS Area...",
        cityLocalTime = "",
        alertBannerText = "",
        smartAdviceText = "Carry light comfort layers",
        peakWindowText = "Peak Wind: 18 km/h NW",
        condition = "partly_cloudy",
        tempC = 25.0,
        feelsLikeC = 26.0,
        highC = 28.0,
        lowC = 17.0,
        humidity = 54,
        dewPointC = 15.0,
        windKmh = 12.0,
        windDirLabel = "NW",
        windGustKmh = 18.0,
        uvIndex = 4.0,
        precipChance = 10,
        precipIntensityLabel = "Dry Sky",
        precipTrendLabel = "Steady",
        comfortNote = "Pleasant",
        daylightProgressPct = 42,
        aqiUs = 42,
        pressureHpa = 1013,
        visibilityKm = 10.0,
        cloudCoverPct = 35,
        sunriseTime = "06:45",
        sunsetTime = "17:40",
        moonPhaseLabel = "Day 2 • Crescent",
        moonAgeDays = 2.0,
        isDay = true,
        isGoldenHour = false,
        isStarGazingPossible = false,
        isHeatWave = false,
        hourly = listOf(
            HourlySlot("Now", 25.0, "partly_cloudy", 10),
            HourlySlot("+1h", 26.0, "partly_cloudy", 10),
            HourlySlot("+2h", 25.0, "clouds", 15),
            HourlySlot("+3h", 23.0, "clouds", 20),
            HourlySlot("+4h", 21.0, "night_clear", 5),
            HourlySlot("+5h", 19.0, "night_clear", 5)
        ),
        dailyDays = listOf(
            DailyForecastDay("Today", 28.0, 17.0, 10, "partly_cloudy"),
            DailyForecastDay("Sat", 29.0, 18.0, 15, "sunny"),
            DailyForecastDay("Sun", 27.0, 17.0, 20, "clouds")
        )
    )

    init {
        initWindRibbons()
        initStarField()
        loadPrefsAndUpdate()
        frameAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 16
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                if (!isAttachedToWindow) return@addUpdateListener
                animPhase += 0.016f
                if (animPhase > 628f) animPhase = 0f
                updateCloudsMotion()
                updateWindRibbons()
                updateShootingStar()
                updateNaturalParticles()
                invalidate()
            }
            start()
        }
    }

    fun stopAnimator() {
        frameAnimator?.cancel()
        frameAnimator = null
        expandAnimator?.cancel()
        expandAnimator = null
    }

    private fun initWindRibbons() {
        windRibbons.clear()
        windRibbons.add(WindRibbon(0.0f, 0.28f, 5.0f, 0.018f, 200, 2.6f))
        windRibbons.add(WindRibbon(1.7f, 0.50f, 6.5f, 0.022f, 240, 3.0f))
        windRibbons.add(WindRibbon(3.4f, 0.72f, 4.5f, 0.015f, 185, 2.4f))
        windRibbons.add(WindRibbon(4.9f, 0.38f, 5.5f, 0.020f, 210, 2.6f))
    }

    private fun initStarField() {
        starField.clear()
        for (i in 0 until 26) {
            starField.add(
                StarNode(
                    xRatio = Random.nextFloat() * 0.86f + 0.07f,
                    yRatio = Random.nextFloat() * 0.76f + 0.12f,
                    radius = 1.05f + Random.nextFloat() * 1.85f,
                    phase = Random.nextFloat() * 6.28f,
                    speed = 1.6f + Random.nextFloat() * 2.4f
                )
            )
        }
    }

    private fun rebuildCloudDeck(cond: String) {
        naturalClouds.clear()
        val storm = cond == "thunder"
        when (cond) {
            "clouds", "thunder" -> {
                naturalClouds.add(NaturalCloud(0.08f, 0.50f, 1.05f, +1f, 0.0012f, storm))
                naturalClouds.add(NaturalCloud(0.52f, 0.56f, 1.18f, -1f, 0.0010f, storm))
                naturalClouds.add(NaturalCloud(0.88f, 0.44f, 0.96f, +1f, 0.0011f, storm))
            }
            "partly_cloudy" -> {
                naturalClouds.add(NaturalCloud(0.42f, 0.58f, 1.04f, +1f, 0.0011f, false))
                naturalClouds.add(NaturalCloud(0.82f, 0.52f, 0.92f, -1f, 0.0009f, false))
            }
            "rain", "drizzle", "snow", "hail" -> {
                naturalClouds.add(NaturalCloud(0.26f, 0.30f, 0.98f, +1f, 0.0011f, storm))
                naturalClouds.add(NaturalCloud(0.74f, 0.32f, 1.02f, -1f, 0.0009f, storm))
            }
            else -> {
                naturalClouds.add(NaturalCloud(0.35f, 0.50f, 0.88f, +1f, 0.0009f, false))
                naturalClouds.add(NaturalCloud(0.78f, 0.54f, 0.84f, -1f, 0.0008f, false))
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
        if (forced.isNotEmpty()) {
            return when (forced) {
                "clear" -> "sunny"
                "thunderstorm" -> "thunder"
                "dusty" -> "dust"
                else -> forced
            }
        }
        return when {
            snapshot.condition == "sunny" && snapshot.cloudCoverPct >= 65 -> "clouds"
            snapshot.condition == "sunny" && snapshot.cloudCoverPct >= 22 -> "partly_cloudy"
            else -> snapshot.condition
        }
    }

    private fun effectiveMoonAgeDays(): Double {
        val overrideAge = prefs.getFloat("debug_moon_age_override", -1f)
        return if (overrideAge >= 0f) overrideAge.toDouble() else snapshot.moonAgeDays
    }

    private fun moonAgeToLabel(age: Double): String {
        val d = age.toInt()
        return when {
            age < 1.85 -> "Day $d • New"
            age < 7.38 -> "Day $d • Crescent"
            age < 9.23 -> "Day $d • 1st Qtr"
            age < 14.77 -> "Day $d • Gibbous"
            age < 16.61 -> "Day $d • Full"
            age < 22.15 -> "Day $d • Waning Gib"
            age < 23.99 -> "Day $d • Last Qtr"
            else -> "Day $d • Waning"
        }
    }

    private fun isGoldenHourActive(): Boolean {
        val cond = activeWeatherCondition()
        return cond == "golden_hour" || (cond == "sunny" && snapshot.isGoldenHour)
    }

    private fun isHeatWaveActive(): Boolean {
        val cond = activeWeatherCondition()
        return cond == "heat_wave" || snapshot.isHeatWave || snapshot.tempC >= 38.0 || snapshot.feelsLikeC >= 40.0
    }

    private fun isStarGazingActive(): Boolean {
        val cond = activeWeatherCondition()
        return cond == "star_gazing" || (cond == "night_clear" && snapshot.isStarGazingPossible && snapshot.cloudCoverPct <= 20)
    }

    private fun formatTemp(tempC: Double): String {
        val useF = prefs.getBoolean("use_fahrenheit", false)
        val value = if (useF) (tempC * 9.0 / 5.0) + 32.0 else tempC
        return "${value.toInt()}°"
    }

    private fun aqiRatingLabel(aqi: Int): String {
        return when {
            aqi <= 50 -> "Good"
            aqi <= 100 -> "Moderate"
            aqi <= 150 -> "Sensitive"
            else -> "Unhealthy"
        }
    }

    private fun uvRatingLabel(uv: Double): String {
        return when {
            uv >= 8.0 -> "High"
            uv >= 3.0 -> "Mod"
            else -> "Low"
        }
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

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val density = resources.displayMetrics.density
        val targetW = maxOf(notchWidth * 1.78f, 366f * density)
        val targetH = maxOf(notchHeight * 7.4f, 316f * density)
        val w = (notchWidth + (targetW - notchWidth) * expandAnimProgress).toInt().coerceAtLeast(120)
        val h = (notchHeight + (targetH - notchHeight) * expandAnimProgress).toInt().coerceAtLeast(48)
        setMeasuredDimension(w, h)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN) {
            if (isExpanded && event.y < height * 0.28f && event.x < width * 0.65f) {
                onLiveSyncRequested?.invoke()
                return true
            }
            isExpanded = !isExpanded
            particles.clear()
            expandAnimator?.cancel()
            val target = if (isExpanded) 1f else 0f
            expandAnimator = ValueAnimator.ofFloat(expandAnimProgress, target).apply {
                duration = 280
                interpolator = OvershootInterpolator(0.55f)
                addUpdateListener {
                    expandAnimProgress = it.animatedValue as Float
                    requestLayout()
                    invalidate()
                }
                start()
            }
            return true
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val rect = RectF(0f, 0f, w, h)
        val basePaint = if (expandAnimProgress > 0.5f) expandedClearCardPaint else clearSurfacePaint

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
                drawWeatherLayer(canvas, mainRect)
                drawNaturalGlassFinish(canvas, mainRect, h / 2f, isClassicNotch = false)
                canvas.restore()
                drawBatteryEdgeGlow(canvas, mainRect, h / 2f, isClassicNotch = false)
            }
            3 -> {
                val capW = if (expandAnimProgress > 0.5f) w else w * 0.84f
                val capRect = RectF((w - capW) / 2f, 0f, (w + capW) / 2f, h)
                clipPath.addRoundRect(capRect, h / 2f, h / 2f, Path.Direction.CW)

                canvas.drawPath(clipPath, basePaint)
                canvas.save()
                canvas.clipPath(clipPath)
                drawSeamlessAtmosphere(canvas, capRect)
                drawWeatherLayer(canvas, capRect)
                drawNaturalGlassFinish(canvas, capRect, h / 2f, isClassicNotch = false)
                canvas.restore()
                canvas.drawRoundRect(capRect, h / 2f, h / 2f, borderOutlinePaint)
                drawBatteryEdgeGlow(canvas, capRect, h / 2f, isClassicNotch = false)
            }
            else -> {
                val r = if (expandAnimProgress > 0.5f) 52f else h / 2f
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

        if (expandAnimProgress > 0.65f) {
            drawFullIosWeatherCard(canvas, w, h)
        } else {
            drawBoldAlignedReadout(canvas, w, h)
        }
    }

    private fun drawSeamlessAtmosphere(canvas: Canvas, rect: RectF) {
        val cond = activeWeatherCondition()
        val golden = isGoldenHourActive()
        val heatWave = isHeatWaveActive()

        val centerGlow = when {
            heatWave -> Color.argb(145, 255, 78, 28)
            golden -> Color.argb(140, 255, 148, 38)
            cond == "sunny" -> Color.argb(115, 255, 210, 12)
            cond == "partly_cloudy" -> Color.argb(115, 64, 156, 255)
            cond == "star_gazing" -> Color.argb(150, 28, 48, 114)
            cond == "night_clear" -> Color.argb(135, 36, 62, 132)
            cond == "clouds" -> Color.argb(115, 118, 136, 162)
            cond == "rain" || cond == "drizzle" -> Color.argb(125, 42, 128, 214)
            cond == "thunder" -> Color.argb(140, 88, 54, 148)
            cond == "snow" || cond == "hail" -> Color.argb(115, 130, 178, 232)
            cond == "fog" -> Color.argb(135, 142, 156, 174)
            cond == "mist" || cond == "haze" -> Color.argb(105, 178, 212, 228)
            cond == "smoke" -> Color.argb(120, 120, 126, 136)
            cond == "dust" -> Color.argb(135, 220, 136, 38)
            cond == "windy" -> Color.argb(115, 56, 162, 228)
            else -> Color.argb(95, 110, 135, 165)
        }

        val bgShader = RadialGradient(
            rect.centerX(),
            rect.centerY(),
            rect.width() * 0.62f,
            intArrayOf(centerGlow, Color.argb(40, Color.red(centerGlow), Color.green(centerGlow), Color.blue(centerGlow)), Color.TRANSPARENT),
            floatArrayOf(0.08f, 0.58f, 1.0f),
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
            rect.top + rect.height() * 0.42f,
            intArrayOf(
                Color.argb(66, 255, 255, 255),
                Color.argb(18, 210, 232, 255),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.55f, 1.0f),
            Shader.TileMode.CLAMP
        )
        val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = topSheen }
        if (isClassicNotch) {
            canvas.drawRect(rect.left, rect.top, rect.right, rect.top + rect.height() * 0.42f, sheenPaint)
        } else {
            canvas.drawRoundRect(rect, radius, radius, sheenPaint)
            val insetRect = RectF(rect.left + 2f, rect.top + 2f, rect.right - 2f, rect.bottom - 2f)
            val innerR = (radius - 2f).coerceAtLeast(0f)
            canvas.drawRoundRect(insetRect, innerR, innerR, innerRimPaint)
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

        val fontSize = (pillRect.height() * 0.48f).coerceIn(28f, 44f)
        tempPaint.textSize = fontSize
        badgePaint.textSize = fontSize * 0.90f
        badgePaint.color = when {
            battery.isCharging -> Color.parseColor("#32D74B")
            battery.percentage <= 20 -> Color.parseColor("#FF453A")
            else -> Color.parseColor("#F2F2F7")
        }

        val padX = (pillRect.width() * 0.06f).coerceIn(14f, 28f)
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
        val heatWave = isHeatWaveActive()

        val cityPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 30f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(5f, 0f, 1.5f, Color.BLACK)
        }
        val clockPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#30D158")
            textSize = 20f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(4f, 0f, 1f, Color.BLACK)
        }
        val bigTempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (heatWave) Color.parseColor("#FF9F0A") else Color.WHITE
            textSize = 56f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.RIGHT
            setShadowLayer(5f, 0f, 2f, Color.BLACK)
        }
        val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F2F2F7")
            textSize = 17.5f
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
            textSize = 18f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(3f, 0f, 1f, Color.BLACK)
        }
        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(110, 255, 255, 255)
            strokeWidth = 2f
        }

        val pad = 34f
        val titleLabel = statusNote ?: snapshot.areaAndCity
        canvas.drawText(titleLabel, pad, 48f, cityPaint)

        val baseCondName = when (cond) {
            "golden_hour" -> "Golden Hour"
            "partly_cloudy" -> "Partly Cloudy"
            "night_clear" -> "Clear Night"
            "star_gazing" -> "Star Gazing"
            "heat_wave" -> "Heat Wave"
            "thunder" -> "Thunderstorm"
            else -> cond.replaceFirstChar { it.uppercase() }
        }
        val clockTag = if (snapshot.cityLocalTime.isNotEmpty()) "🕒 ${snapshot.cityLocalTime}  •  " else ""
        canvas.drawText("$clockTag$baseCondName (${snapshot.cloudCoverPct}%)", pad, 74f, clockPaint)
        canvas.drawText(formatTemp(snapshot.tempC), w - pad, 76f, bigTempPaint)

        val adviceLine = if (snapshot.alertBannerText.isNotEmpty()) {
            snapshot.alertBannerText
        } else {
            "${snapshot.comfortNote} • ${snapshot.smartAdviceText}"
        }
        val advicePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (snapshot.alertBannerText.isNotEmpty()) Color.parseColor("#FF6961") else Color.parseColor("#FFD60A")
            textSize = 18.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(4f, 0f, 1.5f, Color.BLACK)
        }
        canvas.drawText(adviceLine, pad, 100f, advicePaint)

        val hlText = "H:${formatTemp(snapshot.highC)} L:${formatTemp(snapshot.lowC)} • Feels ${formatTemp(snapshot.feelsLikeC)} • Dew ${formatTemp(snapshot.dewPointC)}"
        canvas.drawText(hlText, pad, 126f, metaPaint)

        val moonInfo = if (prefs.getFloat("debug_moon_age_override", -1f) >= 0f) {
            moonAgeToLabel(effectiveMoonAgeDays())
        } else {
            snapshot.moonPhaseLabel
        }
        val astroText = "↑ ${snapshot.sunriseTime}  ↓ ${snapshot.sunsetTime} (${snapshot.daylightProgressPct}%) • $moonInfo"
        canvas.drawText(astroText, pad, 150f, metaPaint)

        val barLeft = pad
        val barRight = w - pad
        val barTop = 158f
        val barBottom = 164f
        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(65, 255, 255, 255) }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (golden || cond == "sunny") Color.parseColor("#FFD60A") else Color.parseColor("#64D2FF")
        }
        canvas.drawRoundRect(RectF(barLeft, barTop, barRight, barBottom), 3f, 3f, trackPaint)
        val progFrac = (snapshot.daylightProgressPct.coerceIn(0, 100)) / 100f
        canvas.drawRoundRect(RectF(barLeft, barTop, barLeft + (barRight - barLeft) * progFrac, barBottom), 3f, 3f, fillPaint)

        val envText = "AQI ${snapshot.aqiUs} (${aqiRatingLabel(snapshot.aqiUs)}) • UV ${snapshot.uvIndex.toInt()} (${uvRatingLabel(snapshot.uvIndex)}) • ${snapshot.peakWindowText}"
        canvas.drawText(envText, pad, 184f, metaPaint)

        val chargeStateLabel = if (battery.isCharging) "Charging" else if (battery.percentage <= 20) "Low Battery" else "Normal"
        val battLine = "Rain ${snapshot.precipChance}% (${snapshot.precipTrendLabel}) • Hum ${snapshot.humidity}% • Bat ${battery.percentage}% ($chargeStateLabel)"
        canvas.drawText(battLine, pad, 206f, battPaint)

        val divY = 218f
        canvas.drawLine(pad, divY, w - pad, divY, dividerPaint)

        val slots = snapshot.hourly
        if (slots.isNotEmpty()) {
            val colWidth = (w - pad * 2f) / slots.size
            val hrPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#E5E5EA")
                textSize = 18f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 16.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            val slotTempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 21.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }

            slots.forEachIndexed { idx, slot ->
                val cx = pad + colWidth * idx + (colWidth / 2f)
                canvas.drawText(slot.hourLabel, cx, divY + 24f, hrPaint)
                val shortCond = when (slot.condition) {
                    "sunny" -> "SUN"
                    "partly_cloudy" -> "PCLD"
                    "night_clear" -> "MOON"
                    "star_gazing" -> "STAR"
                    "clouds" -> "CLD"
                    "rain", "drizzle" -> "${slot.precipProb}%"
                    "snow", "hail" -> "SNOW"
                    "thunder" -> "STRM"
                    "fog" -> "FOG"
                    "mist" -> "MIST"
                    else -> "HAZE"
                }
                iconPaint.color = when (slot.condition) {
                    "sunny", "partly_cloudy" -> Color.parseColor("#FFD60A")
                    "night_clear", "star_gazing" -> Color.parseColor("#A5C8FF")
                    "mist" -> Color.parseColor("#8CE8FF")
                    "fog" -> Color.parseColor("#D1D1D6")
                    else -> Color.parseColor("#64D2FF")
                }
                canvas.drawText(shortCond, cx, divY + 46f, iconPaint)
                canvas.drawText(formatTemp(slot.tempC), cx, divY + 70f, slotTempPaint)
            }
        }

        val days = snapshot.dailyDays
        if (days.isNotEmpty() && h > 305f) {
            val dayY = divY + 86f
            canvas.drawLine(pad, dayY - 8f, w - pad, dayY - 8f, dividerPaint)
            val dayColW = (w - pad * 2f) / days.size
            val dayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#A5C8FF")
                textSize = 18.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            days.forEachIndexed { dIdx, d ->
                val dcx = pad + dayColW * dIdx + (dayColW / 2f)
                val rainTag = if (d.precipProb >= 30) " ${d.precipProb}%" else ""
                canvas.drawText(
                    "${d.dayLabel}: ${formatTemp(d.highC)}/${formatTemp(d.lowC)}$rainTag",
                    dcx,
                    dayY + 14f,
                    dayPaint
                )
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

    private fun drawNaturalCloud(canvas: Canvas, cx: Float, cy: Float, scale: Float, stormTone: Boolean) {
        val driftX = sin(animPhase * 0.85f + cx * 0.02f) * 3f
        val x = cx + driftX
        val s = scale * (1.0f + 0.025f * sin(animPhase * 1.1f + cx * 0.04f))

        val baseColor = if (stormTone) Color.argb(185, 76, 86, 106) else Color.argb(180, 174, 188, 206)
        val bodyColor = if (stormTone) Color.argb(215, 108, 118, 138) else Color.argb(225, 228, 236, 246)
        val highlightColor = if (stormTone) Color.argb(200, 152, 162, 180) else Color.argb(245, 255, 255, 255)

        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = baseColor }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bodyColor }
        val hiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = highlightColor }

        canvas.drawRoundRect(
            RectF(x - 22f * s, cy + 2f * s, x + 22f * s, cy + 12f * s),
            7f * s,
            7f * s,
            basePaint
        )

        canvas.drawCircle(x - 15f * s, cy + 2f * s, 9.5f * s, bodyPaint)
        canvas.drawCircle(x + 15f * s, cy + 2.5f * s, 9f * s, bodyPaint)
        canvas.drawCircle(x - 5f * s, cy - 3.5f * s, 12.5f * s, bodyPaint)
        canvas.drawCircle(x + 7f * s, cy - 2.5f * s, 11f * s, bodyPaint)
        canvas.drawCircle(x, cy + 3f * s, 11.5f * s, bodyPaint)

        canvas.drawCircle(x - 6f * s, cy - 5.5f * s, 9.5f * s, hiPaint)
        canvas.drawCircle(x + 6.5f * s, cy - 4.5f * s, 8.2f * s, hiPaint)
        canvas.drawCircle(x - 15.5f * s, cy + 0.5f * s, 6.8f * s, hiPaint)
    }

    private fun updateCloudsMotion() {
        val cond = activeWeatherCondition()
        if (naturalClouds.isEmpty()) {
            rebuildCloudDeck(cond)
        }
        naturalClouds.forEach { cloud ->
            cloud.xRatio += cloud.dir * cloud.speed
            if (cloud.dir > 0f && cloud.xRatio > 1.22f) {
                cloud.xRatio = -0.22f
            } else if (cloud.dir < 0f && cloud.xRatio < -0.22f) {
                cloud.xRatio = 1.22f
            }
        }
    }

    private fun updateWindRibbons() {
        windRibbons.forEach { ribbon ->
            ribbon.phaseOffset += ribbon.speed
            if (ribbon.phaseOffset > 628f) ribbon.phaseOffset = 0f
        }
    }

    private fun updateShootingStar() {
        val w = width.toFloat().coerceAtLeast(120f)
        val h = height.toFloat().coerceAtLeast(48f)
        if (!shootingStar.active) {
            if ((activeWeatherCondition() == "star_gazing" || isStarGazingActive()) && Random.nextInt(95) == 0) {
                shootingStar.active = true
                shootingStar.x = w * (0.28f + Random.nextFloat() * 0.45f)
                shootingStar.y = h * (0.14f + Random.nextFloat() * 0.25f)
                shootingStar.vx = 5.2f + Random.nextFloat() * 2.4f
                shootingStar.vy = 1.9f + Random.nextFloat() * 1.1f
                shootingStar.life = 1.0f
            }
        } else {
            shootingStar.x += shootingStar.vx
            shootingStar.y += shootingStar.vy
            shootingStar.life -= 0.055f
            if (shootingStar.life <= 0f || shootingStar.x > w || shootingStar.y > h) {
                shootingStar.active = false
            }
        }
    }

    private fun drawStarFieldAndMeteor(canvas: Canvas, rect: RectF, includeShootingStar: Boolean) {
        val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        starField.forEach { s ->
            val sx = rect.left + rect.width() * s.xRatio
            val sy = rect.top + rect.height() * s.yRatio
            val twinkle = 0.45f + 0.55f * ((sin(animPhase * s.speed + s.phase) + 1f) * 0.5f)
            val alpha = (twinkle * 245f).toInt().coerceIn(55, 250)

            starPaint.color = Color.argb((alpha * 0.28f).toInt().coerceIn(15, 95), 185, 215, 255)
            canvas.drawCircle(sx, sy, s.radius * 2.3f, starPaint)

            starPaint.color = Color.argb(alpha, 245, 248, 255)
            canvas.drawCircle(sx, sy, s.radius, starPaint)
        }

        if (includeShootingStar && shootingStar.active && shootingStar.life > 0f) {
            val tailX = shootingStar.x - shootingStar.vx * 5.5f
            val tailY = shootingStar.y - shootingStar.vy * 5.5f
            val alpha = (shootingStar.life * 255f).toInt().coerceIn(0, 255)
            val meteorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeWidth = 2.4f
                shader = LinearGradient(
                    tailX,
                    tailY,
                    shootingStar.x,
                    shootingStar.y,
                    intArrayOf(Color.TRANSPARENT, Color.argb(alpha, 190, 222, 255), Color.argb(alpha, 255, 255, 255)),
                    floatArrayOf(0f, 0.65f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawLine(tailX, tailY, shootingStar.x, shootingStar.y, meteorPaint)
            starPaint.color = Color.argb(alpha, 255, 255, 255)
            canvas.drawCircle(shootingStar.x, shootingStar.y, 2.3f, starPaint)
        }
    }

    private fun drawRealisticMoon(canvas: Canvas, mx: Float, my: Float, radius: Float) {
        val moonAge = effectiveMoonAgeDays().coerceIn(0.0, 29.53)
        val synodic = 29.53058867
        val phaseAngle = (moonAge / synodic) * Math.PI * 2.0
        val illumination = ((1.0 - cos(phaseAngle)) * 0.5).toFloat().coerceIn(0.03f, 1.0f)
        val isWaxing = moonAge <= synodic * 0.5

        val glowPulse = 1.0f + 0.06f * sin(animPhase * 1.9f)
        val floatY = my + sin(animPhase * 1.1f) * 1.6f
        val r = radius * 1.12f

        val outerGlowRadius = r * (2.6f + illumination * 0.55f) * glowPulse
        val outerGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                mx,
                floatY,
                outerGlowRadius,
                intArrayOf(
                    Color.argb((180 + (illumination * 65).toInt()).coerceIn(0, 248), 242, 250, 255),
                    Color.argb((110 + (illumination * 45).toInt()).coerceIn(0, 180), 178, 214, 255),
                    Color.argb(52, 124, 170, 240),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.34f, 0.68f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(mx, floatY, outerGlowRadius, outerGlow)

        canvas.save()
        val moonClip = Path().apply {
            addCircle(mx, floatY, r, Path.Direction.CW)
        }
        canvas.clipPath(moonClip)

        val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                mx - r * 0.26f,
                floatY - r * 0.26f,
                r * 1.28f,
                intArrayOf(
                    Color.parseColor("#FFFFFF"),
                    Color.parseColor("#E8EEF6"),
                    Color.parseColor("#C8D1DE"),
                    Color.parseColor("#9DA9BA")
                ),
                floatArrayOf(0f, 0.42f, 0.78f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(mx, floatY, r, discPaint)

        val mariaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(108, 126, 136, 152)
        }
        canvas.drawCircle(mx - r * 0.42f, floatY - r * 0.22f, r * 0.24f, mariaPaint)
        canvas.drawCircle(mx + r * 0.38f, floatY - r * 0.32f, r * 0.20f, mariaPaint)
        canvas.drawCircle(mx + r * 0.44f, floatY + r * 0.28f, r * 0.23f, mariaPaint)
        canvas.drawCircle(mx - r * 0.36f, floatY + r * 0.38f, r * 0.19f, mariaPaint)
        canvas.drawCircle(mx + r * 0.04f, floatY + r * 0.44f, r * 0.17f, mariaPaint)

        val craters = arrayOf(
            floatArrayOf(-0.56f, -0.34f, 0.14f, 0.3f),
            floatArrayOf(-0.18f, -0.58f, 0.13f, 1.1f),
            floatArrayOf(0.26f, -0.54f, 0.15f, 2.0f),
            floatArrayOf(0.60f, -0.22f, 0.14f, 2.8f),
            floatArrayOf(-0.62f, 0.14f, 0.15f, 0.7f),
            floatArrayOf(-0.28f, 0.22f, 0.16f, 1.7f),
            floatArrayOf(0.14f, -0.14f, 0.13f, 2.4f),
            floatArrayOf(0.48f, 0.24f, 0.15f, 3.2f),
            floatArrayOf(-0.38f, 0.54f, 0.12f, 4.1f),
            floatArrayOf(0.08f, 0.56f, 0.14f, 4.8f),
            floatArrayOf(0.42f, 0.52f, 0.11f, 5.5f)
        )

        val floorPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val wallPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rimPaintLight = Paint(Paint.ANTI_ALIAS_FLAG)

        craters.forEach { c ->
            val cx = mx + r * c[0]
            val cy = floatY + r * c[1]
            val cr = r * c[2]

            rimPaintLight.color = Color.argb(175, 255, 255, 255)
            canvas.drawCircle(cx + cr * 0.16f, cy + cr * 0.16f, cr * 1.05f, rimPaintLight)

            wallPaint.shader = RadialGradient(
                cx - cr * 0.15f,
                cy - cr * 0.15f,
                cr * 1.1f,
                intArrayOf(
                    Color.argb(120, 142, 150, 164),
                    Color.argb(165, 106, 115, 130)
                ),
                floatArrayOf(0.2f, 1.0f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, cr, wallPaint)
            wallPaint.shader = null

            floorPaint.color = Color.argb(182, 86, 95, 110)
            canvas.drawCircle(cx - cr * 0.09f, cy - cr * 0.09f, cr * 0.74f, floorPaint)

            rimPaintLight.color = Color.argb(95, 235, 242, 252)
            canvas.drawCircle(cx + cr * 0.22f, cy + cr * 0.22f, cr * 0.22f, rimPaintLight)
        }

        if (illumination < 0.96f) {
            val shadowAmount = (1.0f - illumination).coerceIn(0.0f, 1.0f)
            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(214, 14, 20, 34)
                style = Paint.Style.FILL
            }
            if (isWaxing) {
                val litWidth = r * 2.0f * illumination
                val darkRightEdge = (mx + r) - litWidth
                canvas.drawRect(mx - r - 2f, floatY - r - 2f, darkRightEdge, floatY + r + 2f, shadowPaint)
            } else {
                val litWidth = r * 2.0f * illumination
                val darkLeftEdge = (mx - r) + litWidth
                canvas.drawRect(darkLeftEdge, floatY - r - 2f, mx + r + 2f, floatY + r + 2f, shadowPaint)
            }
            val terminatorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb((95 * shadowAmount).toInt().coerceIn(20, 120), 28, 38, 58)
            }
            val termX = if (isWaxing) (mx + r) - (r * 2.0f * illumination) else (mx - r) + (r * 2.0f * illumination)
            canvas.drawCircle(termX, floatY, r * 0.42f, terminatorPaint)
        }

        canvas.restore()

        val outerRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb((140 + (illumination * 105).toInt()).coerceIn(95, 245), 238, 247, 255)
            style = Paint.Style.STROKE
            strokeWidth = 1.6f
        }
        canvas.drawCircle(mx, floatY, r, outerRimPaint)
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
        val swayX = sx + sin(animPhase * 1.1f) * 3.0f
        val swayY = sy + cos(animPhase * 0.9f) * 1.5f
        val breath = 1.0f + 0.05f * sin(animPhase * 1.7f)
        val r = radius * breath

        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                swayX,
                swayY,
                r * 2.25f,
                intArrayOf(
                    Color.argb(250, 255, 248, 200),
                    Color.argb(205, 255, 214, 10),
                    Color.argb(85, 255, 149, 0),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.35f, 0.7f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(swayX, swayY, r * 2.25f, haloPaint)

        val rayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(160, 255, 232, 138)
            strokeWidth = 2.2f
            strokeCap = Paint.Cap.ROUND
        }
        for (i in 0 until 8) {
            val angle = animPhase * 0.55f + (i * Math.PI / 4.0)
            val x1 = swayX + (cos(angle) * (r * 0.75f)).toFloat()
            val y1 = swayY + (sin(angle) * (r * 0.75f)).toFloat()
            val x2 = swayX + (cos(angle) * (r * 1.55f)).toFloat()
            val y2 = swayY + (sin(angle) * (r * 1.55f)).toFloat()
            canvas.drawLine(x1, y1, x2, y2, rayPaint)
        }
    }

    private fun drawHeatWaveScene(canvas: Canvas, rect: RectF) {
        val heatWash = LinearGradient(
            rect.left,
            rect.top,
            rect.right,
            rect.bottom,
            intArrayOf(
                Color.argb(125, 255, 69, 24),
                Color.argb(105, 255, 149, 0),
                Color.argb(75, 255, 214, 10)
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        val washPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = heatWash }
        canvas.drawRect(rect, washPaint)

        drawSunnySun(canvas, rect.left + rect.width() * 0.24f, rect.centerY(), rect.height() * 0.33f)

        val shimmerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 2.0f
            color = Color.argb(135, 255, 180, 70)
        }
        for (i in 0 until 3) {
            val waveY = rect.top + rect.height() * (0.34f + i * 0.20f)
            val shimmerPath = Path()
            val steps = 20
            val startX = rect.left + rect.width() * 0.42f
            val spanX = rect.width() * 0.44f
            for (s in 0..steps) {
                val t = s.toFloat() / steps
                val px = startX + t * spanX
                val py = waveY + sin(t * Math.PI * 3.0 + animPhase * 3.4f + i).toFloat() * 2.8f
                if (s == 0) shimmerPath.moveTo(px, py) else shimmerPath.lineTo(px, py)
            }
            canvas.drawPath(shimmerPath, shimmerPaint)
        }
    }

    private fun drawGoldenHourScene(canvas: Canvas, rect: RectF) {
        val sunX = rect.left + rect.width() * 0.24f + sin(animPhase * 0.45f) * 6f
        val sunY = rect.bottom - rect.height() * 0.08f
        val breath = 1.0f + 0.04f * sin(animPhase * 1.4f)

        // Authentic Golden Hour sky: twilight indigo/mauve at top -> coral-amber -> warm golden horizon
        val skyWash = LinearGradient(
            rect.left,
            rect.top,
            rect.left,
            rect.bottom,
            intArrayOf(
                Color.argb(135, 38, 44, 96),
                Color.argb(145, 168, 68, 92),
                Color.argb(165, 255, 128, 52),
                Color.argb(185, 255, 198, 72)
            ),
            floatArrayOf(0f, 0.34f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        val washPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = skyWash }
        canvas.drawRect(rect, washPaint)

        // Soft warm rays fanning gently across the sky
        val rayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 2.0f
        }
        for (i in 0 until 7) {
            val frac = (i + 0.5f) / 7f
            val angle = (-Math.PI * 0.88) + frac * (Math.PI * 0.76) + sin(animPhase * 0.5f + i) * 0.02
            val len = rect.height() * (1.25f + (i % 2) * 0.25f)
            val rx = sunX + (cos(angle) * len).toFloat()
            val ry = sunY + (sin(angle) * len).toFloat()
            val rayAlpha = (48 + 26 * sin(animPhase * 1.5f + i)).toInt().coerceIn(22, 82)
            rayPaint.shader = LinearGradient(
                sunX,
                sunY,
                rx,
                ry,
                intArrayOf(
                    Color.argb(rayAlpha, 255, 235, 165),
                    Color.argb((rayAlpha * 0.45f).toInt(), 255, 165, 75),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawLine(sunX, sunY, rx, ry, rayPaint)
        }
        rayPaint.shader = null

        // Multi-layered realistic low-sun atmospheric bloom
        val outerBloomRadius = rect.height() * 1.05f * breath
        val outerBloom = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                sunX,
                sunY,
                outerBloomRadius,
                intArrayOf(
                    Color.argb(255, 255, 248, 214),
                    Color.argb(225, 255, 196, 74),
                    Color.argb(145, 255, 118, 54),
                    Color.argb(55, 195, 72, 92),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.22f, 0.52f, 0.80f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(sunX, sunY, outerBloomRadius, outerBloom)

        // Warm golden-lit clouds drifting slowly against the sunset glow
        naturalClouds.forEach { c ->
            val cx = rect.left + rect.width() * c.xRatio
            val cy = rect.top + rect.height() * c.yRatio
            drawNaturalCloud(canvas, cx, cy, c.scale * 0.84f, stormTone = false)
        }
    }

    private fun drawMistLayer(canvas: Canvas, rect: RectF) {
        val w = rect.width().coerceAtLeast(1f)
        val h = rect.height().coerceAtLeast(1f)

        val softDewWash = LinearGradient(
            rect.left,
            rect.top,
            rect.right,
            rect.bottom,
            intArrayOf(
                Color.argb(28, 196, 232, 248),
                Color.argb(62, 218, 242, 252),
                Color.argb(36, 185, 224, 244)
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        weatherParticlePaint.shader = softDewWash
        weatherParticlePaint.style = Paint.Style.FILL
        canvas.drawRect(rect, weatherParticlePaint)
        weatherParticlePaint.shader = null

        val streakPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        for (i in 0 until 6) {
            val baseY = rect.top + h * (0.20f + i * 0.12f)
            val driftX = sin(animPhase * 0.9f + i * 1.15f) * (w * 0.10f)
            val streakLen = w * (0.24f + (i % 3) * 0.08f)
            val startX = rect.left + (((i * 0.21f) + animPhase * 0.06f) % 1.1f - 0.1f) * w + driftX * 0.35f
            val endX = startX + streakLen

            val wispPath = Path()
            val segs = 14
            for (s in 0..segs) {
                val t = s.toFloat() / segs
                val px = startX + t * streakLen
                val py = baseY + sin(t * Math.PI * 2.0 + animPhase * 1.8f + i).toFloat() * 2.2f
                if (s == 0) wispPath.moveTo(px, py) else wispPath.lineTo(px, py)
            }

            streakPaint.strokeWidth = 2.0f + (i % 2) * 0.8f
            streakPaint.shader = LinearGradient(
                startX,
                baseY,
                endX,
                baseY,
                intArrayOf(
                    Color.TRANSPARENT,
                    Color.argb(95, 224, 245, 255),
                    Color.argb(115, 245, 252, 255),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.3f, 0.7f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(wispPath, streakPaint)
        }
        streakPaint.shader = null

        weatherParticlePaint.style = Paint.Style.FILL
        for (i in 0 until 12) {
            val mx = rect.left + (((i * 0.13f) + sin(animPhase * 0.7f + i) * 0.05f + 1f) % 1f) * w
            val my = rect.top + h * (0.18f + ((i * 0.19f + animPhase * 0.04f) % 0.68f))
            val alpha = (55 + 55 * sin(animPhase * 2.1f + i * 0.9f)).toInt().coerceIn(25, 120)
            weatherParticlePaint.color = Color.argb(alpha, 232, 248, 255)
            canvas.drawCircle(mx, my, 1.3f + (i % 3) * 0.7f, weatherParticlePaint)
        }
    }

    private fun drawFogLayer(canvas: Canvas, rect: RectF, cond: String) {
        val w = rect.width().coerceAtLeast(1f)
        val h = rect.height().coerceAtLeast(1f)

        val baseMist = when (cond) {
            "smoke" -> Color.argb(145, 134, 138, 146)
            "haze" -> Color.argb(128, 206, 186, 152)
            else -> Color.argb(155, 196, 206, 220)
        }
        val drift1 = sin(animPhase * 0.55f) * (w * 0.16f)
        val drift2 = cos(animPhase * 0.42f + 1.3f) * (w * 0.18f)

        val band1 = LinearGradient(
            rect.left + drift1,
            rect.top,
            rect.right + drift1,
            rect.top + h * 0.72f,
            intArrayOf(Color.argb(80, 180, 190, 204), baseMist, Color.argb(175, 228, 234, 242), Color.argb(80, 180, 190, 204)),
            floatArrayOf(0f, 0.32f, 0.68f, 1f),
            Shader.TileMode.CLAMP
        )
        weatherParticlePaint.shader = band1
        weatherParticlePaint.style = Paint.Style.FILL
        canvas.drawRect(rect.left, rect.top, rect.right, rect.top + h * 0.72f, weatherParticlePaint)

        val band2 = LinearGradient(
            rect.left + drift2,
            rect.top + h * 0.30f,
            rect.right + drift2,
            rect.bottom,
            intArrayOf(Color.TRANSPARENT, baseMist, Color.argb(165, 214, 222, 232), Color.TRANSPARENT),
            floatArrayOf(0f, 0.45f, 0.75f, 1f),
            Shader.TileMode.CLAMP
        )
        weatherParticlePaint.shader = band2
        canvas.drawRect(rect.left, rect.top + h * 0.30f, rect.right, rect.bottom, weatherParticlePaint)
        weatherParticlePaint.shader = null

        val bankPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(if (cond == "smoke") 125 else 115, 216, 224, 234)
        }
        val bankPath = Path()
        val steps = 24
        val crestBaseY = rect.top + h * 0.68f
        bankPath.moveTo(rect.left, rect.bottom)
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val px = rect.left + t * w
            val py = crestBaseY + sin(t * Math.PI * 3.0 + animPhase * 1.15f).toFloat() * (h * 0.08f)
            bankPath.lineTo(px, py)
        }
        bankPath.lineTo(rect.right, rect.bottom)
        bankPath.close()
        canvas.drawPath(bankPath, bankPaint)

        for (i in 0 until 6) {
            val wx = rect.left + (((i * 0.22f) + animPhase * 0.045f) % 1.2f - 0.1f) * w
            val wy = rect.top + h * (0.26f + (i % 3) * 0.22f) + sin(animPhase * 1.2f + i) * 3.0f
            val wRadius = h * (0.28f + (i % 2) * 0.10f)
            weatherParticlePaint.color = Color.argb(if (cond == "smoke") 105 else 95, 232, 238, 246)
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
        naturalClouds.take(3).forEach { c ->
            val cx = rect.left + rect.width() * c.xRatio
            val cy = rect.top + rect.height() * 0.34f
            drawNaturalCloud(canvas, cx, cy, c.scale * 0.92f, stormTone = true)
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
        val heatWave = isHeatWaveActive()
        val starGazing = isStarGazingActive()

        val leftZoneX = rect.left + rect.width() * 0.26f
        val midY = rect.centerY()

        if (heatWave && cond != "rain" && cond != "thunder" && cond != "snow") {
            drawHeatWaveScene(canvas, rect)
            return
        }

        if (cond == "golden_hour" || (golden && cond == "sunny")) {
            drawGoldenHourScene(canvas, rect)
            return
        }

        if (cond == "star_gazing" || starGazing) {
            drawStarFieldAndMeteor(canvas, rect, includeShootingStar = true)
            drawRealisticMoon(canvas, leftZoneX, midY, rect.height() * 0.26f)
            return
        }

        when (cond) {
            "sunny" -> {
                drawSunnySun(canvas, leftZoneX, midY, rect.height() * 0.34f)
            }
            "partly_cloudy" -> {
                drawSunnySun(canvas, leftZoneX - 6f, midY - 3f, rect.height() * 0.28f)
                naturalClouds.forEach { c ->
                    val cx = rect.left + rect.width() * c.xRatio
                    val cy = rect.top + rect.height() * c.yRatio
                    drawNaturalCloud(canvas, cx, cy, c.scale * 0.88f, stormTone = false)
                }
            }
            "night_clear" -> {
                drawStarFieldAndMeteor(canvas, rect, includeShootingStar = false)
                drawRealisticMoon(canvas, leftZoneX, midY, rect.height() * 0.26f)
            }
            "clouds" -> {
                naturalClouds.forEach { c ->
                    val cx = rect.left + rect.width() * c.xRatio
                    val cy = rect.top + rect.height() * c.yRatio
                    drawNaturalCloud(canvas, cx, cy, c.scale * 0.92f, stormTone = false)
                }
            }
            "rain", "drizzle" -> {
                naturalClouds.take(2).forEach { c ->
                    val cx = rect.left + rect.width() * c.xRatio
                    val cy = rect.top + rect.height() * 0.30f
                    drawNaturalCloud(canvas, cx, cy, c.scale * 0.82f, stormTone = false)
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
                naturalClouds.take(2).forEach { c ->
                    val cx = rect.left + rect.width() * c.xRatio
                    val cy = rect.top + rect.height() * 0.30f
                    drawNaturalCloud(canvas, cx, cy, c.scale * 0.82f, stormTone = false)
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
            "mist" -> {
                drawMistLayer(canvas, rect)
            }
            "fog", "smoke", "haze" -> {
                drawFogLayer(canvas, rect, cond)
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
        val targetCount = if (expandAnimProgress > 0.65f) 42 else 26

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
