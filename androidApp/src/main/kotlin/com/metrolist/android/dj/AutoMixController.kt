package com.metrolist.android.dj

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal enum class AutoMixDuration(val seconds: Int) { FOUR(4), EIGHT(8), TWELVE(12) }

internal class AutoMixController(
    private val engine: DualDeckEngine,
    private val scope: CoroutineScope,
    private val onProgress: (Float) -> Unit = {},
) {
    private var job: Job? = null
    fun start(duration: AutoMixDuration = AutoMixDuration.EIGHT, preloadIncoming: suspend () -> Unit = {}) {
        stop()
        job = scope.launch {
            val outgoing = engine.deckA
            val incoming = engine.deckB
            while (isActive && outgoing.duration > 0L &&
                outgoing.duration - outgoing.currentPosition > 22_000L) delay(250L)
            preloadIncoming()
            incoming.play()
            val total = duration.seconds * 1_000L
            val frame = 1_000L / 60L
            var elapsed = 0L
            while (isActive && elapsed < total) {
                val p = (elapsed.toFloat() / total).coerceIn(0f, 1f)
                val angle = p * (PI.toFloat() / 2f)
                outgoing.volume = cos(angle)
                incoming.volume = sin(angle)
                onProgress(p)
                delay(frame)
                elapsed += frame
            }
            outgoing.volume = 0f
            incoming.volume = 1f
            outgoing.pause()
            onProgress(1f)
        }
    }
    fun stop() { job?.cancel(); job = null }
}