package com.tenzo.notch

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager

// A short notice shown inside the closed (compact) notch for a few seconds.
// It is a small separate window placed exactly over the notch, so the main notch view is not changed.
class CompactNoticeOverlay(private val context: Context) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private var shown: NoticeView? = null
    private val removeRunnable = Runnable { remove() }

    fun show(appLabel: String, title: String, widthPx: Int, heightPx: Int, xPx: Int, yPx: Int, durationMs: Long) {
        remove()
        val notice = NoticeView(context, appLabel, title)
        val params = WindowManager.LayoutParams(
            widthPx,
            heightPx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = xPx
            y = yPx
        }
        try {
            windowManager.addView(notice, params)
            shown = notice
            notice.animate().alpha(1f).setDuration(160L).start()
            handler.postDelayed(removeRunnable, durationMs)
        } catch (ignored: Exception) {
            shown = null
        }
    }

    fun remove() {
        handler.removeCallbacks(removeRunnable)
        val current = shown ?: return
        shown = null
        try {
            windowManager.removeView(current)
        } catch (ignored: Exception) {
        }
    }

    private class NoticeView(context: Context, private val appLabel: String, private val title: String) : View(context) {
        private val density = resources.displayMetrics.density
        private val rect = RectF()
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#8E8E93") }
        private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.DEFAULT_BOLD
        }

        init {
            alpha = 0f
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            rect.set(0f, 0f, w, h)
            canvas.drawRoundRect(rect, h / 2f, h / 2f, bgPaint)
            val padX = 14f * density
            val maxWidth = w - padX * 2f
            labelPaint.textSize = 9f * density
            titlePaint.textSize = 12.5f * density
            canvas.drawText(fit(appLabel, labelPaint, maxWidth), padX, h * 0.40f, labelPaint)
            canvas.drawText(fit(title, titlePaint, maxWidth), padX, h * 0.80f, titlePaint)
        }

        // Shortens the text with "..." so it fits the width.
        private fun fit(text: String, paint: Paint, maxWidth: Float): String {
            if (paint.measureText(text) <= maxWidth) return text
            var end = text.length
            while (end > 1 && paint.measureText(text.substring(0, end) + "...") > maxWidth) end--
            return text.substring(0, end) + "..."
        }
    }
}
