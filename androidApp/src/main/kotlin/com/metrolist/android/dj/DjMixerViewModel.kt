package com.metrolist.android.dj

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metrolist.shared.model.SongItem
import kotlinx.coroutines.delay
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
    val positionA: Long = 0L,
    val positionB: Long = 0L,
    val durationA: Long = 0L,
    val durationB: Long = 0L,
    val playingA: Boolean = false,
    val playingB: Boolean = false,
    val cutCurve: Boolean = false,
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
        viewModelScope.launch {
            while (true) {
                engine.tickLoops()
                mutableState.value = mutableState.value.copy(positionA = engine.deckA.currentPosition.coerceAtLeast(0L), positionB = engine.deckB.currentPosition.coerceAtLeast(0L), durationA = engine.deckA.duration.coerceAtLeast(0L), durationB = engine.deckB.duration.coerceAtLeast(0L), playingA = engine.deckA.isPlaying, playingB = engine.deckB.isPlaying, tempoA = engine.tempoA, tempoB = engine.tempoB, crossfader = engine.crossfader)
                delay(100L)
            }
        }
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
    fun setCutCurve(v: Boolean) { engine.setCutCurve(v); mutableState.value = mutableState.value.copy(cutCurve = v) }
    fun seekA(v: Long) = engine.seekA(v)
    fun seekB(v: Long) = engine.seekB(v)
    fun bendA(v: Float) = engine.bendA(v)
    fun bendB(v: Float) = engine.bendB(v)
    fun hotCue(isA: Boolean, pad: Int) = engine.hotCue(isA, pad)
    fun clearHotCue(isA: Boolean, pad: Int) = engine.clearHotCue(isA, pad)
    fun loop(isA: Boolean, beats: Int) = engine.toggleLoop(isA, 120.0, beats)
    fun stopDecks() { autoMix.stop(); engine.stopDecks(); mutableState.value = mutableState.value.copy(deckASong = null, deckBSong = null, positionA = 0L, positionB = 0L, durationA = 0L, durationB = 0L, playingA = false, playingB = false, tempoA = 1f, tempoB = 1f, crossfader = 0f, autoMixEnabled = false) }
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
}