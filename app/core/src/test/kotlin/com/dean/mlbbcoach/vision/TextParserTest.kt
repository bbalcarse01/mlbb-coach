package com.dean.mlbbcoach.vision

import com.dean.mlbbcoach.data.Lane
import com.dean.mlbbcoach.recommend.TestData
import org.junit.Assert.*
import org.junit.Test

class TextParserTest {
    private val cfg = VisionConfig.default()
    private val layout = cfg.layouts.first()
    private val heroes = TestData.all + listOf(
        TestData.hero(50, "Granger", listOf("Marksman"), listOf("gold"), "physical"),
        TestData.hero(51, "Chang'e", listOf("Mage"), listOf("mid"), "magic"),
    )
    private val parser = TextParser(cfg, HeroNames(heroes))

    // pixel helper on a 2608x1200 screen
    private fun line(t: String, l: Int, top: Int, r: Int, b: Int) = TextLine.fromPixels(t, l, top, r, b, 2608, 1200)

    private val rows = listOf(
        line("Karen.Timid-39", 206, 296, 417, 319),
        line("MAD teoveyou", 168, 486, 359, 517),
        line("DG Arkyn", 168, 677, 300, 707),
        line("DG Jael.", 168, 868, 280, 898),
        line("DG Josh erp...", 168, 1059, 360, 1089),
    )

    @Test fun `reads phase titles`() {
        assertEquals(DraftPhase.BAN, parser.parse(listOf(line("Second Ban Phase", 1133, 19, 1475, 50)), layout).phase)
        assertEquals(DraftPhase.ENEMY_PICK, parser.parse(listOf(line("Enemy Te", 1145, 21, 1300, 50), line("Pick", 1394, 19, 1460, 50)), layout).phase)
        assertEquals(DraftPhase.ALLY_PICK, parser.parse(listOf(line("Ally Team Pick", 1170, 19, 1430, 50)), layout).phase)
        val done = parser.parse(listOf(line("The match is starting soon. Proceed to: Exp Lane", 976, 24, 1630, 60)), layout)
        assertEquals(DraftPhase.DONE, done.phase)
        assertEquals(Lane.EXP, done.finalLane)
    }

    @Test fun `enemy banner maps Player N to enemy row`() {
        val r = parser.parse(rows + listOf(line("Granger", 1488, 530, 1620, 580), line("Player 5", 1540, 627, 1660, 660)), layout)
        assertEquals(listOf(Banner(50, Side.ENEMY, 4, "Player 5")), r.banners)
    }

    @Test fun `ally banner matches player name without clan tag`() {
        val r = parser.parse(rows + listOf(line("Granger", 1558, 528, 1700, 580), line("Jael.", 1546, 627, 1620, 660)), layout)
        assertEquals(Side.ALLY, r.banners.single().side)
        assertEquals(3, r.banners.single().slot)
    }

    @Test fun `selecting hero line is not a banner and tolerant hero names`() {
        val r = parser.parse(rows + listOf(line("Josh erp...", 1200, 687, 1340, 720), line("Selecting hero", 1185, 747, 1360, 780)), layout)
        assertTrue(r.banners.isEmpty())
        assertEquals(51, HeroNames(heroes).find("Chang e")!!.heroId)
        assertEquals("DG Jael.", r.rowNames[3])
    }

    @Test fun `your turn is detected anywhere`() {
        assertTrue(parser.parse(listOf(line("Z;Your Turn To Pick", 1016, 571, 1560, 620)), layout).myTurn)
    }
}
