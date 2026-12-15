package com.tenzo.notch

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils

// One match in the notch list. Football fills the club logos; cricket fills the sub-scores (runs/wickets and overs).
data class SportsRow(
    val leftName: String,
    val rightName: String,
    val leftSub: String,
    val rightSub: String,
    val centerText: String,
    val centerIsScore: Boolean,
    val status: String,
    val statusColor: Int,
    val isLive: Boolean,
    val leftLogo: Bitmap?,
    val rightLogo: Bitmap?,
    val leftColor: Int,
    val rightColor: Int
)

// Draws match rows one under another. Used by the football and cricket pages.
object SportsRows {
    private val rowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val logoPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)

    // Draws as many rows as fit in the rectangle. Returns the rectangle of every drawn row, in the same order.
    fun draw(
        canvas: Canvas,
        rect: RectF,
        rows: List<SportsRow>,
        density: Float,
        bold: Typeface,
        normal: Typeface
    ): List<RectF> {
        val drawn = ArrayList<RectF>()
        if (rows.isEmpty()) return drawn
        val rowH = 27f * density
        val gap = 3f * density
        val fit = ((rect.height() + gap) / (rowH + gap)).toInt()
        if (fit <= 0) return drawn
        // When not everything fits, the last slot tells how many matches are hidden.
        val showCount = if (rows.size > fit) fit - 1 else rows.size
        for (i in 0 until showCount) {
            val top = rect.top + i * (rowH + gap)
            val box = RectF(rect.left, top, rect.right, top + rowH)
            drawRow(canvas, box, rows[i], density, bold, normal)
            drawn.add(box)
        }
        if (rows.size > showCount) {
            val moreTop = rect.top + showCount * (rowH + gap)
            textPaint.typeface = normal
            textPaint.textSize = 8.8f * density
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.color = Color.parseColor("#8E8E93")
            canvas.drawText("+" + (rows.size - showCount) + " more", rect.centerX(), moreTop + rowH * 0.62f, textPaint)
        }
        return drawn
    }

    private fun drawRow(canvas: Canvas, box: RectF, row: SportsRow, d: Float, bold: Typeface, normal: Typeface) {
        rowPaint.color = if (row.isLive) Color.argb(60, 48, 209, 88) else Color.argb(40, 255, 255, 255)
        canvas.drawRoundRect(box, 7f * d, 7f * d, rowPaint)

        val inset = 7f * d
        val icon = 13f * d
        val gap = 4f * d
        val line1 = box.top + box.height() * 0.42f
        val line2 = box.top + box.height() * 0.84f
        val nameBase = line1 + 3.4f * d

        // Left team: logo (or a colour dot), the name, then the sub-score.
        var x = box.left + inset
        drawIcon(canvas, row.leftLogo, row.leftColor, x, line1, icon)
        x += icon + gap
        textPaint.typeface = bold
        textPaint.textSize = 9.4f * d
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = Color.WHITE
        canvas.drawText(row.leftName, x, nameBase, textPaint)
        x += textPaint.measureText(row.leftName) + gap
        if (row.leftSub.isNotEmpty()) {
            textPaint.typeface = normal
            textPaint.textSize = 8.4f * d
            textPaint.color = Color.parseColor("#CBD5E1")
            canvas.drawText(row.leftSub, x, nameBase, textPaint)
        }

        // Right team, mirrored: the sub-score, the name, then the logo (or a colour dot).
        var xr = box.right - inset
        if (row.rightSub.isNotEmpty()) {
            textPaint.typeface = normal
            textPaint.textSize = 8.4f * d
            textPaint.textAlign = Paint.Align.RIGHT
            textPaint.color = Color.parseColor("#CBD5E1")
            canvas.drawText(row.rightSub, xr, nameBase, textPaint)
            xr -= textPaint.measureText(row.rightSub) + gap
        }
        textPaint.typeface = bold
        textPaint.textSize = 9.4f * d
        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.color = Color.WHITE
        canvas.drawText(row.rightName, xr, nameBase, textPaint)
        xr -= textPaint.measureText(row.rightName) + gap
        drawIcon(canvas, row.rightLogo, row.rightColor, xr - icon, line1, icon)

        // Score or kick-off word in the middle.
        textPaint.typeface = if (row.centerIsScore) bold else normal
        textPaint.textSize = (if (row.centerIsScore) 10.5f else 9.4f) * d
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = Color.WHITE
        canvas.drawText(row.centerText, box.centerX(), nameBase, textPaint)

        // Status line under it: the minute, full time, the start time or the cricket result.
        textPaint.typeface = normal
        textPaint.textSize = 8.2f * d
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = row.statusColor
        val status = TextUtils.ellipsize(
            row.status, textPaint, box.width() - 2f * inset, TextUtils.TruncateAt.END
        ).toString()
        canvas.drawText(status, box.centerX(), line2 + 3f * d, textPaint)
    }

    // A club logo, or a coloured dot when there is no logo.
    private fun drawIcon(canvas: Canvas, logo: Bitmap?, color: Int, left: Float, cy: Float, size: Float) {
        val rect = RectF(left, cy - size / 2f, left + size, cy + size / 2f)
        if (logo != null) {
            canvas.drawBitmap(logo, null, rect, logoPaint)
        } else {
            dotPaint.color = color
            canvas.drawCircle(rect.centerX(), cy, size / 2f, dotPaint)
        }
    }
}
