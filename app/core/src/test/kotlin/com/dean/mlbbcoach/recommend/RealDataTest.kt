package com.dean.mlbbcoach.recommend

import com.dean.mlbbcoach.data.CoachData
import com.dean.mlbbcoach.data.Lane
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Smoke test against the real JSON in /data (written by the Python pipeline). Skipped if absent. */
class RealDataTest {
    private val dir = File(System.getProperty("repoDataDir") ?: "../../data")

    private fun load(): CoachData {
        assumeTrue("no /data folder", File(dir, CoachData.HEROES).exists())
        return CoachData.parse { name -> File(dir, name).takeIf { it.exists() }?.readText() }
    }

    @Test fun `real data parses and every lane gives three suggestions`() {
        val data = load()
        val r = Recommender(data)
        for (lane in Lane.entries) {
            val recs = r.recommend(DraftState(myLane = lane))
            assertEquals("lane $lane", 3, recs.size)
            assertTrue(recs.all { it.hero.id in data.pool(lane) })
            assertTrue(recs.all { it.build != null })
        }
    }

    @Test fun `realistic mid-draft scenario`() {
        val data = load()
        fun id(name: String) = data.heroes.first { it.name == name }.id
        val state = DraftState(
            myLane = Lane.EXP,
            bans = listOf(id("Masha"), id("Marcel"), id("Argus"), id("Khufra"), id("Diggie")),
            allyPicks = listOf(id("Miya"), id("Ling")),
            enemyPicks = listOf(id("Estes"), id("Fanny"), id("Tigreal")),
        )
        val recs = Recommender(data).recommend(state)
        recs.forEach { println("${it.hero.name} ${it.score.display}: ${it.reasonLine} | ${it.adapted?.items} | ${it.adapted?.changes}") }
        assertEquals(3, recs.size)
        assertTrue(recs.none { it.hero.id in state.unavailable })
        // Estes heals -> every suggested build must end up with an anti-heal item (already there or swapped in)
        val antiHeal = RecommenderConfig.default().items.rules.first { it.id == "anti_heal" }.satisfiedBy.toSet()
        recs.forEach { r -> assertTrue("${r.hero.name}: ${r.adapted?.items}", r.adapted!!.items.any { it in antiHeal }) }
    }

    @Test fun `every rank has data and changes the advice`() {
        val data = load()
        assertEquals(com.dean.mlbbcoach.data.Rank.entries.toList(), data.availableRanks)
        val state = DraftState(myLane = Lane.ROAM)
        val tops = com.dean.mlbbcoach.data.Rank.entries.associateWith { rk ->
            val r = Recommender(data.forRank(rk))
            val bans = InsightBuilder(r).bans(state)
            println("$rk picks=${r.recommend(state).map { it.hero.name }} bans=${bans.map { "${it.hero.name} (${it.reason})" }}")
            r.recommend(state).map { it.hero.id }
        }
        assertTrue("ranks should not all give identical picks", tops.values.toSet().size > 1)
    }
}
