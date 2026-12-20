package com.tenzo.notch

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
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
import android.graphics.PixelFormat
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.view.Gravity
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
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.abs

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

data class FavoriteCityWeather(
    val location: FavoriteWeatherLocation,
    val tempC: Double,
    val condition: String,
    val humidity: Int,
    val windKmh: Double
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
    val isFromOfflineCache: Boolean = false,
    val favoriteWeathers: List<FavoriteCityWeather> = emptyList(),
    val activeFavoriteIndex: Int = 0,
    val sunriseTodMs: Long = -1L,
    val sunsetTodMs: Long = -1L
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
    val expiresAtMs: Long,
    val warning: Boolean = false
)

class NotchOverlayService : Service() {
    companion object {
        @Volatile
        var isRunning = false

        const val EXTRA_EXPAND_NOTCH = "expand_notch"
        const val PREFS_NAME = "tenzo_notch_prefs"
        private const val NOTIFICATION_ID = 7001
        private const val OPEN_NOTCH_REQUEST_CODE = 7002
        private const val CHANNEL_ID = "tenzo_notch_service"
    }

    private var windowManager: WindowManager? = null
    private var overlayView: AnimatedNotchWeatherView? = null
    private var compactNotice: CompactNoticeOverlay? = null
    private var foregroundNotification: Notification? = null
    private var springMediaEngine: SpringDynamicMediaEngine? = null
    private val lastRealPlayAtByPackage = HashMap<String, Long>()
    private var lastAudibleAtMs: Long? = null
    private val audibleGraceMs = 4_000L
    private var seenMediaPkgs: MutableSet<String>? = null
    private val pausedGraceMs = 60_000L
    private var windowParams: WindowManager.LayoutParams? = null
    private val scope = CoroutineScope(Dispatchers.Main + Job())

    // Weather refresh state: one fetch at a time, a retry with a growing wait after a failure,
    // and no periodic fetch while the screen is off (the screen-on event fetches at once).
    @Volatile private var weatherFetchInFlight = false
    private var weatherRetryAttempt = 0
    private var weatherRetryJob: Job? = null
    private var screenOnForWeather = true
    private var isReceiverRegistered = false
    private var callStartTimeMs: Long? = null
    private var activeCallState: Int = TelephonyManager.CALL_STATE_IDLE
    private val appIconCache = HashMap<String, Bitmap?>()

    private var lastBatteryPct: Int = -1
    private var lastChargingState: Boolean = false
    private var chargeSessionCounter: Long = 0L
    private var chargeExpandShownForCurrentPlug: Boolean = false

    private var touchStrip: View? = null
    private var touchStripParams: WindowManager.LayoutParams? = null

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
                        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || plugged != 0

                        val transitionedToCharging = charging && !lastChargingState
                        if (!charging && lastChargingState) {
                            chargeExpandShownForCurrentPlug = false
                        }

                        if (pct != lastBatteryPct || charging != lastChargingState) {
                            lastBatteryPct = pct
                            lastChargingState = charging
                            overlayView?.applyBatteryTelemetry(
                                BatteryTelemetry(percentage = pct, isCharging = charging)
                            )
                        }

                        if (transitionedToCharging) {
                            triggerSinglePlugExpandIfNeeded(pct)
                        }
                    }

                    Intent.ACTION_POWER_CONNECTED -> {
                        val currentPct = if (lastBatteryPct >= 0) lastBatteryPct else 0
                        lastChargingState = true
                        overlayView?.applyBatteryTelemetry(
                            BatteryTelemetry(percentage = currentPct, isCharging = true)
                        )
                        triggerSinglePlugExpandIfNeeded(currentPct)
                    }

                    Intent.ACTION_POWER_DISCONNECTED -> {
                        val currentPct = if (lastBatteryPct >= 0) lastBatteryPct else 0
                        lastChargingState = false
                        chargeExpandShownForCurrentPlug = false
                        overlayView?.applyBatteryTelemetry(
                            BatteryTelemetry(percentage = currentPct, isCharging = false)
                        )
                    }

                    Intent.ACTION_SCREEN_OFF -> {
                        screenOnForWeather = false
                        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        if (prefs.getBoolean("pause_when_screen_off", true)) {
                            springMediaEngine?.onScreenStateChanged(false)
                            overlayView?.setScreenActive(false)
                        }
                    }

                    Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                        screenOnForWeather = true
                        overlayView?.setScreenActive(true)
                        springMediaEngine?.onScreenStateChanged(true)
                        foregroundNotification?.let { startNotchForeground(it) }
                        fetchWeatherForecast()
                    }

                    Intent.ACTION_CONFIGURATION_CHANGED -> {
                        updateWindowVisibilityAndPosition()
                    }

                    "com.tenzo.notch.PEEK_NOTIFICATION" -> {
                        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        if (prefs.getBoolean("smart_peek_enabled", true)) {
                            val pkg = intent.getStringExtra("pkg") ?: ""
                            val category = intent.getStringExtra("category") ?: "other"
                            if (prefs.getBoolean("notif_cat_$category", category != "other") && isPackageAllowedForPeek(pkg, "")) {
                                val appLabel = intent.getStringExtra("app_label") ?: "Alert"
                                val rawTitle = intent.getStringExtra("title") ?: ""
                                val rawText = scrubBatteryPercent(intent.getStringExtra("text") ?: "", rawTitle)
                                val maskDigits = category == "money" || category == "security"
                                val title = if (maskDigits) rawTitle.replace(Regex("[0-9]"), "•") else rawTitle
                                val text = if (maskDigits) rawText.replace(Regex("[0-9]"), "•") else rawText
                                val sig = intent.getStringExtra("sig") ?: "$pkg|$title|$text"
                                val isChargingNotice = lastChargingState &&
                                    (title + " " + text).contains("charg", ignoreCase = true)
                                val suppressed = isChargingNotice && chargeExpandShownForCurrentPlug
                                if (isChargingNotice) chargeExpandShownForCurrentPlug = true
                                if (!suppressed) {
                                    showNotificationNotice(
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
                    }

                    "com.tenzo.notch.EXPAND_NOTCH" -> {
                        springMediaEngine?.setExpandedTarget(true)
                        overlayView?.expandFromOutside()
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
            } catch (_: Exception) {
            }
        }
    }

    private fun showNotificationNotice(peek: PeekAlert) {
        springMediaEngine?.nudgeInteraction()
        if (isNotchOpen()) {
            overlayView?.showPeekAlertOnce(peek)
        } else {
            showCompactNotice(peek.appLabel, peek.title)
        }
    }

    private fun addTouchStrip(wm: WindowManager, overlayType: Int, offsetXPx: Int, density: Float) {
        try {
            val strip = View(this)
            strip.setOnClickListener { overlayView?.toggleExpand() }
            val sp = WindowManager.LayoutParams(
                ((closedNotchSizeDp()[0] + 48) * density).toInt(),
                statusBarHeightPx(),
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                x = offsetXPx
                y = 0
            }
            wm.addView(strip, sp)
            touchStrip = strip
            touchStripParams = sp
        } catch (_: Exception) {
        }
    }

    private fun removeTouchStrip() {
        val strip = touchStrip ?: return
        try {
            windowManager?.removeView(strip)
        } catch (_: Exception) {
        }
        touchStrip = null
        touchStripParams = null
    }

    private fun statusBarHeightPx(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) {
            resources.getDimensionPixelSize(id)
        } else {
            (24f * resources.displayMetrics.density).toInt()
        }
    }

    private fun closedNotchSizeDp(): IntArray {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        var w = prefs.getInt("notch_width", 225)
        var h = prefs.getInt("notch_height", 44)
        if (prefs.getInt("notch_style", 0) == 3) {
            w = (w * 0.84f).toInt().coerceAtLeast(130)
            h = (h * 0.82f).toInt().coerceAtLeast(28)
        }
        return intArrayOf(w, h)
    }

    private fun isNotchOpen(): Boolean {
        val view = overlayView ?: return false
        val density = resources.displayMetrics.density
        val closedHeight = closedNotchSizeDp()[1] * density
        return view.height > closedHeight * 1.6f
    }

    private fun showCompactNotice(appLabel: String, title: String) {
        val view = overlayView ?: return
        val params = windowParams ?: return
        if (view.visibility != View.VISIBLE) return
        val size = closedNotchSizeDp()
        val density = resources.displayMetrics.density
        val notice = compactNotice ?: CompactNoticeOverlay(this).also { compactNotice = it }
        notice.show(
            appLabel = appLabel,
            title = title,
            widthPx = (size[0] * density).toInt(),
            heightPx = (size[1] * density).toInt(),
            xPx = params.x,
            yPx = params.y,
            durationMs = 2000L
        )
    }

    private fun triggerSinglePlugExpandIfNeeded(pct: Int) {
        if (chargeExpandShownForCurrentPlug) return
        chargeExpandShownForCurrentPlug = true
        chargeSessionCounter++
        val now = System.currentTimeMillis()
        showNotificationNotice(
            PeekAlert(
                packageName = packageName,
                appLabel = "Battery",
                title = "Charging Connected",
                text = "Charging started",
                signature = "charge_plug_session|$chargeSessionCounter",
                expiresAtMs = now + 4500L
            )
        )
    }

    private fun scrubBatteryPercent(text: String, title: String): String {
        val combined = "$title $text"
        if (!combined.contains("batter", ignoreCase = true) && !combined.contains("charg", ignoreCase = true)) {
            return text
        }
        return text.replace(Regex("\\d{1,3}\\s*%"), "").replace(Regex("\\s{2,}"), " ").trim()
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

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.getBooleanExtra(EXTRA_EXPAND_NOTCH, false) == true) {
            springMediaEngine?.setExpandedTarget(true)
            overlayView?.expandFromOutside()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        try {
            windowManager = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            createForegroundNotification()
            NotchLiveHub.addListener(liveSummaryListener)

            val filter = IntentFilter().apply {
                addAction("com.tenzo.notch.UPDATE_CONFIG")
                addAction("com.tenzo.notch.REFRESH_WEATHER")
                addAction("com.tenzo.notch.EXPAND_NOTCH")
                addAction("com.tenzo.notch.PEEK_NOTIFICATION")
                addAction(Intent.ACTION_BATTERY_CHANGED)
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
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

            val engine = SpringDynamicMediaEngine(
                context = this,
                onVisualTick = { overlayView?.invalidate() },
                isScreenActive = { overlayView?.screenActive == true }
            ).also { springMediaEngine = it }
            view.attachSpringMediaEngine(engine)
            engine.syncActiveMediaSafe()

            val cachedSnap = loadOfflineWeatherCache()
            if (cachedSnap != null) {
                view.applyWeatherSnapshot(cachedSnap.copy(isFromOfflineCache = true))
            }

            val initialBattery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (initialBattery != null) {
                val level = initialBattery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = initialBattery.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                val pct = if (level >= 0 && scale > 0) {
                    ((level * 100f) / scale).toInt().coerceIn(0, 100)
                } else {
                    100
                }
                val status = initialBattery.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                val plugged = initialBattery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
                val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || plugged != 0
                lastBatteryPct = pct
                lastChargingState = charging
                chargeExpandShownForCurrentPlug = charging
                view.applyBatteryTelemetry(BatteryTelemetry(percentage = pct, isCharging = charging))
            }

            registerPhoneCallTracker()

            val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_SYSTEM_ALERT
            }

            val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                params.fitInsetsTypes = 0
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            windowParams = params

            windowManager?.let { addTouchStrip(it, overlayType, offsetXPx, density) }
            windowManager?.addView(view, params)
            view.post { updateWindowVisibilityAndPosition() }
            updateWindowVisibilityAndPosition()
            startWeatherAndLiveLoops()
        } catch (_: Exception) {
            stopSelf()
        }
    }

    private fun saveOfflineWeatherCache(snap: WeatherSnapshot) {
        try {
            val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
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
        } catch (_: Exception) {
        }
    }

    private fun loadOfflineWeatherCache(): WeatherSnapshot? {
        return try {
            val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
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
        } catch (_: Exception) {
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
        } catch (_: Exception) {
        }
    }

    private fun updateWindowVisibilityAndPosition() {
        val wm = windowManager ?: return
        val view = overlayView ?: return
        val params = windowParams ?: return
        try {
            val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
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

            val strip = touchStrip
            val stripParams = touchStripParams
            if (strip != null && stripParams != null) {
                val stripW = ((closedNotchSizeDp()[0] + 48) * density).toInt()
                val stripH = statusBarHeightPx()
                if (stripParams.width != stripW || stripParams.height != stripH || stripParams.x != targetX) {
                    stripParams.width = stripW
                    stripParams.height = stripH
                    stripParams.x = targetX
                    if (strip.isAttachedToWindow) {
                        wm.updateViewLayout(strip, stripParams)
                    }
                }
                if (strip.visibility != targetVis) {
                    strip.visibility = targetVis
                }
            }

            if (layoutChanged && view.isAttachedToWindow) {
                wm.updateViewLayout(view, params)
            }
        } catch (_: Exception) {
        }
    }

    private fun openNotchPendingIntent(): PendingIntent {
        val intent = Intent(this, NotchActionReceiver::class.java).setAction(NotchActionReceiver.ACTION_OPEN_NOTCH)
        return PendingIntent.getBroadcast(
            this,
            OPEN_NOTCH_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private var lastLiveLine = ""

    private val liveSummaryListener: () -> Unit = { refreshLiveSummaryNotification() }

    private fun buildForegroundNotification(liveLine: String): Notification {
        val contentText = if (liveLine.isNotBlank()) liveLine else "Single-Plug Charge Peek & Soft Expanded Blur"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("LumaDynamicNotch • Pro Weather Island")
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setContentIntent(openNotchPendingIntent())
            .addAction(android.R.drawable.ic_menu_view, "Open notch", openNotchPendingIntent())
            .build()
    }

    /** Keeps the lock-screen summary in step with the live items. Rebuilds only when the text changes. */
    private fun refreshLiveSummaryNotification() {
        try {
            val line = NotchLiveHub.summaryLine()
            if (line == lastLiveLine) return
            lastLiveLine = line
            val notification = buildForegroundNotification(line)
            foregroundNotification = notification
            val manager = getSystemService(NotificationManager::class.java)
            manager?.notify(NOTIFICATION_ID, notification)
        } catch (_: Exception) {
        }
    }

    private fun createForegroundNotification() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "LumaDynamicNotch Weather Island",
                    NotificationManager.IMPORTANCE_LOW
                )
                val manager = getSystemService(NotificationManager::class.java)
                manager?.createNotificationChannel(channel)
            }
            val notification: Notification = buildForegroundNotification(NotchLiveHub.summaryLine())

            foregroundNotification = notification
            startNotchForeground(notification)
        } catch (_: Exception) {
        }
    }

    private fun startNotchForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
            try {
                startForeground(NOTIFICATION_ID, notification, types)
                return
            } catch (_: Exception) {
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                try {
                    startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                    return
                } catch (_: Exception) {
                }
            }
        }
        try {
            startForeground(NOTIFICATION_ID, notification)
        } catch (_: Exception) {
        }
    }

    // After a failed fetch the next try comes sooner: after 30 s, 1 min, 2 min, then every 5 min until it works.
    private fun scheduleWeatherRetry() {
        weatherRetryJob?.cancel()
        val waits = longArrayOf(30_000L, 60_000L, 120_000L, 300_000L)
        val wait = waits[minOf(weatherRetryAttempt, waits.size - 1)]
        weatherRetryAttempt++
        weatherRetryJob = scope.launch {
            delay(wait)
            fetchWeatherForecast()
        }
    }

    private fun startWeatherAndLiveLoops() {
        scope.launch {
            while (isActive) {
                if (screenOnForWeather) fetchWeatherForecast()
                delay(300_000L)
            }
        }
        scope.launch {
            while (isActive) {
                pollActiveMediaSession()
                overlayView?.tickLiveActivity()
                delay(650L)
            }
        }
    }

    private fun resolveAppIconBitmap(pkg: String): Pair<String, Bitmap?> {
        if (pkg.isBlank()) return Pair("Media", null)
        val appLabel = try {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (_: Exception) {
            pkg.substringAfterLast(".").replaceFirstChar { it.uppercase() }
        }

        if (appIconCache.containsKey(pkg)) {
            return Pair(appLabel, appIconCache[pkg])
        }

        val bmp = try {
            val drawable: Drawable = packageManager.getApplicationIcon(pkg)
            if (drawable is BitmapDrawable && drawable.bitmap != null) {
                Bitmap.createScaledBitmap(drawable.bitmap, 192, 192, true)
            } else {
                val b = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
                val c = Canvas(b)
                drawable.setBounds(0, 0, 192, 192)
                drawable.draw(c)
                b
            }
        } catch (_: Exception) {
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

    private fun isLiveMediaSession(ctrl: MediaController, nowElapsed: Long): Boolean {
        val pkg = ctrl.packageName
        if (isMediaAppHidden(pkg)) return false
        return when (ctrl.playbackState?.state) {
            PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING -> {
                val real = isAudibleRecently(nowElapsed)
                if (real) lastRealPlayAtByPackage[pkg] = nowElapsed
                real
            }

            PlaybackState.STATE_PAUSED -> {
                val lastPlay = lastRealPlayAtByPackage[pkg]
                lastPlay != null && nowElapsed - lastPlay <= pausedGraceMs
            }

            else -> false
        }
    }

    private fun isAudibleRecently(nowElapsed: Long): Boolean {
        val at = lastAudibleAtMs ?: return false
        return nowElapsed - at <= audibleGraceMs
    }

    private fun hasTrackDuration(ctrl: MediaController): Boolean {
        return (ctrl.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L) > 0L
    }

    private fun isMediaAppHidden(pkg: String): Boolean {
        val hidden = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("media_hidden_pkgs", "") ?: ""
        return hidden.isNotEmpty() && hidden.split("|").contains(pkg)
    }

    private fun rememberMediaApp(pkg: String) {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val seen = seenMediaPkgs ?: (prefs.getString("media_seen_pkgs", "") ?: "")
            .split("|").filter { it.isNotBlank() }.toMutableSet().also { seenMediaPkgs = it }
        if (pkg.isBlank() || seen.contains(pkg) || seen.size >= 30) return
        seen.add(pkg)
        prefs.edit().putString("media_seen_pkgs", seen.joinToString("|")).apply()
    }

    private fun pollActiveMediaSession() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean("media_pill_enabled", true)) {
            springMediaEngine?.clearMediaState()
            overlayView?.applyMediaState(MediaState(active = false))
            return
        }
        try {
            val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
            val comp = ComponentName(this, NotchNotificationListenerService::class.java)
            val controllers: List<MediaController> = msm.getActiveSessions(comp)
            val nowElapsed = SystemClock.elapsedRealtime()
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (audioManager?.isMusicActive == true) lastAudibleAtMs = nowElapsed
            controllers.forEach { rememberMediaApp(it.packageName) }
            val liveSessions = controllers.filter { isLiveMediaSession(it, nowElapsed) }
            val chosen = liveSessions.firstOrNull {
                it.playbackState?.state == PlaybackState.STATE_PLAYING && hasTrackDuration(it)
            } ?: liveSessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
                ?: liveSessions.firstOrNull()

            if (chosen == null) {
                springMediaEngine?.clearMediaState()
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

            val state = MediaState(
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
            )
            springMediaEngine?.updateMediaFromBitmap(
                title = title,
                artist = artist,
                isPlaying = isPlaying,
                artwork = artBitmap
            )
            overlayView?.applyMediaState(state, controller = chosen)
        } catch (_: SecurityException) {
            springMediaEngine?.clearMediaState()
            overlayView?.applyMediaState(MediaState(active = false))
        } catch (_: Exception) {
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

    private fun isHighLandslideTerrain(elevationM: Double): Boolean = elevationM >= 700.0

    private fun buildWeatherAlerts(
        tempC: Double,
        feelsC: Double,
        highC: Double,
        windKmh: Double,
        uvIndex: Double,
        precipChance: Int,
        precipSumMm: Double,
        aqiUs: Int,
        code: Int,
        elevationM: Double
    ): List<WeatherAlertItem> {
        val list = ArrayList<WeatherAlertItem>()
        val isMountainZone = isHighLandslideTerrain(elevationM)

        if (code in listOf(95, 96, 99)) {
            list.add(
                WeatherAlertItem(
                    code = "STORM",
                    title = "Thunderstorm Warning",
                    detail = "Lightning & gusty outflow risk nearby",
                    severityColor = android.graphics.Color.parseColor("#FF453A")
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
                    severityColor = android.graphics.Color.parseColor("#FF2D55")
                )
            )
        } else if (isModerateFloodRisk) {
            list.add(
                WeatherAlertItem(
                    code = "FLOOD",
                    title = "Urban / River Flood Watch",
                    detail = "Rainfall ${String.format(Locale.US, "%.0f", precipSumMm)}mm • Waterlogging & drainage overflow risk",
                    severityColor = android.graphics.Color.parseColor("#FF9F0A")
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
                    severityColor = android.graphics.Color.parseColor("#FF6B00")
                )
            )
        }

        if (tempC >= 40.0 || feelsC >= 42.0 || highC >= 42.0) {
            list.add(
                WeatherAlertItem(
                    code = "HEAT",
                    title = "Extreme Heatwave Alert",
                    detail = "Feels ${feelsC.toInt()}°C • High ${highC.toInt()}°C • Stay hydrated",
                    severityColor = android.graphics.Color.parseColor("#FF6B00")
                )
            )
        } else if (tempC >= 35.0 || feelsC >= 37.0) {
            list.add(
                WeatherAlertItem(
                    code = "WARM",
                    title = "Heat Advisory",
                    detail = "Elevated heat stress • Feels ${feelsC.toInt()}°C",
                    severityColor = android.graphics.Color.parseColor("#FF9F0A")
                )
            )
        }

        if (windKmh >= 45.0) {
            list.add(
                WeatherAlertItem(
                    code = "WIND",
                    title = "High Wind Warning",
                    detail = "Strong gusts up to ${windKmh.toInt()} km/h",
                    severityColor = android.graphics.Color.parseColor("#64D2FF")
                )
            )
        }

        if (uvIndex >= 8.0) {
            list.add(
                WeatherAlertItem(
                    code = "UV",
                    title = "High UV Radiation Alert",
                    detail = "UV Index ${uvIndex.toInt()} • Sun protection advised",
                    severityColor = android.graphics.Color.parseColor("#FFD60A")
                )
            )
        }

        if (aqiUs >= 150) {
            list.add(
                WeatherAlertItem(
                    code = "AQI",
                    title = "Unhealthy Air Quality",
                    detail = "US AQI $aqiUs • Limit prolonged outdoor exertion",
                    severityColor = android.graphics.Color.parseColor("#FF453A")
                )
            )
        } else if (precipChance >= 75 && !isSevereFlood && !isModerateFloodRisk) {
            list.add(
                WeatherAlertItem(
                    code = "RAIN",
                    title = "Heavy Rain Advisory",
                    detail = "Precipitation chance ${precipChance}% • ${String.format(Locale.US, "%.0f", precipSumMm)}mm",
                    severityColor = android.graphics.Color.parseColor("#0A84FF")
                )
            )
        }

        return list
    }

    private fun parseLocalDayTimeMs(isoString: String): Long? {
        return try {
            val clean = if (isoString.length >= 16) isoString.substring(0, 16) else isoString
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.getDefault()).parse(clean)?.time
        } catch (_: Exception) {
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

    private fun fetchFavoritesWeather(favs: List<FavoriteWeatherLocation>): List<FavoriteCityWeather> {
        if (favs.isEmpty()) return emptyList()
        val result = ArrayList<FavoriteCityWeather>()
        for (loc in favs.take(WeatherStore.MAX_FAVORITES)) {
            var conn: HttpURLConnection? = null
            try {
                val urlStr =
                    "https://api.open-meteo.com/v1/forecast?latitude=${loc.lat}&longitude=${loc.lon}" +
                        "&current=temperature_2m,relative_humidity_2m,weather_code,wind_speed_10m,is_day"
                conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5500
                    readTimeout = 5500
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val cur = JSONObject(body).optJSONObject("current") ?: continue
                val tC = cur.optDouble("temperature_2m", 0.0)
                val hum = cur.optInt("relative_humidity_2m", 0)
                val wind = cur.optDouble("wind_speed_10m", 0.0)
                val wCode = cur.optInt("weather_code", 0)
                val dayFlag = cur.optInt("is_day", 1) == 1
                result.add(
                    FavoriteCityWeather(
                        location = loc,
                        tempC = tC,
                        condition = mapWmoCode(code = wCode, isDay = dayFlag, humidity = hum, windKmh = wind),
                        humidity = hum,
                        windKmh = wind
                    )
                )
            } catch (_: Exception) {
            } finally {
                try {
                    conn?.disconnect()
                } catch (_: Exception) {
                }
            }
        }
        return result
    }

    private fun fetchWeatherForecast() {
        if (weatherFetchInFlight) return
        weatherFetchInFlight = true
        scope.launch(Dispatchers.IO) {
            try {
                val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val weatherModeEnabled = WeatherStore.isEnabled(prefs)
                val favoriteList = if (weatherModeEnabled) WeatherStore.getFavorites(prefs) else emptyList()
                val activeFavId = WeatherStore.getActiveId(prefs)
                val activeFavIndex = favoriteList.indexOfFirst { it.id.equals(activeFavId, ignoreCase = true) }.coerceAtLeast(0)
                val selectedFavorite = favoriteList.firstOrNull { it.id.equals(activeFavId, ignoreCase = true) }

                val activeOverrideLat = if (prefs.contains("quick_loc_lat")) prefs.getFloat("quick_loc_lat", 0f).toDouble() else null
                val activeOverrideLon = if (prefs.contains("quick_loc_lon")) prefs.getFloat("quick_loc_lon", 0f).toDouble() else null
                val activeOverrideName = prefs.getString("quick_loc_name", null)

                val targetCoords: Pair<Double, Double>?
                val locationLabel: String

                if (selectedFavorite != null && (selectedFavorite.lat != 0.0 || selectedFavorite.lon != 0.0)) {
                    targetCoords = Pair(selectedFavorite.lat, selectedFavorite.lon)
                    locationLabel = selectedFavorite.displayLabel()
                } else if (!activeOverrideName.isNullOrBlank() && activeOverrideLat != null && activeOverrideLon != null && (activeOverrideLat != 0.0 || activeOverrideLon != 0.0)) {
                    targetCoords = Pair(activeOverrideLat, activeOverrideLon)
                    locationLabel = activeOverrideName
                } else {
                    val forceFresh = prefs.getBoolean("gps_force_fresh", false)
                    targetCoords = resolveFreshDeviceCoordinates(forceFresh)
                    if (targetCoords != null && forceFresh) {
                        prefs.edit().putBoolean("gps_force_fresh", false).apply()
                    }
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
                    locationLabel = resolveMohallaLabel(targetCoords.first, targetCoords.second)
                    withContext(Dispatchers.Main) { overlayView?.showResolvedLocation(locationLabel) }
                    prefs.edit()
                        .putString("detected_location_label", locationLabel)
                        .putFloat("gps_cached_lat", targetCoords.first.toFloat())
                        .putFloat("gps_cached_lon", targetCoords.second.toFloat())
                        .apply()
                }

                val favWeatherList = if (favoriteList.isNotEmpty()) fetchFavoritesWeather(favoriteList) else emptyList()

                val lat = targetCoords.first
                val lon = targetCoords.second

                val weatherUrl =
                    "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                        "&current=temperature_2m,relative_humidity_2m,apparent_temperature,dew_point_2m,surface_pressure,visibility,is_day,weather_code,wind_speed_10m,wind_gusts_10m,uv_index,cloud_cover" +
                        "&minutely_15=precipitation,precipitation_probability" +
                        "&hourly=temperature_2m,weather_code,precipitation_probability,cloud_cover" +
                        "&daily=temperature_2m_max,temperature_2m_min,weather_code,sunrise,sunset,precipitation_probability_max,precipitation_sum" +
                        "&timezone=auto&forecast_days=14"

                var conn: HttpURLConnection? = null
                val root = try {
                    conn = (URL(weatherUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 8500
                        readTimeout = 8500
                    }
                    JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                } finally {
                    try {
                        conn?.disconnect()
                    } catch (_: Exception) {
                    }
                }

                var aqiUs = 42
                var aqiConn: HttpURLConnection? = null
                try {
                    val aqiUrl = "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=$lat&longitude=$lon&current=us_aqi"
                    aqiConn = (URL(aqiUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 4000
                        readTimeout = 4000
                    }
                    val aqiRoot = JSONObject(aqiConn.inputStream.bufferedReader().use { it.readText() })
                    aqiUs = aqiRoot.optJSONObject("current")?.optInt("us_aqi", 42) ?: 42
                } catch (_: Exception) {
                } finally {
                    try {
                        aqiConn?.disconnect()
                    } catch (_: Exception) {
                    }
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
                    val dLabel = when (d) {
                        0 -> "Today"
                        1 -> "Tom"
                        else -> try {
                            val parsed = dayFmtIn.parse(dailyTimeArr?.optString(d, "") ?: "")
                            if (parsed != null) dayFmtOut.format(parsed) else "D${d + 1}"
                        } catch (_: Exception) {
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
                // Twenty-four hours are kept: the notch shows the first six, and the summary looks ahead to tonight.
                for (offset in 0 until 24) {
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
                    tempC = tempC,
                    feelsC = feelsC,
                    highC = highC,
                    windKmh = windKmh,
                    uvIndex = uvIndex,
                    precipChance = precipChance,
                    precipSumMm = precipSumMm,
                    aqiUs = aqiUs,
                    code = code,
                    elevationM = root.optDouble("elevation", 0.0)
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
                    isFromOfflineCache = false,
                    favoriteWeathers = favWeatherList,
                    activeFavoriteIndex = activeFavIndex,
                    sunriseTodMs = todMsOfDay(sunriseIso),
                    sunsetTodMs = todMsOfDay(sunsetIso)
                )

                saveOfflineWeatherCache(snapshot)

                withContext(Dispatchers.Main) {
                    overlayView?.applyWeatherSnapshot(snapshot)
                    weatherRetryAttempt = 0
                    weatherRetryJob?.cancel()
                }
            } catch (_: Exception) {
                val cached = loadOfflineWeatherCache()
                withContext(Dispatchers.Main) {
                    if (cached != null) {
                        overlayView?.applyWeatherSnapshot(cached.copy(isFromOfflineCache = true))
                    } else {
                        overlayView?.setStatusNote("Sync Retry Pending")
                    }
                    scheduleWeatherRetry()
                }
            } finally {
                weatherFetchInFlight = false
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun resolveFreshDeviceCoordinates(forceFresh: Boolean = false): Pair<Double, Double>? {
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

        val isStale = forceFresh || bestLast == null || (System.currentTimeMillis() - bestLast.time) > 300_000L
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
                            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {
                            }

                            override fun onProviderEnabled(provider: String) {
                            }

                            override fun onProviderDisabled(provider: String) {
                            }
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
    private fun resolveMohallaLabel(lat: Double, lon: Double): String {
        val fromGeocoder = try {
            geocoderPlaceName(lat, lon)
        } catch (_: Exception) {
            null
        }
        if (fromGeocoder != null && fromGeocoder.contains(",")) return fromGeocoder
        val fromMap = try {
            nominatimPlaceName(lat, lon)
        } catch (_: Exception) {
            null
        }
        return fromMap ?: fromGeocoder ?: String.format(Locale.US, "%.2f°, %.2f°", lat, lon)
    }

    @Suppress("DEPRECATION")
    private fun geocoderPlaceName(lat: Double, lon: Double): String? {
        val list = Geocoder(this, Locale.getDefault()).getFromLocation(lat, lon, 1)
        if (list.isNullOrEmpty()) return null
        val addr = list[0]
        val area = addr.subLocality ?: addr.thoroughfare
        val city = addr.locality ?: addr.subAdminArea ?: addr.adminArea
        return when {
            !area.isNullOrBlank() && !city.isNullOrBlank() && !area.equals(city, ignoreCase = true) -> "$area, $city"
            !city.isNullOrBlank() -> city
            !area.isNullOrBlank() -> area
            else -> null
        }
    }

    private fun nominatimPlaceName(lat: Double, lon: Double): String? {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(
                "https://nominatim.openstreetmap.org/reverse?format=jsonv2&zoom=18&addressdetails=1&accept-language=en" +
                    "&lat=${String.format(Locale.US, "%.6f", lat)}&lon=${String.format(Locale.US, "%.6f", lon)}"
            )
            conn = url.openConnection() as HttpURLConnection
            conn.connectTimeout = 4000
            conn.readTimeout = 4000
            conn.setRequestProperty("User-Agent", "LumaDynamicNotch/1.0 (Android)")
            if (conn.responseCode != 200) return null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val addr = JSONObject(body).optJSONObject("address") ?: return null
            val area = listOf("neighbourhood", "suburb", "quarter", "city_district", "residential", "village", "hamlet")
                .map { addr.optString(it, "") }
                .firstOrNull { it.isNotBlank() }
            val city = listOf("city", "town", "municipality", "county", "state_district", "state")
                .map { addr.optString(it, "") }
                .firstOrNull { it.isNotBlank() }
            when {
                !area.isNullOrBlank() && !city.isNullOrBlank() && !area.equals(city, ignoreCase = true) -> "$area, $city"
                !area.isNullOrBlank() -> area
                !city.isNullOrBlank() -> city
                else -> null
            }
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    private fun todMsOfDay(iso: String): Long {
        val ms = parseLocalDayTimeMs(iso) ?: return -1L
        val cal = Calendar.getInstance()
        cal.timeInMillis = ms
        return cal.get(Calendar.HOUR_OF_DAY) * 3_600_000L + cal.get(Calendar.MINUTE) * 60_000L
    }

    private fun checkIsGoldenHour(sunriseIso: String, sunsetIso: String): Boolean {
        return try {
            val now = System.currentTimeMillis()
            val sr = parseLocalDayTimeMs(sunriseIso) ?: return false
            val ss = parseLocalDayTimeMs(sunsetIso) ?: return false
            val windowMs = 45 * 60 * 1000L
            abs(now - sr) <= windowMs || abs(now - ss) <= windowMs
        } catch (_: Exception) {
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
        // Haze: the air is dusty (US AQI from the air-quality data), the humidity is not high, and it is daylight.
        val hazyAir = isDay && aqiUs >= 120 && humidity < 80
        return when (code) {
            0 -> when {
                !isDay -> "night_clear"
                windKmh >= 34.0 -> "windy"
                hazyAir -> "haze"
                else -> "sunny"
            }
            1 -> when {
                !isDay && cloudCover < 55 -> "night_clear"
                windKmh >= 34.0 -> "windy"
                hazyAir -> "haze"
                cloudCover >= 55 -> "clouds"
                isDay -> "partly_cloudy"
                else -> "night_clear"
            }

            2 -> if (windKmh >= 36.0) {
                "windy"
            } else if (hazyAir) {
                "haze"
            } else if (cloudCover >= 75) {
                "clouds"
            } else {
                "partly_cloudy"
            }

            3 -> if (windKmh >= 38.0) "windy" else if (hazyAir) "haze" else "grey_sky"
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
        isRunning = false
        NotchLiveHub.removeListener(liveSummaryListener)
        springMediaEngine?.shutdown()
        springMediaEngine = null
        removeTouchStrip()
        compactNotice?.remove()
        if (isReceiverRegistered) {
            try {
                unregisterReceiver(receiver)
            } catch (_: Exception) {
            }
            isReceiverRegistered = false
        }
        try {
            val tm = getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            @Suppress("DEPRECATION")
            tm?.listen(legacyPhoneListener, PhoneStateListener.LISTEN_NONE)
        } catch (_: Exception) {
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

class NotchNotificationListenerService : NotificationListenerService() {
    private val lastSeenBySig = HashMap<String, Long>()

    private fun notificationCategory(pkg: String, notification: Notification?, title: String, text: String): String {
        val lowerPkg = pkg.lowercase(Locale.US)
        val lower = "$title $text".lowercase(Locale.US)
        val category = notification?.category
        return when {
            category == Notification.CATEGORY_CALL || lowerPkg.contains("dialer") ||
                lowerPkg.contains("incallui") || lowerPkg == "com.android.phone" ||
                lower.contains("missed call") || lower.contains("incoming call") -> "calls"

            lowerPkg.contains("bank") || lowerPkg.contains("wallet") || lowerPkg.contains("pay") ||
                lower.contains("otp") || lower.contains("one-time") || lower.contains("verification code") ||
                lower.contains("debited") || lower.contains("credited") || lower.contains("transaction") ||
                lower.contains("upi") || lower.contains("payment") -> "money"

            lower.contains("login") || lower.contains("sign-in") || lower.contains("sign in") ||
                lower.contains("new device") || lower.contains("password") || lower.contains("security") ||
                lower.contains("suspicious") -> "security"

            category == Notification.CATEGORY_TRANSPORT || category == Notification.CATEGORY_PROGRESS ||
                lowerPkg.contains("uber") || lowerPkg.contains("careem") || lowerPkg.contains("foodpanda") ||
                lowerPkg.contains("talabat") || lowerPkg.contains("swiggy") || lowerPkg.contains("zomato") ||
                lowerPkg.contains("deliver") || lowerPkg.contains("amazon") || lowerPkg.contains("daraz") ||
                lowerPkg.contains("doordash") || lowerPkg.contains("instacart") ||
                lower.contains("arriving") || lower.contains("driver") || lower.contains("shipped") ||
                lower.contains("courier") || lower.contains("rider") -> "deliveries"

            category == Notification.CATEGORY_MESSAGE || category == Notification.CATEGORY_EMAIL ||
                lowerPkg.contains("whatsapp") || lowerPkg.contains("messag") || lowerPkg.contains("telegram") ||
                lowerPkg.contains("messenger") || lowerPkg.contains("gmail") || lowerPkg.contains("outlook") ||
                lowerPkg.contains("signal") -> "messages"

            lowerPkg.contains("weather") || lowerPkg.contains("accuweather") ||
                lower.contains("flood") || lower.contains("heat") || lower.contains("storm") ||
                lower.contains("warning") -> "weather"

            else -> "other"
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        try {
            activeNotifications?.forEach { NotchLiveHub.capture(this, it) }
        } catch (_: Exception) {
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        super.onNotificationRemoved(sbn)
        try {
            sbn?.key?.let { NotchLiveHub.remove(it) }
        } catch (_: Exception) {
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        try {
            val item = sbn ?: return
            NotchLiveHub.capture(this, item)
            if (item.packageName == packageName) return
            val extras = item.notification?.extras ?: return
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim() ?: ""
            val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim() ?: ""
            if (title.isEmpty() && text.isEmpty()) return

            val sig = "${item.packageName}|${title.lowercase(Locale.US)}|${text.lowercase(Locale.US)}"
            val now = System.currentTimeMillis()
            val prevAt = lastSeenBySig[sig] ?: 0L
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
            } catch (_: Exception) {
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
                    .putExtra("category", notificationCategory(item.packageName, item.notification, title, text))
            )
        } catch (_: Exception) {
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        try {
            if (context != null && intent?.action == Intent.ACTION_BOOT_COMPLETED) {
                val prefs = context.getSharedPreferences(NotchOverlayService.PREFS_NAME, Context.MODE_PRIVATE)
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
