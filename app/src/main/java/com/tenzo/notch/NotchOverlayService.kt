package com.tenzo.notch

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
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
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

class NotchOverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private var overlayView: AnimatedNotchWeatherView? = null
    private val scope = CoroutineScope(Dispatchers.Main + Job())

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            overlayView?.loadPrefsAndUpdate()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        createForegroundNotification()

        val filter = IntentFilter("com.tenzo.notch.UPDATE_CONFIG")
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
            x = 0
            y = 0
        }

        windowManager.addView(overlayView, params)
        startWeatherEngine()
    }

    private fun createForegroundNotification() {
        val channelId = "tenzo_notch_service"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Tenzo Notch Active",
                NotificationManager.IMPORTANCE_MIN
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Tenzo Island Active")
            .setContentText("OLED Battery Optimizer, Golden Hour & Volumetric Weather")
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
        scope.launch(Dispatchers.IO) {
            while (isActive) {
                val prefs = getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
                val forced = prefs.getString("forced_weather", null)
                if (forced.isNullOrEmpty()) {
                    try {
                        val endpoint = "https://api.open-meteo.com/v1/forecast?latitude=24.9416&longitude=67.0345&current_weather=true"
                        val url = URL(endpoint)
                        val conn = url.openConnection() as HttpURLConnection
                        conn.connectTimeout = 5000
                        val json = conn.inputStream.bufferedReader().readText()
                        val code = JSONObject(json).getJSONObject("current_weather").getInt("weathercode")
                        val temp = JSONObject(json).getJSONObject("current_weather").getDouble("temperature")
                        withContext(Dispatchers.Main) {
                            overlayView?.setWeatherByCode(code, temp)
                        }
                    } catch (_: Exception) {
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        overlayView?.setForcedWeather(forced)
                    }
                }
                delay(600_000)
            }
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
    private var notchWidth = 380f
    private var notchHeight = 86f
    private var isExpanded = false
    private var batteryOptEnabled = true
    private var adaptiveOutlineEnabled = true

    private val notchBasePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.FILL
    }
    private val sideBezelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f
    }
    private val innerRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#24FFFFFF")
        style = Paint.Style.STROKE
        strokeWidth = 0.8f
    }
    private val weatherParticlePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val particles = ArrayList<Particle>()
    private var cloudOffsetX = 0f
    private var goldenPulsePhase = 0f
    private var frameThrottleCounter = 0
    private var currentWeatherType = "golden hour"
    private var currentTemp = 26.0
    private var transitionAlpha = 1.0f

    init {
        loadPrefsAndUpdate()
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 16
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                if (shouldThrottleForBattery()) {
                    frameThrottleCounter++
                    if (frameThrottleCounter % 3 != 0) return@addUpdateListener
                }

                cloudOffsetX += 0.08f
                if (cloudOffsetX > 400f) cloudOffsetX = 0f

                goldenPulsePhase += 0.025f
                if (goldenPulsePhase > (2 * PI).toFloat()) goldenPulsePhase = 0f

                updateParticles()
                invalidate()
            }
            start()
        }
    }

    private fun shouldThrottleForBattery(): Boolean {
        if (!batteryOptEnabled) return false
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isPowerSaveMode) return true
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return level in 1..20
    }

    private fun getBatteryStatus(): Pair<Int, Boolean> {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
        val status = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_STATUS)
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        return Pair(level, isCharging)
    }

    fun loadPrefsAndUpdate() {
        val density = resources.displayMetrics.density
        notchStyle = prefs.getInt("notch_style", 0)
        notchWidth = prefs.getInt("notch_width", 380) * density
        notchHeight = prefs.getInt("notch_height", 86) * density
        batteryOptEnabled = prefs.getBoolean("battery_opt_enabled", true)
        adaptiveOutlineEnabled = prefs.getBoolean("adaptive_outline_enabled", true)
        currentWeatherType = prefs.getString("forced_weather", "golden hour") ?: "golden hour"
        requestLayout()
        invalidate()
    }

    fun setWeatherByCode(code: Int, temp: Double) {
        currentTemp = temp
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val isGoldenTime = (hour in 6..7) || (hour in 17..18)
        currentWeatherType = when {
            code == 0 && isGoldenTime -> "golden hour"
            code == 0 && (hour >= 20 || hour <= 4) -> "aurora"
            code == 0 -> "clear"
            code in 1..3 -> "clouds"
            code in 45..48 -> "fog"
            code in 51..57 -> "drizzle"
            code in 61..67 -> "rain"
            code in 71..77 -> "snow"
            code in 80..82 -> "rain"
            code in 85..86 -> "sleet"
            code in 95..99 -> "thunder"
            else -> "clouds"
        }
        triggerCrossfade()
    }

    fun setForcedWeather(type: String) {
        currentWeatherType = type
        triggerCrossfade()
    }

    private fun triggerCrossfade() {
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 950
            addUpdateListener {
                transitionAlpha = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = if (isExpanded) notchWidth * 1.12f else notchWidth
        val h = if (isExpanded) notchHeight * 2.5f else notchHeight
        setMeasuredDimension(w.toInt(), h.toInt())
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN) {
            isExpanded = !isExpanded
            requestLayout()
            return true
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val inset = 1.5f
        val notchRect = RectF(inset, inset, w - inset, h - inset)
        val cornerRadius = if (notchStyle == 1) 28f else (h - inset * 2) / 2f

        canvas.drawRoundRect(notchRect, cornerRadius, cornerRadius, notchBasePaint)
        drawWeatherLayer(canvas, notchRect, cornerRadius)
        drawPhoneMatchedBezelAndGlass(canvas, notchRect, cornerRadius)

        if (isExpanded) {
            drawExpandedActivity(canvas, h)
        } else {
            drawCompactIosBatteryBadge(canvas, notchRect)
        }
    }

    private fun drawPhoneMatchedBezelAndGlass(canvas: Canvas, rect: RectF, radius: Float) {
        val glassGradient = LinearGradient(
            rect.left,
            rect.top,
            rect.left,
            rect.centerY(),
            intArrayOf(
                Color.parseColor("#32FFFFFF"),
                Color.parseColor("#06FFFFFF"),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.7f, 1.0f),
            Shader.TileMode.CLAMP
        )
        val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = glassGradient }
        canvas.drawRoundRect(rect, radius, radius, glassPaint)

        if (adaptiveOutlineEnabled) {
            val ambientAccent = when (currentWeatherType) {
                "golden hour" -> Color.parseColor("#88FFB347")
                "aurora" -> Color.parseColor("#7734D399")
                "thunder" -> Color.parseColor("#7793C5FD")
                "rain", "drizzle" -> Color.parseColor("#6660A5FA")
                else -> Color.parseColor("#5C616E")
            }
            val sideShader = LinearGradient(
                rect.left,
                rect.top,
                rect.right,
                rect.bottom,
                intArrayOf(
                    Color.parseColor("#6E7380"),
                    ambientAccent,
                    Color.parseColor("#2A2D35"),
                    Color.parseColor("#585D69")
                ),
                floatArrayOf(0f, 0.35f, 0.75f, 1.0f),
                Shader.TileMode.CLAMP
            )
            sideBezelPaint.shader = sideShader
            canvas.drawRoundRect(rect, radius, radius, sideBezelPaint)

            val innerRect = RectF(rect.left + 1.2f, rect.top + 1.2f, rect.right - 1.2f, rect.bottom - 1.2f)
            val innerRadius = (radius - 1.2f).coerceAtLeast(4f)
            canvas.drawRoundRect(innerRect, innerRadius, innerRadius, innerRimPaint)
        }
    }

    private fun drawRealisticVolumetricCloud(canvas: Canvas, cx: Float, cy: Float, scale: Float) {
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#4D3E4756") }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#8C7D8C9F") }
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#CCF4F8FF") }

        canvas.drawCircle(cx, cy + 3f * scale, 14f * scale, shadowPaint)
        canvas.drawCircle(cx - 10f * scale, cy + 4f * scale, 9f * scale, shadowPaint)
        canvas.drawCircle(cx + 10f * scale, cy + 4f * scale, 11f * scale, shadowPaint)

        canvas.drawCircle(cx, cy, 13f * scale, bodyPaint)
        canvas.drawCircle(cx - 9f * scale, cy + 2f * scale, 8.5f * scale, bodyPaint)
        canvas.drawCircle(cx + 9f * scale, cy + 2f * scale, 10f * scale, bodyPaint)

        canvas.drawCircle(cx - 2f * scale, cy - 3f * scale, 9f * scale, rimPaint)
        canvas.drawCircle(cx + 6f * scale, cy - 2f * scale, 7.5f * scale, rimPaint)
    }

    private fun drawGoldenHourAtmosphere(canvas: Canvas, rect: RectF, radius: Float) {
        val pulse = 0.85f + 0.15f * sin(goldenPulsePhase)
        val sunCenterX = rect.right - 46f
        val sunCenterY = rect.centerY() + 2f

        val horizonGradient = LinearGradient(
            rect.left,
            rect.centerY(),
            rect.right,
            rect.centerY(),
            intArrayOf(
                Color.parseColor("#183B1D5E"),
                Color.parseColor("#44D97706"),
                Color.parseColor("#77FF9500"),
                Color.parseColor("#99FFD60A")
            ),
            floatArrayOf(0f, 0.45f, 0.78f, 1.0f),
            Shader.TileMode.CLAMP
        )
        val washPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = horizonGradient }
        canvas.drawRoundRect(rect, radius, radius, washPaint)

        val outerHaloRadius = 46f * pulse
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                sunCenterX,
                sunCenterY,
                outerHaloRadius,
                intArrayOf(
                    Color.parseColor("#CCFFCC00"),
                    Color.parseColor("#66FF9500"),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.55f, 1.0f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(sunCenterX, sunCenterY, outerHaloRadius, haloPaint)

        val rayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#38FFE57F")
            strokeWidth = 2.2f
        }
        canvas.drawLine(sunCenterX - 10f, sunCenterY - 8f, sunCenterX - 38f, sunCenterY + 14f, rayPaint)
        canvas.drawLine(sunCenterX - 6f, sunCenterY - 12f, sunCenterX - 28f, sunCenterY + 18f, rayPaint)

        weatherParticlePaint.color = Color.parseColor("#AAFFE082")
        particles.take(12).forEach { p ->
            canvas.drawCircle(p.x, p.y, p.size * 0.85f, weatherParticlePaint)
        }
    }

    private fun drawWeatherLayer(canvas: Canvas, rect: RectF, radius: Float) {
        when (currentWeatherType) {
            "golden hour" -> drawGoldenHourAtmosphere(canvas, rect, radius)
            "clear" -> {
                val sunPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = RadialGradient(
                        rect.right - 42f,
                        rect.centerY(),
                        34f,
                        Color.parseColor("#FFF4A3"),
                        Color.TRANSPARENT,
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawCircle(rect.right - 42f, rect.centerY(), 34f, sunPaint)
            }
            "clouds" -> {
                val driftRight = (cloudOffsetX * 0.25f) % (rect.width() * 0.45f)
                val driftLeft = (cloudOffsetX * 0.18f) % (rect.width() * 0.45f)
                drawRealisticVolumetricCloud(canvas, rect.right - 46f - driftRight, rect.centerY() - 2f, 1.0f)
                drawRealisticVolumetricCloud(canvas, rect.left + 52f + driftLeft, rect.centerY() + 4f, 0.78f)
            }
            "rain", "drizzle" -> {
                weatherParticlePaint.color = Color.parseColor("#8564B5F6")
                weatherParticlePaint.strokeWidth = if (currentWeatherType == "drizzle") 1.3f else 2.1f
                particles.forEach { p ->
                    canvas.drawLine(p.x, p.y, p.x - 3f, p.y + 10f, weatherParticlePaint)
                }
            }
            "snow", "sleet" -> {
                weatherParticlePaint.color = Color.parseColor("#E6FFFFFF")
                particles.forEach { p ->
                    canvas.drawCircle(p.x, p.y, p.size, weatherParticlePaint)
                }
            }
            "hail" -> {
                weatherParticlePaint.color = Color.parseColor("#D0B3E5FC")
                particles.forEach { p ->
                    canvas.drawCircle(p.x, p.y, p.size + 1.2f, weatherParticlePaint)
                }
            }
            "fog", "mist", "smoke" -> {
                val fogPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(
                        rect.left,
                        rect.top,
                        rect.right,
                        rect.bottom,
                        Color.parseColor("#38CFD8DC"),
                        Color.parseColor("#1890A4AE"),
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRoundRect(rect, radius, radius, fogPaint)
            }
            "windy", "dust" -> {
                weatherParticlePaint.color = if (currentWeatherType == "dust") Color.parseColor("#66D7CCC8") else Color.parseColor("#44FFFFFF")
                weatherParticlePaint.strokeWidth = 1.5f
                particles.forEach { p ->
                    canvas.drawLine(p.x, p.y, p.x + 14f, p.y + 1f, weatherParticlePaint)
                }
            }
            "aurora" -> {
                val auroraPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(
                        rect.left,
                        rect.top,
                        rect.right,
                        rect.bottom,
                        intArrayOf(
                            Color.parseColor("#4410B981"),
                            Color.parseColor("#446366F1"),
                            Color.TRANSPARENT
                        ),
                        floatArrayOf(0f, 0.6f, 1f),
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRoundRect(rect, radius, radius, auroraPaint)
            }
            "thunder" -> {
                if (Random.nextInt(28) == 1) {
                    val boltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.parseColor("#FFFFFF")
                        strokeWidth = 2.4f
                        style = Paint.Style.STROKE
                    }
                    val path = Path().apply {
                        moveTo(rect.centerX() + 30f, rect.top + 6f)
                        lineTo(rect.centerX() + 24f, rect.centerY() - 2f)
                        lineTo(rect.centerX() + 32f, rect.centerY())
                        lineTo(rect.centerX() + 20f, rect.bottom - 10f)
                    }
                    canvas.drawPath(path, boltPaint)
                }
            }
        }
    }

    private fun drawCompactIosBatteryBadge(canvas: Canvas, rect: RectF) {
        if (!batteryOptEnabled) return
        val (level, isCharging) = getBatteryStatus()
        val ringColor = when {
            isCharging -> Color.parseColor("#34C759")
            level <= 20 -> Color.parseColor("#FF3B30")
            level <= 40 -> Color.parseColor("#FFCC00")
            else -> Color.parseColor("#30D158")
        }

        val cx = rect.left + 22f
        val cy = rect.centerY()
        val r = 8.5f

        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#33FFFFFF")
            style = Paint.Style.STROKE
            strokeWidth = 2.2f
        }
        val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ringColor
            style = Paint.Style.STROKE
            strokeWidth = 2.2f
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawCircle(cx, cy, r, trackPaint)
        val oval = RectF(cx - r, cy - r, cx + r, cy + r)
        canvas.drawArc(oval, -90f, 360f * (level / 100f), false, arcPaint)
    }

    private fun drawExpandedActivity(canvas: Canvas, h: Float) {
        val (level, isCharging) = getBatteryStatus()
        val fpsMode = if (shouldThrottleForBattery()) "24 FPS OLED Saver" else "60 FPS Adaptive"

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 26f
            paint.isFakeBoldText = true
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#B0B6C3")
            textSize = 17f
        }
        val batteryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (level <= 20) Color.parseColor("#FF453A") else Color.parseColor("#32D74B")
            textSize = 17f
            paint.isFakeBoldText = true
        }

        canvas.drawText("Tenzo Live Island", 32f, h - 82f, textPaint)
        canvas.drawText("${currentTemp.toInt()}°C • ${currentWeatherType.uppercase()}", 32f, h - 50f, subPaint)
        val chargeTag = if (isCharging) " ⚡" else ""
        canvas.drawText("Battery $level%$chargeTag • $fpsMode", 32f, h - 20f, batteryPaint)
    }

    private fun updateParticles() {
        val maxParticles = if (shouldThrottleForBattery()) 18 else 38
        if (particles.size < maxParticles && width > 0 && height > 0) {
            particles.add(
                Particle(
                    x = Random.nextFloat() * width,
                    y = Random.nextFloat() * height,
                    speedY = Random.nextFloat() * 3.2f + 1.5f,
                    size = Random.nextFloat() * 2.4f + 1f
                )
            )
        }
        val iter = particles.iterator()
        while (iter.hasNext()) {
            val p = iter.next()
            p.y += p.speedY
            if (p.y > height) {
                p.y = 0f
                p.x = Random.nextFloat() * width
            }
        }
    }

    data class Particle(var x: Float, var y: Float, var speedY: Float, var size: Float)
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
