package com.dean.mlbbcoach.vision

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.abs

/**
 * Screen positions + recognition thresholds, loaded from resources/vision/layout_config.json.
 * x = fraction of frame width, y and sizes = fraction of frame height.
 */
@Serializable
data class VisionConfig(
    val layouts: List<Layout>,
    val thresholds: Thresholds,
) {
    /** Layout whose aspect ratio is closest to the frame's. */
    fun layoutFor(width: Int, height: Int): Layout {
        val a = width.toDouble() / height
        return layouts.minBy { abs(it.aspect - a) }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        fun parse(text: String): VisionConfig = json.decodeFromString(serializer(), text)
        fun default(): VisionConfig = parse(resource("vision/layout_config.json"))
        internal fun resource(path: String): String =
            VisionConfig::class.java.classLoader!!.getResource(path)!!.readText()
    }
}

@Serializable
data class Layout(
    val name: String,
    val aspect: Double,
    val bans: BanSlots,
    @SerialName("ally_rows") val allyRows: AllyRows,
    @SerialName("text_regions") val text: TextRegions,
)

@Serializable
data class BanSlots(val x: List<Double>, val y: Double, val radius: Double)

@Serializable
data class Box(val x0: Double, val x1: Double, val y: Double, @SerialName("half_height") val halfHeight: Double)

@Serializable
data class Square(val x: Double, val y: Double, val size: Double)

@Serializable
data class AllyRows(
    val count: Int,
    val pitch: Double,
    @SerialName("name_box") val nameBox: Box,
    @SerialName("lane_icon_big") val laneBig: Square,
    @SerialName("lane_icon_small") val laneSmall: Square,
)

@Serializable
data class TextRegions(
    @SerialName("title_max_y") val titleMaxY: Double,
    @SerialName("title_x0") val titleX0: Double,
    @SerialName("title_x1") val titleX1: Double,
    @SerialName("banner_x0") val bannerX0: Double,
    @SerialName("banner_x1") val bannerX1: Double,
    @SerialName("banner_y0") val bannerY0: Double,
    @SerialName("banner_y1") val bannerY1: Double,
    @SerialName("row_name_max_x") val rowNameMaxX: Double,
    @SerialName("row_name_tolerance") val rowNameTolerance: Double,
)

@Serializable
data class Thresholds(
    @SerialName("ban_min_score") val banMinScore: Double,
    @SerialName("ban_min_margin") val banMinMargin: Double,
    @SerialName("lane_min_score") val laneMinScore: Double,
    @SerialName("lane_min_margin") val laneMinMargin: Double,
    @SerialName("my_name_yellow_ratio") val myNameYellowRatio: Double,
    @SerialName("my_name_min_pixels") val myNameMinPixels: Int,
    @SerialName("hero_name_min_similarity") val heroNameMinSimilarity: Double,
    @SerialName("player_name_min_similarity") val playerNameMinSimilarity: Double,
    @SerialName("min_bans_for_draft_screen") val minBansForDraftScreen: Int,
)
