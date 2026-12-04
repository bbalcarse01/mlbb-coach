package com.dean.mlbbcoach.vision

import kotlin.math.max
import kotlin.math.pow

/**
 * A screen frame or image as packed ARGB ints (same layout as Android's Bitmap.getPixels).
 * Pure Kotlin so recognition can be unit-tested on a PC.
 */
class Frame(val width: Int, val height: Int, val argb: IntArray) {
    init { require(argb.size == width * height) }

    fun r(x: Int, y: Int) = (argb[y * width + x] shr 16) and 0xFF
    fun g(x: Int, y: Int) = (argb[y * width + x] shr 8) and 0xFF
    fun b(x: Int, y: Int) = argb[y * width + x] and 0xFF

    /**
     * Area-average resample of the rectangle (x0,y0,w,h) to outW x outH.
     * Returns RGB floats 0..1, row-major, 3 per pixel. Parts outside the frame are clamped.
     */
    fun sample(x0: Double, y0: Double, w: Double, h: Double, outW: Int, outH: Int): FloatArray {
        val out = FloatArray(outW * outH * 3)
        val sx = w / outW
        val sy = h / outH
        for (oy in 0 until outH) {
            val ya = (y0 + oy * sy).toInt().coerceIn(0, height - 1)
            val yb = max(ya + 1, (y0 + (oy + 1) * sy).toInt()).coerceIn(1, height)
            for (ox in 0 until outW) {
                val xa = (x0 + ox * sx).toInt().coerceIn(0, width - 1)
                val xb = max(xa + 1, (x0 + (ox + 1) * sx).toInt()).coerceIn(1, width)
                var r = 0L; var g = 0L; var b = 0L
                for (y in ya until yb) {
                    var i = y * width + xa
                    for (x in xa until xb) {
                        val p = argb[i++]
                        r += (p shr 16) and 0xFF; g += (p shr 8) and 0xFF; b += p and 0xFF
                    }
                }
                val n = ((yb - ya) * (xb - xa)).toFloat() * 255f
                val o = (oy * outW + ox) * 3
                out[o] = r / n; out[o + 1] = g / n; out[o + 2] = b / n
            }
        }
        return out
    }

    companion object {
        /** sRGB (0..1) to CIE Lab, in place on a 3-per-pixel array. */
        fun toLab(rgb: FloatArray): FloatArray {
            val out = FloatArray(rgb.size)
            fun lin(c: Float) = if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()
            fun f(t: Float) = if (t > 0.008856f) Math.cbrt(t.toDouble()).toFloat() else 7.787f * t + 16f / 116f
            var i = 0
            while (i < rgb.size) {
                val r = lin(rgb[i]); val g = lin(rgb[i + 1]); val b = lin(rgb[i + 2])
                val x = (0.4124f * r + 0.3576f * g + 0.1805f * b) / 0.95047f
                val y = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val z = (0.0193f * r + 0.1192f * g + 0.9505f * b) / 1.08883f
                val fx = f(x); val fy = f(y); val fz = f(z)
                out[i] = 116f * fy - 16f
                out[i + 1] = 500f * (fx - fy)
                out[i + 2] = 200f * (fy - fz)
                i += 3
            }
            return out
        }
    }
}
