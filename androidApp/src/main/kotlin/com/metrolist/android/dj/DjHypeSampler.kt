package com.metrolist.android.dj

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

internal enum class HypeSound(val label: String) {
    AIRHORN("AIRHORN"),
    SUB_DROP("SUB DROP"),
    SIREN("SIREN"),
    RISER("RISER"),
    CLAP("CLAP"),
}

internal class DjHypeSampler {
    @Volatile
    var volume: Float = 0.85f

    private val lock = Any()
    private val activeTracks = LinkedHashSet<AudioTrack>()
    @Volatile private var released = false
    private val pcmBuffers = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        HypeSound.entries.associateWith(::synthesize)
    }

    fun trigger(sound: HypeSound, scope: CoroutineScope): Job = scope.launch {
        val pcm = withContext(Dispatchers.Default) { pcmBuffers.value.getValue(sound) }
        if (released) return@launch
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(pcm.size * 2)
                .build()
        }.getOrNull() ?: return@launch

        synchronized(lock) {
            if (released) {
                track.release()
                return@launch
            }
            while (activeTracks.size >= MAX_VOICES) {
                val oldest = activeTracks.first()
                activeTracks.remove(oldest)
                runCatching { oldest.stop() }
                runCatching { oldest.release() }
            }
            activeTracks.add(track)
        }

        val bytesWritten = runCatching { track.write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING) }.getOrDefault(-1)
        if (bytesWritten != pcm.size) {
            releaseTrack(track)
            return@launch
        }
        runCatching { track.setVolume(volume.coerceIn(0f, 1f)) }
        track.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
            override fun onMarkerReached(audioTrack: AudioTrack) {
                releaseTrack(audioTrack)
            }
            override fun onPeriodicNotification(audioTrack: AudioTrack) = Unit
        })
        track.setNotificationMarkerPosition(pcm.size)
        if (runCatching { track.play(); true }.getOrDefault(false)) {
            kotlinx.coroutines.delay(pcm.size * 1_000L / SAMPLE_RATE + 180L)
            releaseTrack(track)
        } else {
            releaseTrack(track)
        }
    }

    fun release() {
        released = true
        synchronized(lock) {
            activeTracks.toList().forEach { track ->
                runCatching { track.stop() }
                runCatching { track.release() }
            }
            activeTracks.clear()
        }
    }

    private fun releaseTrack(track: AudioTrack) {
        synchronized(lock) {
            if (activeTracks.remove(track)) {
                runCatching { track.stop() }
                runCatching { track.release() }
            }
        }
    }

    private fun synthesize(sound: HypeSound): ShortArray {
        val durationMs = when (sound) {
            HypeSound.AIRHORN -> 650
            HypeSound.SUB_DROP -> 950
            HypeSound.SIREN -> 850
            HypeSound.RISER -> 1_100
            HypeSound.CLAP -> 220
        }
        val count = SAMPLE_RATE * durationMs / 1_000
        val samples = FloatArray(count)
        val random = Random(0xD1A + sound.ordinal)
        var previousNoise = 0.0
        var phase = 0.0
        for (i in 0 until count) {
            val t = i.toDouble() / SAMPLE_RATE
            val progress = i.toDouble() / max(1, count - 1)
            val raw = when (sound) {
                HypeSound.AIRHORN -> {
                    val scoop = 1.0 + 0.075 * exp(-t * 8.0)
                    val frequencies = doubleArrayOf(392.0, 494.0, 587.0)
                    var chord = 0.0
                    frequencies.forEachIndexed { index, frequency ->
                        val detune = 1.0 + (index - 1) * 0.0025
                        val cycles = frequency * detune * scoop * t
                        val saw = 2.0 * (cycles - kotlin.math.floor(cycles + 0.5))
                        chord += saw / (index + 1.0)
                    }
                    (chord * 0.38).coerceIn(-1.0, 1.0)
                }
                HypeSound.SUB_DROP -> {
                    val frequency = 115.0 * (28.0 / 115.0).pow(progress)
                    phase += 2.0 * PI * frequency / SAMPLE_RATE
                    sin(phase) * (0.92 - 0.18 * progress)
                }
                HypeSound.SIREN -> {
                    val frequency = 520.0 + 310.0 * sin(2.0 * PI * 2.1 * t)
                    phase += 2.0 * PI * frequency / SAMPLE_RATE
                    sin(phase) * 0.82
                }
                HypeSound.RISER -> {
                    val white = random.nextDouble(-1.0, 1.0)
                    val cutoff = 0.025 + progress * 0.72
                    val highPassed = white - previousNoise
                    previousNoise = white
                    val bright = highPassed * cutoff + white * (0.12 + progress * 0.32)
                    bright * (0.25 + progress * 0.65)
                }
                HypeSound.CLAP -> {
                    val burst1 = if (t < 0.055) exp(-t * 85.0) else 0.0
                    val burst2 = if (t in 0.065..0.15) exp(-(t - 0.065) * 58.0) * 0.58 else 0.0
                    val noise = random.nextDouble(-1.0, 1.0)
                    val snap = sin(2.0 * PI * 1_850.0 * t) * exp(-t * 75.0) * 0.22
                    noise * (burst1 + burst2) * 0.9 + snap
                }
            }
            val attack = (t / 0.008).coerceIn(0.0, 1.0)
            val release = ((durationMs / 1_000.0 - t) / 0.025).coerceIn(0.0, 1.0)
            samples[i] = (raw * attack * release).toFloat()
        }
        val peak = samples.maxOf { abs(it) }.coerceAtLeast(0.0001f)
        val gain = 0.92f / peak
        return ShortArray(count) { i ->
            (samples[i] * gain * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    private companion object {
        const val SAMPLE_RATE = 44_100
        const val MAX_VOICES = 3
    }
}
