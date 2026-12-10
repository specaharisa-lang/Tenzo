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
            .setContentTitle("Tenzo Live Activity Active")
            .setContentText("Rendering notch styles, live activity and volumetric weather...")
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
                        val endpoint = "https://api.open-meteo.com/v1/forecast?latitude=24.8607&longitude=67.0011&current_weather=true"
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

    private val notchBasePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.FILL
    }
    private val earpieceSlotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0B0B0D")
        style = Paint.Style.FILL
    }
    private val earpieceRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38383D")
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }
    private val earpieceMeshPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#222225")
        style = Paint.Style.FILL
    }
    private val glassHairlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#33FFFFFF")
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }
    private val weatherParticlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val liveBadgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#34C759")
        textSize = 22f
        isFakeBoldText = true
    }
    private val liveTempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 24f
        isFakeBoldText = true
    }

    private val particles = ArrayList<Particle>()
    private var cloudOffsetX = 0f
    private var currentWeatherType = "clouds"
    private var currentTemp = 26.0
    private var transitionAlpha = 1.0f

    init {
        loadPrefsAndUpdate()
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 16
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                cloudOffsetX += 0.45f
                if (cloudOffsetX > 200f) cloudOffsetX = 0f
                updateParticles()
                invalidate()
            }
            start()
        }
    }

    fun loadPrefsAndUpdate() {
        val density = resources.displayMetrics.density
        notchStyle = prefs.getInt("notch_style", 0)
        notchWidth = prefs.getInt("notch_width", 380) * density
        notchHeight = prefs.getInt("notch_height", 86) * density
        currentWeatherType = prefs.getString("forced_weather", "clouds") ?: "clouds"
        triggerCrossfade()
        requestLayout()
        invalidate()
    }

    fun setWeatherByCode(code: Int, temp: Double) {
        currentTemp = temp
        currentWeatherType = when (code) {
            0 -> "clear"
            1, 2, 3 -> "clouds"
            51, 53, 55 -> "drizzle"
            61, 63, 65 -> "rain"
            71, 73, 75 -> "snow"
            95, 96, 99 -> "thunder"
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
            duration = 600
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
            invalidate()
            return true
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val notchRect = RectF(0f, 0f, w, h)

        val cornerRadius = when (notchStyle) {
            1 -> 24f
            2 -> h / 2.4f
            3 -> 16f
            else -> h / 2f
        }

        if (notchStyle == 2) {
            // Punch Hole Minimal: compact circular/pill cutout
            val punchW = minOf(w * 0.36f, h * 1.35f)
            val punchRect = RectF((w - punchW) / 2f, 0f, (w + punchW) / 2f, h)
            canvas.drawRoundRect(punchRect, h / 2f, h / 2f, notchBasePaint)
            drawWeatherLayer(canvas, punchRect)
            drawCleanGlassOverlay(canvas, punchRect, h / 2f)
        } else {
            canvas.drawRoundRect(notchRect, cornerRadius, cornerRadius, notchBasePaint)
            if (notchStyle == 1) {
                drawIphoneEarpiece(canvas, w)
            }
            drawWeatherLayer(canvas, notchRect)
            drawCleanGlassOverlay(canvas, notchRect, cornerRadius)
        }

        drawCompactLiveActivity(canvas, w, h)

        if (isExpanded) {
            drawExpandedActivity(canvas, h)
        }
    }

    private fun drawCompactLiveActivity(canvas: Canvas, w: Float, h: Float) {
        val pillH = minOf(h, 96f)
        val centerY = pillH / 2f + 7f
        canvas.drawText("${currentTemp.toInt()}°", 28f, centerY, liveTempPaint)
        val tag = currentWeatherType.uppercase().take(6)
        canvas.drawText(tag, w - 115f, centerY, liveBadgePaint)
    }

    private fun drawIphoneEarpiece(canvas: Canvas, w: Float) {
        val slotW = 124f
        val slotH = 10f
        val slotL = (w - slotW) / 2f
        val slotT = 10f
        val slotRect = RectF(slotL, slotT, slotL + slotW, slotT + slotH)

        canvas.drawRoundRect(slotRect, 5f, 5f, earpieceSlotPaint)
        canvas.drawRoundRect(slotRect, 5f, 5f, earpieceRimPaint)

        var dotX = slotL + 8f
        while (dotX < slotL + slotW - 8f) {
            canvas.drawCircle(dotX, slotT + 3.5f, 1.1f, earpieceMeshPaint)
            canvas.drawCircle(dotX, slotT + 6.5f, 1.1f, earpieceMeshPaint)
            dotX += 4.5f
        }
    }

    private fun drawRealisticVolumetricCloud(canvas: Canvas, cx: Float, cy: Float, scale: Float) {
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#553E4756") }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#997D8C9F") }
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#DDF4F8FF") }

        canvas.drawCircle(cx, cy + 3f * scale, 14f * scale, shadowPaint)
        canvas.drawCircle(cx - 10f * scale, cy + 4f * scale, 9f * scale, shadowPaint)
        canvas.drawCircle(cx + 10f * scale, cy + 4f * scale, 11f * scale, shadowPaint)

        canvas.drawCircle(cx, cy, 13f * scale, bodyPaint)
        canvas.drawCircle(cx - 9f * scale, cy + 2f * scale, 8.5f * scale, bodyPaint)
        canvas.drawCircle(cx + 9f * scale, cy + 2f * scale, 10f * scale, bodyPaint)

        canvas.drawCircle(cx - 2f * scale, cy - 3f * scale, 9f * scale, rimPaint)
        canvas.drawCircle(cx + 6f * scale, cy - 2f * scale, 7.5f * scale, rimPaint)
    }

    private fun drawCleanGlassOverlay(canvas: Canvas, rect: RectF, radius: Float) {
        val glassGradient = LinearGradient(
            rect.left,
            rect.top,
            rect.left,
            rect.centerY(),
            intArrayOf(
                Color.parseColor("#38FFFFFF"),
                Color.parseColor("#05FFFFFF"),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.75f, 1.0f),
            Shader.TileMode.CLAMP
        )
        val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = glassGradient
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(rect, radius, radius, glassPaint)
        canvas.drawRoundRect(rect, radius, radius, glassHairlinePaint)

        val bottomGlow = LinearGradient(
            rect.left,
            rect.bottom - 8f,
            rect.left,
            rect.bottom,
            Color.TRANSPARENT,
            Color.parseColor("#15FFFFFF"),
            Shader.TileMode.CLAMP
        )
        val bottomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = bottomGlow }
        canvas.drawRoundRect(rect, radius, radius, bottomPaint)
    }

    private fun drawWeatherLayer(canvas: Canvas, rect: RectF) {
        when (currentWeatherType) {
            "clear" -> {
                val sunPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = RadialGradient(
                        rect.right - 44f,
                        rect.centerY(),
                        34f,
                        Color.parseColor("#FFD60A"),
                        Color.TRANSPARENT,
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawCircle(rect.right - 44f, rect.centerY(), 34f, sunPaint)
            }
            "clouds", "haze" -> {
                drawRealisticVolumetricCloud(canvas, rect.right - 44f - cloudOffsetX * 0.15f, rect.centerY() - 2f, 1.0f)
                drawRealisticVolumetricCloud(canvas, rect.left + 50f + cloudOffsetX * 0.1f, rect.centerY() + 4f, 0.75f)
            }
            "rain", "drizzle" -> {
                weatherParticlePaint.color = Color.parseColor("#9964B5F6")
                weatherParticlePaint.strokeWidth = if (currentWeatherType == "rain") 2.2f else 1.4f
                particles.forEach { p ->
                    canvas.drawLine(p.x, p.y, p.x - 3f, p.y + 10f, weatherParticlePaint)
                }
            }
            "snow", "hail" -> {
                weatherParticlePaint.color = Color.parseColor("#E6FFFFFF")
                particles.forEach { p ->
                    canvas.drawCircle(p.x, p.y, p.size, weatherParticlePaint)
                }
            }
            "thunder" -> {
                drawRealisticVolumetricCloud(canvas, rect.centerX(), rect.centerY() - 2f, 0.9f)
                if (Random.nextInt(18) == 1) {
                    val boltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.parseColor("#FFD60A")
                        strokeWidth = 2.6f
                        style = Paint.Style.STROKE
                    }
                    val path = Path().apply {
                        moveTo(rect.centerX() + 24f, rect.top + 8f)
                        lineTo(rect.centerX() + 18f, rect.centerY() - 2f)
                        lineTo(rect.centerX() + 26f, rect.centerY())
                        lineTo(rect.centerX() + 14f, rect.bottom - 10f)
                    }
                    canvas.drawPath(path, boltPaint)
                }
            }
            "fog", "smoke", "dust" -> {
                val tint = when (currentWeatherType) {
                    "smoke" -> Color.parseColor("#4D8E8E93")
                    "dust" -> Color.parseColor("#4DD2995B")
                    else -> Color.parseColor("#4DC7C7CC")
                }
                weatherParticlePaint.color = tint
                weatherParticlePaint.style = Paint.Style.FILL
                canvas.drawRect(rect, weatherParticlePaint)
            }
            "windy" -> {
                weatherParticlePaint.color = Color.parseColor("#99FFFFFF")
                weatherParticlePaint.strokeWidth = 2f
                particles.take(16).forEach { p ->
                    canvas.drawLine(p.x, p.y, p.x + 22f, p.y, weatherParticlePaint)
                }
            }
        }
    }

    private fun drawExpandedActivity(canvas: Canvas, h: Float) {
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 26f
            isFakeBoldText = true
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#9AA0A6")
            textSize = 18f
        }
        canvas.drawText("Live Activity • Weather", 32f, h - 82f, textPaint)
        canvas.drawText("${currentTemp.toInt()}°C • ${currentWeatherType.uppercase()}", 32f, h - 46f, subPaint)
        canvas.drawText("Tap notch to collapse", 32f, h - 18f, subPaint)
    }

    private fun updateParticles() {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return

        if (particles.size < 36) {
            particles.add(
                Particle(
                    x = Random.nextFloat() * w,
                    y = Random.nextFloat() * h,
                    speedY = Random.nextFloat() * 4f + 2f,
                    size = Random.nextFloat() * 2.5f + 1.2f
                )
            )
        }
        val iter = particles.iterator()
        while (iter.hasNext()) {
            val p = iter.next()
            if (currentWeatherType == "windy") {
                p.x += p.speedY * 1.6f
                if (p.x > w) {
                    p.x = 0f
                    p.y = Random.nextFloat() * h
                }
            } else {
                p.y += p.speedY
                if (p.y > h) {
                    p.y = 0f
                    p.x = Random.nextFloat() * w
                }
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
