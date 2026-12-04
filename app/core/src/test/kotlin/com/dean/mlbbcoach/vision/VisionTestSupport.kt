package com.dean.mlbbcoach.vision

import com.dean.mlbbcoach.data.CoachData
import kotlinx.serialization.json.*
import org.junit.Assume.assumeTrue
import java.io.File
import java.net.URL
import javax.imageio.ImageIO

/** Shared loading for the recognition tests: real screenshots, real hero data, official icons. */
object VisionTestSupport {
    val testData = File(System.getProperty("testDataDir") ?: "../../test-data")
    private val dataDir = File(System.getProperty("repoDataDir") ?: "../../data")
    private val iconCache = File(System.getProperty("iconCacheDir") ?: "build/icon-cache")

    val data: CoachData by lazy {
        assumeTrue("no /data folder", File(dataDir, CoachData.HEROES).exists())
        CoachData.parse { name -> File(dataDir, name).takeIf { it.exists() }?.readText() }
    }

    fun loadFrame(f: File): Frame {
        val img = ImageIO.read(f)
        val px = img.getRGB(0, 0, img.width, img.height, null, 0, img.width)
        return Frame(img.width, img.height, px)
    }

    /** Official hero icons, downloaded once into build/icon-cache. Tests are skipped when offline. */
    val icons: Map<Int, Frame> by lazy {
        iconCache.mkdirs()
        val out = mutableMapOf<Int, Frame>()
        for (h in data.heroes) {
            if (h.iconUrl.isBlank()) continue
            val f = File(iconCache, "${h.id}.png")
            if (!f.exists()) {
                try { URL(h.iconUrl).openStream().use { s -> f.writeBytes(s.readBytes()) } } catch (e: Exception) { continue }
            }
            runCatching { loadFrame(f) }.getOrNull()?.let { out[h.id] = it }
        }
        assumeTrue("hero icons unavailable (offline?)", out.size >= data.heroes.size * 9 / 10)
        out
    }

    fun analyzer(): FrameAnalyzer =
        FrameAnalyzer(VisionConfig.default(), IconMatcher(icons), LaneReader.default(), HeroNames(data.heroes))

    /** Windows-OCR text for each screenshot (stand-in for the phone's text reader). */
    val ocr: Map<String, List<TextLine>> by lazy {
        val root = Json.parseToJsonElement(File(testData, "ocr_windows.json").readText()).jsonObject
        root["images"]!!.jsonObject.mapValues { (_, v) ->
            v.jsonArray.map { e ->
                val o = e.jsonObject
                val b = o["box"]!!.jsonArray.map { it.jsonPrimitive.int }
                TextLine.fromPixels(o["text"]!!.jsonPrimitive.content, b[0], b[1], b[2], b[3], 2608, 1200)
            }
        }
    }

    val labels: JsonObject by lazy { Json.parseToJsonElement(File(testData, "labels.json").readText()).jsonObject }

    fun idOf(slug: String): Int = data.heroes.first { it.slug == slug }.id
}
