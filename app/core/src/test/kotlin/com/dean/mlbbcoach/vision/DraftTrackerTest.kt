package com.dean.mlbbcoach.vision

import com.dean.mlbbcoach.data.Lane
import org.junit.Assert.*
import org.junit.Test

class DraftTrackerTest {
    private fun obs(
        bans: List<Int?> = List(10) { null },
        myRow: Int? = 1,
        lane: Lane? = Lane.EXP,
        banners: List<Banner> = emptyList(),
        phase: DraftPhase = DraftPhase.ALLY_PICK,
        myTurn: Boolean = false,
        draft: Boolean = true,
        finalLane: Lane? = null,
    ) = FrameObservation(
        isDraftScreen = draft, phase = phase, myTurn = myTurn,
        bans = bans.map { id -> id?.let { IconMatch(it, 0.9, 0.4) } },
        myRow = myRow,
        laneByRow = List(5) { if (it == myRow && lane != null) LaneMatch(lane, 0.95, 0.3) else null },
        finalLane = finalLane, banners = banners, rowNames = List(5) { null },
    )

    @Test fun `remembers bans and picks after they disappear from view`() {
        val t = DraftTracker()
        t.update(obs(bans = listOf(1, 2, 3, null, null, 4, 5, null, null, null)))
        t.update(obs(banners = listOf(Banner(10, Side.ENEMY, 0, "Player 1"))))
        t.update(obs(banners = listOf(Banner(11, Side.ALLY, 3, "Jael."))))
        t.update(obs())   // menu open / nothing readable
        val s = t.snapshot().toDraftState()
        assertEquals(listOf(1, 2, 3, 4, 5), s.bans)
        assertEquals(listOf(10), s.enemyPicks)
        assertEquals(listOf(11), s.allyPicks)
        assertEquals(Lane.EXP, s.myLane)
    }

    @Test fun `own pick is not counted as an ally pick`() {
        val t = DraftTracker()
        t.update(obs(myRow = 1, banners = listOf(Banner(20, Side.ALLY, 1, "me"))))
        assertTrue(t.snapshot().toDraftState().allyPicks.isEmpty())
        assertEquals(20, t.snapshot().allyPicks[1])
    }

    @Test fun `a ban slot only changes after a different hero is seen twice`() {
        val t = DraftTracker()
        t.update(obs(bans = listOf(7) + List(9) { null }))
        t.update(obs(bans = listOf(8) + List(9) { null }))     // one odd frame (animation)
        assertEquals(7, t.snapshot().bans[0])
        t.update(obs(bans = listOf(8) + List(9) { null }))
        assertEquals(8, t.snapshot().bans[0])
    }

    @Test fun `update reports changes only when the draft changes`() {
        val t = DraftTracker()
        assertTrue(t.update(obs(bans = listOf(1) + List(9) { null })))
        assertFalse(t.update(obs(bans = listOf(1) + List(9) { null })))
        assertTrue(t.update(obs(myTurn = true)))
        assertFalse(t.update(obs(myTurn = true)))
        assertFalse(t.update(obs(draft = false, myTurn = false)))   // non-draft frames are ignored
    }

    @Test fun `your row is decided by majority and final lane wins`() {
        val t = DraftTracker()
        t.update(obs(myRow = 2, lane = Lane.GOLD))
        t.update(obs(myRow = 2, lane = Lane.GOLD))
        t.update(obs(myRow = 0, lane = Lane.MID))
        assertEquals(2, t.snapshot().myRow)
        assertEquals(Lane.GOLD, t.snapshot().myLane)
        t.update(obs(myRow = 2, phase = DraftPhase.DONE, finalLane = Lane.ROAM))
        assertEquals(Lane.ROAM, t.snapshot().myLane)
        assertTrue(t.snapshot().done)
    }

    @Test fun `ally banner with unknown row is still counted`() {
        val t = DraftTracker()
        t.update(obs(banners = listOf(Banner(30, Side.ALLY, null, "???"))))
        assertEquals(listOf(30), t.snapshot().toDraftState().allyPicks)
    }
}
