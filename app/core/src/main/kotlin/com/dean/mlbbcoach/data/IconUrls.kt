package com.dean.mlbbcoach.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class IconKind(val key: String) { ITEM("item"), SPELL("spell"), EMBLEM("emblem"), TALENT("talent") }

/** Picture URLs for items, emblems, spells and talents. All settings live in data/icons.json. */
class IconUrls(private val cfg: Cfg) {
    @Serializable
    data class Cfg(
        val base: Map<String, String>,
        @SerialName("emblem_strip_suffix") val emblemStripSuffix: String = " Emblem",
        val overrides: Map<String, Map<String, String>> = emptyMap(),
    )

    fun url(kind: IconKind, name: String): String? {
        val base = cfg.base[kind.key] ?: return null
        var n = name.trim()
        if (kind == IconKind.EMBLEM && n.endsWith(cfg.emblemStripSuffix, ignoreCase = true)) n = n.dropLast(cfg.emblemStripSuffix.length).trim()
        val slug = cfg.overrides[kind.key]?.get(n) ?: slug(n)
        return if (slug.isEmpty()) null else "$base$slug.png"
    }

    companion object {
        fun slug(name: String): String = name.lowercase().replace("'", "").replace("\u2019", "")
            .replace(Regex("[^a-z0-9]+"), "-").trim('-')

        fun default(): IconUrls {
            val text = IconUrls::class.java.getResourceAsStream("/data/icons.json")!!.bufferedReader().readText()
            return IconUrls(Json { ignoreUnknownKeys = true }.decodeFromString(Cfg.serializer(), text))
        }
    }
}
