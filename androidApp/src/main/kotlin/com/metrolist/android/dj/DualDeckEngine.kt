package com.metrolist.android.dj

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.AudioOffloadPreferences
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal data class DeckState(val lowEq: Float = 0f, val midEq: Float = 0f, val highEq: Float = 0f, val filter: Float = 0f, val waveform: FloatArray = FloatArray(96))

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
    var crossfader = 0f
        private set
    var tempoA = 1f
        private set
    var tempoB = 1f
        private set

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
            .setAudioOffloadPreferences(
                AudioOffloadPreferences.Builder()
                    .setAudioOffloadMode(AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED)
                    .build(),
            )
            .build()
            .apply { repeatMode = Player.REPEAT_MODE_OFF }
    }

    suspend fun loadDeckA(song: SongItem, autoplay: Boolean = false) = load(song, deckA, true, autoplay)
    suspend fun loadDeckB(song: SongItem, autoplay: Boolean = false) = load(song, deckB, false, autoplay)

    private suspend fun load(song: SongItem, player: ExoPlayer, isA: Boolean, autoplay: Boolean) {
        val resource = withContext(Dispatchers.IO) {
            resolver.resolve(song.id, ContentHints(), AudioQuality.AUTO, song)
        }
        val openedSources = if (isA) sourcesA else sourcesB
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
        return DeckState(c.lowDb, c.midDb, c.highDb, c.filter, processor.waveform())
    }
    fun waveform(isA: Boolean): FloatArray = (if (isA) processorA else processorB).waveform()
    fun capturedMonoPcm(isA: Boolean): FloatArray = (if (isA) processorA else processorB).capturedMonoPcm()

    fun playA() = deckA.play()
    fun playB() = deckB.play()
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
    fun bendA(delta: Float) = setTempoA(tempoA + delta)
    fun bendB(delta: Float) = setTempoB(tempoB + delta)
    fun setTempoA(value: Float) {
        tempoA = value.coerceIn(0.80f, 1.20f)
        deckA.setPlaybackParameters(PlaybackParameters(tempoA, 1f))
    }
    fun setTempoB(value: Float) {
        tempoB = value.coerceIn(0.80f, 1.20f)
        deckB.setPlaybackParameters(PlaybackParameters(tempoB, 1f))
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
        if (isA && loopStartA >= 0L) { loopStartA = -1L; loopEndA = -1L; return }
        if (!isA && loopStartB >= 0L) { loopStartB = -1L; loopEndB = -1L; return }
        val start = player.currentPosition.coerceAtLeast(0L)
        val end = start + (60_000.0 / bpm.coerceIn(60.0, 200.0) * beats).toLong()
        if (isA) { loopStartA = start; loopEndA = end } else { loopStartB = start; loopEndB = end }
    }
    fun tickLoops() {
        if (loopStartA >= 0L && deckA.currentPosition >= loopEndA) deckA.seekTo(loopStartA)
        if (loopStartB >= 0L && deckB.currentPosition >= loopEndB) deckB.seekTo(loopStartB)
    }
    fun stopDecks() {
        deckA.pause(); deckB.pause()
        deckA.clearMediaItems(); deckB.clearMediaItems()
        (sourcesA + sourcesB).forEach { runCatching { it.close() } }
        sourcesA.clear(); sourcesB.clear()
        resourceA = null; resourceB = null
        processorA.resetCapture(); processorB.resetCapture()
        cueA = 0L; cueB = 0L
        hotCuesA.fill(-1L); hotCuesB.fill(-1L)
        loopStartA = -1L; loopEndA = -1L; loopStartB = -1L; loopEndB = -1L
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