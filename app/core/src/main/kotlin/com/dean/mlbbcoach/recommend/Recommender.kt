package com.dean.mlbbcoach.recommend

import com.dean.mlbbcoach.data.Build
import com.dean.mlbbcoach.data.CoachData
import com.dean.mlbbcoach.data.Hero
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Score parts, each roughly in -1..+1 before weighting. */
data class ScoreBreakdown(
    val meta: Double,
    val counter: Double,
    val synergy: Double,
    val compFit: Double,
    val comfort: Double,
    /** Weighted sum, -1..+1. */
    val total: Double,
) {
    /** 0..100 for display (50 = neutral). */
    val display: Int get() = (50 + 50 * total).roundToInt().coerceIn(0, 100)
}

data class Recommendation(
    val hero: Hero,
    val score: ScoreBreakdown,
    /** Short positive reasons, best first: "counters Ling and Fanny", "team lacks magic damage". */
    val reasons: List<String>,
    /** Things to watch out for: "countered by Khufra". */
    val warnings: List<String>,
    val build: Build?,
    val buildStale: Boolean,
    val adapted: AdaptedBuild?,
) {
    /** The one-liner shown in the notification. */
    val reasonLine: String get() = reasons.joinToString(", ")
}

/**
 * v1 scoring from CLAUDE.md:
 *   score = w_meta*meta + w_counter*counter + w_synergy*synergy + w_comp*comp_fit + w_comfort*comfort
 * Only heroes in the owner's lane pool that are still available are considered.
 */
class Recommender(
    private val data: CoachData,
    private val cfg: RecommenderConfig = RecommenderConfig.default(),
) {
    fun recommend(state: DraftState, comfort: Set<Int> = emptySet(), topN: Int = cfg.topN): List<Recommendation> {
        val taken = state.unavailable
        val allies = state.allyPicks.mapNotNull(data::hero)
        val enemies = state.enemyPicks.mapNotNull(data::hero)
        val candidates = data.pool(state.myLane).filter { it !in taken }.mapNotNull(data::hero)

        return candidates
            .map { score(it, allies, enemies, it.id in comfort, state) }
            .sortedWith(
                compareByDescending<Recommendation> { it.score.total }
                    .thenByDescending { data.stat(it.hero.id)?.winRate ?: 0.0 }
                    .thenBy { it.hero.id }
            )
            .take(topN)
    }

    /** Scores one candidate. Public so the UI/tests can explain any hero, not just the top 3. */
    fun score(hero: Hero, allies: List<Hero>, enemies: List<Hero>, isComfort: Boolean, state: DraftState): Recommendation {
        val reasons = mutableListOf<Pair<String, Double>>()  // text to strength, for ordering
        val warnings = mutableListOf<String>()
        val w = cfg.weights

        // ---- meta: Glory+ win rate shrunk toward 50% by pick rate, small ban-rate boost ----
        val stat = data.stat(hero.id)
        val meta = if (stat == null) 0.0 else {
            val m = cfg.meta
            val shrunk = (stat.winRate * stat.pickRate + 0.5 * m.priorPickRate) / (stat.pickRate + m.priorPickRate)
            val banBoost = m.banBoostMax * (stat.banRate / m.banRateCap).coerceIn(0.0, 1.0)
            ((shrunk - 0.5 + banBoost) / m.winRateScale).coerceIn(-1.0, 1.0)
        }
        if (stat != null && meta >= cfg.reasons.strongMeta) {
            reasons += "strong Glory+ win rate (${pct(stat.winRate)})" to w.meta * meta
        }
        if (stat != null && stat.banRate >= cfg.reasons.highBanRate) {
            reasons += "often banned in Glory+ (${pct(stat.banRate)})" to w.meta * 0.3
        }

        // ---- counter: average matchup delta vs revealed enemies ----
        val vs = enemies.map { it to data.matchup(hero.id, it.id) }
        val counter = if (vs.isEmpty()) 0.0 else (vs.sumOf { it.second } / vs.size / cfg.counter.scale).coerceIn(-1.0, 1.0)
        val beats = vs.filter { it.second >= cfg.reasons.minCounterDelta }.sortedByDescending { it.second }
        if (beats.isNotEmpty()) {
            reasons += "counters ${names(beats.map { it.first })}" to w.counter * beats.sumOf { it.second } / cfg.counter.scale
        }
        vs.filter { it.second <= cfg.reasons.warnCounteredDelta }.sortedBy { it.second }.forEach {
            warnings += "countered by ${it.first.name} (${signedPct(it.second)})"
        }

        // ---- synergy: average pair delta with revealed allies ----
        val with = allies.map { it to data.synergy(hero.id, it.id) }
        val synergy = if (with.isEmpty() || !data.hasSynergy) 0.0
            else (with.sumOf { it.second } / with.size / cfg.synergy.scale).coerceIn(-1.0, 1.0)
        val friends = with.filter { it.second >= cfg.reasons.minSynergyDelta }.sortedByDescending { it.second }
        if (friends.isNotEmpty() && data.hasSynergy) {
            reasons += "pairs well with ${names(friends.map { it.first })}" to w.synergy * friends.sumOf { it.second } / cfg.synergy.scale
        }

        // ---- comp fit: does this hero fill a team gap? ----
        val (compFit, compReasons, compWarnings) = compFit(hero, allies)
        compReasons.forEach { reasons += it to w.compFit * cfg.compFit.magicBonus }
        warnings += compWarnings

        // ---- comfort ----
        val comfort = if (isComfort) 1.0 else 0.0
        if (isComfort) reasons += "one of your comfort heroes" to w.comfort

        val total = w.meta * meta + w.counter * counter + w.synergy * synergy + w.compFit * compFit + w.comfort * comfort
        val ordered = reasons.sortedByDescending { abs(it.second) }.map { it.first }.distinct().take(cfg.reasons.maxReasons)

        val heroBuilds = data.builds(hero.id)
        val build = heroBuilds?.builds?.let { list -> list.firstOrNull { it.lane == state.myLane.id } ?: list.firstOrNull() }
        return Recommendation(
            hero = hero,
            score = ScoreBreakdown(meta, counter, synergy, compFit, comfort, total),
            reasons = ordered.ifEmpty { listOf("solid ${state.myLane.label} pick") },
            warnings = warnings,
            build = build,
            buildStale = heroBuilds?.stale ?: false,
            adapted = build?.let { ItemAdapter.adapt(it, hero, enemies, cfg.items) },
        )
    }

    private fun compFit(hero: Hero, allies: List<Hero>): Triple<Double, List<String>, List<String>> {
        val c = cfg.compFit
        if (allies.size < c.minAlliesForGaps) return Triple(0.0, emptyList(), emptyList())
        var fit = 0.0
        val reasons = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        val magic = allies.count { it.dealsMagic }
        val physical = allies.count { it.dealsPhysical }

        if (magic == 0 && hero.dealsMagic) { fit += c.magicBonus; reasons += "team lacks magic damage" }
        if (physical == 0 && hero.dealsPhysical) { fit += c.physicalBonus; reasons += "team lacks physical damage" }
        if (allies.none { it.isFrontline } && hero.isFrontline) { fit += c.frontlineBonus; reasons += "team needs a frontline" }
        if (allies.none { it.hasCc } && hero.hasCc) { fit += c.ccBonus; reasons += "adds crowd control" }
        if (hero.damageType == "magic" && magic >= c.stackLimit) {
            fit -= c.stackPenalty; warnings += "team already has a lot of magic damage"
        }
        if (hero.damageType == "physical" && physical >= c.stackLimit) {
            fit -= c.stackPenalty; warnings += "team already has a lot of physical damage"
        }
        return Triple(fit.coerceIn(-1.0, 1.0), reasons, warnings)
    }

    private fun names(heroes: List<Hero>): String = when (heroes.size) {
        0 -> ""
        1 -> heroes[0].name
        else -> "${heroes[0].name} and ${heroes[1].name}"
    }

    private fun pct(x: Double) = String.format(Locale.US, "%.1f%%", x * 100)
    private fun signedPct(x: Double) = String.format(Locale.US, "%+.1f%%", x * 100)
}
