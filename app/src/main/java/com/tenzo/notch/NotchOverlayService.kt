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
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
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
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

data class HourlySlot(
    val hourLabel: String,
    val tempC: Double,
    val condition: String
)

data class WeatherSnapshot(
    val cityName: String,
    val condition: String,
    val tempC: Double,
    val feelsLikeC: Double,
    val highC: Double,
    val lowC: Double,
    val humidity: Int,
    val windKmh: Double,
    val uvIndex: Double,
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
                "Tenzo iOS Weather Notch",
                NotificationManager.IMPORTANCE_MIN
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Tenzo Weather Island Active")
            .setContentText("Live GPS weather, Golden Hour & hourly predictions")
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
                val coords = resolveDeviceCoordinates()
                val lat = coords.first
                val lon = coords.second
                val cityName = resolveCityName(lat, lon)

                val endpoint =
                    "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                        "&current=temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,wind_speed_10m,uv_index" +
                        "&hourly=temperature_2m,weather_code" +
                        "&daily=temperature_2m_max,temperature_2m_min,sunrise,sunset" +
                        "&timezone=auto&forecast_days=2"

                val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6000
                    readTimeout = 6000
                }
                val raw = conn.inputStream.bufferedReader().readText()
                val root = JSONObject(raw)

                val current = root.getJSONObject("current")
                val tempC = current.getDouble("temperature_2m")
                val feelsC = current.getDouble("apparent_temperature")
                val humidity = current.getInt("relative_humidity_2m")
                val windKmh = current.getDouble("wind_speed_10m")
                val uvIndex = current.optDouble("uv_index", 3.0)
                val code = current.getInt("weather_code")

                val daily = root.getJSONObject("daily")
                val highC = daily.getJSONArray("temperature_2m_max").getDouble(0)
                val lowC = daily.getJSONArray("temperature_2m_min").getDouble(0)
                val sunriseIso = daily.getJSONArray("sunrise").getString(0)
                val sunsetIso = daily.getJSONArray("sunset").getString(0)
                val golden = checkIsGoldenHour(sunriseIso, sunsetIso)

                val hourlyObj = root.getJSONObject("hourly")
                val timesArr = hourlyObj.getJSONArray("time")
                val tempsArr = hourlyObj.getJSONArray("temperature_2m")
                val codesArr = hourlyObj.getJSONArray("weather_code")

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
                            condition = mapWmoCode(codesArr.getInt(idx))
                        )
                    )
                }

                val snapshot = WeatherSnapshot(
                    cityName = cityName,
                    condition = mapWmoCode(code),
                    tempC = tempC,
                    feelsLikeC = feelsC,
                    highC = highC,
                    lowC = lowC,
                    humidity = humidity,
                    windKmh = windKmh,
                    uvIndex = uvIndex,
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
    private fun resolveDeviceCoordinates(): Pair<Double, Double> {
        val hasFine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (hasFine || hasCoarse) {
            val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val providers = listOf(
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER
            )
            var best: Location? = null
            for (p in providers) {
                val loc = try {
                    lm.getLastKnownLocation(p)
                } catch (_: Exception) {
                    null
                }
                if (loc != null && (best == null || loc.time > best.time)) {
                    best = loc
                }
            }
            if (best != null) {
                return Pair(best.latitude, best.longitude)
            }
        }
        return Pair(24.8607, 67.0011)
    }

    @Suppress("DEPRECATION")
    private fun resolveCityName(lat: Double, lon: Double): String {
        return try {
            val geocoder = Geocoder(this, Locale.getDefault())
            val list = geocoder.getFromLocation(lat, lon, 1)
            if (!list.isNullOrEmpty()) {
                list[0].locality ?: list[0].subAdminArea ?: list[0].adminArea ?: "Local Weather"
            } else {
                "Local Weather"
            }
        } catch (_: Exception) {
            "Local Weather"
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

    private fun mapWmoCode(code: Int): String {
        return when (code) {
            0 -> "clear"
            1, 2, 3 -> "clouds"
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

class AnimatedNotchWeatherView(context: Context) : View(context) {

    private val prefs = context.getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
    private var notchStyle = 0
    private var notchWidth = 520f
    private var notchHeight = 98f
    private var isExpanded = false

    private val notchBasePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#040406")
        style = Paint.Style.FILL
    }
    private val earpieceSlotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#141416")
        style = Paint.Style.FILL
    }
    private val earpieceRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3A3A3C")
        style = Paint.Style.STROKE
        strokeWidth = 1.2f
    }
    private val outerGlassRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.0f
    }
    private val innerGlassRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#24FFFFFF")
        style = Paint.Style.STROKE
        strokeWidth = 1.0f
    }
    private val weatherParticlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        isFakeBoldText = true
        setShadowLayer(4f, 0f, 1f, Color.parseColor("#CC000000"))
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        isFakeBoldText = true
        textAlign = Paint.Align.RIGHT
        setShadowLayer(4f, 0f, 1f, Color.parseColor("#CC000000"))
    }

    private val particles = ArrayList<Particle>()
    private val clipPath = Path()
    private var animPhase = 0f

    private var snapshot = WeatherSnapshot(
        cityName = "Current Location",
        condition = "clear",
        tempC = 25.0,
        feelsLikeC = 26.0,
        highC = 28.0,
        lowC = 17.0,
        humidity = 54,
        windKmh = 12.0,
        uvIndex = 4.0,
        isGoldenHour = false,
        hourly = listOf(
            HourlySlot("Now", 25.0, "clear"),
            HourlySlot("+1h", 26.0, "clear"),
            HourlySlot("+2h", 25.0, "clouds"),
            HourlySlot("+3h", 23.0, "clouds"),
            HourlySlot("+4h", 21.0, "clear"),
            HourlySlot("+5h", 19.0, "clear")
        )
    )

    init {
        loadPrefsAndUpdate()
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 16
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                animPhase += 0.018f
                if (animPhase > 628f) animPhase = 0f
                updateNaturalParticles()
                invalidate()
            }
            start()
        }
    }

    fun loadPrefsAndUpdate() {
        val density = resources.displayMetrics.density
        notchStyle = prefs.getInt("notch_style", 0)
        notchWidth = prefs.getInt("notch_width", 196) * density
        notchHeight = prefs.getInt("notch_height", 36) * density
        particles.clear()
        requestLayout()
        invalidate()
    }

    fun applyWeatherSnapshot(newSnap: WeatherSnapshot) {
        snapshot = newSnap
        particles.clear()
        invalidate()
    }

    private fun activeWeatherCondition(): String {
        val forced = prefs.getString("forced_weather", "") ?: ""
        return if (forced.isNotEmpty()) forced else snapshot.condition
    }

    private fun isGoldenHourActive(): Boolean {
        val cond = activeWeatherCondition()
        return cond == "golden_hour" || prefs.getBoolean("force_golden_hour", false) || snapshot.isGoldenHour
    }

    private fun formatTemp(tempC: Double): String {
        val useF = prefs.getBoolean("use_fahrenheit", false)
        val value = if (useF) (tempC * 9.0 / 5.0) + 32.0 else tempC
        return "${value.toInt()}°"
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val density = resources.displayMetrics.density
        val w = if (isExpanded) maxOf(notchWidth * 1.65f, 340f * density) else notchWidth
        val h = if (isExpanded) maxOf(notchHeight * 4.4f, 176f * density) else notchHeight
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

                canvas.drawPath(clipPath, notchBasePaint)
                drawIphoneEarpiece(canvas, w)
                canvas.save()
                canvas.clipPath(clipPath)
                drawAtmosphereBackdrop(canvas, rect)
                drawWeatherLayer(canvas, rect)
                draw3dGlassCoating(canvas, rect, r, isClassicNotch = true)
                canvas.restore()
            }
            2 -> {
                val gap = 14f
                val orbSize = minOf(h, 96f)
                val mainW = (w - orbSize - gap).coerceAtLeast(h)
                val mainRect = RectF(0f, 0f, mainW, h)
                val orbRect = RectF(mainW + gap, 0f, w, orbSize)

                canvas.drawRoundRect(mainRect, h / 2f, h / 2f, notchBasePaint)
                canvas.drawRoundRect(orbRect, orbSize / 2f, orbSize / 2f, notchBasePaint)

                clipPath.addRoundRect(mainRect, h / 2f, h / 2f, Path.Direction.CW)
                canvas.save()
                canvas.clipPath(clipPath)
                drawAtmosphereBackdrop(canvas, mainRect)
                drawWeatherLayer(canvas, mainRect)
                draw3dGlassCoating(canvas, mainRect, h / 2f, isClassicNotch = false)
                canvas.restore()

                draw3dGlassCoating(canvas, orbRect, orbSize / 2f, isClassicNotch = false)
            }
            3 -> {
                val capW = if (isExpanded) w else w * 0.80f
                val capRect = RectF((w - capW) / 2f, 0f, (w + capW) / 2f, h)
                clipPath.addRoundRect(capRect, h / 2f, h / 2f, Path.Direction.CW)

                canvas.drawPath(clipPath, notchBasePaint)
                canvas.save()
                canvas.clipPath(clipPath)
                drawAtmosphereBackdrop(canvas, capRect)
                drawWeatherLayer(canvas, capRect)
                draw3dGlassCoating(canvas, capRect, h / 2f, isClassicNotch = false)
                canvas.restore()
            }
            else -> {
                val r = if (isExpanded) 54f else h / 2f
                clipPath.addRoundRect(rect, r, r, Path.Direction.CW)

                canvas.drawPath(clipPath, notchBasePaint)
                canvas.save()
                canvas.clipPath(clipPath)
                drawAtmosphereBackdrop(canvas, rect)
                drawWeatherLayer(canvas, rect)
                draw3dGlassCoating(canvas, rect, r, isClassicNotch = false)
                canvas.restore()
            }
        }

        if (isExpanded) {
            drawFullIosWeatherCard(canvas, w, h)
        } else {
            drawCompactPillReadout(canvas, w, h)
        }
    }

    private fun drawAtmosphereBackdrop(canvas: Canvas, rect: RectF) {
        val cond = activeWeatherCondition()
        val golden = isGoldenHourActive()

        val startColor = when {
            golden -> Color.parseColor("#88FF9F0A")
            cond == "clear" -> Color.parseColor("#440A84FF")
            cond == "rain" || cond == "drizzle" || cond == "thunder" -> Color.parseColor("#55192B47")
            cond == "snow" || cond == "hail" -> Color.parseColor("#4D2A3F54")
            cond == "dust" -> Color.parseColor("#55B36A1E")
            else -> Color.parseColor("#382C3038")
        }
        val endColor = when {
            golden -> Color.parseColor("#44FF375F")
            else -> Color.TRANSPARENT
        }

        val bgShader = LinearGradient(
            rect.left,
            rect.top,
            rect.right,
            rect.bottom,
            startColor,
            endColor,
            Shader.TileMode.CLAMP
        )
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = bgShader }
        canvas.drawRect(rect, paint)
    }

    private fun draw3dGlassCoating(canvas: Canvas, rect: RectF, radius: Float, isClassicNotch: Boolean) {
        val topSheen = LinearGradient(
            rect.left,
            rect.top,
            rect.left,
            rect.top + rect.height() * 0.45f,
            intArrayOf(
                Color.parseColor("#4CFFFFFF"),
                Color.parseColor("#16FFFFFF"),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.55f, 1.0f),
            Shader.TileMode.CLAMP
        )
        val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = topSheen }
        if (isClassicNotch) {
            canvas.drawRect(rect.left, rect.top, rect.right, rect.top + rect.height() * 0.45f, sheenPaint)
        } else {
            canvas.drawRoundRect(rect, radius, radius, sheenPaint)
        }

        val bottomBounce = LinearGradient(
            rect.left,
            rect.bottom - 14f,
            rect.left,
            rect.bottom,
            Color.TRANSPARENT,
            Color.parseColor("#28FFFFFF"),
            Shader.TileMode.CLAMP
        )
        val bottomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = bottomBounce }
        if (!isClassicNotch) {
            canvas.drawRoundRect(rect, radius, radius, bottomPaint)
        }

        outerGlassRimPaint.shader = LinearGradient(
            rect.left,
            rect.top,
            rect.left,
            rect.bottom,
            Color.parseColor("#66FFFFFF"),
            Color.parseColor("#1EFFFFFF"),
            Shader.TileMode.CLAMP
        )
        if (isClassicNotch) {
            canvas.drawPath(clipPath, outerGlassRimPaint)
        } else {
            canvas.drawRoundRect(rect, radius, radius, outerGlassRimPaint)
            val insetRect = RectF(rect.left + 2f, rect.top + 2f, rect.right - 2f, rect.bottom - 2f)
            canvas.drawRoundRect(insetRect, (radius - 2f).coerceAtLeast(4f), (radius - 2f).coerceAtLeast(4f), innerGlassRimPaint)
        }
    }

    private fun drawCompactPillReadout(canvas: Canvas, w: Float, h: Float) {
        val cond = activeWeatherCondition()
        val golden = isGoldenHourActive()

        val pillRect = when (notchStyle) {
            2 -> RectF(0f, 0f, (w - minOf(h, 96f) - 14f).coerceAtLeast(h), h)
            3 -> {
                val capW = w * 0.80f
                RectF((w - capW) / 2f, 0f, (w + capW) / 2f, h)
            }
            else -> RectF(0f, 0f, w, h)
        }

        val fontSize = (pillRect.height() * 0.34f).coerceIn(20f, 32f)
        tempPaint.textSize = fontSize
        badgePaint.textSize = fontSize * 0.80f
        badgePaint.color = when {
            golden -> Color.parseColor("#FFD60A")
            cond == "rain" || cond == "drizzle" || cond == "thunder" -> Color.parseColor("#64D2FF")
            cond == "dust" || cond == "smoke" -> Color.parseColor("#FF9F0A")
            else -> Color.parseColor("#30D158")
        }

        val padX = (pillRect.width() * 0.08f).coerceIn(14f, 32f)
        val fm = tempPaint.fontMetrics
        val baselineY = pillRect.centerY() - (fm.ascent + fm.descent) / 2f

        canvas.drawText(formatTemp(snapshot.tempC), pillRect.left + padX, baselineY, tempPaint)

        val badgeText = when (cond) {
            "golden_hour" -> "GOLD"
            "thunder" -> "STORM"
            "drizzle" -> "DRZL"
            else -> if (golden) "GOLD" else cond.uppercase().take(5)
        }
        canvas.drawText(badgeText, pillRect.right - padX, baselineY, badgePaint)
    }

    private fun drawFullIosWeatherCard(canvas: Canvas, w: Float, h: Float) {
        val cond = activeWeatherCondition()
        val golden = isGoldenHourActive()

        val cityPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 32f
            isFakeBoldText = true
        }
        val condPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (golden) Color.parseColor("#FFD60A") else Color.parseColor("#8E8E93")
            textSize = 22f
            isFakeBoldText = true
        }
        val bigTempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 54f
            isFakeBoldText = true
            textAlign = Paint.Align.RIGHT
        }
        val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#AEAEB2")
            textSize = 19f
        }
        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2C2C2E")
            strokeWidth = 2f
        }

        val pad = 34f
        canvas.drawText(snapshot.cityName, pad, 56f, cityPaint)
        val prettyCond = if (cond == "golden_hour") "Golden Hour" else cond.replaceFirstChar { it.uppercase() }
        val statusLine = if (golden && cond != "golden_hour") "Golden Hour • $prettyCond" else prettyCond
        canvas.drawText(statusLine, pad, 88f, condPaint)
        canvas.drawText(formatTemp(snapshot.tempC), w - pad, 78f, bigTempPaint)

        val hlText = "H:${formatTemp(snapshot.highC)}  L:${formatTemp(snapshot.lowC)}  •  Feels ${formatTemp(snapshot.feelsLikeC)}"
        canvas.drawText(hlText, pad, 124f, metaPaint)

        val envText = "Humidity ${snapshot.humidity}%  •  Wind ${snapshot.windKmh.toInt()} km/h  •  UV ${snapshot.uvIndex.toInt()}"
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
                color = Color.parseColor("#64D2FF")
                textSize = 17f
                isFakeBoldText = true
                textAlign = Paint.Align.CENTER
            }
            val slotTempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 22f
                isFakeBoldText = true
                textAlign = Paint.Align.CENTER
            }

            slots.forEachIndexed { idx, slot ->
                val cx = pad + colWidth * idx + (colWidth / 2f)
                canvas.drawText(slot.hourLabel, cx, divY + 34f, hrPaint)
                val shortCond = when (slot.condition) {
                    "clear" -> "SUN"
                    "clouds" -> "CLD"
                    "rain", "drizzle" -> "RAIN"
                    "snow", "hail" -> "SNOW"
                    "thunder" -> "STRM"
                    else -> "FOG"
                }
                iconPaint.color = if (slot.condition == "clear" || golden) Color.parseColor("#FFD60A") else Color.parseColor("#64D2FF")
                canvas.drawText(shortCond, cx, divY + 64f, iconPaint)
                canvas.drawText(formatTemp(slot.tempC), cx, divY + 96f, slotTempPaint)
            }
        }
    }

    private fun drawIphoneEarpiece(canvas: Canvas, w: Float) {
        val slotW = (w * 0.24f).coerceIn(64f, 120f)
        val slotH = 8f
        val slotL = (w - slotW) / 2f
        val slotT = 8f
        val slotRect = RectF(slotL, slotT, slotL + slotW, slotT + slotH)
        canvas.drawRoundRect(slotRect, 4f, 4f, earpieceSlotPaint)
        canvas.drawRoundRect(slotRect, 4f, 4f, earpieceRimPaint)
    }

    private fun drawRealisticCloudCluster(canvas: Canvas, cx: Float, cy: Float, scale: Float, warmRim: Boolean) {
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (warmRim) Color.parseColor("#886E4226") else Color.parseColor("#884D586B")
        }
        val midPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (warmRim) Color.parseColor("#CCAA7953") else Color.parseColor("#CC8E9BAE")
        }
        val topRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (warmRim) Color.parseColor("#F5FFE3A3") else Color.parseColor("#F2F7FBFF")
        }

        // Base shadow volume
        canvas.drawCircle(cx, cy + 4f * scale, 13f * scale, shadowPaint)
        canvas.drawCircle(cx - 10f * scale, cy + 5f * scale, 9f * scale, shadowPaint)
        canvas.drawCircle(cx + 10f * scale, cy + 5f * scale, 10.5f * scale, shadowPaint)

        // Mid cumulus volume
        canvas.drawCircle(cx, cy + 1f * scale, 12.5f * scale, midPaint)
        canvas.drawCircle(cx - 9f * scale, cy + 2.5f * scale, 8.5f * scale, midPaint)
        canvas.drawCircle(cx + 9f * scale, cy + 2.5f * scale, 9.5f * scale, midPaint)

        // Sunlit top puffs
        canvas.drawCircle(cx - 3f * scale, cy - 3f * scale, 8.5f * scale, topRimPaint)
        canvas.drawCircle(cx + 5f * scale, cy - 2f * scale, 7.5f * scale, topRimPaint)
    }

    private fun drawGoldenHourScene(canvas: Canvas, rect: RectF) {
        val horizonX = rect.centerX() + sin(animPhase * 0.35f) * 18f
        val horizonY = rect.bottom - 2f

        // Warm amber-rose atmospheric wash across notch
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

        // Glowing low golden sun orb + halo
        val haloRadius = rect.height() * 0.85f
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                horizonX,
                horizonY,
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
        canvas.drawCircle(horizonX, horizonY, haloRadius, haloPaint)

        // Soft warm sun rays
        val rayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#44FFE58F")
            strokeWidth = 2.2f
            strokeCap = Paint.Cap.ROUND
        }
        for (i in -3..3) {
            val angle = (-Math.PI / 2.0) + i * 0.26 + sin(animPhase * 0.6f) * 0.04
            val r1 = rect.height() * 0.22f
            val r2 = rect.height() * 0.65f
            val x1 = horizonX + (cos(angle) * r1).toFloat()
            val y1 = horizonY + (sin(angle) * r1).toFloat()
            val x2 = horizonX + (cos(angle) * r2).toFloat()
            val y2 = horizonY + (sin(angle) * r2).toFloat()
            canvas.drawLine(x1, y1, x2, y2, rayPaint)
        }

        // Golden-lit cloud silhouette passing near the horizon
        val cloudDrift = cos(animPhase * 0.4f) * 28f
        drawRealisticCloudCluster(canvas, horizonX + cloudDrift, rect.centerY() - 2f, 0.85f, warmRim = true)
    }

    private fun drawWeatherLayer(canvas: Canvas, rect: RectF) {
        val cond = activeWeatherCondition()
        val golden = isGoldenHourActive()
        val midX = rect.centerX()
        val midY = rect.centerY()

        if (cond == "golden_hour") {
            drawGoldenHourScene(canvas, rect)
            return
        }

        if (golden) {
            val warmEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    midX,
                    rect.bottom,
                    rect.width() * 0.52f,
                    intArrayOf(
                        Color.parseColor("#B3FF9F0A"),
                        Color.parseColor("#4DFFD60A"),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawCircle(midX, rect.bottom, rect.width() * 0.52f, warmEdge)
        }

        when (cond) {
            "clear" -> {
                val pulse = 1.0f + 0.08f * sin(animPhase * 1.4f)
                val sunPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = RadialGradient(
                        midX,
                        midY,
                        rect.height() * 0.68f * pulse,
                        intArrayOf(
                            Color.parseColor("#FFFFF3B0"),
                            Color.parseColor("#CCFFD60A"),
                            Color.TRANSPARENT
                        ),
                        floatArrayOf(0f, 0.45f, 1f),
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawCircle(midX, midY, rect.height() * 0.68f * pulse, sunPaint)
            }
            "clouds", "haze" -> {
                val drift = sin(animPhase * 0.45f) * 28f
                val isHaze = cond == "haze"
                drawRealisticCloudCluster(canvas, midX + drift, midY, 0.96f, warmRim = golden)
                drawRealisticCloudCluster(canvas, midX - 42f - drift * 0.65f, midY + 4f, 0.74f, warmRim = golden)
                if (isHaze) {
                    val hazePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.parseColor("#55E5E5EA")
                    }
                    canvas.drawRect(rect, hazePaint)
                }
            }
            "rain", "drizzle" -> {
                drawRealisticCloudCluster(canvas, midX, rect.top + 8f, 0.72f, warmRim = false)
                weatherParticlePaint.strokeCap = Paint.Cap.ROUND
                particles.forEach { p ->
                    val alpha = if (p.depth > 0.6f) 235 else 135
                    weatherParticlePaint.color = Color.argb(alpha, 100, 210, 255)
                    weatherParticlePaint.strokeWidth = if (cond == "rain") 1.4f + p.depth * 1.3f else 1.1f + p.depth * 0.7f
                    val len = if (cond == "rain") 7f + p.depth * 6f else 5f + p.depth * 4f
                    canvas.drawLine(p.x, p.y, p.x - len * 0.25f, p.y + len, weatherParticlePaint)
                }
            }
            "snow", "hail" -> {
                drawRealisticCloudCluster(canvas, midX, rect.top + 8f, 0.70f, warmRim = false)
                weatherParticlePaint.style = Paint.Style.FILL
                particles.forEach { p ->
                    val alpha = if (p.depth > 0.6f) 245 else 145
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
                drawRealisticCloudCluster(canvas, midX, midY - 2f, 0.90f, warmRim = false)
                if (Random.nextInt(22) == 1) {
                    val boltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.parseColor("#FFD60A")
                        strokeWidth = 3.2f
                        style = Paint.Style.STROKE
                        strokeCap = Paint.Cap.ROUND
                    }
                    val path = Path().apply {
                        moveTo(midX + 6f, rect.top + 6f)
                        lineTo(midX - 4f, midY)
                        lineTo(midX + 8f, midY + 2f)
                        lineTo(midX - 6f, rect.bottom - 5f)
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
                weatherParticlePaint.color = Color.parseColor("#D9FFFFFF")
                weatherParticlePaint.strokeWidth = 2.0f
                weatherParticlePaint.strokeCap = Paint.Cap.ROUND
                particles.take(14).forEach { p ->
                    val waveY = p.y + sin(animPhase * 2f + p.swaySeed) * 2.5f
                    canvas.drawLine(p.x, waveY, p.x + 24f, waveY, weatherParticlePaint)
                }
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
