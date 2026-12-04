package com.dean.mlbbcoach.vision

import com.dean.mlbbcoach.data.Lane
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class LaneMatch(val lane: Lane, val score: Double, val margin: Double)

/**
 * Reads the white lane symbol (E, $, slash, Z, claw) in a player's row.
 * The symbol is cut out by brightness, trimmed to its bounding box and shrunk to 20x20, so the big
 * icon (before the player picks) and the small one (after) compare against the same template.
 */
class LaneReader(private val templates: Map<Lane, BooleanArray>) {

    fun read(frame: Frame, cx: Double, cy: Double, size: Double): LaneMatch? {
        val g = glyph(frame, cx, cy, size) ?: return null
        val scored = templates.map { (lane, t) -> lane to similarity(g, t) }.sortedByDescending { it.second }
        if (scored.isEmpty()) return null
        val second = scored.getOrNull(1)?.second ?: 0.0
        return LaneMatch(scored[0].first, scored[0].second, scored[0].second - second)
    }

    companion object {
        const val G = 20

        fun default(): LaneReader = parse(VisionConfig.resource("vision/lane_glyphs.json"))

        /** lane_glyphs.json: { "exp": ["0101...", ...20 rows], ... } */
        fun parse(text: String): LaneReader {
            val obj = Json.parseToJsonElement(text).jsonObject
            val t = obj.mapNotNull { (k, v) ->
                val lane = Lane.fromId(k) ?: return@mapNotNull null
                val rows = v.jsonArray.map { it.jsonPrimitive.content }
                lane to BooleanArray(G * G) { rows[it / G][it % G] == '1' }
            }.toMap()
            return LaneReader(t)
        }

        private fun similarity(a: BooleanArray, b: BooleanArray): Double {
            var same = 0
            for (i in a.indices) if (a[i] == b[i]) same++
            return same.toDouble() / a.size
        }

        /** Light, low-saturation pixels inside the icon, trimmed and scaled to G x G. */
        internal fun glyph(f: Frame, cx: Double, cy: Double, size: Double): BooleanArray? {
            val h = (size * 0.40).toInt()
            val x0 = (cx - h).toInt().coerceAtLeast(0); val x1 = (cx + h).toInt().coerceAtMost(f.width)
            val y0 = (cy - h).toInt().coerceAtLeast(0); val y1 = (cy + h).toInt().coerceAtMost(f.height)
            val w = x1 - x0; val hh = y1 - y0
            if (w < 8 || hh < 8) return null
            val lum = FloatArray(w * hh); val sat = IntArray(w * hh)
            for (y in 0 until hh) for (x in 0 until w) {
                val r = f.r(x0 + x, y0 + y); val g = f.g(x0 + x, y0 + y); val b = f.b(x0 + x, y0 + y)
                lum[y * w + x] = (r + g + b) / 3f
                sat[y * w + x] = maxOf(r, g, b) - minOf(r, g, b)
            }
            val sorted = lum.sortedArray()
            val t = (sorted.last() + sorted[sorted.size / 2]) / 2f
            var minX = w; var maxX = -1; var minY = hh; var maxY = -1; var count = 0
            val fg = BooleanArray(w * hh)
            for (i in fg.indices) if (lum[i] > t && sat[i] < 70) {
                fg[i] = true; count++
                val x = i % w; val y = i / w
                if (x < minX) minX = x; if (x > maxX) maxX = x
                if (y < minY) minY = y; if (y > maxY) maxY = y
            }
            if (count < 20) return null
            val bw = maxX - minX + 1; val bh = maxY - minY + 1
            // area-average into G x G, foreground if more than half covered
            return BooleanArray(G * G) { i ->
                val gx = i % G; val gy = i / G
                val sx0 = minX + gx * bw / G; val sx1 = maxOf(sx0 + 1, minX + (gx + 1) * bw / G)
                val sy0 = minY + gy * bh / G; val sy1 = maxOf(sy0 + 1, minY + (gy + 1) * bh / G)
                var on = 0; var n = 0
                for (y in sy0 until sy1) for (x in sx0 until sx1) { n++; if (fg[y * w + x]) on++ }
                on * 2 > n
            }
        }
    }
}

/**
 * Your own name is drawn fully in yellow; other players' names are light blue-white, with only the
 * clan tag at the front in gold. So we look at the right half of the text only: warm (yellow) there
 * means it's you.
 */
object NameColor {
    data class RowColor(val yellowRatio: Double, val textPixels: Int)

    fun measure(f: Frame, x0: Int, x1: Int, y0: Int, y1: Int): RowColor {
        val xs = ArrayList<Int>(); val warm = ArrayList<Boolean>()
        for (y in y0.coerceAtLeast(0) until y1.coerceAtMost(f.height))
            for (x in x0.coerceAtLeast(0) until x1.coerceAtMost(f.width)) {
                val r = f.r(x, y); val g = f.g(x, y); val b = f.b(x, y)
                if (maxOf(r, g, b) < 165) continue                    // background, not text
                val isWarm = r - b > 50 && g - b > 30                 // yellow / gold
                // white / pale-blue text; the saturated blue "your turn" highlight behind a row is not text
                val isCool = b >= r - 10 && r > 150 && maxOf(r, g, b) - minOf(r, g, b) < 80
                if (isWarm || isCool) { xs += x; warm += isWarm }
            }
        if (xs.isEmpty()) return RowColor(0.0, 0)
        val mid = (xs.min() + xs.max()) / 2
        var n = 0; var w = 0
        for (i in xs.indices) if (xs[i] > mid) { n++; if (warm[i]) w++ }
        return RowColor(if (n == 0) 0.0 else w.toDouble() / n, n)
    }
}
