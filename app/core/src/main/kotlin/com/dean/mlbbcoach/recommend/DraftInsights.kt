package com.dean.mlbbcoach.recommend

import com.dean.mlbbcoach.data.Hero
import com.dean.mlbbcoach.data.Lane
import java.util.Locale
import kotlin.math.abs

/** A hero worth banning at your rank, with a short reason. */
data class BanAdvice(val hero: Hero, val threat: Double, val reason: String)

/** A hero and a win-rate change (0.031 = +3.1%). */
data class HeroDelta(val hero: Hero, val delta: Double)

/** How to answer one enemy hero. */
data class CounterTip(
    val enemy: Hero,
    /** Best answers from your lane's pool (still available). */
    val yourLane: List<HeroDelta>,
    /** Best answers from any lane (still available). */
    val anyLane: List<HeroDelta>,
    /** Your lane's heroes that lose to it. */
    val avoid: List<HeroDelta>,
)

/** One team's make-up in short lines, e.g. "3 physical · 1 magic", "no frontline". */
data class TeamReport(val lines: List<String>, val combos: List<String>)

/** Everything for the Bans / Counter / Draft panels. */
data class DraftInsights(
    val bans: List<BanAdvice>,
    val counters: List<CounterTip>,
    val enemy: TeamReport,
    val ally: TeamReport,
    /** Average win-rate change of your picks vs their picks (known pairs). Positive = your draft is favoured. */
    val draftEdge: Double?,
)

/**
 * Builds the ban suggestions, per-enemy counter tips and the whole-draft report.
 * Uses the same rank-specific data as the [Recommender]. Tunables live in weights.json ("bans", "insights").
 */
class InsightBuilder(private val rec: Recommender) {
    private val data = rec.data
    private val cfg = rec.cfg

    fun build(state: DraftState): DraftInsights {
        val allies = state.allyPicks.mapNotNull(data::hero)
        val enemies = state.enemyPicks.mapNotNull(data::hero)
        return DraftInsights(
            bans = bans(state),
            counters = enemies.map { counterTip(it, state) },
            enemy = report(enemies, enemyView = true),
            ally = report(allies, enemyView = false),
            draftEdge = edge(allies, enemies),
        )
    }

    /** Strong at your rank, often banned, and/or beats the heroes you'd play in your lane. */
    fun bans(state: DraftState): List<BanAdvice> {
        val b = cfg.bans
        val taken = state.unavailable
        val myPool = data.pool(state.myLane).filter { it !in taken }
        return data.heroes.filter { it.id !in taken }.map { h ->
            val stat = data.stat(h.id)
            val meta = rec.metaScore(h.id)
            val ban = stat?.banRate ?: 0.0
            // How much this hero hurts your lane's options, on average (only losses count).
            val hurts = if (myPool.isEmpty()) 0.0
                else myPool.sumOf { (-data.matchup(it, h.id)).coerceAtLeast(0.0) } / myPool.size / cfg.counter.scale
            val threat = b.wMeta * meta + b.wBanRate * ban + b.wCountersMyLane * hurts.coerceAtMost(1.0)
            val parts = mutableListOf<String>()
            if (stat != null) parts += "${pct0(stat.winRate)} WR"
            if (ban >= cfg.reasons.highBanRate) parts += "${pct0(ban)} bans"
            if (hurts >= 0.15) parts += "beats your ${state.myLane.label.removeSuffix(" Lane")} picks"
            BanAdvice(h, threat, parts.joinToString(" · "))
        }.sortedByDescending { it.threat }.take(b.topN)
    }

    fun counterTip(enemy: Hero, state: DraftState): CounterTip {
        val n = cfg.insights
        val taken = state.unavailable
        val myPool = data.pool(state.myLane)
        val all = data.heroes.filter { it.id !in taken }.map { HeroDelta(it, data.matchup(it.id, enemy.id)) }
        val good = all.filter { it.delta >= cfg.reasons.minCounterDelta }.sortedByDescending { it.delta }
        return CounterTip(
            enemy = enemy,
            yourLane = good.filter { it.hero.id in myPool }.take(n.countersPerEnemy),
            anyLane = good.take(n.countersPerEnemy),
            avoid = all.filter { it.hero.id in myPool && it.delta <= cfg.reasons.warnCounteredDelta }
                .sortedBy { it.delta }.take(n.avoidPerEnemy),
        )
    }

    fun report(team: List<Hero>, enemyView: Boolean): TeamReport {
        if (team.isEmpty()) return TeamReport(emptyList(), emptyList())
        val heavy = cfg.insights.heavyDamageCount
        val phys = team.count { it.dealsPhysical }
        val magic = team.count { it.dealsMagic }
        val front = team.count { it.isFrontline }
        val cc = team.count { it.hasCc }
        val sustain = team.filter { it.hasSustain }
        val lines = mutableListOf<String>()
        lines += "$phys physical · $magic magic"
        if (enemyView) {
            if (phys >= heavy) lines += "physical-heavy → armor"
            if (magic >= heavy) lines += "magic-heavy → magic defense"
            if (sustain.isNotEmpty()) lines += "healing (${sustain.joinToString { it.name }}) → anti-heal"
            if (front == 0 && team.size >= 3) lines += "no frontline → dive their backline"
            if (cc == 0 && team.size >= 3) lines += "little CC → play aggressive"
        } else {
            if (team.size >= 2 && magic == 0) lines += "no magic damage"
            if (team.size >= 2 && phys == 0) lines += "no physical damage"
            if (team.size >= 2 && front == 0) lines += "no frontline"
            if (team.size >= 3 && cc == 0) lines += "no crowd control"
        }
        val combos = mutableListOf<String>()
        if (data.hasSynergy) {
            for (i in team.indices) for (j in i + 1 until team.size) {
                val d = data.synergy(team[i].id, team[j].id)
                if (abs(d) >= cfg.reasons.minSynergyDelta) combos += "${team[i].name} + ${team[j].name} ${signedPct(d)}"
            }
        }
        return TeamReport(lines, combos)
    }

    /** Average matchup of every ally vs every enemy (pairs with no data count as even). */
    private fun edge(allies: List<Hero>, enemies: List<Hero>): Double? {
        if (allies.isEmpty() || enemies.isEmpty()) return null
        var sum = 0.0
        for (a in allies) for (e in enemies) sum += data.matchup(a.id, e.id)
        return sum / (allies.size * enemies.size)
    }

    companion object {
        fun pct0(x: Double): String = String.format(Locale.US, "%.0f%%", x * 100)
        fun signedPct(x: Double): String = String.format(Locale.US, "%+.1f%%", x * 100)
    }
}

/** Short lane name ("Exp", "Gold", ...). */
val Lane.short: String get() = label.removeSuffix(" Lane")
