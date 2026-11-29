package com.example

import com.example.core.audio.CaptureProcessor
import com.example.core.audio.CapturedPerformanceEvent
import com.example.core.audio.KotlinCaptureBuffer
import com.example.core.audio.TempoEstimator
import com.example.core.common.CaptureMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TempoEstimatorTest {

    @Test
    fun `quarter notes at 100 bpm are detected from a 120 bpm reference`() {
        // 100 BPM quarter notes are 0.6 s apart. At a 120 BPM reference clock that is 1.2 beats.
        val estimate = TempoEstimator.estimate(
            events((0 until 8).map { it * 1.2 }),
            referenceBpm = 120f
        )

        assertNotNull(estimate)
        assertEquals(100f, estimate!!.bpm, 1f)
        assertTrue(estimate.confidence >= TempoEstimator.MIN_CONFIDENCE)
    }

    @Test
    fun `eighth notes fold back to the reference tempo`() {
        // 120 BPM eighth notes are 0.25 s apart, or 0.5 beats at the 120 BPM reference.
        val estimate = TempoEstimator.estimate(
            events((0 until 8).map { it * 0.5 }),
            referenceBpm = 120f
        )

        assertNotNull(estimate)
        assertEquals(120f, estimate!!.bpm, 1f)
    }

    @Test
    fun `eighth notes at 100 bpm are not doubled`() {
        // 100 BPM eighth notes are 0.3 s apart, or 0.6 beats at the 120 BPM reference.
        val estimate = TempoEstimator.estimate(
            events((0 until 8).map { it * 0.6 }),
            referenceBpm = 120f
        )

        assertNotNull(estimate)
        assertEquals(100f, estimate!!.bpm, 1f)
    }

    @Test
    fun `half notes fold up to the performed tempo`() {
        // 100 BPM half notes are 1.2 s apart, or 2.4 beats at the 120 BPM reference.
        val estimate = TempoEstimator.estimate(
            events((0 until 8).map { it * 2.4 }),
            referenceBpm = 120f
        )

        assertNotNull(estimate)
        assertEquals(100f, estimate!!.bpm, 1f)
    }

    @Test
    fun `mixed quarter and eighth notes still resolve the tempo`() {
        val offsets = listOf(0.0, 1.2, 1.8, 3.0, 3.6, 4.8, 5.4, 6.6)
        val estimate = TempoEstimator.estimate(events(offsets), referenceBpm = 120f)

        assertNotNull(estimate)
        assertEquals(100f, estimate!!.bpm, 1f)
    }

    @Test
    fun `rubato is rejected`() {
        val estimate = TempoEstimator.estimate(
            events(listOf(0.0, 0.8, 2.1, 2.7, 4.6, 5.3, 7.4, 7.9)),
            referenceBpm = 120f
        )

        assertNull(estimate)
    }

    @Test
    fun `first capture duration makes a one-bar loop at 100 bpm`() {
        val estimate = TempoEstimator.estimate(
            events = events((0 until 4).map { it * 1.2 }),
            referenceBpm = 120f,
            durationSeconds = 2.4,
            timeSigNum = 4
        )

        assertNotNull(estimate)
        assertEquals(100f, estimate!!.bpm, 1f)
        assertEquals(1, estimate.bars)
    }

    @Test
    fun `first capture duration makes a two-bar loop at 100 bpm`() {
        val estimate = TempoEstimator.estimate(
            events = events((0 until 8).map { it * 1.2 }),
            referenceBpm = 120f,
            durationSeconds = 4.8,
            timeSigNum = 4
        )

        assertNotNull(estimate)
        assertEquals(100f, estimate!!.bpm, 1f)
        assertEquals(2, estimate.bars)
    }

    @Test
    fun `capture duration resolves a short uneven drum pattern`() {
        // The first four hits from the emulator smoke test, with Capture tapped at 2.5 s.
        val estimate = TempoEstimator.estimate(
            events = events(listOf(0.0, 1.4507, 3.76, 4.672)),
            referenceBpm = 120f,
            durationSeconds = 2.5,
            timeSigNum = 4
        )

        assertNotNull(estimate)
        assertEquals(96f, estimate!!.bpm, 2f)
        assertEquals(1, estimate.bars)
    }

    @Test
    fun `fixed-length capture keeps its bar count`() {
        val estimate = TempoEstimator.estimate(
            events = events((0 until 8).map { it * 1.2 }),
            referenceBpm = 120f,
            durationSeconds = 4.8,
            timeSigNum = 4,
            fixedBars = 2
        )

        assertNotNull(estimate)
        assertEquals(100f, estimate!!.bpm, 1f)
        assertEquals(2, estimate.bars)
    }

    @Test
    fun `short duration raises the bar count to keep a musical tempo`() {
        val estimate = TempoEstimator.estimate(
            events = events(listOf(0.0, 2.4, 4.8, 7.2)),
            referenceBpm = 120f,
            durationSeconds = 4.8,
            timeSigNum = 4
        )

        assertNotNull(estimate)
        assertEquals(100f, estimate!!.bpm, 1f)
        assertEquals(2, estimate.bars)
    }

    @Test
    fun `too few onsets are rejected`() {
        val estimate = TempoEstimator.estimate(
            events(listOf(0.0, 1.2, 2.4)),
            referenceBpm = 120f
        )

        assertNull(estimate)
    }

    @Test
    fun `transport-running captures do not change tempo`() {
        val estimate = TempoEstimator.estimate(
            events((0 until 8).map { it * 1.2 }, playing = true),
            referenceBpm = 120f
        )

        assertNull(estimate)
    }

    @Test
    fun `captured notes are rescaled when the tempo changes`() {
        val clip = CaptureProcessor.buildCapturedClip(
            events = events(listOf(0.0, 1.2, 2.4, 3.6)),
            trackIndex = 0,
            timeSigNum = 4,
            captureMode = CaptureMode.FIXED_LENGTH,
            fixedBars = 2,
            beatScale = 100.0 / 120.0
        )

        assertNotNull(clip)
        assertEquals(0f, clip!!.notes[0].startBeat, 0.001f)
        assertEquals(1f, clip.notes[1].startBeat, 0.001f)
        assertEquals(2f, clip.notes[2].startBeat, 0.001f)
        assertEquals(3f, clip.notes[3].startBeat, 0.001f)
    }

    @Test
    fun `capture duration runs from the first note to the capture tap`() {
        var now = 1_000_000_000L
        val buffer = KotlinCaptureBuffer { now }

        buffer.noteOn(0, 36, 0.8f)
        now += 2_500_000_000L

        assertEquals(2.5, buffer.performanceDurationSeconds()!!, 0.01)
        buffer.clear()
        assertNull(buffer.performanceDurationSeconds())
    }

    private fun events(offsets: List<Double>, playing: Boolean = false) =
        offsets.mapIndexed { index, offset ->
            CapturedPerformanceEvent(
                trackIndex = 0,
                note = 60 + (index % 4),
                beatOffset = offset,
                durationBeats = 0.5,
                velocity = 0.8f,
                transportBeatAtOn = if (playing) offset else -1.0
            )
        }
}
