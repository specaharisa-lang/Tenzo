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
    private var windowParams: WindowManager.LayoutParams? = null
    private val scope = CoroutineScope(Dispatchers.Main + Job())

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            updateWindowPosition()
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
                "Tenzo Notch Active",
                NotificationManager.IMPORTANCE_MIN
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Tenzo Live Activity Active")
            .setContentText("Notch overlay & weather engine running")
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
    private var notchWidth = 520f
    private var notchHeight = 98f
    private var isExpanded = false

    private val notchBasePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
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
    private val glassHairlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2EFFFFFF")
        style = Paint.Style.STROKE
        strokeWidth = 1.2f
    }
    private val weatherParticlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        isFakeBoldText = true
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#30D158")
        isFakeBoldText = true
        textAlign = Paint.Align.RIGHT
    }

    private val particles = ArrayList<Particle>()
    private val clipPath = Path()
    private var cloudOffsetX = 0f
    private var currentWeatherType = "clouds"
    private var currentTemp = 26.0

    init {
        loadPrefsAndUpdate()
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 16
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                cloudOffsetX += 0.6f
                if (cloudOffsetX > 160f) cloudOffsetX = 0f
                updateParticles()
                invalidate()
            }
            start()
        }
    }

    fun loadPrefsAndUpdate() {
        val density = resources.displayMetrics.density
        notchStyle = prefs.getInt("notch_style", 0)
        notchWidth = prefs.getInt("notch_width", 190) * density
        notchHeight = prefs.getInt("notch_height", 36) * density
        currentWeatherType = prefs.getString("forced_weather", "clouds") ?: "clouds"
        particles.clear()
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
        invalidate()
    }

    fun setForcedWeather(type: String) {
        currentWeatherType = type
        particles.clear()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = if (isExpanded) maxOf(notchWidth * 1.45f, 760f) else notchWidth
        val h = if (isExpanded) maxOf(notchHeight * 2.8f, 240f) else notchHeight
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
        val rect = RectF(0f, 0f, w, h)

        clipPath.reset()
        when (notchStyle) {
            1 -> {
                // iPhone Classic Top-Bezel Notch: Flat top corners, r=44px bottom corners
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
                drawWeatherLayer(canvas, rect)
                canvas.restore()
                canvas.drawPath(clipPath, glassHairlinePaint)
            }
            2 -> {
                // Split Island: Main pill + right circular orb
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
                drawWeatherLayer(canvas, mainRect)
                canvas.restore()

                canvas.drawRoundRect(mainRect, h / 2f, h / 2f, glassHairlinePaint)
                canvas.drawRoundRect(orbRect, orbSize / 2f, orbSize / 2f, glassHairlinePaint)
                drawSubtleSheen(canvas, mainRect, h / 2f)
            }
            3 -> {
                // Mini Capsule: Compact center capsule
                val capW = if (isExpanded) w else w * 0.78f
                val capRect = RectF((w - capW) / 2f, 0f, (w + capW) / 2f, h)
                clipPath.addRoundRect(capRect, h / 2f, h / 2f, Path.Direction.CW)

                canvas.drawPath(clipPath, notchBasePaint)
                canvas.save()
                canvas.clipPath(clipPath)
                drawWeatherLayer(canvas, capRect)
                canvas.restore()
                canvas.drawPath(clipPath, glassHairlinePaint)
                drawSubtleSheen(canvas, capRect, h / 2f)
            }
            else -> {
                // Dynamic Island: Floating rounded pill
                val r = h / 2f
                clipPath.addRoundRect(rect, r, r, Path.Direction.CW)

                canvas.drawPath(clipPath, notchBasePaint)
                canvas.save()
                canvas.clipPath(clipPath)
                drawWeatherLayer(canvas, rect)
                canvas.restore()
                canvas.drawPath(clipPath, glassHairlinePaint)
                drawSubtleSheen(canvas, rect, r)
            }
        }

        drawCompactLiveActivity(canvas, w, h)

        if (isExpanded) {
            drawExpandedActivity(canvas, w, h)
        }
    }

    private fun drawCompactLiveActivity(canvas: Canvas, w: Float, h: Float) {
        val pillH = if (isExpanded) notchHeight else h
        val fontSize = (pillH * 0.34f).coerceIn(22f, 34f)
        tempPaint.textSize = fontSize
        badgePaint.textSize = fontSize * 0.88f

        val padX = (pillH * 0.42f).coerceAtLeast(24f)
        val baselineY = (pillH / 2f) + (fontSize * 0.35f)

        canvas.drawText("${currentTemp.toInt()}°", padX, baselineY, tempPaint)

        val rightEdge = if (notchStyle == 2 && !isExpanded) w - minOf(h, 96f) - 28f else w - padX
        val label = currentWeatherType.uppercase().take(7)
        canvas.drawText(label, rightEdge, baselineY, badgePaint)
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

    private fun drawSubtleSheen(canvas: Canvas, rect: RectF, radius: Float) {
        val glassGradient = LinearGradient(
            rect.left,
            rect.top,
            rect.left,
            rect.top + rect.height() * 0.45f,
            Color.parseColor("#22FFFFFF"),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
        val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = glassGradient
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(rect, radius, radius, glassPaint)
    }

    private fun drawRealisticVolumetricCloud(canvas: Canvas, cx: Float, cy: Float, scale: Float) {
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#885A6577") }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#CC9AA8BA") }
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F2FFFFFF") }

        canvas.drawCircle(cx, cy + 3f * scale, 13f * scale, shadowPaint)
        canvas.drawCircle(cx - 9f * scale, cy + 4f * scale, 8.5f * scale, shadowPaint)
        canvas.drawCircle(cx + 9f * scale, cy + 4f * scale, 10f * scale, shadowPaint)

        canvas.drawCircle(cx, cy, 12f * scale, bodyPaint)
        canvas.drawCircle(cx - 8f * scale, cy + 2f * scale, 8f * scale, bodyPaint)
        canvas.drawCircle(cx + 8f * scale, cy + 2f * scale, 9.5f * scale, bodyPaint)

        canvas.drawCircle(cx - 2f * scale, cy - 3f * scale, 8.5f * scale, rimPaint)
        canvas.drawCircle(cx + 5f * scale, cy - 2f * scale, 7f * scale, rimPaint)
    }

    private fun drawWeatherLayer(canvas: Canvas, rect: RectF) {
        val midX = rect.centerX()
        val midY = rect.centerY()

        when (currentWeatherType) {
            "clear" -> {
                val sunPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = RadialGradient(
                        midX,
                        midY,
                        rect.height() * 0.65f,
                        Color.parseColor("#CCFFD60A"),
                        Color.TRANSPARENT,
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawCircle(midX, midY, rect.height() * 0.65f, sunPaint)
            }
            "clouds", "haze" -> {
                val shift = (cloudOffsetX % 80f) - 40f
                drawRealisticVolumetricCloud(canvas, midX + shift, midY, 0.95f)
                drawRealisticVolumetricCloud(canvas, midX - 36f - shift * 0.6f, midY + 4f, 0.72f)
            }
            "rain", "drizzle" -> {
                weatherParticlePaint.color = Color.parseColor("#FF5AC8FA")
                weatherParticlePaint.strokeWidth = if (currentWeatherType == "rain") 3f else 2f
                particles.forEach { p ->
                    canvas.drawLine(p.x, p.y, p.x - 4f, p.y + 14f, weatherParticlePaint)
                }
            }
            "snow", "hail" -> {
                weatherParticlePaint.color = Color.WHITE
                weatherParticlePaint.style = Paint.Style.FILL
                particles.forEach { p ->
                    val r = if (currentWeatherType == "hail") p.size * 1.4f else p.size
                    canvas.drawCircle(p.x, p.y, r, weatherParticlePaint)
                }
            }
            "thunder" -> {
                drawRealisticVolumetricCloud(canvas, midX, midY - 2f, 0.85f)
                if (Random.nextInt(12) == 1) {
                    val boltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.parseColor("#FFD60A")
                        strokeWidth = 3.5f
                        style = Paint.Style.STROKE
                    }
                    val path = Path().apply {
                        moveTo(midX + 6f, rect.top + 6f)
                        lineTo(midX - 4f, midY)
                        lineTo(midX + 8f, midY + 2f)
                        lineTo(midX - 6f, rect.bottom - 6f)
                    }
                    canvas.drawPath(path, boltPaint)
                }
            }
            "fog", "smoke", "dust" -> {
                val tint = when (currentWeatherType) {
                    "smoke" -> Color.parseColor("#998E8E93")
                    "dust" -> Color.parseColor("#99FF9F0A")
                    else -> Color.parseColor("#99AEAEB2")
                }
                weatherParticlePaint.color = tint
                weatherParticlePaint.style = Paint.Style.FILL
                canvas.drawRect(rect, weatherParticlePaint)
            }
            "windy" -> {
                weatherParticlePaint.color = Color.parseColor("#E6FFFFFF")
                weatherParticlePaint.strokeWidth = 2.6f
                particles.take(18).forEach { p ->
                    canvas.drawLine(p.x, p.y, p.x + 28f, p.y, weatherParticlePaint)
                }
            }
        }
    }

    private fun drawExpandedActivity(canvas: Canvas, w: Float, h: Float) {
        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2C2C2E")
            strokeWidth = 2f
        }
        canvas.drawLine(28f, notchHeight + 8f, w - 28f, notchHeight + 8f, dividerPaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 30f
            isFakeBoldText = true
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#8E8E93")
            textSize = 21f
        }
        canvas.drawText("Live Weather • ${currentWeatherType.replaceFirstChar { it.uppercase() }}", 32f, h - 78f, titlePaint)
        canvas.drawText("${currentTemp.toInt()}°C • Tap anywhere on island to collapse", 32f, h - 36f, subPaint)
    }

    private fun updateParticles() {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return

        if (particles.size < 32) {
            particles.add(
                Particle(
                    x = Random.nextFloat() * w,
                    y = Random.nextFloat() * h,
                    speedY = Random.nextFloat() * 4.5f + 2.5f,
                    size = Random.nextFloat() * 2.8f + 1.5f
                )
            )
        }
        val iter = particles.iterator()
        while (iter.hasNext()) {
            val p = iter.next()
            if (currentWeatherType == "windy") {
                p.x += p.speedY * 2.0f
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
