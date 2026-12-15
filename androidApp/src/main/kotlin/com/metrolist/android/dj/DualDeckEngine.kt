package com.metrolist.android.dj

import android.content.Context
import android.os.SystemClock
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
import kotlin.math.max

internal enum class PitchRange(val label: String, val maxDelta: Float) {
    EIGHT("±8%", 0.08f), SIXTEEN("±16%", 0.16f), WIDE("±50%", 0.50f)
}

internal data class DeckState(
    val lowEq: Float = 0f,
    val midEq: Float = 0f,
    val highEq: Float = 0f,
    val filter: Float = 0f,
    val waveform: FloatArray = FloatArray(96),
    val level: Float = 0f,
    val activeLoopBeats: Int = 0,
    val hotCuesActive: List<Boolean> = listOf(false, false, false, false),
    val keyLock: Boolean = true,
    val fxType: DjEffectType = DjEffectType.NONE,
    val fxWet: Float = 0f,
    val fxParam: Float = 0.5f,
    val beatDivision: BeatDivision = BeatDivision.HALF,
    val isTransitionFxActive: Boolean = false,
    val activeLoopBeatsFloat: Float = 0f,
    val killLow: Boolean = false,
    val killMid: Boolean = false,
    val killHigh: Boolean = false,
    val channelVolume: Float = 1f,
    val pitchRange: PitchRange = PitchRange.SIXTEEN,
    val slipMode: Boolean = false,
    val pflEnabled: Boolean = false,
)

@OptIn(UnstableApi::class)
internal class DualDeckEngine(
    context: Context,
    private val resolver: StreamResolver,
    private val sources: DjMediaSourceFactory,
) {
    private val appContext = context.applicationContext
    private val trackMemory = DjTrackMemory(appContext)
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
    private val hotCuesA = LongArray(4) { -1L }
    private val hotCuesB = LongArray(4) { -1L }
    private var currentSongIdA: String? = null
    private var currentSongIdB: String? = null
    private var loopStartA = -1L
    private var loopEndA = -1L
    private var loopStartB = -1L
    private var loopEndB = -1L
    private var loopBeatsA = 0
    private var loopBeatsB = 0
    private var loopBeatsFloatA = 0f
    private var loopBeatsFloatB = 0f
    private var loopBpmA = 120.0
    private var loopBpmB = 120.0
    private var previewingA = false
    private var previewingB = false
    private var bendOffsetA = 0f
    private var bendOffsetB = 0f
    private var pitchRangeA = PitchRange.SIXTEEN
    private var pitchRangeB = PitchRange.SIXTEEN
    private var slipModeA = false
    private var slipModeB = false
    private var slipStartPosA = 0L
    private var slipStartPosB = 0L
    private var slipStartRealtimeA = 0L
    private var slipStartRealtimeB = 0L
    private var slipSpeedA = 1f
    private var slipSpeedB = 1f
    private var slipActiveA = false
    private var slipActiveB = false
    private var pflA = false
    private var pflB = false
    var channelVolumeA = 1f
        private set
    var channelVolumeB = 1f
        private set
    var masterVolume = 1f
        private set
    var splitCueEnabled = false
        private set
    private var xfaderA = 1f
    private var xfaderB = 1f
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
            currentSongIdA = song.id
            cueA = 0L; hotCuesA.fill(-1L); loopStartA = -1L; loopEndA = -1L; loopBeatsA = 0; loopBeatsFloatA = 0f
            bendOffsetA = 0f; setTempoA(1f); previewingA = false; slipActiveA = false
            trackMemory.load(song.id)?.let { saved -> cueA = saved.mainCueMs; for (i in hotCuesA.indices) hotCuesA[i] = saved.hotCuesMs.getOrElse(i) { -1L } }
        } else {
            currentSongIdB = song.id
            cueB = 0L; hotCuesB.fill(-1L); loopStartB = -1L; loopEndB = -1L; loopBeatsB = 0; loopBeatsFloatB = 0f
            bendOffsetB = 0f; setTempoB(1f); previewingB = false; slipActiveB = false
            trackMemory.load(song.id)?.let { saved -> cueB = saved.mainCueMs; for (i in hotCuesB.indices) hotCuesB[i] = saved.hotCuesMs.getOrElse(i) { -1L } }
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

    fun toggleEqKill(isA: Boolean, band: Int) {
        val processor = if (isA) processorA else processorB
        val current = processor.currentControls()
        val updated = when (band) {
            0 -> current.copy(killLow = !current.killLow)
            1 -> current.copy(killMid = !current.killMid)
            2 -> current.copy(killHigh = !current.killHigh)
            else -> return
        }
        processor.setControls(updated)
    }
    fun savedBpmFor(videoId: String): Float? = trackMemory.load(videoId)?.bpm

    fun saveTrackBpm(videoId: String, bpm: Float) {
        val existing = trackMemory.load(videoId) ?: SavedTrackMemory()
        trackMemory.save(videoId, existing.copy(bpm = bpm))
    }

    private fun persistCues(isA: Boolean) {
        val id = if (isA) currentSongIdA else currentSongIdB
        if (id.isNullOrBlank()) return
        val existing = trackMemory.load(id) ?: SavedTrackMemory()
        trackMemory.save(id, existing.copy(
            mainCueMs = if (isA) cueA else cueB,
            hotCuesMs = (if (isA) hotCuesA else hotCuesB).copyOf(),
        ))
    }

    fun deckState(isA: Boolean): DeckState {
        val processor = if (isA) processorA else processorB
        val c = processor.currentControls()
        val cues = if (isA) hotCuesA else hotCuesB
        val player = if (isA) deckA else deckB
        return DeckState(
            c.lowDb, c.midDb, c.highDb, c.filter, processor.waveform(), if (player.isPlaying) processor.currentLevel else 0f,
            if (isA) loopBeatsA else loopBeatsB, cues.map { it >= 0L }, if (isA) keyLockA else keyLockB,
            c.fxType, c.fxWet, c.fxParam, c.beatDivision, (if (isA) transitionJobA else transitionJobB)?.isActive == true,
            activeLoopBeatsFloat = if (isA) loopBeatsFloatA else loopBeatsFloatB,
            killLow = c.killLow, killMid = c.killMid, killHigh = c.killHigh,
            channelVolume = if (isA) channelVolumeA else channelVolumeB,
            pitchRange = if (isA) pitchRangeA else pitchRangeB,
            slipMode = if (isA) slipModeA else slipModeB,
            pflEnabled = if (isA) pflA else pflB,
        )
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
    private fun applyPlaybackParameters(isA: Boolean) {
        val speed = ((if (isA) tempoA else tempoB) + (if (isA) bendOffsetA else bendOffsetB)).coerceIn(0.50f, 1.50f)
        val locked = if (isA) keyLockA else keyLockB
        (if (isA) deckA else deckB).setPlaybackParameters(PlaybackParameters(speed, if (locked) 1f else speed))
    }
    fun previewCueStart(isA: Boolean) { val player = if (isA) deckA else deckB; val cue = if (isA) cueA else cueB; val wasPlaying = player.isPlaying; player.seekTo(cue); if (wasPlaying) player.pause() else { if (isA) previewingA = true else previewingB = true; player.play() } }
    fun previewCueRelease(isA: Boolean) { val player = if (isA) deckA else deckB; val previewing = if (isA) previewingA else previewingB; if (previewing) { player.pause(); player.seekTo(if (isA) cueA else cueB); if (isA) previewingA = false else previewingB = false } }
    fun pauseA() = deckA.pause()
    fun pauseB() = deckB.pause()

    fun setCrossfader(value: Float) {
        crossfader = value.coerceIn(-1f, 1f)
        applyMixerGains()
    }

    fun setCutCurve(enabled: Boolean) { cutCurve = enabled; applyMixerGains() }

    fun setChannelVolume(isA: Boolean, value: Float) {
        if (isA) channelVolumeA = value.coerceIn(0f, 1f) else channelVolumeB = value.coerceIn(0f, 1f)
        applyMixerGains()
    }

    fun setMasterVolume(value: Float) {
        masterVolume = value.coerceIn(0f, 1f)
        applyMixerGains()
    }

    fun setSplitCue(enabled: Boolean) {
        splitCueEnabled = enabled
        applyMixerGains()
    }

    fun setPfl(isA: Boolean, enabled: Boolean) {
        if (isA) pflA = enabled else pflB = enabled
        applyMixerGains()
    }

    private fun applyMixerGains() {
        val p = (crossfader + 1f) / 2f
        if (cutCurve) {
            xfaderA = if (p <= 0.15f) 1f else (1f - (p - 0.15f) / 0.85f).coerceIn(0f, 1f)
            xfaderB = if (p >= 0.85f) 1f else (p / 0.85f).coerceIn(0f, 1f)
        } else {
            val angle = p * (PI.toFloat() / 2f)
            xfaderA = cos(angle).coerceAtLeast(0f)
            xfaderB = sin(angle).coerceAtLeast(0f)
        }
        val gainA = (masterVolume * channelVolumeA * xfaderA).coerceIn(0f, 1f)
        val gainB = (masterVolume * channelVolumeB * xfaderB).coerceIn(0f, 1f)
        processorA.setControls(processorA.currentControls().copy(splitCueMode = splitCueEnabled, masterChannelGain = if (splitCueEnabled) gainA else 1f, pflEnabled = pflA))
        processorB.setControls(processorB.currentControls().copy(splitCueMode = splitCueEnabled, masterChannelGain = if (splitCueEnabled) gainB else 1f, pflEnabled = pflB))
        if (splitCueEnabled) {
            deckA.volume = 1f
            deckB.volume = 1f
        } else {
            deckA.volume = gainA
            deckB.volume = gainB
        }
    }
    fun seekA(position: Long) = deckA.seekTo(position.coerceAtLeast(0L))
    fun seekB(position: Long) = deckB.seekTo(position.coerceAtLeast(0L))
    fun bendA(delta: Float) { bendOffsetA = if (delta == 0f) 0f else (bendOffsetA + delta).coerceIn(-.2f,.2f); applyPlaybackParameters(true) }
    fun bendB(delta: Float) { bendOffsetB = if (delta == 0f) 0f else (bendOffsetB + delta).coerceIn(-.2f,.2f); applyPlaybackParameters(false) }
    fun setTempoA(value: Float) {
        tempoA = value.coerceIn(1f - pitchRangeA.maxDelta, 1f + pitchRangeA.maxDelta)
        applyPlaybackParameters(true)
    }
    fun setTempoB(value: Float) {
        tempoB = value.coerceIn(1f - pitchRangeB.maxDelta, 1f + pitchRangeB.maxDelta)
        applyPlaybackParameters(false)
    }
    fun setPitchRange(isA: Boolean, range: PitchRange) {
        if (isA) { pitchRangeA = range; setTempoA(tempoA) } else { pitchRangeB = range; setTempoB(tempoB) }
    }
    fun setNudge(isA: Boolean, direction: Int) {
        val offset = when (direction.coerceIn(-1, 1)) { -1 -> -0.03f; 1 -> 0.03f; else -> 0f }
        if (isA) bendOffsetA = offset else bendOffsetB = offset
        applyPlaybackParameters(isA)
    }
    fun setCueA() { cueA = deckA.currentPosition.coerceAtLeast(0L); persistCues(true) }
    fun setCueB() { cueB = deckB.currentPosition.coerceAtLeast(0L); persistCues(false) }
    fun triggerCueA() { deckA.seekTo(cueA); deckA.play() }
    fun triggerCueB() { deckB.seekTo(cueB); deckB.play() }

    fun hotCue(isA: Boolean, pad: Int) {
        val player = if (isA) deckA else deckB
        val cues = if (isA) hotCuesA else hotCuesB
        if (pad !in cues.indices) return
        if (cues[pad] < 0L) {
            cues[pad] = player.currentPosition.coerceAtLeast(0L)
            persistCues(isA)
        } else {
            player.seekTo(cues[pad]); player.play()
        }
    }
    fun clearHotCue(isA: Boolean, pad: Int) {
        val cues = if (isA) hotCuesA else hotCuesB
        if (pad in cues.indices) { cues[pad] = -1L; persistCues(isA) }
    }
    fun toggleLoop(isA: Boolean, bpm: Double, beats: Int) {
        val player = if (isA) deckA else deckB
        if ((if (isA) loopStartA else loopStartB) >= 0L) { exitLoop(isA); return }
        val start = player.currentPosition.coerceAtLeast(0L)
        val safeBpm = bpm.coerceIn(60.0, 200.0)
        val safeBeats = beats.toFloat().coerceIn(0.25f, 16f)
        val end = start + (60_000.0 / safeBpm * safeBeats).toLong()
        if (isA) {
            loopStartA = start; loopEndA = end; loopBeatsA = safeBeats.toInt(); loopBeatsFloatA = safeBeats; loopBpmA = safeBpm
        } else {
            loopStartB = start; loopEndB = end; loopBeatsB = safeBeats.toInt(); loopBeatsFloatB = safeBeats; loopBpmB = safeBpm
        }
    }

    private fun resizeLoop(isA: Boolean, factor: Float) {
        val start = if (isA) loopStartA else loopStartB
        val end = if (isA) loopEndA else loopEndB
        val beats = if (isA) loopBeatsFloatA else loopBeatsFloatB
        if (start < 0L || end <= start || beats <= 0f) return
        val nextBeats = (beats * factor).coerceIn(0.25f, 16f)
        val nextDuration = ((end - start) * (nextBeats / beats)).toLong().coerceAtLeast(1L)
        if (isA) { loopBeatsFloatA = nextBeats; loopBeatsA = nextBeats.toInt(); loopEndA = start + nextDuration }
        else { loopBeatsFloatB = nextBeats; loopBeatsB = nextBeats.toInt(); loopEndB = start + nextDuration }
    }

    fun halveLoop(isA: Boolean) = resizeLoop(isA, 0.5f)
    fun doubleLoop(isA: Boolean) = resizeLoop(isA, 2f)
    fun exitLoop(isA: Boolean) {
        if (isA) { loopStartA = -1L; loopEndA = -1L; loopBeatsA = 0; loopBeatsFloatA = 0f }
        else { loopStartB = -1L; loopEndB = -1L; loopBeatsB = 0; loopBeatsFloatB = 0f }
    }

    fun beatJump(isA: Boolean, bpm: Double, beats: Float) {
        val player = if (isA) deckA else deckB
        val duration = player.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
        val delta = (60_000.0 / bpm.coerceIn(60.0, 200.0) * beats).toLong()
        val target = (player.currentPosition + delta).coerceIn(0L, duration)
        player.seekTo(target)
    }
    fun tickLoops() {
        if (loopStartA >= 0L && deckA.currentPosition >= loopEndA) deckA.seekTo(loopStartA)
        if (loopStartB >= 0L && deckB.currentPosition >= loopEndB) deckB.seekTo(loopStartB)
    }

    fun setSlipMode(isA: Boolean, enabled: Boolean) {
        if (isA) { slipModeA = enabled; if (!enabled) slipActiveA = false }
        else { slipModeB = enabled; if (!enabled) slipActiveB = false }
    }

    fun beginSlipAction(isA: Boolean) {
        val player = if (isA) deckA else deckB
        if (!(if (isA) slipModeA else slipModeB) || !player.isPlaying) return
        if (isA) {
            slipStartPosA = player.currentPosition.coerceAtLeast(0L)
            slipStartRealtimeA = SystemClock.elapsedRealtime()
            slipSpeedA = (tempoA + bendOffsetA).coerceIn(0.5f, 1.5f)
            slipActiveA = true
        } else {
            slipStartPosB = player.currentPosition.coerceAtLeast(0L)
            slipStartRealtimeB = SystemClock.elapsedRealtime()
            slipSpeedB = (tempoB + bendOffsetB).coerceIn(0.5f, 1.5f)
            slipActiveB = true
        }
    }

    fun endSlipAction(isA: Boolean) {
        val active = if (isA) slipActiveA else slipActiveB
        if (!active) return
        val player = if (isA) deckA else deckB
        val startPos = if (isA) slipStartPosA else slipStartPosB
        val startTime = if (isA) slipStartRealtimeA else slipStartRealtimeB
        val speed = if (isA) slipSpeedA else slipSpeedB
        val elapsed = (SystemClock.elapsedRealtime() - startTime).coerceAtLeast(0L)
        val duration = player.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
        val target = (startPos + (elapsed * speed).toLong()).coerceIn(0L, duration)
        player.seekTo(target)
        if (isA) slipActiveA = false else slipActiveB = false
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
        currentSongIdA = null; currentSongIdB = null
        hotCuesA.fill(-1L); hotCuesB.fill(-1L)
        loopStartA = -1L; loopEndA = -1L; loopStartB = -1L; loopEndB = -1L
        loopBeatsA = 0; loopBeatsB = 0; loopBeatsFloatA = 0f; loopBeatsFloatB = 0f
        slipActiveA = false; slipActiveB = false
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