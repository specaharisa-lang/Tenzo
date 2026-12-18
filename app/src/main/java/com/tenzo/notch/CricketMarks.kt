package com.tenzo.notch

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF

// The marks of the cricket cards: the flag of a national team (England's cross is drawn as shapes), a coloured badge for a
// club or for a flag the phone cannot draw, and the test line of the series ("Test 1 of 3") read from ESPN's answer.
internal object CricketMarks {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    // True when the phone can draw this flag emoji. Without it the team gets a badge, not two letters in a box.
    fun hasFlagGlyph(emoji: String): Boolean = textPaint.hasGlyph(emoji)

    // A mark for a team in a list or a pill, drawn inside the rectangle: the national flag, or a coloured badge with the short name.
    fun drawMark(canvas: Canvas, rect: RectF, name: String, abbr: String, d: Float) {
        val code = CricketHelpers.flagCode(name, abbr)
        if (code == "ENG") {
            CricketHelpers.drawEngland(canvas, rect.left, rect.bottom, d)
            return
        }
        val emoji = CricketHelpers.flagEmoji(code)
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = Color.WHITE
        if (emoji.isNotEmpty() && hasFlagGlyph(emoji)) {
            textPaint.textSize = minOf(rect.height(), rect.width()) * 0.95f
            val fm = textPaint.fontMetrics
            canvas.drawText(emoji, rect.centerX(), rect.centerY() - (fm.ascent + fm.descent) / 2f, textPaint)
        } else {
            paint.color = Color.parseColor("#3A3A3C")
            canvas.drawRoundRect(rect, rect.height() * 0.2f, rect.height() * 0.2f, paint)
            textPaint.textSize = rect.height() * 0.42f
            val fm = textPaint.fontMetrics
            canvas.drawText(abbr.take(3), rect.centerX(), rect.centerY() - (fm.ascent + fm.descent) / 2f, textPaint)
        }
        textPaint.textAlign = Paint.Align.LEFT
    }

    // The test line of the series as ESPN writes it in the answer ("Test 1 of 3", or "1st Test"). Empty when there is none.
    fun seriesText(body: String): String = Regex("Test \\d+ of \\d+|\\d+(?:st|nd|rd|th) Test").find(body)?.value ?: ""
}
