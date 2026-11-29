package com.example

import com.example.core.database.SampleEntity
import com.example.core.project.DemoProjectsFactory
import com.example.core.project.StarterSetFactory
import com.example.core.project.SynthParamsModel
import com.example.core.project.TrackType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class StarterSetTest {

    private val bassSamples = listOf(
        StarterSetFactory.BassSampleSpec("builtin_bass_reese", "FM Reese Bass", 26),
        StarterSetFactory.BassSampleSpec("builtin_bass_acid", "Acid Pluck Bass", 27),
        StarterSetFactory.BassSampleSpec("builtin_bass_sub_clean", "Clean Sub C2", 57),
        StarterSetFactory.BassSampleSpec("builtin_bass_ukg", "UKG Organ Bass", 58)
    )

    @Test
    fun `new starter set has three tracks and two effects each`() {
        val set = StarterSetFactory.create("Starter", 120f, bassSamples, Random(0))

        assertEquals(3, set.tracks.size)
        assertEquals(listOf("Drums", "Bass", "Synth"), set.tracks.map { it.name })
        assertEquals(TrackType.DRUM_RACK, set.tracks[0].type)
        assertTrue(
            set.tracks[1].presetName in
                listOf("Sub Bass", "FM Reese Bass", "Acid Pluck Bass", "Clean Sub C2", "UKG Organ Bass")
        )
        assertEquals(TrackType.SUBTRACTIVE_SYNTH, set.tracks[2].type)
        assertTrue(set.tracks.all { it.effects.size == 2 })
    }

    @Test
    fun `sampler bass candidates use the C2 root note and correct sample`() {
        val candidates = StarterSetFactory.bassCandidates(bassSamples)
        val samplerBasses = candidates.filter { it.trackType == TrackType.MELODIC_SAMPLER }

        assertEquals(4, samplerBasses.size)
        assertEquals(5, candidates.size)
        assertEquals(1, candidates.count { it.trackType == TrackType.SUBTRACTIVE_SYNTH })
        assertTrue(samplerBasses.all { it.samplerParams?.rootNote == 36 })
        assertEquals(
            setOf("builtin_bass_reese", "builtin_bass_acid", "builtin_bass_sub_clean", "builtin_bass_ukg"),
            samplerBasses.mapNotNull { it.samplerParams?.sampleId }.toSet()
        )
    }

    @Test
    fun `bass synth rule matches any preset whose name contains bass`() {
        val presets = listOf(
            DemoProjectsFactory.SynthPresetSpec("Sub Bass", SynthParamsModel()),
            DemoProjectsFactory.SynthPresetSpec("FM Reese", SynthParamsModel()),
            DemoProjectsFactory.SynthPresetSpec("BASS Pluck", SynthParamsModel()),
            DemoProjectsFactory.SynthPresetSpec("Warm Pad", SynthParamsModel())
        )

        assertEquals(
            listOf("Sub Bass", "BASS Pluck"),
            StarterSetFactory.bassSynthPresets(presets).map { it.name }
        )
    }

    @Test
    fun `bass sample rule uses the Bass category and keeps slot order`() {
        val samples = listOf(
            sample("builtin_bass_ukg", "UKG Organ Bass", "Bass", 58),
            sample("builtin_drum_0", "Kick", "Drums", 0),
            sample("builtin_bass_reese", "FM Reese Bass", "Bass", 26),
            sample("builtin_rhodes", "Electric Keys", "Keys & Synth", 16)
        )

        assertEquals(
            listOf("builtin_bass_reese", "builtin_bass_ukg"),
            StarterSetFactory.bassSampleSpecs(samples).map { it.id }
        )
    }

    @Test
    fun `bass pool falls back to the synth candidate when no samples exist`() {
        val candidates = StarterSetFactory.bassCandidates(emptyList())

        assertEquals(1, candidates.size)
        assertEquals("Sub Bass", candidates.single().presetName)
        assertEquals(TrackType.SUBTRACTIVE_SYNTH, candidates.single().trackType)
    }

    private fun sample(id: String, name: String, category: String, slot: Int) = SampleEntity(
        id = id,
        name = name,
        category = category,
        folder = "Factory",
        filePath = "/tmp/$id.wav",
        durationMs = 1000L,
        sampleRate = 48000,
        channels = 1,
        slotIndex = slot,
        isFavorite = false,
        lastUsedAt = 0L,
        peaksCsv = ""
    )
}
