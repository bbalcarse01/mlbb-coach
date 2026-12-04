package com.dean.mlbbcoach.recommend

import com.dean.mlbbcoach.data.CoachData
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Typed view of recommend/weights.json. Every tunable number lives in that file. */
@Serializable
data class RecommenderConfig(
    val weights: Weights,
    val meta: MetaCfg,
    val counter: ScaleCfg,
    val synergy: ScaleCfg,
    @SerialName("comp_fit") val compFit: CompFitCfg,
    val reasons: ReasonCfg,
    val items: ItemCfg,
    @SerialName("top_n") val topN: Int = 3,
    val bans: BanCfg = BanCfg(),
    val insights: InsightCfg = InsightCfg(),
) {
    companion object {
        fun parse(text: String): RecommenderConfig = CoachData.json.decodeFromString(serializer(), text)

        /** Loads the default weights.json bundled in this module's resources. */
        fun default(): RecommenderConfig {
            val stream = RecommenderConfig::class.java.getResourceAsStream("/recommend/weights.json")
                ?: error("recommend/weights.json missing from resources")
            return parse(stream.bufferedReader(Charsets.UTF_8).use { it.readText() })
        }
    }
}

@Serializable
data class Weights(
    val meta: Double,
    val counter: Double,
    val synergy: Double,
    @SerialName("comp_fit") val compFit: Double,
    val comfort: Double,
)

@Serializable
data class MetaCfg(
    @SerialName("prior_pick_rate") val priorPickRate: Double,
    @SerialName("win_rate_scale") val winRateScale: Double,
    @SerialName("ban_boost_max") val banBoostMax: Double,
    @SerialName("ban_rate_cap") val banRateCap: Double,
)

@Serializable
data class ScaleCfg(val scale: Double)

@Serializable
data class CompFitCfg(
    @SerialName("magic_bonus") val magicBonus: Double,
    @SerialName("physical_bonus") val physicalBonus: Double,
    @SerialName("frontline_bonus") val frontlineBonus: Double,
    @SerialName("cc_bonus") val ccBonus: Double,
    @SerialName("stack_penalty") val stackPenalty: Double,
    @SerialName("stack_limit") val stackLimit: Int,
    @SerialName("min_allies_for_gaps") val minAlliesForGaps: Int,
)

@Serializable
data class ReasonCfg(
    @SerialName("min_counter_delta") val minCounterDelta: Double,
    @SerialName("min_synergy_delta") val minSynergyDelta: Double,
    @SerialName("warn_countered_delta") val warnCounteredDelta: Double,
    @SerialName("strong_meta") val strongMeta: Double,
    @SerialName("high_ban_rate") val highBanRate: Double,
    @SerialName("max_reasons") val maxReasons: Int,
)

@Serializable
data class ItemCfg(
    @SerialName("max_changes") val maxChanges: Int,
    val rules: List<ItemRule>,
)

@Serializable
data class ItemRule(
    val id: String,
    val label: String,
    /** One of: sustain, magic, physical, cc. */
    @SerialName("enemy_filter") val enemyFilter: String,
    @SerialName("min_enemies") val minEnemies: Int,
    val keywords: List<String>,
    /** Items that already cover this need. If the build has one, the rule is skipped and that item is never swapped out. */
    @SerialName("satisfied_by") val satisfiedBy: List<String> = emptyList(),
    /** Item to use when the hero's build has no matching flex item. Keys: physical, magic, frontline. */
    val fallback: Map<String, String> = emptyMap(),
)

@Serializable
data class BanCfg(
    @SerialName("w_meta") val wMeta: Double = 0.5,
    @SerialName("w_ban_rate") val wBanRate: Double = 1.0,
    @SerialName("w_counters_my_lane") val wCountersMyLane: Double = 0.5,
    @SerialName("top_n") val topN: Int = 3,
)

@Serializable
data class InsightCfg(
    @SerialName("counters_per_enemy") val countersPerEnemy: Int = 3,
    @SerialName("avoid_per_enemy") val avoidPerEnemy: Int = 2,
    @SerialName("heavy_damage_count") val heavyDamageCount: Int = 3,
)
