package com.tenzo.notch

import android.Manifest
import android.animation.ValueAnimator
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
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.telephony.TelephonyManager
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

class NotchNotificationListenerService : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        sbn ?: return
        try {
            val pkg = sbn.packageName ?: return
            if (pkg == applicationContext.packageName) return
            val extras = sbn.notification?.extras
            val title = extras?.getCharSequence("android.title")?.toString()?.trim().orEmpty()
            val text = extras?.getCharSequence("android.text")?.toString()?.trim().orEmpty()
            val summary = when {
                title.isNotEmpty() && text.isNotEmpty() -> "$title: $text"
                title.isNotEmpty() -> title
                text.isNotEmpty() -> text
                else -> "New alert from ${pkg.substringAfterLast('.')}"
            }
            NotchOverlayService.latestPeekPackage = pkg
            NotchOverlayService.latestPeekSummary = summary.take(80)
            NotchOverlayService.latestPeekTimestampMs = System.currentTimeMillis()
        } catch (_: Exception) {
        }
    }
}

class NotchOverlayService : Service() {

    companion object {
        const val ACTION_REFRESH_SETTINGS = "com.tenzo.notch.action.REFRESH_SETTINGS"
        const val ACTION_SET_WEATHER_MODE = "com.tenzo.notch.action.SET_WEATHER_MODE"
        const val ACTION_FORCE_WEATHER_SYNC = "com.tenzo.notch.action.FORCE_WEATHER_SYNC"
        const val EXTRA_WEATHER_MODE = "extra_weather_mode"

        private const val CHANNEL_ID = "tenzo_overlay_channel"
        private const val NOTIFICATION_ID = 1001

        @Volatile var latestPeekPackage: String = ""
        @Volatile var latestPeekSummary: String = ""
        @Volatile var latestPeekTimestampMs: Long = 0L
    }

    private lateinit var windowManager: WindowManager
    private lateinit var prefs: SharedPreferences
    private var overlayView: AnimatedNotchWeatherView? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var weatherPollJob: Job? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private var isExpanded = false
    private var expandProgress = 0f
    private var expandAnimator: ValueAnimator? = null

    private var isScreenInteractive = true
    private var isLandscape = false

    private var batteryPct = 85
    private var isCharging = false
    private var chargeLimitMode = "optimized"
    private var batteryEdgeGlowEnabled = true
    private var optimizedChargingEnabled = true

    private var featureMediaPill = true
    private var featureCallTimerActivity = true
    private var featureSmartNotifPeek = true
    private var pauseWhenScreenOff = true
    private var autoHideLandscape = true
    private var smartPeekAllowedApps = ""

    private var mediaTitle = ""
    private var mediaArtist = ""
    private var mediaAlbum = ""
    private var mediaPackage = ""
    private var mediaAppShortTag = ""
    private var mediaArtworkBitmap: Bitmap? = null
    private var mediaPlaying = false
    private var activeMediaController: MediaController? = null
    private var callOrActivityLabel = ""

    private var currentWeatherCode = 0
    private var currentTempC = 28.0
    private var currentHighC = 31.0
    private var currentLowC = 21.0
    private var currentHumidity = 58
    private var currentWindKmh = 14.0
    private var currentUsAqi = 64
    private var currentLocationName = "North Karachi, Karachi"
    private var useFahrenheit = false
    private var weatherOverrideMode = "auto"
    private var hourlyTempsC = List(6) { 28.0 }
    private var hourlyCodes = List(6) { 0 }
    private var hourlyLabels = listOf("Now", "+1h", "+2h", "+3h", "+4h", "+5h")

    private val systemStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            intent ?: return
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenInteractive = false
                    overlayView?.setScreenActive(!pauseWhenScreenOff)
                }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    isScreenInteractive = true
                    overlayView?.setScreenActive(true)
                    refreshLiveSystemTelemetry()
                }
                Intent.ACTION_BATTERY_CHANGED -> {
                    readBatteryFromIntent(intent)
                    overlayView?.updateTelemetry(
                        batteryPct = batteryPct,
                        isCharging = isCharging,
                        edgeGlow = batteryEdgeGlowEnabled,
                        chargeLimitMode = chargeLimitMode,
                        optimizedCharging = optimizedChargingEnabled
                    )
                }
                Intent.ACTION_CONFIGURATION_CHANGED -> {
                    checkOrientationAndVisibility()
                }
            }
        }
    }

    private val liveActivityTicker = object : Runnable {
        override fun run() {
            refreshLiveSystemTelemetry()
            mainHandler.postDelayed(this, 1200L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        prefs = getSharedPreferences("tenzo_prefs", Context.MODE_PRIVATE)

        createNotificationChannel()
        startForegroundSafe()

        loadSettingsFromPrefs()
        seedInitialBatteryState()
        registerReceiversSafe()
        createAndAttachOverlaySafe()
        checkOrientationAndVisibility()

        mainHandler.removeCallbacks(liveActivityTicker)
        mainHandler.post(liveActivityTicker)

        startWeatherPollingLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundSafe()
        loadSettingsFromPrefs()

        when (intent?.action) {
            ACTION_SET_WEATHER_MODE -> {
                val mode = intent.getStringExtra(EXTRA_WEATHER_MODE) ?: "auto"
                weatherOverrideMode = mode
                prefs.edit().putString("weather_override_mode", mode).apply()
                overlayView?.setWeatherMode(mode)
            }
            ACTION_FORCE_WEATHER_SYNC -> {
                triggerImmediateWeatherFetch()
            }
            ACTION_REFRESH_SETTINGS -> {
                overlayView?.setWeatherMode(weatherOverrideMode)
            }
        }

        refreshLiveSystemTelemetry()
        updateOverlayLayoutParamsSafe()
        checkOrientationAndVisibility()
        return START_STICKY
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(liveActivityTicker)
        expandAnimator?.cancel()
        weatherPollJob?.cancel()
        serviceScope.cancel()
        try {
            unregisterReceiver(systemStateReceiver)
        } catch (_: Exception) {
        }
        try {
            overlayView?.stopAnimationLoop()
            overlayView?.let { windowManager.removeView(it) }
        } catch (_: Exception) {
        }
        overlayView = null
        super.onDestroy()
    }

    private fun loadSettingsFromPrefs() {
        val usingCustom = prefs.getBoolean("use_custom_city", false)
        currentLocationName = if (usingCustom) {
            prefs.getString("custom_city_label", prefs.getString("last_location_name", "North Karachi, Karachi"))
                ?: "North Karachi, Karachi"
        } else {
            prefs.getString("last_location_name", "North Karachi, Karachi") ?: "North Karachi, Karachi"
        }
        useFahrenheit = prefs.getBoolean("use_fahrenheit", false)
        weatherOverrideMode = prefs.getString("weather_override_mode", "auto") ?: "auto"

        featureMediaPill = prefs.getBoolean("feature_media_pill", true)
        featureCallTimerActivity = prefs.getBoolean("feature_call_timer_activity", true)
        featureSmartNotifPeek = prefs.getBoolean("feature_smart_notif_peek", true)
        pauseWhenScreenOff = prefs.getBoolean("pause_when_screen_off", true)
        autoHideLandscape = prefs.getBoolean("auto_hide_landscape", true)
        smartPeekAllowedApps = prefs.getString("smart_peek_allowed_apps", "") ?: ""

        batteryEdgeGlowEnabled = prefs.getBoolean("battery_edge_glow", true)
        optimizedChargingEnabled = prefs.getBoolean("optimized_battery_charging", true)
        chargeLimitMode = prefs.getString("charge_limit_mode", "optimized") ?: "optimized"

        overlayView?.applyConfig(
            style = prefs.getString("notch_style", "dynamic_island") ?: "dynamic_island",
            widthDp = prefs.getInt("notch_width_dp", 212).coerceIn(100, 340),
            heightDp = prefs.getInt("notch_height_dp", 42).coerceIn(24, 90),
            topMarginDp = prefs.getInt("notch_top_margin_dp", 9).coerceIn(0, 60),
            offsetXDp = prefs.getInt("notch_offset_x_dp", 0).coerceIn(-120, 120),
            useFahrenheit = useFahrenheit,
            weatherMode = weatherOverrideMode
        )
        overlayView?.updateTelemetry(
            batteryPct = batteryPct,
            isCharging = isCharging,
            edgeGlow = batteryEdgeGlowEnabled,
            chargeLimitMode = chargeLimitMode,
            optimizedCharging = optimizedChargingEnabled
        )
    }

    private fun seedInitialBatteryState() {
        try {
            val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (intent != null) {
                readBatteryFromIntent(intent)
            } else {
                val bm = getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
                val cap = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: 85
                if (cap in 1..100) batteryPct = cap
            }
        } catch (_: Exception) {
        }
    }

    private fun readBatteryFromIntent(intent: Intent) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (level >= 0 && scale > 0) {
            batteryPct = ((level * 100f) / scale).toInt().coerceIn(0, 100)
        }
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL ||
            plugged != 0
    }

    private fun refreshLiveSystemTelemetry() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            isScreenInteractive = pm?.isInteractive ?: true
        } catch (_: Exception) {
        }

        if (featureCallTimerActivity) {
            var activeCall = ""
            try {
                val tm = getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
                val hasPhonePerm = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
                if (hasPhonePerm) {
                    val state = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        tm?.callStateForSubscription ?: TelephonyManager.CALL_STATE_IDLE
                    } else {
                        @Suppress("DEPRECATION")
                        tm?.callState ?: TelephonyManager.CALL_STATE_IDLE
                    }
                    if (state == TelephonyManager.CALL_STATE_RINGING) activeCall = "Incoming Call"
                    else if (state == TelephonyManager.CALL_STATE_OFFHOOK) activeCall = "Call Active"
                }
            } catch (_: Exception) {
            }

            if (activeCall.isNotEmpty()) {
                callOrActivityLabel = activeCall
            } else if (isCharging) {
                callOrActivityLabel = if (chargeLimitMode == "limit_80") {
                    "Charging • 80% Limit"
                } else {
                    "Charging • $batteryPct%"
                }
            } else {
                callOrActivityLabel = ""
            }
        } else {
            callOrActivityLabel = ""
        }

        if (featureMediaPill) {
            updateActiveMediaSessionInfo()
        } else {
            clearMediaState()
        }

        var peekText = ""
        if (featureSmartNotifPeek && latestPeekSummary.isNotBlank()) {
            val ageMs = System.currentTimeMillis() - latestPeekTimestampMs
            if (ageMs in 0..12000L) {
                val filterRaw = smartPeekAllowedApps.trim()
                val allowed = if (filterRaw.isEmpty()) {
                    true
                } else {
                    val keywords = filterRaw.split(",").map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }
                    keywords.any { kw -> latestPeekPackage.lowercase(Locale.ROOT).contains(kw) }
                }
                if (allowed) {
                    peekText = latestPeekSummary
                }
            }
        }

        overlayView?.setLiveActivities(
            mediaActive = mediaPlaying,
            mediaTitle = mediaTitle,
            mediaArtist = mediaArtist,
            mediaAlbum = mediaAlbum,
            mediaAppTag = mediaAppShortTag,
            mediaArtwork = mediaArtworkBitmap,
            activityBadge = callOrActivityLabel,
            peekSummary = peekText
        )
    }

    private fun clearMediaState() {
        mediaTitle = ""
        mediaArtist = ""
        mediaAlbum = ""
        mediaPackage = ""
        mediaAppShortTag = ""
        mediaArtworkBitmap = null
        mediaPlaying = false
        activeMediaController = null
    }

    private fun updateActiveMediaSessionInfo() {
        var foundTitle = ""
        var foundArtist = ""
        var foundAlbum = ""
        var foundPkg = ""
        var foundTag = ""
        var foundArt: Bitmap? = null
        var foundPlaying = false
        var chosenController: MediaController? = null

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                val msm = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
                val listenerComponent = ComponentName(this, NotchNotificationListenerService::class.java)
                val controllers: List<MediaController>? = try {
                    msm?.getActiveSessions(listenerComponent)
                } catch (_: SecurityException) {
                    try {
                        msm?.getActiveSessions(null)
                    } catch (_: SecurityException) {
                        null
                    }
                }

                if (!controllers.isNullOrEmpty()) {
                    val playingController = controllers.firstOrNull {
                        it.playbackState?.state == PlaybackState.STATE_PLAYING ||
                            it.playbackState?.state == PlaybackState.STATE_BUFFERING
                    }
                    if (playingController != null) {
                        chosenController = playingController
                        foundPlaying = true
                        val meta = playingController.metadata
                        foundPkg = playingController.packageName.orEmpty()
                        foundTitle = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty()
                        foundArtist = (
                            meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                                ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
                                ?: ""
                            ).trim()
                        foundAlbum = meta?.getString(MediaMetadata.METADATA_KEY_ALBUM)?.trim().orEmpty()
                        foundArt = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                    }
                }
            }
        } catch (_: Exception) {
        }

        if (!foundPlaying) {
            try {
                val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                if (am?.isMusicActive == true) {
                    foundPlaying = true
                    foundTitle = mediaTitle.ifBlank { "Now Playing" }
                    foundArtist = mediaArtist.ifBlank { "Active Audio" }
                    foundTag = mediaAppShortTag.ifBlank { "AU" }
                }
            } catch (_: Exception) {
            }
        }

        if (!foundPlaying) {
            clearMediaState()
            return
        }

        if (foundTag.isEmpty()) {
            foundTag = deriveAppShortTag(foundPkg)
        }
        if (foundTitle.isEmpty()) {
            foundTitle = deriveFriendlyAppName(foundPkg)
        }

        mediaTitle = foundTitle
        mediaArtist = foundArtist
        mediaAlbum = foundAlbum
        mediaPackage = foundPkg
        mediaAppShortTag = foundTag
        mediaArtworkBitmap = foundArt
        mediaPlaying = true
        activeMediaController = chosenController
    }

    private fun deriveAppShortTag(pkg: String): String {
        val p = pkg.lowercase(Locale.ROOT)
        return when {
            p.contains("spotify") -> "SP"
            p.contains("youtube") -> "YT"
            p.contains("music") -> "MS"
            p.contains("soundcloud") -> "SC"
            p.contains("deezer") -> "DZ"
            p.contains("apple") -> "AM"
            p.isNotEmpty() -> p.substringAfterLast('.').take(2).uppercase(Locale.ROOT)
            else -> "MP"
        }
    }

    private fun deriveFriendlyAppName(pkg: String): String {
        val p = pkg.lowercase(Locale.ROOT)
        return when {
            p.contains("spotify") -> "Spotify Track"
            p.contains("youtube") -> "YouTube Media"
            p.contains("music") -> "Music Player"
            p.isNotEmpty() -> p.substringAfterLast('.').replaceFirstChar { it.uppercase() }
            else -> "Now Playing"
        }
    }

    private fun dispatchMediaTransport(actionType: String) {
        try {
            val ctrl = activeMediaController
            if (ctrl != null) {
                when (actionType) {
                    "prev" -> {
                        ctrl.transportControls?.skipToPrevious()
                        return
                    }
                    "next" -> {
                        ctrl.transportControls?.skipToNext()
                        return
                    }
                    "toggle" -> {
                        val state = ctrl.playbackState?.state
                        if (state == PlaybackState.STATE_PLAYING) {
                            ctrl.transportControls?.pause()
                        } else {
                            ctrl.transportControls?.play()
                        }
                        return
                    }
                }
            }
            val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            val keyCode = when (actionType) {
                "prev" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
                else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            }
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        } catch (_: Exception) {
        }
    }

    private fun registerReceiversSafe() {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_CONFIGURATION_CHANGED)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(systemStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(systemStateReceiver, filter)
            }
        } catch (_: Exception) {
        }
    }

    private fun checkOrientationAndVisibility() {
        val ori = resources.configuration.orientation
        isLandscape = ori == Configuration.ORIENTATION_LANDSCAPE
        val shouldHide = autoHideLandscape && isLandscape
        overlayView?.visibility = if (shouldHide) View.GONE else View.VISIBLE
        if (shouldHide) {
            overlayView?.stopAnimationLoop()
        } else if (!pauseWhenScreenOff || isScreenInteractive) {
            overlayView?.startAnimationLoop()
        }
    }

    private fun createAndAttachOverlaySafe() {
        if (!Settings.canDrawOverlays(this)) return
        if (overlayView != null) {
            updateOverlayLayoutParamsSafe()
            return
        }

        val view = AnimatedNotchWeatherView(
            context = this,
            onNotchTap = { toggleExpandedAnimated() },
            onMediaAction = { actionName ->
                dispatchMediaTransport(actionName)
                mainHandler.postDelayed({ refreshLiveSystemTelemetry() }, 250L)
            }
        )
        val params = buildLayoutParams(expanded = false)

        try {
            windowManager.addView(view, params)
            overlayView = view
            layoutParams = params
            loadSettingsFromPrefs()
            pushWeatherStateToView()
            view.startAnimationLoop()
        } catch (_: Exception) {
        }
    }

    private fun buildLayoutParams(expanded: Boolean): WindowManager.LayoutParams {
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val wDp = if (expanded) 356 else (prefs.getInt("notch_width_dp", 212).coerceIn(100, 340) + 56)
        val hDp = if (expanded) 244 else (prefs.getInt("notch_height_dp", 42).coerceIn(24, 90) + prefs.getInt("notch_top_margin_dp", 9).coerceIn(0, 60) + 28)

        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

        return WindowManager.LayoutParams(
            dp(wDp),
            dp(hDp),
            overlayType,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = dp(prefs.getInt("notch_offset_x_dp", 0).coerceIn(-120, 120))
            y = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private fun updateOverlayLayoutParamsSafe() {
        val view = overlayView ?: return
        val currentParams = layoutParams ?: return
        val nextParams = buildLayoutParams(expanded = isExpanded || expandProgress > 0.01f)
        currentParams.width = nextParams.width
        currentParams.height = nextParams.height
        currentParams.x = nextParams.x
        currentParams.y = nextParams.y
        try {
            windowManager.updateViewLayout(view, currentParams)
        } catch (_: Exception) {
        }
    }

    private fun toggleExpandedAnimated() {
        isExpanded = !isExpanded
        val target = if (isExpanded) 1f else 0f
        if (isExpanded) {
            updateOverlayLayoutParamsSafe()
        }
        expandAnimator?.cancel()
        expandAnimator = ValueAnimator.ofFloat(expandProgress, target).apply {
            duration = 220L
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { anim ->
                expandProgress = anim.animatedValue as Float
                overlayView?.setExpandProgress(expandProgress)
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (!isExpanded && expandProgress <= 0.01f) {
                        updateOverlayLayoutParamsSafe()
                    }
                }
            })
            start()
        }
    }

    private fun startWeatherPollingLoop() {
        weatherPollJob?.cancel()
        weatherPollJob = serviceScope.launch {
            while (isActive) {
                fetchWeatherAndAqiOnce()
                delay(15 * 60 * 1000L)
            }
        }
    }

    private fun triggerImmediateWeatherFetch() {
        serviceScope.launch {
            fetchWeatherAndAqiOnce()
        }
    }

    private suspend fun fetchWeatherAndAqiOnce() {
        val usingCustom = prefs.getBoolean("use_custom_city", false)
        val savedName = if (usingCustom) {
            prefs.getString("custom_city_label", prefs.getString("last_location_name", "North Karachi, Karachi"))
                ?: "North Karachi, Karachi"
        } else {
            prefs.getString("last_location_name", "North Karachi, Karachi") ?: "North Karachi, Karachi"
        }
        currentLocationName = savedName

        var lat = prefs.getFloat("last_lat", 24.9500f).toDouble()
        var lon = prefs.getFloat("last_lon", 67.0500f).toDouble()

        if (!usingCustom) {
            val hasFine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val hasCoarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

            if (hasFine || hasCoarse) {
                val locPair = withContext(Dispatchers.IO) {
                    try {
                        val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                        var best: Location? = null
                        if (lm != null) {
                            for (prov in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)) {
                                try {
                                    if (lm.isProviderEnabled(prov)) {
                                        val l = lm.getLastKnownLocation(prov)
                                        if (l != null && (best == null || l.accuracy < best!!.accuracy)) {
                                            best = l
                                        }
                                    }
                                } catch (_: SecurityException) {
                                }
                            }
                        }
                        if (best != null) Pair(best!!.latitude, best!!.longitude) else null
                    } catch (_: Exception) {
                        null
                    }
                }
                if (locPair != null) {
                    lat = locPair.first
                    lon = locPair.second
                    prefs.edit().putFloat("last_lat", lat.toFloat()).putFloat("last_lon", lon.toFloat()).apply()
                }
            }

            val resolvedLoc = withContext(Dispatchers.IO) {
                try {
                    val geocoder = Geocoder(this@NotchOverlayService, Locale.getDefault())
                    @Suppress("DEPRECATION")
                    val list = geocoder.getFromLocation(lat, lon, 1)
                    if (!list.isNullOrEmpty()) {
                        val a = list[0]
                        val sub = a.subLocality ?: a.thoroughfare ?: ""
                        val city = a.locality ?: a.subAdminArea ?: "Karachi"
                        if (sub.isNotBlank() && !sub.equals(city, ignoreCase = true)) "$sub, $city" else city
                    } else {
                        savedName
                    }
                } catch (_: Exception) {
                    savedName
                }
            }
            currentLocationName = resolvedLoc
            prefs.edit().putString("last_location_name", resolvedLoc).apply()
        }

        val payload = withContext(Dispatchers.IO) {
            try {
                val weatherUrl = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,relative_humidity_2m,weather_code,wind_speed_10m&hourly=temperature_2m,weather_code&daily=temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=2"
                val weatherJson = httpGetJson(weatherUrl)

                val aqiUrl = "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=$lat&longitude=$lon&current=us_aqi"
                val aqiJson = try {
                    httpGetJson(aqiUrl)
                } catch (_: Exception) {
                    null
                }

                if (weatherJson != null) {
                    val cur = weatherJson.optJSONObject("current")
                    val temp = cur?.optDouble("temperature_2m", currentTempC) ?: currentTempC
                    val hum = cur?.optInt("relative_humidity_2m", currentHumidity) ?: currentHumidity
                    val code = cur?.optInt("weather_code", currentWeatherCode) ?: currentWeatherCode
                    val wind = cur?.optDouble("wind_speed_10m", currentWindKmh) ?: currentWindKmh

                    val daily = weatherJson.optJSONObject("daily")
                    val maxArr = daily?.optJSONArray("temperature_2m_max")
                    val minArr = daily?.optJSONArray("temperature_2m_min")
                    val high = maxArr?.optDouble(0, temp + 3.0) ?: (temp + 3.0)
                    val low = minArr?.optDouble(0, temp - 5.0) ?: (temp - 5.0)

                    val hourly = weatherJson.optJSONObject("hourly")
                    val hTempsArr = hourly?.optJSONArray("temperature_2m")
                    val hCodesArr = hourly?.optJSONArray("weather_code")
                    val outTemps = MutableList(6) { temp }
                    val outCodes = MutableList(6) { code }
                    val outLabels = MutableList(6) { i -> if (i == 0) "Now" else "+${i}h" }

                    if (hTempsArr != null && hCodesArr != null && hTempsArr.length() >= 6) {
                        for (i in 0 until 6) {
                            outTemps[i] = hTempsArr.optDouble(i, temp)
                            outCodes[i] = hCodesArr.optInt(i, code)
                        }
                    }

                    val aqi = aqiJson?.optJSONObject("current")?.optInt("us_aqi", currentUsAqi) ?: currentUsAqi

                    WeatherSnapshot(
                        code = code,
                        tempC = temp,
                        highC = high,
                        lowC = low,
                        humidity = hum,
                        windKmh = wind,
                        usAqi = aqi,
                        hourlyTempsC = outTemps,
                        hourlyCodes = outCodes,
                        hourlyLabels = outLabels
                    )
                } else {
                    null
                }
            } catch (_: Exception) {
                null
            }
        }

        if (payload != null) {
            currentWeatherCode = payload.code
            currentTempC = payload.tempC
            currentHighC = payload.highC
            currentLowC = payload.lowC
            currentHumidity = payload.humidity
            currentWindKmh = payload.windKmh
            currentUsAqi = payload.usAqi
            hourlyTempsC = payload.hourlyTempsC
            hourlyCodes = payload.hourlyCodes
            hourlyLabels = payload.hourlyLabels
        }

        pushWeatherStateToView()
    }

    private fun httpGetJson(urlStr: String): JSONObject? {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(urlStr)
            conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                requestMethod = "GET"
            }
            if (conn.responseCode in 200..299) {
                val text = conn.inputStream.bufferedReader().use { it.readText() }
                JSONObject(text)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    private fun pushWeatherStateToView() {
        overlayView?.setWeatherData(
            locationName = currentLocationName,
            weatherCode = currentWeatherCode,
            tempC = currentTempC,
            highC = currentHighC,
            lowC = currentLowC,
            humidity = currentHumidity,
            windKmh = currentWindKmh,
            usAqi = currentUsAqi,
            hourlyTempsC = hourlyTempsC,
            hourlyCodes = hourlyCodes,
            hourlyLabels = hourlyLabels,
            useFahrenheit = prefs.getBoolean("use_fahrenheit", false),
            weatherMode = prefs.getString("weather_override_mode", "auto") ?: "auto"
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Tenzo Notch Overlay",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps Tenzo Dynamic Notch and weather telemetry active"
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildForegroundNotification(): Notification {
        val intent = Intent(this, MainActivity::class.java)
        val piFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pi = PendingIntent.getActivity(this, 0, intent, piFlags)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Tenzo Notch Active")
            .setContentText("Live notch, weather & telemetry running")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentIntent(pi)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun startForegroundSafe() {
        try {
            val notif = buildForegroundNotification()
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(
                    NOTIFICATION_ID,
                    notif,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, notif)
            }
        } catch (_: Exception) {
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private data class WeatherSnapshot(
        val code: Int,
        val tempC: Double,
        val highC: Double,
        val lowC: Double,
        val humidity: Int,
        val windKmh: Double,
        val usAqi: Int,
        val hourlyTempsC: List<Double>,
        val hourlyCodes: List<Int>,
        val hourlyLabels: List<String>
    )
}

class AnimatedNotchWeatherView(
    context: Context,
    private val onNotchTap: () -> Unit,
    private val onMediaAction: (String) -> Unit
) : View(context) {

    private data class Particle(
        var x: Float,
        var y: Float,
        var vx: Float,
        var vy: Float,
        var size: Float,
        var alpha: Float,
        var phase: Float
    )

    private var notchStyle = "dynamic_island"
    private var widthDp = 212
    private var heightDp = 42
    private var topMarginDp = 9
    private var offsetXDp = 0
    private var useFahrenheit = false
    private var weatherMode = "auto"

    private var locationName = "North Karachi, Karachi"
    private var weatherCode = 0
    private var tempC = 28.0
    private var highC = 31.0
    private var lowC = 21.0
    private var humidity = 58
    private var windKmh = 14.0
    private var usAqi = 64
    private var hourlyTempsC = List(6) { 28.0 }
    private var hourlyCodes = List(6) { 0 }
    private var hourlyLabels = listOf("Now", "+1h", "+2h", "+3h", "+4h", "+5h")

    private var batteryPct = 85
    private var isCharging = false
    private var batteryEdgeGlow = true
    private var chargeLimitMode = "optimized"
    private var optimizedCharging = true

    private var mediaActive = false
    private var mediaTitle = ""
    private var mediaArtist = ""
    private var mediaAlbum = ""
    private var mediaAppTag = ""
    private var mediaArtwork: Bitmap? = null
    private var activityBadge = ""
    private var peekSummary = ""

    private var expandProgress = 0f
    private var screenActive = true
    private var animRunning = false
    private var timeSec = 0f
    private var discAngleDeg = 0f
    private var lastFrameMs = 0L

    private var downX = 0f
    private var downY = 0f
    private val tapSlopPx = dp(18).toFloat()

    private val btnPrevRect = RectF()
    private val btnPlayPauseRect = RectF()
    private val btnNextRect = RectF()

    private val particles = MutableList(38) { idx ->
        Particle(
            x = Random.nextFloat(),
            y = Random.nextFloat(),
            vx = (Random.nextFloat() - 0.5f) * 0.25f,
            vy = 0.15f + Random.nextFloat() * 0.35f,
            size = 2f + (idx % 4) * 1.3f,
            alpha = 0.25f + Random.nextFloat() * 0.55f,
            phase = Random.nextFloat() * (2f * PI.toFloat())
        )
    }

    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1).toFloat()
    }
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val discPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val eqPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val controlBtnPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPrimaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    private val textSecondaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#AEAEB2")
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
    }
    private val textAccentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#64D2FF")
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    private val grillePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val notchPath = Path()
    private val clipPath = Path()
    private val cardRect = RectF()
    private val grilleRect = RectF()
    private val discRect = RectF()
    private val discMatrix = Matrix()

    private val frameCallback = object : Runnable {
        override fun run() {
            if (!animRunning || !screenActive) return
            val nowMs = android.os.SystemClock.uptimeMillis()
            val dt = if (lastFrameMs == 0L) 0.016f else ((nowMs - lastFrameMs) / 1000f).coerceIn(0.004f, 0.05f)
            lastFrameMs = nowMs
            timeSec += dt
            if (mediaActive) {
                discAngleDeg = (discAngleDeg + dt * 68f) % 360f
            }
            stepParticles(dt)
            invalidate()
            postOnAnimation(this)
        }
    }

    fun applyConfig(
        style: String,
        widthDp: Int,
        heightDp: Int,
        topMarginDp: Int,
        offsetXDp: Int,
        useFahrenheit: Boolean,
        weatherMode: String
    ) {
        this.notchStyle = style
        this.widthDp = widthDp
        this.heightDp = heightDp
        this.topMarginDp = topMarginDp
        this.offsetXDp = offsetXDp
        this.useFahrenheit = useFahrenheit
        this.weatherMode = weatherMode
        invalidate()
    }

    fun setWeatherMode(mode: String) {
        this.weatherMode = mode
        invalidate()
    }

    fun setWeatherData(
        locationName: String,
        weatherCode: Int,
        tempC: Double,
        highC: Double,
        lowC: Double,
        humidity: Int,
        windKmh: Double,
        usAqi: Int,
        hourlyTempsC: List<Double>,
        hourlyCodes: List<Int>,
        hourlyLabels: List<String>,
        useFahrenheit: Boolean,
        weatherMode: String
    ) {
        this.locationName = locationName
        this.weatherCode = weatherCode
        this.tempC = tempC
        this.highC = highC
        this.lowC = lowC
        this.humidity = humidity
        this.windKmh = windKmh
        this.usAqi = usAqi
        if (hourlyTempsC.size == 6) this.hourlyTempsC = hourlyTempsC
        if (hourlyCodes.size == 6) this.hourlyCodes = hourlyCodes
        if (hourlyLabels.size == 6) this.hourlyLabels = hourlyLabels
        this.useFahrenheit = useFahrenheit
        this.weatherMode = weatherMode
        invalidate()
    }

    fun updateTelemetry(
        batteryPct: Int,
        isCharging: Boolean,
        edgeGlow: Boolean,
        chargeLimitMode: String,
        optimizedCharging: Boolean
    ) {
        this.batteryPct = batteryPct
        this.isCharging = isCharging
        this.batteryEdgeGlow = edgeGlow
        this.chargeLimitMode = chargeLimitMode
        this.optimizedCharging = optimizedCharging
        invalidate()
    }

    fun setLiveActivities(
        mediaActive: Boolean,
        mediaTitle: String,
        mediaArtist: String,
        mediaAlbum: String,
        mediaAppTag: String,
        mediaArtwork: Bitmap?,
        activityBadge: String,
        peekSummary: String
    ) {
        this.mediaActive = mediaActive
        this.mediaTitle = if (mediaActive) mediaTitle else ""
        this.mediaArtist = if (mediaActive) mediaArtist else ""
        this.mediaAlbum = if (mediaActive) mediaAlbum else ""
        this.mediaAppTag = if (mediaActive) mediaAppTag else ""
        this.mediaArtwork = if (mediaActive) mediaArtwork else null
        this.activityBadge = activityBadge
        this.peekSummary = peekSummary
        invalidate()
    }

    fun setExpandProgress(progress: Float) {
        this.expandProgress = progress.coerceIn(0f, 1f)
        invalidate()
    }

    fun setScreenActive(active: Boolean) {
        this.screenActive = active
        if (active) {
            lastFrameMs = 0L
            startAnimationLoop()
        } else {
            stopAnimationLoop()
        }
    }

    fun startAnimationLoop() {
        if (!screenActive || animRunning) return
        animRunning = true
        lastFrameMs = 0L
        removeCallbacks(frameCallback)
        postOnAnimation(frameCallback)
    }

    fun stopAnimationLoop() {
        animRunning = false
        removeCallbacks(frameCallback)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                return true
            }
            MotionEvent.ACTION_UP -> {
                val dx = abs(event.x - downX)
                val dy = abs(event.y - downY)
                if (dx <= tapSlopPx && dy <= tapSlopPx) {
                    if (mediaActive && expandProgress > 0.45f) {
                        if (btnPrevRect.contains(event.x, event.y)) {
                            onMediaAction("prev")
                            performClick()
                            return true
                        }
                        if (btnPlayPauseRect.contains(event.x, event.y)) {
                            onMediaAction("toggle")
                            performClick()
                            return true
                        }
                        if (btnNextRect.contains(event.x, event.y)) {
                            onMediaAction("next")
                            performClick()
                            return true
                        }
                    }
                    onNotchTap()
                    performClick()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun resolveEffectiveCondition(): String {
        if (weatherMode != "auto") return weatherMode
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when (weatherCode) {
            0 -> if (hour in 17..18 || hour in 6..7) "golden_hour" else if (hour >= 20 || hour < 5) "night_clear" else "sunny"
            1, 2 -> "partly_cloudy"
            3 -> "clouds"
            45, 48 -> "fog"
            51, 53, 55, 56, 57 -> "drizzle"
            61, 63, 65, 66, 67, 80, 81, 82 -> "rain"
            71, 73, 75, 77, 85, 86 -> "snow"
            95, 96, 99 -> "thunder"
            else -> if (windKmh >= 35.0) "windy" else "partly_cloudy"
        }
    }

    private fun isHeatwaveCondition(cond: String): Boolean {
        return cond == "heatwave" || (tempC >= 40.0 && cond in listOf("sunny", "golden_hour", "partly_cloudy", "heatwave"))
    }

    private fun computeLunarAgeDays(): Double {
        val synodicMonth = 29.53058867
        val knownNewMoonMs = 947182440000L
        val daysSince = (System.currentTimeMillis() - knownNewMoonMs) / 86_400_000.0
        val mod = daysSince % synodicMonth
        return if (mod < 0.0) mod + synodicMonth else mod
    }

    private fun activeLunarAgeDays(): Double {
        val synodicMonth = 29.53058867
        return ((computeLunarAgeDays() + (timeSec * 0.35)) % synodicMonth)
    }

    private fun lunarPhaseLabel(ageDays: Double): String {
        return when {
            ageDays < 1.2 || ageDays >= 28.4 -> "New Moon"
            ageDays < 6.4 -> "Waxing Crescent"
            ageDays < 8.4 -> "First Quarter"
            ageDays < 13.8 -> "Waxing Gibbous"
            ageDays < 15.8 -> "Full Moon"
            ageDays < 21.2 -> "Waning Gibbous"
            ageDays < 23.2 -> "Last Quarter"
            else -> "Waning Crescent"
        }
    }

    private fun formatTemp(cVal: Double): String {
        return if (useFahrenheit) {
            val f = (cVal * 9.0 / 5.0) + 32.0
            "${Math.round(f)}°F"
        } else {
            "${Math.round(cVal)}°C"
        }
    }

    private fun stepParticles(dt: Float) {
        val cond = resolveEffectiveCondition()
        val windDir = if (cond == "windy" || cond == "dust") -1f else -0.35f
        for (p in particles) {
            when (cond) {
                "rain", "drizzle" -> {
                    val speed = if (cond == "rain") 1.45f else 0.95f
                    p.x += windDir * 0.25f * dt
                    p.y += speed * dt
                }
                "snow" -> {
                    p.x += (sin(timeSec * 1.8f + p.phase) * 0.14f - 0.06f) * dt
                    p.y += 0.26f * dt
                }
                "hail" -> {
                    p.x += windDir * 0.35f * dt
                    p.y += 1.75f * dt
                }
                "windy", "dust" -> {
                    val v = if (cond == "windy") 1.35f else 0.95f
                    p.x -= v * dt
                    p.y += sin(timeSec * 2.5f + p.phase) * 0.12f * dt
                }
                "mist" -> {
                    p.x += (cos(timeSec * 0.8f + p.phase) * 0.08f + 0.06f) * dt
                    p.y += sin(timeSec * 1.1f + p.phase) * 0.03f * dt
                }
                "fog", "smoke", "grey_sky" -> {
                    p.x += (sin(timeSec * 0.55f + p.phase) * 0.05f - 0.03f) * dt
                    p.y += cos(timeSec * 0.7f + p.phase) * 0.02f * dt
                }
                else -> {
                    p.x -= 0.08f * dt
                    p.y += cos(timeSec * 1.1f + p.phase) * 0.04f * dt
                }
            }
            if (p.y > 1.08f) {
                p.y = -0.06f
                p.x = Random.nextFloat()
            }
            if (p.x < -0.1f) {
                p.x = 1.08f
                p.y = Random.nextFloat()
            } else if (p.x > 1.1f) {
                p.x = -0.08f
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        btnPrevRect.setEmpty()
        btnPlayPauseRect.setEmpty()
        btnNextRect.setEmpty()

        val viewW = width.toFloat()
        val viewH = height.toFloat()
        if (viewW <= 2f || viewH <= 2f) return

        val cond = resolveEffectiveCondition()
        val baseCollapsedW = dp(widthDp).toFloat()
        val collapsedW = if (mediaActive) max(baseCollapsedW, dp(244).toFloat()) else baseCollapsedW
        val collapsedH = dp(heightDp).toFloat()
        val collapsedTop = when (notchStyle) {
            "iphone_notch", "edge_notch" -> 0f
            else -> dp(topMarginDp).toFloat()
        }

        val expandedW = min(viewW - dp(8), dp(348).toFloat())
        val expandedH = min(viewH - dp(8), if (mediaActive) dp(236).toFloat() else dp(212).toFloat())
        val expandedTop = dp(6).toFloat()

        val curW = collapsedW + (expandedW - collapsedW) * expandProgress
        val curH = collapsedH + (expandedH - collapsedH) * expandProgress
        val curTop = collapsedTop + (expandedTop - collapsedTop) * expandProgress

        val centerX = viewW / 2f
        val left = centerX - curW / 2f
        val right = centerX + curW / 2f
        val bottom = curTop + curH

        cardRect.set(left, curTop, right, bottom)
        buildShapePath(notchPath, cardRect, expandProgress)

        val (skyTop, skyBot, glowColor) = skyPaletteForCondition(cond)
        bodyPaint.shader = LinearGradient(
            left, curTop, left, bottom,
            skyTop, skyBot,
            Shader.TileMode.CLAMP
        )

        canvas.save()
        clipPath.reset()
        clipPath.addPath(notchPath)
        canvas.clipPath(clipPath)
        canvas.drawPath(notchPath, bodyPaint)

        drawWeatherAtmosphere(canvas, cardRect, cond)
        drawGlassSheen(canvas, cardRect)

        if (expandProgress < 0.45f) {
            drawCollapsedHud(canvas, cardRect, cond, 1f - (expandProgress / 0.45f).coerceIn(0f, 1f))
        }
        if (expandProgress > 0.25f) {
            drawExpandedCard(canvas, cardRect, cond, ((expandProgress - 0.25f) / 0.75f).coerceIn(0f, 1f))
        }

        if (notchStyle == "iphone_notch" && expandProgress < 0.35f) {
            drawEarpieceGrille(canvas, cardRect)
        }

        canvas.restore()

        val edgeColor = when {
            batteryEdgeGlow && isCharging -> Color.parseColor("#30D158")
            batteryEdgeGlow && batteryPct <= 20 -> Color.parseColor("#FF453A")
            isHeatwaveCondition(cond) -> Color.parseColor("#FF9F0A")
            else -> glowColor
        }
        borderPaint.color = edgeColor
        canvas.drawPath(notchPath, borderPaint)
    }

    private fun buildShapePath(outPath: Path, rect: RectF, exp: Float) {
        outPath.reset()
        if (exp > 0.08f) {
            val r = dp(24).toFloat() * exp + dp(16).toFloat() * (1f - exp)
            outPath.addRoundRect(rect, r, r, Path.Direction.CW)
            return
        }

        when (notchStyle) {
            "iphone_notch" -> {
                val r = dp(18).toFloat()
                outPath.moveTo(rect.left, rect.top)
                outPath.lineTo(rect.right, rect.top)
                outPath.lineTo(rect.right, rect.bottom - r)
                outPath.quadTo(rect.right, rect.bottom, rect.right - r, rect.bottom)
                outPath.lineTo(rect.left + r, rect.bottom)
                outPath.quadTo(rect.left, rect.bottom, rect.left, rect.bottom - r)
                outPath.close()
            }
            "split_island" -> {
                val gap = dp(14).toFloat()
                val halfW = max(dp(44).toFloat(), (rect.width() - gap) / 2f)
                val r = rect.height() / 2f
                val leftRect = RectF(rect.left, rect.top, rect.left + halfW, rect.bottom)
                val rightRect = RectF(rect.right - halfW, rect.top, rect.right, rect.bottom)
                outPath.addRoundRect(leftRect, r, r, Path.Direction.CW)
                outPath.addRoundRect(rightRect, r, r, Path.Direction.CW)
            }
            "mini_capsule" -> {
                val capW = min(rect.width(), dp(128).toFloat())
                val cx = rect.centerX()
                val capRect = RectF(cx - capW / 2f, rect.top, cx + capW / 2f, rect.bottom)
                val r = capRect.height() / 2f
                outPath.addRoundRect(capRect, r, r, Path.Direction.CW)
            }
            "pill_notch" -> {
                val pillW = min(rect.width(), dp(168).toFloat())
                val cx = rect.centerX()
                val pillRect = RectF(cx - pillW / 2f, rect.top, cx + pillW / 2f, rect.bottom)
                val r = pillRect.height() / 2f
                outPath.addRoundRect(pillRect, r, r, Path.Direction.CW)
            }
            "edge_notch" -> {
                val r = dp(10).toFloat()
                outPath.moveTo(rect.left, rect.top)
                outPath.lineTo(rect.right, rect.top)
                outPath.lineTo(rect.right, rect.bottom - r)
                outPath.quadTo(rect.right, rect.bottom, rect.right - r, rect.bottom)
                outPath.lineTo(rect.left + r, rect.bottom)
                outPath.quadTo(rect.left, rect.bottom, rect.left, rect.bottom - r)
                outPath.close()
            }
            else -> {
                val r = rect.height() / 2f
                outPath.addRoundRect(rect, r, r, Path.Direction.CW)
            }
        }
    }

    private fun drawEarpieceGrille(canvas: Canvas, rect: RectF) {
        val gw = dp(52).toFloat()
        val gh = dp(5).toFloat()
        val gx = rect.centerX() - gw / 2f
        val gy = rect.top + dp(7).toFloat()
        grilleRect.set(gx, gy, gx + gw, gy + gh)
        grillePaint.color = Color.parseColor("#18181B")
        canvas.drawRoundRect(grilleRect, gh / 2f, gh / 2f, grillePaint)
    }

    private fun drawGlassSheen(canvas: Canvas, rect: RectF) {
        particlePaint.shader = LinearGradient(
            rect.left, rect.top, rect.left, rect.top + rect.height() * 0.55f,
            Color.parseColor("#26FFFFFF"),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(rect.left, rect.top, rect.right, rect.top + rect.height() * 0.55f, particlePaint)
        particlePaint.shader = null
    }

    private fun drawGreyAtmosphericGradient(canvas: Canvas, rect: RectF, dense: Boolean) {
        val alphaTop = if (dense) 195 else 150
        val alphaMid = if (dense) 215 else 170
        val alphaBot = if (dense) 225 else 180
        particlePaint.shader = LinearGradient(
            rect.left, rect.top, rect.right, rect.bottom,
            intArrayOf(
                Color.argb(alphaTop, 58, 65, 76),
                Color.argb(alphaMid, 98, 106, 118),
                Color.argb(alphaBot, 140, 148, 160),
                Color.argb(alphaTop, 72, 79, 90)
            ),
            floatArrayOf(0f, 0.35f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(rect, particlePaint)
        particlePaint.shader = null
    }

    private fun drawGlowingMoonAndCraters(canvas: Canvas, cx: Float, cy: Float, radius: Float, starGazing: Boolean) {
        val haloPulse = 1.0f + 0.05f * sin(timeSec * 2.2f)
        val haloRadius = radius * 2.4f * haloPulse
        particlePaint.shader = RadialGradient(
            cx, cy, haloRadius,
            intArrayOf(
                Color.argb(175, 224, 238, 255),
                Color.argb(90, 155, 190, 250),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, haloRadius, particlePaint)
        particlePaint.shader = null

        val synodicMonth = 29.53058867
        val age = activeLunarAgeDays()
        val phaseRatio = (age / synodicMonth).toFloat().coerceIn(0f, 1f)

        val saveCount = canvas.saveLayer(cx - radius * 1.4f, cy - radius * 1.4f, cx + radius * 1.4f, cy + radius * 1.4f, null)

        particlePaint.shader = RadialGradient(
            cx - radius * 0.25f, cy - radius * 0.25f, radius * 1.2f,
            intArrayOf(
                Color.parseColor("#FFFFFF"),
                Color.parseColor("#E5E9F0"),
                Color.parseColor("#B8C2D1")
            ),
            floatArrayOf(0f, 0.65f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius, particlePaint)
        particlePaint.shader = null

        val craterFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(105, 118, 128, 142)
            style = Paint.Style.FILL
        }
        val craters = arrayOf(
            floatArrayOf(-0.32f, -0.22f, 0.22f),
            floatArrayOf(0.24f, -0.30f, 0.16f),
            floatArrayOf(0.14f, 0.24f, 0.25f),
            floatArrayOf(-0.24f, 0.30f, 0.15f),
            floatArrayOf(0.38f, 0.05f, 0.13f)
        )
        for (c in craters) {
            canvas.drawCircle(cx + c[0] * radius, cy + c[1] * radius, c[2] * radius, craterFill)
        }

        val clearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        }
        if (phaseRatio < 0.5f) {
            val wax = phaseRatio * 2.0f
            val shiftX = -radius * 0.25f - (wax * radius * 1.95f)
            canvas.drawCircle(cx + shiftX, cy - radius * 0.08f, radius * 1.04f, clearPaint)
        } else {
            val wane = (phaseRatio - 0.5f) * 2.0f
            val shiftX = radius * 2.20f - (wane * radius * 1.95f)
            canvas.drawCircle(cx + shiftX, cy + radius * 0.08f, radius * 1.04f, clearPaint)
        }
        canvas.restoreToCount(saveCount)

        if (starGazing) {
            val count = 8
            for (i in 0 until count) {
                val sx = cx + radius * (1.8f + (i % 4) * 1.1f)
                val sy = cy + sin(timeSec * 2.5f + i) * radius * 0.7f
                val tw = (110 + 145 * abs(sin(timeSec * 3.2f + i))).toInt().coerceIn(60, 255)
                particlePaint.color = Color.argb(tw, 255, 255, 255)
                canvas.drawCircle(sx, sy, dp(2).toFloat(), particlePaint)
            }
        }
    }

    private fun drawHeatwaveLayer(canvas: Canvas, rect: RectF) {
        particlePaint.shader = LinearGradient(
            rect.left, rect.top, rect.right, rect.bottom,
            intArrayOf(
                Color.argb(135, 255, 76, 16),
                Color.argb(155, 255, 149, 0),
                Color.argb(120, 255, 204, 0)
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(rect, particlePaint)
        particlePaint.shader = null

        val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = dp(2).toFloat()
        }
        for (wIdx in 0 until 3) {
            val rise = ((timeSec * 26f + wIdx * 12f) % max(24f, rect.height()))
            val baseY = rect.bottom - rise
            val alpha = ((1f - rise / max(24f, rect.height())) * 190f).toInt().coerceIn(30, 210)
            wavePaint.color = Color.argb(alpha, 255, 224, 130)
            val path = Path()
            val steps = 20
            for (s in 0..steps) {
                val t = s / steps.toFloat()
                val px = rect.left + dp(12) + t * max(20f, rect.width() - dp(24))
                val py = baseY + sin(t * PI * 4.0 + timeSec * 6.0 + wIdx).toFloat() * dp(2.5f.toInt()).toFloat()
                if (s == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            canvas.drawPath(path, wavePaint)
        }
    }

    private fun drawWeatherAtmosphere(canvas: Canvas, rect: RectF, cond: String) {
        if (cond == "grey_sky" || cond == "fog") {
            drawGreyAtmosphericGradient(canvas, rect, dense = true)
        } else if (cond == "mist" || cond == "clouds") {
            drawGreyAtmosphericGradient(canvas, rect, dense = false)
        }

        if (isHeatwaveCondition(cond)) {
            drawHeatwaveLayer(canvas, rect)
            return
        }

        if (cond == "night_clear" || cond == "star_gazing") {
            val r = min(rect.height() * 0.28f, dp(11).toFloat())
            drawGlowingMoonAndCraters(
                canvas = canvas,
                cx = rect.left + dp(16).toFloat() + r,
                cy = rect.centerY(),
                radius = r,
                starGazing = cond == "star_gazing"
            )
            return
        }

        if (cond == "clouds" || cond == "partly_cloudy" || cond == "rain" || cond == "thunder" || cond == "drizzle" || cond == "snow" || cond == "hail" || cond == "grey_sky") {
            val cloudAlpha = when (cond) {
                "thunder" -> 115
                "rain", "clouds", "grey_sky" -> 95
                else -> 65
            }
            particlePaint.color = Color.argb(cloudAlpha, 210, 225, 245)
            val drift = ((timeSec * 18f) % (rect.width() + dp(60))) - dp(30)
            val cy = rect.top + rect.height() * 0.45f
            canvas.drawCircle(rect.left + drift, cy, dp(14).toFloat(), particlePaint)
            canvas.drawCircle(rect.left + drift + dp(12), cy - dp(3), dp(16).toFloat(), particlePaint)
            canvas.drawCircle(rect.left + drift + dp(25), cy + dp(1), dp(12).toFloat(), particlePaint)
        }

        if (cond == "thunder") {
            val flashCycle = (timeSec * 1.7f) % 4.5f
            if (flashCycle < 0.14f) {
                particlePaint.color = Color.argb(95, 255, 250, 210)
                canvas.drawRect(rect, particlePaint)
            }
        }

        if (cond == "mist") {
            val drift = sin(timeSec * 1.1f) * (rect.width() * 0.1f)
            particlePaint.shader = LinearGradient(
                rect.left + drift, rect.top, rect.right + drift, rect.bottom,
                intArrayOf(
                    Color.TRANSPARENT,
                    Color.argb(85, 198, 224, 242),
                    Color.argb(105, 226, 240, 250),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.35f, 0.70f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(rect, particlePaint)
            particlePaint.shader = null
        } else if (cond == "fog") {
            val drift = cos(timeSec * 0.9f) * (rect.width() * 0.14f)
            particlePaint.shader = LinearGradient(
                rect.left + drift, rect.top + rect.height() * 0.25f, rect.right + drift, rect.bottom,
                intArrayOf(
                    Color.argb(115, 175, 184, 196),
                    Color.argb(200, 220, 226, 234),
                    Color.argb(115, 175, 184, 196)
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(rect.left, rect.top + rect.height() * 0.25f, rect.right, rect.bottom, particlePaint)
            particlePaint.shader = null
        }

        for (p in particles) {
            val px = rect.left + p.x * rect.width()
            val py = rect.top + p.y * rect.height()
            val a = (p.alpha * 255f).toInt().coerceIn(20, 230)
            when (cond) {
                "rain", "drizzle" -> {
                    particlePaint.color = Color.argb(a, 140, 205, 255)
                    val len = if (cond == "rain") dp(9).toFloat() else dp(5).toFloat()
                    canvas.drawLine(px, py, px - len * 0.25f, py + len, particlePaint)
                }
                "snow" -> {
                    particlePaint.color = Color.argb(a, 245, 250, 255)
                    canvas.drawCircle(px, py, p.size * 0.65f, particlePaint)
                }
                "hail" -> {
                    particlePaint.color = Color.argb(a, 220, 240, 255)
                    canvas.drawCircle(px, py, p.size * 0.75f, particlePaint)
                }
                "windy", "dust" -> {
                    particlePaint.color = if (cond == "dust") Color.argb(a, 225, 185, 125) else Color.argb(a, 190, 225, 255)
                    canvas.drawLine(px, py, px + dp(14).toFloat(), py, particlePaint)
                }
                "mist" -> {
                    particlePaint.color = Color.argb((a * 0.45f).toInt().coerceIn(15, 115), 220, 242, 255)
                    canvas.drawCircle(px, py, p.size * 0.85f, particlePaint)
                }
                "fog", "smoke" -> {
                    val fogAlpha = (a * 0.55f).toInt().coerceIn(18, 125)
                    particlePaint.color = if (cond == "smoke") Color.argb(fogAlpha, 150, 150, 160) else Color.argb(fogAlpha, 228, 233, 240)
                    canvas.drawCircle(px, py, p.size * 2.4f, particlePaint)
                }
            }
        }
    }

    private fun drawSpinningDisc(canvas: Canvas, cx: Float, cy: Float, radius: Float, bitmap: Bitmap?, tag: String, alphaInt: Int) {
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(discAngleDeg)

        discRect.set(-radius, -radius, radius, radius)
        if (bitmap != null && !bitmap.isRecycled) {
            val shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val scale = max((radius * 2f) / bitmap.width.toFloat(), (radius * 2f) / bitmap.height.toFloat())
            discMatrix.reset()
            discMatrix.setScale(scale, scale)
            discMatrix.postTranslate(-bitmap.width * scale / 2f, -bitmap.height * scale / 2f)
            shader.setLocalMatrix(discMatrix)
            discPaint.shader = shader
            discPaint.alpha = alphaInt
            canvas.drawCircle(0f, 0f, radius, discPaint)
            discPaint.shader = null
        } else {
            discPaint.color = Color.argb(alphaInt, 24, 28, 38)
            canvas.drawCircle(0f, 0f, radius, discPaint)
        }

        discPaint.style = Paint.Style.STROKE
        discPaint.strokeWidth = dp(1.5f.toInt()).toFloat().coerceAtLeast(1.5f)
        discPaint.color = Color.argb((alphaInt * 0.75f).toInt(), 100, 210, 255)
        canvas.drawCircle(0f, 0f, radius - 1f, discPaint)

        discPaint.style = Paint.Style.STROKE
        discPaint.strokeWidth = 1f
        discPaint.color = Color.argb((alphaInt * 0.35f).toInt(), 255, 255, 255)
        canvas.drawCircle(0f, 0f, radius * 0.68f, discPaint)

        discPaint.style = Paint.Style.FILL
        discPaint.color = Color.argb(alphaInt, 10, 14, 22)
        canvas.drawCircle(0f, 0f, radius * 0.34f, discPaint)

        if (tag.isNotEmpty() && radius >= dp(10)) {
            textAccentPaint.alpha = alphaInt
            textAccentPaint.textSize = max(7f, radius * 0.45f)
            val tw = textAccentPaint.measureText(tag)
            canvas.drawText(tag, -tw / 2f, textAccentPaint.textSize * 0.35f, textAccentPaint)
        }

        canvas.restore()
    }

    private fun drawEqualizerBars(canvas: Canvas, leftX: Float, centerY: Float, barCount: Int, maxHeight: Float, alphaInt: Int) {
        val barW = dp(3).toFloat()
        val gap = dp(2.5f.toInt()).toFloat().coerceAtLeast(2f)
        for (i in 0 until barCount) {
            val wave = if (mediaActive) {
                0.35f + 0.65f * abs(sin(timeSec * 7.5f + i * 1.15f))
            } else {
                0.2f
            }
            val bh = max(dp(3).toFloat(), maxHeight * wave)
            val bx = leftX + i * (barW + gap)
            eqPaint.color = Color.argb(alphaInt, 50, 215, 115)
            canvas.drawRoundRect(bx, centerY - bh / 2f, bx + barW, centerY + bh / 2f, barW / 2f, barW / 2f, eqPaint)
        }
    }

    private fun drawCollapsedHud(canvas: Canvas, rect: RectF, cond: String, alphaFactor: Float) {
        val alphaInt = (alphaFactor * 255f).toInt().coerceIn(0, 255)
        textPrimaryPaint.alpha = alphaInt
        textAccentPaint.alpha = alphaInt
        textPrimaryPaint.textSize = dp(11).toFloat()
        textAccentPaint.textSize = dp(10).toFloat()

        val tempStr = formatTemp(tempC)
        val yText = rect.centerY() + dp(4).toFloat()

        if (mediaActive) {
            val discR = min(rect.height() * 0.34f, dp(12).toFloat())
            drawSpinningDisc(
                canvas = canvas,
                cx = rect.left + dp(12).toFloat() + discR,
                cy = rect.centerY(),
                radius = discR,
                bitmap = mediaArtwork,
                tag = mediaAppTag,
                alphaInt = alphaInt
            )

            val eqLeft = rect.left + dp(16).toFloat() + discR * 2f
            drawEqualizerBars(
                canvas = canvas,
                leftX = eqLeft,
                centerY = rect.centerY(),
                barCount = 4,
                maxHeight = min(rect.height() * 0.45f, dp(14).toFloat()),
                alphaInt = alphaInt
            )

            val rightLabel = if (activityBadge.isNotEmpty()) activityBadge.take(10) else tempStr
            val rw = textPrimaryPaint.measureText(rightLabel)
            canvas.drawText(rightLabel, rect.right - rw - dp(11).toFloat(), yText, textPrimaryPaint)
            return
        }

        val moonDay = activeLunarAgeDays().toInt().coerceIn(1, 29)
        val badge = when {
            activityBadge.isNotEmpty() -> activityBadge.take(12)
            isHeatwaveCondition(cond) -> "HEATWAVE"
            cond == "night_clear" || cond == "star_gazing" -> "D$moonDay • ${cond.replace("_", " ").uppercase(Locale.ROOT).take(6)}"
            else -> cond.replace("_", " ").uppercase(Locale.ROOT).take(10)
        }

        val leftX = if (cond == "night_clear" || cond == "star_gazing") {
            rect.left + dp(34).toFloat()
        } else {
            rect.left + dp(10).toFloat()
        }
        canvas.drawText(tempStr, leftX, yText, textPrimaryPaint)
        val badgeWidth = textAccentPaint.measureText(badge)
        canvas.drawText(badge, rect.right - badgeWidth - dp(10).toFloat(), yText, textAccentPaint)
    }

    private fun drawExpandedCard(canvas: Canvas, rect: RectF, cond: String, alphaFactor: Float) {
        val alphaInt = (alphaFactor * 255f).toInt().coerceIn(0, 255)
        textPrimaryPaint.alpha = alphaInt
        textSecondaryPaint.alpha = alphaInt
        textAccentPaint.alpha = alphaInt

        val padLeft = rect.left + dp(14).toFloat()
        val padRight = rect.right - dp(14).toFloat()
        var y = rect.top + dp(22).toFloat()

        if (mediaActive) {
            val halfW = (padRight - padLeft - dp(10).toFloat()) / 2f

            textPrimaryPaint.textSize = dp(13).toFloat()
            val locShort = locationName.substringBefore(",").take(14)
            canvas.drawText(locShort, padLeft, y, textPrimaryPaint)

            textAccentPaint.textSize = dp(13).toFloat()
            val tempOnly = formatTemp(tempC)
            canvas.drawText(tempOnly, padLeft + textPrimaryPaint.measureText(locShort) + dp(8).toFloat(), y, textAccentPaint)

            val mediaBlockLeft = padLeft + halfW + dp(10).toFloat()
            val artR = dp(16).toFloat()
            drawSpinningDisc(
                canvas = canvas,
                cx = mediaBlockLeft + artR,
                cy = rect.top + dp(26).toFloat(),
                radius = artR,
                bitmap = mediaArtwork,
                tag = mediaAppTag,
                alphaInt = alphaInt
            )

            val infoX = mediaBlockLeft + artR * 2f + dp(7).toFloat()
            textPrimaryPaint.textSize = dp(12).toFloat()
            canvas.drawText(mediaTitle.take(15), infoX, rect.top + dp(20).toFloat(), textPrimaryPaint)

            textSecondaryPaint.textSize = dp(10).toFloat()
            val artistOrAlbum = when {
                mediaArtist.isNotEmpty() && mediaAlbum.isNotEmpty() -> "${mediaArtist.take(10)} • ${mediaAlbum.take(8)}"
                mediaArtist.isNotEmpty() -> mediaArtist.take(18)
                mediaAlbum.isNotEmpty() -> mediaAlbum.take(18)
                else -> "Live Session"
            }
            canvas.drawText(artistOrAlbum, infoX, rect.top + dp(33).toFloat(), textSecondaryPaint)

            drawEqualizerBars(
                canvas = canvas,
                leftX = infoX,
                centerY = rect.top + dp(43).toFloat(),
                barCount = 5,
                maxHeight = dp(10).toFloat(),
                alphaInt = alphaInt
            )

            y += dp(16).toFloat()
            textSecondaryPaint.textSize = dp(10).toFloat()
            val condLabel = cond.replace("_", " ").replaceFirstChar { it.uppercase() }
            canvas.drawText("$condLabel • AQI $usAqi", padLeft, y, textSecondaryPaint)

            y += dp(14).toFloat()
            canvas.drawText("H:${formatTemp(highC)} L:${formatTemp(lowC)} • Bat $batteryPct%", padLeft, y, textSecondaryPaint)

            y += dp(20).toFloat()
            val slotW = halfW / 6f
            for (i in 0 until 6) {
                val sx = padLeft + i * slotW
                textSecondaryPaint.textSize = dp(9).toFloat()
                canvas.drawText(hourlyLabels.getOrElse(i) { "+${i}h" }, sx, y, textSecondaryPaint)
                textPrimaryPaint.textSize = dp(10).toFloat()
                canvas.drawText(formatTemp(hourlyTempsC.getOrElse(i) { tempC }), sx, y + dp(12).toFloat(), textPrimaryPaint)
            }

            val ctrlTop = rect.bottom - dp(44).toFloat()
            val ctrlBottom = rect.bottom - dp(10).toFloat()
            val totalCtrlW = padRight - padLeft
            val singleBtnW = (totalCtrlW - dp(16).toFloat()) / 3f

            btnPrevRect.set(padLeft, ctrlTop, padLeft + singleBtnW, ctrlBottom)
            btnPlayPauseRect.set(padLeft + singleBtnW + dp(8).toFloat(), ctrlTop, padLeft + singleBtnW * 2f + dp(8).toFloat(), ctrlBottom)
            btnNextRect.set(padLeft + singleBtnW * 2f + dp(16).toFloat(), ctrlTop, padRight, ctrlBottom)

            drawBigTouchButton(canvas, btnPrevRect, "|<", "#262B38", alphaInt)
            drawBigTouchButton(canvas, btnPlayPauseRect, "|| PAUSE", "#0A84FF", alphaInt)
            drawBigTouchButton(canvas, btnNextRect, ">|", "#262B38", alphaInt)
            return
        }

        textPrimaryPaint.textSize = dp(14).toFloat()
        canvas.drawText(locationName, padLeft, y, textPrimaryPaint)

        val condText = if (isHeatwaveCondition(cond)) {
            "HEATWAVE ALERT"
        } else {
            cond.replace("_", " ").replaceFirstChar { it.uppercase() }
        }
        val tempSummary = "${formatTemp(tempC)}  •  $condText"
        textAccentPaint.textSize = dp(13).toFloat()
        val tempW = textAccentPaint.measureText(tempSummary)
        canvas.drawText(tempSummary, padRight - tempW, y, textAccentPaint)

        y += dp(18).toFloat()
        textSecondaryPaint.textSize = dp(11).toFloat()
        val lunarAge = activeLunarAgeDays()
        val lunarDay = lunarAge.toInt().coerceIn(1, 29)
        val lunarText = if (cond == "night_clear" || cond == "star_gazing") {
            "Moon D$lunarDay (${lunarPhaseLabel(lunarAge)}) • "
        } else {
            ""
        }
        val metaLine = "${lunarText}H:${formatTemp(highC)} L:${formatTemp(lowC)} • AQI $usAqi • Bat $batteryPct%"
        canvas.drawText(metaLine, padLeft, y, textSecondaryPaint)

        if (peekSummary.isNotEmpty()) {
            y += dp(16).toFloat()
            textAccentPaint.textSize = dp(11).toFloat()
            canvas.drawText("Peek: ${peekSummary.take(48)}", padLeft, y, textAccentPaint)
        }

        y += dp(26).toFloat()
        val usableW = padRight - padLeft
        val slotW = usableW / 6f
        for (i in 0 until 6) {
            val sx = padLeft + i * slotW
            textSecondaryPaint.textSize = dp(10).toFloat()
            canvas.drawText(hourlyLabels.getOrElse(i) { "+${i}h" }, sx, y, textSecondaryPaint)
            textPrimaryPaint.textSize = dp(12).toFloat()
            canvas.drawText(formatTemp(hourlyTempsC.getOrElse(i) { tempC }), sx, y + dp(15).toFloat(), textPrimaryPaint)
        }
    }

    private fun drawBigTouchButton(canvas: Canvas, r: RectF, label: String, hexColor: String, alphaInt: Int) {
        val baseColor = Color.parseColor(hexColor)
        controlBtnPaint.color = Color.argb(
            (alphaInt * 0.92f).toInt().coerceIn(0, 255),
            Color.red(baseColor),
            Color.green(baseColor),
            Color.blue(baseColor)
        )
        val rad = r.height() / 2f
        canvas.drawRoundRect(r, rad, rad, controlBtnPaint)

        textPrimaryPaint.alpha = alphaInt
        textPrimaryPaint.textSize = dp(13).toFloat()
        val tw = textPrimaryPaint.measureText(label)
        val ty = r.centerY() + textPrimaryPaint.textSize * 0.35f
        canvas.drawText(label, r.centerX() - tw / 2f, ty, textPrimaryPaint)
    }

    private fun skyPaletteForCondition(cond: String): Triple<Int, Int, Int> {
        if (isHeatwaveCondition(cond)) {
            return Triple(Color.parseColor("#4A1408"), Color.parseColor("#9A3412"), Color.parseColor("#FF9F0A"))
        }
        return when (cond) {
            "sunny" -> Triple(Color.parseColor("#0B2A4A"), Color.parseColor("#134E7A"), Color.parseColor("#38BDF8"))
            "golden_hour" -> Triple(Color.parseColor("#3A1C1A"), Color.parseColor("#7C2D12"), Color.parseColor("#FB923C"))
            "night_clear", "star_gazing" -> Triple(Color.parseColor("#070B19"), Color.parseColor("#111A36"), Color.parseColor("#818CF8"))
            "partly_cloudy", "clouds" -> Triple(Color.parseColor("#182232"), Color.parseColor("#273549"), Color.parseColor("#94A3B8"))
            "grey_sky" -> Triple(Color.parseColor("#2B303A"), Color.parseColor("#474F5C"), Color.parseColor("#CBD5E1"))
            "rain", "drizzle" -> Triple(Color.parseColor("#0F1E30"), Color.parseColor("#1B334D"), Color.parseColor("#60A5FA"))
            "thunder" -> Triple(Color.parseColor("#121024"), Color.parseColor("#241B42"), Color.parseColor("#C084FC"))
            "snow", "hail" -> Triple(Color.parseColor("#1B2B3B"), Color.parseColor("#2E475E"), Color.parseColor("#BAE6FD"))
            "fog", "mist", "smoke" -> Triple(Color.parseColor("#232931"), Color.parseColor("#3B4450"), Color.parseColor("#CBD5E1"))
            "windy", "dust" -> Triple(Color.parseColor("#292118"), Color.parseColor("#473724"), Color.parseColor("#FBBF24"))
            else -> Triple(Color.parseColor("#0C1322"), Color.parseColor("#152036"), Color.parseColor("#38BDF8"))
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
