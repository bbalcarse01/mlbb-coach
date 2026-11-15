package com.dean.mlbbcoach.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dean.mlbbcoach.data.CoachData
import com.dean.mlbbcoach.data.DataRepository
import com.dean.mlbbcoach.data.Lane
import com.dean.mlbbcoach.recommend.DraftState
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
    ALLIES("Ally picks (not you)", 4),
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
    val results: List<Recommendation> = emptyList(),
    val error: String? = null,
) {
    fun slots(section: Section): List<Int?> = when (section) {
        Section.BANS -> bans
        Section.ALLIES -> allies
        Section.ENEMIES -> enemies
    }

    val used: Set<Int> get() = (bans + allies + enemies).filterNotNull().toSet()

    fun draft() = DraftState(lane, bans.filterNotNull(), allies.filterNotNull(), enemies.filterNotNull())
}

class CoachViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = DataRepository(app)
    private val config = RecommenderConfig.default()
    private var recommender: Recommender? = null

    private val _state = MutableStateFlow(CoachUiState())
    val state: StateFlow<CoachUiState> = _state

    init {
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

    fun setSlot(ref: SlotRef, heroId: Int?) = mutate { s ->
        fun List<Int?>.with(i: Int) = toMutableList().also { it[i] = heroId }
        when (ref.section) {
            Section.BANS -> s.copy(bans = s.bans.with(ref.index))
            Section.ALLIES -> s.copy(allies = s.allies.with(ref.index))
            Section.ENEMIES -> s.copy(enemies = s.enemies.with(ref.index))
        }
    }

    fun reset() = mutate { it.copy(bans = List(10) { null }, allies = List(4) { null }, enemies = List(5) { null }) }

    private fun setData(data: CoachData, status: String) {
        recommender = Recommender(data, config)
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
            val results = withContext(Dispatchers.Default) { rec.recommend(snapshot.draft()) }
            _state.update { if (it.draft() == snapshot.draft()) it.copy(results = results) else it }
        }
    }
}
