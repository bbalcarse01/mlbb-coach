package com.dean.mlbbcoach.vision

import com.dean.mlbbcoach.data.Lane
import com.dean.mlbbcoach.recommend.DraftState

/** The draft as remembered across frames. */
data class DraftSnapshot(
    val bans: List<Int?>,          // 10 slots: 0-4 your team, 5-9 enemy
    val allyPicks: List<Int?>,     // by row 0-4 (includes your own row)
    val enemyPicks: List<Int?>,    // by row 0-4
    val unplacedAllyPicks: List<Int>, // ally heroes seen whose row couldn't be matched
    val myRow: Int?,
    val myLane: Lane?,
    val phase: DraftPhase,
    val myTurn: Boolean,
    val done: Boolean,
    val extraEnemyPicks: List<Int> = emptyList(), // enemy heroes whose slot was later re-read as another hero
) {
    /** The hero you locked in yourself (your own row), if seen. */
    val myPick: Int? get() = myRow?.let { allyPicks[it] }

    fun toDraftState(fallbackLane: Lane = Lane.EXP): DraftState {
        val allies = allyPicks.filterIndexed { i, id -> id != null && i != myRow }.filterNotNull() + unplacedAllyPicks
        return DraftState(
            myLane = myLane ?: fallbackLane,
            bans = bans.filterNotNull().distinct(),
            allyPicks = allies.distinct(),
            enemyPicks = (enemyPicks.filterNotNull() + extraEnemyPicks).distinct(),
        )
    }
}

/**
 * Combines frame-by-frame observations into one draft. Hero-name banners only show for a second or
 * two, so what was seen is remembered; things briefly covered (a menu, the status bar) are not
 * forgotten. A ban slot only changes if a different hero is seen twice in a row.
 * [update] returns true only when something the coach cares about changed (debounce for alerts).
 */
class DraftTracker(private val rows: Int = 5) {
    private val bans = arrayOfNulls<Int>(10)
    private val banPending = arrayOfNulls<Int>(10)
    private val ally = arrayOfNulls<Int>(rows)
    private val enemy = arrayOfNulls<Int>(rows)
    private val unplaced = linkedSetOf<Int>()
    private val extraEnemy = linkedSetOf<Int>()
    private val myRowVotes = IntArray(rows)
    private val laneVotes = mutableMapOf<Lane, Int>()
    private var finalLane: Lane? = null
    private var phase = DraftPhase.UNKNOWN
    private var myTurn = false
    private var done = false

    fun reset() {
        bans.fill(null); banPending.fill(null); ally.fill(null); enemy.fill(null); unplaced.clear(); extraEnemy.clear()
        myRowVotes.fill(0); laneVotes.clear(); finalLane = null
        phase = DraftPhase.UNKNOWN; myTurn = false; done = false
    }

    fun update(o: FrameObservation): Boolean {
        if (!o.isDraftScreen) return false
        val before = snapshot()

        o.bans.forEachIndexed { i, m ->
            val id = m?.heroId ?: return@forEachIndexed
            when {
                bans[i] == null || bans[i] == id -> { bans[i] = id; banPending[i] = null }
                banPending[i] == id -> { bans[i] = id; banPending[i] = null }
                else -> banPending[i] = id
            }
        }
        o.myRow?.let { myRowVotes[it]++ }
        val row = myRow()
        if (row != null) o.laneByRow[row]?.let { laneVotes.merge(it.lane, 1, Int::plus) }
        o.finalLane?.let { finalLane = it }

        for (b in o.banners) {
            when (b.side) {
                Side.ENEMY -> if (b.slot != null) {
                    // Never silently lose a hero: if a slot gets a different hero, keep the old one too.
                    val old = enemy[b.slot]
                    enemy[b.slot] = b.heroId
                    if (old != null && old != b.heroId && old !in enemy) extraEnemy += old
                    extraEnemy.remove(b.heroId)
                }
                Side.ALLY -> if (b.slot != null) {
                    val old = ally[b.slot]
                    ally[b.slot] = b.heroId; unplaced.remove(b.heroId)
                    if (old != null && old != b.heroId && old !in ally) unplaced += old
                } else if (b.heroId !in ally) unplaced += b.heroId
            }
        }
        if (o.phase != DraftPhase.UNKNOWN) phase = o.phase
        myTurn = o.myTurn
        if (o.phase == DraftPhase.DONE) done = true

        val after = snapshot()
        return after.toDraftState() != before.toDraftState() || after.myTurn != before.myTurn || after.done != before.done
    }

    private fun myRow(): Int? {
        val m = myRowVotes.max()
        return if (m == 0) null else myRowVotes.indexOfFirst { it == m }
    }

    fun snapshot() = DraftSnapshot(
        bans.toList(), ally.toList(), enemy.toList(), unplaced.toList(), myRow(),
        finalLane ?: laneVotes.maxByOrNull { it.value }?.key, phase, myTurn, done, extraEnemy.toList(),
    )
}
