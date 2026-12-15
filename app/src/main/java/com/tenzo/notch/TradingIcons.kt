package com.tenzo.notch

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface

// Vector icons for the Trading View rows. Every shape is a path with a gradient and every letter is drawn as text,
// so the icons are drawn at the screen's own resolution and stay sharp at any size. No bitmap files are used.
object TradingIcons {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val arcRect = RectF()

    // Gold gradient: pale at the top, deep gold at the bottom.
    private val goldStops = intArrayOf(
        Color.parseColor("#FFF6CF"),
        Color.parseColor("#E3B044"),
        Color.parseColor("#8A5C0C")
    )

    // Silver gradient: white at the top, steel grey at the bottom.
    private val silverStops = intArrayOf(
        Color.parseColor("#FFFFFF"),
        Color.parseColor("#BFC7D3"),
        Color.parseColor("#5B6472")
    )

    // Dark gradient for crude oil.
    private val oilStops = intArrayOf(
        Color.parseColor("#4B5563"),
        Color.parseColor("#111827"),
        Color.parseColor("#030712")
    )

    private val darkCentreStops = intArrayOf(
        Color.parseColor("#1F2937"),
        Color.parseColor("#0B0F19")
    )

    // Currency sign of the base currency of a pair, for example EURUSD gives the euro sign.
    fun glyphForPair(key: String): String {
        return when (key.take(3)) {
            "EUR" -> "\u20AC"
            "GBP" -> "\u00A3"
            "USD" -> "$"
            "JPY" -> "\u00A5"
            "INR" -> "\u20B9"
            "PKR" -> "\u20A8"
            "AUD" -> "A$"
            "NZD" -> "NZ$"
            "CAD" -> "C$"
            "CHF" -> "Fr"
            else -> key.take(3)
        }
    }

    // Gold coin with a currency sign. Used for forex pairs.
    fun drawGoldCoin(canvas: Canvas, cx: Float, cy: Float, r: Float, glyph: String) {
        drawDisc(canvas, cx, cy, r, goldStops)
        drawRing(canvas, cx, cy, r * 0.8f, r * 0.07f, Color.argb(120, 255, 250, 225))
        drawGloss(canvas, cx, cy, r)
        glyphPaint.color = Color.parseColor("#3D2A04")
        glyphPaint.textSize = r * when (glyph.length) {
            0, 1 -> 1.05f
            2 -> 0.85f
            else -> 0.62f
        }
        drawGlyph(canvas, glyph, cx, cy)
    }

    // Silver ring with a dark centre and the coin ticker written inside. Used for crypto.
    fun drawCryptoBadge(canvas: Canvas, cx: Float, cy: Float, r: Float, ticker: String) {
        drawDisc(canvas, cx, cy, r, silverStops)
        drawDisc(canvas, cx, cy, r * 0.8f, darkCentreStops)
        drawGloss(canvas, cx, cy, r)
        glyphPaint.color = Color.WHITE
        glyphPaint.textSize = r * when (ticker.length) {
            0, 1, 2 -> 0.9f
            3 -> 0.62f
            4 -> 0.5f
            else -> 0.42f
        }
        drawGlyph(canvas, ticker, cx, cy)
    }

    // Gold bar drawn as a trapezoid with a gold gradient. Used for gold.
    fun drawGoldBar(canvas: Canvas, cx: Float, cy: Float, size: Float) {
        drawBar(canvas, cx, cy, size, goldStops)
    }

    // Silver bar drawn as a trapezoid with a silver gradient. Used for silver.
    fun drawSilverBar(canvas: Canvas, cx: Float, cy: Float, size: Float) {
        drawBar(canvas, cx, cy, size, silverStops)
    }

    // Crude oil drop with an amber highlight. Used for oil.
    fun drawOilDrop(canvas: Canvas, cx: Float, cy: Float, size: Float) {
        val r = size * 0.32f
        val bodyY = cy + size * 0.12f
        val tipY = cy - size * 0.5f
        val drop = Path().apply {
            moveTo(cx, tipY)
            lineTo(cx + r * 0.94f, bodyY - r * 0.34f)
            lineTo(cx - r * 0.94f, bodyY - r * 0.34f)
            close()
        }
        fillPaint.shader = LinearGradient(cx, tipY, cx, bodyY + r, oilStops, null, Shader.TileMode.CLAMP)
        canvas.drawPath(drop, fillPaint)
        canvas.drawCircle(cx, bodyY, r, fillPaint)
        fillPaint.shader = null
        linePaint.color = Color.argb(230, 251, 191, 36)
        linePaint.strokeWidth = r * 0.16f
        linePaint.strokeCap = Paint.Cap.ROUND
        arcRect.set(cx - r * 0.7f, bodyY - r * 0.7f, cx + r * 0.7f, bodyY + r * 0.7f)
        canvas.drawArc(arcRect, 200f, 40f, false, linePaint)
    }

    private fun drawBar(canvas: Canvas, cx: Float, cy: Float, size: Float, stops: IntArray) {
        val topHalf = size * 0.36f
        val bottomHalf = size * 0.5f
        val top = cy - size * 0.36f
        val bottom = cy + size * 0.36f
        val bar = Path().apply {
            moveTo(cx - topHalf, top)
            lineTo(cx + topHalf, top)
            lineTo(cx + bottomHalf, bottom)
            lineTo(cx - bottomHalf, bottom)
            close()
        }
        fillPaint.shader = LinearGradient(cx, top, cx, bottom, stops, null, Shader.TileMode.CLAMP)
        canvas.drawPath(bar, fillPaint)
        fillPaint.shader = null
        // Thin light line across the top face of the bar.
        linePaint.color = Color.argb(170, 255, 255, 255)
        linePaint.strokeWidth = size * 0.06f
        linePaint.strokeCap = Paint.Cap.ROUND
        canvas.drawLine(cx - topHalf * 0.7f, top + size * 0.1f, cx + topHalf * 0.7f, top + size * 0.1f, linePaint)
    }

    private fun drawDisc(canvas: Canvas, cx: Float, cy: Float, r: Float, stops: IntArray) {
        fillPaint.shader = LinearGradient(cx - r, cy - r, cx + r, cy + r, stops, null, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, r, fillPaint)
        fillPaint.shader = null
    }

    private fun drawRing(canvas: Canvas, cx: Float, cy: Float, radius: Float, width: Float, color: Int) {
        linePaint.color = color
        linePaint.strokeWidth = width
        linePaint.strokeCap = Paint.Cap.BUTT
        canvas.drawCircle(cx, cy, radius, linePaint)
    }

    // Soft white highlight along the top-left edge of a round icon.
    private fun drawGloss(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        linePaint.color = Color.argb(150, 255, 255, 255)
        linePaint.strokeWidth = r * 0.14f
        linePaint.strokeCap = Paint.Cap.ROUND
        arcRect.set(cx - r * 0.86f, cy - r * 0.86f, cx + r * 0.86f, cy + r * 0.86f)
        canvas.drawArc(arcRect, 205f, 50f, false, linePaint)
    }

    private fun drawGlyph(canvas: Canvas, text: String, cx: Float, cy: Float) {
        val fm = glyphPaint.fontMetrics
        canvas.drawText(text, cx, cy - (fm.ascent + fm.descent) / 2f, glyphPaint)
    }
}
