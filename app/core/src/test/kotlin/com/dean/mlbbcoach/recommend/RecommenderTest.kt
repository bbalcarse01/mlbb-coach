package com.dean.mlbbcoach.recommend

import com.dean.mlbbcoach.data.Lane
import com.dean.mlbbcoach.data.Matchup
import com.dean.mlbbcoach.data.SynergyPair
import com.dean.mlbbcoach.recommend.TestData.stat
import org.junit.Assert.*
import org.junit.Test

class RecommenderTest {
    private val cfg = RecommenderConfig.default()
    private val exp = DraftState(myLane = Lane.EXP)

    @Test fun `weights from config add up to 1`() {
        val w = cfg.weights
        assertEquals(1.0, w.meta + w.counter + w.synergy + w.compFit + w.comfort, 1e-9)
    }

    @Test fun `only heroes from my lane pool are suggested`() {
        val recs = Recommender(TestData.data(), cfg).recommend(exp)
        assertEquals(setOf(1, 2, 3), recs.map { it.hero.id }.toSet())
        val roam = Recommender(TestData.data(), cfg).recommend(DraftState(myLane = Lane.ROAM))
        assertTrue(roam.all { Lane.ROAM.id in it.hero.lanes })
    }

    @Test fun `banned and picked heroes are never suggested`() {
        val state = exp.copy(bans = listOf(1), enemyPicks = listOf(2))
        val recs = Recommender(TestData.data(), cfg).recommend(state)
        assertEquals(listOf(3), recs.map { it.hero.id })
        val none = Recommender(TestData.data(), cfg).recommend(exp.copy(bans = listOf(1, 2), allyPicks = listOf(3)))
        assertTrue(none.isEmpty())
    }

    @Test fun `returns at most top N`() {
        val recs = Recommender(TestData.data(), cfg).recommend(exp, topN = 2)
        assertEquals(2, recs.size)
    }

    @Test fun `win rate is shrunk toward 50 percent for rarely picked heroes`() {
        // Same 60% win rate; hero 1 is picked often, hero 3 almost never.
        val data = TestData.data(stats = listOf(stat(1, 0.60, pr = 0.05), stat(2, 0.50), stat(3, 0.60, pr = 0.0005)))
        val r = Recommender(data, cfg)
        val popular = r.recommend(exp).first { it.hero.id == 1 }.score.meta
        val rare = r.recommend(exp).first { it.hero.id == 3 }.score.meta
        assertTrue("popular=$popular rare=$rare", popular > rare)
        // Hand calc for the rare one: (0.6*0.0005 + 0.5*0.005) / 0.0055 = 0.50909 -> 0.00909/0.06 = 0.1515
        assertEquals(0.1515, rare, 0.001)
    }

    @Test fun `counter score uses average matchup delta vs revealed enemies`() {
        val data = TestData.data(matchups = listOf(
            Matchup(3, 10, 0.03), Matchup(3, 11, 0.01),   // Rookie beats Ling and Fanny
            Matchup(1, 10, -0.03),                          // Brute loses to Ling
        ))
        val recs = Recommender(data, cfg).recommend(exp.copy(enemyPicks = listOf(10, 11)))
        assertEquals(3, recs.first().hero.id)
        val rookie = recs.first { it.hero.id == 3 }
        assertEquals((0.03 + 0.01) / 2 / 0.03, rookie.score.counter, 1e-9)
        assertTrue(rookie.reasons.first().startsWith("counters Ling & Fanny"))
        val brute = recs.first { it.hero.id == 1 }
        assertTrue(brute.warnings.any { it.startsWith("weak vs Ling") })
    }

    @Test fun `unknown matchups count as neutral`() {
        val recs = Recommender(TestData.data(), cfg).recommend(exp.copy(enemyPicks = listOf(10)))
        assertTrue(recs.all { it.score.counter == 0.0 })
    }

    @Test fun `synergy rewards good teammates and is zero without synergy data`() {
        val pairs = listOf(SynergyPair(1, 14, 0.02))
        val withSyn = Recommender(TestData.data(synergy = pairs), cfg).recommend(exp.copy(allyPicks = listOf(14)))
        val brute = withSyn.first { it.hero.id == 1 }
        assertEquals(1.0, brute.score.synergy, 1e-9)
        assertTrue(brute.reasons.any { it == "combos with Tank" })

        val noSyn = Recommender(TestData.data(synergy = null), cfg).recommend(exp.copy(allyPicks = listOf(14)))
        assertTrue(noSyn.all { it.score.synergy == 0.0 })
    }

    @Test fun `comp fit prefers magic damage when team has none`() {
        // Allies are all physical with a frontline + cc already: Witch (magic) fills the gap.
        val state = exp.copy(allyPicks = listOf(10, 13, 14))
        val recs = Recommender(TestData.data(), cfg).recommend(state)
        assertEquals(2, recs.first().hero.id)
        val witch = recs.first()
        assertTrue(witch.reasons.contains("adds magic dmg"))
        assertEquals(cfg.compFit.magicBonus, witch.score.compFit, 1e-9)
    }

    @Test fun `comp fit penalises stacking magic damage`() {
        val state = exp.copy(allyPicks = listOf(15, 16, 17))
        val witch = Recommender(TestData.data(), cfg).recommend(state).first { it.hero.id == 2 }
        assertTrue(witch.warnings.contains("too much magic dmg"))
        assertTrue(witch.score.compFit < 0.5)
    }

    @Test fun `comp fit is zero before any ally is picked`() {
        val recs = Recommender(TestData.data(), cfg).recommend(exp)
        assertTrue(recs.all { it.score.compFit == 0.0 })
    }

    @Test fun `comfort heroes get a small boost`() {
        val r = Recommender(TestData.data(), cfg)
        val base = r.recommend(exp).first { it.hero.id == 3 }.score.total
        val boosted = r.recommend(exp, comfort = setOf(3)).first { it.hero.id == 3 }.score.total
        assertEquals(cfg.weights.comfort, boosted - base, 1e-9)
    }

    @Test fun `total is the weighted sum and display maps to 0-100`() {
        val data = TestData.data(matchups = listOf(Matchup(1, 10, 0.03)))
        val s = Recommender(data, cfg).recommend(exp.copy(enemyPicks = listOf(10))).first { it.hero.id == 1 }.score
        val w = cfg.weights
        assertEquals(w.meta * s.meta + w.counter * s.counter + w.synergy * s.synergy + w.compFit * s.compFit + w.comfort * s.comfort, s.total, 1e-9)
        assertTrue(s.display in 0..100)
    }

    @Test fun `picks the build for my lane and flags stale builds`() {
        val brute = Recommender(TestData.data(), cfg).recommend(exp).first { it.hero.id == 1 }
        assertEquals("exp", brute.build?.lane)
        assertTrue(brute.buildStale)
        val rookie = Recommender(TestData.data(), cfg).recommend(exp).first { it.hero.id == 3 }
        assertNull(rookie.build)   // no build data -> null, not a crash
    }

    @Test fun `falls back to a generic reason when nothing stands out`() {
        val recs = Recommender(TestData.data(stats = listOf(stat(3, 0.50))), cfg).recommend(exp)
        assertEquals(listOf("safe Exp Lane pick"), recs.first { it.hero.id == 3 }.reasons)
    }

    @Test fun `reason line reads naturally`() {
        val data = TestData.data(matchups = listOf(Matchup(2, 10, 0.03), Matchup(2, 11, 0.02)))
        val witch = Recommender(data, cfg).recommend(exp.copy(enemyPicks = listOf(10, 11), allyPicks = listOf(13))).first { it.hero.id == 2 }
        assertTrue(witch.reasonLine, witch.reasonLine.startsWith("counters Ling & Fanny · adds magic dmg"))
    }

    @Test fun `all-lanes advice puts my lane first then open lanes`() {
        val r = Recommender(TestData.data(), cfg)
        val all = r.recommendAllLanes(exp.copy(allyPicks = listOf(14)))   // Tank -> roam covered
        assertEquals(com.dean.mlbbcoach.data.Lane.EXP, all.first().lane)
        assertEquals(com.dean.mlbbcoach.data.Lane.ROAM, all.last().lane)
        assertTrue(!all.last().open)
        assertEquals(5, all.size)
    }
}
