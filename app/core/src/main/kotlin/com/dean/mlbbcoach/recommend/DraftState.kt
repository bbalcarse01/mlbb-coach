package com.dean.mlbbcoach.recommend

import com.dean.mlbbcoach.data.Lane

/**
 * What is known about the draft right now. Hero ids only.
 * [allyPicks] excludes the owner's own slot (that's what we're recommending).
 * In Phase 1 the owner fills this by hand; later the screen recognizer fills it.
 */
data class DraftState(
    val myLane: Lane = Lane.EXP,
    val bans: List<Int> = emptyList(),
    val allyPicks: List<Int> = emptyList(),
    val enemyPicks: List<Int> = emptyList(),
) {
    /** Every hero that can no longer be picked. */
    val unavailable: Set<Int> get() = (bans + allyPicks + enemyPicks).toSet()
}
