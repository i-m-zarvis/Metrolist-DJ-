package com.metrolist.android.dj

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metrolist.shared.model.SongItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal data class DjMixerState(
    val deckASong: SongItem? = null,
    val deckBSong: SongItem? = null,
    val queue: List<SongItem> = emptyList(),
    val crossfader: Float = 0f,
    val tempoA: Float = 1f,
    val tempoB: Float = 1f,
    val autoMixEnabled: Boolean = false,
    val autoMixDuration: AutoMixDuration = AutoMixDuration.EIGHT,
    val error: String? = null,
)

internal class DjMixerViewModel(
    private val engine: DualDeckEngine,
    private val autoMix: AutoMixController,
) : ViewModel() {
    private val mutableState = MutableStateFlow(DjMixerState())
    val state = mutableState.asStateFlow()
    private val tapTempo = TapTempoCalculator()
    private var bpm: Double? = null

    init {
        val queued = DjMixerSession.pendingQueue.toList()
        mutableState.value = mutableState.value.copy(queue = queued)
        DjMixerSession.pendingQueue.clear()
        DjMixerSession.pendingDeckA?.let(::loadA)
        DjMixerSession.pendingDeckB?.let(::loadB)
        DjMixerSession.pendingDeckA = null
        DjMixerSession.pendingDeckB = null
    }

    fun loadA(song: SongItem) = viewModelScope.launch {
        runCatching { engine.loadDeckA(song) }.onSuccess {
            mutableState.value = mutableState.value.copy(deckASong = song, error = null)
        }.onFailure {
            mutableState.value = mutableState.value.copy(error = it.message ?: "Deck A failed to load")
        }
    }
    fun loadB(song: SongItem) = viewModelScope.launch {
        runCatching { engine.loadDeckB(song) }.onSuccess {
            mutableState.value = mutableState.value.copy(deckBSong = song, error = null)
        }.onFailure {
            mutableState.value = mutableState.value.copy(error = it.message ?: "Deck B failed to load")
        }
    }
    fun addToQueue(song: SongItem) { mutableState.value = mutableState.value.copy(queue = mutableState.value.queue + song) }
    fun setCrossfader(v: Float) { engine.setCrossfader(v); mutableState.value = mutableState.value.copy(crossfader = v) }
    fun setTempoA(v: Float) { engine.setTempoA(v); mutableState.value = mutableState.value.copy(tempoA = v) }
    fun setTempoB(v: Float) { engine.setTempoB(v); mutableState.value = mutableState.value.copy(tempoB = v) }
    fun playA() = engine.playA()
    fun playB() = engine.playB()
    fun cueA() = engine.triggerCueA()
    fun cueB() = engine.triggerCueB()
    fun setCueA() = engine.setCueA()
    fun setCueB() = engine.setCueB()
    fun tapTempo(): Double? = tapTempo.tap()?.also { bpm = it }
    fun syncToTappedTempo(deckBpm: Double) { bpm?.let { engine.syncBToA(deckBpm, it) } }
    fun setAutoMix(enabled: Boolean, duration: AutoMixDuration = state.value.autoMixDuration) {
        if (enabled) {
            autoMix.start(duration) {
                if (mutableState.value.deckBSong == null) {
                    val next = mutableState.value.queue.firstOrNull()
                    if (next != null) {
                        engine.loadDeckB(next)
                        mutableState.value = mutableState.value.copy(deckBSong = next)
                    }
                }
            }
        } else {
            autoMix.stop()
        }
        mutableState.value = mutableState.value.copy(autoMixEnabled = enabled, autoMixDuration = duration)
    }
    override fun onCleared() { autoMix.stop(); engine.close() }
}