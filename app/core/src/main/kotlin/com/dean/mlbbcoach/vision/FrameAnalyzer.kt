package com.dean.mlbbcoach.vision

import com.dean.mlbbcoach.data.Lane

/** Everything recognised on a single frame. Unsure readings are left null rather than guessed. */
data class FrameObservation(
    val isDraftScreen: Boolean,
    val phase: DraftPhase,
    val myTurn: Boolean,
    /** 10 ban slots: 0-4 your team, 5-9 enemy. Null = empty, hidden or unsure. */
    val bans: List<IconMatch?>,
    /** Your row (0-4) on the left side, found by the all-yellow name. */
    val myRow: Int?,
    val laneByRow: List<LaneMatch?>,
    /** From "Proceed to: Exp Lane" at the end of the draft. */
    val finalLane: Lane?,
    val banners: List<Banner>,
    val rowNames: List<String?>,
) {
    val myLane: Lane? get() = finalLane ?: myRow?.let { laneByRow[it]?.lane }
}

/**
 * Reads one frame of the draft screen. Pixel work (bans, lanes, your row) is done here;
 * text comes from the phone's text reader and is passed in as [TextLine]s (may be empty).
 */
class FrameAnalyzer(
    private val cfg: VisionConfig,
    private val icons: IconMatcher,
    private val lanes: LaneReader,
    names: HeroNames,
) {
    private val text = TextParser(cfg, names)

    fun analyze(frame: Frame, lines: List<TextLine> = emptyList()): FrameObservation {
        val lay = cfg.layoutFor(frame.width, frame.height)
        val t = cfg.thresholds
        val w = frame.width.toDouble(); val h = frame.height.toDouble()

        val bans = lay.bans.x.map { bx ->
            icons.match(frame, bx * w, lay.bans.y * h, lay.bans.radius * h)
                ?.takeIf { it.score >= t.banMinScore && it.margin >= t.banMinMargin }
        }

        val rows = lay.allyRows
        val colors = (0 until rows.count).map { i ->
            val nb = rows.nameBox
            val cy = (nb.y + i * rows.pitch) * h
            NameColor.measure(frame, (nb.x0 * w).toInt(), (nb.x1 * w).toInt(),
                (cy - nb.halfHeight * h).toInt(), (cy + nb.halfHeight * h).toInt())
        }
        val yellowRows = colors.indices.filter {
            colors[it].yellowRatio >= t.myNameYellowRatio && colors[it].textPixels >= t.myNameMinPixels
        }
        val myRow = yellowRows.singleOrNull()

        val laneByRow = (0 until rows.count).map { i ->
            val off = i * rows.pitch
            listOf(rows.laneBig, rows.laneSmall).mapNotNull { sq ->
                lanes.read(frame, sq.x * w, (sq.y + off) * h, sq.size * h)
            }.maxByOrNull { it.score }
                ?.takeIf { it.score >= t.laneMinScore && it.margin >= t.laneMinMargin }
        }

        val reading = text.parse(lines, lay)
        val isDraft = reading.phase != DraftPhase.UNKNOWN || bans.count { it != null } >= t.minBansForDraftScreen
        return FrameObservation(isDraft, reading.phase, reading.myTurn, bans, myRow, laneByRow,
            reading.finalLane, reading.banners, reading.rowNames)
    }
}
