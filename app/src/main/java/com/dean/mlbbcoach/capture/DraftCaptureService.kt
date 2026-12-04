package com.dean.mlbbcoach.capture

import android.app.Activity
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import com.dean.mlbbcoach.data.DataRepository
import com.dean.mlbbcoach.data.Lane
import com.dean.mlbbcoach.output.AdviceOutput
import com.dean.mlbbcoach.recommend.Recommender
import com.dean.mlbbcoach.recommend.InsightBuilder
import com.dean.mlbbcoach.data.Rank
import com.dean.mlbbcoach.vision.DraftPhase
import com.dean.mlbbcoach.vision.DraftTracker
import com.dean.mlbbcoach.vision.ScreenReader
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.json.Json
import kotlin.math.max
import kotlin.math.min

/**
 * Recording mode. Uses Android's standard screen capture (MediaProjection - the same thing the
 * built-in screen recorder uses) to look at the screen once per second during the draft.
 * Frames stay in memory on the phone, are read, then thrown away. Nothing is saved or uploaded.
 * It never touches the game: no overlay, no taps, no game files or network.
 * Stops by itself when the draft ends or when no draft has been seen for a while.
 */
class DraftCaptureService : Service() {

    @Serializable
    private data class CaptureCfg(
        @SerialName("interval_ms") val intervalMs: Long = 1000,
        @SerialName("pick_interval_ms") val pickIntervalMs: Long = 500,
        @SerialName("no_draft_timeout_s") val noDraftTimeoutS: Long = 180,
        @SerialName("stop_when_draft_done") val stopWhenDone: Boolean = true,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var output: AdviceOutput? = null
    private var loop: Job? = null
    private var stopping = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { shutdown("Stopped"); return START_NOT_STICKY }
        if (loop != null) return START_NOT_STICKY   // already running

        val code = intent?.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val permission: Intent? = intent?.getParcelableExtra(EXTRA_DATA)
        val lane = Lane.fromId(intent?.getStringExtra(EXTRA_LANE)) ?: Lane.EXP
        val voice = intent?.getBooleanExtra(EXTRA_VOICE, true) ?: true
        val rank = Rank.fromId(intent?.getStringExtra(EXTRA_RANK)) ?: Rank.GLORY

        val out = AdviceOutput(this, voice).also { output = it }
        // Android requires the foreground notification before screen capture starts.
        startForeground(AdviceOutput.ID_STATUS, out.statusNotification("Starting…", stopPending()),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)

        if (code != Activity.RESULT_OK || permission == null) { shutdown("Screen capture was not allowed"); return START_NOT_STICKY }
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val proj = mpm.getMediaProjection(code, permission) ?: run { shutdown("Screen capture unavailable"); return START_NOT_STICKY }
        projection = proj
        proj.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { shutdown("Screen capture ended") }
        }, Handler(Looper.getMainLooper()))

        // MLBB is always landscape, so capture landscape at the screen's full resolution.
        val (sw, sh) = screenSize()
        val w = max(sw, sh); val h = min(sw, sh)
        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2).also { imageReader = it }
        display = proj.createVirtualDisplay("mlbb-coach", w, h, resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.surface, null, null)

        LiveCoach.update { LiveState(running = true, status = "Watching for the draft…") }
        loop = scope.launch { runLoop(lane, rank, out) }
        return START_NOT_STICKY
    }

    private suspend fun runLoop(fallbackLane: Lane, rank: Rank, out: AdviceOutput) {
        val cfg = runCatching {
            Json { ignoreUnknownKeys = true }.decodeFromString(CaptureCfg.serializer(),
                assets.open("capture_config.json").bufferedReader().readText())
        }.getOrDefault(CaptureCfg())
        try {
            val data = DataRepository(this).loadLocal().first
            val screen = ScreenReader(this).also { it.prepare(data) }
            val recommender = Recommender(data.forRank(rank))
            val insights = InsightBuilder(recommender)
            val tracker = DraftTracker()
            var lastDraftSeen = SystemClock.elapsedRealtime()
            var frames = 0
            var wasMyTurn = false
            var lastTop: List<Int?>? = null
            out.updateStatus("Open MLBB - waiting for the draft screen", stopPending())

            while (currentCoroutineContext().isActive) {
                val t0 = SystemClock.elapsedRealtime()
                val bmp = grabFrame()
                if (bmp != null) {
                    frames++
                    val obs = screen.read(bmp)
                    bmp.recycle()
                    if (obs.isDraftScreen) lastDraftSeen = SystemClock.elapsedRealtime()
                    val changed = tracker.update(obs)
                    val snap = tracker.snapshot()

                    if (changed) {
                        // Your own pick counts as an ally when advising the other lanes.
                        val base = snap.toDraftState(fallbackLane)
                        val draft = base.copy(allyPicks = (base.allyPicks + listOfNotNull(snap.myPick)).distinct())
                        val advice = recommender.recommendAllLanes(draft)
                        val recs = advice.first().picks
                        val myTurnNow = snap.myTurn && snap.phase == DraftPhase.ALLY_PICK
                        val alert = myTurnNow && !wasMyTurn
                        wasMyTurn = myTurnNow
                        val footer = "Bans ${draft.bans.size}/10 · allies ${draft.allyPicks.size} · enemies ${draft.enemyPicks.size}" +
                            (if (snap.myLane == null) " · lane not read, using ${fallbackLane.label}" else "")
                        val report = insights.build(draft)
                        // Re-post when a lane's top pick, the ban suggestions or the phase change.
                        val key = advice.map { a -> a.picks.firstOrNull()?.hero?.id } +
                            report.bans.map { it.hero.id } + listOf(snap.phase.ordinal)
                        if (recs.isNotEmpty() && (alert || key != lastTop || snap.done)) {
                            out.showAdvice(advice, footer, alert, report, snap.phase == DraftPhase.BAN)
                            lastTop = key
                        }
                        LiveCoach.update { it.copy(snapshot = snap, results = recs) }
                        out.updateStatus(phaseText(snap.phase, snap.myTurn) + " · " + footer, stopPending())
                    }
                    LiveCoach.update { it.copy(framesRead = frames, status = if (obs.isDraftScreen) phaseText(snap.phase, snap.myTurn) else "Waiting for the draft screen…") }

                    if (cfg.stopWhenDone && snap.done) { shutdown("Draft finished - capture stopped. Good luck!"); return }
                }
                if (SystemClock.elapsedRealtime() - lastDraftSeen > cfg.noDraftTimeoutS * 1000) {
                    shutdown("No draft screen for ${cfg.noDraftTimeoutS / 60} min - capture stopped"); return
                }
                val picking = tracker.snapshot().phase.let { it == DraftPhase.ALLY_PICK || it == DraftPhase.ENEMY_PICK }
                val interval = if (picking) cfg.pickIntervalMs else cfg.intervalMs
                delay((interval - (SystemClock.elapsedRealtime() - t0)).coerceAtLeast(50))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "live coach failed", e)
            shutdown("Stopped: ${e.message}")
        }
    }

    private fun screenSize(): Pair<Int, Int> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val m = android.util.DisplayMetrics()
            @Suppress("DEPRECATION") getSystemService(WindowManager::class.java).defaultDisplay.getRealMetrics(m)
            m.widthPixels to m.heightPixels
        }

    /** Latest screen image as a Bitmap, or null if nothing new. */
    private fun grabFrame(): Bitmap? {
        val img = imageReader?.acquireLatestImage() ?: return null
        try {
            val plane = img.planes[0]
            val rowPixels = plane.rowStride / plane.pixelStride
            val full = Bitmap.createBitmap(rowPixels, img.height, Bitmap.Config.ARGB_8888)
            full.copyPixelsFromBuffer(plane.buffer)
            if (rowPixels == img.width) return full
            return Bitmap.createBitmap(full, 0, 0, img.width, img.height).also { full.recycle() }
        } finally {
            img.close()
        }
    }

    private fun phaseText(p: DraftPhase, myTurn: Boolean) = when {
        myTurn -> "YOUR TURN"
        p == DraftPhase.BAN -> "Ban phase"
        p == DraftPhase.ALLY_PICK -> "Ally team picking"
        p == DraftPhase.ENEMY_PICK -> "Enemy team picking"
        p == DraftPhase.DONE -> "Draft finished"
        else -> "Draft screen"
    }

    private fun stopPending(): PendingIntent = PendingIntent.getService(
        this, 1, Intent(this, DraftCaptureService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)

    /** Releases screen capture straight away so it can't affect the match. */
    private fun shutdown(reason: String) {
        if (stopping) return
        stopping = true
        loop?.cancel()
        runCatching { display?.release() }
        runCatching { imageReader?.close() }
        runCatching { projection?.stop() }
        display = null; imageReader = null; projection = null
        output?.close()
        LiveCoach.update { it.copy(running = false, status = reason) }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        shutdown(LiveCoach.state.value.status.ifBlank { "Stopped" })
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "DraftCapture"
        private const val ACTION_STOP = "com.dean.mlbbcoach.STOP"
        private const val EXTRA_CODE = "code"
        private const val EXTRA_DATA = "data"
        private const val EXTRA_LANE = "lane"
        private const val EXTRA_VOICE = "voice"
        private const val EXTRA_RANK = "rank"

        fun start(ctx: Context, resultCode: Int, permission: Intent, fallbackLane: Lane, voice: Boolean, rank: Rank) {
            ctx.startForegroundService(Intent(ctx, DraftCaptureService::class.java)
                .putExtra(EXTRA_CODE, resultCode).putExtra(EXTRA_DATA, permission)
                .putExtra(EXTRA_LANE, fallbackLane.id).putExtra(EXTRA_VOICE, voice).putExtra(EXTRA_RANK, rank.id))
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, DraftCaptureService::class.java).setAction(ACTION_STOP))
        }
    }
}
