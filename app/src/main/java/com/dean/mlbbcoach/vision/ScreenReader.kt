package com.dean.mlbbcoach.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.dean.mlbbcoach.data.CoachData
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Reads the MLBB draft screen from an image, fully on the phone:
 *  - text (phase, hero-name banners, your lane) with Google ML Kit's bundled offline text reader
 *  - ban icons, lane icons and your yellow name with the pure-Kotlin readers in :core
 * Nothing about the image leaves the phone. Only the official hero icons are downloaded (once).
 */
class ScreenReader(private val context: Context) {
    private val textReader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private var analyzer: FrameAnalyzer? = null
    private var preparedFor: String? = null

    /** Loads hero icons (downloading any that are missing) and builds the analyzer. Returns icon count. */
    suspend fun prepare(data: CoachData): Int = withContext(Dispatchers.IO) {
        if (preparedFor == data.generatedAt && analyzer != null) return@withContext -1
        val icons = HeroIconStore(context).load(data)
        analyzer = FrameAnalyzer(VisionConfig.default(), IconMatcher(icons), LaneReader.default(), HeroNames(data.heroes))
        preparedFor = data.generatedAt
        icons.size
    }

    suspend fun read(bitmap: Bitmap): FrameObservation {
        val a = analyzer ?: error("ScreenReader.prepare() not called")
        val bmp = if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap else bitmap.copy(Bitmap.Config.ARGB_8888, false)
        val lines = readText(bmp)
        return withContext(Dispatchers.Default) { a.analyze(bmp.toFrame(), lines) }
    }

    private suspend fun readText(bmp: Bitmap): List<TextLine> = suspendCancellableCoroutine { cont ->
        textReader.process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener { result ->
                val lines = result.textBlocks.flatMap { it.lines }.mapNotNull { l ->
                    val b = l.boundingBox ?: return@mapNotNull null
                    TextLine.fromPixels(l.text, b.left, b.top, b.right, b.bottom, bmp.width, bmp.height)
                }
                cont.resume(lines)
            }
            .addOnFailureListener { cont.resumeWithException(it) }
    }
}

fun Bitmap.toFrame(): Frame {
    val px = IntArray(width * height)
    getPixels(px, 0, width, 0, 0, width, height)
    return Frame(width, height, px)
}

/** Official hero icons, cached in the app's private storage. New heroes are fetched automatically. */
class HeroIconStore(context: Context) {
    private val dir = File(context.filesDir, "hero_icons").apply { mkdirs() }

    fun load(data: CoachData): Map<Int, Frame> {
        val out = mutableMapOf<Int, Frame>()
        for (h in data.heroes) {
            if (h.iconUrl.isBlank()) continue
            val f = File(dir, "${h.id}.png")
            if (!f.exists() || f.length() == 0L) runCatching { download(h.iconUrl, f) }
            val bmp = runCatching { BitmapFactory.decodeFile(f.path) }.getOrNull() ?: continue
            out[h.id] = bmp.copy(Bitmap.Config.ARGB_8888, false).toFrame()
        }
        return out
    }

    private fun download(url: String, to: File) {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 15_000
        try {
            if (c.responseCode != 200) return
            val tmp = File(to.path + ".tmp")
            c.inputStream.use { s -> tmp.outputStream().use { s.copyTo(it) } }
            tmp.renameTo(to)
        } finally { c.disconnect() }
    }
}
