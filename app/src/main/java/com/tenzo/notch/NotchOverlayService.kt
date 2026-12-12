package com.tenzo.notch

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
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
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

data class HourlySlot(
    val hourLabel: String,
    val tempC: Double,
    val condition: String,
    val precipProb: Int
)

data class MinuteRainPoint(
    val minuteOffset: Int,
    val precipMm: Double,
    val precipProb: Int
)

data class DailyForecastSlot(
    val dayLabel: String,
    val condition: String,
    val highC: Double,
    val lowC: Double,
    val precipProb: Int,
    val precipSumMm: Double
)

data class QuickLocationItem(
    val label: String,
    val lat: Double,
    val lon: Double,
    val isCurrentGps: Boolean = false
)

data class WeatherAlertItem(
    val code: String,
    val title: String,
    val detail: String,
    val severityColor: Int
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
    val windGustKmh: Double,
    val pressureHpa: Double,
    val dewPointC: Double,
    val visibilityKm: Double,
    val uvIndex: Double,
    val precipChance: Int,
    val precipSumMm: Double,
    val aqiUs: Int,
    val isDay: Boolean,
    val isGoldenHour: Boolean,
    val lunarAgeDays: Double,
    val moonPhaseName: String,
    val nowcastSummary: String,
    val alerts: List<WeatherAlertItem>,
    val hourly: List<HourlySlot>,
    val minutely: List<MinuteRainPoint>,
    val dailyForecast: List<DailyForecastSlot>,
    val isFromOfflineCache: Boolean = false
)

data class BatteryTelemetry(
    val percentage: Int = 100,
    val isCharging: Boolean = false
)

data class MediaState(
    val active: Boolean = false,
    val isPlaying: Boolean = false,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val packageName: String = "",
    val appLabel: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val syncedAtElapsedMs: Long = 0L,
    val artwork: Bitmap? = null,
    val appIcon: Bitmap? = null
)

data class PeekAlert(
    val packageName: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val signature: String,
    val expiresAtMs: Long
)

class NotchOverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var overlayView: AnimatedNotchWeatherView? = null
    private var windowParams: WindowManager.LayoutParams? = null
    private val scope = CoroutineScope(Dispatchers.Main + Job())
    private var isReceiverRegistered = false
    private var callStartTimeMs: Long? = null
    private var activeCallState: Int = TelephonyManager.CALL_STATE_IDLE
    private val appIconCache = HashMap<String, Bitmap?>()

    @Suppress("DEPRECATION")
    private val legacyPhoneListener = object : PhoneStateListener() {
        override fun onCallStateChanged(state: Int, phoneNumber: String?) {
            handleCallStateChange(state)
        }
    }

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
                    Intent.ACTION_SCREEN_OFF -> {
                        val prefs = getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
                        if (prefs.getBoolean("pause_when_screen_off", true)) {
                            overlayView?.setScreenActive(false)
                        }
                    }
                    Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                        overlayView?.setScreenActive(true)
                        fetchWeatherForecast()
                    }
                    Intent.ACTION_CONFIGURATION_CHANGED -> {
                        updateWindowVisibilityAndPosition()
                    }
                    "com.tenzo.notch.PEEK_NOTIFICATION" -> {
                        val prefs = getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
                        if (prefs.getBoolean("smart_peek_enabled", true)) {
                            val pkg = intent.getStringExtra("pkg") ?: ""
                            if (isPackageAllowedForPeek(pkg, prefs.getString("peek_allowed_apps", "") ?: "")) {
                                val appLabel = intent.getStringExtra("app_label") ?: "Alert"
                                val title = intent.getStringExtra("title") ?: ""
                                val text = intent.getStringExtra("text") ?: ""
                                val sig = intent.getStringExtra("sig") ?: "$pkg|$title|$text"
                                overlayView?.showPeekAlertOnce(
                                    PeekAlert(
                                        packageName = pkg,
                                        appLabel = appLabel,
                                        title = title,
                                        text = text,
                                        signature = sig,
                                        expiresAtMs = System.currentTimeMillis() + 4500L
                                    )
                                )
                            }
                        }
                    }
                    "com.tenzo.notch.REFRESH_WEATHER" -> {
                        updateWindowVisibilityAndPosition()
                        overlayView?.loadPrefsAndUpdate()
                        fetchWeatherForecast()
                    }
                    else -> {
                        updateWindowVisibilityAndPosition()
                        overlayView?.loadPrefsAndUpdate()
                    }
                }
            } catch (ignored: Exception) {
            }
        }
    }

    private fun isPackageAllowedForPeek(pkg: String, rawFilter: String): Boolean {
        val trimmed = rawFilter.trim()
        if (trimmed.isEmpty()) return true
        val tokens = trimmed.split(",").map { it.trim().lowercase(Locale.US) }.filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return true
        val lowerPkg = pkg.lowercase(Locale.US)
        return tokens.any { lowerPkg.contains(it) }
    }

    private fun handleCallStateChange(state: Int) {
        activeCallState = state
        when (state) {
            TelephonyManager.CALL_STATE_OFFHOOK -> {
                if (callStartTimeMs == null) callStartTimeMs = System.currentTimeMillis()
            }
            TelephonyManager.CALL_STATE_IDLE -> {
                callStartTimeMs = null
            }
        }
        overlayView?.updateCallState(activeCallState, callStartTimeMs)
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
                addAction("com.tenzo.notch.PEEK_NOTIFICATION")
                addAction(Intent.ACTION_BATTERY_CHANGED)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_CONFIGURATION_CHANGED)
            }
            ContextCompat.registerReceiver(
                this,
                receiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            isReceiverRegistered = true

            val view = AnimatedNotchWeatherView(this) {
                fetchWeatherForecast()
            }
            overlayView = view

            val cachedSnap = loadOfflineWeatherCache()
            if (cachedSnap != null) {
                view.applyWeatherSnapshot(cachedSnap.copy(isFromOfflineCache = true))
            }

            val initialBattery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (initialBattery != null) {
                receiver.onReceive(this, initialBattery)
            }

            registerPhoneCallTracker()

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
            updateWindowVisibilityAndPosition()
            startWeatherAndLiveLoops()
        } catch (ignored: Exception) {
            stopSelf()
        }
    }

    private fun saveOfflineWeatherCache(snap: WeatherSnapshot) {
        try {
            val prefs = getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
            val root = JSONObject().apply {
                put("areaAndCity", snap.areaAndCity)
                put("condition", snap.condition)
                put("tempC", snap.tempC)
                put("feelsLikeC", snap.feelsLikeC)
                put("highC", snap.highC)
                put("lowC", snap.lowC)
                put("humidity", snap.humidity)
                put("windKmh", snap.windKmh)
                put("windGustKmh", snap.windGustKmh)
                put("pressureHpa", snap.pressureHpa)
                put("dewPointC", snap.dewPointC)
                put("visibilityKm", snap.visibilityKm)
                put("uvIndex", snap.uvIndex)
                put("precipChance", snap.precipChance)
                put("precipSumMm", snap.precipSumMm)
                put("aqiUs", snap.aqiUs)
                put("isDay", snap.isDay)
                put("isGoldenHour", snap.isGoldenHour)
                put("lunarAgeDays", snap.lunarAgeDays)
                put("moonPhaseName", snap.moonPhaseName)
                put("nowcastSummary", snap.nowcastSummary)
                put("cachedAtMs", System.currentTimeMillis())

                val hArr = JSONArray()
                snap.hourly.forEach {
                    hArr.put(
                        JSONObject().apply {
                            put("hourLabel", it.hourLabel)
                            put("tempC", it.tempC)
                            put("condition", it.condition)
                            put("precipProb", it.precipProb)
                        }
                    )
                }
                put("hourly", hArr)

                val dArr = JSONArray()
                snap.dailyForecast.forEach {
                    dArr.put(
                        JSONObject().apply {
                            put("dayLabel", it.dayLabel)
                            put("condition", it.condition)
                            put("highC", it.highC)
                            put("lowC", it.lowC)
                            put("precipProb", it.precipProb)
                            put("precipSumMm", it.precipSumMm)
                        }
                    )
                }
                put("dailyForecast", dArr)
            }
            prefs.edit().putString("offline_weather_cache_json", root.toString()).apply()
        } catch (ignored: Exception) {
        }
    }

    private fun loadOfflineWeatherCache(): WeatherSnapshot? {
        return try {
            val prefs = getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
            val raw = prefs.getString("offline_weather_cache_json", null) ?: return null
            val obj = JSONObject(raw)
            val hourlyList = ArrayList<HourlySlot>()
            val hArr = obj.optJSONArray("hourly")
            if (hArr != null) {
                for (i in 0 until hArr.length()) {
                    val item = hArr.getJSONObject(i)
                    hourlyList.add(
                        HourlySlot(
                            hourLabel = item.optString("hourLabel", "+1h"),
                            tempC = item.optDouble("tempC", 25.0),
                            condition = item.optString("condition", "sunny"),
                            precipProb = item.optInt("precipProb", 0)
                        )
                    )
                }
            }

            val dailyList = ArrayList<DailyForecastSlot>()
            val dArr = obj.optJSONArray("dailyForecast")
            if (dArr != null) {
                for (i in 0 until dArr.length()) {
                    val item = dArr.getJSONObject(i)
                    dailyList.add(
                        DailyForecastSlot(
                            dayLabel = item.optString("dayLabel", "Day"),
                            condition = item.optString("condition", "sunny"),
                            highC = item.optDouble("highC", 28.0),
                            lowC = item.optDouble("lowC", 18.0),
                            precipProb = item.optInt("precipProb", 0),
                            precipSumMm = item.optDouble("precipSumMm", 0.0)
                        )
                    )
                }
            }

            WeatherSnapshot(
                areaAndCity = obj.optString("areaAndCity", "Saved Location"),
                condition = obj.optString("condition", "sunny"),
                tempC = obj.optDouble("tempC", 25.0),
                feelsLikeC = obj.optDouble("feelsLikeC", 26.0),
                highC = obj.optDouble("highC", 29.0),
                lowC = obj.optDouble("lowC", 18.0),
                humidity = obj.optInt("humidity", 55),
                windKmh = obj.optDouble("windKmh", 12.0),
                windGustKmh = obj.optDouble("windGustKmh", 20.0),
                pressureHpa = obj.optDouble("pressureHpa", 1013.0),
                dewPointC = obj.optDouble("dewPointC", 15.0),
                visibilityKm = obj.optDouble("visibilityKm", 10.0),
                uvIndex = obj.optDouble("uvIndex", 3.0),
                precipChance = obj.optInt("precipChance", 10),
                precipSumMm = obj.optDouble("precipSumMm", 0.0),
                aqiUs = obj.optInt("aqiUs", 45),
                isDay = obj.optBoolean("isDay", true),
                isGoldenHour = obj.optBoolean("isGoldenHour", false),
                lunarAgeDays = obj.optDouble("lunarAgeDays", 1.5),
                moonPhaseName = obj.optString("moonPhaseName", "Day 2 • Waxing Crescent"),
                nowcastSummary = obj.optString("nowcastSummary", "Offline snapshot • Next 60m dry"),
                alerts = emptyList(),
                hourly = hourlyList,
                minutely = emptyList(),
                dailyForecast = dailyList,
                isFromOfflineCache = true
            )
        } catch (ignored: Exception) {
            null
        }
    }

    private fun registerPhoneCallTracker() {
        try {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
                return
            }
            val tm = getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                tm.registerTelephonyCallback(mainExecutor, object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                    override fun onCallStateChanged(state: Int) {
                        handleCallStateChange(state)
                    }
                })
            } else {
                @Suppress("DEPRECATION")
                tm.listen(legacyPhoneListener, PhoneStateListener.LISTEN_CALL_STATE)
            }
        } catch (ignored: Exception) {
        }
    }

    private fun updateWindowVisibilityAndPosition() {
        val wm = windowManager ?: return
        val view = overlayView ?: return
        val params = windowParams ?: return
        try {
            val prefs = getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
            val density = resources.displayMetrics.density
            val targetW = WindowManager.LayoutParams.WRAP_CONTENT
            val targetH = WindowManager.LayoutParams.WRAP_CONTENT
            val targetX = (prefs.getInt("notch_offset_x", 0) * density).toInt()
            val targetY = (prefs.getInt("notch_top_margin", 8) * density).toInt()

            val hideLandscape = prefs.getBoolean("hide_in_landscape", true)
            val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val targetVis = if (hideLandscape && isLandscape) View.GONE else View.VISIBLE

            val layoutChanged = params.width != targetW ||
                params.height != targetH ||
                params.x != targetX ||
                params.y != targetY

            params.width = targetW
            params.height = targetH
            params.x = targetX
            params.y = targetY
            if (view.visibility != targetVis) {
                view.visibility = targetVis
            }

            if (layoutChanged && view.isAttachedToWindow) {
                wm.updateViewLayout(view, params)
            }
        } catch (ignored: Exception) {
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
                .setContentTitle("Tenzo OS • Pro Weather Island")
                .setContentText("14-Day, Nowcast, Radar, Pressure/Dew/Vis/Gusts & Single-Expand Peek")
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOngoing(true)
                .build()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(7001, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(7001, notification)
            }
        } catch (ignored: Exception) {
        }
    }

    private fun startWeatherAndLiveLoops() {
        scope.launch {
            while (isActive) {
                fetchWeatherForecast()
                delay(300_000)
            }
        }
        scope.launch {
            while (isActive) {
                pollActiveMediaSession()
                overlayView?.tickLiveActivity()
                delay(650)
            }
        }
    }

    private fun resolveAppIconBitmap(pkg: String): Pair<String, Bitmap?> {
        if (pkg.isBlank()) return Pair("Media", null)
        val appLabel = try {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (ignored: Exception) {
            pkg.substringAfterLast(".").replaceFirstChar { it.uppercase() }
        }

        if (appIconCache.containsKey(pkg)) {
            return Pair(appLabel, appIconCache[pkg])
        }

        val bmp = try {
            val drawable: Drawable = packageManager.getApplicationIcon(pkg)
            if (drawable is BitmapDrawable && drawable.bitmap != null) {
                Bitmap.createScaledBitmap(drawable.bitmap, 72, 72, true)
            } else {
                val b = Bitmap.createBitmap(72, 72, Bitmap.Config.ARGB_8888)
                val c = Canvas(b)
                drawable.setBounds(0, 0, 72, 72)
                drawable.draw(c)
                b
            }
        } catch (ignored: Exception) {
            null
        }
        appIconCache[pkg] = bmp
        return Pair(appLabel, bmp)
    }

    private fun resolvePlaybackPositionAndAnchor(pb: PlaybackState?, durationMs: Long): Pair<Long, Long> {
        val nowElapsed = SystemClock.elapsedRealtime()
        if (pb == null) return Pair(0L, nowElapsed)

        val rawPos = pb.position.coerceAtLeast(0L)
        val anchorElapsed = if (pb.lastPositionUpdateTime > 0L) {
            val wallDiff = (System.currentTimeMillis() - pb.lastPositionUpdateTime).coerceAtLeast(0L)
            (nowElapsed - wallDiff).coerceAtLeast(0L)
        } else {
            nowElapsed
        }

        val clampedPos = if (durationMs > 0L && rawPos > durationMs) 0L else rawPos
        return Pair(clampedPos, anchorElapsed)
    }

    private fun pollActiveMediaSession() {
        val prefs = getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("media_pill_enabled", true)) {
            overlayView?.applyMediaState(MediaState(active = false))
            return
        }
        try {
            val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
            val comp = ComponentName(this, NotchNotificationListenerService::class.java)
            val controllers: List<MediaController> = msm.getActiveSessions(comp)
            val chosen = controllers.firstOrNull { ctrl ->
                val state = ctrl.playbackState?.state
                state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_PAUSED || state == PlaybackState.STATE_BUFFERING
            } ?: controllers.firstOrNull()

            if (chosen == null) {
                overlayView?.applyMediaState(MediaState(active = false))
                return
            }

            val meta = chosen.metadata
            val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
                ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
                ?: chosen.packageName.substringAfterLast(".")
            val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
                ?: ""
            val album = meta?.getString(MediaMetadata.METADATA_KEY_ALBUM) ?: ""
            val rawDuration = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
            val durationMs = if (rawDuration > 0L) rawDuration else 0L

            val pb = chosen.playbackState
            val isPlaying = pb?.state == PlaybackState.STATE_PLAYING
            val speed = if (isPlaying) {
                val s = pb?.playbackSpeed ?: 1.0f
                if (s > 0.05f) s else 1.0f
            } else {
                0.0f
            }
            val (anchorPosMs, anchorElapsedMs) = resolvePlaybackPositionAndAnchor(pb, durationMs)

            val artBitmap = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)

            val (appLabel, appIcon) = resolveAppIconBitmap(chosen.packageName)

            overlayView?.applyMediaState(
                MediaState(
                    active = true,
                    isPlaying = isPlaying,
                    title = title,
                    artist = artist,
                    album = album,
                    packageName = chosen.packageName,
                    appLabel = appLabel,
                    positionMs = anchorPosMs,
                    durationMs = durationMs,
                    playbackSpeed = speed,
                    syncedAtElapsedMs = anchorElapsedMs,
                    artwork = artBitmap,
                    appIcon = appIcon
                ),
                controller = chosen
            )
        } catch (ignored: SecurityException) {
            overlayView?.applyMediaState(MediaState(active = false))
        } catch (ignored: Exception) {
        }
    }

    private fun computeLunarAgeAndPhase(nowMs: Long = System.currentTimeMillis()): Pair<Double, String> {
        val synodicDays = 29.530588853
        val refNewMoonMs = 947182440000L
        val daysSinceRef = (nowMs - refNewMoonMs) / 86_400_000.0
        val rawAge = ((daysSinceRef % synodicDays) + synodicDays) % synodicDays
        val dayNum = (rawAge.toInt() + 1).coerceIn(1, 30)
        val phaseLabel = when {
            rawAge < 1.2 || rawAge > 28.4 -> "Day $dayNum • New Moon"
            rawAge < 7.38 -> "Day $dayNum • Waxing Crescent"
            rawAge < 8.88 -> "Day $dayNum • First Quarter"
            rawAge < 14.76 -> "Day $dayNum • Waxing Gibbous"
            rawAge < 16.26 -> "Day $dayNum • Full Moon"
            rawAge < 22.15 -> "Day $dayNum • Waning Gibbous"
            rawAge < 23.65 -> "Day $dayNum • Last Quarter"
            else -> "Day $dayNum • Waning Crescent"
        }
        return Pair(rawAge, phaseLabel)
    }

    private fun isHighLandslideTerrain(locationLabel: String, lat: Double, lon: Double): Boolean {
        val lower = locationLabel.lowercase(Locale.US)
        val highlandKeywords = listOf(
            "murree", "nathia", "gali", "muzaffarabad", "pir chanasi", "neelum",
            "swat", "kalam", "malam jabba", "chitral", "dir", "kohistan", "shangla",
            "buner", "mansehra", "abbottabad", "balakot", "naran", "kaghan", "gilgit",
            "hunza", "skardu", "ghizer", "bagh", "rawalakot", "kashmir", "himalaya",
            "karakoram", "hindu kush", "margalla", "quetta", "ziarat"
        )
        if (highlandKeywords.any { lower.contains(it) }) return true
        return lat in 33.2..37.2 && lon in 71.0..77.8
    }

    private fun buildWeatherAlerts(
        locationLabel: String,
        lat: Double,
        lon: Double,
        tempC: Double,
        feelsC: Double,
        highC: Double,
        windKmh: Double,
        uvIndex: Double,
        precipChance: Int,
        precipSumMm: Double,
        aqiUs: Int,
        code: Int
    ): List<WeatherAlertItem> {
        val list = ArrayList<WeatherAlertItem>()
        val isMountainZone = isHighLandslideTerrain(locationLabel, lat, lon)

        if (code in listOf(95, 96, 99)) {
            list.add(
                WeatherAlertItem(
                    code = "STORM",
                    title = "Thunderstorm Warning",
                    detail = "Lightning & gusty outflow risk nearby",
                    severityColor = Color.parseColor("#FF453A")
                )
            )
        }

        val isSevereFlood = precipSumMm >= 45.0 || (code in listOf(65, 82, 96, 99) && precipSumMm >= 25.0)
        val isModerateFloodRisk = precipSumMm >= 20.0 || (precipChance >= 85 && precipSumMm >= 12.0)
        if (isSevereFlood) {
            list.add(
                WeatherAlertItem(
                    code = "FLOOD",
                    title = "Flood & Flash Flood Alert",
                    detail = "Heavy rain ${String.format(Locale.US, "%.0f", precipSumMm)}mm • Avoid low-lying & nullah routes",
                    severityColor = Color.parseColor("#FF2D55")
                )
            )
        } else if (isModerateFloodRisk) {
            list.add(
                WeatherAlertItem(
                    code = "FLOOD",
                    title = "Urban / River Flood Watch",
                    detail = "Rainfall ${String.format(Locale.US, "%.0f", precipSumMm)}mm • Waterlogging & drainage overflow risk",
                    severityColor = Color.parseColor("#FF9F0A")
                )
            )
        }

        val landslideTriggered = (isMountainZone && (precipSumMm >= 12.0 || code in listOf(63, 65, 81, 82, 95, 96, 99))) ||
            (precipSumMm >= 35.0 && windKmh >= 30.0)
        if (landslideTriggered) {
            list.add(
                WeatherAlertItem(
                    code = "SLIDE",
                    title = "Landslide & Mudslide Alert",
                    detail = if (isMountainZone) {
                        "Hill slope & mountain road rockfall/slide risk"
                    } else {
                        "Heavy rain + wind slope instability risk"
                    },
                    severityColor = Color.parseColor("#FF6B00")
                )
            )
        }

        if (tempC >= 40.0 || feelsC >= 42.0 || highC >= 42.0) {
            list.add(
                WeatherAlertItem(
                    code = "HEAT",
                    title = "Extreme Heatwave Alert",
                    detail = "Feels ${feelsC.toInt()}°C • High ${highC.toInt()}°C • Stay hydrated",
                    severityColor = Color.parseColor("#FF6B00")
                )
            )
        } else if (tempC >= 35.0 || feelsC >= 37.0) {
            list.add(
                WeatherAlertItem(
                    code = "WARM",
                    title = "Heat Advisory",
                    detail = "Elevated heat stress • Feels ${feelsC.toInt()}°C",
                    severityColor = Color.parseColor("#FF9F0A")
                )
            )
        }

        if (windKmh >= 45.0) {
            list.add(
                WeatherAlertItem(
                    code = "WIND",
                    title = "High Wind Warning",
                    detail = "Strong gusts up to ${windKmh.toInt()} km/h",
                    severityColor = Color.parseColor("#64D2FF")
                )
            )
        }

        if (uvIndex >= 8.0) {
            list.add(
                WeatherAlertItem(
                    code = "UV",
                    title = "High UV Radiation Alert",
                    detail = "UV Index ${uvIndex.toInt()} • Sun protection advised",
                    severityColor = Color.parseColor("#FFD60A")
                )
            )
        }

        if (aqiUs >= 150) {
            list.add(
                WeatherAlertItem(
                    code = "AQI",
                    title = "Unhealthy Air Quality",
                    detail = "US AQI $aqiUs • Limit prolonged outdoor exertion",
                    severityColor = Color.parseColor("#FF453A")
                )
            )
        } else if (precipChance >= 75 && !isSevereFlood && !isModerateFloodRisk) {
            list.add(
                WeatherAlertItem(
                    code = "RAIN",
                    title = "Heavy Rain Advisory",
                    detail = "Precipitation chance ${precipChance}% • ${String.format(Locale.US, "%.0f", precipSumMm)}mm",
                    severityColor = Color.parseColor("#0A84FF")
                )
            )
        }

        return list
    }

    private fun parseLocalDayTimeMs(isoString: String): Long? {
        return try {
            val clean = if (isoString.length >= 16) isoString.substring(0, 16) else isoString
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.getDefault()).parse(clean)?.time
        } catch (ignored: Exception) {
            null
        }
    }

    private fun resolveSyncedDaylight(apiIsDay: Boolean, sunriseIso: String, sunsetIso: String): Boolean {
        val nowMs = System.currentTimeMillis()
        val srMs = parseLocalDayTimeMs(sunriseIso)
        val ssMs = parseLocalDayTimeMs(sunsetIso)
        return if (srMs != null && ssMs != null && ssMs > srMs) {
            nowMs in srMs..ssMs
        } else {
            apiIsDay
        }
    }

    private fun resolveSlotDaylight(timeStr: String, sunriseIso: String, sunsetIso: String, fallbackIsDay: Boolean): Boolean {
        val slotMs = parseLocalDayTimeMs(timeStr)
        val srMs = parseLocalDayTimeMs(sunriseIso)
        val ssMs = parseLocalDayTimeMs(sunsetIso)
        return if (slotMs != null && srMs != null && ssMs != null && ssMs > srMs) {
            slotMs in srMs..ssMs
        } else {
            fallbackIsDay
        }
    }

    private fun buildNowcastSummary(minutely: List<MinuteRainPoint>, precipChance: Int): String {
        if (minutely.isEmpty()) {
            return if (precipChance >= 60) "Rain likely soon (${precipChance}%)" else "Dry next 60m (${precipChance}%)"
        }
        val firstWet = minutely.firstOrNull { it.precipMm >= 0.15 || it.precipProb >= 65 }
        val isRainingNow = (minutely.firstOrNull()?.precipMm ?: 0.0) >= 0.15
        return when {
            isRainingNow -> {
                val firstDry = minutely.firstOrNull { it.precipMm < 0.15 && it.precipProb < 40 }
                if (firstDry != null) "Raining now • eases in ~${firstDry.minuteOffset}m"
                else "Active rain across next 60m"
            }
            firstWet != null -> "Rain possible in ~${firstWet.minuteOffset}m (${firstWet.precipProb}%)"
            else -> "Clear / Dry for next 60m"
        }
    }

    private fun fetchWeatherForecast() {
        scope.launch(Dispatchers.IO) {
            try {
                val prefs = getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
                val activeOverrideLat = if (prefs.contains("quick_loc_lat")) prefs.getFloat("quick_loc_lat", 0f).toDouble() else null
                val activeOverrideLon = if (prefs.contains("quick_loc_lon")) prefs.getFloat("quick_loc_lon", 0f).toDouble() else null
                val activeOverrideName = prefs.getString("quick_loc_name", null)

                val useCustomCity = prefs.getBoolean("use_custom_city", false)
                val customName = prefs.getString("custom_city_name", "") ?: ""
                val customLat = prefs.getString("custom_city_lat", "")?.toDoubleOrNull()
                val customLon = prefs.getString("custom_city_lon", "")?.toDoubleOrNull()

                val targetCoords: Pair<Double, Double>?
                val locationLabel: String

                if (!activeOverrideName.isNullOrBlank() && activeOverrideLat != null && activeOverrideLon != null && (activeOverrideLat != 0.0 || activeOverrideLon != 0.0)) {
                    targetCoords = Pair(activeOverrideLat, activeOverrideLon)
                    locationLabel = activeOverrideName
                } else if (useCustomCity && customLat != null && customLon != null && customName.isNotBlank()) {
                    targetCoords = Pair(customLat, customLon)
                    locationLabel = customName
                } else {
                    targetCoords = resolveFreshDeviceCoordinates()
                    if (targetCoords == null) {
                        val fallback = loadOfflineWeatherCache()
                        withContext(Dispatchers.Main) {
                            if (fallback != null) {
                                overlayView?.applyWeatherSnapshot(fallback.copy(isFromOfflineCache = true))
                            } else {
                                overlayView?.setStatusNote("Location Off / Permission Needed")
                            }
                        }
                        return@launch
                    }
                    locationLabel = resolveExactAreaAndCity(targetCoords.first, targetCoords.second)
                    prefs.edit()
                        .putString("detected_location_label", locationLabel)
                        .putFloat("gps_cached_lat", targetCoords.first.toFloat())
                        .putFloat("gps_cached_lon", targetCoords.second.toFloat())
                        .apply()
                }

                val lat = targetCoords.first
                val lon = targetCoords.second

                val weatherUrl =
                    "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                        "&current=temperature_2m,relative_humidity_2m,apparent_temperature,dew_point_2m,surface_pressure,visibility,is_day,weather_code,wind_speed_10m,wind_gusts_10m,uv_index,cloud_cover" +
                        "&minutely_15=precipitation,precipitation_probability" +
                        "&hourly=temperature_2m,weather_code,precipitation_probability,cloud_cover" +
                        "&daily=temperature_2m_max,temperature_2m_min,weather_code,sunrise,sunset,precipitation_probability_max,precipitation_sum" +
                        "&timezone=auto&forecast_days=14"

                val conn = (URL(weatherUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8500
                    readTimeout = 8500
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
                } catch (ignored: Exception) {
                }

                val current = root.getJSONObject("current")
                val tempC = current.getDouble("temperature_2m")
                val feelsC = current.getDouble("apparent_temperature")
                val dewPointC = current.optDouble("dew_point_2m", tempC - ((100 - current.getInt("relative_humidity_2m")) / 5.0))
                val pressureHpa = current.optDouble("surface_pressure", 1013.0)
                val visibilityKm = (current.optDouble("visibility", 10000.0) / 1000.0).coerceIn(0.1, 50.0)
                val humidity = current.getInt("relative_humidity_2m")
                val windKmh = current.getDouble("wind_speed_10m")
                val windGustKmh = current.optDouble("wind_gusts_10m", windKmh * 1.35)
                val uvIndex = current.optDouble("uv_index", 3.0)
                val cloudCover = current.optInt("cloud_cover", 25)
                val apiIsDay = current.optInt("is_day", 1) == 1
                val code = current.getInt("weather_code")

                val daily = root.getJSONObject("daily")
                val highC = daily.getJSONArray("temperature_2m_max").getDouble(0)
                val lowC = daily.getJSONArray("temperature_2m_min").getDouble(0)
                val sunriseIso = daily.getJSONArray("sunrise").getString(0)
                val sunsetIso = daily.getJSONArray("sunset").getString(0)
                val precipChance = daily.getJSONArray("precipitation_probability_max").optInt(0, 0)
                val precipSumMm = daily.optJSONArray("precipitation_sum")?.optDouble(0, 0.0) ?: 0.0

                val dailyCodesArr = daily.optJSONArray("weather_code")
                val dailyMaxArr = daily.getJSONArray("temperature_2m_max")
                val dailyMinArr = daily.getJSONArray("temperature_2m_min")
                val dailyProbArr = daily.optJSONArray("precipitation_probability_max")
                val dailySumArr = daily.optJSONArray("precipitation_sum")
                val dailyTimeArr = daily.optJSONArray("time")

                val dayFmtIn = SimpleDateFormat("yyyy-MM-dd", Locale.US)
                val dayFmtOut = SimpleDateFormat("EEE", Locale.US)
                val dailyForecast = ArrayList<DailyForecastSlot>()
                val dayCount = minOf(14, dailyMaxArr.length())
                for (d in 0 until dayCount) {
                    val dLabel = if (d == 0) {
                        "Today"
                    } else if (d == 1) {
                        "Tom"
                    } else {
                        try {
                            val parsed = dayFmtIn.parse(dailyTimeArr?.optString(d, "") ?: "")
                            if (parsed != null) dayFmtOut.format(parsed) else "D${d + 1}"
                        } catch (ignored: Exception) {
                            "D${d + 1}"
                        }
                    }
                    val dCode = dailyCodesArr?.optInt(d, code) ?: code
                    dailyForecast.add(
                        DailyForecastSlot(
                            dayLabel = dLabel,
                            condition = mapWmoCode(
                                code = dCode,
                                isDay = true,
                                humidity = humidity,
                                windKmh = windKmh,
                                cloudCover = cloudCover,
                                aqiUs = aqiUs
                            ),
                            highC = dailyMaxArr.getDouble(d),
                            lowC = dailyMinArr.getDouble(d),
                            precipProb = dailyProbArr?.optInt(d, 0) ?: 0,
                            precipSumMm = dailySumArr?.optDouble(d, 0.0) ?: 0.0
                        )
                    )
                }

                val minutelyList = ArrayList<MinuteRainPoint>()
                val m15Obj = root.optJSONObject("minutely_15")
                if (m15Obj != null) {
                    val mPrecip = m15Obj.optJSONArray("precipitation")
                    val mProb = m15Obj.optJSONArray("precipitation_probability")
                    val mLen = minOf(8, mPrecip?.length() ?: 0)
                    for (i in 0 until mLen) {
                        minutelyList.add(
                            MinuteRainPoint(
                                minuteOffset = (i + 1) * 15,
                                precipMm = mPrecip?.optDouble(i, 0.0) ?: 0.0,
                                precipProb = mProb?.optInt(i, precipChance) ?: precipChance
                            )
                        )
                    }
                }
                val nowcastText = buildNowcastSummary(minutelyList, precipChance)

                val isDay = resolveSyncedDaylight(apiIsDay, sunriseIso, sunsetIso)
                val golden = checkIsGoldenHour(sunriseIso, sunsetIso)

                val hourlyObj = root.getJSONObject("hourly")
                val timesArr = hourlyObj.getJSONArray("time")
                val tempsArr = hourlyObj.getJSONArray("temperature_2m")
                val codesArr = hourlyObj.getJSONArray("weather_code")
                val probArr = hourlyObj.optJSONArray("precipitation_probability")
                val slotCloudsArr = hourlyObj.optJSONArray("cloud_cover")

                val currentHourPrefix = SimpleDateFormat("yyyy-MM-dd'T'HH", Locale.getDefault()).format(Date())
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
                    val slotDay = resolveSlotDaylight(timeStr, sunriseIso, sunsetIso, isDay)
                    val slotCloud = slotCloudsArr?.optInt(idx, cloudCover) ?: cloudCover
                    slots.add(
                        HourlySlot(
                            hourLabel = hrLabel,
                            tempC = tempsArr.getDouble(idx),
                            condition = mapWmoCode(
                                code = codesArr.getInt(idx),
                                isDay = slotDay,
                                humidity = humidity,
                                windKmh = windKmh,
                                cloudCover = slotCloud,
                                aqiUs = aqiUs
                            ),
                            precipProb = probArr?.optInt(idx, 0) ?: 0
                        )
                    )
                }

                val (lunarAge, moonPhaseName) = computeLunarAgeAndPhase()
                val alerts = buildWeatherAlerts(
                    locationLabel = locationLabel,
                    lat = lat,
                    lon = lon,
                    tempC = tempC,
                    feelsC = feelsC,
                    highC = highC,
                    windKmh = windKmh,
                    uvIndex = uvIndex,
                    precipChance = precipChance,
                    precipSumMm = precipSumMm,
                    aqiUs = aqiUs,
                    code = code
                )

                val syncedCondition = mapWmoCode(
                    code = code,
                    isDay = isDay,
                    humidity = humidity,
                    windKmh = windKmh,
                    cloudCover = cloudCover,
                    aqiUs = aqiUs
                )

                val snapshot = WeatherSnapshot(
                    areaAndCity = locationLabel,
                    condition = syncedCondition,
                    tempC = tempC,
                    feelsLikeC = feelsC,
                    highC = highC,
                    lowC = lowC,
                    humidity = humidity,
                    windKmh = windKmh,
                    windGustKmh = windGustKmh,
                    pressureHpa = pressureHpa,
                    dewPointC = dewPointC,
                    visibilityKm = visibilityKm,
                    uvIndex = uvIndex,
                    precipChance = precipChance,
                    precipSumMm = precipSumMm,
                    aqiUs = aqiUs,
                    isDay = isDay,
                    isGoldenHour = golden,
                    lunarAgeDays = lunarAge,
                    moonPhaseName = moonPhaseName,
                    nowcastSummary = nowcastText,
                    alerts = alerts,
                    hourly = slots,
                    minutely = minutelyList,
                    dailyForecast = dailyForecast,
                    isFromOfflineCache = false
                )

                saveOfflineWeatherCache(snapshot)

                withContext(Dispatchers.Main) {
                    overlayView?.applyWeatherSnapshot(snapshot)
                }
            } catch (ignored: Exception) {
                val cached = loadOfflineWeatherCache()
                withContext(Dispatchers.Main) {
                    if (cached != null) {
                        overlayView?.applyWeatherSnapshot(cached.copy(isFromOfflineCache = true))
                    } else {
                        overlayView?.setStatusNote("Sync Retry Pending")
                    }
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
            } catch (ignored: Exception) {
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
                                } catch (ignored: Exception) {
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
                                } catch (ignored: Exception) {
                                }
                            }
                        } catch (ignored: Exception) {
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
        } catch (ignored: Exception) {
            String.format(Locale.US, "%.2f°, %.2f°", lat, lon)
        }
    }

    private fun checkIsGoldenHour(sunriseIso: String, sunsetIso: String): Boolean {
        return try {
            val now = System.currentTimeMillis()
            val sr = parseLocalDayTimeMs(sunriseIso) ?: return false
            val ss = parseLocalDayTimeMs(sunsetIso) ?: return false
            val windowMs = 45 * 60 * 1000L
            abs(now - sr) <= windowMs || abs(now - ss) <= windowMs
        } catch (ignored: Exception) {
            false
        }
    }

    private fun mapWmoCode(
        code: Int,
        isDay: Boolean,
        humidity: Int = 55,
        windKmh: Double = 10.0,
        cloudCover: Int = 25,
        aqiUs: Int = 42
    ): String {
        return when (code) {
            0 -> if (windKmh >= 34.0) "windy" else if (isDay) "sunny" else "night_clear"
            1 -> if (windKmh >= 34.0) {
                "windy"
            } else if (cloudCover >= 55) {
                "clouds"
            } else if (isDay) {
                "partly_cloudy"
            } else {
                "night_clear"
            }
            2 -> if (windKmh >= 36.0) {
                "windy"
            } else if (cloudCover >= 75) {
                "clouds"
            } else {
                "partly_cloudy"
            }
            3 -> if (windKmh >= 38.0) "windy" else "grey_sky"
            45 -> if (humidity >= 88) "mist" else "fog"
            48 -> "fog"
            51, 53, 55, 56, 57 -> "drizzle"
            61, 63, 65, 66, 67, 80, 81, 82 -> "rain"
            71, 73, 75, 77, 85, 86 -> "snow"
            95, 96, 99 -> "thunder"
            else -> if (windKmh >= 36.0) "windy" else if (aqiUs >= 180 && humidity < 65) "haze" else "grey_sky"
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isReceiverRegistered) {
            try {
                unregisterReceiver(receiver)
            } catch (ignored: Exception) {
            }
            isReceiverRegistered = false
        }
        try {
            val tm = getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            @Suppress("DEPRECATION")
            tm?.listen(legacyPhoneListener, PhoneStateListener.LISTEN_NONE)
        } catch (ignored: Exception) {
        }
        scope.cancel()
        overlayView?.stopAnimator()
        overlayView?.let { v ->
            try {
                if (v.isAttachedToWindow) {
                    windowManager?.removeView(v)
                }
            } catch (ignored: Exception) {
            }
        }
        overlayView = null
    }
}

class NotchNotificationListenerService : NotificationListenerService() {
    private val lastSeenBySig = HashMap<String, Long>()

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        try {
            val item = sbn ?: return
            if (item.packageName == packageName) return
            val extras = item.notification?.extras ?: return
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim() ?: ""
            val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim() ?: ""
            if (title.isEmpty() && text.isEmpty()) return

            val sig = "${item.packageName}|${title.lowercase(Locale.US)}|${text.lowercase(Locale.US)}"
            val now = System.currentTimeMillis()
            val prevAt = lastSeenBySig[sig] ?: 0L
            // Prevent repeated expansion on identical/charging notifications within 3 minutes
            if (now - prevAt < 180_000L) {
                return
            }
            lastSeenBySig[sig] = now
            if (lastSeenBySig.size > 120) {
                val cutoff = now - 600_000L
                lastSeenBySig.entries.removeAll { it.value < cutoff }
            }

            val appLabel = try {
                val info = packageManager.getApplicationInfo(item.packageName, 0)
                packageManager.getApplicationLabel(info).toString()
            } catch (ignored: Exception) {
                item.packageName.substringAfterLast(".")
            }

            sendBroadcast(
                Intent("com.tenzo.notch.PEEK_NOTIFICATION")
                    .setPackage(packageName)
                    .putExtra("pkg", item.packageName)
                    .putExtra("app_label", appLabel)
                    .putExtra("title", title)
                    .putExtra("text", text)
                    .putExtra("sig", sig)
            )
        } catch (ignored: Exception) {
        }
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

    // ---- Notch pages, football scores, goal celebration, night sky and moon details ----
    private val compactPageCount = 3
    private var compactPageIndex = 0
    private val swipeMinPx = ViewConfiguration.get(context).scaledTouchSlop * 3
    private val footballPollMs = 60_000L
    private val footballScoreboardUrl = "https://site.api.espn.com/apis/site/v2/sports/soccer/eng.1/scoreboard"
    private val footballExecutor = Executors.newSingleThreadExecutor()
    private val footballHandler = Handler(Looper.getMainLooper())
    private var footballActive = false
    private var footballLoaded = false
    private var footballMatch: FootballMatch? = null
    private val goalCelebrationMs = 3000L
    private var goalStartMs = 0L
    private var lastGoalTestMs = prefs.getLong("goal_test_ms", 0L)
    private var lastLightningMs = 0L
    private var shootingStarStartMs = 0L
    private var nextShootingStarMs = 0L
    private val dayFormatter = SimpleDateFormat("EEE", Locale.ENGLISH)
    private val dateFormatter = SimpleDateFormat("d MMM", Locale.ENGLISH)
    private val footballPoll = object : Runnable {
        override fun run() {
            if (!footballActive) return
            fetchFootballAsync()
            footballHandler.postDelayed(this, footballPollMs)
        }
    }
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
                radius = 0.6f + rnd.nextFloat() * 1.3f,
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

    private data class FootballMatch(
        val id: String,
        val homeAbbr: String,
        val awayAbbr: String,
        val homeScore: Int,
        val awayScore: Int,
        val isLive: Boolean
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

    // 0 = Overview + Extra Metrics, 1 = 14-Day Forecast, 2 = Radar + Nowcast + Actionable Tips, 3 = Multi-Location Quick Switch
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
        color = Color.argb(65, 16, 22, 32)
        style = Paint.Style.FILL
    }
    private val expandedClearCardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(222, 10, 14, 22)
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
        areaAndCity = "Detecting GPS Area...",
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
        nowcastSummary = "Dry next 60m (10%)",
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

    init {
        initWindRibbons()
        loadPrefsAndUpdate()
        startAnimatorLoop()
        startFootballPolling()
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
        stopFootballPolling()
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
        // Expand ONLY ONCE per notification signature within 3 minutes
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

    fun tickLiveActivity() {
        val now = System.currentTimeMillis()
        val currentPeek = peekAlert
        if (currentPeek != null && now > currentPeek.expiresAtMs) {
            peekAlert = null
            if (!isExpanded) {
                requestLayout()
            }
        }
        if (callState == TelephonyManager.CALL_STATE_OFFHOOK || currentPeek != null || mediaState.active || snapshot.alerts.size > 1) {
            invalidate()
        }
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
                "FLOOD" -> tips.add("Tip: Avoid underpasses, nullahs & waterlogged roads; keep powerbank charged.")
                "SLIDE" -> tips.add("Tip: Watch mountain slopes & rockfall zones; avoid night hill travel.")
                "STORM" -> tips.add("Tip: Stay indoors away from tall trees, poles & open metal structures.")
                "HEAT", "WARM" -> tips.add("Tip: Drink water regularly, wear light breathable clothes & avoid peak sun.")
                "WIND" -> tips.add("Tip: Secure loose outdoor items & drive carefully in crosswind gusts.")
                else -> tips.add("Tip: ${topAlert.title} — ${topAlert.detail}")
            }
        }
        tips.add("Nowcast: ${snapshot.nowcastSummary}")
        tips.add("Air & Vis: Press ${snapshot.pressureHpa.toInt()} hPa • Dew ${formatTemp(snapshot.dewPointC)} • Vis ${String.format(Locale.US, "%.1f", snapshot.visibilityKm)} km")
        tips.add("Gusts: Up to ${snapshot.windGustKmh.toInt()} km/h • UV ${snapshot.uvIndex.toInt()} • ${snapshot.moonPhaseName}")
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
        setStatusNote("Switching to ${item.label}...")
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

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val density = resources.displayMetrics.density
        val hasPeek = peekAlert != null && prefs.getBoolean("smart_peek_enabled", true)

        val w = if (isExpanded) {
            maxOf(notchWidth * 1.96f, 404f * density).toInt().coerceAtLeast(120)
        } else if (hasPeek) {
            maxOf(notchWidth * 1.24f, 240f * density).toInt().coerceAtLeast(120)
        } else {
            notchWidth.toInt().coerceAtLeast(120)
        }

        val h = if (isExpanded) {
            maxOf(notchHeight * 8.6f, 388f * density).toInt().coerceAtLeast(48)
        } else if (hasPeek) {
            maxOf(notchHeight * 1.38f, 64f * density).toInt().coerceAtLeast(48)
        } else {
            notchHeight.toInt().coerceAtLeast(48)
        }

        setMeasuredDimension(w, h)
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
                drawExpandedMediaBackground(canvas, mainRect)
                drawWeatherLayer(canvas, mainRect)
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
                drawWeatherLayer(canvas, capRect)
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
                drawWeatherLayer(canvas, rect)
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
       val pad = 20f
       val appPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#64D2FF")
        textSize = 15f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setShadowLayer(6f, 0f, 2f, Color.argb(210, 0, 0, 0))
    }
    val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 16f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setShadowLayer(6f, 0f, 2f, Color.argb(210, 0, 0, 0))
    }
    val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(225, 235, 240, 248)
        textSize = 14f
        typeface = Typeface.DEFAULT
        setShadowLayer(6f, 0f, 2f, Color.argb(190, 0, 0, 0))
    }

    val headerText = if (alert.appLabel.isNotBlank()) alert.appLabel else "Notification"
    val mainText = if (alert.title.isNotBlank()) alert.title else alert.text
    val subText = if (alert.title.isNotBlank() && alert.text.isNotBlank()) alert.text else ""

    canvas.drawText(headerText, pad, pad + 12f, appPaint)
    canvas.drawText(mainText.take(42), pad, pad + 32f, titlePaint)
    if (subText.isNotEmpty()) {
        canvas.drawText(subText.take(48), pad, h - 14f, bodyPaint)
    }
}

