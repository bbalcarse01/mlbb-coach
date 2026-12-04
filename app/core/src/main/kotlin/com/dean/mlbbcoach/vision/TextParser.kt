package com.dean.mlbbcoach.vision

import com.dean.mlbbcoach.data.Hero
import com.dean.mlbbcoach.data.Lane
import kotlin.math.max
import kotlin.math.min

/** One line of text from the on-device text reader. Box is in fractions of the frame (0..1). */
data class TextLine(val text: String, val x0: Double, val y0: Double, val x1: Double, val y1: Double) {
    val cy get() = (y0 + y1) / 2
    val height get() = y1 - y0

    companion object {
        fun fromPixels(text: String, l: Int, t: Int, r: Int, b: Int, width: Int, height: Int) =
            TextLine(text, l.toDouble() / width, t.toDouble() / height, r.toDouble() / width, b.toDouble() / height)
    }
}

enum class DraftPhase { BAN, ALLY_PICK, ENEMY_PICK, DONE, UNKNOWN }

enum class Side { ALLY, ENEMY }

/** "Brody / Jael." — a hero was just locked in by that player. slot = row 0..4 on that side, if known. */
data class Banner(val heroId: Int, val side: Side, val slot: Int?, val playerText: String)

/** Fuzzy hero-name lookup that tolerates small OCR mistakes ("lori" vs "Iori", "Chang e"). */
class HeroNames(heroes: List<Hero>) {
    private val keys = heroes.map { it.id to norm(it.name) }.filter { it.second.length >= 3 }

    data class Hit(val heroId: Int, val similarity: Double)

    fun find(text: String): Hit? {
        val q = norm(text)
        if (q.length < 3) return null
        var best: Hit? = null
        for ((id, k) in keys) {
            val s = similarity(q, k)
            if (best == null || s > best.similarity) best = Hit(id, s)
        }
        return best
    }

    companion object {
        /** lowercase letters/digits only; letters OCR often confuses are folded together. */
        fun norm(s: String): String = buildString {
            for (c in s.lowercase()) when {
                c == 'i' || c == 'l' || c == '1' || c == '|' -> append('l')
                c == '0' -> append('o')
                c.isLetterOrDigit() -> append(c)
            }
        }

        fun similarity(a: String, b: String): Double {
            if (a.isEmpty() && b.isEmpty()) return 1.0
            return 1.0 - levenshtein(a, b).toDouble() / max(a.length, b.length)
        }

        fun levenshtein(a: String, b: String): Int {
            var prev = IntArray(b.length + 1) { it }
            var cur = IntArray(b.length + 1)
            for (i in 1..a.length) {
                cur[0] = i
                for (j in 1..b.length) {
                    val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                    cur[j] = min(min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
                }
                val t = prev; prev = cur; cur = t
            }
            return prev[b.length]
        }
    }
}

/** What the text on one frame tells us. */
data class TextReading(
    val phase: DraftPhase,
    val myTurn: Boolean,
    val finalLane: Lane?,
    val banners: List<Banner>,
    val rowNames: List<String?>,
)

/**
 * Turns text-reader output into draft facts: the phase title at the top, "Your Turn To Pick",
 * "Proceed to: Exp Lane", and the hero/player banner shown when someone locks in.
 */
class TextParser(private val cfg: VisionConfig, private val names: HeroNames) {

    fun parse(lines: List<TextLine>, layout: Layout): TextReading {
        val tr = layout.text
        val all = lines.joinToString(" ") { it.text }.lowercase()

        val title = lines.filter { it.y0 < tr.titleMaxY && it.x1 > tr.titleX0 && it.x0 < tr.titleX1 }
            .joinToString(" ") { it.text }.lowercase()
        val phase = when {
            "proceed to" in title || "starting soon" in title -> DraftPhase.DONE
            "ban" in title -> DraftPhase.BAN
            "enemy" in title -> DraftPhase.ENEMY_PICK
            "ally" in title -> DraftPhase.ALLY_PICK
            else -> DraftPhase.UNKNOWN
        }
        val finalLane = if (phase == DraftPhase.DONE) laneFromText(title.substringAfter("proceed to", "")) else null

        // Player names next to each ally row (clan tag included, e.g. "DG Jael.")
        val rowNames = (0 until layout.allyRows.count).map { i ->
            val y = layout.allyRows.nameBox.y + i * layout.allyRows.pitch
            lines.filter { it.x0 < tr.rowNameMaxX && kotlin.math.abs(it.cy - y) < tr.rowNameTolerance }
                .minByOrNull { kotlin.math.abs(it.cy - y) }?.text
        }

        val banners = if (phase == DraftPhase.DONE) emptyList() else findBanners(lines, tr, rowNames)
        // "Your Turn To Pick" only flashes briefly; the hero grid's Confirm button stays while you choose.
        // The open hero grid (many 3-4 digit hero power numbers) means the same.
        val confirm = lines.any { it.text.trim().equals("confirm", ignoreCase = true) }
        val gridNumbers = lines.count { POWER.matches(it.text.trim()) }
        val myTurn = "your turn" in all || (phase == DraftPhase.ALLY_PICK && (confirm || gridNumbers >= 6))
        return TextReading(phase, myTurn, finalLane, banners, rowNames)
    }

    private fun findBanners(lines: List<TextLine>, tr: TextRegions, rowNames: List<String?>): List<Banner> {
        val center = lines.filter { it.x0 >= tr.bannerX0 && it.x1 <= tr.bannerX1 && it.cy in tr.bannerY0..tr.bannerY1 }
        val out = mutableListOf<Banner>()
        for (l in center) {
            val hit = names.find(l.text) ?: continue
            if (hit.similarity < cfg.thresholds.heroNameMinSimilarity) continue
            // the player's name sits right under the hero name
            val below = center.filter { p ->
                p !== l && p.y0 >= l.y1 - 0.2 * l.height && p.y0 - l.y1 < 2.0 * l.height &&
                    min(p.x1, l.x1) - max(p.x0, l.x0) > 0
            }.minByOrNull { it.y0 } ?: continue
            val (side, slot) = playerSlot(below.text, rowNames) ?: continue
            out += Banner(hit.heroId, side, slot, below.text)
        }
        return out
    }

    /** "Player 3" → enemy row 2; otherwise the closest-matching ally name. */
    internal fun playerSlot(text: String, rowNames: List<String?>): Pair<Side, Int?>? {
        PLAYER.find(text.lowercase())?.let { return Side.ENEMY to it.groupValues[1].toInt() - 1 }
        if (text.contains("selecting", ignoreCase = true)) return null
        val p = playerKey(text)
        if (p.length < 2) return null
        var bestI = -1; var best = 0.0
        rowNames.forEachIndexed { i, rn ->
            if (rn == null) return@forEachIndexed
            val full = playerKey(rn)
            val noTag = playerKey(rn.trim().substringAfter(' ', rn))
            val s = maxOf(HeroNames.similarity(p, full), HeroNames.similarity(p, noTag),
                if (full.endsWith(p) && p.length >= 3) 1.0 else 0.0)
            if (s > best) { best = s; bestI = i }
        }
        return if (best >= cfg.thresholds.playerNameMinSimilarity) Side.ALLY to bestI else Side.ALLY to null
    }

    companion object {
        private val PLAYER = Regex("""player\s*([1-5])""")
        private val POWER = Regex("""\d{3,4}""")

        private fun playerKey(s: String) = HeroNames.norm(s.replace("...", "").replace("…", ""))

        fun laneFromText(s: String): Lane? {
            val t = s.lowercase()
            return when {
                "exp" in t -> Lane.EXP
                "gold" in t -> Lane.GOLD
                "mid" in t -> Lane.MID
                "roam" in t -> Lane.ROAM
                "jung" in t -> Lane.JUNGLE
                else -> null
            }
        }
    }
}
