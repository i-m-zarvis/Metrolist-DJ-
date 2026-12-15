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

/** Independent PCM16 DJ channel strip. Control updates are published atomically. */
@OptIn(UnstableApi::class)
internal class DjDeckAudioProcessor : BaseAudioProcessor() {
    data class Controls(val lowDb: Float = 0f, val midDb: Float = 0f, val highDb: Float = 0f, val filter: Float = 0f)
    private data class Coeff(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double)
    private class Biquad {
        var c = Coeff(1.0, 0.0, 0.0, 0.0, 0.0)
        var z1 = 0.0; var z2 = 0.0
        fun process(x: Double): Double {
            val y = c.b0 * x + z1
            z1 = c.b1 * x - c.a1 * y + z2
            z2 = c.b2 * x - c.a2 * y
            return y
        }
        fun reset() { z1 = 0.0; z2 = 0.0 }
    }
    private val controls = AtomicReference(Controls())
    private val low = Array(2) { Biquad() }; private val mid = Array(2) { Biquad() }; private val high = Array(2) { Biquad() }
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

    fun currentControls(): Controls = controls.get()
    fun setControls(value: Controls) { controls.set(value.copy(lowDb=value.lowDb.coerceIn(-24f,6f), midDb=value.midDb.coerceIn(-18f,6f), highDb=value.highDb.coerceIn(-18f,6f), filter=value.filter.coerceIn(-1f,1f))) }
    @Synchronized fun resetCapture() {
        captureCount = 0; captureDecimator = 0; captureSum = 0.0; frameRawSum = 0.0
        rmsFrames = 0; rmsSquares = 0.0; rmsSamples = 0
        captured.fill(0f)
        synchronized(waveformLock) { waveformData.fill(0f); waveformWrite = 0; waveformCount = 0 }
        low.forEach(Biquad::reset); mid.forEach(Biquad::reset); high.forEach(Biquad::reset); filter.forEach(Biquad::reset)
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
        configure(lastControls)
        return inputAudioFormat
    }

    private fun configure(v: Controls) {
        val sr = max(1, sampleRate).toDouble()
        low.forEach { it.c = shelf(100.0, v.lowDb.toDouble(), sr, true) }
        mid.forEach { it.c = peak(1000.0, v.midDb.toDouble(), sr) }
        high.forEach { it.c = shelf(8000.0, v.highDb.toDouble(), sr, false) }
        val f = v.filter
        val filterCoeff = when {
            kotlin.math.abs(f) < .03f -> Coeff(1.0,0.0,0.0,0.0,0.0)
            f < 0f -> lowPass(20_000.0 * (120.0/20_000.0).pow((-f).toDouble()), sr, 1.4)
            else -> highPass(40.0 * (10_000.0/40.0).pow(f.toDouble()), sr, 1.4)
        }
        filter.forEach { it.c = filterCoeff }
        lastControls = v
    }
    private fun peak(freq: Double, db: Double, sr: Double): Coeff {
        val a = 10.0.pow(db / 40.0); val w=2*PI*freq/sr; val alpha=sin(w)/(2.0)
        return normalize(1+alpha*a, -2*cos(w), 1-alpha*a, 1+alpha/a, -2*cos(w), 1-alpha/a)
    }
    private fun shelf(freq: Double, db: Double, sr: Double, bass: Boolean): Coeff {
        val a=10.0.pow(db/40.0); val w=2*PI*freq/sr; val c=cos(w); val s=sin(w); val alpha=s/2.0*sqrt(2.0); val beta=2*sqrt(a)*alpha
        val b0=if(bass) a*((a+1)-(a-1)*c+beta) else a*((a+1)+(a-1)*c+beta)
        val b1=if(bass) 2*a*((a-1)-(a+1)*c) else -2*a*((a-1)+(a+1)*c)
        val b2=if(bass) a*((a+1)-(a-1)*c-beta) else a*((a+1)+(a-1)*c-beta)
        val a0=if(bass) (a+1)+(a-1)*c+beta else (a+1)-(a-1)*c+beta
        val a1=if(bass) -2*((a-1)+(a+1)*c) else 2*((a-1)-(a+1)*c)
        val a2=if(bass) (a+1)+(a-1)*c-beta else (a+1)-(a-1)*c-beta
        return normalize(b0,b1,b2,a0,a1,a2)
    }
    private fun lowPass(f:Double,sr:Double,q:Double):Coeff { val w=2*PI*f.coerceIn(20.0,sr*.45)/sr; val c=cos(w); val a=sin(w)/(2*q); return normalize((1-c)/2,1-c,(1-c)/2,1+a,-2*c,1-a) }
    private fun highPass(f:Double,sr:Double,q:Double):Coeff { val w=2*PI*f.coerceIn(20.0,sr*.45)/sr; val c=cos(w); val a=sin(w)/(2*q); return normalize((1+c)/2,-(1+c),(1+c)/2,1+a,-2*c,1-a) }
    private fun normalize(b0:Double,b1:Double,b2:Double,a0:Double,a1:Double,a2:Double)=Coeff(b0/a0,b1/a0,b2/a0,a1/a0,a2/a0)

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size=inputBuffer.remaining(); if(size==0) return
        val c=controls.get(); if(c!=lastControls) configure(c)
        val out=replaceOutputBuffer(size); val shorts=inputBuffer.asShortBuffer(); val n=size/2
        var sum=0.0; var frames=0
        for(i in 0 until n) {
            val raw=shorts.get(i).toDouble()/32768.0
            val ch = if (channelCount == 2) i and 1 else 0
            var x=low[ch].process(raw); x=mid[ch].process(x); x=high[ch].process(x); if(kotlin.math.abs(c.filter)>=.03f) x=filter[ch].process(x)
            val y=x.coerceIn(-1.0,1.0); out.putShort((y*32767.0).toInt().toShort())
            sum += y*y
            if(sampleRate>0) {
                rmsSquares += y*y; rmsSamples++
                if(++rmsFrames >= max(1, sampleRate/25 * 2)) {
                    val rms=sqrt(rmsSquares/max(1,rmsSamples)).toFloat()
                    synchronized(waveformLock) { waveformData[waveformWrite]=rms; waveformWrite=(waveformWrite+1)%96; waveformCount=minOf(96,waveformCount+1) }
                    rmsFrames=0; rmsSquares=0.0; rmsSamples=0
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
        }
        val instant = sqrt(sum / max(1, frames)).toFloat()
        currentLevel = currentLevel * 0.78f + instant * 0.22f
        inputBuffer.position(inputBuffer.limit()); out.flip()
    }
    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) { low.forEach(Biquad::reset); mid.forEach(Biquad::reset); high.forEach(Biquad::reset); filter.forEach(Biquad::reset) }
    override fun onReset() { sampleRate=0; captured=FloatArray(0); captureCount=0; currentLevel=0f; synchronized(waveformLock) { waveformData.fill(0f); waveformWrite=0; waveformCount=0 } }
}
