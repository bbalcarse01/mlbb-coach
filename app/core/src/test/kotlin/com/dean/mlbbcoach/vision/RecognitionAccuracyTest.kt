package com.dean.mlbbcoach.vision

import com.dean.mlbbcoach.data.Lane
import com.dean.mlbbcoach.vision.VisionTestSupport.idOf
import kotlinx.serialization.json.*
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Runs recognition on every labelled screenshot in /test-data and checks it against labels.json.
 * Targets from CLAUDE.md: >=95% hero per slot, >=98% role detection.
 */
class RecognitionAccuracyTest {

    private class Score(val name: String) {
        var ok = 0; var total = 0; val misses = mutableListOf<String>()
        fun add(pass: Boolean, what: String) { total++; if (pass) ok++ else misses += what }
        val pct get() = if (total == 0) 100.0 else 100.0 * ok / total
        override fun toString() = "%-14s %3d/%-3d %6.1f%%".format(name, ok, total, pct) +
            (if (misses.isEmpty()) "" else "   misses: " + misses.joinToString("; "))
    }

    @Test fun `recognition meets the accuracy targets on test-data`() {
        val analyzer = VisionTestSupport.analyzer()
        val labels = VisionTestSupport.labels
        val games = labels["games"]!!.jsonObject
        val shots = labels["shots"]!!.jsonObject

        val bans = Score("ban slots"); val row = Score("my row"); val lane = Score("my lane")
        val phase = Score("phase"); val banner = Score("pick banners"); val turn = Score("your turn")
        val names = VisionTestSupport.data.heroes.associate { it.id to it.slug }

        // Screenshots may be kept out of git (privacy); skip cleanly where they're absent (e.g. CI).
        val present = shots.keys.filter { File(VisionTestSupport.testData, it).exists() }
        org.junit.Assume.assumeTrue("no test screenshots present", present.isNotEmpty())

        for ((file, shotEl) in shots) {
            if (file !in present) continue
            val shot = shotEl.jsonObject
            val game = games[file.substringBefore("_shot")]!!.jsonObject
            val frame = VisionTestSupport.loadFrame(File(VisionTestSupport.testData, file))
            val obs = analyzer.analyze(frame, VisionTestSupport.ocr[file].orEmpty())

            // bans: label "" = must be empty, null = covered (anything but a wrong hero)
            val expected = game["bans"]!!.jsonArray.map { it.jsonPrimitive.contentOrNull }.toMutableList<String?>()
            shot["bans_override"]?.jsonObject?.forEach { (k, v) -> expected[k.toInt()] = (v as? JsonPrimitive)?.contentOrNull }
            expected.forEachIndexed { i, exp ->
                val got = obs.bans[i]?.heroId?.let { names[it] }
                when (exp) {
                    null -> if (got != null) {
                        val correct = got == game["bans"]!!.jsonArray[i].jsonPrimitive.content
                        if (!correct) bans.add(false, "$file#$i covered slot read as $got")
                    }
                    "" -> bans.add(got == null, "$file#$i should be empty, got $got")
                    else -> bans.add(got == exp, "$file#$i want $exp got $got")
                }
            }

            row.add(obs.myRow == game["my_row"]!!.jsonPrimitive.int, "$file got ${obs.myRow}")
            val wantLane = Lane.fromId(game["my_lane"]!!.jsonPrimitive.content)
            lane.add(obs.myLane == wantLane, "$file got ${obs.myLane}")

            val wantPhase = DraftPhase.valueOf(shot["phase"]!!.jsonPrimitive.content.uppercase())
            phase.add(obs.phase == wantPhase, "$file want $wantPhase got ${obs.phase}")

            shot["my_turn"]?.let { turn.add(obs.myTurn == it.jsonPrimitive.boolean, "$file got ${obs.myTurn}") }
            shot["final_lane"]?.let { lane.add(obs.finalLane == Lane.fromId(it.jsonPrimitive.content), "$file final lane ${obs.finalLane}") }

            shot["banners"]?.jsonArray?.forEach { b ->
                val o = b.jsonObject
                val want = Banner(idOf(o["hero"]!!.jsonPrimitive.content),
                    Side.valueOf(o["side"]!!.jsonPrimitive.content.uppercase()), o["slot"]!!.jsonPrimitive.int, "")
                banner.add(obs.banners.any { it.copy(playerText = "") == want }, "$file want ${o} got ${obs.banners}")
            }
            // no invented banners
            if (shot["banners"] == null) banner.add(obs.banners.isEmpty(), "$file unexpected ${obs.banners}")
        }

        val report = listOf(bans, row, lane, phase, banner, turn)
        println("\n=== Recognition accuracy on test-data ===")
        report.forEach { println(it) }

        assertTrue("ban slots: $bans", bans.pct >= 95.0)
        assertTrue("my row: $row", row.pct >= 98.0)
        assertTrue("my lane: $lane", lane.pct >= 98.0)
        assertTrue("phase: $phase", phase.pct >= 90.0)
        assertTrue("banners: $banner", banner.pct >= 90.0)
    }
}
