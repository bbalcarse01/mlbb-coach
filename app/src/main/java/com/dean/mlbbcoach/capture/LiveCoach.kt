package com.dean.mlbbcoach.capture

import com.dean.mlbbcoach.recommend.Recommendation
import com.dean.mlbbcoach.vision.DraftSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** What the live coach is doing right now. Shared between the capture service and the app screen. */
data class LiveState(
    val running: Boolean = false,
    val status: String = "",
    val framesRead: Int = 0,
    val snapshot: DraftSnapshot? = null,
    val results: List<Recommendation> = emptyList(),
)

object LiveCoach {
    private val _state = MutableStateFlow(LiveState())
    val state: StateFlow<LiveState> = _state

    internal fun update(change: (LiveState) -> LiveState) = _state.update(change)
}
