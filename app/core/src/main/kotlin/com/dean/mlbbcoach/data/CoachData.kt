package com.dean.mlbbcoach.data

import kotlinx.serialization.json.Json

/** Everything the recommender needs, parsed and indexed for fast lookups. Immutable. */
class CoachData(
    val heroesFile: HeroesFile,
    val statsFile: StatsFile,
    private val matchupsFile: MatchupsFile,
    private val synergyFile: SynergyFile?,
    val buildsFile: BuildsFile,
    private val rolePools: RolePoolsFile,
    /** Per-rank stats (Epic .. Mythical Honor); Glory comes from the main files. */
    val ranksFile: RanksFile? = null,
    /** Which rank these numbers are for. */
    val rank: Rank = Rank.GLORY,
) {
    private val rankViews = mutableMapOf<Rank, CoachData>()

    /** Ranks that have data. Glory always does. */
    val availableRanks: List<Rank> =
        Rank.entries.filter { it == Rank.GLORY || ranksFile?.ranks?.any { r -> r.key == it.id } == true }

    /**
     * The same data scored with [r]'s win/pick/ban rates, counters and team-ups.
     * Falls back to Glory if that rank has no data.
     */
    fun forRank(r: Rank): CoachData {
        if (r == rank) return this
        if (rank != Rank.GLORY) return base().forRank(r)
        if (r == Rank.GLORY) return this
        val rd = ranksFile?.ranks?.firstOrNull { it.key == r.id } ?: return this
        return synchronized(rankViews) {
            rankViews.getOrPut(r) {
                CoachData(
                    heroesFile, statsFile.copy(bracket = rd.name, fetchedAt = rd.fetchedAt, stats = rd.stats),
                    matchupsFile.copy(matchups = rd.matchups),
                    SynergyFile(SUPPORTED_SCHEMA_VERSION, generatedAt, rd.pairs),
                    buildsFile, rolePools, ranksFile, r,
                ).also { it.glory = this }
            }
        }
    }

    private var glory: CoachData? = null
    private fun base(): CoachData = glory ?: this

    val heroes: List<Hero> = heroesFile.heroes.sortedBy { it.name.lowercase() }
    private val heroById: Map<Int, Hero> = heroesFile.heroes.associateBy { it.id }
    private val statById: Map<Int, HeroStat> = statsFile.stats.associateBy { it.heroId }
    private val buildsById: Map<Int, HeroBuilds> = buildsFile.heroes.associateBy { it.heroId }
    private val matchups: Map<Long, Double> = matchupsFile.matchups.associate { key(it.heroId, it.vsHeroId) to it.delta }
    private val synergy: Map<Long, Double> =
        synergyFile?.pairs?.associate { key(minOf(it.heroA, it.heroB), maxOf(it.heroA, it.heroB)) to it.delta } ?: emptyMap()
    private val lanePools: Map<Lane, Set<Int>> =
        Lane.entries.associateWith { lane -> rolePools.lanes[lane.id].orEmpty().toSet() }

    val hasSynergy: Boolean = synergy.isNotEmpty()
    val patch: String? get() = statsFile.patch
    val generatedAt: String get() = statsFile.generatedAt

    fun hero(id: Int): Hero? = heroById[id]
    fun stat(id: Int): HeroStat? = statById[id]
    fun builds(id: Int): HeroBuilds? = buildsById[id]
    fun pool(lane: Lane): Set<Int> = lanePools[lane].orEmpty()

    /** Change in [hero]'s win rate when facing [enemy]. 0.0 if the pair isn't in the (sparse) data. */
    fun matchup(hero: Int, enemy: Int): Double = matchups[key(hero, enemy)] ?: 0.0

    /** Win-rate change when [a] and [b] are teammates. 0.0 if unknown. */
    fun synergy(a: Int, b: Int): Double = synergy[key(minOf(a, b), maxOf(a, b))] ?: 0.0

    companion object {
        val json = Json { ignoreUnknownKeys = true }

        const val HEROES = "heroes.json"
        const val STATS = "stats_glory.json"
        const val MATCHUPS = "matchups.json"
        const val SYNERGY = "synergy.json"
        const val BUILDS = "builds.json"
        const val ROLE_POOLS = "role_pools.json"
        const val MANIFEST = "manifest.json"
        const val RANKS = "ranks.json"
        val REQUIRED = listOf(HEROES, STATS, MATCHUPS, BUILDS, ROLE_POOLS)

        private fun key(a: Int, b: Int): Long = (a.toLong() shl 32) or (b.toLong() and 0xffffffffL)

        /**
         * Parse the data files. [read] returns a file's text, or null if it doesn't exist
         * (only synergy.json is allowed to be missing). Throws if anything is invalid.
         */
        fun parse(read: (String) -> String?): CoachData {
            fun req(name: String) = read(name) ?: throw IllegalStateException("missing $name")
            val heroes = json.decodeFromString<HeroesFile>(req(HEROES))
            val stats = json.decodeFromString<StatsFile>(req(STATS))
            val matchups = json.decodeFromString<MatchupsFile>(req(MATCHUPS))
            val synergy = read(SYNERGY)?.let { json.decodeFromString<SynergyFile>(it) }
            val builds = json.decodeFromString<BuildsFile>(req(BUILDS))
            val pools = json.decodeFromString<RolePoolsFile>(req(ROLE_POOLS))
            // Optional: per-rank data. A broken ranks.json must not stop the app (Glory still works).
            val ranks = read(RANKS)?.let { runCatching { json.decodeFromString<RanksFile>(it) }.getOrNull() }
                ?.takeIf { it.schemaVersion == SUPPORTED_SCHEMA_VERSION }
            val versions = listOfNotNull(heroes.schemaVersion, stats.schemaVersion, matchups.schemaVersion,
                synergy?.schemaVersion, builds.schemaVersion, pools.schemaVersion)
            require(versions.all { it == SUPPORTED_SCHEMA_VERSION }) {
                "data schema $versions not supported by this app version (expects $SUPPORTED_SCHEMA_VERSION)"
            }
            require(heroes.heroes.isNotEmpty()) { "no heroes in data" }
            return CoachData(heroes, stats, matchups, synergy, builds, pools, ranks)
        }
    }
}
