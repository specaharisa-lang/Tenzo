package com.tenzo.notch

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import java.util.Calendar
import java.util.Locale

// A one-line forecast summary for the open notch, in the style of "Rain possible tonight".
// It reads the hourly forecast that the notch already fetches, so it needs no extra network call.
object WeatherPeriodSummary {

    private val pillRect = RectF()
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }

    // The sentence is worked out again only when the forecast list or the hour changes, not on every frame.
    private var cachedSlots: List<HourlySlot>? = null
    private var cachedHour = -1
    private var cachedText = ""
    private var cachedStrong = false

    // The hour of a slot: the first slot is "Now", the others have labels such as "18:00".
    private fun slotHour(slots: List<HourlySlot>, index: Int, nowHour: Int): Int {
        if (index == 0) return nowHour
        val parsed = slots[index].hourLabel.substringBefore(':', "").trim().toIntOrNull()
        return parsed ?: ((nowHour + index) % 24)
    }

    // The word for the period: the morning is "today", the early afternoon "this afternoon", the rest "tonight".
    private fun periodWord(nowHour: Int): String {
        return when (nowHour) {
            in 5..11 -> "today"
            in 12..16 -> "this afternoon"
            else -> "tonight"
        }
    }

    // Before 17:00 the period runs to 17:59; from 17:00 on it runs through the night to 05:59.
    private fun inPeriod(hour: Int, nowHour: Int): Boolean {
        return if (nowHour in 5..16) hour in nowHour..17 else (hour >= 17 || hour <= 5)
    }

    private fun buildText(slots: List<HourlySlot>, nowHour: Int): Pair<String, Boolean> {
        val period = periodWord(nowHour)

        // It is raining right now: say so, and say when it clears if the forecast shows that.
        if (slots[0].precipProb >= 60) {
            val dry = (1 until slots.size).firstOrNull { slots[it].precipProb < 25 }
            val tail = if (dry != null) " • clearing by ${slots[dry].hourLabel}" else ""
            return Pair("Rain likely now$tail", true)
        }

        val windowIdx = slots.indices.filter { inPeriod(slotHour(slots, it, nowHour), nowHour) }
        val used = if (windowIdx.isEmpty()) slots.indices.toList() else windowIdx
        var peakIdx = used.first()
        for (i in used) {
            if (slots[i].precipProb > slots[peakIdx].precipProb) peakIdx = i
        }
        val peak = slots[peakIdx].precipProb
        val snow = used.any { slots[it].precipProb >= 30 && slots[it].condition.lowercase(Locale.US).contains("snow") }
        val thunder = used.any { slots[it].precipProb >= 30 && slots[it].condition.lowercase(Locale.US).contains("thunder") }
        val wetCap = if (snow) "Snow" else "Rain"
        val wetLow = if (snow) "snow" else "rain"

        val sentence = when {
            thunder -> "Thunderstorms possible $period"
            peak >= 70 -> "$wetCap likely $period"
            peak >= 40 -> "$wetCap possible $period"
            peak >= 20 -> "Small chance of $wetLow $period"
            else -> "No $wetLow expected $period"
        }
        val peakPart = when {
            peak < 20 -> " • peak $peak%"
            peakIdx == 0 -> " • peak $peak% now"
            else -> " • peak $peak% at ${slots[peakIdx].hourLabel}"
        }
        return Pair(sentence + peakPart, peak >= 40)
    }

    // Draws the summary in a rounded pill, from left to right, at the given top and height (in pixels).
    fun draw(canvas: Canvas, left: Float, top: Float, right: Float, height: Float, slots: List<HourlySlot>, d: Float) {
        if (slots.isEmpty() || height <= 0f || right <= left) return
        val nowHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (slots !== cachedSlots || nowHour != cachedHour) {
            val built = buildText(slots, nowHour)
            cachedSlots = slots
            cachedHour = nowHour
            cachedText = built.first
            cachedStrong = built.second
        }
        pillRect.set(left, top, right, top + height)
        pillPaint.color = if (cachedStrong) Color.argb(88, 10, 132, 255) else Color.argb(44, 15, 22, 38)
        canvas.drawRoundRect(pillRect, height / 2f, height / 2f, pillPaint)

        textPaint.color = Color.parseColor("#E2E8F0")
        textPaint.textSize = 8.8f * d
        val maxWidth = pillRect.width() - 14f * d
        val measured = textPaint.measureText(cachedText)
        if (measured > maxWidth && measured > 0f) {
            textPaint.textSize = textPaint.textSize * maxWidth / measured
        }
        canvas.drawText(cachedText, pillRect.centerX(), pillRect.centerY() + textPaint.textSize * 0.36f, textPaint)
    }
}
