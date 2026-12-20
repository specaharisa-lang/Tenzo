package com.tenzo.notch

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlin.math.floor
import kotlin.math.sqrt

internal fun AnimatedNotchWeatherView.drawRadarAndAlertsTab(
  canvas: Canvas,
  left: Float,
  top: Float,
  right: Float,
  bottom: Float,
  d: Float
) {
  val w = right - left
  val radarW = w * 0.44f
  radarBoxRect.set(left, top, left + radarW, bottom)
  badgePaint.color = Color.argb(56, 10, 22, 42)
  canvas.drawRoundRect(radarBoxRect, 14f * d, 14f * d, badgePaint)

  canvas.save()
  val radarClip = Path().apply { addRoundRect(radarBoxRect, 14f * d, 14f * d, Path.Direction.CW) }
  canvas.clipPath(radarClip)

  val cx = radarBoxRect.centerX() + radarPanX
  val cy = radarBoxRect.centerY() + 3f * d + radarPanY
  val maxR = min(radarBoxRect.width(), radarBoxRect.height()) * 0.34f * radarZoom

  if (useMapTilesMode) {
    val tileSize = 18f * d * radarZoom
    val startX = cx - tileSize * 2.5f
    val startY = cy - tileSize * 2.5f
    for (txIdx in 0..5) {
      for (tyIdx in 0..5) {
        val tRect = RectF(
          startX + txIdx * tileSize,
          startY + tyIdx * tileSize,
          startX + (txIdx + 1) * tileSize,
          startY + (tyIdx + 1) * tileSize
        )
        val even = (txIdx + tyIdx) % 2 == 0
        badgePaint.color = if (even) Color.argb(38, 30, 58, 95) else Color.argb(24, 15, 23, 42)
        canvas.drawRect(tRect, badgePaint)
        borderPaint.color = Color.argb(46, 148, 163, 184)
        borderPaint.strokeWidth = 0.8f * d
        canvas.drawRect(tRect, borderPaint)
      }
    }
  } else {
    borderPaint.color = Color.argb(36, 148, 163, 184)
    borderPaint.strokeWidth = 0.8f * d
    val step = 14f * d * radarZoom
    var gx = cx - step * 3f
    while (gx <= cx + step * 3f) {
      canvas.drawLine(gx, radarBoxRect.top, gx, radarBoxRect.bottom, borderPaint)
      gx += step
    }
    var gy = cy - step * 3f
    while (gy <= cy + step * 3f) {
      canvas.drawLine(radarBoxRect.left, gy, radarBoxRect.right, gy, borderPaint)
      gy += step
    }
  }

  borderPaint.color = Color.argb(95, 48, 209, 88)
  borderPaint.strokeWidth = 1.2f * d
  canvas.drawCircle(cx, cy, maxR, borderPaint)
  canvas.drawCircle(cx, cy, maxR * 0.62f, borderPaint)
  canvas.drawCircle(cx, cy, maxR * 0.28f, borderPaint)

  val sweepDeg = ((phase / (2.0 * PI)) * 360.0).toFloat()
  particlePaint.shader = RadialGradient(
    cx,
    cy,
    maxR,
    intArrayOf(Color.argb(115, 48, 209, 88), Color.TRANSPARENT),
    null,
    Shader.TileMode.CLAMP
  )
  canvas.drawArc(
    RectF(cx - maxR, cy - maxR, cx + maxR, cy + maxR),
    sweepDeg,
    54f,
    true,
    particlePaint
  )
  particlePaint.shader = null

  val rainIntensity = (snapshot.precipChance / 100f).coerceIn(0.15f, 1.0f)
  if (snapshot.precipChance >= 20 || detectRealHazards().isNotEmpty()) {
    val echoColor = if (hasSnowSignal()) Color.rgb(226, 232, 240) else Color.rgb(100, 210, 255)
    particlePaint.color = Color.argb((175 * rainIntensity).toInt().coerceIn(0, 255), Color.red(echoColor), Color.green(echoColor), Color.blue(echoColor))
    canvas.drawCircle(cx + maxR * 0.34f, cy - maxR * 0.24f, maxR * 0.24f, particlePaint)
    canvas.drawCircle(cx - maxR * 0.28f, cy + maxR * 0.22f, maxR * 0.18f, particlePaint)
  }

  particlePaint.color = Color.parseColor("#FF453A")
  canvas.drawCircle(cx, cy, 3.2f * d, particlePaint)
  borderPaint.color = Color.WHITE
  borderPaint.strokeWidth = 1.1f * d
  canvas.drawCircle(cx, cy, 3.2f * d, borderPaint)

  canvas.restore()

  primaryTextPaint.textSize = 8.6f * d
  primaryTextPaint.textAlign = Paint.Align.LEFT
  primaryTextPaint.color = Color.parseColor("#30D158")
  canvas.drawText("DOPPLER • ${radarZoom.toInt()}x", radarBoxRect.left + 7f * d, radarBoxRect.top + 13f * d, primaryTextPaint)

  radarModeBtnRect.set(
    radarBoxRect.right - 36f * d,
    radarBoxRect.top + 4f * d,
    radarBoxRect.right - 4f * d,
    radarBoxRect.top + 17f * d
  )
  badgePaint.color = Color.argb(120, 15, 23, 42)
  canvas.drawRoundRect(radarModeBtnRect, 6f * d, 6f * d, badgePaint)
  primaryTextPaint.textSize = 7.6f * d
  primaryTextPaint.textAlign = Paint.Align.CENTER
  primaryTextPaint.color = Color.parseColor("#93C5FD")
  canvas.drawText(if (useMapTilesMode) "TILES" else "SYNTH", radarModeBtnRect.centerX(), radarModeBtnRect.centerY() + 2.8f * d, primaryTextPaint)

  secondaryTextPaint.textSize = 8.2f * d
  secondaryTextPaint.textAlign = Paint.Align.CENTER
  secondaryTextPaint.color = Color.WHITE
  canvas.drawText(
    ellipsizeText(snapshot.areaAndCity, secondaryTextPaint, radarBoxRect.width() - 10f * d),
    radarBoxRect.centerX(),
    radarBoxRect.bottom - 6f * d,
    secondaryTextPaint
  )

  val alertLeft = radarBoxRect.right + 8f * d
  val alertRect = RectF(alertLeft, top, right, bottom)
  badgePaint.color = Color.argb(40, 255, 255, 255)
  canvas.drawRoundRect(alertRect, 14f * d, 14f * d, badgePaint)

  primaryTextPaint.textSize = 9.8f * d
  primaryTextPaint.textAlign = Paint.Align.LEFT
  primaryTextPaint.color = Color.WHITE
  canvas.drawText("SEVERE WEATHER, FLOOD & LANDSLIDE", alertRect.left + 10f * d, alertRect.top + 14f * d, primaryTextPaint)

  val hazards = detectRealHazards()
  var yCur = alertRect.top + 27f * d
  if (hazards.isNotEmpty()) {
    val hazardSummary = hazards.joinToString(" • ") { it.label }
    secondaryTextPaint.textSize = 9.2f * d
    secondaryTextPaint.textAlign = Paint.Align.LEFT
    secondaryTextPaint.color = hazards.first().color
    canvas.drawText(
      ellipsizeText("Detected: $hazardSummary", secondaryTextPaint, alertRect.width() - 20f * d),
      alertRect.left + 10f * d,
      yCur,
      secondaryTextPaint
    )
    yCur += 14f * d
  }

  if (hasSnowSignal()) {
    secondaryTextPaint.textSize = 8.6f * d
    secondaryTextPaint.textAlign = Paint.Align.LEFT
    secondaryTextPaint.color = Color.parseColor("#E2E8F0")
    yCur = drawMultiLineEllipsizedText(
      canvas,
      snowGuidanceSummary(),
      alertRect.left + 10f * d,
      yCur,
      alertRect.width() - 20f * d,
      11.5f * d,
      2,
      secondaryTextPaint
    ) + 2f * d
  }

  // Real alerts come first; the forecast events (rain, snow, thunderstorm) follow them.
  val alertList = snapshot.alerts + WeatherPeriodSummary.forecastAlerts(context, snapshot.hourly)
  if (alertList.isEmpty()) {
    secondaryTextPaint.textSize = 9.2f * d
    secondaryTextPaint.textAlign = Paint.Align.LEFT
    secondaryTextPaint.color = Color.parseColor("#30D158")
    canvas.drawText("✓ No active flood, landslide or storm alerts", alertRect.left + 10f * d, yCur + 2f * d, secondaryTextPaint)
    secondaryTextPaint.color = Color.parseColor("#CBD5E1")
    yCur = drawMultiLineEllipsizedText(
      canvas,
      "Nowcast: ${snapshot.nowcastSummary}",
      alertRect.left + 10f * d,
      yCur + 15f * d,
      alertRect.width() - 20f * d,
      11.5f * d,
      2,
      secondaryTextPaint
    )
    canvas.drawText("AQI ${snapshot.aqiUs} (${aqiCategoryLabel(snapshot.aqiUs)}) • UV ${snapshot.uvIndex.toInt()}", alertRect.left + 10f * d, yCur + 2f * d, secondaryTextPaint)
  } else {
    for (al in alertList.take(2)) {
      badgePaint.color = Color.argb(65, Color.red(al.severityColor), Color.green(al.severityColor), Color.blue(al.severityColor))
      canvas.drawRoundRect(alertRect.left + 8f * d, yCur - 11f * d, alertRect.right - 8f * d, yCur + 15f * d, 8f * d, 8f * d, badgePaint)

      primaryTextPaint.textSize = 9.5f * d
      primaryTextPaint.textAlign = Paint.Align.LEFT
      primaryTextPaint.color = al.severityColor
      canvas.drawText(ellipsizeText(al.title, primaryTextPaint, alertRect.width() - 22f * d), alertRect.left + 12f * d, yCur, primaryTextPaint)

      secondaryTextPaint.textSize = 8.4f * d
      secondaryTextPaint.color = Color.WHITE
      drawMultiLineEllipsizedText(
        canvas,
        al.detail,
        alertRect.left + 12f * d,
        yCur + 9.5f * d,
        alertRect.width() - 22f * d,
        9.5f * d,
        2,
        secondaryTextPaint
      )
      yCur += 29f * d
    }
  }
}

// The bottom edge of the phone's status bar, in this view's pixels. Taps in the status bar belong to the phone itself.
internal fun AnimatedNotchWeatherView.statusBarBottomInView(): Float {
  val res = resources
  val id = res.getIdentifier("status_bar_height", "dimen", "android")
  val statusPx = if (id > 0) res.getDimensionPixelSize(id).toFloat() else 24f * res.displayMetrics.density
  val loc = IntArray(2)
  getLocationOnScreen(loc)
  return (statusPx - loc[1]).coerceAtLeast(0f)
}

internal fun AnimatedNotchWeatherView.drawExpandedDashboard(canvas: Canvas, w: Float, h: Float, d: Float) {
  val pad = 16f * d

  val peek = activePeek
  if (peek != null && System.currentTimeMillis() < peek.expiresAtMs) {
    drawSingleExpandPeekCard(canvas, w, h, d, pad, peek)
    return
  }

  // The phone's status bar sits above the notch's first row. Taps in it belong to the phone, so the header moves below it.
  val statusInset = (statusBarBottomInView() + 3f * d - (pad + 1f * d)).coerceAtLeast(0f)
  val topY = pad + statusInset

  primaryTextPaint.textSize = 14.5f * d
  primaryTextPaint.textAlign = Paint.Align.LEFT
  primaryTextPaint.color = Color.WHITE
  val titleAvailW = w - pad * 2f - 144f * d
  val headerTitle = when (activeSwipeMode) {
    1 -> "Football Live"
    2 -> "Cricket Live"
    3 -> "Trading View"
    4 -> "Live Activities"
    else -> snapshot.areaAndCity
  }
  canvas.drawText(ellipsizeText(headerTitle, primaryTextPaint, titleAvailW), pad, topY + 14f * d, primaryTextPaint)

  val dateFmt = SimpleDateFormat("EEE, d MMM • h:mm a", Locale.getDefault())
  secondaryTextPaint.textSize = 10.5f * d
  secondaryTextPaint.textAlign = Paint.Align.LEFT
  secondaryTextPaint.color = Color.parseColor("#CBD5E1")
  val modeHint = when (activeSwipeMode) {
    1 -> dateFmt.format(Date()) + " • " + swipeHintFor(1) + " \u203A"
    2 -> dateFmt.format(Date()) + " • " + swipeHintFor(2) + " \u203A"
    3 -> dateFmt.format(Date()) + " • " + swipeHintFor(3) + " \u203A"
    4 -> dateFmt.format(Date()) + " • " + swipeHintFor(4) + " \u203A"
    else -> if (statusNote.isNotBlank()) "${dateFmt.format(Date())} • $statusNote" else dateFmt.format(Date())
  }
  canvas.drawText(ellipsizeText(modeHint, secondaryTextPaint, titleAvailW + 12f * d), pad, topY + 28f * d, secondaryTextPaint)

  val batRect = RectF(w - pad - 54f * d, topY + 1f * d, w - pad, topY + 23f * d)
  settingsBtnRect.set(batRect.left - 24f * d, topY + 1f * d, batRect.left - 4f * d, topY + 23f * d)
  refreshBtnRect.set(settingsBtnRect.left - 42f * d, topY + 1f * d, settingsBtnRect.left - 4f * d, topY + 23f * d)

  badgePaint.color = Color.argb(65, 255, 255, 255)
  canvas.drawRoundRect(refreshBtnRect, 11f * d, 11f * d, badgePaint)
  primaryTextPaint.textSize = 9.2f * d
  primaryTextPaint.textAlign = Paint.Align.CENTER
  primaryTextPaint.color = Color.WHITE
  if (activeSwipeMode == 0) {
    canvas.drawText("↻ Sync", refreshBtnRect.centerX(), refreshBtnRect.centerY() + 3.2f * d, primaryTextPaint)
  } else {
    // On the football, cricket and trading pages the same button refreshes the page that is shown.
    // The button turns once when it is tapped, so the person can see that the page was refreshed.
    val spinElapsed = SystemClock.uptimeMillis() - refreshSpinStartMs
    val spinning = refreshSpinStartMs > 0L && spinElapsed < 900L
    if (spinning) postInvalidateOnAnimation()
    val spinAngle = if (spinning) spinElapsed / 900f * 360f else 0f
    drawRefreshArrow(canvas, refreshBtnRect.centerX(), refreshBtnRect.centerY(), 6.2f * d, Color.WHITE, spinAngle)
  }

  badgePaint.color = Color.argb(72, 10, 132, 255)
  canvas.drawRoundRect(settingsBtnRect, 10f * d, 10f * d, badgePaint)
  primaryTextPaint.textSize = 11.5f * d
  primaryTextPaint.textAlign = Paint.Align.CENTER
  primaryTextPaint.color = Color.parseColor("#93C5FD")
  canvas.drawText("⚙", settingsBtnRect.centerX(), settingsBtnRect.centerY() + 4f * d, primaryTextPaint)

  badgePaint.color = when {
    batteryInfo.isCharging -> Color.argb(75, 48, 209, 88)
    batteryInfo.percentage <= 20 -> Color.argb(85, 255, 69, 58)
    else -> Color.argb(55, 255, 255, 255)
  }
  canvas.drawRoundRect(batRect, 11f * d, 11f * d, badgePaint)
  primaryTextPaint.textSize = 9.5f * d
  primaryTextPaint.textAlign = Paint.Align.CENTER
  primaryTextPaint.color = Color.WHITE
  val batText = if (batteryInfo.isCharging) "⚡${batteryInfo.percentage}%" else "${batteryInfo.percentage}%"
  canvas.drawText(batText, batRect.centerX(), batRect.centerY() + 3.4f * d, primaryTextPaint)

  val hasMedia = mediaPillEnabled && mediaState.active
  val hasSportsStrip = activeSwipeMode == 0 && isSportsVisible()
  val stripReserve = (if (hasMedia) 36f * d else 0f) + (if (hasSportsStrip) 32f * d else 0f)
  val contentBottom = h - pad - stripReserve

  when (activeSwipeMode) {
    1 -> {
      val fTop = topY + 35f * d
      sports.drawExpanded(canvas, RectF(pad, fTop, w - pad, contentBottom))
    }
    2 -> {
      val cTop = topY + 35f * d
      cricket.drawExpanded(canvas, pad, cTop, w - pad, contentBottom, d)
    }
    3 -> {
      val tTop = topY + 35f * d
      trading.drawExpanded(canvas, RectF(pad, tTop, w - pad, contentBottom))
    }
    4 -> {
      drawLiveActivityPage(canvas, w, h, d, pad, topY + 35f * d, contentBottom)
    }
    else -> {
      val tabTop = topY + 35f * d
      val tabH = 22f * d
      val tabLabels = arrayOf("Today", "14-Day", "Radar & Alerts", "Places")
      val tabGap = 5f * d
      val tabW = (w - pad * 2f - tabGap * (tabLabels.size - 1)) / tabLabels.size
      val alertCount = snapshot.alerts.size + WeatherPeriodSummary.forecastAlerts(context, snapshot.hourly).size
      for (i in tabRects.indices) {
        if (i < tabLabels.size) {
          val left = pad + i * (tabW + tabGap)
          tabRects[i].set(left, tabTop, left + tabW, tabTop + tabH)
          val selected = activeTab == i
          badgePaint.color = if (selected) Color.parseColor("#0A84FF") else Color.argb(42, 255, 255, 255)
          canvas.drawRoundRect(tabRects[i], 11f * d, 11f * d, badgePaint)

          primaryTextPaint.textSize = 9.5f * d
          primaryTextPaint.textAlign = Paint.Align.CENTER
          primaryTextPaint.color = if (selected) Color.WHITE else Color.parseColor("#D1D1D6")
          val label = if (i == 2 && alertCount > 0) "Alerts ($alertCount)" else tabLabels[i]
          canvas.drawText(label, tabRects[i].centerX(), tabRects[i].centerY() + 3.5f * d, primaryTextPaint)
        } else {
          tabRects[i].setEmpty()
        }
      }
      if (activeTab > 3) {
        activeTab = 0
      }

      val contentTop = tabTop + tabH + 8f * d
      when (activeTab) {
        0 -> drawTodayTab(canvas, pad, contentTop, w - pad, contentBottom, d)
        1 -> drawFourteenDayTab(canvas, pad, contentTop, w - pad, contentBottom, d)
        2 -> drawRadarAndAlertsTab(canvas, pad, contentTop, w - pad, contentBottom, d)
        3 -> drawPlacesTab(canvas, pad, contentTop, w - pad, contentBottom, d)
      }
      if (extrasOpen && activeTab == 0) {
        drawExtrasPanel(canvas, pad, contentTop, w - pad, contentBottom, d)
      }
    }
  }

  var bottomY = h - pad
  if (hasSportsStrip) {
    val stripH = 26f * d
    sports.drawStrip(canvas, RectF(pad, bottomY - stripH, w - pad, bottomY))
    bottomY -= stripH + 6f * d
  }
  if (hasMedia) {
    drawCompactExpandedMediaStrip(canvas, pad, bottomY - 30f * d, w - pad, bottomY, d)
  }
}

internal fun AnimatedNotchWeatherView.isSunriseGoldenHour(): Boolean {
  val condLower = weatherCondition.lowercase(Locale.US)
  val summaryLower = snapshot.nowcastSummary.lowercase(Locale.US)
  if (condLower.contains("sunrise") || summaryLower.contains("sunrise")) return true
  if (condLower.contains("sunset") || summaryLower.contains("sunset")) return false
  val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
  return hour in 5..9
}

internal fun AnimatedNotchWeatherView.drawAnimatedGoldenHourSun(
  canvas: Canvas,
  w: Float,
  h: Float,
  cx: Float,
  radius: Float,
  d: Float
) {
  val isSunrise = isSunriseGoldenHour()
  val timeSec = SystemClock.uptimeMillis() / 1000.0
  val wave = (0.5 - 0.5 * cos(timeSec * (2.0 * PI / 12.0))).toFloat()
  val travelAmp = max(6f * d, h * 0.24f)
  val cy = if (isSunrise) {
    h * 0.72f - wave * travelAmp
  } else {
    h * 0.36f + wave * travelAmp
  }

  particlePaint.shader = LinearGradient(
    0f,
    h * 0.42f,
    0f,
    h,
    intArrayOf(
      Color.TRANSPARENT,
      Color.argb(105, 255, 152, 56),
      Color.argb(165, 255, 94, 62)
    ),
    null,
    Shader.TileMode.CLAMP
  )
  canvas.drawRect(0f, h * 0.42f, w, h, particlePaint)
  particlePaint.shader = null

  val glowR = radius * 2.4f
  particlePaint.shader = RadialGradient(
    cx,
    cy,
    glowR,
    intArrayOf(
      Color.argb(185, 255, 212, 96),
      Color.argb(90, 255, 122, 48),
      Color.TRANSPARENT
    ),
    floatArrayOf(0.12f, 0.58f, 1f),
    Shader.TileMode.CLAMP
  )
  canvas.drawCircle(cx, cy, glowR, particlePaint)
  particlePaint.shader = null

  particlePaint.shader = RadialGradient(
    cx - radius * 0.22f,
    cy - radius * 0.22f,
    radius * 1.15f,
    intArrayOf(
      Color.rgb(255, 250, 204),
      Color.rgb(255, 178, 44),
      Color.rgb(245, 86, 38)
    ),
    floatArrayOf(0f, 0.65f, 1f),
    Shader.TileMode.CLAMP
  )
  canvas.drawCircle(cx, cy, radius, particlePaint)
  particlePaint.shader = null

  borderPaint.style = Paint.Style.STROKE
  borderPaint.strokeWidth = max(1f * d, radius * 0.05f)
  borderPaint.color = Color.argb(155, 255, 236, 168)
  canvas.drawCircle(cx, cy, radius - borderPaint.strokeWidth * 0.5f, borderPaint)
}

internal fun AnimatedNotchWeatherView.drawAlwaysSunWithPeriodicGlow(
  canvas: Canvas,
  cx: Float,
  cy: Float,
  radius: Float,
  d: Float
) {
  val timeSec = SystemClock.uptimeMillis() / 1000.0
  val cyclePos = ((timeSec % 10.0) / 10.0).toFloat()
  val rayStrength = if (cyclePos < 0.48f) {
    sin((cyclePos / 0.48f) * PI).toFloat().coerceIn(0f, 1f)
  } else {
    0f
  }
  val spinDeg = (timeSec * 48.0).toFloat() % 360f

  val baseHaloR = radius * 1.75f
  particlePaint.shader = RadialGradient(
    cx,
    cy,
    baseHaloR,
    intArrayOf(
      Color.argb(95, 255, 224, 110),
      Color.argb(35, 255, 180, 50),
      Color.TRANSPARENT
    ),
    floatArrayOf(0.25f, 0.72f, 1f),
    Shader.TileMode.CLAMP
  )
  canvas.drawCircle(cx, cy, baseHaloR, particlePaint)
  particlePaint.shader = null

  if (rayStrength > 0.015f) {
    canvas.save()
    canvas.rotate(spinDeg, cx, cy)

    val auraR = radius * (2.15f + 0.22f * rayStrength)
    particlePaint.shader = RadialGradient(
      cx,
      cy,
      auraR,
      intArrayOf(
        Color.argb((155 * rayStrength).toInt().coerceIn(0, 255), 255, 230, 114),
        Color.argb((70 * rayStrength).toInt().coerceIn(0, 255), 255, 172, 42),
        Color.TRANSPARENT
      ),
      floatArrayOf(0.18f, 0.62f, 1f),
      Shader.TileMode.CLAMP
    )
    canvas.drawCircle(cx, cy, auraR, particlePaint)
    particlePaint.shader = null

    particlePaint.style = Paint.Style.STROKE
    particlePaint.strokeCap = Paint.Cap.ROUND
    particlePaint.strokeWidth = max(1.3f * d, radius * 0.13f)
    val rays = 8
    val rStart = radius * 1.24f
    val rEnd = radius * (1.60f + 0.16f * rayStrength)
    particlePaint.color = Color.argb((200 * rayStrength).toInt().coerceIn(0, 255), 255, 242, 156)
    for (i in 0 until rays) {
      val a = (i * (2.0 * PI / rays)).toFloat()
      canvas.drawLine(
        cx + cos(a) * rStart,
        cy + sin(a) * rStart,
        cx + cos(a) * rEnd,
        cy + sin(a) * rEnd,
        particlePaint
      )
    }
    particlePaint.style = Paint.Style.FILL
    canvas.restore()
  }

  // A soft corona around the disc, then the disc with a bright centre and a warm edge, as the sun looks in a clear sky.
  particlePaint.shader = RadialGradient(
    cx,
    cy,
    maxOf(radius * 1.45f, 1f),
    intArrayOf(Color.argb(150, 255, 240, 170), Color.argb(0, 255, 240, 170)),
    floatArrayOf(0.55f, 1f),
    Shader.TileMode.CLAMP
  )
  canvas.drawCircle(cx, cy, radius * 1.45f, particlePaint)
  particlePaint.shader = RadialGradient(
    cx - radius * 0.22f,
    cy - radius * 0.22f,
    maxOf(radius * 1.2f, 1f),
    intArrayOf(Color.rgb(255, 255, 248), Color.rgb(255, 236, 140), Color.rgb(255, 178, 40), Color.rgb(255, 120, 20)),
    floatArrayOf(0f, 0.50f, 0.85f, 1f),
    Shader.TileMode.CLAMP
  )
  canvas.drawCircle(cx, cy, radius, particlePaint)
  particlePaint.shader = null

  particlePaint.color = Color.argb(125, 255, 255, 246)
  canvas.drawCircle(cx - radius * 0.30f, cy - radius * 0.30f, radius * 0.23f, particlePaint)

  borderPaint.style = Paint.Style.STROKE
  borderPaint.strokeWidth = max(1.1f * d, radius * 0.055f)
  borderPaint.color = Color.argb(175, 255, 250, 218)
  canvas.drawCircle(cx, cy, radius - borderPaint.strokeWidth * 0.5f, borderPaint)
}

internal fun AnimatedNotchWeatherView.drawRealisticMoon(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
  val age = snapshot.lunarAgeDays.coerceIn(0.0, 29.530588853)
  val frac = (age / 29.530588853).toFloat().coerceIn(0.08f, 0.92f)
  val isWaxing = frac <= 0.5f

  val slowTimeSec = SystemClock.uptimeMillis() / 1000.0
  val slowWave = (0.5 + 0.5 * sin(slowTimeSec * (2.0 * PI / 6.5))).toFloat()

  // The disc, and its sunlit part. The curved edge between the lit and the unlit part is the phase arc.
  val disc = Path().apply { addCircle(cx, cy, radius, Path.Direction.CW) }
  val cosPhase = cos(2.0 * PI * frac).toFloat()
  val terminatorHalfWidth = radius * kotlin.math.abs(cosPhase)
  val terminator = Path().apply {
    addOval(RectF(cx - terminatorHalfWidth, cy - radius, cx + terminatorHalfWidth, cy + radius), Path.Direction.CW)
  }
  val rightHalf = Path().apply { addRect(cx, cy - radius * 2f, cx + radius * 2f, cy + radius * 2f, Path.Direction.CW) }
  val leftHalf = Path().apply { addRect(cx - radius * 2f, cy - radius * 2f, cx, cy + radius * 2f, Path.Direction.CW) }
  val litHalf = if (isWaxing) rightHalf else leftHalf
  val darkHalf = if (isWaxing) leftHalf else rightHalf
  val unlit = Path()
  if (cosPhase >= 0f) {
    // Crescent and quarter phases: the dark half, plus the part of the terminator that lies on the lit half.
    val terminatorOnLit = Path()
    terminatorOnLit.op(terminator, litHalf, Path.Op.INTERSECT)
    unlit.op(darkHalf, terminatorOnLit, Path.Op.UNION)
  } else {
    // Gibbous phases: the dark half, without the part that the terminator ellipse covers.
    unlit.op(darkHalf, terminator, Path.Op.DIFFERENCE)
  }
  val lit = Path()
  lit.op(disc, unlit, Path.Op.DIFFERENCE)
  val litCx = cx + (if (isWaxing) 1f else -1f) * radius * 0.3f

  // Soft halo that sits mostly on the sunlit side, so the dark side does not glow like the lit side.
  particlePaint.shader = RadialGradient(
    litCx,
    cy,
    radius * 1.8f,
    intArrayOf(Color.argb(64, 224, 238, 255), Color.argb(20, 170, 196, 238), Color.TRANSPARENT),
    floatArrayOf(0f, 0.55f, 1f),
    Shader.TileMode.CLAMP
  )
  canvas.drawCircle(litCx, cy, radius * 1.8f, particlePaint)
  particlePaint.shader = null

  val discSave = canvas.save()
  canvas.clipPath(disc)

  // Dark side: a grey radial gradient, like the unlit surface of the real moon.
  particlePaint.shader = RadialGradient(
    cx - radius * 0.2f,
    cy - radius * 0.25f,
    radius * 1.45f,
    intArrayOf(Color.rgb(104, 111, 124), Color.rgb(62, 68, 80), Color.rgb(36, 40, 50)),
    floatArrayOf(0f, 0.6f, 1f),
    Shader.TileMode.CLAMP
  )
  canvas.drawCircle(cx, cy, radius, particlePaint)
  particlePaint.shader = null

  // Sunlit side: the moon surface. It is a real photo when one is added as moon_photo, otherwise the built texture
  // (plains, highlands and craters). A soft cream shine breathes slowly over it.
  val litSave = canvas.save()
  canvas.clipPath(lit)
  NotchSkyTextures.drawBitmap(canvas, NotchSkyTextures.moonSurface(context), RectF(cx - radius, cy - radius, cx + radius, cy + radius), 255)
  val shineAlpha = (30f + 24f * slowWave).toInt().coerceIn(0, 255)
  particlePaint.shader = RadialGradient(
    litCx + radius * 0.1f,
    cy - radius * 0.2f,
    radius * 1.25f,
    intArrayOf(Color.argb(shineAlpha, 255, 253, 242), Color.argb(0, 255, 253, 242)),
    floatArrayOf(0f, 1f),
    Shader.TileMode.CLAMP
  )
  canvas.drawCircle(cx, cy, radius, particlePaint)
  particlePaint.shader = null
  canvas.restoreToCount(litSave)

  // Phase arc: a bright edge along the curve where the light ends.
  borderPaint.style = Paint.Style.STROKE
  borderPaint.strokeWidth = (radius * 0.05f).coerceAtLeast(1f)
  borderPaint.color = Color.argb(190, 255, 255, 255)
  canvas.drawPath(lit, borderPaint)

  // Rim of the dark side: a grey edge, so it does not look like the bright edge.
  val rimSave = canvas.save()
  canvas.clipPath(unlit)
  borderPaint.color = Color.argb(110, 150, 158, 172)
  canvas.drawCircle(cx, cy, radius - borderPaint.strokeWidth * 0.5f, borderPaint)
  canvas.restoreToCount(rimSave)

  canvas.restoreToCount(discSave)
}

internal fun AnimatedNotchWeatherView.drawTodayTab(
  canvas: Canvas,
  left: Float,
  top: Float,
  right: Float,
  bottom: Float,
  d: Float
) {
  val condLabel = formatConditionTitle(weatherCondition)
  val mainTemp = formatTempWithUnit(snapshot.tempC)

  primaryTextPaint.textSize = 26f * d
  primaryTextPaint.textAlign = Paint.Align.LEFT
  primaryTextPaint.color = Color.WHITE
  drawReadableText(canvas, mainTemp, left, top + 24f * d, primaryTextPaint)

  val tempW = primaryTextPaint.measureText(mainTemp)
  primaryTextPaint.textSize = 12.5f * d
  drawReadableText(canvas, condLabel, left + tempW + 10f * d, top + 13f * d, primaryTextPaint)

  secondaryTextPaint.textSize = 10.5f * d
  secondaryTextPaint.textAlign = Paint.Align.LEFT
  secondaryTextPaint.color = Color.parseColor("#E2E8F0")
  val hiLo = "H:${formatTemp(snapshot.highC)} L:${formatTemp(snapshot.lowC)} • Feels ${formatTemp(snapshot.feelsLikeC)}"
  val infoPrefs = context.getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
  val infoRoom = (right - (left + tempW + 10f * d)) - 30f * d
  var infoLine = hiLo
  val rainNow = rainEventNow()
  if (rainNow != null) {
    val withRain = "$infoLine • ${rainHintText(rainNow)}"
    if (secondaryTextPaint.measureText(withRain) <= infoRoom) infoLine = withRain
  }
  if (isNightModeActive() && infoPrefs.getBoolean("show_moon_expanded", true)) {
    val withMoon = "$infoLine • ${moonAgeShort()}"
    if (secondaryTextPaint.measureText(withMoon) <= infoRoom) infoLine = withMoon
  }
  if (infoPrefs.getBoolean("show_aqi_expanded", true)) {
    val withAqi = "$infoLine • AQI ${snapshot.aqiUs}"
    if (secondaryTextPaint.measureText(withAqi) <= infoRoom) infoLine = withAqi
  }
  drawReadableText(canvas, infoLine, left + tempW + 10f * d, top + 26f * d, secondaryTextPaint)
  drawExtrasDots(canvas, right - 10f * d, top + 10f * d, d)

  val metricsTop = top + 34f * d
  val metricsH = 26f * d
  cardRect.set(left, metricsTop, right, metricsTop + metricsH)
  badgePaint.color = Color.argb(46, 15, 22, 38)
  canvas.drawRoundRect(cardRect, 12f * d, 12f * d, badgePaint)

  val mItems = arrayOf(
    "Press ${snapshot.pressureHpa.toInt()}hPa",
    "Dew ${formatTemp(snapshot.dewPointC)}",
    "Vis ${String.format(Locale.US, "%.1f", snapshot.visibilityKm)}km",
    "Gust ${snapshot.windGustKmh.toInt()}km/h"
  )
  val mColW = cardRect.width() / 4f
  for (i in mItems.indices) {
    val cx = cardRect.left + mColW * (i + 0.5f)
    primaryTextPaint.textSize = 9.2f * d
    primaryTextPaint.textAlign = Paint.Align.CENTER
    primaryTextPaint.color = Color.WHITE
    canvas.drawText(mItems[i], cx, cardRect.centerY() + 3.2f * d, primaryTextPaint)
  }

  // A banner appears only when rain, snow or a thunderstorm is expected. A tap on it moves it to the Alerts tab.
  val bannerOn = WeatherPeriodSummary.hasBanner(context, snapshot.hourly)
  val summaryH = if (bannerOn) 18f * d else 0f
  val summaryTop = metricsTop + metricsH + 5f * d
  if (bannerOn) {
    WeatherPeriodSummary.draw(context, canvas, left, summaryTop, right, summaryH, snapshot.hourly, d)
  } else {
    WeatherPeriodSummary.clearBanner()
  }
  val hourlyTop = if (bannerOn) summaryTop + summaryH + 6f * d else metricsTop + metricsH + 7f * d
  val hourlyH = (bottom - hourlyTop).coerceAtLeast(36f * d)
  // The cards show six hours; the forecast keeps more so that the summary can look ahead to tonight.
  val slots = snapshot.hourly.take(6)
  if (slots.isNotEmpty()) {
    val gap = 4f * d
    val cardW = ((right - left) - gap * (slots.size - 1)) / slots.size
    val hazards = detectRealHazards()
    val activeHazard = hazards.firstOrNull()
    for (i in slots.indices) {
      val slot = slots[i]
      val cLeft = left + i * (cardW + gap)
      cardRect.set(cLeft, hourlyTop, cLeft + cardW, hourlyTop + hourlyH)
      badgePaint.color = if (i == 0) Color.argb(72, 10, 132, 255) else Color.argb(42, 15, 22, 38)
      canvas.drawRoundRect(cardRect, 11f * d, 11f * d, badgePaint)

      secondaryTextPaint.textSize = 8.8f * d
      secondaryTextPaint.textAlign = Paint.Align.CENTER
      secondaryTextPaint.color = Color.parseColor("#CBD5E1")
      canvas.drawText(slot.hourLabel, cardRect.centerX(), cardRect.top + 10.5f * d, secondaryTextPaint)

      primaryTextPaint.textSize = 11f * d
      primaryTextPaint.textAlign = Paint.Align.CENTER
      primaryTextPaint.color = Color.WHITE
      canvas.drawText(formatTemp(slot.tempC), cardRect.centerX(), cardRect.centerY() + 4f * d, primaryTextPaint)

      val slotChance = (snapshot.precipChance + i * 3).coerceIn(0, 100)
      val slotTag = when {
        activeHazard != null && i == 0 -> "${activeHazard.code} $slotChance%"
        slotChance >= 20 -> "${formatConditionShort(weatherCondition).take(3)} $slotChance%"
        else -> "$slotChance%"
      }
      secondaryTextPaint.textSize = 7.8f * d
      secondaryTextPaint.textAlign = Paint.Align.CENTER
      secondaryTextPaint.color = activeHazard?.color ?: Color.parseColor("#93C5FD")
      canvas.drawText(ellipsizeText(slotTag, secondaryTextPaint, cardW - 4f * d), cardRect.centerX(), cardRect.bottom - 5f * d, secondaryTextPaint)
    }
  }
}

internal fun AnimatedNotchWeatherView.drawSingleCloudPuff(
  canvas: Canvas,
  cx: Float,
  cy: Float,
  cr: Float,
  baseColor: Int,
  highlightColor: Int,
  shadowColor: Int
) {
  // A soft shadow under the cloud: a flat oval that fades out at its edges, so there is no hard-edged bar under it.
  val shadowAlpha = (Color.alpha(shadowColor) * 0.40f).toInt().coerceIn(0, 150)
  val shadowCy = cy + cr * 0.40f
  particlePaint.style = Paint.Style.FILL
  particlePaint.shader = RadialGradient(
    cx,
    shadowCy,
    maxOf(cr * 1.0f, 1f),
    intArrayOf(
      Color.argb(shadowAlpha, Color.red(shadowColor), Color.green(shadowColor), Color.blue(shadowColor)),
      Color.argb(0, Color.red(shadowColor), Color.green(shadowColor), Color.blue(shadowColor))
    ),
    floatArrayOf(0f, 1f),
    Shader.TileMode.CLAMP
  )
  canvas.save()
  canvas.scale(1.55f, 0.5f, cx, shadowCy)
  canvas.drawCircle(cx, shadowCy, cr * 1.0f, particlePaint)
  canvas.restore()
  particlePaint.shader = null

  // The cloud is a soft, shaded sprite: a lighter top, a greyer base and a ragged edge, so it does not look like
  // five circles. The sprite is built once for each colour set and then drawn at the size of the puff.
  val sprite = NotchSkyTextures.cloudSprite(baseColor, highlightColor, shadowColor, kotlin.math.abs(cx * 0.013f).toInt() % 3)
  NotchSkyTextures.drawBitmap(canvas, sprite, RectF(cx - cr * 1.5f, cy - cr * 1.0f, cx + cr * 1.5f, cy + cr * 0.8f), Color.alpha(baseColor))
}

// The colours of the clouds, as base, highlight and shadow. In the day they are white whatever the weather is, so a rainy
// day is not made dark. At sunrise and sunset they are warm white. At night they are the slate blue that clouds have in the
// dark, lit a little from above by the moon.
internal fun AnimatedNotchWeatherView.cloudColors(isNight: Boolean, isGolden: Boolean): IntArray {
  return when {
    isNight -> intArrayOf(Color.rgb(62, 76, 102), Color.rgb(122, 140, 170), Color.rgb(30, 40, 62))
    isGolden -> intArrayOf(Color.rgb(250, 236, 220), Color.rgb(255, 252, 246), Color.rgb(222, 184, 160))
    else -> intArrayOf(Color.rgb(236, 241, 248), Color.rgb(255, 255, 255), Color.rgb(186, 198, 216))
  }
}

internal fun AnimatedNotchWeatherView.drawRichCloudBank(
  canvas: Canvas,
  w: Float,
  h: Float,
  d: Float,
  baseColor: Int,
  highlightColor: Int,
  shadowColor: Int,
  layerCount: Int,
  speedFactor: Float,
  yOffsetRatio: Float = 0f,
  scaleMult: Float = 1.0f
) {
  val rBase = min(w, h) * 0.16f * scaleMult
  val timeSec = (SystemClock.uptimeMillis() / 1000.0).toFloat()
  val count = max(1, layerCount)
  val margin = rBase * 2.4f
  val cycleSpan = max(1f, w + margin * 2f)

  for (idx in 0 until count) {
    val spacing = (idx.toFloat() / count) * cycleSpan
    // The clouds drift slowly, a little more than a third slower than before, so the sky looks calm.
    val driftPx = timeSec * (8.5f * d) * speedFactor
    val wrappedPos = ((spacing + driftPx) % cycleSpan + cycleSpan) % cycleSpan
    val cx = wrappedPos - margin

    val baseYFrac = when (idx % 3) {
      0 -> 0.28f
      1 -> 0.56f
      else -> 0.41f
    }
    val cy = h * (baseYFrac + yOffsetRatio) + sin(timeSec * 1.25f + idx * 1.3f) * (1.8f * d)
    val cr = rBase * (if (idx % 2 == 0) 1.04f else 0.88f)

    drawSingleCloudPuff(canvas, cx, cy, cr, baseColor, highlightColor, shadowColor)
  }
}

internal fun AnimatedNotchWeatherView.drawPartlyCloudyForeground(
  canvas: Canvas,
  w: Float,
  h: Float,
  d: Float,
  celestialX: Float,
  celestialY: Float,
  celestialR: Float,
  isNight: Boolean
) {
  val timeSec = (SystemClock.uptimeMillis() / 1000.0).toFloat()
  val cloud = cloudColors(isNight, isGoldenHourVisual())
  val baseColor = cloud[0]
  val highlightColor = cloud[1]
  val shadowColor = cloud[2]

  val extraCount = 4
  val smallR = max(7.5f * d, celestialR * 0.48f)
  val margin = smallR * 2.4f
  val cycleSpan = max(1f, w + margin * 2f)
  for (i in 0 until extraCount) {
    val spacing = (i.toFloat() / extraCount) * cycleSpan
    val wrapped = ((spacing + timeSec * (11f * d)) % cycleSpan + cycleSpan) % cycleSpan
    val ex = wrapped - margin
    val ey = h * (if (i % 2 == 0) 0.28f else 0.68f) + sin(timeSec * 1.2f + i) * (1.4f * d)
    drawSingleCloudPuff(canvas, ex, ey, smallR, baseColor, highlightColor, shadowColor)
  }

  val upperX = celestialX + celestialR * 0.38f + sin(timeSec * 1.2f) * (2.0f * d)
  val upperY = celestialY - celestialR * 0.44f
  drawSingleCloudPuff(canvas, upperX, upperY, smallR * 0.96f, baseColor, highlightColor, shadowColor)

  val lowerX = celestialX + celestialR * 0.50f + cos(timeSec * 1.1f) * (2.0f * d)
  val lowerY = celestialY + celestialR * 0.46f
  drawSingleCloudPuff(canvas, lowerX, lowerY, smallR * 1.0f, baseColor, highlightColor, shadowColor)
}

/**
 * Moderate Rain / Drizzle:
 * Clean iOS/Pixel style falling rain streaks with soft water sheen.
 */
internal fun AnimatedNotchWeatherView.drawModerateRain(
  canvas: Canvas,
  w: Float,
  h: Float,
  d: Float
) {
  val timeSec = (SystemClock.uptimeMillis() / 1000.0).toFloat()
  val dropCount = 22
  val streakLen = 8.5f * d
  val windAngleX = 1.6f * d
  val fallSpeed = 1.0f

  particlePaint.style = Paint.Style.STROKE
  particlePaint.strokeCap = Paint.Cap.ROUND

  for (i in 0 until dropCount) {
    val seedA = ((i * 79 + 23) % 100) / 100f
    val seedB = ((i * 149 + 37) % 100) / 100f
    val depth = (0.42f + 0.58f * seedB)

    val rawY = ((seedA + timeSec * fallSpeed * (0.72f + 0.55f * depth)) % 1.18f + 1.18f) % 1.18f - 0.12f
    val y1 = rawY * h
    val baseX = ((i.toFloat() / dropCount) + seedB * 0.05f) % 1.0f
    val x1 = baseX * w + sin(timeSec * 1.2f + i * 0.7f) * (1.6f * d)

    val len = streakLen * (0.68f + 0.50f * depth)
    val dx = windAngleX * (0.75f + 0.35f * depth)
    val dy = len
    val x2 = x1 + dx
    val y2 = y1 + dy

    val alpha = (175f * (0.52f + 0.48f * depth)).toInt().coerceIn(40, 240)
    val width = (1.25f * (0.70f + 0.42f * depth)) * d

    particlePaint.strokeWidth = width * 2.0f
    particlePaint.color = Color.argb((alpha * 0.22f).toInt().coerceIn(8, 75), 150, 222, 255)
    canvas.drawLine(x1, y1, x2, y2, particlePaint)

    particlePaint.shader = LinearGradient(
      x1,
      y1,
      x2,
      y2,
      intArrayOf(
        Color.argb((alpha * 0.35f).toInt().coerceIn(10, 120), 175, 232, 255),
        Color.argb(alpha, 215, 245, 255)
      ),
      null,
      Shader.TileMode.CLAMP
    )
    particlePaint.strokeWidth = width
    canvas.drawLine(x1, y1, x2, y2, particlePaint)
    particlePaint.shader = null
  }
  particlePaint.style = Paint.Style.FILL
}

/**
 * Rain (#12 Glass Pane Raindrops + #3 Bottom Splash Ripples):
 * - Falling streaks in background
 * - Realistic glass pane water droplets & thin sliding water trickles on the notch glass
 * - Concentric bottom splash ripples along the bottom edge
 */
internal fun AnimatedNotchWeatherView.drawGlassPaneRainWithRipples(
  canvas: Canvas,
  w: Float,
  h: Float,
  d: Float
) {
  val timeSec = (SystemClock.uptimeMillis() / 1000.0).toFloat()

  // 1) Background rain streaks + #3 Bottom Splash Ripples
  val streakCount = 26
  val streakLen = 12.5f * d
  val windAngleX = 2.8f * d
  val fallSpeed = 1.45f

  for (i in 0 until streakCount) {
    val seedA = ((i * 73 + 19) % 100) / 100f
    val seedB = ((i * 137 + 31) % 100) / 100f
    val depth = (0.45f + 0.55f * seedB)

    val rawY = ((seedA + timeSec * fallSpeed * (0.75f + 0.50f * depth)) % 1.16f + 1.16f) % 1.16f - 0.10f
    val y1 = rawY * h
    val baseX = ((i.toFloat() / streakCount) + seedB * 0.04f) % 1.0f
    val x1 = baseX * w + sin(timeSec * 1.1f + i * 0.6f) * (1.4f * d)

    val len = streakLen * (0.70f + 0.45f * depth)
    val x2 = x1 + windAngleX * (0.75f + 0.30f * depth)
    val y2 = y1 + len

    val alpha = (185f * (0.50f + 0.50f * depth)).toInt().coerceIn(35, 225)
    particlePaint.style = Paint.Style.STROKE
    particlePaint.strokeCap = Paint.Cap.ROUND
    particlePaint.strokeWidth = (1.35f * (0.70f + 0.40f * depth)) * d
    particlePaint.shader = LinearGradient(
      x1,
      y1,
      x2,
      y2,
      intArrayOf(Color.TRANSPARENT, Color.argb(alpha, 195, 236, 255)),
      null,
      Shader.TileMode.CLAMP
    )
    canvas.drawLine(x1, y1, x2, y2, particlePaint)
    particlePaint.shader = null

    // #3 Concentric Bottom Splash Ripples
    if (rawY > 0.82f && depth > 0.52f) {
      val sp = ((rawY - 0.82f) / 0.24f).coerceIn(0f, 1f)
      val baseRippleY = h - 2.4f * d
      val r1 = (2.2f + sp * 6.5f) * d
      val r2 = (1.0f + sp * 3.8f) * d
      val ripAlpha = ((1f - sp) * 195f).toInt().coerceIn(0, 215)

      particlePaint.style = Paint.Style.STROKE
      particlePaint.strokeWidth = 1.05f * d
      particlePaint.color = Color.argb(ripAlpha, 215, 246, 255)
      canvas.drawOval(
        RectF(x2 - r1, baseRippleY - r1 * 0.32f, x2 + r1, baseRippleY + r1 * 0.32f),
        particlePaint
      )

      if (sp > 0.25f) {
        particlePaint.strokeWidth = 0.85f * d
        particlePaint.color = Color.argb((ripAlpha * 0.7f).toInt().coerceIn(0, 180), 240, 252, 255)
        canvas.drawOval(
          RectF(x2 - r2, baseRippleY - r2 * 0.32f, x2 + r2, baseRippleY + r2 * 0.32f),
          particlePaint
        )
      }
    }
  }

  // 2) #12 Glass Pane Raindrops & Sliding Water Trickles on Notch Surface
  val glassDropCount = 16
  for (g in 0 until glassDropCount) {
    val gxSeed = ((g * 97 + 11) % 100) / 100f
    val gySeed = ((g * 163 + 43) % 100) / 100f
    val isSliding = (g % 3 == 0)

    val dropX = (0.06f + gxSeed * 0.88f) * w + (if (isSliding) sin(timeSec * 2.2f + g) * (1.2f * d) else 0f)
    val dropY = if (isSliding) {
      // Intermittent glass-pane trickle motion
      val rawSlide = (gySeed + timeSec * 0.22f + sin(timeSec * 1.8f + g) * 0.04f) % 1.08f
      rawSlide * h
    } else {
      (0.14f + gySeed * 0.72f) * h
    }

    val pulse = 0.88f + 0.12f * sin(timeSec * 1.6f + g * 1.4f)
    val rx = (if (isSliding) 2.2f else (1.7f + (g % 3) * 0.55f)) * d * pulse
    val ry = rx * (if (isSliding) 1.38f else 1.15f)

    // Thin wet trickle trail above sliding glass drops
    if (isSliding && dropY > 6f * d) {
      val trailLen = (14f + (g % 4) * 5f) * d
      val trailTop = max(0f, dropY - trailLen)
      particlePaint.style = Paint.Style.STROKE
      particlePaint.strokeCap = Paint.Cap.ROUND
      particlePaint.strokeWidth = rx * 0.65f
      particlePaint.shader = LinearGradient(
        dropX,
        trailTop,
        dropX,
        dropY,
        intArrayOf(Color.TRANSPARENT, Color.argb(95, 195, 235, 255)),
        null,
        Shader.TileMode.CLAMP
      )
      canvas.drawLine(dropX, trailTop, dropX, dropY, particlePaint)
      particlePaint.shader = null
    }

    // Subtle dark refraction rim under droplet
    particlePaint.style = Paint.Style.FILL
    particlePaint.color = Color.argb(85, 8, 22, 42)
    canvas.drawOval(
      RectF(dropX - rx * 1.05f, dropY - ry * 0.85f + 0.8f * d, dropX + rx * 1.05f, dropY + ry * 1.12f + 0.8f * d),
      particlePaint
    )

    // Translucent glass water droplet body
    particlePaint.shader = RadialGradient(
      dropX - rx * 0.25f,
      dropY - ry * 0.25f,
      max(rx, ry) * 1.25f,
      intArrayOf(
        Color.argb(175, 235, 250, 255),
        Color.argb(95, 165, 220, 250),
        Color.argb(145, 210, 242, 255)
      ),
      floatArrayOf(0f, 0.65f, 1f),
      Shader.TileMode.CLAMP
    )
    canvas.drawOval(RectF(dropX - rx, dropY - ry, dropX + rx, dropY + ry), particlePaint)
    particlePaint.shader = null

    // Crisp specular highlight dot on glass droplet
    particlePaint.color = Color.argb(225, 255, 255, 255)
    canvas.drawCircle(dropX - rx * 0.32f, dropY - ry * 0.30f, rx * 0.30f, particlePaint)
  }
}

/**
 * #11 Stormy Lightning Effect:
 * Multi-segment forked lightning bolt with outer cyan-blue electric glow, bright white core,
 * and secondary branch bolts matching the reference image.
 */
internal fun AnimatedNotchWeatherView.drawStormyLightningEffect(
  canvas: Canvas,
  w: Float,
  h: Float,
  d: Float
) {
  val timeSec = SystemClock.uptimeMillis() / 1000.0
  val cycle = (timeSec % 3.6).toFloat()
  val autoFlash = when {
    cycle < 0.14f -> sin((cycle / 0.14f) * PI).toFloat()
    cycle in 0.22f..0.34f -> sin(((cycle - 0.22f) / 0.12f) * PI).toFloat() * 0.78f
    else -> 0f
  }
  val intensity = max(lightningAlpha, autoFlash).coerceIn(0f, 1f)
  if (intensity <= 0.03f) return

  // Atmospheric cloud illumination flash
  particlePaint.style = Paint.Style.FILL
  particlePaint.color = Color.argb((intensity * 85f).toInt().coerceIn(0, 140), 185, 224, 255)
  canvas.drawRect(0f, 0f, w, h, particlePaint)

  // Deterministic jagged bolt coordinates across notch
  val startX = w * 0.68f
  val mainBolt = Path().apply {
    moveTo(startX, h * 0.06f)
    lineTo(startX - 7f * d, h * 0.28f)
    lineTo(startX + 3f * d, h * 0.44f)
    lineTo(startX - 11f * d, h * 0.68f)
    lineTo(startX - 4f * d, h * 0.80f)
    lineTo(startX - 16f * d, h * 0.96f)
  }

  val branchA = Path().apply {
    moveTo(startX - 7f * d, h * 0.28f)
    lineTo(startX - 22f * d, h * 0.46f)
    lineTo(startX - 18f * d, h * 0.60f)
  }

  val branchB = Path().apply {
    moveTo(startX - 11f * d, h * 0.68f)
    lineTo(startX + 4f * d, h * 0.82f)
    lineTo(startX + 1f * d, h * 0.94f)
  }

  // Secondary smaller left bolt
  val leftX = w * 0.36f
  val secondaryBolt = Path().apply {
    moveTo(leftX, h * 0.10f)
    lineTo(leftX - 5f * d, h * 0.32f)
    lineTo(leftX + 2f * d, h * 0.48f)
    lineTo(leftX - 6f * d, h * 0.66f)
  }

  particlePaint.style = Paint.Style.STROKE
  particlePaint.strokeCap = Paint.Cap.ROUND
  particlePaint.strokeJoin = Paint.Join.ROUND

  // Outer electric blue glow
  particlePaint.strokeWidth = 4.6f * d
  particlePaint.color = Color.argb((intensity * 135f).toInt().coerceIn(0, 210), 115, 195, 255)
  canvas.drawPath(mainBolt, particlePaint)

  particlePaint.strokeWidth = 3.0f * d
  particlePaint.color = Color.argb((intensity * 105f).toInt().coerceIn(0, 180), 115, 195, 255)
  canvas.drawPath(branchA, particlePaint)
  canvas.drawPath(branchB, particlePaint)
  canvas.drawPath(secondaryBolt, particlePaint)

  // Bright white-blue core
  particlePaint.strokeWidth = 1.85f * d
  particlePaint.color = Color.argb((intensity * 255f).toInt().coerceIn(0, 255), 245, 252, 255)
  canvas.drawPath(mainBolt, particlePaint)

  particlePaint.strokeWidth = 1.15f * d
  particlePaint.color = Color.argb((intensity * 225f).toInt().coerceIn(0, 255), 232, 248, 255)
  canvas.drawPath(branchA, particlePaint)
  canvas.drawPath(branchB, particlePaint)
  canvas.drawPath(secondaryBolt, particlePaint)

  // Bright cloud burst origin glow at top of bolt
  particlePaint.style = Paint.Style.FILL
  val burstR = 14f * d
  particlePaint.shader = RadialGradient(
    startX,
    h * 0.10f,
    burstR,
    intArrayOf(
      Color.argb((intensity * 235f).toInt().coerceIn(0, 255), 255, 255, 255),
      Color.argb((intensity * 115f).toInt().coerceIn(0, 200), 135, 205, 255),
      Color.TRANSPARENT
    ),
    floatArrayOf(0f, 0.45f, 1f),
    Shader.TileMode.CLAMP
  )
  canvas.drawCircle(startX, h * 0.10f, burstR, particlePaint)
  particlePaint.shader = null
}

internal fun AnimatedNotchWeatherView.drawSnowflakes(
  canvas: Canvas,
  w: Float,
  h: Float,
  d: Float
) {
  val timeSec = (SystemClock.uptimeMillis() / 1000.0).toFloat()
  val flakeCount = 26

  for (i in 0 until flakeCount) {
    val seedA = ((i * 67 + 13) % 100) / 100f
    val seedB = ((i * 131 + 29) % 100) / 100f
    val depth = (0.40f + 0.60f * seedB)

    val rawY = ((seedA + timeSec * 0.36f * (0.65f + 0.65f * depth)) % 1.16f + 1.16f) % 1.16f - 0.08f
    val sy = rawY * h
    val baseX = ((i.toFloat() / flakeCount) + seedB * 0.04f) % 1.0f
    val swayX = sin(timeSec * (1.2f + 0.6f * depth) + i * 1.15f) * (4.5f * d * depth)
    val sx = baseX * w + swayX

    val r = ((2.1f + 2.2f * depth) * d)
    val alpha = (235f * (0.55f + 0.45f * depth)).toInt().coerceIn(60, 255)

    particlePaint.shader = RadialGradient(
      sx,
      sy,
      r * 2.2f,
      intArrayOf(
        Color.argb((alpha * 0.45f).toInt().coerceIn(15, 130), 225, 240, 255),
        Color.TRANSPARENT
      ),
      floatArrayOf(0f, 1f),
      Shader.TileMode.CLAMP
    )
    canvas.drawCircle(sx, sy, r * 2.2f, particlePaint)
    particlePaint.shader = null

    particlePaint.color = Color.argb(alpha, 248, 252, 255)
    canvas.drawCircle(sx, sy, r, particlePaint)
  }
}

internal fun AnimatedNotchWeatherView.drawWeatherLayers(canvas: Canvas, w: Float, h: Float, d: Float) {
  val isNight = isNightModeActive()
  val isGolden = isGoldenHourVisual()
  val cloud = cloudColors(isNight, isGolden)
  val celestialX = w * 0.17f
  val celestialY = h * 0.50f
  val celestialR = min(w, h) * 0.32f

  when {
    isGolden -> drawAnimatedGoldenHourSun(canvas, w, h, celestialX, celestialR * 1.12f, d)
    weatherCondition == "sunny" -> {
      drawAlwaysSunWithPeriodicGlow(canvas, celestialX, celestialY, celestialR * 1.08f, d)
    }
    weatherCondition == "clear" -> {
      if (isNight) {
        drawTwinklingStars(canvas, w, h, dense = false)
        drawRealisticMoon(canvas, celestialX, celestialY, celestialR * 1.12f)
      } else {
        drawAlwaysSunWithPeriodicGlow(canvas, celestialX, celestialY, celestialR * 1.08f, d)
      }
    }
    weatherCondition == "stargazing" -> {
      drawTwinklingStars(canvas, w, h, dense = true)
      drawRealisticMoon(canvas, celestialX, celestialY, celestialR * 1.15f)
    }
    weatherCondition == "partly_cloudy" -> {
      val pCy = celestialY * 0.94f
      val pCr = celestialR * 1.04f
      if (isNight) {
        drawTwinklingStars(canvas, w, h, dense = false)
        drawRealisticMoon(canvas, celestialX, pCy, pCr)
      } else {
        drawAlwaysSunWithPeriodicGlow(canvas, celestialX, pCy, pCr, d)
      }
      drawPartlyCloudyForeground(canvas, w, h, d, celestialX, pCy, pCr, isNight)
    }
    weatherCondition == "night_clear" -> {
      drawTwinklingStars(canvas, w, h, dense = true)
      drawRealisticMoon(canvas, celestialX, celestialY, celestialR * 1.15f)
    }
    weatherCondition == "clouds" || weatherCondition == "grey_sky" -> {
      if (isNight) {
        drawTwinklingStars(canvas, w, h, dense = false)
        drawRealisticMoon(canvas, celestialX, celestialY * 0.86f, celestialR * 0.90f)
      }
      drawRichCloudBank(
        canvas = canvas,
        w = w,
        h = h,
        d = d,
        baseColor = cloud[0],
        highlightColor = cloud[1],
        shadowColor = cloud[2],
        layerCount = 7,
        speedFactor = 1.05f,
        yOffsetRatio = 0.0f,
        scaleMult = 1.14f
      )
    }
    // Rain: #12 Glass Pane Raindrops + #3 Bottom Splash Ripples
    weatherCondition == "rain" -> {
      drawRichCloudBank(
        canvas = canvas,
        w = w,
        h = h,
        d = d,
        baseColor = cloud[0],
        highlightColor = cloud[1],
        shadowColor = cloud[2],
        layerCount = 6,
        speedFactor = 1.15f,
        yOffsetRatio = -0.06f,
        scaleMult = 1.05f
      )
      drawGlassPaneRainWithRipples(canvas, w, h, d)
    }
    // Moderate Rain / Drizzle: Keeps our clean iOS/Pixel rain effect
    weatherCondition == "drizzle" || weatherCondition == "moderate_rain" -> {
      drawRichCloudBank(
        canvas = canvas,
        w = w,
        h = h,
        d = d,
        baseColor = cloud[0],
        highlightColor = cloud[1],
        shadowColor = cloud[2],
        layerCount = 4,
        speedFactor = 0.80f,
        yOffsetRatio = -0.04f,
        scaleMult = 0.96f
      )
      drawModerateRain(canvas, w, h, d)
    }
    // Thunderstorm: #11 Stormy Lightning + Rain & Bottom Splash Ripples
    weatherCondition == "thunder" || weatherCondition == "storm" -> {
      drawRichCloudBank(
        canvas = canvas,
        w = w,
        h = h,
        d = d,
        baseColor = cloud[0],
        highlightColor = cloud[1],
        shadowColor = cloud[2],
        layerCount = 7,
        speedFactor = 1.30f,
        yOffsetRatio = -0.06f,
        scaleMult = 1.10f
      )
      drawGlassPaneRainWithRipples(canvas, w, h, d)
      drawStormyLightningEffect(canvas, w, h, d)
    }
    weatherCondition == "snow" -> {
      drawSnowflakes(canvas, w, h, d)
    }
    weatherCondition == "hail" -> {
      drawHailstones(canvas, w, h)
    }
    weatherCondition == "mist" -> {
      drawMistOrFogLayer(canvas, w, h, d, isDenseFog = false)
    }
    weatherCondition == "fog" -> {
      drawMistOrFogLayer(canvas, w, h, d, isDenseFog = true)
    }
    weatherCondition == "windy" -> {
      drawRichCloudBank(
        canvas = canvas,
        w = w,
        h = h,
        d = d,
        baseColor = cloud[0],
        highlightColor = cloud[1],
        shadowColor = cloud[2],
        layerCount = 4,
        speedFactor = 1.85f,
        yOffsetRatio = 0f,
        scaleMult = 0.95f
      )
      drawWindRibbons(canvas, w, h, d)
    }
    weatherCondition == "dust" -> {
      drawDustSwirls(canvas, w, h)
    }
    weatherCondition == "haze" -> {
      drawHazeVeil(canvas, w, h)
    }
  }
}

// Haze: a thin warm veil of dust in the air. Three soft layers drift slowly at different speeds, the sun shows as a
// faint glow behind them, and the bottom is a little darker. It reads as haze, not as fog.
private val hazeVeilPaint: Paint by lazy { Paint(Paint.ANTI_ALIAS_FLAG) }

internal fun AnimatedNotchWeatherView.drawHazeVeil(canvas: Canvas, w: Float, h: Float) {
  val t = (SystemClock.uptimeMillis() % 120000L) / 1000f
  val paint = hazeVeilPaint
  // Faint sun glow in the upper right.
  paint.shader = RadialGradient(
    w * 0.8f, h * 0.2f, w * 0.6f,
    intArrayOf(Color.argb(26, 235, 240, 246), Color.argb(0, 235, 240, 246)),
    null, Shader.TileMode.CLAMP
  )
  canvas.drawRect(0f, 0f, w, h, paint)
  // Three drifting layers of warm grey dust.
  for (i in 0 until 3) {
    val speed = 0.07f + i * 0.03f
    val phase = t * speed * 2f * PI.toFloat() + i * 2.1f
    val cx = w * (0.5f + 0.38f * sin(phase))
    val cy = h * (0.25f + i * 0.25f)
    val radius = w * (0.55f + 0.1f * i)
    val alpha = 30 - i * 6
    paint.shader = RadialGradient(
      cx, cy, radius,
      intArrayOf(Color.argb(alpha, 205, 212, 222), Color.argb(0, 205, 212, 222)),
      null, Shader.TileMode.CLAMP
    )
    canvas.drawRect(0f, 0f, w, h, paint)
  }
  // A little more depth towards the bottom.
  paint.shader = LinearGradient(
    0f, h * 0.55f, 0f, h,
    intArrayOf(Color.argb(0, 96, 104, 116), Color.argb(34, 96, 104, 116)),
    null, Shader.TileMode.CLAMP
  )
  canvas.drawRect(0f, 0f, w, h, paint)
  paint.shader = null
}

internal fun AnimatedNotchWeatherView.drawCompactExpandedMediaStrip(
  canvas: Canvas,
  left: Float,
  top: Float,
  right: Float,
  bottom: Float,
  d: Float
) {
  cardRect.set(left, top, right, bottom)
  badgePaint.color = Color.argb(56, 255, 255, 255)
  canvas.drawRoundRect(cardRect, 14f * d, 14f * d, badgePaint)

  val btnSize = 22f * d
  val cy = cardRect.centerY()
  nextBtnRect.set(right - btnSize - 6f * d, cy - btnSize / 2f, right - 6f * d, cy + btnSize / 2f)
  playPauseBtnRect.set(nextBtnRect.left - btnSize - 4f * d, cy - btnSize / 2f, nextBtnRect.left - 4f * d, cy + btnSize / 2f)
  prevBtnRect.set(playPauseBtnRect.left - btnSize - 4f * d, cy - btnSize / 2f, playPauseBtnRect.left - 4f * d, cy + btnSize / 2f)
  openAppBtnRect.set(left + 6f * d, cy - btnSize / 2f, left + 6f * d + btnSize, cy + btnSize / 2f)

  drawMediaAppLogo(canvas, openAppBtnRect, d)

  primaryTextPaint.textSize = 10.5f * d
  primaryTextPaint.textAlign = Paint.Align.LEFT
  primaryTextPaint.color = Color.WHITE
  val titleMaxW = (prevBtnRect.left - openAppBtnRect.right - 10f * d).coerceAtLeast(30f * d)
  val titleLabel = if (scrubbing) {
    formatMediaTime((mediaState.durationMs * scrubRatio).toLong()) + " / " + formatMediaTime(mediaState.durationMs)
  } else {
    ellipsizeText(mediaState.title.ifBlank { "Active Media" }, primaryTextPaint, titleMaxW)
  }
  canvas.drawText(titleLabel, openAppBtnRect.right + 6f * d, cy + 3.5f * d, primaryTextPaint)

  primaryTextPaint.textAlign = Paint.Align.CENTER
  canvas.drawText("⏮", prevBtnRect.centerX(), cy + 3.5f * d, primaryTextPaint)
  canvas.drawText(if (mediaState.isPlaying) "⏸" else "▶", playPauseBtnRect.centerX(), cy + 3.5f * d, primaryTextPaint)
  canvas.drawText("⏭", nextBtnRect.centerX(), cy + 3.5f * d, primaryTextPaint)

  val pos = getLiveMediaPositionMs()
  val dur = mediaState.durationMs
  progressBarRect.set(openAppBtnRect.right + 6f * d, bottom - 4f * d, prevBtnRect.left - 6f * d, bottom - 1.5f * d)
  if (dur > 0L && progressBarRect.width() > 16f * d) {
    val ratio = if (scrubbing) scrubRatio else (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
    badgePaint.color = Color.argb(55, 255, 255, 255)
    canvas.drawRoundRect(progressBarRect, 1.5f * d, 1.5f * d, badgePaint)
    badgePaint.color = Color.parseColor("#30D158")
    canvas.drawRoundRect(
      progressBarRect.left,
      progressBarRect.top,
      progressBarRect.left + progressBarRect.width() * ratio,
      progressBarRect.bottom,
      1.5f * d,
      1.5f * d,
      badgePaint
    )
    val knobR = (if (scrubbing) 4.5f else 3.2f) * d
    badgePaint.color = Color.WHITE
    canvas.drawCircle(progressBarRect.left + progressBarRect.width() * ratio, progressBarRect.centerY(), knobR, badgePaint)
  }
}

internal fun AnimatedNotchWeatherView.drawAtmosphericBackdrop(canvas: Canvas, w: Float, h: Float) {
  val isNight = isNightModeActive()
  val isGolden = isGoldenHourVisual()
  val blurFactor = expandProgress.coerceIn(0f, 1f)
  val alphaScale = 1f - (blurFactor * 0.10f)

  fun scaleAlpha(colorInt: Int): Int {
    val a = (Color.alpha(colorInt) * alphaScale).toInt().coerceIn(115, 255)
    return Color.argb(a, Color.red(colorInt), Color.green(colorInt), Color.blue(colorInt))
  }

  val rawColors = notchThemeColors(notchThemeIndex) ?: when {
    isGolden -> intArrayOf(
      Color.parseColor("#FF7A1A"),
      Color.parseColor("#B83B2A"),
      Color.parseColor("#241233")
    )
    weatherCondition == "stargazing" -> intArrayOf(
      Color.parseColor("#071524"),
      Color.parseColor("#112838"),
      Color.parseColor("#1B2A32")
    )
    weatherCondition == "sunny" -> intArrayOf(
      Color.parseColor("#4FB5FF"),
      Color.parseColor("#1E74E6"),
      Color.parseColor("#0B3F9E")
    )
    weatherCondition == "clear" -> if (isNight) {
      intArrayOf(Color.parseColor("#050B1C"), Color.parseColor("#0D1C3D"), Color.parseColor("#030610"))
    } else {
      intArrayOf(Color.parseColor("#259BFF"), Color.parseColor("#1062CF"), Color.parseColor("#082659"))
    }
    weatherCondition == "partly_cloudy" -> if (isNight) {
      intArrayOf(Color.parseColor("#081024"), Color.parseColor("#122140"), Color.parseColor("#050812"))
    } else {
      intArrayOf(Color.parseColor("#1E74D1"), Color.parseColor("#2B5385"), Color.parseColor("#0C182B"))
    }
    weatherCondition == "night_clear" -> intArrayOf(
      Color.parseColor("#030712"),
      Color.parseColor("#0B1633"),
      Color.parseColor("#02040A")
    )
    weatherCondition == "thunder" || weatherCondition == "storm" -> intArrayOf(
      Color.parseColor("#111424"),
      Color.parseColor("#221A3B"),
      Color.parseColor("#080912")
    )
    weatherCondition == "rain" || weatherCondition == "drizzle" || weatherCondition == "moderate_rain" -> intArrayOf(
      Color.parseColor("#2D4358"),
      Color.parseColor("#1D3045"),
      Color.parseColor("#0A131E")
    )
    weatherCondition == "snow" || weatherCondition == "hail" -> intArrayOf(
      Color.parseColor("#8FA9C4"),
      Color.parseColor("#647F99"),
      Color.parseColor("#2D4259")
    )
    weatherCondition == "mist" -> intArrayOf(
      Color.parseColor("#26394A"),
      Color.parseColor("#425B70"),
      Color.parseColor("#192733")
    )
    weatherCondition == "fog" -> intArrayOf(
      Color.parseColor("#353C45"),
      Color.parseColor("#525B66"),
      Color.parseColor("#20252B")
    )
    weatherCondition == "dust" -> intArrayOf(
      Color.parseColor("#543A1E"),
      Color.parseColor("#78552E"),
      Color.parseColor("#2B1D0E")
    )
    weatherCondition == "haze" -> intArrayOf(
      Color.parseColor("#D8BE84"),
      Color.parseColor("#B39257"),
      Color.parseColor("#5E4A2A")
    )
    weatherCondition == "grey_sky" || weatherCondition == "clouds" -> if (isNight) {
      intArrayOf(Color.parseColor("#11161F"), Color.parseColor("#1C2430"), Color.parseColor("#090C12"))
    } else {
      intArrayOf(Color.parseColor("#8E9AAA"), Color.parseColor("#66727F"), Color.parseColor("#343C48"))
    }
    else -> if (isNight) {
      intArrayOf(Color.parseColor("#0D1322"), Color.parseColor("#182236"), Color.parseColor("#070A12"))
    } else {
      intArrayOf(Color.parseColor("#1E293B"), Color.parseColor("#334155"), Color.parseColor("#0F172A"))
    }
  }

  val colors = IntArray(rawColors.size) { idx -> scaleAlpha(rawColors[idx]) }

  bgPaint.shader = LinearGradient(0f, 0f, w, h, colors, null, Shader.TileMode.CLAMP)
  canvas.drawRect(0f, 0f, w, h, bgPaint)
  bgPaint.shader = null

  if (weatherCondition == "stargazing") {
    drawMilkyWayBand(canvas, w, h, alphaScale)
  }

  if (lightningAlpha > 0.02f) {
    val lAlpha = (lightningAlpha * 165 * (1f - blurFactor * 0.3f)).toInt().coerceIn(0, 255)
    particlePaint.color = Color.argb(lAlpha, 215, 232, 255)
    canvas.drawRect(0f, 0f, w, h, particlePaint)
  }
}

internal fun AnimatedNotchWeatherView.drawPlacesTab(
  canvas: Canvas,
  left: Float,
  top: Float,
  right: Float,
  bottom: Float,
  d: Float
) {
  placeDeleteRects.clear()
  placeSelectRects.clear()
  addPlaceBtnRect.setEmpty()

  if (quickPlaces.isEmpty()) rebuildQuickPlacesList()

  val addH = 20f * d
  val addGap = 4f * d
  val listBottom = (bottom - addH - addGap).coerceAtLeast(top + 24f * d)

  val maxItems = min(5, quickPlaces.size)
  val gap = 3.5f * d
  val rowH = ((listBottom - top) - gap * (maxItems - 1)) / maxItems.coerceAtLeast(1)

  for (i in 0 until maxItems) {
    val item = quickPlaces[i]
    val rTop = top + i * (rowH + gap)
    val rBot = rTop + rowH
    val rowRect = RectF(left, rTop, right, rBot)
    val isSelected = i == activeQuickIndex

    badgePaint.color = if (isSelected) Color.argb(72, 10, 132, 255) else Color.argb(38, 255, 255, 255)
    canvas.drawRoundRect(rowRect, 9f * d, 9f * d, badgePaint)

    val starSize = 20f * d
    val selectRight = if (!item.isCurrentGps) {
      val starRect = RectF(right - starSize - 6f * d, rowRect.centerY() - starSize / 2f, right - 6f * d, rowRect.centerY() + starSize / 2f)
      placeDeleteRects.add(Pair(i, starRect))
      primaryTextPaint.textSize = 14f * d
      primaryTextPaint.textAlign = Paint.Align.CENTER
      primaryTextPaint.color = Color.parseColor("#FFD60A")
      canvas.drawText("★", starRect.centerX(), starRect.centerY() + 5f * d, primaryTextPaint)
      starRect.left - 6f * d
    } else {
      right - 8f * d
    }

    val selRect = RectF(left, rTop, selectRight, rBot)
    placeSelectRects.add(Pair(i, selRect))

    primaryTextPaint.textSize = 10.5f * d
    primaryTextPaint.textAlign = Paint.Align.LEFT
    primaryTextPaint.color = Color.WHITE
    val prefix = if (item.isCurrentGps) "GPS • " else "• "
    canvas.drawText(
      ellipsizeText(prefix + item.label, primaryTextPaint, selRect.width() - 16f * d),
      left + 10f * d,
      rowRect.centerY() + 3.8f * d,
      primaryTextPaint
    )
  }

  addPlaceBtnRect.set(left, listBottom + addGap, right, bottom)
  badgePaint.color = Color.argb(85, 48, 209, 88)
  canvas.drawRoundRect(addPlaceBtnRect, 9f * d, 9f * d, badgePaint)
  primaryTextPaint.textSize = 9.8f * d
  primaryTextPaint.textAlign = Paint.Align.CENTER
  primaryTextPaint.color = Color.WHITE
  canvas.drawText("+ Add City", addPlaceBtnRect.centerX(), addPlaceBtnRect.centerY() + 3.5f * d, primaryTextPaint)
}

internal fun AnimatedNotchWeatherView.drawMistOrFogLayer(
  canvas: Canvas,
  w: Float,
  h: Float,
  d: Float,
  isDenseFog: Boolean
) {
  val fade = 1f - expandProgress * 0.14f

  particlePaint.shader = LinearGradient(
    0f,
    0f,
    w,
    h,
    if (isDenseFog) {
      intArrayOf(
        Color.argb((75 * fade).toInt(), 210, 218, 226),
        Color.argb((120 * fade).toInt(), 188, 198, 210),
        Color.argb((65 * fade).toInt(), 160, 172, 186)
      )
    } else {
      intArrayOf(
        Color.argb((45 * fade).toInt(), 190, 222, 245),
        Color.argb((75 * fade).toInt(), 170, 206, 234),
        Color.argb((40 * fade).toInt(), 145, 185, 218)
      )
    },
    null,
    Shader.TileMode.CLAMP
  )
  canvas.drawRect(0f, 0f, w, h, particlePaint)
  particlePaint.shader = null

  val bandCount = if (isDenseFog) 6 else 4
  for (i in 0 until bandCount) {
    val yFrac = 0.16f + i * (0.72f / bandCount)
    val driftX = sin(phase * (if (isDenseFog) 0.55f else 0.85f) + i * 1.6f) * (14f * d)
    val cy = h * yFrac + cos(phase * 0.65f + i * 1.2f) * (h * 0.04f)
    val bandH = if (isDenseFog) h * 0.36f else h * 0.22f
    val alpha = ((if (isDenseFog) 128 else 76) * fade).toInt().coerceIn(0, 255)
    val mistColor = if (isDenseFog) {
      Color.argb(alpha, 220, 225, 232)
    } else {
      Color.argb(alpha, 202, 228, 248)
    }
    particlePaint.shader = LinearGradient(
      driftX,
      cy - bandH / 2f,
      driftX,
      cy + bandH / 2f,
      intArrayOf(Color.TRANSPARENT, mistColor, Color.TRANSPARENT),
      null,
      Shader.TileMode.CLAMP
    )
    canvas.drawRect(0f, cy - bandH / 2f, w, cy + bandH / 2f, particlePaint)
  }
  particlePaint.shader = null

  val puffCount = if (isDenseFog) 26 else 16
  for (p in particles.take(puffCount)) {
    val px = p.x * w
    val py = p.y * h
    val r = p.size * (if (isDenseFog) 4.8f else 3.0f)
    val puffAlpha = ((if (isDenseFog) 56 else 38) * fade).toInt().coerceIn(0, 255)
    val puffColor = if (isDenseFog) {
      Color.argb(puffAlpha, 232, 236, 242)
    } else {
      Color.argb(puffAlpha, 208, 234, 252)
    }
    particlePaint.shader = RadialGradient(
      px,
      py,
      r,
      intArrayOf(puffColor, Color.TRANSPARENT),
      floatArrayOf(0f, 1f),
      Shader.TileMode.CLAMP
    )
    canvas.drawCircle(px, py, r, particlePaint)
  }
  particlePaint.shader = null
}

// Brand colours of common music and video apps. Used for the logo box when the app icon cannot be read.
private val mediaBrandColors = mapOf(
  "com.spotify.music" to "#1DB954",
  "com.google.android.apps.youtube.music" to "#FF0000",
  "com.google.android.youtube" to "#FF0000",
  "com.apple.android.music" to "#FA243C",
  "com.soundcloud.android" to "#FF5500",
  "com.adobe.reader" to "#E60000",
  "com.amazon.mp3" to "#00A8E1",
  "deezer.android.app" to "#A238FF"
)

// Draws the logo of the app that is playing media in a rounded box. The logo is the app's own icon.
// If the icon cannot be read, the box gets the app's brand colour (or a colour made from its package name)
// with the first letter of the app's name.
internal fun AnimatedNotchWeatherView.drawMediaAppLogo(canvas: Canvas, rect: RectF, d: Float) {
  val radius = 6f * d
  val logo = mediaState.appIcon
  if (logo != null) {
    val clip = Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) }
    canvas.save()
    canvas.clipPath(clip)
    canvas.drawBitmap(logo, null, rect, mediaIconPaint)
    canvas.restore()
    return
  }
  val pkg = mediaState.packageName
  val brand = mediaBrandColors[pkg]
  badgePaint.color = if (brand != null) {
    Color.parseColor(brand)
  } else {
    Color.HSVToColor(floatArrayOf((kotlin.math.abs(pkg.hashCode()) % 360).toFloat(), 0.55f, 0.72f))
  }
  canvas.drawRoundRect(rect, radius, radius, badgePaint)

  val letter = mediaState.appLabel.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "\u266B"
  val savedSize = primaryTextPaint.textSize
  val savedAlign = primaryTextPaint.textAlign
  val savedColor = primaryTextPaint.color
  primaryTextPaint.textSize = rect.height() * 0.46f
  primaryTextPaint.textAlign = Paint.Align.CENTER
  primaryTextPaint.color = Color.WHITE
  val fm = primaryTextPaint.fontMetrics
  canvas.drawText(letter, rect.centerX(), rect.centerY() - (fm.ascent + fm.descent) / 2f, primaryTextPaint)
  primaryTextPaint.textSize = savedSize
  primaryTextPaint.textAlign = savedAlign
  primaryTextPaint.color = savedColor
}


// Vector refresh arrow: a circle with a gap and an arrow head at the end of the arc. Drawn as paths, so it stays sharp.
private fun drawRefreshArrow(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int, angleDeg: Float) {
  canvas.save()
  canvas.rotate(angleDeg, cx, cy)
  val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeWidth = r * 0.3f
    strokeCap = Paint.Cap.ROUND
    this.color = color
  }
  val oval = RectF(cx - r, cy - r, cx + r, cy + r)
  canvas.drawArc(oval, -70f, 290f, false, stroke)
  // The arc ends at 220 degrees and travels clockwise, so the head points along that direction.
  val angle = Math.toRadians(220.0)
  val ex = cx + r * Math.cos(angle).toFloat()
  val ey = cy + r * Math.sin(angle).toFloat()
  val tx = -Math.sin(angle).toFloat()
  val ty = Math.cos(angle).toFloat()
  val nx = Math.cos(angle).toFloat()
  val ny = Math.sin(angle).toFloat()
  val head = Path().apply {
    moveTo(ex + tx * r * 0.62f, ey + ty * r * 0.62f)
    lineTo(ex + nx * r * 0.55f, ey + ny * r * 0.55f)
    lineTo(ex - nx * r * 0.55f, ey - ny * r * 0.55f)
    close()
  }
  val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.FILL
    this.color = color
  }
  canvas.drawPath(head, fill)
  canvas.restore()
}

// Surface textures for the moon and the clouds. Each one is built once and kept in memory, so drawing it on every
// frame is cheap. A real moon photo replaces the built moon when a square image named moon_photo is in the drawable folder.
internal object NotchSkyTextures {
    private val cache = HashMap<String, Bitmap>()
    private val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var photoId = -2
    // Order in which the cloud sprites were built, so the oldest can be dropped.
    private val cloudOrder = ArrayList<String>()

    // Draws a texture into a rectangle. The alpha runs from 0 (invisible) to 255 (solid).
    fun drawBitmap(canvas: Canvas, bmp: Bitmap, rect: RectF, alpha: Int) {
        drawPaint.alpha = alpha.coerceIn(0, 255)
        canvas.drawBitmap(bmp, null, rect, drawPaint)
    }

    // The moon surface: the user's photo when it is in the drawable folder, otherwise the built texture.
    fun moonSurface(context: Context): Bitmap {
        if (photoId == -2) {
            photoId = context.resources.getIdentifier("moon_photo", "drawable", context.packageName)
        }
        if (photoId != 0) {
            val key = "photo_" + photoId
            val cached = cache[key]
            if (cached != null) return cached
            val opts = BitmapFactory.Options()
            opts.inSampleSize = 2
            val photo = BitmapFactory.decodeResource(context.resources, photoId, opts)
            if (photo != null) {
                cache[key] = photo
                return photo
            }
        }
        return moonTexture(192)
    }

    // A moon surface: grey plains (maria), brighter highlands, small craters and fine grain, with a slightly darker edge.
    fun moonTexture(size: Int): Bitmap {
        val key = "moon_" + size
        val cached = cache[key]
        if (cached != null) return cached
        val pixels = IntArray(size * size)
        val half = size / 2f
        for (y in 0 until size) {
            for (x in 0 until size) {
                val nx = (x + 0.5f - half) / half
                val ny = (y + 0.5f - half) / half
                val r2 = nx * nx + ny * ny
                if (r2 > 1f) {
                    pixels[y * size + x] = Color.TRANSPARENT
                    continue
                }
                val plains = fbm(nx * 1.7f + 3.1f, ny * 1.7f - 1.7f, 11, 3)
                val maria = smoothStep(0.50f, 0.66f, plains)
                val grain = fbm(nx * 11f, ny * 11f, 23, 3) - 0.5f
                val crater = craterShade(nx * 7.5f, ny * 7.5f)
                var tone = 0.84f - 0.30f * maria + 0.10f * grain - 0.14f * crater
                tone *= 0.78f + 0.22f * sqrt(1f - r2 * 0.55f)
                val v = (tone.coerceIn(0f, 1f) * 255f).toInt()
                pixels[y * size + x] = Color.argb(255, v, (v * 0.985f).toInt(), (v * 0.955f).toInt())
            }
        }
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        bmp.setPixels(pixels, 0, size, 0, 0, size, size)
        cache[key] = bmp
        return bmp
    }

    // A soft cloud: several puffs merged into one shape, a ragged edge from noise, a lighter top and a greyer, flatter base.
    // Value noise for the clouds: smooth and random-looking, and the same for the same seed.
    private fun cloudHash(ix: Int, iy: Int, seed: Int): Float {
        var h = ix * 374761393 + iy * 668265263 + seed * 144269504
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return (h and 0x7fffffff) / 2147483647f
    }

    private fun cloudNoise(x: Float, y: Float, seed: Int): Float {
        val ix = Math.floor(x.toDouble()).toInt()
        val iy = Math.floor(y.toDouble()).toInt()
        val fx = x - ix
        val fy = y - iy
        val ux = fx * fx * (3f - 2f * fx)
        val uy = fy * fy * (3f - 2f * fy)
        val a = cloudHash(ix, iy, seed)
        val b = cloudHash(ix + 1, iy, seed)
        val c = cloudHash(ix, iy + 1, seed)
        val e = cloudHash(ix + 1, iy + 1, seed)
        val top = a + (b - a) * ux
        val bottom = c + (e - c) * ux
        return top + (bottom - top) * uy
    }

    private fun cloudFbm(x: Float, y: Float, seed: Int, octaves: Int): Float {
        var sum = 0f
        var amp = 0.5f
        var fx = x
        var fy = y
        for (i in 0 until octaves) {
            sum += amp * cloudNoise(fx, fy, seed + i * 31)
            fx *= 2.03f
            fy *= 2.03f
            amp *= 0.5f
        }
        return sum
    }

    private fun cloudSmooth(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        return c * c * (3f - 2f * c)
    }

    // A cloud, drawn as volume: its shape is soft and billowy, the side facing the sun is bright, the far side is in shade
    // (light is taken away on its way through the cloud), and the edge facing the sun has a silver lining.
    fun cloudSprite(baseColor: Int, highlightColor: Int, shadowColor: Int, variant: Int): Bitmap {
        // The alpha of the colour is applied when the sprite is drawn, so one sprite serves every alpha.
        val key = "cloud3_" + (baseColor and 0xFFFFFF) + "_" + (highlightColor and 0xFFFFFF) + "_" + (shadowColor and 0xFFFFFF) + "_" + variant
        val cached = cache[key]
        if (cached != null) return cached
        val w = 128
        val h = 77
        val sc = w / 120f
        val seed = 11 + variant * 97
        val pixels = IntArray(w * h)
        val shift = variant * 2.5f
        // Puffs on a 120 by 72 grid, scaled to the sprite: a big body, bumps on both sides and on top, a flatter base.
        val puffs = arrayOf(
            floatArrayOf(60f * sc, 42f * sc, 26f * sc),
            floatArrayOf((34f + shift) * sc, 47f * sc, 19f * sc),
            floatArrayOf((86f - shift) * sc, 46f * sc, 20f * sc),
            floatArrayOf(47f * sc, 29f * sc, 18f * sc),
            floatArrayOf(73f * sc, 27f * sc, 19f * sc),
            floatArrayOf((17f + shift) * sc, 53f * sc, 11f * sc),
            floatArrayOf((103f - shift) * sc, 51f * sc, 12f * sc)
        )
        val baseY = 60f * sc
        val merge = 6f * sc
        // The distance to the puff shape in pixels, negative inside; the puffs are merged smoothly into one shape.
        fun shapeDistance(px: Float, py: Float): Float {
            var dist = 1e6f
            for (p in puffs) {
                val dx = px - p[0]
                val dy = py - p[1]
                val circle = Math.sqrt((dx * dx + dy * dy).toDouble()).toFloat() - p[2]
                val blend = (0.5f + 0.5f * (circle - dist) / merge).coerceIn(0f, 1f)
                dist = circle + (dist - circle) * blend - merge * blend * (1f - blend)
            }
            return if (py - baseY > dist) py - baseY else dist
        }
        // How much cloud is at a point: the shape, warped and filled with billowy noise, with soft edges.
        fun density(px: Float, py: Float): Float {
            val wx = (cloudFbm(px * 0.05f, py * 0.05f, seed + 5, 2) - 0.5f) * 8f
            val wy = (cloudFbm(px * 0.05f + 3.1f, py * 0.05f + 1.7f, seed + 9, 2) - 0.5f) * 8f
            val shape = ((2.5f - shapeDistance(px + wx, py + wy)) / 5f).coerceIn(0f, 1f)
            val billow = 0.45f + 1.1f * cloudFbm(px * 0.11f, py * 0.11f, seed, 3)
            return (shape * billow).coerceIn(0f, 1.6f)
        }
        // The sun is up and to the left: the cloud is lit from that side.
        val toSunX = -0.62f
        val toSunY = -0.78f
        for (y in 0 until h) {
            for (x in 0 until w) {
                val px = x + 0.5f
                val py = y + 0.5f
                // Far from the puffs the pixel is empty; this skips the detail work there.
                if (shapeDistance(px, py) > 9f) {
                    pixels[y * w + x] = Color.TRANSPARENT
                    continue
                }
                val dens = density(px, py)
                // The light that reaches this point: it is taken away by the cloud between this point and the sun.
                var tau = 0f
                for (k in 1..2) {
                    tau += density(px + toSunX * k * 4.5f, py + toSunY * k * 4.5f)
                }
                val lit = Math.exp((-tau * 0.6f).toDouble()).toFloat()
                // The silver lining: an edge of the cloud that faces the sun glows a little just outside it.
                val sunEdge = density(px + toSunX * 3.2f, py + toSunY * 3.2f)
                val lining = (sunEdge * (1f - dens) * 1.2f).coerceIn(0f, 1f)
                val cover = (dens * 1.3f).coerceIn(0f, 1f)
                val alpha = maxOf(cover, lining * 0.55f)
                if (alpha <= 0.01f) {
                    pixels[y * w + x] = Color.TRANSPARENT
                    continue
                }
                val body = lerpRgb(shadowColor, baseColor, cloudSmooth((lit - 0.1f) / 0.75f))
                val bright = lerpRgb(body, highlightColor, cloudSmooth((lit - 0.5f) / 0.5f) * 0.9f)
                val glow = lerpRgb(bright, highlightColor, lining * 0.8f)
                // The lower part of the cloud is a little shaded, like the flat base of a real cumulus.
                val depth = 1f - 0.16f * cloudSmooth((py - 0.5f * baseY) / (0.5f * baseY))
                val r = (Color.red(glow) * depth).toInt().coerceIn(0, 255)
                val g = (Color.green(glow) * depth).toInt().coerceIn(0, 255)
                val b = (Color.blue(glow) * depth).toInt().coerceIn(0, 255)
                pixels[y * w + x] = Color.argb((alpha * 255f).toInt().coerceIn(0, 255), r, g, b)
            }
        }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.setPixels(pixels, 0, w, 0, 0, w, h)
        cache[key] = bmp
        cloudOrder.add(key)
        // At most 24 cloud sprites are kept in memory; the oldest one is dropped first.
        if (cloudOrder.size > 24) {
            cache.remove(cloudOrder.removeAt(0))
        }
        return bmp
    }

    // Craters: each grid cell may hold one bowl-shaped crater. The result is 0 (none) up to about 1 (a crater centre).
    private fun craterShade(x: Float, y: Float): Float {
        var shade = 0f
        val ix = floor(x).toInt()
        val iy = floor(y).toInt()
        for (oy in -1..1) {
            for (ox in -1..1) {
                val cx = ix + ox
                val cy = iy + oy
                if (hash(cx, cy, 91) < 0.42f) continue
                val px = cx + hash(cx, cy, 92)
                val py = cy + hash(cx, cy, 93)
                val rad = 0.10f + 0.20f * hash(cx, cy, 94)
                val dx = x - px
                val dy = y - py
                val dist = sqrt(dx * dx + dy * dy)
                if (dist < rad) {
                    val inside = 1f - dist / rad
                    if (inside > shade) shade = inside
                }
            }
        }
        return shade
    }

    private fun hash(ix: Int, iy: Int, seed: Int): Float {
        var h = ix * 374761393 + iy * 668265263 + seed * 1442695041
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return (h and 0x7fffffff) / 2147483647f
    }

    private fun valueNoise(x: Float, y: Float, seed: Int): Float {
        val x0 = floor(x).toInt()
        val y0 = floor(y).toInt()
        val fx = x - x0
        val fy = y - y0
        val sx = fx * fx * (3f - 2f * fx)
        val sy = fy * fy * (3f - 2f * fy)
        val a = hash(x0, y0, seed)
        val b = hash(x0 + 1, y0, seed)
        val c = hash(x0, y0 + 1, seed)
        val e = hash(x0 + 1, y0 + 1, seed)
        val top = a + (b - a) * sx
        val bottom = c + (e - c) * sx
        return top + (bottom - top) * sy
    }

    // Fractal noise: several layers of value noise, each finer and weaker than the one before.
    private fun fbm(x: Float, y: Float, seed: Int, octaves: Int): Float {
        var sum = 0f
        var amp = 0.5f
        var freq = 1f
        var norm = 0f
        for (i in 0 until octaves) {
            sum += amp * valueNoise(x * freq, y * freq, seed + i * 17)
            norm += amp
            amp *= 0.5f
            freq *= 2.03f
        }
        return sum / norm
    }

    private fun smoothStep(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    // Blend of two colours; t = 0 gives c1, t = 1 gives c2.
    private fun lerpRgb(c1: Int, c2: Int, t: Float): Int {
        val r = Color.red(c1) + (Color.red(c2) - Color.red(c1)) * t
        val g = Color.green(c1) + (Color.green(c2) - Color.green(c1)) * t
        val b = Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * t
        return Color.rgb(r.toInt().coerceIn(0, 255), g.toInt().coerceIn(0, 255), b.toInt().coerceIn(0, 255))
    }
}
