package com.dean.mlbbcoach.vision

import kotlinx.serialization.json.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Plays a recorded draft through recognition + tracker, frame by frame, like recording mode will.
 * Only runs when given frames:  gradlew -PcoreOnly :core:test --tests '*ReplayTest*' -PreplayDir=<folder>
 * The folder holds 1-fps frames (f001.jpg...) and ocr.json from tools/ocr_windows.ps1.
 */
class ReplayTest {
    @Test fun `replay a recorded draft`() {
        val dir = System.getProperty("replayDir").orEmpty()
        assumeTrue("no -PreplayDir given", dir.isNotBlank() && File(dir).isDirectory)
        val ocrRoot = Json.parseToJsonElement(File(dir, "ocr.json").readText().trimStart('﻿')).jsonObject
        val analyzer = VisionTestSupport.analyzer()
        val names = VisionTestSupport.data.heroes.associate { it.id to it.name }
        val tracker = DraftTracker()

        for (f in File(dir).listFiles { x -> x.name.endsWith(".jpg") }!!.sortedBy { it.name }) {
            val frame = VisionTestSupport.loadFrame(f)
            val raw = ocrRoot[f.name]
            val arr = when (raw) { is JsonArray -> raw; is JsonObject -> JsonArray(listOf(raw)); else -> JsonArray(emptyList()) }
            val lines = arr.map { e ->
                val o = e.jsonObject; val b = o["box"]!!.jsonArray.map { it.jsonPrimitive.int }
                TextLine.fromPixels(o["text"]!!.jsonPrimitive.content, b[0], b[1], b[2], b[3], frame.width, frame.height)
            }
            val obs = analyzer.analyze(frame, lines)
            val changed = tracker.update(obs)
            val bn = obs.banners.joinToString { "${names[it.heroId]}->${it.side}${it.slot?.plus(1) ?: "?"}" }
            if (changed || bn.isNotEmpty()) {
                val s = tracker.snapshot()
                println("${f.name} draft=${obs.isDraftScreen} ${obs.phase}${if (obs.myTurn) " YOUR-TURN" else ""} banners[$bn] " +
                    "| bans=${s.bans.map { it?.let(names::get) ?: "-" }} ally=${s.allyPicks.map { it?.let(names::get) ?: "-" }} " +
                    "enemy=${s.enemyPicks.map { it?.let(names::get) ?: "-" }} me=row${s.myRow?.plus(1)} ${s.myLane}")
            }
        }
    }
}
