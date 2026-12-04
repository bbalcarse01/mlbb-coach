package com.dean.mlbbcoach.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Where the app's data comes from, in priority order:
 *  1. Cached copy in app storage (last successful download)
 *  2. Copy bundled inside the APK at build time (assets/data/) - so it works offline on first launch
 * [refresh] downloads the newest files listed in manifest.json, checks each SHA-256, parses them all,
 * and only then replaces the cache. A bad or partial download never replaces good data.
 */
class DataRepository(private val context: Context) {

    @Serializable
    private data class SourceConfig(val base_url: String)

    sealed interface RefreshResult {
        data class Updated(val data: CoachData) : RefreshResult
        data object UpToDate : RefreshResult
        data class Failed(val message: String) : RefreshResult
    }

    private val cacheDir = File(context.filesDir, "data")

    private val baseUrl: String by lazy {
        val text = context.assets.open("data_source.json").bufferedReader().use { it.readText() }
        CoachData.json.decodeFromString(SourceConfig.serializer(), text).base_url.trimEnd('/') + "/"
    }

    /** Downloaded data from before per-rank stats existed has no ranks.json: use the copy bundled in the APK. */
    private fun ranksFallback(name: String): String? =
        if (name == CoachData.RANKS) runCatching { readAsset(name) }.getOrNull() else null

    /** Load whatever is on the phone. Never touches the network. */
    suspend fun loadLocal(): Pair<CoachData, String> = withContext(Dispatchers.IO) {
        runCatching { CoachData.parse { name -> File(cacheDir, name).takeIf { it.exists() }?.readText() ?: ranksFallback(name) } to "downloaded" }
            .getOrElse { CoachData.parse(::readAsset) to "bundled with app" }
    }

    suspend fun refresh(): RefreshResult = withContext(Dispatchers.IO) {
        if ("OWNER" in baseUrl) return@withContext RefreshResult.Failed("Data URL not set (assets/data_source.json)")
        try {
            val manifestText = download(CoachData.MANIFEST).decodeToString()
            val manifest = CoachData.json.decodeFromString(Manifest.serializer(), manifestText)
            val local = localManifest()
            // ISO timestamps compare as text. Never replace newer data (e.g. bundled in a new APK) with older.
            if (local != null && local.generatedAt >= manifest.generatedAt) return@withContext RefreshResult.UpToDate

            val tmp = File(context.cacheDir, "data-download").apply { deleteRecursively(); mkdirs() }
            for ((name, entry) in manifest.files) {
                val bytes = download(name)
                if (bytes.size.toLong() != entry.bytes || sha256(bytes) != entry.sha256) {
                    throw IOException("$name failed integrity check")
                }
                File(tmp, name).writeBytes(bytes)
            }
            File(tmp, CoachData.MANIFEST).writeText(manifestText)
            // Parse everything before swapping: throws if any file is invalid.
            val data = CoachData.parse { n -> File(tmp, n).takeIf { it.exists() }?.readText() ?: ranksFallback(n) }

            cacheDir.deleteRecursively()
            if (!tmp.renameTo(cacheDir)) {
                cacheDir.mkdirs()
                tmp.listFiles()?.forEach { it.copyTo(File(cacheDir, it.name), overwrite = true) }
                tmp.deleteRecursively()
            }
            RefreshResult.Updated(data)
        } catch (e: Exception) {
            RefreshResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun localManifest(): Manifest? {
        val text = File(cacheDir, CoachData.MANIFEST).takeIf { it.exists() }?.readText()
            ?: runCatching { readAsset(CoachData.MANIFEST) }.getOrNull()
            ?: return null
        return runCatching { CoachData.json.decodeFromString(Manifest.serializer(), text) }.getOrNull()
    }

    private fun readAsset(name: String): String? =
        runCatching { context.assets.open("data/$name").bufferedReader().use { it.readText() } }.getOrNull()

    private fun download(name: String): ByteArray {
        val conn = URL(baseUrl + name).openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 20_000
        conn.setRequestProperty("Cache-Control", "no-cache")
        try {
            if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode} for $name")
            return conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
