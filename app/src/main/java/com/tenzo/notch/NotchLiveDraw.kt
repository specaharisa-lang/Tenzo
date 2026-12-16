package com.tenzo.notch

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF

/**
 * Background colours for the notch. Index 0 (Auto) returns null, so the weather colours are used.
 * Indexes 1 to 5 are fixed themes picked on the settings screen.
 */
internal fun notchThemeColors(index: Int): IntArray? {
    return when (index) {
        1 -> intArrayOf(Color.parseColor("#0B0B0F"), Color.parseColor("#1A1A1F"), Color.parseColor("#050506"))
        2 -> intArrayOf(Color.parseColor("#0A2A5E"), Color.parseColor("#12407F"), Color.parseColor("#051633"))
        3 -> intArrayOf(Color.parseColor("#3A414B"), Color.parseColor("#2A3038"), Color.parseColor("#16191E"))
        4 -> intArrayOf(Color.parseColor("#4A1F5C"), Color.parseColor("#33153F"), Color.parseColor("#170822"))
        5 -> intArrayOf(Color.parseColor("#1F5C38"), Color.parseColor("#154429"), Color.parseColor("#0A1F13"))
        else -> null
    }
}

/** Draws the app icon of a live item, or a grey disc when the icon cannot be read. */
private fun AnimatedNotchWeatherView.drawLiveIcon(canvas: Canvas, rect: RectF, pkg: String) {
    val icon = NotchLiveHub.iconFor(context, pkg)
    if (icon != null) {
        canvas.drawBitmap(icon, null, rect, null)
    } else {
        badgePaint.color = Color.parseColor("#3A3A3C")
        val radius = rect.width() / 2f
        canvas.drawRoundRect(rect, radius, radius, badgePaint)
    }
}

/** Compact pill shown in place of the weather line while another app has a live item. */
internal fun AnimatedNotchWeatherView.drawLiveCompactPill(
    canvas: Canvas,
    w: Float,
    h: Float,
    d: Float,
    item: LiveActivityItem,
    total: Int
) {
    val padX = 12f * d
    val centerY = h / 2f
    val iconSize = (h * 0.56f).coerceAtLeast(14f * d)
    val iconRect = RectF(padX, centerY - iconSize / 2f, padX + iconSize, centerY + iconSize / 2f)
    drawLiveIcon(canvas, iconRect, item.pkg)

    val rightText = when {
        item.hasTimer -> NotchLiveHub.formatClock(NotchLiveHub.timerValueMs(item))
        item.hasProgress -> NotchLiveHub.percentOf(item).toString() + "%"
        else -> ""
    }
    primaryTextPaint.textSize = (11.5f * d).coerceIn(10f, (h * 0.34f).coerceAtLeast(10f))
    val fm = primaryTextPaint.fontMetrics
    val baseY = centerY - (fm.ascent + fm.descent) / 2f

    var rightBlockW = 0f
    if (rightText.isNotEmpty()) {
        primaryTextPaint.textAlign = Paint.Align.RIGHT
        primaryTextPaint.color = if (item.hasTimer) Color.parseColor("#30D158") else Color.parseColor("#FFD60A")
        rightBlockW = primaryTextPaint.measureText(rightText) + 8f * d
        drawReadableText(canvas, rightText, w - padX, baseY, primaryTextPaint)
    }

    val textLeft = iconRect.right + 7f * d
    val availW = (w - padX - rightBlockW - textLeft).coerceAtLeast(24f * d)
    val extra = if (total > 1) "  +" + (total - 1) else ""
    val label = item.shortText.ifBlank { item.headline() } + extra
    primaryTextPaint.textAlign = Paint.Align.LEFT
    primaryTextPaint.color = Color.WHITE
    drawReadableText(canvas, ellipsizeText(label, primaryTextPaint, availW), textLeft, baseY, primaryTextPaint)
}

/**
 * Expanded Live page: one card per live item with the app icon, the headline, a detail line,
 * the time or percentage, and a progress bar when the app reports progress.
 */
internal fun AnimatedNotchWeatherView.drawLiveActivityPage(
    canvas: Canvas,
    w: Float,
    h: Float,
    d: Float,
    pad: Float,
    top: Float,
    bottom: Float
) {
    NotchLiveHub.rowRects.clear()
    val items = NotchLiveHub.snapshot()
    if (items.isEmpty()) {
        primaryTextPaint.textSize = 13f * d
        primaryTextPaint.textAlign = Paint.Align.LEFT
        primaryTextPaint.color = Color.parseColor("#8E8E93")
        canvas.drawText("No live activity right now", pad, top + 20f * d, primaryTextPaint)
        return
    }

    val rowH = 52f * d
    val gap = 6f * d
    val now = System.currentTimeMillis()
    var y = top
    var drawn = 0
    for (item in items) {
        if (y + rowH > bottom) break
        val rect = RectF(pad, y, w - pad, y + rowH)
        badgePaint.color = Color.argb(38, 255, 255, 255)
        canvas.drawRoundRect(rect, 14f * d, 14f * d, badgePaint)

        val iconRect = RectF(
            rect.left + 8f * d, rect.centerY() - 14f * d,
            rect.left + 36f * d, rect.centerY() + 14f * d
        )
        drawLiveIcon(canvas, iconRect, item.pkg)

        val rightText = when {
            item.hasTimer -> NotchLiveHub.formatClock(NotchLiveHub.timerValueMs(item, now))
            item.hasProgress -> NotchLiveHub.percentOf(item).toString() + "%"
            else -> ""
        }
        val textLeft = iconRect.right + 9f * d
        var textRight = rect.right - 10f * d
        if (rightText.isNotEmpty()) {
            primaryTextPaint.textSize = 13f * d
            primaryTextPaint.textAlign = Paint.Align.RIGHT
            primaryTextPaint.color = if (item.hasTimer) Color.parseColor("#30D158") else Color.parseColor("#FFD60A")
            canvas.drawText(rightText, rect.right - 10f * d, rect.top + 21f * d, primaryTextPaint)
            textRight = rect.right - 10f * d - primaryTextPaint.measureText(rightText) - 8f * d
        }
        val availW = (textRight - textLeft).coerceAtLeast(30f * d)

        primaryTextPaint.textSize = 12.5f * d
        primaryTextPaint.textAlign = Paint.Align.LEFT
        primaryTextPaint.color = Color.WHITE
        canvas.drawText(
            ellipsizeText(item.headline(), primaryTextPaint, availW),
            textLeft, rect.top + 21f * d, primaryTextPaint
        )

        val kind = when {
            item.hasTimer && item.timerCountDown -> "Timer"
            item.hasTimer -> "Stopwatch"
            else -> ""
        }
        val detail = listOf(kind, item.shortText.ifBlank { item.text }, item.appLabel)
            .filter { it.isNotBlank() }
            .joinToString(" • ")
        secondaryTextPaint.textSize = 10.5f * d
        secondaryTextPaint.textAlign = Paint.Align.LEFT
        secondaryTextPaint.color = Color.parseColor("#CBD5E1")
        canvas.drawText(
            ellipsizeText(detail, secondaryTextPaint, availW),
            textLeft, rect.top + 37f * d, secondaryTextPaint
        )

        if (item.hasProgress) {
            val barRect = RectF(textLeft, rect.bottom - 9f * d, rect.right - 10f * d, rect.bottom - 6f * d)
            badgePaint.color = Color.argb(60, 255, 255, 255)
            canvas.drawRoundRect(barRect, 2f * d, 2f * d, badgePaint)
            val fillRatio = NotchLiveHub.percentOf(item) / 100f
            val fillRect = RectF(
                barRect.left, barRect.top, barRect.left + barRect.width() * fillRatio, barRect.bottom
            )
            badgePaint.color = Color.parseColor("#FFD60A")
            canvas.drawRoundRect(fillRect, 2f * d, 2f * d, badgePaint)
        }

        NotchLiveHub.rowRects.add(Pair(RectF(rect), item.pkg))
        drawn++
        y += rowH + gap
    }

    val hidden = items.size - drawn
    if (hidden > 0) {
        primaryTextPaint.textSize = 11f * d
        primaryTextPaint.textAlign = Paint.Align.LEFT
        primaryTextPaint.color = Color.parseColor("#8E8E93")
        canvas.drawText("+" + hidden + " more", pad, bottom - 2f * d, primaryTextPaint)
    }
}

/** Opens the app of the live row under the finger. Returns true when a row was hit. */
internal fun AnimatedNotchWeatherView.handleLiveTap(x: Float, y: Float): Boolean {
    for (row in NotchLiveHub.rowRects) {
        if (row.first.contains(x, y)) {
            launchAppByPackage(row.second)
            return true
        }
    }
    return false
}
