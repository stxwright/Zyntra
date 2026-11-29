package com.example.core.audio

import kotlin.math.abs
import kotlin.math.roundToInt

data class TempoEstimate(
    val bpm: Float,
    val confidence: Float,
    val onsetCount: Int,
    val referenceBpm: Float
)

/**
 * Estimates a first-capture tempo from note onsets recorded while the transport was stopped.
 *
 * Capture beat offsets advance at the Set's reference tempo, so converting them back to seconds
 * lets us estimate the performer's tempo independently. The estimate is deliberately conservative:
 * sparse or uneven performances return null and the Set keeps its current tempo.
 */
object TempoEstimator {

    const val MIN_ONSETS = 6
    const val MIN_CONFIDENCE = 0.5f
    private const val MIN_CLUSTER_SIZE = 3
    private const val CLUSTER_TOLERANCE = 0.15
    private const val MIN_BPM = 40.0
    private const val MAX_BPM = 240.0
    private const val FOLD_MIN_BPM = 60.0
    private const val FOLD_MAX_BPM = 180.0
    private const val ONSET_ROUNDING = 100.0

    fun estimate(
        events: List<CapturedPerformanceEvent>,
        referenceBpm: Float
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
            referenceBpm = referenceBpm
        )
    }
}
