package com.example.core.project

import com.example.core.common.ScaleType
import com.example.core.database.SampleEntity
import kotlin.random.Random

/**
 * Builds the three-track Set that a user gets from "New Set".
 *
 * Demo Sets keep using [DemoProjectsFactory.createEmptySet] because their arrangements
 * reference a fourth track.
 */
object StarterSetFactory {

    data class BassSampleSpec(
        val id: String,
        val name: String,
        val slotIndex: Int
    )

    data class BassCandidate(
        val presetName: String,
        val trackType: TrackType,
        val synthParams: SynthParamsModel? = null,
        val samplerParams: SamplerParamsModel? = null
    )

    /**
     * Rule for synth basses: any preset whose name contains "Bass", case-insensitive.
     * Adding a matching preset automatically expands the starter pool.
     */
    fun bassSynthPresets(
        presets: List<DemoProjectsFactory.SynthPresetSpec> = DemoProjectsFactory.synthPresets()
    ): List<DemoProjectsFactory.SynthPresetSpec> =
        presets.filter { it.name.contains("bass", ignoreCase = true) }

    /**
     * Rule for sample basses: any sample categorized "Bass".
     * Sorted by slot so seeded selection is stable across database ordering.
     */
    fun bassSampleSpecs(samples: List<SampleEntity>): List<BassSampleSpec> =
        samples
            .filter { it.category == "Bass" }
            .sortedBy { it.slotIndex }
            .map { BassSampleSpec(it.id, it.name, it.slotIndex) }

    fun bassCandidates(bassSamples: List<BassSampleSpec>): List<BassCandidate> {
        val synthCandidates = bassSynthPresets().map { preset ->
            BassCandidate(
                presetName = preset.name,
                trackType = TrackType.SUBTRACTIVE_SYNTH,
                synthParams = preset.params
            )
        }
        val sampleCandidates = bassSamples.map { sample ->
            BassCandidate(
                presetName = sample.name,
                trackType = TrackType.MELODIC_SAMPLER,
                samplerParams = SamplerParamsModel(
                    sampleId = sample.id,
                    sampleName = sample.name,
                    sampleSlot = sample.slotIndex,
                    // Built-in bass samples are generated at C2; the model defaults to C4.
                    rootNote = 36,
                    attack = 0.005f,
                    decay = 0.35f,
                    sustain = 0.75f,
                    release = 0.2f,
                    cutoff = 0.62f,
                    gain = 0.9f
                )
            )
        }
        return synthCandidates + sampleCandidates
    }

    fun create(
        name: String,
        bpm: Float = 120f,
        bassSamples: List<BassSampleSpec> = emptyList(),
        random: Random = Random.Default
    ): NoteSet {
        val candidates = bassCandidates(bassSamples)
        val bass = if (candidates.isEmpty()) {
            fallbackBassCandidate()
        } else {
            candidates[random.nextInt(candidates.size)]
        }
        return NoteSet(
            name = name.ifBlank { "Untitled Set" },
            bpm = bpm,
            rootNote = 0,
            scaleType = ScaleType.NATURAL_MINOR,
            tracks = listOf(
                drumTrack(),
                bassTrack(bass),
                melodicTrack()
            )
        )
    }

    private fun fallbackBassCandidate(): BassCandidate {
        val fallback = DemoProjectsFactory.synthPresets().firstOrNull()
        return if (fallback != null) {
            BassCandidate(
                presetName = fallback.name,
                trackType = TrackType.SUBTRACTIVE_SYNTH,
                synthParams = fallback.params
            )
        } else {
            BassCandidate(
                presetName = "Bass",
                trackType = TrackType.SUBTRACTIVE_SYNTH,
                synthParams = SynthParamsModel()
            )
        }
    }

    private fun drumTrack(): TrackModel = TrackModel(
        name = "Drums",
        colorIndex = 0,
        type = TrackType.DRUM_RACK,
        presetName = "909 Core Kit",
        drumPads = DemoProjectsFactory.defaultDrumPads(0),
        effects = listOf(
            EffectModel(
                type = EffectType.SATURATION,
                bypassed = false,
                wetDry = 0.25f,
                presetName = "Drum Glue"
            ),
            EffectModel(
                type = EffectType.COMPRESSOR,
                bypassed = false,
                wetDry = 0.45f,
                presetName = "Kit Glue"
            )
        )
    )

    private fun bassTrack(bass: BassCandidate): TrackModel = TrackModel(
        name = "Bass",
        colorIndex = 2,
        type = bass.trackType,
        presetName = bass.presetName,
        synthParams = bass.synthParams ?: SynthParamsModel(),
        samplerParams = bass.samplerParams ?: SamplerParamsModel(),
        effects = listOf(
            EffectModel(
                type = EffectType.COMPRESSOR,
                bypassed = false,
                wetDry = 0.4f,
                presetName = "Bass Glue"
            ),
            EffectModel(
                type = EffectType.SATURATION,
                bypassed = false,
                wetDry = 0.16f,
                presetName = "Warm Drive"
            )
        )
    )

    private fun melodicTrack(): TrackModel = TrackModel(
        name = "Synth",
        colorIndex = 1,
        type = TrackType.SUBTRACTIVE_SYNTH,
        presetName = "Analog Poly",
        synthParams = synthParamsByName("Analog Poly"),
        effects = listOf(
            EffectModel(
                type = EffectType.CHORUS,
                bypassed = false,
                wetDry = 0.35f,
                presetName = "Wide"
            ),
            EffectModel(
                type = EffectType.REVERB,
                bypassed = false,
                wetDry = 0.3f,
                presetName = "Studio"
            )
        )
    )

    private fun synthParamsByName(name: String): SynthParamsModel =
        DemoProjectsFactory.synthPresets()
            .firstOrNull { it.name == name }
            ?.params
            ?: SynthParamsModel()
}
