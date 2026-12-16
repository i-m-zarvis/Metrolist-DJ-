package com.metrolist.android.dj

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

internal enum class DjEffectType(val label: String) {
    NONE("OFF"), ECHO("ECHO"), REVERB("REVERB"), FLANGER("FLANGE"),
    BEAT_ROLL("ROLL"), GATE("GATE"), BITCRUSH("CRUSH")
}

internal enum class BeatDivision(val label: String, val beats: Float) {
    EIGHTH("1/8", 0.125f), QUARTER("1/4", 0.25f), HALF("1/2", 0.5f),
    ONE("1", 1f), TWO("2", 2f)
}

/** Independent PCM16 DJ channel strip. Control updates are published atomically. */
@OptIn(UnstableApi::class)
internal class DjDeckAudioProcessor : BaseAudioProcessor() {
    data class Controls(
        val lowDb: Float = 0f,
        val midDb: Float = 0f,
        val highDb: Float = 0f,
        val filter: Float = 0f,
        val fxType: DjEffectType = DjEffectType.NONE,
        val fxWet: Float = 0f,
        val fxParam: Float = 0.5f,
        val beatDivision: BeatDivision = BeatDivision.HALF,
        val effectiveBpm: Float = 120f,
        val echoOutDryCut: Boolean = false,
        val killLow: Boolean = false,
        val killMid: Boolean = false,
        val killHigh: Boolean = false,
        val splitCueMode: Boolean = false,
        val pflEnabled: Boolean = false,
        val masterChannelGain: Float = 1f,
    )

    private data class Coeff(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double)
    private class Biquad {
        @Volatile var c = Coeff(1.0, 0.0, 0.0, 0.0, 0.0)
        var z1 = 0.0
        var z2 = 0.0
        fun process(x: Double): Double {
            val coeff = c
            val y = coeff.b0 * x + z1
            z1 = coeff.b1 * x - coeff.a1 * y + z2
            z2 = coeff.b2 * x - coeff.a2 * y
            return y
        }
        fun reset() { z1 = 0.0; z2 = 0.0 }
    }

    private val controls = AtomicReference(Controls())
    private val low = Array(2) { Biquad() }
    private val mid = Array(2) { Biquad() }
    private val high = Array(2) { Biquad() }
    private val filter = Array(2) { Biquad() }

    @Volatile var currentLevel: Float = 0f
        private set
    private val waveformLock = Any()
    private val waveformData = FloatArray(96)
    private var waveformWrite = 0
    private var waveformCount = 0
    @Volatile private var captured = FloatArray(0)
    @Volatile private var sampleRate = 0
    @Volatile private var channelCount = 1
    private var frameRawSum = 0.0
    private var captureDecimator = 0
    private var captureSum = 0.0
    private var captureCount = 0
    private var rmsFrames = 0
    private var rmsSquares = 0.0
    private var rmsSamples = 0
    private var lastControls = Controls()
    private var pendingLeftSample = 0f

    // Every DSP buffer is allocated in onConfigure, never in queueInput.
    private var echoBuffer = Array(2) { FloatArray(1) }
    private var echoWrite = 0
    private val echoDamped = FloatArray(2)
    private var rollRecord = Array(2) { FloatArray(1) }
    private var rollRecordWrite = 0
    private var rollRecordCount = 0
    private var rollBuffer = Array(2) { FloatArray(1) }
    private var rollLength = 0
    private var rollRead = 0
    private var rollActive = false
    private var rollDivision = BeatDivision.HALF
    private var rollBpm = 120f

    private var flangerBuffer = Array(2) { FloatArray(64) }
    private var flangerWrite = 0
    private var flangerPhase = 0.0

    private var combBuffers = Array(4) { Array(2) { FloatArray(1) } }
    private val combWrites = Array(4) { IntArray(2) }
    private var allPassBuffers = Array(2) { Array(2) { FloatArray(1) } }
    private val allPassWrites = Array(2) { IntArray(2) }

    private var gatePhase = 0.0
    private var gateGain = 1f
    private var gateSmoothing = 0.0
    private val bitcrushCounters = IntArray(2)
    private val bitcrushHeld = FloatArray(2)
    private var fxFrameCount = 0L
    private var lastFxType = DjEffectType.NONE
    private var lastFxDivision = BeatDivision.HALF
    private var lastFxBpm = 120f

    fun currentControls(): Controls = controls.get()
    fun setControls(value: Controls) {
        val normalized = value.copy(
                lowDb = value.lowDb.coerceIn(-24f, 6f),
                midDb = value.midDb.coerceIn(-18f, 6f),
                highDb = value.highDb.coerceIn(-18f, 6f),
                filter = value.filter.coerceIn(-1f, 1f),
                fxWet = value.fxWet.coerceIn(0f, 1f),
                fxParam = value.fxParam.coerceIn(0f, 1f),
                effectiveBpm = value.effectiveBpm.coerceIn(30f, 300f),
                masterChannelGain = value.masterChannelGain.coerceIn(0f, 1f),
            )
        controls.set(normalized)
        // Coefficients are prepared by the caller, not allocated on the audio callback.
        if (sampleRate > 0) configure(normalized)
    }

    @Synchronized
    fun resetCapture() {
        captureCount = 0
        captureDecimator = 0
        captureSum = 0.0
        frameRawSum = 0.0
        rmsFrames = 0
        rmsSquares = 0.0
        rmsSamples = 0
        captured.fill(0f)
        synchronized(waveformLock) {
            waveformData.fill(0f)
            waveformWrite = 0
            waveformCount = 0
        }
        low.forEach(Biquad::reset)
        mid.forEach(Biquad::reset)
        high.forEach(Biquad::reset)
        filter.forEach(Biquad::reset)
        resetFxState()
    }

    fun waveform(): FloatArray = synchronized(waveformLock) {
        FloatArray(96) { i -> waveformData[(waveformWrite + i) % 96] }
    }
    fun capturedMonoPcm(): FloatArray = captured.copyOf(captureCount)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount !in 1..2) return AudioProcessor.AudioFormat.NOT_SET
        sampleRate = inputAudioFormat.sampleRate
        channelCount = inputAudioFormat.channelCount
        captured = FloatArray(sampleRate * 20 / 4)
        allocateFxBuffers()
        configure(controls.get())
        resetFxState()
        return inputAudioFormat
    }

    private fun allocateFxBuffers() {
        val sr = max(1, sampleRate)
        val ringSize = max(sr * 3, 1)
        echoBuffer = Array(2) { FloatArray(ringSize) }
        rollRecord = Array(2) { FloatArray(ringSize) }
        rollBuffer = Array(2) { FloatArray(ringSize) }
        flangerBuffer = Array(2) { FloatArray(max(sr / 20, 64)) }

        val combBase = intArrayOf(1557, 1617, 1491, 1422)
        combBuffers = Array(4) { index ->
            val leftLength = max(1, (combBase[index] * sr / 44100.0).toInt())
            val rightLength = max(1, ((combBase[index] + 23) * sr / 44100.0).toInt())
            arrayOf(FloatArray(leftLength), FloatArray(rightLength))
        }
        allPassBuffers = Array(2) { index ->
            val base = if (index == 0) 556 else 441
            val length = max(1, (base * sr / 44100.0).toInt())
            Array(2) { FloatArray(length) }
        }
        gateSmoothing = exp(-1.0 / (max(1, sampleRate) * 0.004))
    }

    private fun resetFxState() {
        echoBuffer.forEach { it.fill(0f) }
        echoWrite = 0
        echoDamped.fill(0f)
        rollRecord.forEach { it.fill(0f) }
        rollRecordWrite = 0
        rollRecordCount = 0
        rollBuffer.forEach { it.fill(0f) }
        rollLength = 0
        rollRead = 0
        rollActive = false
        rollDivision = BeatDivision.HALF
        rollBpm = 120f
        flangerBuffer.forEach { it.fill(0f) }
        flangerWrite = 0
        flangerPhase = 0.0
        for (comb in combBuffers) for (buffer in comb) buffer.fill(0f)
        for (indices in combWrites) indices.fill(0)
        for (allPass in allPassBuffers) for (buffer in allPass) buffer.fill(0f)
        for (indices in allPassWrites) indices.fill(0)
        gatePhase = 0.0
        gateGain = 1f
        bitcrushCounters.fill(0)
        bitcrushHeld.fill(0f)
        fxFrameCount = 0L
        lastFxType = DjEffectType.NONE
        lastFxDivision = BeatDivision.HALF
        lastFxBpm = 120f
    }


    private fun configure(v: Controls) {
        val sr = max(1, sampleRate).toDouble()
        low.forEach { it.c = shelf(100.0, if (v.killLow) -36.0 else v.lowDb.toDouble(), sr, true) }
        mid.forEach { it.c = peak(1000.0, if (v.killMid) -36.0 else v.midDb.toDouble(), sr) }
        high.forEach { it.c = shelf(8000.0, if (v.killHigh) -36.0 else v.highDb.toDouble(), sr, false) }
        val f = v.filter
        val filterCoeff = when {
            kotlin.math.abs(f) < .03f -> Coeff(1.0, 0.0, 0.0, 0.0, 0.0)
            f < 0f -> lowPass(20_000.0 * (120.0 / 20_000.0).pow((-f).toDouble()), sr, 1.4)
            else -> highPass(40.0 * (10_000.0 / 40.0).pow(f.toDouble()), sr, 1.4)
        }
        filter.forEach { it.c = filterCoeff }
        lastControls = v
    }

    private fun peak(freq: Double, db: Double, sr: Double): Coeff {
        val a = 10.0.pow(db / 40.0)
        val w = 2 * PI * freq / sr
        val alpha = sin(w) / 2.0
        return normalize(1 + alpha * a, -2 * cos(w), 1 - alpha * a, 1 + alpha / a, -2 * cos(w), 1 - alpha / a)
    }
    private fun shelf(freq: Double, db: Double, sr: Double, bass: Boolean): Coeff {
        val a = 10.0.pow(db / 40.0)
        val w = 2 * PI * freq / sr
        val c = cos(w)
        val s = sin(w)
        val alpha = s / 2.0 * sqrt(2.0)
        val beta = 2 * sqrt(a) * alpha
        val b0 = if (bass) a * ((a + 1) - (a - 1) * c + beta) else a * ((a + 1) + (a - 1) * c + beta)
        val b1 = if (bass) 2 * a * ((a - 1) - (a + 1) * c) else -2 * a * ((a - 1) + (a + 1) * c)
        val b2 = if (bass) a * ((a + 1) - (a - 1) * c - beta) else a * ((a + 1) + (a - 1) * c - beta)
        val a0 = if (bass) (a + 1) + (a - 1) * c + beta else (a + 1) - (a - 1) * c + beta
        val a1 = if (bass) -2 * ((a - 1) + (a + 1) * c) else 2 * ((a - 1) - (a + 1) * c)
        val a2 = if (bass) (a + 1) + (a - 1) * c - beta else (a + 1) - (a - 1) * c - beta
        return normalize(b0, b1, b2, a0, a1, a2)
    }
    private fun lowPass(f: Double, sr: Double, q: Double): Coeff {
        val w = 2 * PI * f.coerceIn(20.0, sr * .45) / sr
        val c = cos(w)
        val a = sin(w) / (2 * q)
        return normalize((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + a, -2 * c, 1 - a)
    }
    private fun highPass(f: Double, sr: Double, q: Double): Coeff {
        val w = 2 * PI * f.coerceIn(20.0, sr * .45) / sr
        val c = cos(w)
        val a = sin(w) / (2 * q)
        return normalize((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + a, -2 * c, 1 - a)
    }
    private fun normalize(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) =
        Coeff(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        val c = controls.get()
        val wet = c.fxWet.coerceIn(0f, 1f)
        val bpm = c.effectiveBpm.coerceIn(30f, 300f)
        val delayFrames = ((60.0 / bpm * c.beatDivision.beats * sampleRate).toInt()).coerceIn(1, max(1, sampleRate * 3 - 1))
        val rollFrames = delayFrames.coerceIn(1, rollBuffer[0].size)
        val rollShouldBeActive = c.fxType == DjEffectType.BEAT_ROLL && wet > 0.05f
        if (rollShouldBeActive && (!rollActive || c.beatDivision != rollDivision || kotlin.math.abs(bpm - rollBpm) > 0.01f)) {
            rollLength = minOf(rollFrames, rollRecordCount)
            var source = rollRecordWrite - rollLength
            while (source < 0) source += rollRecord[0].size
            for (j in 0 until rollLength) {
                val index = (source + j) % rollRecord[0].size
                rollBuffer[0][j] = rollRecord[0][index]
                rollBuffer[1][j] = rollRecord[1][index]
            }
            val crossfadeFrames = minOf(rollLength / 4, max(1, sampleRate / 200))
            for (j in 0 until crossfadeFrames) {
                val tail = rollLength - crossfadeFrames + j
                val blend = (j + 1).toFloat() / (crossfadeFrames + 1)
                for (ch in 0..1) {
                    rollBuffer[ch][tail] = rollBuffer[ch][tail] * (1f - blend) + rollBuffer[ch][j] * blend
                }
            }
            rollRead = 0
            rollDivision = c.beatDivision
            rollBpm = bpm
        }
        if (!rollShouldBeActive) rollRead = 0
        rollActive = rollShouldBeActive

        val out = replaceOutputBuffer(size)
        val n = size / 2
        var sum = 0.0
        var frames = 0
        val echoFeedback = 0.25f + c.fxParam * 0.60f
        val reverbDecay = 0.55f + c.fxParam * 0.33f
        val flangerHz = 0.25 + c.fxParam * 1.75
        val flangerMaxDelay = sampleRate * 0.0075
        val flangerMinDelay = sampleRate * 0.0005
        val crushStep = 1 + (c.fxParam * 20f).toInt()
        val crushLevels = 4.0 + (1.0 - c.fxParam) * 60.0
        val gateDuty = 0.25 + c.fxParam * 0.55
        val gateIncrement = if (sampleRate > 0) bpm / (60.0 * sampleRate * c.beatDivision.beats.coerceAtLeast(0.125f)) else 0.0
        val echoCut = c.fxType == DjEffectType.ECHO && c.echoOutDryCut

        for (i in 0 until n) {
            val raw = inputBuffer.getShort(inputBuffer.position() + i * 2).toDouble() / 32768.0
            val ch = if (channelCount == 2) i and 1 else 0
            var x = low[ch].process(raw)
            x = mid[ch].process(x)
            x = high[ch].process(x)
            if (kotlin.math.abs(c.filter) >= .03f) x = filter[ch].process(x)
            val input = x.toFloat()
            // Continuously retain post-EQ audio for the next beat-roll latch.
            rollRecord[ch][rollRecordWrite] = input
            var processed = input

            when (c.fxType) {
                DjEffectType.NONE -> Unit
                DjEffectType.ECHO -> {
                    val read = (echoWrite - delayFrames + echoBuffer[ch].size) % echoBuffer[ch].size
                    val delayed = echoBuffer[ch][read]
                    val dry = if (echoCut) 0f else input
                    echoDamped[ch] += (delayed - echoDamped[ch]) * 0.35f
                    echoBuffer[ch][echoWrite] = (dry + echoDamped[ch] * echoFeedback).coerceIn(-1.5f, 1.5f)
                    processed = dry * (1f - wet) + echoDamped[ch] * wet
                }
                DjEffectType.REVERB -> {
                    var combSum = 0f
                    for (comb in 0 until 4) {
                        val buffer = combBuffers[comb][ch]
                        val index = combWrites[comb][ch]
                        val delayed = buffer[index]
                        buffer[index] = (input + delayed * reverbDecay).coerceIn(-2f, 2f)
                        combWrites[comb][ch] = if (index + 1 == buffer.size) 0 else index + 1
                        combSum += delayed
                    }
                    var reverberated = combSum * 0.16f
                    for (ap in 0 until 2) {
                        val buffer = allPassBuffers[ap][ch]
                        val index = allPassWrites[ap][ch]
                        val delayed = buffer[index]
                        val allPassOutput = delayed - reverberated * 0.5f
                        buffer[index] = reverberated + allPassOutput * 0.5f
                        reverberated = allPassOutput
                        allPassWrites[ap][ch] = if (index + 1 == buffer.size) 0 else index + 1
                    }
                    processed = input * (1f - wet) + reverberated * wet
                }
                DjEffectType.FLANGER -> {
                    val phase = flangerPhase + if (ch == 1) PI / 2.0 else 0.0
                    val sweep = (0.5 + 0.5 * sin(phase)).toFloat()
                    val delay = flangerMinDelay + (flangerMaxDelay - flangerMinDelay) * sweep
                    val readPosition = (flangerWrite - delay + flangerBuffer[ch].size) % flangerBuffer[ch].size
                    val readA = readPosition.toInt()
                    val readB = if (readA + 1 == flangerBuffer[ch].size) 0 else readA + 1
                    val fraction = (readPosition - readA).toFloat()
                    val delayed = flangerBuffer[ch][readA] * (1f - fraction) + flangerBuffer[ch][readB] * fraction
                    flangerBuffer[ch][flangerWrite] = (input + delayed * 0.55f).coerceIn(-2f, 2f)
                    processed = input * (1f - wet) + (input + delayed) * 0.5f * wet
                }
                DjEffectType.BEAT_ROLL -> {
                    val looped = if (rollLength > 0) rollBuffer[ch][rollRead] else input
                    processed = input * (1f - wet) + looped * wet
                }
                DjEffectType.GATE -> {
                    if (ch == 0) {
                        val target = if (gatePhase < gateDuty) 1f else 0f
                        gateGain = (target + (gateGain - target) * gateSmoothing).toFloat()
                    }
                    processed = input * (1f - wet) + input * gateGain * wet
                }
                DjEffectType.BITCRUSH -> {
                    if (bitcrushCounters[ch] <= 0) {
                        val quantized = ((input * crushLevels).toInt() / crushLevels).toFloat()
                        bitcrushHeld[ch] = quantized
                        bitcrushCounters[ch] = crushStep - 1
                    } else {
                        bitcrushCounters[ch]--
                    }
                    processed = input * (1f - wet) + bitcrushHeld[ch] * wet
                }
            }

            val y = tanh(processed.toDouble()).toFloat()
            if (c.splitCueMode && channelCount == 2) {
                if (ch == 0) {
                    pendingLeftSample = y
                } else {
                    val mono = (pendingLeftSample + y) * 0.5f
                    val left = if (c.pflEnabled) mono else 0f
                    val right = mono * c.masterChannelGain
                    out.putShort((left.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                    out.putShort((right.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                }
            } else {
                out.putShort((y.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
            }
            sum += y.toDouble() * y
            if (sampleRate > 0) {
                rmsSquares += y.toDouble() * y
                rmsSamples++
                if (++rmsFrames >= max(1, sampleRate / 25 * 2)) {
                    val rms = sqrt(rmsSquares / max(1, rmsSamples)).toFloat()
                    synchronized(waveformLock) {
                        waveformData[waveformWrite] = rms
                        waveformWrite = (waveformWrite + 1) % 96
                        waveformCount = minOf(96, waveformCount + 1)
                    }
                    rmsFrames = 0
                    rmsSquares = 0.0
                    rmsSamples = 0
                }
                frameRawSum += raw
                if ((i + 1) % channelCount == 0) {
                    captureSum += frameRawSum / channelCount
                    frameRawSum = 0.0
                    if (++captureDecimator >= 4) {
                        val cap = captured
                        if (captureCount < cap.size) cap[captureCount++] = (captureSum / 4.0).toFloat()
                        captureDecimator = 0
                        captureSum = 0.0
                    }
                }
            }
            frames++
            if (ch == channelCount - 1) {
                echoWrite++
                if (echoWrite == echoBuffer[0].size) echoWrite = 0
                rollRecordWrite++
                if (rollRecordWrite == rollRecord[0].size) rollRecordWrite = 0
                if (rollRecordCount < rollRecord[0].size) rollRecordCount++
                flangerWrite++
                if (flangerWrite == flangerBuffer[0].size) flangerWrite = 0
                if (rollActive && rollLength > 0) {
                    rollRead++
                    if (rollRead >= rollLength) rollRead = 0
                }
                gatePhase += gateIncrement
                if (gatePhase >= 1.0) gatePhase -= kotlin.math.floor(gatePhase)
                flangerPhase += 2.0 * PI * flangerHz / max(1, sampleRate)
                if (flangerPhase >= 2.0 * PI) flangerPhase -= 2.0 * PI
                fxFrameCount++
            }
        }
        val instant = sqrt(sum / max(1, frames)).toFloat()
        currentLevel = currentLevel * 0.78f + instant * 0.22f
        inputBuffer.position(inputBuffer.limit())
        out.flip()
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        low.forEach(Biquad::reset)
        mid.forEach(Biquad::reset)
        high.forEach(Biquad::reset)
        filter.forEach(Biquad::reset)
        resetFxState()
        pendingLeftSample = 0f
    }

    override fun onReset() {
        sampleRate = 0
        captured = FloatArray(0)
        captureCount = 0
        currentLevel = 0f
        resetFxState()
        pendingLeftSample = 0f
        synchronized(waveformLock) {
            waveformData.fill(0f)
            waveformWrite = 0
            waveformCount = 0
        }
    }
}
