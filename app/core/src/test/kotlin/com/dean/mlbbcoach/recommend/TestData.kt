package com.dean.mlbbcoach.recommend

import com.dean.mlbbcoach.data.*

/** Small hand-made dataset so every expected number in the tests can be worked out on paper. */
object TestData {
    const val GEN = "2026-11-15T00:00:00Z"

    fun hero(id: Int, name: String, roles: List<String>, lanes: List<String>, dmg: String, tags: List<String> = emptyList()) =
        Hero(id, name, name.lowercase(), roles, lanes, dmg, tags, iconUrl = "")

    // Exp-lane candidates
    val brute = hero(1, "Brute", listOf("Fighter"), listOf("exp"), "physical", listOf("frontline"))
    val witch = hero(2, "Witch", listOf("Fighter", "Mage"), listOf("exp"), "magic", listOf("frontline", "cc"))
    val rookie = hero(3, "Rookie", listOf("Fighter"), listOf("exp"), "physical", listOf("frontline"))
    // Others
    val ling = hero(10, "Ling", listOf("Assassin"), listOf("jungle"), "physical")
    val fanny = hero(11, "Fanny", listOf("Assassin"), listOf("jungle"), "physical")
    val healer = hero(12, "Healer", listOf("Support"), listOf("roam"), "magic", listOf("sustain"))
    val archer = hero(13, "Archer", listOf("Marksman"), listOf("gold"), "physical")
    val tank = hero(14, "Tank", listOf("Tank"), listOf("roam"), "physical", listOf("frontline", "cc"))
    val mage1 = hero(15, "MageA", listOf("Mage"), listOf("mid"), "magic")
    val mage2 = hero(16, "MageB", listOf("Mage"), listOf("mid"), "magic")
    val mage3 = hero(17, "MageC", listOf("Mage"), listOf("mid"), "magic")

    val all = listOf(brute, witch, rookie, ling, fanny, healer, archer, tank, mage1, mage2, mage3)

    fun stat(id: Int, wr: Double, pr: Double = 0.01, br: Double = 0.0) = HeroStat(id, wr, pr, br)

    fun build(lane: String?, flex: List<FlexItem> = emptyList()) = Build(
        name = "Test $lane", lane = lane, emblem = Emblem("Fighter Emblem", listOf("Firmness")), spell = "Retribution",
        items = listOf("Warrior Boots", "War Axe", "Corrosion Scythe", "Thunder Belt", "Queen's Wings", "Immortality"),
        coreItems = listOf("War Axe", "Corrosion Scythe"),
        flexItems = flex,
    )

    val antiHealFlex = FlexItem("Sea Halberd", "Thunder Belt", "Use against healing or shield supports.")

    fun data(
        stats: List<HeroStat> = listOf(stat(1, 0.52), stat(2, 0.52), stat(3, 0.52)),
        matchups: List<Matchup> = emptyList(),
        synergy: List<SynergyPair>? = emptyList(),
        builds: List<HeroBuilds> = listOf(
            HeroBuilds(1, listOf(build("jungle"), build("exp", listOf(antiHealFlex))), stale = true),
            HeroBuilds(2, listOf(build("exp"))),
        ),
        heroes: List<Hero> = all,
        ranks: RanksFile? = null,
    ): CoachData {
        val lanes = Lane.entries.associate { lane -> lane.id to heroes.filter { lane.id in it.lanes }.map { it.id } }
        return CoachData(
            HeroesFile(1, GEN, "test", heroes),
            StatsFile(1, GEN, "test", "Mythical Glory+", 7, "2.2.23", GEN, stats),
            MatchupsFile(1, GEN, matchups),
            synergy?.let { SynergyFile(1, GEN, it) },
            BuildsFile(1, GEN, "2.2.23", builds),
            RolePoolsFile(1, GEN, lanes),
            ranks,
        )
    }
}
