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
        StarterSetFactory.SampleSpec("builtin_bass_reese", "FM Reese Bass", 26),
        StarterSetFactory.SampleSpec("builtin_bass_acid", "Acid Pluck Bass", 27),
        StarterSetFactory.SampleSpec("builtin_bass_sub_clean", "Clean Sub C2", 57),
        StarterSetFactory.SampleSpec("builtin_bass_ukg", "UKG Organ Bass", 58)
    )

    private val melodicSamples = listOf(
        StarterSetFactory.SampleSpec("builtin_rhodes", "Electric Keys", 16),
        StarterSetFactory.SampleSpec("builtin_pluck", "Acoustic Pluck", 18)
    )

    @Test
    fun `new starter set has three randomized tracks and two effects each`() {
        val set = StarterSetFactory.create(
            name = "Starter",
            bpm = 120f,
            bassSamples = bassSamples,
            melodicSamples = melodicSamples,
            random = Random(0)
        )

        assertEquals(3, set.tracks.size)
        assertEquals(listOf("Drums", "Bass", "Synth"), set.tracks.map { it.name })
        assertEquals(TrackType.DRUM_RACK, set.tracks[0].type)
        assertTrue(
            set.tracks[0].presetName in
                StarterSetFactory.drumKitCandidates().map { it.name }
        )
        assertTrue(
            set.tracks[1].presetName in
                StarterSetFactory.bassCandidates(bassSamples).map { it.presetName }
        )
        assertTrue(
            set.tracks[2].presetName in
                StarterSetFactory.melodicCandidates(melodicSamples).map { it.presetName }
        )
        assertTrue(set.tracks.all { it.effects.size == 2 })
    }

    @Test
    fun `drum slot draws from all factory kits`() {
        val kits = StarterSetFactory.drumKitCandidates()

        assertTrue(kits.size >= 8)
        assertTrue(kits.any { it.name == "909 Core Kit" })
        assertTrue(kits.any { it.name == "House Kit" })
        assertTrue(kits.any { it.name == "Lo-Fi Kit" })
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
    fun `melodic candidates exclude basses and include Keys and Synth samples`() {
        val samples = listOf(
            sample("builtin_rhodes", "Electric Keys", "Keys & Synth", 16),
            sample("builtin_bass_reese", "FM Reese Bass", "Bass", 26),
            sample("builtin_drum_0", "Kick", "Drums", 0)
        )
        val candidates = StarterSetFactory.melodicCandidates(
            StarterSetFactory.melodicSampleSpecs(samples)
        )

        assertEquals(11, candidates.count { it.trackType == TrackType.SUBTRACTIVE_SYNTH })
        assertTrue(candidates.none { it.presetName.contains("bass", ignoreCase = true) })
        assertTrue(
            candidates.any {
                it.samplerParams?.sampleId == "builtin_rhodes" && it.samplerParams.rootNote == 60
            }
        )
        assertTrue(candidates.none { it.samplerParams?.sampleId == "builtin_bass_reese" })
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
        assertEquals(
            listOf("FM Reese", "Warm Pad"),
            StarterSetFactory.melodicSynthPresets(presets).map { it.name }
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
