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
import android.graphics.RadialGradient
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
            .setContentText("Clean Glass iOS Notch & Realistic Weather active")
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
            setPadding(dp(14), dp(8), dp(14), dp(6))
        }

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
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(18))
        }

        rightConditionText = TextView(this).apply {
            text = "Clear"
            setTextColor(Color.parseColor("#F2F2F7"))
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
            text = "iOS Glass Weather"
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
        cameraGapView.visibility = if (style == "split" || isClassicNotch) View.VISIBLE else View.GONE

        contentColumn.setPadding(
            dp(14),
            if (isClassicNotch) dp(10) else dp(6),
            dp(14),
            dp(6)
        )

        weatherCanvas.setShapeMode(
            isTopBezelNotch = isClassicNotch,
            showEarpiece = isClassicNotch,
            cornerRadiusPx = when {
                isExpanded -> dp(28).toFloat()
                isClassicNotch -> dp(21).toFloat()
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
            lp.height = dp(156)
            compactRow.visibility = View.GONE
            expandedBox.visibility = View.VISIBLE
        } else {
            val collapsedHeight = when {
                isClassicNotch -> 39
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
            "cloudy" -> Triple("☁", "Cloudy", "Volumetric Clouds")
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
     * Build 4 Hyper-Realistic iOS Weather, Recessed iPhone Earpiece & Clean Liquid Glass View
     */
    private class AnimatedNotchWeatherView(context: Context) : View(context) {

        private var previousMode: String = "clear"
        private var currentMode: String = "clear"
        private var blendProgress: Float = 1f
        private var blendAnimator: ValueAnimator? = null

        private var isTopBezelNotch: Boolean = true
        private var showEarpiece: Boolean = true
        private var cornerRadiusPx: Float = 42f

        private val clipPath = Path()
        private val rectF = RectF()
        private val earpieceRect = RectF()
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val effectPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.2f
        }
        private val earpieceSlotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0B0B0D")
            style = Paint.Style.FILL
        }
        private val earpieceBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#38383D")
            style = Paint.Style.STROKE
            strokeWidth = 1.4f
        }
        private val earpieceMeshPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2A2A2E")
            style = Paint.Style.FILL
        }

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

        private data class VolumetricCloud(
            var x: Float,
            var y: Float,
            var speedX: Float,
            var scale: Float,
            var alpha: Int
        )

        private val particles = List(42) {
            Particle(
                x = random.nextFloat(),
                y = random.nextFloat(),
                speedX = 0.005f + random.nextFloat() * 0.015f,
                speedY = 0.012f + random.nextFloat() * 0.028f,
                size = 2f + random.nextFloat() * 5.5f,
                alpha = 110 + random.nextInt(135)
            )
        }

        private val volumetricClouds = List(6) { idx ->
            VolumetricCloud(
                x = 1.05f + idx * 0.22f,
                y = 0.28f + (idx % 3) * 0.22f,
                speedX = 0.0038f + (idx % 3) * 0.0014f,
                scale = 0.85f + (idx % 3) * 0.22f,
                alpha = 155 + (idx % 2) * 35
            )
        }

        private val frameRunnable = object : Runnable {
            override fun run() {
                if (!running) return
                tick += 0.05f
                updateParticles()
                invalidate()
                postDelayed(this, 28L)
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

        fun setShapeMode(isTopBezelNotch: Boolean, showEarpiece: Boolean, cornerRadiusPx: Float) {
            this.isTopBezelNotch = isTopBezelNotch
            this.showEarpiece = showEarpiece
            this.cornerRadiusPx = cornerRadiusPx
            invalidate()
        }

        fun transitionToWeather(newMode: String) {
            if (newMode == currentMode) return
            previousMode = currentMode
            currentMode = newMode

            if (newMode == "cloudy" || newMode == "thunder" || newMode == "fog" || newMode == "smoke") {
                volumetricClouds.forEachIndexed { idx, c ->
                    c.x = 1.0f + idx * 0.18f
                }
            }

            blendAnimator?.cancel()
            blendAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 950L
                interpolator = DecelerateInterpolator()
                addUpdateListener { anim ->
                    blendProgress = anim.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        private fun updateParticles() {
            for (c in volumetricClouds) {
                c.x -= c.speedX
                if (c.x < -0.45f) {
                    c.x = 1.35f
                }
            }
            for (p in particles) {
                when (currentMode) {
                    "rain", "thunder" -> {
                        p.x -= p.speedX * 0.75f
                        p.y += p.speedY * 2.6f
                    }
                    "hail" -> {
                        p.x -= p.speedX * 0.45f
                        p.y += p.speedY * 3.1f
                    }
                    "snow" -> {
                        p.x += sin((tick + p.y * 6f).toDouble()).toFloat() * 0.004f
                        p.y += p.speedY * 0.7f
                    }
                    "windy", "dusty" -> {
                        p.x -= p.speedX * 3.4f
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

                if (p.y > 1.06f) {
                    p.y = -0.06f
                    p.x = random.nextFloat()
                }
                if (p.y < -0.1f) p.y = 1.02f
                if (p.x < -0.1f) p.x = 1.06f
                if (p.x > 1.1f) p.x = -0.06f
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

            // 1. Deep OLED Black Hardware Base
            canvas.drawColor(Color.BLACK)

            // 2. Smooth 950ms Crossfade Realistic Weather Layers
            if (blendProgress < 1f) {
                drawWeatherLayer(canvas, w, h, previousMode, 1f - blendProgress)
            }
            drawWeatherLayer(canvas, w, h, currentMode, blendProgress)

            // 3. Clean Liquid Glass Optical Sheen Overlay across entire notch
            drawCleanGlassOverlay(canvas, w, h)

            // 4. Clean Recessed iPhone Earpiece Speaker Grille (Top Bezel)
            if (showEarpiece) {
                drawIphoneEarpiece(canvas, w)
            }

            canvas.restore()

            // 5. Crisp Specular Glass Edge Rim
            rimPaint.shader = LinearGradient(
                0f, 0f, 0f, h,
                Color.parseColor("#66FFFFFF"),
                Color.parseColor("#24FFFFFF"),
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(clipPath, rimPaint)
            rimPaint.shader = null
        }

        private fun drawCleanGlassOverlay(canvas: Canvas, w: Float, h: Float) {
            // Top-to-center soft curved glass reflection
            glassPaint.shader = LinearGradient(
                0f, 0f, 0f, h * 0.56f,
                Color.parseColor("#38FFFFFF"),
                Color.parseColor("#04FFFFFF"),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h * 0.56f, glassPaint)

            // Subtle bottom internal glass bounce
            glassPaint.shader = LinearGradient(
                0f, h * 0.78f, 0f, h,
                Color.TRANSPARENT,
                Color.parseColor("#1CFFFFFF"),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, h * 0.78f, w, h, glassPaint)
            glassPaint.shader = null
        }

        private fun drawIphoneEarpiece(canvas: Canvas, w: Float) {
            val slotW = (w * 0.24f).coerceIn(72f, 130f)
            val slotH = 9f
            val topY = 5f
            val leftX = (w - slotW) / 2f

            earpieceRect.set(leftX, topY, leftX + slotW, topY + slotH)
            canvas.drawRoundRect(earpieceRect, slotH / 2f, slotH / 2f, earpieceSlotPaint)
            canvas.drawRoundRect(earpieceRect, slotH / 2f, slotH / 2f, earpieceBorderPaint)

            // Fine acoustic micro-mesh dots inside earpiece slot
            var dotX = leftX + 8f
            val midY = topY + slotH / 2f
            while (dotX < leftX + slotW - 6f) {
                canvas.drawCircle(dotX, midY, 1.1f, earpieceMeshPaint)
                dotX += 5f
            }
        }

        private fun drawRealisticVolumetricCloud(
            canvas: Canvas,
            cx: Float,
            cy: Float,
            scale: Float,
            alphaFactor: Float,
            isStorm: Boolean
        ) {
            val baseW = 58f * scale
            val baseH = 22f * scale

            // Layer 1: Soft ambient underside shadow
            effectPaint.style = Paint.Style.FILL
            effectPaint.color = if (isStorm) Color.parseColor("#1E293B") else Color.parseColor("#94A3B8")
            effectPaint.alpha = (135 * alphaFactor).toInt().coerceIn(0, 255)
            canvas.drawRoundRect(
                cx - baseW * 0.52f,
                cy - baseH * 0.1f,
                cx + baseW * 0.52f,
                cy + baseH * 0.58f,
                baseH * 0.5f,
                baseH * 0.5f,
                effectPaint
            )

            // Layer 2: Multi-puff cumulus body
            effectPaint.color = if (isStorm) Color.parseColor("#475569") else Color.parseColor("#E2E8F0")
            effectPaint.alpha = (195 * alphaFactor).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx - baseW * 0.26f, cy + baseH * 0.08f, baseH * 0.58f, effectPaint)
            canvas.drawCircle(cx + baseW * 0.26f, cy + baseH * 0.10f, baseH * 0.54f, effectPaint)
            canvas.drawCircle(cx, cy - baseH * 0.14f, baseH * 0.72f, effectPaint)

            // Layer 3: Sunlit top rim highlight for 3D depth
            effectPaint.color = if (isStorm) Color.parseColor("#94A3B8") else Color.WHITE
            effectPaint.alpha = (165 * alphaFactor).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx - baseW * 0.06f, cy - baseH * 0.22f, baseH * 0.52f, effectPaint)
            canvas.drawCircle(cx + baseW * 0.20f, cy - baseH * 0.04f, baseH * 0.38f, effectPaint)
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
            bgPaint.alpha = (232 * alphaFactor).toInt().coerceIn(0, 255)
            canvas.drawRect(0f, 0f, w, h, bgPaint)
            bgPaint.shader = null

            when (mode) {
                "clear" -> {
                    effectPaint.style = Paint.Style.FILL
                    effectPaint.shader = RadialGradient(
                        w * 0.16f, h * 0.35f, h * 0.85f,
                        Color.argb((120 * alphaFactor).toInt().coerceIn(0, 255), 255, 224, 102),
                        Color.TRANSPARENT,
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawCircle(w * 0.16f, h * 0.35f, h * 0.85f, effectPaint)
                    effectPaint.shader = null
                }

                "golden" -> {
                    effectPaint.style = Paint.Style.FILL
                    effectPaint.shader = RadialGradient(
                        w * 0.5f, h * 1.05f, w * 0.55f,
                        Color.argb((175 * alphaFactor).toInt().coerceIn(0, 255), 255, 179, 64),
                        Color.TRANSPARENT,
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawRect(0f, 0f, w, h, effectPaint)
                    effectPaint.shader = null
                }

                "cloudy" -> {
                    for (c in volumetricClouds) {
                        drawRealisticVolumetricCloud(
                            canvas = canvas,
                            cx = c.x * w,
                            cy = c.y * h,
                            scale = c.scale,
                            alphaFactor = alphaFactor,
                            isStorm = false
                        )
                    }
                }

                "rain" -> {
                    // Subtle overcast mist + diagonal tapered raindrops
                    for (c in volumetricClouds.take(3)) {
                        drawRealisticVolumetricCloud(
                            canvas = canvas,
                            cx = c.x * w,
                            cy = c.y * h * 0.7f,
                            scale = c.scale * 0.9f,
                            alphaFactor = alphaFactor * 0.55f,
                            isStorm = true
                        )
                    }
                    effectPaint.style = Paint.Style.STROKE
                    effectPaint.strokeCap = Paint.Cap.ROUND
                    effectPaint.strokeWidth = 2.1f
                    effectPaint.color = Color.parseColor("#7DD3FC")
                    for (p in particles) {
                        effectPaint.alpha = (p.alpha * alphaFactor).toInt().coerceIn(0, 255)
                        val px = p.x * w
                        val py = p.y * h
                        canvas.drawLine(px, py, px - 5.5f, py + 14f, effectPaint)
                    }
                }

                "hail" -> {
                    effectPaint.style = Paint.Style.FILL
                    for (p in particles) {
                        val px = p.x * w
                        val py = p.y * h
                        effectPaint.color = Color.parseColor("#BAE6FD")
                        effectPaint.alpha = (210 * alphaFactor).toInt().coerceIn(0, 255)
                        canvas.drawCircle(px, py, 3.6f, effectPaint)
                        effectPaint.color = Color.WHITE
                        effectPaint.alpha = (240 * alphaFactor).toInt().coerceIn(0, 255)
                        canvas.drawCircle(px - 1f, py - 1f, 1.4f, effectPaint)
                    }
                }

                "thunder" -> {
                    for (c in volumetricClouds) {
                        drawRealisticVolumetricCloud(
                            canvas = canvas,
                            cx = c.x * w,
                            cy = c.y * h,
                            scale = c.scale * 1.05f,
                            alphaFactor = alphaFactor * 0.9f,
                            isStorm = true
                        )
                    }
                    effectPaint.style = Paint.Style.STROKE
                    effectPaint.strokeCap = Paint.Cap.ROUND
                    effectPaint.strokeWidth = 2f
                    effectPaint.color = Color.parseColor("#64D2FF")
                    for (p in particles) {
                        effectPaint.alpha = (180 * alphaFactor).toInt().coerceIn(0, 255)
                        val px = p.x * w
                        val py = p.y * h
                        canvas.drawLine(px, py, px - 6f, py + 15f, effectPaint)
                    }
                    val pulse = (tick * 10).toInt() % 41
                    if (pulse == 0 || pulse == 2) {
                        effectPaint.style = Paint.Style.FILL
                        effectPaint.color = Color.parseColor("#F8FAFC")
                        effectPaint.alpha = (165 * alphaFactor).toInt().coerceIn(0, 255)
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
                    effectPaint.color = Color.parseColor("#E2E8F0")
                    for (c in volumetricClouds) {
                        effectPaint.alpha = (68 * alphaFactor).toInt().coerceIn(0, 255)
                        canvas.drawRoundRect(
                            c.x * w - 55f,
                            c.y * h,
                            c.x * w + 85f,
                            c.y * h + 18f,
                            14f,
                            14f,
                            effectPaint
                        )
                    }
                }

                "smoke" -> {
                    effectPaint.style = Paint.Style.FILL
                    effectPaint.color = Color.parseColor("#78716C")
                    for (c in volumetricClouds) {
                        effectPaint.alpha = (105 * alphaFactor).toInt().coerceIn(0, 255)
                        canvas.drawCircle(c.x * w, c.y * h + 5f, 28f * c.scale, effectPaint)
                    }
                }

                "dusty" -> {
                    effectPaint.style = Paint.Style.FILL
                    effectPaint.color = Color.parseColor("#F59E0B")
                    for (p in particles) {
                        effectPaint.alpha = (155 * alphaFactor).toInt().coerceIn(0, 255)
                        canvas.drawCircle(p.x * w, p.y * h, p.size * 0.42f, effectPaint)
                    }
                }

                "windy" -> {
                    effectPaint.style = Paint.Style.STROKE
                    effectPaint.strokeCap = Paint.Cap.ROUND
                    effectPaint.strokeWidth = 2f
                    effectPaint.color = Color.parseColor("#A5F3FC")
                    for (p in particles) {
                        effectPaint.alpha = (145 * alphaFactor).toInt().coerceIn(0, 255)
                        val px = p.x * w
                        val py = p.y * h
                        canvas.drawLine(px, py, px + 28f, py, effectPaint)
                    }
                }
            }
        }

        private fun getGradientColors(mode: String): Pair<Int, Int> {
            return when (mode) {
                "clear" -> Color.parseColor("#0A2540") to Color.parseColor("#1D4ED8")
                "golden" -> Color.parseColor("#7C2D12") to Color.parseColor("#EA580C")
                "cloudy" -> Color.parseColor("#1E293B") to Color.parseColor("#475569")
                "rain" -> Color.parseColor("#0F172A") to Color.parseColor("#1E40AF")
                "hail" -> Color.parseColor("#1E293B") to Color.parseColor("#0369A1")
                "thunder" -> Color.parseColor("#090D16") to Color.parseColor("#312E81")
                "snow" -> Color.parseColor("#1E3A5F") to Color.parseColor("#64748B")
                "fog" -> Color.parseColor("#334155") to Color.parseColor("#64748B")
                "smoke" -> Color.parseColor("#292524") to Color.parseColor("#57534E")
                "dusty" -> Color.parseColor("#451A03") to Color.parseColor("#B45309")
                "windy" -> Color.parseColor("#0F292E") to Color.parseColor("#0F766E")
                else -> Color.BLACK to Color.BLACK
            }
        }
    }
}
