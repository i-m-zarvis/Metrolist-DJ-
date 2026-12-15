package com.metrolist.android.dj

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.common.util.UnstableApi
import androidx.annotation.OptIn
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.SeekableMediaSource
import com.metrolist.shared.youtube.playback.PlaybackResource
import com.metrolist.shared.youtube.playback.StreamResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal data class DeckState(val lowEq: Float = 0f, val midEq: Float = 0f, val highEq: Float = 0f, val filter: Float = 0f, val waveform: FloatArray = FloatArray(96), val level: Float = 0f, val activeLoopBeats: Int = 0, val hotCuesActive: List<Boolean> = listOf(false, false), val keyLock: Boolean = true, val fxType: DjEffectType = DjEffectType.NONE, val fxWet: Float = 0f, val fxParam: Float = 0.5f, val beatDivision: BeatDivision = BeatDivision.HALF, val isTransitionFxActive: Boolean = false)

@OptIn(UnstableApi::class)
internal class DualDeckEngine(
    context: Context,
    private val resolver: StreamResolver,
    private val sources: DjMediaSourceFactory,
) {
    private val appContext = context.applicationContext
    private val processorA = DjDeckAudioProcessor()
    private val processorB = DjDeckAudioProcessor()
    val deckA: ExoPlayer = createDeck(true, processorA)
    val deckB: ExoPlayer = createDeck(false, processorB)
    private var resourceA: PlaybackResource? = null
    private var resourceB: PlaybackResource? = null
    private val sourcesA = mutableListOf<SeekableMediaSource>()
    private val sourcesB = mutableListOf<SeekableMediaSource>()
    private var cueA = 0L
    private var cueB = 0L
    private var cutCurve = false
    private val hotCuesA = LongArray(2) { -1L }
    private val hotCuesB = LongArray(2) { -1L }
    private var loopStartA = -1L
    private var loopEndA = -1L
    private var loopStartB = -1L
    private var loopEndB = -1L
    private var loopBeatsA = 0
    private var loopBeatsB = 0
    private var previewingA = false
    private var previewingB = false
    private var bendOffsetA = 0f
    private var bendOffsetB = 0f
    private var transitionJobA: Job? = null
    private var transitionJobB: Job? = null
    var keyLockA = true
        private set
    var keyLockB = true
        private set
    var crossfader = 0f
        private set
    var tempoA = 1f
        private set
    var tempoB = 1f
        private set
    fun effectiveBpm(isA: Boolean, detectedBpm: Float?): Double = (detectedBpm ?: 120f).toDouble() * (if (isA) tempoA else tempoB)

    init { setCrossfader(0f) }

    private fun createDeck(handleAudioFocus: Boolean, processor: DjDeckAudioProcessor): ExoPlayer {
        val renderersFactory = object : DefaultRenderersFactory(appContext) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink = DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(false)
                .setAudioProcessors(arrayOf(processor))
                .build()
        }
        return ExoPlayer.Builder(appContext, renderersFactory)
            .setAudioAttributes(AudioAttributes.DEFAULT, handleAudioFocus)
            .setHandleAudioBecomingNoisy(true)
            .build()
            .apply { repeatMode = Player.REPEAT_MODE_OFF }
    }

    suspend fun loadDeckA(song: SongItem, autoplay: Boolean = false) = load(song, deckA, true, autoplay)
    suspend fun loadDeckB(song: SongItem, autoplay: Boolean = false) = load(song, deckB, false, autoplay)

    private suspend fun load(song: SongItem, player: ExoPlayer, isA: Boolean, autoplay: Boolean) {
        cancelDeckTransition(isA)
        clearFx(isA)
        val resource = withContext(Dispatchers.IO) {
            resolver.resolve(song.id, ContentHints(), AudioQuality.AUTO, song)
        }
        val openedSources = if (isA) sourcesA else sourcesB
        if (isA) {
            cueA=0L; hotCuesA.fill(-1L); loopStartA=-1L; loopEndA=-1L; loopBeatsA=0; bendOffsetA=0f; setTempoA(1f); previewingA=false
        } else {
            cueB=0L; hotCuesB.fill(-1L); loopStartB=-1L; loopEndB=-1L; loopBeatsB=0; bendOffsetB=0f; setTempoB(1f); previewingB=false
        }
        (if (isA) processorA else processorB).resetCapture()
        withContext(Dispatchers.Main.immediate) {
            openedSources.forEach { runCatching { it.close() } }
            openedSources.clear()
        }
        withContext(Dispatchers.Main.immediate) {
            val source = sources.createSabrMediaSource(resource, onSourceOpened = { openedSources += it })
            player.stop()
            player.clearMediaItems()
            player.setMediaSource(source)
            player.prepare()
            player.seekTo(0L)
            player.playWhenReady = autoplay
        }
        if (isA) resourceA = resource else resourceB = resource
    }

    fun setEq(isA: Boolean, low: Float? = null, mid: Float? = null, high: Float? = null) {
        val processor = if (isA) processorA else processorB
        val current = processor.currentControls()
        processor.setControls(current.copy(lowDb = low ?: current.lowDb, midDb = mid ?: current.midDb, highDb = high ?: current.highDb))
    }
    fun setLowEq(isA: Boolean, value: Float) = setEq(isA, low = value)
    fun setMidEq(isA: Boolean, value: Float) = setEq(isA, mid = value)
    fun setHighEq(isA: Boolean, value: Float) = setEq(isA, high = value)
    fun setFilter(isA: Boolean, value: Float) {
        val processor = if (isA) processorA else processorB
        processor.setControls(processor.currentControls().copy(filter = value))
    }
    fun deckState(isA: Boolean): DeckState {
        val processor = if (isA) processorA else processorB
        val c = processor.currentControls()
        val cues = if (isA) hotCuesA else hotCuesB
        val player = if (isA) deckA else deckB
        return DeckState(c.lowDb, c.midDb, c.highDb, c.filter, processor.waveform(), if (player.isPlaying) processor.currentLevel else 0f, if (isA) loopBeatsA else loopBeatsB, cues.map { it >= 0L }, if (isA) keyLockA else keyLockB, c.fxType, c.fxWet, c.fxParam, c.beatDivision, (if (isA) transitionJobA else transitionJobB)?.isActive == true)
    }
    fun setFxType(isA: Boolean, type: DjEffectType) {
        val processor = if (isA) processorA else processorB
        processor.setControls(processor.currentControls().copy(fxType = type))
    }
    fun setFxPad(isA: Boolean, paramX: Float, wetY: Float) {
        val processor = if (isA) processorA else processorB
        processor.setControls(processor.currentControls().copy(fxParam = paramX.coerceIn(0f, 1f), fxWet = wetY.coerceIn(0f, 1f)))
    }
    fun setFxBeatDivision(isA: Boolean, division: BeatDivision) {
        val processor = if (isA) processorA else processorB
        processor.setControls(processor.currentControls().copy(beatDivision = division))
    }
    fun clearFx(isA: Boolean) {
        val processor = if (isA) processorA else processorB
        processor.setControls(processor.currentControls().copy(fxType = DjEffectType.NONE, fxWet = 0f, echoOutDryCut = false))
    }
    fun updateEffectiveBpm(isA: Boolean, detectedBpm: Float) {
        val processor = if (isA) processorA else processorB
        val tempo = if (isA) tempoA else tempoB
        processor.setControls(processor.currentControls().copy(effectiveBpm = (detectedBpm * tempo).coerceIn(30f, 300f)))
    }

    private fun cancelDeckTransition(isA: Boolean) {
        if (isA) {
            transitionJobA?.cancel()
            transitionJobA = null
        } else {
            transitionJobB?.cancel()
            transitionJobB = null
        }
        clearFx(isA)
    }

    fun triggerVinylBrake(isA: Boolean, scope: CoroutineScope) {
        val player = if (isA) deckA else deckB
        if (!player.isPlaying) return
        cancelDeckTransition(isA)
        val savedKeyLock = if (isA) keyLockA else keyLockB
        val savedTempo = if (isA) tempoA else tempoB
        if (isA) keyLockA = false else keyLockB = false
        val job = scope.launch {
            try {
                val steps = 28
                for (step in 1..steps) {
                    delay(25L)
                    if (!isActive) break
                    val speed = (savedTempo - (savedTempo - 0.06f) * (step.toFloat() / steps)).coerceAtLeast(0.06f)
                    player.setPlaybackParameters(PlaybackParameters(speed, speed))
                }
                if (isActive) player.pause()
            } finally {
                if (isA) {
                    keyLockA = savedKeyLock
                    tempoA = savedTempo
                } else {
                    keyLockB = savedKeyLock
                    tempoB = savedTempo
                }
                applyPlaybackParameters(isA)
            }
        }
        if (isA) transitionJobA = job else transitionJobB = job
    }

    fun triggerEchoOut(isA: Boolean, scope: CoroutineScope) {
        val player = if (isA) deckA else deckB
        if (!player.isPlaying) return
        cancelDeckTransition(isA)
        val processor = if (isA) processorA else processorB
        processor.setControls(
            processor.currentControls().copy(
                fxType = DjEffectType.ECHO,
                beatDivision = BeatDivision.HALF,
                fxWet = 0.78f,
                fxParam = 0.68f,
                echoOutDryCut = true,
            ),
        )
        val job = scope.launch {
            try {
                delay(1_800L)
                if (isActive) player.pause()
            } finally {
                clearFx(isA)
            }
        }
        if (isA) transitionJobA = job else transitionJobB = job
    }

    fun waveform(isA: Boolean): FloatArray = (if (isA) processorA else processorB).waveform()
    fun capturedMonoPcm(isA: Boolean): FloatArray = (if (isA) processorA else processorB).capturedMonoPcm()

    fun playA() = deckA.play()
    fun playB() = deckB.play()
    fun togglePlayA() { if (deckA.isPlaying) deckA.pause() else deckA.play() }
    fun togglePlayB() { if (deckB.isPlaying) deckB.pause() else deckB.play() }
    fun setKeyLock(isA: Boolean, enabled: Boolean) { if (isA) keyLockA = enabled else keyLockB = enabled; applyPlaybackParameters(isA) }
    private fun applyPlaybackParameters(isA: Boolean) { val speed = ((if (isA) tempoA else tempoB) + (if (isA) bendOffsetA else bendOffsetB)).coerceIn(.80f, 1.20f); val locked = if (isA) keyLockA else keyLockB; (if (isA) deckA else deckB).setPlaybackParameters(PlaybackParameters(speed, if (locked) 1f else speed)) }
    fun previewCueStart(isA: Boolean) { val player = if (isA) deckA else deckB; val cue = if (isA) cueA else cueB; val wasPlaying = player.isPlaying; player.seekTo(cue); if (wasPlaying) player.pause() else { if (isA) previewingA = true else previewingB = true; player.play() } }
    fun previewCueRelease(isA: Boolean) { val player = if (isA) deckA else deckB; val previewing = if (isA) previewingA else previewingB; if (previewing) { player.pause(); player.seekTo(if (isA) cueA else cueB); if (isA) previewingA = false else previewingB = false } }
    fun pauseA() = deckA.pause()
    fun pauseB() = deckB.pause()

    fun setCrossfader(value: Float) {
        crossfader = value.coerceIn(-1f, 1f)
        val p = (crossfader + 1f) / 2f
        if (cutCurve) {
            deckA.volume = if (p <= 0.15f) 1f else (1f - (p - 0.15f) / 0.85f).coerceIn(0f, 1f)
            deckB.volume = if (p >= 0.85f) 1f else (p / 0.85f).coerceIn(0f, 1f)
        } else {
            val angle = p * (PI.toFloat() / 2f)
            deckA.volume = cos(angle).coerceAtLeast(0f)
            deckB.volume = sin(angle).coerceAtLeast(0f)
        }
    }

    fun setCutCurve(enabled: Boolean) { cutCurve = enabled; setCrossfader(crossfader) }
    fun seekA(position: Long) = deckA.seekTo(position.coerceAtLeast(0L))
    fun seekB(position: Long) = deckB.seekTo(position.coerceAtLeast(0L))
    fun bendA(delta: Float) { bendOffsetA = if (delta == 0f) 0f else (bendOffsetA + delta).coerceIn(-.2f,.2f); applyPlaybackParameters(true) }
    fun bendB(delta: Float) { bendOffsetB = if (delta == 0f) 0f else (bendOffsetB + delta).coerceIn(-.2f,.2f); applyPlaybackParameters(false) }
    fun setTempoA(value: Float) {
        tempoA = value.coerceIn(0.80f, 1.20f)
        applyPlaybackParameters(true)
    }
    fun setTempoB(value: Float) {
        tempoB = value.coerceIn(0.80f, 1.20f)
        applyPlaybackParameters(false)
    }
    fun setCueA() { cueA = deckA.currentPosition.coerceAtLeast(0L) }
    fun setCueB() { cueB = deckB.currentPosition.coerceAtLeast(0L) }
    fun triggerCueA() { deckA.seekTo(cueA); deckA.play() }
    fun triggerCueB() { deckB.seekTo(cueB); deckB.play() }

    fun hotCue(isA: Boolean, pad: Int) {
        val player = if (isA) deckA else deckB
        val cues = if (isA) hotCuesA else hotCuesB
        if (cues[pad] < 0L) cues[pad] = player.currentPosition.coerceAtLeast(0L)
        else { player.seekTo(cues[pad]); player.play() }
    }
    fun clearHotCue(isA: Boolean, pad: Int) { (if (isA) hotCuesA else hotCuesB)[pad] = -1L }
    fun toggleLoop(isA: Boolean, bpm: Double, beats: Int) {
        val player = if (isA) deckA else deckB
        if (isA && loopStartA >= 0L) { loopStartA = -1L; loopEndA = -1L; loopBeatsA = 0; return }
        if (!isA && loopStartB >= 0L) { loopStartB = -1L; loopEndB = -1L; loopBeatsB = 0; return }
        val start = player.currentPosition.coerceAtLeast(0L)
        val end = start + (60_000.0 / bpm.coerceIn(60.0, 200.0) * beats).toLong()
        if (isA) { loopStartA = start; loopEndA = end; loopBeatsA = beats } else { loopStartB = start; loopEndB = end; loopBeatsB = beats }
    }
    fun tickLoops() {
        if (loopStartA >= 0L && deckA.currentPosition >= loopEndA) deckA.seekTo(loopStartA)
        if (loopStartB >= 0L && deckB.currentPosition >= loopEndB) deckB.seekTo(loopStartB)
    }
    fun stopDecks() {
        cancelDeckTransition(true)
        cancelDeckTransition(false)
        deckA.pause(); deckB.pause()
        deckA.clearMediaItems(); deckB.clearMediaItems()
        (sourcesA + sourcesB).forEach { runCatching { it.close() } }
        sourcesA.clear(); sourcesB.clear()
        resourceA = null; resourceB = null
        processorA.resetCapture(); processorB.resetCapture()
        cueA = 0L; cueB = 0L
        hotCuesA.fill(-1L); hotCuesB.fill(-1L)
        loopStartA = -1L; loopEndA = -1L; loopStartB = -1L; loopEndB = -1L; loopBeatsA = 0; loopBeatsB = 0
        setTempoA(1f); setTempoB(1f); setCrossfader(0f)
    }

    fun autoSyncBToA(sourceBpm: Double, targetBpm: Double): Boolean {
        if (sourceBpm <= 0.0 || targetBpm <= 0.0) return false
        var ratio = targetBpm / sourceBpm
        while (ratio < 0.5) ratio *= 2.0
        while (ratio > 2.0) ratio /= 2.0
        if (ratio !in 0.85..1.15) return false
        syncBToA(sourceBpm, targetBpm)
        return true
    }

    fun syncDeck(isA:Boolean,sourceBpm:Double,targetBpm:Double) {
        if(sourceBpm<=0.0 || targetBpm<=0.0) return
        var ratio=targetBpm/sourceBpm
        while(ratio<0.5) ratio*=2.0
        while(ratio>2.0) ratio/=2.0
        val tempo=ratio.coerceIn(0.80,1.20).toFloat()
        if(isA)setTempoA(tempo) else setTempoB(tempo)
    }
    fun autoSyncDeck(isA:Boolean,sourceBpm:Double,targetBpm:Double):Boolean {
        if(sourceBpm<=0.0 || targetBpm<=0.0) return false
        var ratio=targetBpm/sourceBpm
        while(ratio<0.5) ratio*=2.0
        while(ratio>2.0) ratio/=2.0
        if(ratio !in 0.85..1.15) return false
        if(isA)setTempoA(ratio.toFloat()) else setTempoB(ratio.toFloat())
        return true
    }

    fun syncBToA(sourceBpm: Double, targetBpm: Double) {
        if (sourceBpm <= 0.0 || targetBpm <= 0.0) return
        var ratio = targetBpm / sourceBpm
        while (ratio < 0.8) ratio *= 2.0
        while (ratio > 1.2) ratio /= 2.0
        setTempoB(ratio.toFloat())
    }

    fun close() {
        stopDecks()
        deckA.release()
        deckB.release()
        sourcesA.forEach { runCatching { it.close() } }
        sourcesB.forEach { runCatching { it.close() } }
        sourcesA.clear()
        sourcesB.clear()
        resourceA = null
        resourceB = null
    }
}