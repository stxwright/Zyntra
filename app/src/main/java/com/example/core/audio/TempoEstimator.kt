package com.example.core.audio

import kotlin.math.abs
import kotlin.math.roundToInt

data class TempoEstimate(
    val bpm: Float,
    val confidence: Float,
    val onsetCount: Int,
    val referenceBpm: Float,
    val bars: Int? = null
)

/**
 * Estimates a first-capture tempo from note onsets recorded while the transport was stopped.
 *
 * When the capture duration is available, the duration from the first note to the Capture tap
 * defines the loop: it is treated as 1, 2, or 4 bars and the BPM follows from that length.
 * Without a duration, the estimator falls back to clustering inter-onset intervals.
 */
object TempoEstimator {

    const val MIN_ONSETS = 4
    const val MIN_CONFIDENCE = 0.5f
    const val MIN_DURATION_CONFIDENCE = 0.25f
    private const val MIN_CLUSTER_SIZE = 3
    private const val CLUSTER_TOLERANCE = 0.15
    private const val MIN_BPM = 40.0
    private const val MAX_BPM = 240.0
    private const val FOLD_MIN_BPM = 60.0
    private const val FOLD_MAX_BPM = 180.0
    private const val MIN_DURATION_SECONDS = 0.5
    private const val MIN_BAR_BPM = 60.0
    private const val ONSET_ROUNDING = 100.0
    private const val GRID_TOLERANCE_BEATS = 0.25

    fun estimate(
        events: List<CapturedPerformanceEvent>,
        referenceBpm: Float,
        durationSeconds: Double? = null,
        timeSigNum: Int = 4,
        fixedBars: Int? = null
    ): TempoEstimate? {
        if (referenceBpm !in MIN_BPM.toFloat()..MAX_BPM.toFloat()) return null
        if (events.isEmpty()) return null
        // Only infer from a performance that happened while the transport was stopped.
        if (events.any { it.transportBeatAtOn >= 0.0 }) return null

        val onsets = events
            .map { (it.beatOffset * ONSET_ROUNDING).roundToInt() / ONSET_ROUNDING }
            .distinct()
            .sorted()
        if (onsets.size < MIN_ONSETS) return null

        if (durationSeconds != null && durationSeconds >= MIN_DURATION_SECONDS) {
            estimateFromDuration(
                onsets = onsets,
                referenceBpm = referenceBpm,
                durationSeconds = durationSeconds,
                timeSigNum = timeSigNum,
                fixedBars = fixedBars
            )?.let { return it }
        }

        return estimateFromIntervals(onsets, referenceBpm)
    }

    /**
     * Treats the whole first-note → Capture duration as 1, 2, or 4 bars. The smallest bar count
     * that keeps the tempo at or above [MIN_BAR_BPM] wins; fixed-length capture uses its bars.
     */
    private fun estimateFromDuration(
        onsets: List<Double>,
        referenceBpm: Float,
        durationSeconds: Double,
        timeSigNum: Int,
        fixedBars: Int?
    ): TempoEstimate? {
        val ts = timeSigNum.coerceIn(1, 12)
        val bars = fixedBars?.coerceIn(1, 16) ?: chooseBars(durationSeconds, ts)
        val rawBpm = bars * ts * 60.0 / durationSeconds
        val bpm = rawBpm.coerceIn(MIN_BPM, MAX_BPM)

        val onsetsSeconds = onsets.map { it * 60.0 / referenceBpm.toDouble() }
        val confidence = gridScore(onsetsSeconds, bpm)
        if (confidence < MIN_DURATION_CONFIDENCE) return null

        return TempoEstimate(
            bpm = (bpm * 10.0).roundToInt() / 10f,
            confidence = confidence.toFloat(),
            onsetCount = onsets.size,
            referenceBpm = referenceBpm,
            bars = bars
        )
    }

    private fun chooseBars(durationSeconds: Double, timeSigNum: Int): Int {
        var bars = 1
        while (bars < 16 && bars * timeSigNum * 60.0 / durationSeconds < MIN_BAR_BPM) {
            bars *= 2
        }
        return bars
    }

    private fun gridScore(onsetsSeconds: List<Double>, bpm: Double): Double {
        val beatPeriod = 60.0 / bpm
        return onsetsSeconds.map { seconds ->
            val beats = seconds / beatPeriod
            val phase = beats % 1.0
            val error = minOf(phase, 1.0 - phase)
            (1.0 - error / GRID_TOLERANCE_BEATS).coerceIn(0.0, 1.0)
        }.average()
    }

    private fun estimateFromIntervals(
        onsets: List<Double>,
        referenceBpm: Float
    ): TempoEstimate? {
        val iois = onsets
            .zipWithNext { a, b -> b - a }
            .filter { it > 0.01 }
        if (iois.size < MIN_CLUSTER_SIZE) return null

        val clusters = mutableListOf<MutableList<Double>>()
        for (ioi in iois.sorted()) {
            val current = clusters.lastOrNull()
            val mean = current?.average() ?: 0.0
            if (current != null && abs(ioi - mean) <= mean * CLUSTER_TOLERANCE) {
                current.add(ioi)
            } else {
                clusters.add(mutableListOf(ioi))
            }
        }

        val dominant = clusters.maxByOrNull { it.size } ?: return null
        if (dominant.size < MIN_CLUSTER_SIZE) return null

        val confidence = dominant.size.toFloat() / iois.size
        if (confidence < MIN_CONFIDENCE) return null

        val ioiBeats = dominant.average()
        val ioiSeconds = ioiBeats * 60.0 / referenceBpm.toDouble()
        if (ioiSeconds <= 0.0) return null

        var bpm = 60.0 / ioiSeconds
        while (bpm < FOLD_MIN_BPM) bpm *= 2.0
        while (bpm > FOLD_MAX_BPM) bpm /= 2.0
        bpm = bpm.coerceIn(MIN_BPM, MAX_BPM)

        return TempoEstimate(
            bpm = (bpm * 10.0).roundToInt() / 10f,
            confidence = confidence,
            onsetCount = onsets.size,
            referenceBpm = referenceBpm,
            bars = null
        )
    }
}
