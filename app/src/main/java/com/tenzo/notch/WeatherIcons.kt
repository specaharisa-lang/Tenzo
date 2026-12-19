package com.tenzo.notch

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

// Weather icons for the notch, in the style of the iPhone weather symbols: a sun with rays, a crescent moon at night,
// a cloud for cloudy skies, a cloud with rain, drizzle, snow, hail or a lightning bolt, and lines for fog, haze and wind.
// Each icon is drawn inside a square of side 2r around (cx, cy), so one call works for every size.
internal object WeatherIcons {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val path = Path()

    private val cloudTop = Color.parseColor("#F5F7FA")
    private val cloudGrey = Color.parseColor("#AEB8C4")
    private val sunCore = Color.parseColor("#FFD60A")
    private val rainBlue = Color.parseColor("#5AC8FA")
    private val moonLight = Color.parseColor("#E5E5EA")
    private val fogGrey = Color.parseColor("#C7CED8")
    private val hazeSand = Color.parseColor("#E8C979")

    // Draws the icon of one weather condition. Conditions without a symbol of their own draw a cloud.
    fun draw(canvas: Canvas, condition: String, cx: Float, cy: Float, r: Float, night: Boolean) {
        if (r <= 0.5f) return
        when (condition) {
            "sunny", "golden_hour", "clear" -> if (night) moon(canvas, cx, cy, r) else sun(canvas, cx, cy, r)
            "night_clear", "stargazing" -> moon(canvas, cx, cy, r)
            "partly_cloudy" -> {
                if (night) moon(canvas, cx + r * 0.22f, cy - r * 0.22f, r * 0.78f) else sun(canvas, cx + r * 0.24f, cy - r * 0.24f, r * 0.74f)
                cloud(canvas, cx - r * 0.18f, cy + r * 0.22f, r * 0.86f, cloudTop)
            }
            "clouds", "grey_sky" -> cloud(canvas, cx, cy, r, cloudGrey)
            "rain", "moderate_rain" -> {
                cloud(canvas, cx, cy - r * 0.22f, r * 0.9f, cloudGrey)
                rainDrops(canvas, cx, cy, r, 3)
            }
            "drizzle" -> {
                cloud(canvas, cx, cy - r * 0.22f, r * 0.9f, cloudGrey)
                dots(canvas, cx, cy, r, rainBlue)
            }
            "thunder", "storm" -> {
                cloud(canvas, cx, cy - r * 0.22f, r * 0.9f, cloudGrey)
                bolt(canvas, cx, cy, r)
            }
            "snow" -> {
                cloud(canvas, cx, cy - r * 0.22f, r * 0.9f, cloudTop)
                snowflakes(canvas, cx, cy, r)
            }
            "hail" -> {
                cloud(canvas, cx, cy - r * 0.22f, r * 0.9f, cloudGrey)
                dots(canvas, cx, cy, r, Color.WHITE)
            }
            "fog" -> {
                cloud(canvas, cx, cy - r * 0.35f, r * 0.8f, cloudGrey)
                fogLines(canvas, cx, cy, r)
            }
            "mist" -> fogLines(canvas, cx, cy, r)
            "haze", "dust" -> {
                sun(canvas, cx, cy - r * 0.1f, r * 0.7f, hazeSand)
                hazeLines(canvas, cx, cy, r)
            }
            "windy" -> windLines(canvas, cx, cy, r)
            else -> cloud(canvas, cx, cy, r, cloudGrey)
        }
    }

    private fun sun(canvas: Canvas, cx: Float, cy: Float, r: Float, core: Int = sunCore) {
        // A soft glow, the rays, then the disc with a bright centre and a warm edge.
        fill.shader = RadialGradient(
            cx, cy, r * 1.7f,
            intArrayOf(Color.argb(110, 255, 226, 90), Color.argb(0, 255, 226, 90)),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r * 1.7f, fill)
        fill.shader = null
        stroke.color = core
        stroke.strokeWidth = max(r * 0.13f, 1f)
        for (i in 0 until 8) {
            val a = (i * PI / 4.0).toFloat()
            canvas.drawLine(cx + cos(a) * r * 1.2f, cy + sin(a) * r * 1.2f, cx + cos(a) * r * 1.52f, cy + sin(a) * r * 1.52f, stroke)
        }
        fill.shader = RadialGradient(
            cx - r * 0.25f, cy - r * 0.25f, r * 1.25f,
            intArrayOf(Color.rgb(255, 255, 246), core, Color.rgb(255, 128, 20)),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r, fill)
        fill.shader = null
    }

    private fun moon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val disc = Path().apply { addCircle(cx, cy, r, Path.Direction.CW) }
        val bite = Path().apply { addCircle(cx + r * 0.42f, cy - r * 0.2f, r * 0.84f, Path.Direction.CW) }
        path.reset()
        path.op(disc, bite, Path.Op.DIFFERENCE)
        fill.color = moonLight
        canvas.drawPath(path, fill)
    }

    private fun cloud(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
        fill.color = color
        canvas.drawCircle(cx - r * 0.42f, cy + r * 0.12f, r * 0.40f, fill)
        canvas.drawCircle(cx - r * 0.02f, cy - r * 0.16f, r * 0.52f, fill)
        canvas.drawCircle(cx + r * 0.48f, cy + r * 0.10f, r * 0.42f, fill)
        canvas.drawRoundRect(RectF(cx - r * 0.82f, cy + r * 0.12f, cx + r * 0.90f, cy + r * 0.52f), r * 0.2f, r * 0.2f, fill)
    }

    private fun rainDrops(canvas: Canvas, cx: Float, cy: Float, r: Float, count: Int) {
        stroke.color = rainBlue
        stroke.strokeWidth = max(r * 0.12f, 1f)
        for (i in 0 until count) {
            val x = cx + (i - (count - 1) / 2f) * r * 0.42f
            canvas.drawLine(x + r * 0.10f, cy + r * 0.56f, x - r * 0.06f, cy + r * 0.92f, stroke)
        }
    }

    private fun dots(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
        fill.color = color
        for (i in 0 until 3) {
            val x = cx + (i - 1) * r * 0.42f
            canvas.drawCircle(x, cy + r * 0.72f, r * 0.10f, fill)
        }
    }

    private fun bolt(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        path.reset()
        path.moveTo(cx + r * 0.10f, cy + r * 0.30f)
        path.lineTo(cx - r * 0.22f, cy + r * 0.72f)
        path.lineTo(cx - r * 0.02f, cy + r * 0.72f)
        path.lineTo(cx - r * 0.14f, cy + r * 1.02f)
        path.lineTo(cx + r * 0.22f, cy + r * 0.60f)
        path.lineTo(cx + r * 0.02f, cy + r * 0.60f)
        path.lineTo(cx + r * 0.16f, cy + r * 0.30f)
        path.close()
        fill.color = sunCore
        canvas.drawPath(path, fill)
    }

    private fun snowflakes(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        stroke.color = Color.WHITE
        stroke.strokeWidth = max(r * 0.09f, 1f)
        val spots = arrayOf(Pair(-0.46f, 0.80f), Pair(0f, 0.92f), Pair(0.46f, 0.80f))
        for (spot in spots) {
            val sx = cx + spot.first * r
            val sy = cy + spot.second * r
            val arm = r * 0.16f
            for (k in 0 until 3) {
                val a = (k * PI / 3.0).toFloat()
                canvas.drawLine(sx - cos(a) * arm, sy - sin(a) * arm, sx + cos(a) * arm, sy + sin(a) * arm, stroke)
            }
        }
    }

    private fun fogLines(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        stroke.color = fogGrey
        stroke.strokeWidth = max(r * 0.14f, 1f)
        canvas.drawLine(cx - r * 0.78f, cy + r * 0.30f, cx + r * 0.78f, cy + r * 0.30f, stroke)
        canvas.drawLine(cx - r * 0.56f, cy + r * 0.62f, cx + r * 0.80f, cy + r * 0.62f, stroke)
    }

    private fun hazeLines(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        stroke.color = hazeSand
        stroke.strokeWidth = max(r * 0.12f, 1f)
        canvas.drawLine(cx - r * 0.8f, cy + r * 0.55f, cx + r * 0.8f, cy + r * 0.55f, stroke)
        canvas.drawLine(cx - r * 0.5f, cy + r * 0.86f, cx + r * 0.6f, cy + r * 0.86f, stroke)
    }

    private fun windLines(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        stroke.color = cloudTop
        stroke.strokeWidth = max(r * 0.14f, 1f)
        path.reset()
        path.moveTo(cx - r * 0.85f, cy - r * 0.28f)
        path.quadTo(cx - r * 0.2f, cy - r * 0.46f, cx + r * 0.55f, cy - r * 0.2f)
        canvas.drawPath(path, stroke)
        path.reset()
        path.moveTo(cx - r * 0.7f, cy + r * 0.12f)
        path.quadTo(cx, cy - r * 0.02f, cx + r * 0.8f, cy + r * 0.12f)
        canvas.drawPath(path, stroke)
        path.reset()
        path.moveTo(cx - r * 0.4f, cy + r * 0.52f)
        path.quadTo(cx + r * 0.1f, cy + r * 0.40f, cx + r * 0.6f, cy + r * 0.56f)
        canvas.drawPath(path, stroke)
    }
}
