package com.tenzo.notch

import android.Manifest
import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.transition.TransitionManager
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.Random
import java.util.concurrent.Executors
import kotlin.math.sin

class NotchOverlayService : Service() {

    companion object {
        const val ACTION_APPLY_SETTINGS = "com.tenzo.notch.ACTION_APPLY_SETTINGS"
        const val ACTION_REFRESH_WEATHER = "com.tenzo.notch.ACTION_REFRESH_WEATHER"
        const val ACTION_SET_WEATHER_MODE = "com.tenzo.notch.ACTION_SET_WEATHER_MODE"
    }

    private lateinit var windowManager: WindowManager
    private lateinit var windowParams: WindowManager.LayoutParams
    private lateinit var notchContainer: LinearLayout
    private lateinit var notchSurface: FrameLayout
    private lateinit var weatherCanvas: AnimatedNotchWeatherView
    private lateinit var contentColumn: LinearLayout

    // Top bezel speaker bar for iPhone Classic Notch
    private lateinit var speakerBar: View

    // Compact row
    private lateinit var compactRow: LinearLayout
    private lateinit var leftWeatherText: TextView
    private lateinit var cameraGapView: View
    private lateinit var rightConditionText: TextView

    // Expanded Live Activity box
    private lateinit var expandedBox: LinearLayout
    private lateinit var expandedCityTitle: TextView
    private lateinit var expandedBigTemp: TextView
    private lateinit var expandedDescText: TextView
    private lateinit var expandedMetricsText: TextView
    private lateinit var expandedHourlyRow: LinearLayout

    private var isExpanded = false
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var currentTempC: Double = 24.0
    private var highTempC: Double = 27.0
    private var lowTempC: Double = 16.0
    private var windKmh: Double = 12.0
    private var humidityPct: Int = 52
    private var liveWeatherCode: Int = 0
    private var hourlySlots: List<String> = listOf("Now\n☀ 24°", "+3h\n⛅ 25°", "+6h\n☁ 22°", "+9h\n🌙 19°")

    private val prefs by lazy {
        getSharedPreferences("tenzo_prefs", Context.MODE_PRIVATE)
    }

    override fun onCreate() {
        super.onCreate()
        startForegroundNotification()
        setupNotchOverlay()
        fetchLiveWeather()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_APPLY_SETTINGS -> applyUserSettings()
            ACTION_REFRESH_WEATHER -> {
                applyUserSettings()
                fetchLiveWeather()
            }
            ACTION_SET_WEATHER_MODE -> {
                val mode = intent.getStringExtra("mode") ?: "auto"
                prefs.edit().putString("weather_override", mode).apply()
                if (mode == "auto") {
                    fetchLiveWeather()
                }
                applyUserSettings()
            }
            else -> applyUserSettings()
        }
        return START_STICKY
    }

    private fun startForegroundNotification() {
        val channelId = "tenzo_notch_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Tenzo Dynamic Notch",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }

        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Tenzo Notch Active")
            .setContentText("iOS Notch & Animated Weather active")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setOngoing(true)
            .build()

        startForeground(1, notification)
    }

    private fun setupNotchOverlay() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        notchContainer = LinearLayout(this).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        }

        notchSurface = FrameLayout(this)

        weatherCanvas = AnimatedNotchWeatherView(this)
        notchSurface.addView(
            weatherCanvas,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        contentColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(14), dp(4), dp(14), dp(6))
        }

        // Speaker grille detail for iPhone Classic Top-Bezel Notch
        speakerBar = View(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1F1F23"))
                cornerRadius = dp(4).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(4)).apply {
                setMargins(0, dp(1), 0, dp(3))
            }
        }
        contentColumn.addView(speakerBar)

        // Compact row
        compactRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        leftWeatherText = TextView(this).apply {
            text = "☀ 24°"
            setTextColor(Color.WHITE)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setShadowLayer(4f, 0f, 1f, Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        cameraGapView = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(18))
        }

        rightConditionText = TextView(this).apply {
            text = "Clear"
            setTextColor(Color.parseColor("#E5E5EA"))
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setShadowLayer(4f, 0f, 1f, Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        compactRow.addView(leftWeatherText)
        compactRow.addView(cameraGapView)
        compactRow.addView(rightConditionText)

        // Expanded Live Activity box
        expandedBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val topExpandedRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        expandedCityTitle = TextView(this).apply {
            text = "Local Weather"
            setTextColor(Color.parseColor("#D1D1D6"))
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val collapseHint = TextView(this).apply {
            text = "iOS Weather"
            setTextColor(Color.parseColor("#64D2FF"))
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
        }
        topExpandedRow.addView(expandedCityTitle)
        topExpandedRow.addView(collapseHint)

        val mainWeatherRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }

        expandedBigTemp = TextView(this).apply {
            text = "☀ 24°"
            setTextColor(Color.WHITE)
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            setShadowLayer(6f, 0f, 2f, Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        expandedDescText = TextView(this).apply {
            text = "Clear Sky\nH:27°  L:16°"
            setTextColor(Color.WHITE)
            textSize = 11f
            gravity = Gravity.END
            setShadowLayer(4f, 0f, 1f, Color.BLACK)
        }
        mainWeatherRow.addView(expandedBigTemp)
        mainWeatherRow.addView(expandedDescText)

        expandedHourlyRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(6))
        }

        expandedMetricsText = TextView(this).apply {
            text = "Humidity 52%  •  Wind 12 km/h  •  Tap to close"
            setTextColor(Color.parseColor("#E5E5EA"))
            textSize = 10f
            gravity = Gravity.CENTER
        }

        expandedBox.addView(topExpandedRow)
        expandedBox.addView(mainWeatherRow)
        expandedBox.addView(expandedHourlyRow)
        expandedBox.addView(expandedMetricsText)

        contentColumn.addView(compactRow)
        contentColumn.addView(expandedBox)

        notchSurface.addView(
            contentColumn,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        )

        notchContainer.addView(notchSurface)

        notchSurface.setOnClickListener {
            TransitionManager.beginDelayedTransition(notchContainer)
            isExpanded = !isExpanded
            applyUserSettings()
            if (isExpanded && (prefs.getString("weather_override", "auto") == "auto")) {
                fetchLiveWeather()
            }
        }

        val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        windowParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = dp(prefs.getInt("notch_x", 0))
            y = dp(prefs.getInt("notch_y", 0))
        }

        windowManager.addView(notchContainer, windowParams)
        applyUserSettings()
    }

    private fun applyUserSettings() {
        if (!::notchSurface.isInitialized) return

        val style = prefs.getString("notch_style", "iphone_notch") ?: "iphone_notch"
        val weatherEnabled = prefs.getBoolean("weather_enabled", true)
        val baseWidthDp = prefs.getInt("notch_width", 196)
        val offsetX = prefs.getInt("notch_x", 0)
        val offsetY = if (style == "iphone_notch" && !isExpanded) 0 else prefs.getInt("notch_y", 0)

        windowParams.x = dp(offsetX)
        windowParams.y = dp(offsetY)
        try {
            windowManager.updateViewLayout(notchContainer, windowParams)
        } catch (_: Exception) {
        }

        val isClassicNotch = style == "iphone_notch" && !isExpanded
        speakerBar.visibility = if (isClassicNotch) View.VISIBLE else View.GONE
        cameraGapView.visibility = if (style == "split" || isClassicNotch) View.VISIBLE else View.GONE

        weatherCanvas.setShapeMode(
            isTopBezelNotch = isClassicNotch,
            cornerRadiusPx = when {
                isExpanded -> dp(28).toFloat()
                isClassicNotch -> dp(20).toFloat()
                style == "capsule" -> dp(16).toFloat()
                style == "split" -> dp(22).toFloat()
                else -> dp(26).toFloat()
            }
        )

        val effectiveMode = resolveEffectiveWeatherMode(weatherEnabled)
        weatherCanvas.transitionToWeather(effectiveMode)

        val lp = notchSurface.layoutParams
        if (isExpanded) {
            lp.width = dp(324)
            lp.height = dp(154)
            compactRow.visibility = View.GONE
            expandedBox.visibility = View.VISIBLE
        } else {
            val collapsedHeight = when {
                isClassicNotch -> 38
                style == "capsule" -> 28
                else -> 34
            }
            lp.width = dp(baseWidthDp)
            lp.height = dp(collapsedHeight)
            compactRow.visibility = View.VISIBLE
            expandedBox.visibility = View.GONE
        }
        notchSurface.layoutParams = lp

        renderWeatherStrings(weatherEnabled, effectiveMode)
    }

    private fun resolveEffectiveWeatherMode(weatherEnabled: Boolean): String {
        if (!weatherEnabled) return "off"
        val overrideMode = prefs.getString("weather_override", "auto") ?: "auto"
        if (overrideMode != "auto") return overrideMode

        if (prefs.getBoolean("auto_golden_hour", true)) {
            val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            if (hour in 5..6 || hour in 17..18) {
                return "golden"
            }
        }

        return when (liveWeatherCode) {
            0 -> "clear"
            1, 2, 3 -> "cloudy"
            45, 48 -> "fog"
            51, 53, 55, 61, 63, 65, 80, 81, 82 -> "rain"
            71, 73, 75, 85, 86 -> "snow"
            95 -> "thunder"
            96, 99 -> "hail"
            else -> "clear"
        }
    }

    private fun renderWeatherStrings(weatherEnabled: Boolean, mode: String) {
        if (!weatherEnabled || mode == "off") {
            leftWeatherText.text = "Tenzo"
            rightConditionText.text = "Notch"
            expandedBigTemp.text = "Tenzo Notch"
            expandedDescText.text = "Weather Hidden\nEnable in App"
            expandedMetricsText.text = "Tap to collapse"
            return
        }

        val useF = prefs.getBoolean("use_fahrenheit", false)
        val (icon, shortCond, fullCond) = getModeLabels(mode)

        val cur = formatTemp(currentTempC, useF)
        val hi = formatTemp(highTempC, useF)
        val lo = formatTemp(lowTempC, useF)

        leftWeatherText.text = "$icon $cur"
        rightConditionText.text = shortCond
        expandedBigTemp.text = "$icon $cur"
        expandedDescText.text = "$fullCond\nH:$hi  L:$lo"
        expandedMetricsText.text = "Humidity $humidityPct%  •  Wind ${windKmh.toInt()} km/h  •  Tap to close"

        expandedHourlyRow.removeAllViews()
        for (slot in hourlySlots) {
            val chip = TextView(this).apply {
                text = slot
                textSize = 10f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(4), dp(8), dp(4))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#33000000"))
                    cornerRadius = dp(10).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(3), 0, dp(3), 0)
                }
            }
            expandedHourlyRow.addView(chip)
        }
    }

    private fun getModeLabels(mode: String): Triple<String, String, String> {
        return when (mode) {
            "golden" -> Triple("🌅", "Golden", "Golden Hour Glow")
            "cloudy" -> Triple("☁", "Cloudy", "Drifting Clouds")
            "rain" -> Triple("🌧", "Rain", "Live Rain Showers")
            "hail" -> Triple("🧊", "Hail", "Ice Hailstorm")
            "thunder" -> Triple("⛈", "Storm", "Thunderstorm")
            "snow" -> Triple("❄", "Snow", "Falling Snow")
            "fog" -> Triple("🌫", "Fog", "Dense Fog Mist")
            "smoke" -> Triple("💨", "Smoke", "Hazy Smoke Layer")
            "dusty" -> Triple("🌪", "Dusty", "Dust Storm Breeze")
            "windy" -> Triple("🍃", "Windy", "Strong Gusts")
            else -> Triple("☀", "Clear", "Clear Sky")
        }
    }

    private fun fetchLiveWeather() {
        executor.execute {
            try {
                val (lat, lon, cityLabel) = resolveCoordinates()
                val apiUrl =
                    "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                            "&current=temperature_2m,relative_humidity_2m,weather_code,wind_speed_10m" +
                            "&hourly=temperature_2m,weather_code&daily=temperature_2m_max,temperature_2m_min" +
                            "&timezone=auto&forecast_days=1"

                val conn = URL(apiUrl).openConnection() as HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                conn.requestMethod = "GET"

                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()

                val json = JSONObject(body)
                val current = json.getJSONObject("current")
                currentTempC = current.getDouble("temperature_2m")
                humidityPct = current.getInt("relative_humidity_2m")
                liveWeatherCode = current.getInt("weather_code")
                windKmh = current.getDouble("wind_speed_10m")

                val daily = json.getJSONObject("daily")
                highTempC = daily.getJSONArray("temperature_2m_max").getDouble(0)
                lowTempC = daily.getJSONArray("temperature_2m_min").getDouble(0)

                val hourly = json.getJSONObject("hourly")
                val temps = hourly.getJSONArray("temperature_2m")
                val codes = hourly.getJSONArray("weather_code")
                val useF = prefs.getBoolean("use_fahrenheit", false)

                val slots = mutableListOf<String>()
                val indices = listOf(0, 3, 6, 9)
                val labels = listOf("Now", "+3h", "+6h", "+9h")
                for (i in indices.indices) {
                    val idx = indices[i]
                    if (idx < temps.length()) {
                        val t = formatTemp(temps.getDouble(idx), useF)
                        val ic = mapCodeIcon(codes.getInt(idx))
                        slots.add("${labels[i]}\n$ic $t")
                    }
                }
                if (slots.isNotEmpty()) {
                    hourlySlots = slots
                }

                mainHandler.post {
                    expandedCityTitle.text = cityLabel
                    applyUserSettings()
                }
            } catch (_: Exception) {
                mainHandler.post {
                    applyUserSettings()
                }
            }
        }
    }

    private fun resolveCoordinates(): Triple<Double, Double, String> {
        val hasCoarse = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (hasCoarse) {
            try {
                val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
                val loc = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                    ?: lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                if (loc != null) {
                    return Triple(loc.latitude, loc.longitude, "Live Local Weather")
                }
            } catch (_: Exception) {
            }
        }
        return Triple(24.8607, 67.0011, "Karachi Weather")
    }

    private fun formatTemp(celsius: Double, useFahrenheit: Boolean): String {
        return if (useFahrenheit) {
            "${((celsius * 9.0 / 5.0) + 32.0).toInt()}°"
        } else {
            "${celsius.toInt()}°"
        }
    }

    private fun mapCodeIcon(code: Int): String {
        return when (code) {
            0 -> "☀"
            1, 2 -> "⛅"
            3 -> "☁"
            45, 48 -> "🌫"
            51, 53, 55, 61, 63, 65, 80, 81, 82 -> "🌧"
            71, 73, 75, 85, 86 -> "❄"
            95, 96, 99 -> "⛈"
            else -> "🌤"
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    override fun onDestroy() {
        super.onDestroy()
        weatherCanvas.stopLoop()
        executor.shutdownNow()
        if (::notchContainer.isInitialized) {
            try {
                windowManager.removeView(notchContainer)
            } catch (_: Exception) {
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * Custom iOS Animated Weather & Notch Shape Renderer
     * Supports smooth 900ms crossfade merging between weather states,
     * right-to-left spreading clouds, realistic raindrops, hail, lightning,
     * golden hour sunrise/sunset glow, snow, fog, smoke, dust, and wind streaks.
     */
    private class AnimatedNotchWeatherView(context: Context) : View(context) {

        private var previousMode: String = "clear"
        private var currentMode: String = "clear"
        private var blendProgress: Float = 1f
        private var blendAnimator: ValueAnimator? = null

        private var isTopBezelNotch: Boolean = true
        private var cornerRadiusPx: Float = 40f

        private val clipPath = Path()
        private val rectF = RectF()
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = Color.parseColor("#33FFFFFF")
        }
        private val effectPaint = Paint(Paint.ANTI_ALIAS_FLAG)

        private val random = Random()
        private var tick: Float = 0f
        private var running = true

        private data class Particle(
            var x: Float,
            var y: Float,
            var speedX: Float,
            var speedY: Float,
            var size: Float,
            var alpha: Int
        )

        private val particles = List(34) {
            Particle(
                x = random.nextFloat(),
                y = random.nextFloat(),
                speedX = 0.005f + random.nextFloat() * 0.015f,
                speedY = 0.01f + random.nextFloat() * 0.025f,
                size = 2f + random.nextFloat() * 6f,
                alpha = 90 + random.nextInt(140)
            )
        }

        private val clouds = List(7) { idx ->
            Particle(
                x = 1.05f + idx * 0.16f,
                y = 0.18f + (idx % 3) * 0.28f,
                speedX = 0.0045f + (idx % 3) * 0.0018f,
                speedY = 0f,
                size = 26f + (idx % 3) * 14f,
                alpha = 115 + (idx % 3) * 30
            )
        }

        private val frameRunnable = object : Runnable {
            override fun run() {
                if (!running) return
                tick += 0.05f
                updateParticles()
                invalidate()
                postDelayed(this, 32L)
            }
        }

        init {
            post(frameRunnable)
        }

        fun stopLoop() {
            running = false
            removeCallbacks(frameRunnable)
            blendAnimator?.cancel()
        }

        fun setShapeMode(isTopBezelNotch: Boolean, cornerRadiusPx: Float) {
            this.isTopBezelNotch = isTopBezelNotch
            this.cornerRadiusPx = cornerRadiusPx
            invalidate()
        }

        fun transitionToWeather(newMode: String) {
            if (newMode == currentMode) return
            previousMode = currentMode
            currentMode = newMode

            // Reset clouds to right side when entering cloudy/storm so they spread right-to-left
            if (newMode == "cloudy" || newMode == "thunder" || newMode == "fog" || newMode == "smoke") {
                clouds.forEachIndexed { idx, c ->
                    c.x = 1.0f + idx * 0.14f
                }
            }

            blendAnimator?.cancel()
            blendAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 900L
                interpolator = DecelerateInterpolator()
                addUpdateListener { anim ->
                    blendProgress = anim.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        private fun updateParticles() {
            for (c in clouds) {
                c.x -= c.speedX
                if (c.x < -0.35f) {
                    c.x = 1.25f
                }
            }
            for (p in particles) {
                when (currentMode) {
                    "rain", "thunder" -> {
                        p.x -= p.speedX * 0.7f
                        p.y += p.speedY * 2.4f
                    }
                    "hail" -> {
                        p.x -= p.speedX * 0.4f
                        p.y += p.speedY * 2.9f
                    }
                    "snow" -> {
                        p.x += sin((tick + p.y * 6f).toDouble()).toFloat() * 0.004f
                        p.y += p.speedY * 0.75f
                    }
                    "windy", "dusty" -> {
                        p.x -= p.speedX * 3.2f
                        p.y += sin((tick + p.x * 5f).toDouble()).toFloat() * 0.005f
                    }
                    "smoke", "fog" -> {
                        p.x -= p.speedX * 0.9f
                        p.y -= p.speedY * 0.25f
                    }
                    else -> {
                        p.x += sin((tick * 0.5f + p.y * 4f).toDouble()).toFloat() * 0.002f
                        p.y -= p.speedY * 0.15f
                    }
                }

                if (p.y > 1.05f) {
                    p.y = -0.05f
                    p.x = random.nextFloat()
                }
                if (p.y < -0.1f) {
                    p.y = 1.02f
                }
                if (p.x < -0.1f) {
                    p.x = 1.05f
                }
                if (p.x > 1.1f) {
                    p.x = -0.05f
                }
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            clipPath.reset()
            rectF.set(0f, 0f, w, h)
            val radii = if (isTopBezelNotch) {
                floatArrayOf(
                    0f, 0f,
                    0f, 0f,
                    cornerRadiusPx, cornerRadiusPx,
                    cornerRadiusPx, cornerRadiusPx
                )
            } else {
                floatArrayOf(
                    cornerRadiusPx, cornerRadiusPx,
                    cornerRadiusPx, cornerRadiusPx,
                    cornerRadiusPx, cornerRadiusPx,
                    cornerRadiusPx, cornerRadiusPx
                )
            }
            clipPath.addRoundRect(rectF, radii, Path.Direction.CW)

            canvas.save()
            canvas.clipPath(clipPath)

            // Base OLED pitch-black backing
            canvas.drawColor(Color.BLACK)

            // Smooth merge crossfade: draw outgoing weather fading out + incoming weather fading in
            if (blendProgress < 1f) {
                drawWeatherLayer(canvas, w, h, previousMode, 1f - blendProgress)
            }
            drawWeatherLayer(canvas, w, h, currentMode, blendProgress)

            canvas.restore()
            canvas.drawPath(clipPath, borderPaint)
        }

        private fun drawWeatherLayer(
            canvas: Canvas,
            w: Float,
            h: Float,
            mode: String,
            alphaFactor: Float
        ) {
            if (alphaFactor <= 0.01f || mode == "off") return

            val (cStart, cEnd) = getGradientColors(mode)
            bgPaint.shader = LinearGradient(0f, 0f, w, h, cStart, cEnd, Shader.TileMode.CLAMP)
            bgPaint.alpha = (230 * alphaFactor).toInt().coerceIn(0, 255)
            canvas.drawRect(0f, 0f, w, h, bgPaint)
            bgPaint.shader = null

            when (mode) {
                "clear" -> {
                    // Warm sun shimmer on left corner
                    effectPaint.style = Paint.Style.FILL
                    effectPaint.color = Color.parseColor("#FFD60A")
                    effectPaint.alpha = (55 * alphaFactor).toInt()
                    canvas.drawCircle(w * 0.14f, h * 0.35f, h * 0.65f, effectPaint)
                }

                "golden" -> {
                    // Golden Hour horizon glow
                    effectPaint.style = Paint.Style.FILL
                    effectPaint.color = Color.parseColor("#FF9F0A")
                    effectPaint.alpha = (85 * alphaFactor).toInt()
                    canvas.drawCircle(w * 0.5f, h * 0.95f, w * 0.45f, effectPaint)
                }

                "cloudy" -> {
                    // Soft clouds drifting from right to left across the notch
                    effectPaint.style = Paint.Style.FILL
                    for (c in clouds) {
                        effectPaint.color = Color.parseColor("#E5E5EA")
                        effectPaint.alpha = (c.alpha * alphaFactor).toInt().coerceIn(0, 255)
                        val cx = c.x * w
                        val cy = c.y * h
                        canvas.drawCircle(cx, cy, c.size, effectPaint)
                        canvas.drawCircle(cx + c.size * 0.65f, cy + 4f, c.size * 0.8f, effectPaint)
                    }
                }

                "rain" -> {
                    effectPaint.style = Paint.Style.STROKE
                    effectPaint.strokeWidth = 2.2f
                    effectPaint.color = Color.parseColor("#64D2FF")
                    for (p in particles) {
                        effectPaint.alpha = (p.alpha * alphaFactor).toInt().coerceIn(0, 255)
                        val px = p.x * w
                        val py = p.y * h
                        canvas.drawLine(px, py, px - 5f, py + 13f, effectPaint)
                    }
                }

                "hail" -> {
                    effectPaint.style = Paint.Style.FILL
                    effectPaint.color = Color.parseColor("#E0F2FE")
                    for (p in particles) {
                        effectPaint.alpha = (220 * alphaFactor).toInt().coerceIn(0, 255)
                        canvas.drawCircle(p.x * w, p.y * h, 3.4f, effectPaint)
                    }
                }

                "thunder" -> {
                    // Dark clouds + rain + lightning flash
                    effectPaint.style = Paint.Style.FILL
                    for (c in clouds) {
                        effectPaint.color = Color.parseColor("#3A3A3C")
                        effectPaint.alpha = (160 * alphaFactor).toInt().coerceIn(0, 255)
                        canvas.drawCircle(c.x * w, c.y * h, c.size, effectPaint)
                    }
                    effectPaint.style = Paint.Style.STROKE
                    effectPaint.strokeWidth = 2f
                    effectPaint.color = Color.parseColor("#64D2FF")
                    for (p in particles) {
                        effectPaint.alpha = (170 * alphaFactor).toInt().coerceIn(0, 255)
                        val px = p.x * w
                        val py = p.y * h
                        canvas.drawLine(px, py, px - 6f, py + 14f, effectPaint)
                    }
                    // Periodic lightning flash
                    if ((tick * 10).toInt() % 37 == 0) {
                        effectPaint.style = Paint.Style.FILL
                        effectPaint.color = Color.WHITE
                        effectPaint.alpha = (150 * alphaFactor).toInt().coerceIn(0, 255)
                        canvas.drawRect(0f, 0f, w, h, effectPaint)
                    }
                }

                "snow" -> {
                    effectPaint.style = Paint.Style.FILL
                    effectPaint.color = Color.WHITE
                    for (p in particles) {
                        effectPaint.alpha = (p.alpha * alphaFactor).toInt().coerceIn(0, 255)
                        canvas.drawCircle(p.x * w, p.y * h, p.size * 0.48f, effectPaint)
                    }
                }

                "fog" -> {
                    effectPaint.style = Paint.Style.FILL
                    effectPaint.color = Color.parseColor("#D1D5DB")
                    for (c in clouds) {
                        effectPaint.alpha = (75 * alphaFactor).toInt().coerceIn(0, 255)
                        canvas.drawRoundRect(
                            c.x * w - 40f,
                            c.y * h,
                            c.x * w + 70f,
                            c.y * h + 18f,
                            12f,
                            12f,
                            effectPaint
                        )
                    }
                }

                "smoke" -> {
                    effectPaint.style = Paint.Style.FILL
                    effectPaint.color = Color.parseColor("#78716C")
                    for (c in clouds) {
                        effectPaint.alpha = (105 * alphaFactor).toInt().coerceIn(0, 255)
                        canvas.drawCircle(c.x * w, c.y * h + 6f, c.size * 1.15f, effectPaint)
                    }
                }

                "dusty" -> {
                    effectPaint.style = Paint.Style.FILL
                    effectPaint.color = Color.parseColor("#F59E0B")
                    for (p in particles) {
                        effectPaint.alpha = (145 * alphaFactor).toInt().coerceIn(0, 255)
                        canvas.drawCircle(p.x * w, p.y * h, p.size * 0.42f, effectPaint)
                    }
                }

                "windy" -> {
                    effectPaint.style = Paint.Style.STROKE
                    effectPaint.strokeWidth = 2f
                    effectPaint.color = Color.parseColor("#A5F3FC")
                    for (p in particles) {
                        effectPaint.alpha = (140 * alphaFactor).toInt().coerceIn(0, 255)
                        val px = p.x * w
                        val py = p.y * h
                        canvas.drawLine(px, py, px + 26f, py, effectPaint)
                    }
                }
            }
        }

        private fun getGradientColors(mode: String): Pair<Int, Int> {
            return when (mode) {
                "clear" -> Color.parseColor("#0B2545") to Color.parseColor("#13315C")
                "golden" -> Color.parseColor("#7C2D12") to Color.parseColor("#D97706")
                "cloudy" -> Color.parseColor("#1E293B") to Color.parseColor("#475569")
                "rain" -> Color.parseColor("#0F172A") to Color.parseColor("#1D4ED8")
                "hail" -> Color.parseColor("#1E293B") to Color.parseColor("#0284C7")
                "thunder" -> Color.parseColor("#090D16") to Color.parseColor("#312E81")
                "snow" -> Color.parseColor("#1E3A5F") to Color.parseColor("#64748B")
                "fog" -> Color.parseColor("#374151") to Color.parseColor("#6B7280")
                "smoke" -> Color.parseColor("#292524") to Color.parseColor("#57534E")
                "dusty" -> Color.parseColor("#451A03") to Color.parseColor("#B45309")
                "windy" -> Color.parseColor("#0F292E") to Color.parseColor("#0D9488")
                else -> Color.BLACK to Color.BLACK
            }
        }
    }
}
