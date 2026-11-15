package com.dean.mlbbcoach.recommend

import com.dean.mlbbcoach.data.FlexItem
import org.junit.Assert.*
import org.junit.Test

class ItemAdapterTest {
    private val cfg = RecommenderConfig.default().items

    @Test fun `no changes when enemy comp needs nothing special`() {
        val out = ItemAdapter.adapt(TestData.build("exp"), TestData.brute, listOf(TestData.ling), cfg)
        assertTrue(out.changes.isEmpty())
        assertEquals(TestData.build("exp").items, out.items)
    }

    @Test fun `uses the build's own flex item against healing`() {
        val build = TestData.build("exp", listOf(TestData.antiHealFlex))
        val out = ItemAdapter.adapt(build, TestData.brute, listOf(TestData.healer), cfg)
        assertEquals(1, out.changes.size)
        val c = out.changes.single()
        assertEquals("Sea Halberd", c.newItem)
        assertEquals("Thunder Belt", c.replaced)
        assertTrue(c.reason.contains("Healer"))
        assertEquals("Sea Halberd", out.items[3])
    }

    @Test fun `falls back to a generic anti-heal item when no flex item matches`() {
        val out = ItemAdapter.adapt(TestData.build("mid"), TestData.mage1, listOf(TestData.healer), cfg)
        val c = out.changes.single()
        assertEquals("Necklace of Durance", c.newItem)
        // replaces the last item that isn't boots or core
        assertEquals("Immortality", c.replaced)
    }

    @Test fun `frontline heroes get frontline fallbacks`() {
        val out = ItemAdapter.adapt(TestData.build("roam"), TestData.tank, listOf(TestData.healer), cfg)
        assertEquals("Dominance Ice", out.changes.single().newItem)
    }

    @Test fun `never swaps boots or core items via fallback and respects max changes`() {
        val enemies = listOf(TestData.healer, TestData.mage1, TestData.mage2, TestData.mage3)
        val out = ItemAdapter.adapt(TestData.build("roam"), TestData.tank, enemies, cfg)
        assertTrue(out.changes.size <= cfg.maxChanges)
        assertEquals("Warrior Boots", out.items[0])
        assertTrue(out.items.containsAll(listOf("War Axe", "Corrosion Scythe")))
        assertEquals(listOf("Dominance Ice", "Athena's Shield"), out.changes.map { it.newItem })
        assertEquals(out.items.size, out.items.toSet().size)   // no duplicates
    }

    @Test fun `does not swap when the build already has anti-heal`() {
        // Real bug found on live data: a flex item mentioning "healing" replaced Sea Halberd itself.
        val build = TestData.build("gold").copy(
            items = listOf("Swift Boots", "Blade of the Heptaseas", "Sea Halberd", "Malefic Roar", "Hunter Strike", "Immortality"),
            coreItems = emptyList(),
            flexItems = listOf(FlexItem("Blade of Despair", "Sea Halberd", "Use when the enemy has little healing and you need burst.")),
        )
        val out = ItemAdapter.adapt(build, TestData.archer, listOf(TestData.healer), cfg)
        assertTrue(out.changes.isEmpty())
        assertTrue("Sea Halberd" in out.items)
    }

    @Test fun `protected items are not replaced by other rules`() {
        // Healer is active (anti-heal) and enemy is magic-heavy; Necklace must survive the magic-defense swap.
        val build = TestData.build("roam").copy(
            items = listOf("Tough Boots", "Necklace of Durance", "Cursed Helmet", "Immortality", "Oracle", "Antique Cuirass"),
            coreItems = emptyList(), flexItems = emptyList(),
        )
        val enemies = listOf(TestData.healer, TestData.mage1, TestData.mage2)
        val out = ItemAdapter.adapt(build, TestData.tank, enemies, cfg)
        assertTrue("Necklace of Durance" in out.items)
        assertTrue("Tough Boots" in out.items)
    }

    @Test fun `magic-heavy enemy triggers a matching flex item like Tough Boots`() {
        val flex = FlexItem("Tough Boots", "Warrior Boots", "Use when slows or early magic poke are a problem.")
        val build = TestData.build("exp", listOf(flex))
        val out = ItemAdapter.adapt(build, TestData.brute, listOf(TestData.mage1, TestData.mage2, TestData.mage3), cfg)
        assertEquals("Tough Boots", out.items[0])
    }
}
