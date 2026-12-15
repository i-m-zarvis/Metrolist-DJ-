package com.metrolist.android.dj

internal class TapTempoCalculator(
    private val minimumBpm: Double = 60.0,
    private val maximumBpm: Double = 200.0,
    private val historySize: Int = 6,
) {
    private val taps = ArrayDeque<Long>()
    fun tap(timestampMs: Long = android.os.SystemClock.elapsedRealtime()): Double? {
        val previous = taps.lastOrNull()
        if (previous != null && timestampMs - previous !in 300L..1_000L) taps.clear()
        taps.addLast(timestampMs)
        while (taps.size > historySize + 1) taps.removeFirst()
        if (taps.size < 3) return null
        val intervals = taps.zipWithNext { a, b -> (b - a).toDouble() }.sorted()
        val bpm = 60_000.0 / intervals[intervals.size / 2]
        return bpm.takeIf { it in minimumBpm..maximumBpm }
    }
    fun reset() = taps.clear()
}