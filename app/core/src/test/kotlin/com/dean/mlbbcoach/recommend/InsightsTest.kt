package com.dean.mlbbcoach.recommend

import com.dean.mlbbcoach.data.*
import com.dean.mlbbcoach.recommend.TestData.stat
import org.junit.Assert.*
import org.junit.Test

class InsightsTest {
    private val cfg = RecommenderConfig.default()
    private val exp = DraftState(myLane = Lane.EXP)

    @Test fun `rank view swaps stats, counters and team-ups`() {
        val mythic = RankData("mythic", "Mythic", TestData.GEN,
            stats = listOf(stat(1, 0.40), stat(2, 0.60), stat(3, 0.50)),
            matchups = listOf(Matchup(2, 10, 0.04)), pairs = listOf(SynergyPair(2, 14, 0.03)))
        val data = TestData.data(ranks = RanksFile(1, TestData.GEN, listOf(mythic)))
        assertEquals(listOf(Rank.MYTHIC, Rank.GLORY), data.availableRanks)
        val m = data.forRank(Rank.MYTHIC)
        assertEquals(0.60, m.stat(2)!!.winRate, 1e-9)
        assertEquals(0.04, m.matchup(2, 10), 1e-9)
        assertEquals(0.0, data.matchup(2, 10), 1e-9)          // Glory unchanged
        assertSame(data, m.forRank(Rank.GLORY))
        assertSame(data, data.forRank(Rank.EPIC))             // no Epic data -> Glory
        assertEquals(2, Recommender(m, cfg).recommend(exp).first().hero.id)
    }

    @Test fun `ban suggestions prefer strong, banned heroes and skip taken ones`() {
        val stats = listOf(stat(1, 0.52), stat(2, 0.52), stat(3, 0.52), stat(10, 0.58, 0.02, 0.6), stat(11, 0.50))
        val data = TestData.data(stats = stats)
        val bans = InsightBuilder(Recommender(data, cfg)).bans(exp)
        assertEquals("Ling", bans.first().hero.name)
        assertTrue(bans.first().reason, bans.first().reason.contains("60% bans"))
        val after = InsightBuilder(Recommender(data, cfg)).bans(exp.copy(bans = listOf(10)))
        assertTrue(after.none { it.hero.id == 10 })
    }

    @Test fun `counter tip lists answers from my lane and warns about losers`() {
        val data = TestData.data(matchups = listOf(Matchup(3, 10, 0.03), Matchup(13, 10, 0.05), Matchup(1, 10, -0.03)))
        val tip = InsightBuilder(Recommender(data, cfg)).counterTip(TestData.ling, exp.copy(enemyPicks = listOf(10)))
        assertEquals(listOf("Rookie"), tip.yourLane.map { it.hero.name })
        assertEquals(listOf("Archer", "Rookie"), tip.anyLane.map { it.hero.name })
        assertEquals(listOf("Brute"), tip.avoid.map { it.hero.name })
    }

    @Test fun `team reports call out damage mix, healing and combos`() {
        val data = TestData.data(synergy = listOf(SynergyPair(10, 11, 0.02)))
        val ins = InsightBuilder(Recommender(data, cfg)).build(
            exp.copy(enemyPicks = listOf(10, 11, 13, 12), allyPicks = listOf(15, 16)))
        assertTrue(ins.enemy.lines.toString(), ins.enemy.lines.contains("physical-heavy → armor"))
        assertTrue(ins.enemy.lines.any { it.startsWith("healing (Healer)") })
        assertEquals(listOf("Ling + Fanny +2.0%"), ins.enemy.combos)
        assertTrue(ins.ally.lines.containsAll(listOf("no physical damage", "no frontline")))
    }

    @Test fun `recommendation carries draft totals`() {
        val data = TestData.data(matchups = listOf(Matchup(2, 10, 0.03), Matchup(2, 11, 0.02)), synergy = listOf(SynergyPair(2, 14, 0.01)))
        val w = Recommender(data, cfg).recommend(exp.copy(enemyPicks = listOf(10, 11), allyPicks = listOf(14))).first { it.hero.id == 2 }
        assertEquals(0.05, w.vsEnemies, 1e-9)
        assertEquals(0.01, w.withTeam, 1e-9)
    }
}
