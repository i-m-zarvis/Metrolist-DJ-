package com.metrolist.android.dj

import androidx.lifecycle.ViewModel
import android.media.AudioTrack
import androidx.lifecycle.viewModelScope
import com.metrolist.shared.db.daos.DatabaseDao
import com.metrolist.shared.db.entities.Playlist
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.model.SearchFilter
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.state.GlobalYouTubeRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class DjLiveTelemetry(
    val positionA: Long = 0L, val positionB: Long = 0L,
    val durationA: Long = 0L, val durationB: Long = 0L,
    val levelA: Float = 0f, val levelB: Float = 0f,
    val waveformA: FloatArray = FloatArray(96), val waveformB: FloatArray = FloatArray(96),
    val setElapsedSec: Long = 0L,
)
private val EMPTY_DJ_WAVEFORM = FloatArray(0)

internal data class DjMixerState(
    val loadingA: Boolean = false, val loadingB: Boolean = false,
    val likedSongs: List<SongItem> = emptyList(), val downloadedSongs: List<SongItem> = emptyList(),
    val deckASong: SongItem? = null, val deckBSong: SongItem? = null,
    val queue: List<SongItem> = emptyList(), val crossfader: Float = 0f,
    val tempoA: Float = 1f, val tempoB: Float = 1f,
    val positionA: Long = 0L, val positionB: Long = 0L, val durationA: Long = 0L, val durationB: Long = 0L,
    val playingA: Boolean = false, val playingB: Boolean = false, val cutCurve: Boolean = false,
    val autoMixEnabled: Boolean = false, val autoMixDuration: AutoMixDuration = AutoMixDuration.EIGHT,
    val autoBassSwap: Boolean = true, val deckAState: DeckState = DeckState(), val deckBState: DeckState = DeckState(),
    val bpmA: Float? = null, val bpmB: Float? = null, val searchResults: List<SongItem> = emptyList(),
    val isSearching: Boolean = false, val playlists: List<Playlist> = emptyList(), val selectedPlaylist: String? = null,
    val playlistSongs: List<SongItem> = emptyList(), val error: String? = null,
    val masterVolume: Float = 1f, val splitCueEnabled: Boolean = false,
    val boothTheme: DjBoothTheme = DjBoothTheme.CYBER_CLUB,
    val partyLightsEnabled: Boolean = true,
    val setStartedAtMs: Long? = null,
    val setElapsedSec: Long = 0L,
    val tracksPlayedCount: Int = 0,
    val hypeVolume: Float = 0.85f,
)

internal class DjMixerViewModel(
    private val engine: DualDeckEngine,
    private val autoMix: AutoMixController,
    private val bpmLookup: BpmLookupService,
    private val databaseDao: DatabaseDao,
) : ViewModel() {
    private val mutableState = MutableStateFlow(DjMixerState())
    val state = mutableState.asStateFlow()
    private val mutableTelemetry = MutableStateFlow(DjLiveTelemetry())
    val telemetry = mutableTelemetry.asStateFlow()
    private val tapTempo = TapTempoCalculator()
    private val hypeSampler = DjHypeSampler()
    private var tappedBpm: Double? = null
    private var lookupA: Job? = null
    private var lookupB: Job? = null
    private var searchJob: Job? = null

    private fun refreshEffectiveBpm(isA: Boolean, bpm: Float? = if (isA) state.value.bpmA else state.value.bpmB) {
        engine.updateEffectiveBpm(isA, bpm ?: 120f)
    }

    init {
        mutableState.value = mutableState.value.copy(queue = DjMixerSession.pendingQueue.toList())
        viewModelScope.launch {
            databaseDao.playlistsByNameAsc().collect { rows -> mutableState.update { it.copy(playlists = rows) } }
        }
        viewModelScope.launch(Dispatchers.Default) {
            databaseDao.likedSongsByCreateDateAsc().collect { rows ->
                mutableState.update { it.copy(likedSongs = rows.map { row -> row.toSongItem() }.asReversed().take(100)) }
            }
        }
        viewModelScope.launch(Dispatchers.Default) {
            databaseDao.downloadedSongsByCreateDateAsc().collect { rows ->
                mutableState.update { it.copy(downloadedSongs = rows.map { row -> row.toSongItem() }.asReversed().take(100)) }
            }
        }
        viewModelScope.launch {
            var hadActivePlayback = false
            while (true) {
                val pendingA = DjMixerSession.pendingDeckA
                val pendingB = DjMixerSession.pendingDeckB
                if (pendingA != null) { DjMixerSession.pendingDeckA = null; loadA(pendingA) }
                if (pendingB != null) { DjMixerSession.pendingDeckB = null; loadB(pendingB) }
                val pending = synchronized(DjMixerSession.pendingQueue) { DjMixerSession.pendingQueue.toList().also { DjMixerSession.pendingQueue.clear() } }
                if (pending.isNotEmpty()) mutableState.value = mutableState.value.copy(queue = mutableState.value.queue + pending)
                engine.tickLoops()
                val playingA = engine.deckA.isPlaying
                val playingB = engine.deckB.isPlaying
                val active = playingA || playingB
                val now = System.currentTimeMillis()
                val current = mutableState.value
                val startedAt = current.setStartedAtMs ?: if (active) now else null
                val da = engine.deckState(true)
                val db = engine.deckState(false)
                if (active || hadActivePlayback) {
                    mutableTelemetry.value = DjLiveTelemetry(
                        engine.deckA.currentPosition.coerceAtLeast(0L), engine.deckB.currentPosition.coerceAtLeast(0L),
                        engine.deckA.duration.coerceAtLeast(0L), engine.deckB.duration.coerceAtLeast(0L),
                        da.level, db.level, da.waveform, db.waveform,
                        startedAt?.let { ((now-it).coerceAtLeast(0L)/1000L) } ?: 0L,
                    )
                }
                val nextA = da.copy(waveform = EMPTY_DJ_WAVEFORM, level = 0f)
                val nextB = db.copy(waveform = EMPTY_DJ_WAVEFORM, level = 0f)
                val latest = mutableState.value
                val nextStartedAt = latest.setStartedAtMs ?: startedAt
                val changed = latest.playingA != playingA || latest.playingB != playingB ||
                    latest.tempoA != engine.tempoA || latest.tempoB != engine.tempoB ||
                    latest.crossfader != engine.crossfader || latest.masterVolume != engine.masterVolume ||
                    latest.splitCueEnabled != engine.splitCueEnabled || latest.setStartedAtMs != nextStartedAt ||
                    latest.deckAState != nextA || latest.deckBState != nextB
                if (changed) mutableState.value = latest.copy(
                    playingA = playingA, playingB = playingB, tempoA = engine.tempoA, tempoB = engine.tempoB,
                    crossfader = engine.crossfader, deckAState = nextA, deckBState = nextB,
                    masterVolume = engine.masterVolume, splitCueEnabled = engine.splitCueEnabled,
                    setStartedAtMs = nextStartedAt,
                )
                hadActivePlayback = active
                delay(if (active) 50L else 150L)
            }
        }
    }

    private fun syncNow() {
        val now = System.currentTimeMillis()
        val current = mutableState.value
        val playingA = engine.deckA.isPlaying; val playingB = engine.deckB.isPlaying
        val startedAt = current.setStartedAtMs ?: if (playingA || playingB) now else null
        val da = engine.deckState(true)
        val db = engine.deckState(false)
        mutableState.value = current.copy(
            playingA = playingA, playingB = playingB, tempoA = engine.tempoA, tempoB = engine.tempoB,
            crossfader = engine.crossfader, masterVolume = engine.masterVolume, splitCueEnabled = engine.splitCueEnabled,
            deckAState = da.copy(waveform = EMPTY_DJ_WAVEFORM, level = 0f),
            deckBState = db.copy(waveform = EMPTY_DJ_WAVEFORM, level = 0f), setStartedAtMs = startedAt,
        )
        mutableTelemetry.value = DjLiveTelemetry(
            engine.deckA.currentPosition.coerceAtLeast(0L), engine.deckB.currentPosition.coerceAtLeast(0L),
            engine.deckA.duration.coerceAtLeast(0L), engine.deckB.duration.coerceAtLeast(0L),
            da.level, db.level, da.waveform, db.waveform,
            startedAt?.let { ((now-it).coerceAtLeast(0L)/1000L) } ?: 0L,
        )
    }
    fun loadA(song: SongItem) = load(song, true)
    fun loadB(song: SongItem) = load(song, false)
    private fun load(song: SongItem, isA: Boolean) = viewModelScope.launch {
        mutableState.update { current -> if (isA) current.copy(loadingA = true, error = null) else current.copy(loadingB = true, error = null) }
        mutableTelemetry.value = mutableTelemetry.value.copy(
            positionA = if (isA) 0L else mutableTelemetry.value.positionA,
            positionB = if (!isA) 0L else mutableTelemetry.value.positionB,
            durationA = if (isA) 0L else mutableTelemetry.value.durationA,
            durationB = if (!isA) 0L else mutableTelemetry.value.durationB,
            waveformA = if (isA) FloatArray(96) else mutableTelemetry.value.waveformA,
            waveformB = if (!isA) FloatArray(96) else mutableTelemetry.value.waveformB,
            levelA = if (isA) 0f else mutableTelemetry.value.levelA,
            levelB = if (!isA) 0f else mutableTelemetry.value.levelB,
        )
        runCatching { if (isA) engine.loadDeckA(song) else engine.loadDeckB(song) }.onSuccess {
            mutableState.update { current ->
                if (isA) current.copy(deckASong = song, bpmA = null, error = null, loadingA = false, tracksPlayedCount = current.tracksPlayedCount + 1)
                else current.copy(deckBSong = song, bpmB = null, error = null, loadingB = false, tracksPlayedCount = current.tracksPlayedCount + 1)
            }
            syncNow()
            val savedBpm = engine.savedBpmFor(song.id)
            if (savedBpm != null) {
                mutableState.update { current -> if (isA) current.copy(bpmA = savedBpm) else current.copy(bpmB = savedBpm) }
                refreshEffectiveBpm(isA, savedBpm)
            } else startBpmLookup(song, isA)
        }.onFailure { error ->
            mutableState.update { current ->
                if (isA) current.copy(loadingA = false, error = error.message ?: "Deck failed to load")
                else current.copy(loadingB = false, error = error.message ?: "Deck failed to load")
            }
        }
    }

    private fun startBpmLookup(song: SongItem, isA: Boolean): Job {
        val old = if (isA) lookupA else lookupB
        old?.cancel()
        val job = viewModelScope.launch {
            val artist = song.artists.joinToString(", ") { it.name }
            val remote = bpmLookup.lookupRemote(song.id, artist, song.title)
            if (remote != null) {
                mutableState.value = if (isA) mutableState.value.copy(bpmA = remote) else mutableState.value.copy(bpmB = remote)
                engine.saveTrackBpm(song.id, remote)
                refreshEffectiveBpm(isA, remote)
                return@launch
            }
            val player = if (isA) engine.deckA else engine.deckB
            val deadline = System.currentTimeMillis() + 20_000L
            while (engine.capturedMonoPcm(isA).size < 11_025 && System.currentTimeMillis() < deadline) delay(250L)
            val pcm = engine.capturedMonoPcm(isA)
            val fallback = withContext(Dispatchers.Default) { bpmLookup.estimateBpm(pcm) }
            if (fallback != null) {
                mutableState.value = if (isA) mutableState.value.copy(bpmA = fallback) else mutableState.value.copy(bpmB = fallback)
                engine.saveTrackBpm(song.id, fallback)
                refreshEffectiveBpm(isA, fallback)
            }
        }
        if (isA) lookupA = job else lookupB = job
        return job
    }

    fun addToQueue(song: SongItem) { mutableState.value = mutableState.value.copy(queue = mutableState.value.queue + song) }
    fun moveQueueItem(from: Int, to: Int) { val q = state.value.queue.toMutableList(); if (from in q.indices && to in q.indices) { val item = q.removeAt(from); q.add(to, item); mutableState.value = state.value.copy(queue = q) } }
    fun removeFromQueue(index: Int) { mutableState.value = mutableState.value.copy(queue = mutableState.value.queue.toMutableList().also { if (index in it.indices) it.removeAt(index) }) }
    fun setCrossfader(v: Float) { engine.setCrossfader(v); syncNow() }
    fun setCutCurve(v: Boolean) { engine.setCutCurve(v); mutableState.value = mutableState.value.copy(cutCurve = v) }
    fun seekA(v: Long) { engine.seekA(v); syncNow() }; fun seekB(v: Long) { engine.seekB(v); syncNow() }
    fun bendA(v: Float) = engine.bendA(v); fun bendB(v: Float) = engine.bendB(v)
    fun hotCue(isA: Boolean, pad: Int) { engine.hotCue(isA, pad); syncNow() }; fun clearHotCue(isA: Boolean, pad: Int) { engine.clearHotCue(isA, pad); syncNow() }
    fun loop(isA: Boolean, beats: Int) {
        val wasActive = if (isA) state.value.deckAState.activeLoopBeatsFloat > 0f else state.value.deckBState.activeLoopBeatsFloat > 0f
        engine.toggleLoop(isA, engine.effectiveBpm(isA, if (isA) state.value.bpmA else state.value.bpmB), beats)
        if (wasActive) engine.endSlipAction(isA) else engine.beginSlipAction(isA)
        syncNow()
    }
    fun setChannelVolume(isA: Boolean, value: Float) { engine.setChannelVolume(isA, value); syncNow() }
    fun setMasterVolume(value: Float) { engine.setMasterVolume(value); syncNow() }
    fun toggleSplitCue() { engine.setSplitCue(!engine.splitCueEnabled); syncNow() }
    fun togglePfl(isA: Boolean) { engine.setPfl(isA, !(if (isA) state.value.deckAState.pflEnabled else state.value.deckBState.pflEnabled)); syncNow() }
    fun toggleEqKill(isA: Boolean, band: Int) { engine.toggleEqKill(isA, band); syncNow() }
    fun cyclePitchRange(isA: Boolean) {
        val current = if (isA) state.value.deckAState.pitchRange else state.value.deckBState.pitchRange
        val next = when (current) {
            PitchRange.EIGHT -> PitchRange.SIXTEEN
            PitchRange.SIXTEEN -> PitchRange.WIDE
            PitchRange.WIDE -> PitchRange.EIGHT
        }
        engine.setPitchRange(isA, next)
        refreshEffectiveBpm(isA)
        syncNow()
    }
    fun setPitchNudge(isA: Boolean, direction: Int) = engine.setNudge(isA, direction)
    fun toggleSlipMode(isA: Boolean) { engine.setSlipMode(isA, !(if (isA) state.value.deckAState.slipMode else state.value.deckBState.slipMode)); syncNow() }
    fun beginSlip(isA: Boolean) = engine.beginSlipAction(isA)
    fun endSlip(isA: Boolean) = engine.endSlipAction(isA)
    fun beatJump(isA: Boolean, beats: Float) {
        engine.beatJump(isA, engine.effectiveBpm(isA, if (isA) state.value.bpmA else state.value.bpmB), beats)
        syncNow()
    }
    fun halveLoop(isA: Boolean) { engine.halveLoop(isA); syncNow() }
    fun doubleLoop(isA: Boolean) { engine.doubleLoop(isA); syncNow() }
    fun exitLoop(isA: Boolean) { engine.exitLoop(isA); engine.endSlipAction(isA); syncNow() }
    fun stopDecks() { autoMix.stop(); engine.stopDecks(); mutableState.value = mutableState.value.copy(deckASong=null,deckBSong=null,playingA=false,playingB=false,queue=state.value.queue,autoMixEnabled=false,bpmA=null,bpmB=null,deckAState=DeckState(waveform=EMPTY_DJ_WAVEFORM),deckBState=DeckState(waveform=EMPTY_DJ_WAVEFORM),setStartedAtMs=null,setElapsedSec=0L,tracksPlayedCount=0); mutableTelemetry.value = DjLiveTelemetry(); syncNow() }
    fun setTempoA(v: Float) { engine.setTempoA(v); refreshEffectiveBpm(true); syncNow() }
    fun setTempoB(v: Float) { engine.setTempoB(v); refreshEffectiveBpm(false); syncNow() }
    fun playA() { engine.togglePlayA(); syncNow() }; fun playB() { engine.togglePlayB(); syncNow() }
    fun previewCueStart(isA:Boolean) { engine.previewCueStart(isA); syncNow() }
    fun previewCueRelease(isA:Boolean) { engine.previewCueRelease(isA); syncNow() }
    fun cueA() = engine.triggerCueA(); fun cueB() = engine.triggerCueB(); fun setCueA() = engine.setCueA(); fun setCueB() = engine.setCueB()
    fun tapBpm(isA:Boolean) {
        tapTempo.tap()?.let {
            tappedBpm = it
            val bpm = it.toFloat()
            mutableState.value = if (isA) state.value.copy(bpmA = bpm) else state.value.copy(bpmB = bpm)
            val loadedSong = if (isA) state.value.deckASong else state.value.deckBSong
            if (loadedSong != null) engine.saveTrackBpm(loadedSong.id, bpm)
            refreshEffectiveBpm(isA, bpm)
            if (isA && state.value.bpmB != null) engine.syncDeck(false, state.value.bpmB!!.toDouble(), it)
            else if (!isA && state.value.bpmA != null) engine.syncDeck(true, state.value.bpmA!!.toDouble(), it)
            refreshEffectiveBpm(true)
            refreshEffectiveBpm(false)
        }
        syncNow()
    }
    fun syncDeck(isA:Boolean) {
        val myBaseBpm = if (isA) state.value.bpmA else state.value.bpmB
        val otherBaseBpm = if (isA) state.value.bpmB else state.value.bpmA
        if (myBaseBpm != null && otherBaseBpm != null) {
            engine.syncDeck(isA, myBaseBpm.toDouble(), engine.effectiveBpm(!isA, otherBaseBpm))
            refreshEffectiveBpm(isA, myBaseBpm)
            refreshEffectiveBpm(!isA, otherBaseBpm)
        }
        syncNow()
    }
    fun nudgeBpm(isA:Boolean,delta:Float) { if(isA)engine.bendA(delta) else engine.bendB(delta) }
    fun toggleKeyLock(isA:Boolean) { engine.setKeyLock(isA, !(if(isA)state.value.deckAState.keyLock else state.value.deckBState.keyLock)); syncNow() }
    fun setEq(isA:Boolean,low:Float?=null,mid:Float?=null,high:Float?=null) { engine.setEq(isA,low,mid,high); syncNow() }
    fun setLowEq(isA:Boolean,value:Float) { engine.setLowEq(isA,value); syncNow() }; fun setMidEq(isA:Boolean,value:Float) { engine.setMidEq(isA,value); syncNow() }
    fun setHighEq(isA:Boolean,value:Float) { engine.setHighEq(isA,value); syncNow() }; fun setFilter(isA:Boolean,value:Float) { engine.setFilter(isA,value); syncNow() }
    fun setFxType(isA: Boolean, type: DjEffectType) { engine.setFxType(isA, type); syncNow() }
    fun setFxPad(isA: Boolean, paramX: Float, wetY: Float) { engine.setFxPad(isA, paramX, wetY); syncNow() }
    fun setFxBeatDivision(isA: Boolean, division: BeatDivision) { engine.setFxBeatDivision(isA, division); syncNow() }
    fun clearFx(isA: Boolean) { engine.clearFx(isA); syncNow() }
    fun triggerVinylBrake(isA: Boolean) = engine.triggerVinylBrake(isA, viewModelScope)
    fun triggerEchoOut(isA: Boolean) = engine.triggerEchoOut(isA, viewModelScope)
    fun toggleAutoMix() = setAutoMix(!state.value.autoMixEnabled)
    fun setAutoMixDuration(duration:AutoMixDuration) { mutableState.value=mutableState.value.copy(autoMixDuration=duration); if(state.value.autoMixEnabled)setAutoMix(true,duration) }
    fun toggleAutoBassSwap() { autoMix.autoBassSwap=!autoMix.autoBassSwap; mutableState.value=mutableState.value.copy(autoBassSwap=autoMix.autoBassSwap) }
    private fun setAutoMix(enabled:Boolean,duration:AutoMixDuration=state.value.autoMixDuration) {
        mutableState.value = state.value.copy(autoMixEnabled = enabled, autoMixDuration = duration)
        if(enabled) autoMix.start(
            duration,
            preloadIncoming = { incomingA ->
                val next = state.value.queue.firstOrNull() ?: return@start
                if (incomingA) {
                    engine.loadDeckA(next, autoplay = false)
                    mutableState.value = state.value.copy(deckASong = next, bpmA = null, tracksPlayedCount = state.value.tracksPlayedCount + 1)
                } else {
                    engine.loadDeckB(next, autoplay = false)
                    mutableState.value = state.value.copy(deckBSong = next, bpmB = null, tracksPlayedCount = state.value.tracksPlayedCount + 1)
                }
                val artist = next.artists.joinToString(", ") { it.name }
                val remoteBpm = bpmLookup.lookupRemote(next.id, artist, next.title)
                if (remoteBpm != null) {
                    engine.saveTrackBpm(next.id, remoteBpm)
                    mutableState.value = if (incomingA) state.value.copy(bpmA = remoteBpm) else state.value.copy(bpmB = remoteBpm)
                    refreshEffectiveBpm(incomingA, remoteBpm)
                }
            },
            outgoingBpm = { isA -> if(isA)state.value.bpmA else state.value.bpmB },
            incomingBpm = { isA -> if(isA)state.value.bpmA else state.value.bpmB },
            hasNext = { state.value.queue.isNotEmpty() },
            consumeNext = { mutableState.value=state.value.copy(queue=state.value.queue.drop(1)) },
            enabled = { state.value.autoMixEnabled },
        ) else autoMix.stop()
    }

    fun searchSongs(query:String) {
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            if (query.isBlank()) { mutableState.value=state.value.copy(searchResults=emptyList(),isSearching=false); return@launch }
            mutableState.value=state.value.copy(isSearching=true,error=null)
            delay(300L)
            try {
                val results=withContext(Dispatchers.IO) { GlobalYouTubeRepository.instance.searchFiltered(query=query,filter=SearchFilter.SONG).items.filterIsInstance<SongItem>() }
                mutableState.value=state.value.copy(searchResults=results,isSearching=false)
            } catch (cancelled:kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error:Throwable) { mutableState.value=state.value.copy(isSearching=false,error=error.message ?: "Search failed") }
        }
    }

    suspend fun loadPlaylistSongs(playlistId:String):List<SongItem> =
        databaseDao.playlistSongs(playlistId).first().map { it.toSongItem() }.also { mutableState.value=state.value.copy(selectedPlaylist=playlistId,playlistSongs=it) }
    fun selectPlaylist(playlistId:String?) { mutableState.value=state.value.copy(selectedPlaylist=playlistId,playlistSongs=emptyList()) }
    fun queuePlaylist(playlistId:String) = viewModelScope.launch { addAllToQueue(loadPlaylistSongs(playlistId)) }
    fun addAllToQueue(songs:List<SongItem>) { mutableState.value=state.value.copy(queue=state.value.queue+songs) }
    fun cycleBoothTheme() {
        val themes = DjBoothTheme.entries
        val next = (themes.indexOf(state.value.boothTheme) + 1) % themes.size
        mutableState.value = state.value.copy(boothTheme = themes[next])
    }
    fun togglePartyLights() {
        mutableState.value = state.value.copy(partyLightsEnabled = !state.value.partyLightsEnabled)
    }
    fun triggerHype(sound: HypeSound) = hypeSampler.trigger(sound, viewModelScope)
    fun setHypeVolume(value: Float) {
        val volume = value.coerceIn(0f, 1f)
        hypeSampler.volume = volume
        mutableState.value = state.value.copy(hypeVolume = volume)
    }

    override fun onCleared() {
        hypeSampler.release()
        super.onCleared()
    }

}