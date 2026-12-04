package com.dean.mlbbcoach.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * Kotlin mirror of data-pipeline/src/mlbb_pipeline/schema.py (schema v1).
 * All rates are fractions (0.53 = 53%).
 */

const val SUPPORTED_SCHEMA_VERSION = 1

enum class Lane(val id: String, val label: String) {
    EXP("exp", "Exp Lane"),
    GOLD("gold", "Gold Lane"),
    MID("mid", "Mid Lane"),
    JUNGLE("jungle", "Jungle"),
    ROAM("roam", "Roam");

    companion object {
        fun fromId(id: String?): Lane? = entries.firstOrNull { it.id == id }
    }
}

@Serializable
data class Hero(
    val id: Int,
    val name: String,
    val slug: String,
    val roles: List<String>,
    val lanes: List<String>,
    @SerialName("damage_type") val damageType: String,
    val tags: List<String>,
    val specialities: List<String> = emptyList(),
    @SerialName("icon_url") val iconUrl: String = "",
) {
    val dealsMagic: Boolean get() = damageType == "magic" || damageType == "mixed"
    val dealsPhysical: Boolean get() = damageType == "physical" || damageType == "mixed"
    val isFrontline: Boolean get() = "frontline" in tags
    val hasCc: Boolean get() = "cc" in tags
    val hasSustain: Boolean get() = "sustain" in tags
}

@Serializable
data class HeroesFile(
    @SerialName("schema_version") val schemaVersion: Int,
    @SerialName("generated_at") val generatedAt: String,
    val source: String,
    val heroes: List<Hero>,
)

@Serializable
data class HeroStat(
    @SerialName("hero_id") val heroId: Int,
    @SerialName("win_rate") val winRate: Double,
    @SerialName("pick_rate") val pickRate: Double,
    @SerialName("ban_rate") val banRate: Double,
    @SerialName("sample_size") val sampleSize: Int? = null,
)

@Serializable
data class StatsFile(
    @SerialName("schema_version") val schemaVersion: Int,
    @SerialName("generated_at") val generatedAt: String,
    val source: String,
    val bracket: String,
    @SerialName("period_days") val periodDays: Int,
    val patch: String? = null,
    @SerialName("fetched_at") val fetchedAt: String,
    val stats: List<HeroStat>,
)

@Serializable
data class Matchup(
    @SerialName("hero_id") val heroId: Int,
    @SerialName("vs_hero_id") val vsHeroId: Int,
    val delta: Double,
)

@Serializable
data class MatchupsFile(
    @SerialName("schema_version") val schemaVersion: Int,
    @SerialName("generated_at") val generatedAt: String,
    val matchups: List<Matchup>,
)

@Serializable
data class SynergyPair(
    @SerialName("hero_a") val heroA: Int,
    @SerialName("hero_b") val heroB: Int,
    val delta: Double,
)

@Serializable
data class SynergyFile(
    @SerialName("schema_version") val schemaVersion: Int,
    @SerialName("generated_at") val generatedAt: String,
    val pairs: List<SynergyPair>,
)

@Serializable
data class Emblem(val name: String, val talents: List<String>)

@Serializable
data class FlexItem(val item: String, val replaces: String? = null, val trigger: String = "")

@Serializable
data class Build(
    val name: String,
    val lane: String? = null,
    val emblem: Emblem,
    val spell: String,
    val items: List<String>,
    @SerialName("core_items") val coreItems: List<String> = emptyList(),
    @SerialName("flex_items") val flexItems: List<FlexItem> = emptyList(),
)

@Serializable
data class HeroBuilds(
    @SerialName("hero_id") val heroId: Int,
    val builds: List<Build>,
    @SerialName("build_patch") val buildPatch: String? = null,
    val stale: Boolean = false,
)

@Serializable
data class BuildsFile(
    @SerialName("schema_version") val schemaVersion: Int,
    @SerialName("generated_at") val generatedAt: String,
    @SerialName("current_patch") val currentPatch: String? = null,
    val heroes: List<HeroBuilds>,
)

@Serializable
data class RolePoolsFile(
    @SerialName("schema_version") val schemaVersion: Int,
    @SerialName("generated_at") val generatedAt: String,
    val lanes: Map<String, List<Int>>,
    val classes: Map<String, List<Int>> = emptyMap(),
)

/** Rank brackets the app can score for (the official site's rank filter). Never All-Ranks. */
enum class Rank(val id: String, val label: String) {
    EPIC("epic", "Epic"),
    LEGEND("legend", "Legend"),
    MYTHIC("mythic", "Mythic"),
    HONOR("honor", "Honor"),
    GLORY("glory", "Glory+ / Immortal");

    companion object {
        fun fromId(id: String?): Rank? = entries.firstOrNull { it.id == id }
    }
}

@Serializable
data class RankData(
    val key: String,
    val name: String,
    @SerialName("fetched_at") val fetchedAt: String,
    val stats: List<HeroStat>,
    val matchups: List<Matchup>,
    val pairs: List<SynergyPair>,
)

@Serializable
data class RanksFile(
    @SerialName("schema_version") val schemaVersion: Int,
    @SerialName("generated_at") val generatedAt: String,
    val ranks: List<RankData>,
)

@Serializable
data class FileEntry(val sha256: String, val bytes: Long)

@Serializable
data class Manifest(
    @SerialName("schema_version") val schemaVersion: Int,
    @SerialName("generated_at") val generatedAt: String,
    val files: Map<String, FileEntry>,
    val warnings: List<String> = emptyList(),
)
