package com.example.core.automation

import kotlinx.serialization.Serializable

/**
 * Compact, LLM-oriented view of ZYNTRA. Domain context comes from existing state holders;
 * [elements] comes from the live Compose semantics tree when requested.
 */
@Serializable
data class UiSnapshot(
    val screen: String,
    val revision: Long,
    val capturedAtMs: Long,
    val project: ProjectView? = null,
    val library: LibraryView? = null,
    val session: SessionView? = null,
    val editor: EditorView? = null,
    val selection: SelectionView = SelectionView(),
    val transport: TransportView = TransportView(),
    val loading: LoadingView = LoadingView(),
    val elements: List<UiElement>? = null,
    val elementCount: Int = 0,
    val truncated: Boolean = false,
    val semanticsAvailable: Boolean = true,
    /** False during a navigation transition before the incoming screen root is composed. */
    val uiReady: Boolean = true
)

@Serializable
data class ProjectView(
    val id: String,
    val name: String,
    val bpm: Float,
    val timeSigNum: Int,
    val timeSigDen: Int,
    val rootNote: Int,
    val scale: String,
    val trackCount: Int,
    val sceneCount: Int,
    val isDemo: Boolean,
    val modifiedAt: Long,
    val canUndo: Boolean,
    val canRedo: Boolean,
    val missingSampleCount: Int
)

@Serializable
data class LibraryView(
    val projects: List<ProjectSummary> = emptyList(),
    val projectCount: Int = 0,
    val projectsTruncated: Boolean = false
)

@Serializable
data class ProjectSummary(
    val id: String,
    val name: String,
    val bpm: Float,
    val keyLabel: String,
    val trackCount: Int,
    val isDemo: Boolean,
    val modifiedAt: Long
)

@Serializable
data class SessionView(
    val selectedTrackIndex: Int,
    val selectedSceneIndex: Int,
    val selectedPadIndex: Int,
    val scenes: List<SceneSummary> = emptyList(),
    val tracks: List<TrackSummary> = emptyList()
)

@Serializable
data class SceneSummary(
    val index: Int,
    val id: String,
    val name: String,
    val active: Boolean = false
)

@Serializable
data class TrackSummary(
    val id: String,
    val index: Int,
    val name: String,
    val type: String,
    val presetName: String,
    val volume: Float,
    val pan: Float,
    val muted: Boolean,
    val soloed: Boolean,
    val clipScenes: List<Int> = emptyList(),
    val activeClip: Int? = null,
    val queuedClip: Int? = null,
    val effectCount: Int = 0
)

@Serializable
data class EditorView(
    /** instrument | piano_roll */
    val kind: String,
    val track: TrackSummary,
    val effects: List<EffectSummary> = emptyList(),
    val synthPreset: String? = null,
    val samplerSampleName: String? = null,
    val pianoRoll: PianoRollView? = null
)

@Serializable
data class EffectSummary(
    val slot: Int,
    val type: String,
    val bypassed: Boolean,
    val wetDry: Float,
    val params: List<Float> = emptyList()
)

@Serializable
data class PianoRollView(
    val trackIndex: Int,
    val sceneIndex: Int,
    val clipId: String,
    val clipName: String,
    val lengthBars: Int,
    val loopEnabled: Boolean,
    val loopStartBeat: Float,
    val loopEndBeat: Float,
    val totalBeats: Float,
    val gridResolution: String,
    val selectedNoteIds: List<String> = emptyList(),
    val notes: List<PianoNoteView> = emptyList(),
    val noteCount: Int = 0,
    val notesTruncated: Boolean = false
)

@Serializable
data class PianoNoteView(
    val id: String,
    val note: Int,
    val startBeat: Float,
    val durationBeats: Float,
    val velocity: Float,
    val selected: Boolean
)

@Serializable
data class SelectionView(
    val trackIndex: Int = 0,
    val trackId: String? = null,
    val sceneIndex: Int = 0,
    val clipId: String? = null,
    val padIndex: Int = 0,
    val noteIds: List<String> = emptyList()
)

@Serializable
data class TransportView(
    val isPlaying: Boolean = false,
    val bar: Int = 1,
    val beat: Int = 1,
    val activeClips: List<Int> = emptyList(),
    val queuedClips: List<Int> = emptyList()
)

@Serializable
data class LoadingView(
    val isExporting: Boolean = false,
    val exportProgress: Float? = null,
    val isResampling: Boolean = false,
    val statusMessage: String? = null,
    val missingSamples: List<String> = emptyList()
)

@Serializable
data class UiElement(
    val id: String,
    /** button | textField | switch | tab | slider | scroll | canvas | clickable | image | unknown */
    val kind: String,
    val label: String? = null,
    val role: String? = null,
    val enabled: Boolean = true,
    val selected: Boolean? = null,
    val checked: Boolean? = null,
    val value: String? = null,
    val actions: List<String> = emptyList(),
    /** False when the id was derived from role/label/index rather than authored. */
    val stable: Boolean = true,
    /** Only present when InspectOptions.includeBounds is true. */
    val bounds: String? = null
)
