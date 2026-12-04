package com.dean.mlbbcoach.vision

import kotlin.math.sqrt

data class IconMatch(val heroId: Int, val score: Double, val margin: Double)

/**
 * Recognises round hero icons (the ban row) by comparing them with the official square hero icons.
 * Ban icons always show the default art (no skins), so a colour-pattern comparison works well:
 * both images are shrunk to 48x48, converted to Lab colour, masked to the inner circle (skipping the
 * red "banned" mark in the bottom-right), and compared with normalised correlation (1.0 = identical).
 */
class IconMatcher(icons: Map<Int, Frame>) {
    private val ids: IntArray
    private val feats: Array<FloatArray>

    init {
        val entries = icons.entries.sortedBy { it.key }
        ids = entries.map { it.key }.toIntArray()
        feats = entries.map { (_, f) -> feature(f, 0.0, 0.0, f.width.toDouble(), f.height.toDouble()) }.toTypedArray()
    }

    val size: Int get() = ids.size

    /** Best match for the round icon centred at (cx, cy) px with radius r px. */
    fun match(frame: Frame, cx: Double, cy: Double, r: Double): IconMatch? {
        if (ids.isEmpty()) return null
        val q = feature(frame, cx - r, cy - r, 2 * r, 2 * r)
        var best = -2.0; var second = -2.0; var bestId = -1
        for (i in ids.indices) {
            val s = dot(q, feats[i])
            if (s > best) { second = best; best = s; bestId = ids[i] } else if (s > second) second = s
        }
        return IconMatch(bestId, best, best - second)
    }

    companion object {
        const val N = 48
        private val MASK: BooleanArray = BooleanArray(N * N).also { m ->
            val c = (N - 1) / 2.0
            val rr = (0.85 * N / 2) * (0.85 * N / 2)
            for (y in 0 until N) for (x in 0 until N) {
                val inCircle = (x - c) * (x - c) + (y - c) * (y - c) < rr
                val banMark = x > N * 0.6 && y > N * 0.6
                m[y * N + x] = inCircle && !banMark
            }
        }
        private val MASKED = MASK.count { it }

        internal fun feature(f: Frame, x0: Double, y0: Double, w: Double, h: Double): FloatArray {
            val lab = Frame.toLab(f.sample(x0, y0, w, h, N, N))
            val v = FloatArray(MASKED * 3)
            var k = 0
            for (p in 0 until N * N) if (MASK[p]) {
                v[k++] = lab[p * 3]; v[k++] = lab[p * 3 + 1]; v[k++] = lab[p * 3 + 2]
            }
            // centre each channel, then scale to unit length
            for (ch in 0 until 3) {
                var mean = 0.0
                var i = ch; while (i < v.size) { mean += v[i]; i += 3 }
                mean /= MASKED
                i = ch; while (i < v.size) { v[i] = (v[i] - mean).toFloat(); i += 3 }
            }
            var norm = 0.0
            for (x in v) norm += x * x
            val inv = (1.0 / (sqrt(norm) + 1e-6)).toFloat()
            for (i in v.indices) v[i] *= inv
            return v
        }

        private fun dot(a: FloatArray, b: FloatArray): Double {
            var s = 0.0
            for (i in a.indices) s += a[i] * b[i]
            return s
        }
    }
}
