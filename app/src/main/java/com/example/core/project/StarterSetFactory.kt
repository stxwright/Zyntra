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

    const val DEFAULT_BPM = 120f

    data class SampleSpec(
        val id: String,
        val name: String,
        val slotIndex: Int
    )

    data class InstrumentCandidate(
        val presetName: String,
        val trackType: TrackType,
        val synthParams: SynthParamsModel? = null,
        val samplerParams: SamplerParamsModel? = null
    )

    data class DrumKitCandidate(
        val name: String,
        val pads: List<DrumPadModel>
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
     * Rule for melodic synth presets: everything that is not a bass preset.
     */
    fun melodicSynthPresets(
        presets: List<DemoProjectsFactory.SynthPresetSpec> = DemoProjectsFactory.synthPresets()
    ): List<DemoProjectsFactory.SynthPresetSpec> =
        presets.filterNot { it.name.contains("bass", ignoreCase = true) }

    fun drumKitCandidates(): List<DrumKitCandidate> =
        DemoProjectsFactory.drumKitPresets().map { (name, pads) ->
            DrumKitCandidate(name, pads)
        }

    /**
     * Rule for sample basses: any sample categorized "Bass".
     * Sorted by slot so seeded selection is stable across database ordering.
     */
    fun bassSampleSpecs(samples: List<SampleEntity>): List<SampleSpec> =
        sampleSpecs(samples, "Bass")

    /**
     * Rule for melodic samples: any sample categorized "Keys & Synth".
     */
    fun melodicSampleSpecs(samples: List<SampleEntity>): List<SampleSpec> =
        sampleSpecs(samples, "Keys & Synth")

    fun bassCandidates(bassSamples: List<SampleSpec>): List<InstrumentCandidate> =
        synthCandidates(bassSynthPresets()) +
            sampleCandidates(
                samples = bassSamples,
                rootNote = 36, // Built-in bass samples are generated at C2.
                attack = 0.005f,
                decay = 0.35f,
                sustain = 0.75f,
                release = 0.2f,
                cutoff = 0.62f
            )

    fun melodicCandidates(melodicSamples: List<SampleSpec>): List<InstrumentCandidate> =
        synthCandidates(melodicSynthPresets()) +
            sampleCandidates(
                samples = melodicSamples,
                rootNote = 60, // Built-in melodic samples are generated at C4.
                attack = 0.01f,
                decay = 0.45f,
                sustain = 0.85f,
                release = 0.3f,
                cutoff = 0.85f
            )

    fun create(
        name: String,
        bpm: Float = DEFAULT_BPM,
        bassSamples: List<SampleSpec> = emptyList(),
        melodicSamples: List<SampleSpec> = emptyList(),
        random: Random = Random.Default
    ): NoteSet {
        val drumKit = pick(
            candidates = drumKitCandidates(),
            fallback = DrumKitCandidate("909 Core Kit", DemoProjectsFactory.defaultDrumPads(0)),
            random = random
        )
        val bass = pick(bassCandidates(bassSamples), fallbackBassCandidate(), random)
        val melodic = pick(melodicCandidates(melodicSamples), fallbackMelodicCandidate(), random)

        return NoteSet(
            name = name.ifBlank { "Untitled Set" },
            bpm = bpm,
            rootNote = 0,
            scaleType = ScaleType.NATURAL_MINOR,
            tracks = listOf(
                drumTrack(drumKit),
                bassTrack(bass),
                melodicTrack(melodic)
            )
        )
    }

    private fun sampleSpecs(samples: List<SampleEntity>, category: String): List<SampleSpec> =
        samples
            .filter { it.category == category }
            .sortedBy { it.slotIndex }
            .map { SampleSpec(it.id, it.name, it.slotIndex) }

    private fun synthCandidates(
        presets: List<DemoProjectsFactory.SynthPresetSpec>
    ): List<InstrumentCandidate> =
        presets.map { preset ->
            InstrumentCandidate(
                presetName = preset.name,
                trackType = TrackType.SUBTRACTIVE_SYNTH,
                synthParams = preset.params
            )
        }

    private fun sampleCandidates(
        samples: List<SampleSpec>,
        rootNote: Int,
        attack: Float,
        decay: Float,
        sustain: Float,
        release: Float,
        cutoff: Float
    ): List<InstrumentCandidate> =
        samples.map { sample ->
            InstrumentCandidate(
                presetName = sample.name,
                trackType = TrackType.MELODIC_SAMPLER,
                samplerParams = SamplerParamsModel(
                    sampleId = sample.id,
                    sampleName = sample.name,
                    sampleSlot = sample.slotIndex,
                    rootNote = rootNote,
                    attack = attack,
                    decay = decay,
                    sustain = sustain,
                    release = release,
                    cutoff = cutoff,
                    gain = 0.9f
                )
            )
        }

    private fun <T> pick(candidates: List<T>, fallback: T, random: Random): T =
        if (candidates.isEmpty()) fallback else candidates[random.nextInt(candidates.size)]

    private fun fallbackBassCandidate(): InstrumentCandidate {
        val preset = bassSynthPresets().firstOrNull()
            ?: DemoProjectsFactory.synthPresets().firstOrNull()
        return if (preset != null) {
            InstrumentCandidate(
                presetName = preset.name,
                trackType = TrackType.SUBTRACTIVE_SYNTH,
                synthParams = preset.params
            )
        } else {
            InstrumentCandidate(
                presetName = "Sub Bass",
                trackType = TrackType.SUBTRACTIVE_SYNTH,
                synthParams = SynthParamsModel()
            )
        }
    }

    private fun fallbackMelodicCandidate(): InstrumentCandidate {
        val preset = melodicSynthPresets().firstOrNull()
            ?: DemoProjectsFactory.synthPresets().firstOrNull()
        return if (preset != null) {
            InstrumentCandidate(
                presetName = preset.name,
                trackType = TrackType.SUBTRACTIVE_SYNTH,
                synthParams = preset.params
            )
        } else {
            InstrumentCandidate(
                presetName = "Analog Poly",
                trackType = TrackType.SUBTRACTIVE_SYNTH,
                synthParams = SynthParamsModel()
            )
        }
    }

    private fun drumTrack(kit: DrumKitCandidate): TrackModel = TrackModel(
        name = "Drums",
        colorIndex = 0,
        type = TrackType.DRUM_RACK,
        presetName = kit.name,
        drumPads = kit.pads,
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

    private fun bassTrack(bass: InstrumentCandidate): TrackModel = TrackModel(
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

    private fun melodicTrack(melodic: InstrumentCandidate): TrackModel = TrackModel(
        name = "Synth",
        colorIndex = 1,
        type = melodic.trackType,
        presetName = melodic.presetName,
        synthParams = melodic.synthParams ?: SynthParamsModel(),
        samplerParams = melodic.samplerParams ?: SamplerParamsModel(),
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
}
