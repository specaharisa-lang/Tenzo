package com.tenzo.notch

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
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
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class NotchOverlayService : Service() {

    companion object {
        const val ACTION_APPLY_SETTINGS = "com.tenzo.notch.ACTION_APPLY_SETTINGS"
        const val ACTION_REFRESH_WEATHER = "com.tenzo.notch.ACTION_REFRESH_WEATHER"
    }

    private lateinit var windowManager: WindowManager
    private lateinit var windowParams: WindowManager.LayoutParams
    private lateinit var notchContainer: LinearLayout
    private lateinit var notchPill: LinearLayout

    // Compact views
    private lateinit var compactRow: LinearLayout
    private lateinit var leftWeatherText: TextView
    private lateinit var cameraGapView: View
    private lateinit var rightConditionText: TextView

    // Expanded iOS Weather Live Activity views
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
    private var weatherCode: Int = 0
    private var hourlySlots: List<String> = listOf("Now 24°", "+3h 25°", "+6h 22°", "+9h 19°")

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
            else -> applyUserSettings()
        }
        return START_STICKY
    }

    private fun startForegroundNotification() {
        val channelId = "tenzo_notch_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Tenzo Dynamic Island",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }

        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Tenzo Dynamic Island")
            .setContentText("iOS Weather Live Activity active")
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

        notchPill = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(6), dp(14), dp(6))
        }

        // Compact row (left icon+temp, center camera cutout gap, right condition)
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
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        cameraGapView = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(26), dp(18))
        }

        rightConditionText = TextView(this).apply {
            text = "Clear"
            setTextColor(Color.parseColor("#64D2FF"))
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        compactRow.addView(leftWeatherText)
        compactRow.addView(cameraGapView)
        compactRow.addView(rightConditionText)

        // Expanded iOS Weather Live Activity card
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
            setTextColor(Color.parseColor("#8E8E93"))
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val collapseHint = TextView(this).apply {
            text = "iOS Live"
            setTextColor(Color.parseColor("#0A84FF"))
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
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        expandedDescText = TextView(this).apply {
            text = "Clear Sky\nH:27°  L:16°"
            setTextColor(Color.parseColor("#E5E5EA"))
            textSize = 11f
            gravity = Gravity.END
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
            setTextColor(Color.parseColor("#8E8E93"))
            textSize = 10f
            gravity = Gravity.CENTER
        }

        expandedBox.addView(topExpandedRow)
        expandedBox.addView(mainWeatherRow)
        expandedBox.addView(expandedHourlyRow)
        expandedBox.addView(expandedMetricsText)

        notchPill.addView(compactRow)
        notchPill.addView(expandedBox)
        notchContainer.addView(notchPill)

        notchPill.setOnClickListener {
            TransitionManager.beginDelayedTransition(notchContainer)
            isExpanded = !isExpanded
            applyUserSettings()
            if (isExpanded) {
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
            y = dp(prefs.getInt("notch_y", 8))
        }

        windowManager.addView(notchContainer, windowParams)
        applyUserSettings()
    }

    private fun applyUserSettings() {
        if (!::notchPill.isInitialized) return

        val style = prefs.getString("notch_style", "classic") ?: "classic"
        val weatherEnabled = prefs.getBoolean("weather_enabled", true)
        val baseWidthDp = prefs.getInt("notch_width", 176)
        val offsetX = prefs.getInt("notch_x", 0)
        val offsetY = prefs.getInt("notch_y", 8)

        windowParams.x = dp(offsetX)
        windowParams.y = dp(offsetY)
        try {
            windowManager.updateViewLayout(notchContainer, windowParams)
        } catch (_: Exception) {
        }

        val cornerDp = when (style) {
            "capsule" -> 16
            "split" -> 22
            else -> 26
        }

        val strokeColor = when (style) {
            "split" -> Color.parseColor("#3A3A3C")
            "capsule" -> Color.parseColor("#1C1C1E")
            else -> Color.parseColor("#2C2C2E")
        }

        notchPill.background = GradientDrawable().apply {
            setColor(Color.BLACK)
            cornerRadius = dp(cornerDp).toFloat()
            setStroke(dp(1), strokeColor)
        }

        cameraGapView.visibility = if (style == "split") View.VISIBLE else View.GONE

        val lp = notchPill.layoutParams
        if (isExpanded) {
            lp.width = dp(320)
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT
            compactRow.visibility = View.GONE
            expandedBox.visibility = View.VISIBLE
        } else {
            val collapsedHeight = if (style == "capsule") 28 else 34
            lp.width = dp(baseWidthDp)
            lp.height = dp(collapsedHeight)
            compactRow.visibility = View.VISIBLE
            expandedBox.visibility = View.GONE
        }
        notchPill.layoutParams = lp

        renderWeatherStrings(weatherEnabled)
    }

    private fun renderWeatherStrings(weatherEnabled: Boolean) {
        if (!weatherEnabled) {
            leftWeatherText.text = "Tenzo"
            rightConditionText.text = "Island"
            expandedBigTemp.text = "Tenzo Island"
            expandedDescText.text = "Weather Hidden\nEnable in App"
            expandedMetricsText.text = "Tap to collapse"
            return
        }

        val useF = prefs.getBoolean("use_fahrenheit", false)
        val icon = mapWeatherIcon(weatherCode)
        val shortCond = mapWeatherShort(weatherCode)
        val fullCond = mapWeatherFull(weatherCode)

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
                setTextColor(Color.parseColor("#D1D1D6"))
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(4), dp(8), dp(4))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#1C1C1E"))
                    cornerRadius = dp(10).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(3), 0, dp(3), 0)
                }
            }
            expandedHourlyRow.addView(chip)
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
                weatherCode = current.getInt("weather_code")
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
                        val ic = mapWeatherIcon(codes.getInt(idx))
                        slots.add("${labels[i]}\n$ic $t")
                    }
                }
                if (slots.isNotEmpty()) {
                    hourlySlots = slots
                }

                mainHandler.post {
                    expandedCityTitle.text = cityLabel
                    renderWeatherStrings(prefs.getBoolean("weather_enabled", true))
                }
            } catch (_: Exception) {
                mainHandler.post {
                    renderWeatherStrings(prefs.getBoolean("weather_enabled", true))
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

    private fun mapWeatherIcon(code: Int): String {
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

    private fun mapWeatherShort(code: Int): String {
        return when (code) {
            0 -> "Clear"
            1, 2 -> "Partly"
            3 -> "Cloudy"
            45, 48 -> "Fog"
            51, 53, 55, 61, 63, 65, 80, 81, 82 -> "Rain"
            71, 73, 75, 85, 86 -> "Snow"
            95, 96, 99 -> "Storm"
            else -> "Fair"
        }
    }

    private fun mapWeatherFull(code: Int): String {
        return when (code) {
            0 -> "Clear Sky"
            1, 2 -> "Partly Cloudy"
            3 -> "Overcast"
            45, 48 -> "Foggy"
            51, 53, 55, 61, 63, 65, 80, 81, 82 -> "Rain Showers"
            71, 73, 75, 85, 86 -> "Snowfall"
            95, 96, 99 -> "Thunderstorm"
            else -> "Mostly Clear"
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
        executor.shutdownNow()
        if (::notchContainer.isInitialized) {
            try {
                windowManager.removeView(notchContainer)
            } catch (_: Exception) {
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
