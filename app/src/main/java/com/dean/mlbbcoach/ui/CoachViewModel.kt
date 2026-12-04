package com.dean.mlbbcoach.ui

import android.app.Application
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import android.content.Intent
import com.dean.mlbbcoach.capture.DraftCaptureService
import com.dean.mlbbcoach.capture.LiveCoach
import com.dean.mlbbcoach.capture.LiveState
import com.dean.mlbbcoach.vision.DraftSnapshot
import com.dean.mlbbcoach.vision.DraftTracker
import com.dean.mlbbcoach.vision.ScreenReader
import androidx.lifecycle.viewModelScope
import com.dean.mlbbcoach.data.CoachData
import com.dean.mlbbcoach.data.DataRepository
import com.dean.mlbbcoach.data.Lane
import com.dean.mlbbcoach.recommend.DraftState
import com.dean.mlbbcoach.recommend.LaneAdvice
import com.dean.mlbbcoach.recommend.DraftInsights
import com.dean.mlbbcoach.recommend.InsightBuilder
import com.dean.mlbbcoach.data.Rank
import com.dean.mlbbcoach.recommend.Recommendation
import com.dean.mlbbcoach.recommend.Recommender
import com.dean.mlbbcoach.recommend.RecommenderConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Section(val label: String, val size: Int) {
    BANS("Bans", 10),
    ME("You", 1),
    ALLIES("Allies", 4),
    ENEMIES("Enemy picks", 5),
}

data class SlotRef(val section: Section, val index: Int)

data class CoachUiState(
    val data: CoachData? = null,
    val dataStatus: String = "Loading data…",
    val refreshing: Boolean = false,
    val lane: Lane = Lane.EXP,
    /** heroId or null per slot. */
    val bans: List<Int?> = List(Section.BANS.size) { null },
    val allies: List<Int?> = List(Section.ALLIES.size) { null },
    val enemies: List<Int?> = List(Section.ENEMIES.size) { null },
    /** Your own locked-in hero (read from the screen or tapped in). */
    val myPick: Int? = null,
    val results: List<Recommendation> = emptyList(),
    /** Your lane first, then the other lanes (open ones first). */
    val laneAdvice: List<LaneAdvice> = emptyList(),
    /** Rank whose numbers are used (remembered between launches). */
    val rank: Rank = Rank.GLORY,
    /** Ban suggestions, per-enemy counters and whole-draft report. */
    val insights: DraftInsights? = null,
    val error: String? = null,
    /** Result of the last "Read screenshot", shown so you can check what the app saw. */
    val reading: String? = null,
    val readingBusy: Boolean = false,
    /** Recording mode. */
    val live: LiveState = LiveState(),
    val voice: Boolean = true,
) {
    fun slots(section: Section): List<Int?> = when (section) {
        Section.BANS -> bans
        Section.ME -> listOf(myPick)
        Section.ALLIES -> allies
        Section.ENEMIES -> enemies
    }

    val used: Set<Int> get() = (bans + allies + enemies + myPick).filterNotNull().toSet()

    /** Your own pick counts as an ally (for synergy / team gaps when advising other lanes). */
    fun draft() = DraftState(lane, bans.filterNotNull(), (allies + myPick).filterNotNull(), enemies.filterNotNull())
}

class CoachViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = DataRepository(app)
    private val config = RecommenderConfig.default()
    private val reader = ScreenReader(app)
    private var recommender: Recommender? = null
    private val prefs = app.getSharedPreferences("coach", android.content.Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(CoachUiState(rank = Rank.fromId(prefs.getString("rank", null)) ?: Rank.GLORY))
    val state: StateFlow<CoachUiState> = _state

    init {
        followLive()
        viewModelScope.launch {
            try {
                val (data, origin) = repo.loadLocal()
                setData(data, "Data: $origin")
            } catch (e: Exception) {
                _state.update { it.copy(error = "Could not load data: ${e.message}", dataStatus = "No data") }
            }
            refresh()
        }
    }

    fun refresh() {
        if (_state.value.refreshing) return
        viewModelScope.launch {
            _state.update { it.copy(refreshing = true) }
            when (val r = repo.refresh()) {
                is DataRepository.RefreshResult.Updated -> setData(r.data, "Data: downloaded just now")
                DataRepository.RefreshResult.UpToDate -> _state.update { it.copy(dataStatus = it.dataStatus.substringBefore(" ·") + " · up to date") }
                is DataRepository.RefreshResult.Failed -> _state.update { it.copy(dataStatus = it.dataStatus.substringBefore(" ·") + " · offline (${r.message})") }
            }
            _state.update { it.copy(refreshing = false) }
        }
    }

    fun setLane(lane: Lane) = mutate { it.copy(lane = lane) }

    /** Switch which rank's win rates / counters / team-ups are used. */
    fun setRank(rank: Rank) {
        prefs.edit().putString("rank", rank.id).apply()
        _state.update { it.copy(rank = rank) }
        _state.value.data?.let { recommender = Recommender(it.forRank(rank), config) }
        mutate { it }
    }

    fun setSlot(ref: SlotRef, heroId: Int?) = mutate { s ->
        fun List<Int?>.with(i: Int) = toMutableList().also { it[i] = heroId }
        when (ref.section) {
            Section.BANS -> s.copy(bans = s.bans.with(ref.index))
            Section.ME -> s.copy(myPick = heroId)
            Section.ALLIES -> s.copy(allies = s.allies.with(ref.index))
            Section.ENEMIES -> s.copy(enemies = s.enemies.with(ref.index))
        }
    }

    fun reset() = mutate { it.copy(bans = List(10) { null }, allies = List(4) { null }, enemies = List(5) { null }, myPick = null, reading = null) }

    /**
     * Screenshot mode: read a draft screenshot the owner picked, fill the slots and lane from it.
     * Recognition runs on the phone; the image is not uploaded anywhere.
     */
    fun readScreenshot(uri: Uri) {
        val data = _state.value.data ?: return
        if (_state.value.readingBusy) return
        viewModelScope.launch {
            _state.update { it.copy(readingBusy = true, reading = null) }
            try {
                val icons = reader.prepare(data)
                val bitmap = withContext(Dispatchers.IO) {
                    ImageDecoder.decodeBitmap(ImageDecoder.createSource(getApplication<Application>().contentResolver, uri)) { d, _, _ ->
                        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    }
                }
                val obs = reader.read(bitmap)
                val tracker = DraftTracker().also { it.update(obs) }
                val snap = tracker.snapshot()

                val lines = mutableListOf<String>()
                if (!obs.isDraftScreen) lines += "Not a draft screen"
                else lines += obs.phase.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() } +
                    (if (obs.myTurn) " · YOUR TURN" else "") + " · " + (snap.myLane?.label ?: "lane ?")
                if (icons in 0 until data.heroes.size * 9 / 10) lines += "go online once to load hero icons"

                mutate { s ->
                    if (!obs.isDraftScreen) s.copy(reading = lines.joinToString(" · "))
                    else withSnapshot(s, snap).copy(reading = lines.joinToString(" · "))
                }
            } catch (e: Exception) {
                _state.update { it.copy(reading = "Could not read: ${e.message}") }
            } finally {
                _state.update { it.copy(readingBusy = false) }
            }
        }
    }

    /** Copies what was recognised into the slots, keeping anything you entered by hand. */
    private fun withSnapshot(s: CoachUiState, snap: DraftSnapshot): CoachUiState {
        val draft = snap.toDraftState(s.lane)
        fun merge(found: List<Int>, old: List<Int?>, size: Int): List<Int?> {
            val keep = old.filterNotNull().filter { it !in found }
            return (found + keep).distinct().take(size).let { it + List(size - it.size) { null } }
        }
        return s.copy(
            lane = snap.myLane ?: s.lane,
            myPick = snap.myPick ?: s.myPick,
            bans = snap.bans.mapIndexed { i, id -> id ?: s.bans[i] },
            allies = merge(draft.allyPicks, s.allies, Section.ALLIES.size),
            enemies = merge(draft.enemyPicks, s.enemies, Section.ENEMIES.size),
        )
    }

    // ---- Recording mode (live coach) ----

    fun setVoice(on: Boolean) = _state.update { it.copy(voice = on) }

    /** Called after you allowed screen capture in Android's "Start recording?" prompt. */
    fun startLive(resultCode: Int, permission: Intent) {
        reset()
        DraftCaptureService.start(getApplication(), resultCode, permission, _state.value.lane, _state.value.voice, _state.value.rank)
    }

    fun stopLive() = DraftCaptureService.stop(getApplication())

    private fun followLive() = viewModelScope.launch {
        var lastSnap: DraftSnapshot? = null
        LiveCoach.state.collect { live ->
            _state.update { it.copy(live = live) }
            val snap = live.snapshot
            if (snap != null && snap != lastSnap) {
                lastSnap = snap
                mutate { withSnapshot(it, snap) }
            }
        }
    }

    private fun setData(data: CoachData, status: String) {
        recommender = Recommender(data.forRank(_state.value.rank), config)
        val s = data.statsFile
        val detail = "${s.bracket} · patch ${s.patch ?: "?"} · ${data.generatedAt.take(10)}"
        mutate { it.copy(data = data, dataStatus = "$status · $detail", error = null) }
    }

    /** Apply a change, then recompute the top 3 (fast: ~130 heroes, pure math). */
    private fun mutate(change: (CoachUiState) -> CoachUiState) {
        _state.update(change)
        val rec = recommender ?: return
        viewModelScope.launch {
            val snapshot = _state.value
            val (advice, insights) = withContext(Dispatchers.Default) {
                rec.recommendAllLanes(snapshot.draft()) to InsightBuilder(rec).build(snapshot.draft())
            }
            _state.update {
                if (it.draft() == snapshot.draft() && it.rank == snapshot.rank)
                    it.copy(results = advice.firstOrNull()?.picks.orEmpty(), laneAdvice = advice, insights = insights)
                else it
            }
        }
    }
}
