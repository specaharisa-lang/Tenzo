package com.tenzo.notch

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.floor
import kotlin.math.sqrt

// Surface textures for the moon and the clouds. Each one is built once and kept in memory, so drawing it on every
// frame is cheap. A real moon photo replaces the built moon when a square image named moon_photo is in the drawable folder.
internal object SkyTextures {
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
    fun cloudSprite(baseColor: Int, highlightColor: Int, shadowColor: Int, variant: Int): Bitmap {
        // The alpha of the colour is applied when the sprite is drawn, so one sprite serves every alpha.
        val key = "cloud_" + (baseColor and 0xFFFFFF) + "_" + (highlightColor and 0xFFFFFF) + "_" + (shadowColor and 0xFFFFFF) + "_" + variant
        val cached = cache[key]
        if (cached != null) return cached
        val w = 120
        val h = 72
        val pixels = IntArray(w * h)
        val shift = variant * 0.05f
        val puffs = arrayOf(
            floatArrayOf(-0.56f + shift, 0.10f, 0.36f),
            floatArrayOf(-0.20f, -0.14f, 0.48f),
            floatArrayOf(0.20f - shift, -0.08f, 0.44f),
            floatArrayOf(0.58f, 0.12f, 0.34f),
            floatArrayOf(0.02f, 0.16f, 0.40f)
        )
        val alphaScale = 1f
        for (y in 0 until h) {
            for (x in 0 until w) {
                val u = (x + 0.5f) / w * 2f - 1f
                val v = (y + 0.5f) / h * 2f - 1f
                var field = 0f
                for (p in puffs) {
                    val dx = u - p[0]
                    val dy = v - p[1]
                    val f = 1f - sqrt(dx * dx + dy * dy) / p[2]
                    if (f > field) field = f
                }
                field += (fbm(u * 2.2f + variant, v * 2.2f, 41 + variant, 3) - 0.5f) * 0.42f
                if (v > 0.22f) field -= (v - 0.22f) * 1.6f
                val a = smoothStep(0.02f, 0.30f, field)
                if (a <= 0f) {
                    pixels[y * w + x] = Color.TRANSPARENT
                    continue
                }
                val t = (v + 1f) / 2f
                val tone = fbm(u * 5f, v * 5f, 53, 2) - 0.5f
                val mixed = lerpRgb(lerpRgb(highlightColor, baseColor, smoothStep(0f, 0.55f, t)), shadowColor, smoothStep(0.55f, 1f, t))
                val r = (Color.red(mixed) + tone * 14f).toInt().coerceIn(0, 255)
                val g = (Color.green(mixed) + tone * 14f).toInt().coerceIn(0, 255)
                val b = (Color.blue(mixed) + tone * 14f).toInt().coerceIn(0, 255)
                val alpha = (a * alphaScale * 255f).toInt().coerceIn(0, 255)
                pixels[y * w + x] = Color.argb(alpha, r, g, b)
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
