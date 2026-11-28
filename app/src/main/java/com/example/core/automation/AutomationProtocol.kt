package com.example.core.automation

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Versioned, transport-independent request/response contract for ZYNTRA UI automation.
 *
 * The contract deliberately contains no audio-engine or Android-emulator types: it can be
 * carried by the debug ContentProvider, an instrumentation test, or a future external agent.
 */
const val AUTOMATION_PROTOCOL_VERSION: Int = 1

val AutomationJson: Json = Json {
    classDiscriminator = "type"
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

@Serializable
enum class AutomationMethod {
    @SerialName("status") STATUS,
    @SerialName("inspect") INSPECT,
    @SerialName("execute") EXECUTE,
    @SerialName("screenshot") SCREENSHOT
}

@Serializable
enum class ScreenshotFormat {
    @SerialName("png") PNG,
    @SerialName("jpeg") JPEG
}

@Serializable
data class AutomationRequest(
    val version: Int = AUTOMATION_PROTOCOL_VERSION,
    val requestId: String = "",
    val method: AutomationMethod = AutomationMethod.STATUS,
    /** Hard upper bound for the whole request. Clamped by [AutomationLimits]. */
    val timeoutMs: Long = 8_000,
    /**
     * Stable key used to make retries safe. Required for destructive domain operations;
     * repeated requests with the same key return the cached response.
     */
    val idempotencyKey: String? = null,
    val inspect: InspectOptions = InspectOptions(),
    val execute: ExecuteOptions? = null,
    val screenshot: ScreenshotOptions? = null
)

@Serializable
data class InspectOptions(
    val includeElements: Boolean = true,
    val includeNotes: Boolean = true,
    val includeBounds: Boolean = false,
    val maxElements: Int = 60
)

@Serializable
data class ExecuteOptions(
    val actions: List<AutomationAction> = emptyList(),
    val stopOnFailure: Boolean = true,
    /** Return full element list in the final state. Defaults to false to keep responses small. */
    val includeState: Boolean = false
)

@Serializable
data class ScreenshotOptions(
    val maxWidth: Int = 720,
    val format: ScreenshotFormat = ScreenshotFormat.JPEG,
    /** JPEG only, 1..100. */
    val quality: Int = 80
)

@Serializable
data class AutomationResponse(
    val version: Int = AUTOMATION_PROTOCOL_VERSION,
    val requestId: String,
    val method: AutomationMethod,
    val ok: Boolean,
    val summary: String,
    val durationMs: Long,
    val screen: String? = null,
    val revision: Long? = null,
    /** Compact state is always present for inspect/execute; elements are opt-in. */
    val state: UiSnapshot? = null,
    val results: List<ActionResult> = emptyList(),
    val screenshot: ScreenshotResult? = null,
    val error: AutomationError? = null,
    /** True when a successful batch stopped early because the screen changed. */
    val halted: Boolean = false,
    val haltedReason: String? = null,
    val remainingActions: Int = 0,
    val replayed: Boolean = false
)

@Serializable
data class ActionResult(
    val index: Int,
    val action: String,
    val ok: Boolean,
    val summary: String,
    val durationMs: Long,
    val screen: String? = null,
    val revision: Long? = null,
    val stateChanged: Boolean = false,
    val error: AutomationError? = null,
    val screenshot: ScreenshotResult? = null
)

@Serializable
data class AutomationError(
    val code: String,
    val message: String,
    val hint: String? = null,
    val candidates: List<String> = emptyList()
)

@Serializable
data class ScreenshotResult(
    val path: String,
    val mimeType: String,
    val width: Int,
    val height: Int,
    val sizeBytes: Long
)

@Serializable
sealed class AutomationAction {
    abstract val expectedScreen: String?
    abstract val expectedRevision: Long?

    @Serializable
    @SerialName("tap")
    data class Tap(
        val id: String,
        val longPress: Boolean = false,
        /** Required for destructive UI targets (delete/remove/clear). */
        val confirm: Boolean = false,
        override val expectedScreen: String? = null,
        override val expectedRevision: Long? = null
    ) : AutomationAction()

    @Serializable
    @SerialName("setText")
    data class SetText(
        val id: String,
        val text: String,
        val submit: Boolean = false,
        override val expectedScreen: String? = null,
        override val expectedRevision: Long? = null
    ) : AutomationAction()

    @Serializable
    @SerialName("setProgress")
    data class SetProgress(
        val id: String,
        val value: Float,
        override val expectedScreen: String? = null,
        override val expectedRevision: Long? = null
    ) : AutomationAction()

    @Serializable
    @SerialName("scrollToIndex")
    data class ScrollToIndex(
        val id: String,
        val index: Int,
        override val expectedScreen: String? = null,
        override val expectedRevision: Long? = null
    ) : AutomationAction()

    /** Invokes the "Press" custom accessibility action (pads, keys, performance controls). */
    @Serializable
    @SerialName("press")
    data class Press(
        val id: String,
        override val expectedScreen: String? = null,
        override val expectedRevision: Long? = null
    ) : AutomationAction()

    /** Invokes the "Release" custom accessibility action. */
    @Serializable
    @SerialName("release")
    data class Release(
        val id: String,
        override val expectedScreen: String? = null,
        override val expectedRevision: Long? = null
    ) : AutomationAction()

    /** Press, hold for durationMs, then release. Always attempts release on cancellation. */
    @Serializable
    @SerialName("hold")
    data class Hold(
        val id: String,
        val durationMs: Long = 250,
        override val expectedScreen: String? = null,
        override val expectedRevision: Long? = null
    ) : AutomationAction()

    /** Invokes any named custom accessibility action exposed by a control. */
    @Serializable
    @SerialName("custom")
    data class Custom(
        val id: String,
        val label: String,
        override val expectedScreen: String? = null,
        override val expectedRevision: Long? = null
    ) : AutomationAction()

    @Serializable
    @SerialName("scroll")
    data class Scroll(
        /** Omit to scroll the largest scrollable container on screen. */
        val id: String? = null,
        val direction: ScrollDirection = ScrollDirection.DOWN,
        /** Fraction of the container viewport, 0.1..1.0. */
        val amount: Float = 0.8f,
        override val expectedScreen: String? = null,
        override val expectedRevision: Long? = null
    ) : AutomationAction()

    @Serializable
    @SerialName("scrollTo")
    data class ScrollTo(
        val id: String,
        val direction: ScrollDirection = ScrollDirection.DOWN,
        val maxSteps: Int = 10,
        override val expectedScreen: String? = null,
        override val expectedRevision: Long? = null
    ) : AutomationAction()

    @Serializable
    @SerialName("back")
    data class Back(
        override val expectedScreen: String? = null,
        override val expectedRevision: Long? = null
    ) : AutomationAction()

    @Serializable
    @SerialName("waitFor")
    data class WaitFor(
        val condition: UiCondition,
        val timeoutMs: Long = 5_000,
        override val expectedScreen: String? = null,
        override val expectedRevision: Long? = null
    ) : AutomationAction()

    @Serializable
    @SerialName("screenshot")
    data class CaptureScreenshot(
        val maxWidth: Int = 720,
        val format: ScreenshotFormat = ScreenshotFormat.JPEG,
        val quality: Int = 80,
        override val expectedScreen: String? = null,
        override val expectedRevision: Long? = null
    ) : AutomationAction()

    @Serializable
    @SerialName("domain")
    data class Domain(
        val operation: DomainOperation,
        /**
         * Required for destructive operations. The UI never guesses on the caller's behalf.
         */
        val confirm: Boolean = false,
        override val expectedScreen: String? = null,
        override val expectedRevision: Long? = null
    ) : AutomationAction()
}

@Serializable
enum class ScrollDirection {
    @SerialName("up") UP,
    @SerialName("down") DOWN,
    @SerialName("left") LEFT,
    @SerialName("right") RIGHT
}

@Serializable
sealed class UiCondition {
    @Serializable
    @SerialName("screenIs")
    data class ScreenIs(val screen: String) : UiCondition()

    @Serializable
    @SerialName("elementExists")
    data class ElementExists(val id: String) : UiCondition()

    @Serializable
    @SerialName("elementAbsent")
    data class ElementAbsent(val id: String) : UiCondition()

    @Serializable
    @SerialName("elementEnabled")
    data class ElementEnabled(val id: String, val enabled: Boolean = true) : UiCondition()

    @Serializable
    @SerialName("elementSelected")
    data class ElementSelected(val id: String, val selected: Boolean = true) : UiCondition()

    @Serializable
    @SerialName("projectExists")
    data class ProjectExists(val projectId: String? = null, val name: String? = null) : UiCondition()

    @Serializable
    @SerialName("transportPlaying")
    data class TransportPlaying(val playing: Boolean = true) : UiCondition()

    @Serializable
    @SerialName("selectedTrack")
    data class SelectedTrack(val index: Int? = null, val trackId: String? = null) : UiCondition()

    @Serializable
    @SerialName("selectedClip")
    data class SelectedClip(val trackIndex: Int, val sceneIndex: Int) : UiCondition()

    @Serializable
    @SerialName("activeClip")
    data class ActiveClip(val trackIndex: Int, val sceneIndex: Int) : UiCondition()

    @Serializable
    @SerialName("selectedPianoNote")
    data class SelectedPianoNote(val noteId: String) : UiCondition()

    @Serializable
    @SerialName("exportComplete")
    data object ExportComplete : UiCondition()

    @Serializable
    @SerialName("loadingComplete")
    data object LoadingComplete : UiCondition()

    @Serializable
    @SerialName("revisionChanged")
    data class RevisionChanged(val sinceRevision: Long) : UiCondition()
}

@Serializable
sealed class DomainOperation {
    @Serializable
    @SerialName("project.create")
    data class CreateProject(val name: String, val bpm: Float = 120f) : DomainOperation()

    @Serializable
    @SerialName("project.open")
    data class OpenProject(val projectId: String) : DomainOperation()

    @Serializable
    @SerialName("project.save")
    data object SaveProject : DomainOperation()

    @Serializable
    @SerialName("track.add")
    data class AddTrack(val trackType: String) : DomainOperation()

    @Serializable
    @SerialName("track.select")
    data class SelectTrack(val trackIndex: Int? = null, val trackId: String? = null) : DomainOperation()

    @Serializable
    @SerialName("track.volume")
    data class SetTrackVolume(val trackIndex: Int, val volume: Float) : DomainOperation()

    @Serializable
    @SerialName("track.pan")
    data class SetTrackPan(val trackIndex: Int, val pan: Float) : DomainOperation()

    @Serializable
    @SerialName("track.mute")
    data class SetTrackMuted(val trackIndex: Int, val muted: Boolean) : DomainOperation()

    @Serializable
    @SerialName("track.solo")
    data class SetTrackSoloed(val trackIndex: Int, val soloed: Boolean) : DomainOperation()

    @Serializable
    @SerialName("scene.select")
    data class SelectScene(val sceneIndex: Int) : DomainOperation()

    @Serializable
    @SerialName("scene.launch")
    data class LaunchScene(val sceneIndex: Int) : DomainOperation()

    @Serializable
    @SerialName("clip.select")
    data class SelectClip(
        val trackIndex: Int,
        val sceneIndex: Int,
        val createIfMissing: Boolean = false
    ) : DomainOperation()

    @Serializable
    @SerialName("clip.launch")
    data class LaunchClip(val trackIndex: Int, val sceneIndex: Int) : DomainOperation()

    @Serializable
    @SerialName("clip.openPianoRoll")
    data class OpenPianoRoll(val trackIndex: Int, val sceneIndex: Int) : DomainOperation()

    @Serializable
    @SerialName("track.openInstrument")
    data class OpenInstrument(val trackIndex: Int) : DomainOperation()

    @Serializable
    @SerialName("piano.note.select")
    data class PianoNoteSelect(val noteId: String) : DomainOperation()

    @Serializable
    @SerialName("piano.note.create")
    data class PianoNoteCreate(
        val note: Int,
        val startBeat: Float,
        val durationBeats: Float = 0.25f,
        val velocity: Float = 0.85f
    ) : DomainOperation()

    @Serializable
    @SerialName("piano.note.update")
    data class PianoNoteUpdate(
        val noteId: String,
        val note: Int? = null,
        val startBeat: Float? = null,
        val durationBeats: Float? = null,
        val velocity: Float? = null
    ) : DomainOperation()

    /**
     * Destructive but undoable through the existing undo stack. Requires
     * `confirm = true` plus a request-level `idempotencyKey`.
     */
    @Serializable
    @SerialName("piano.note.delete")
    data class PianoNoteDelete(val noteIds: List<String>) : DomainOperation()

    @Serializable
    @SerialName("project.bpm")
    data class SetBpm(val bpm: Float) : DomainOperation()

    @Serializable
    @SerialName("instrument.synthParam")
    data class SetSynthParam(val trackIndex: Int, val param: SynthParam, val value: Float) : DomainOperation()

    @Serializable
    @SerialName("instrument.samplerParam")
    data class SetSamplerParam(val trackIndex: Int, val param: SamplerParam, val value: Float) : DomainOperation()

    @Serializable
    @SerialName("effect.setBypassed")
    data class SetEffectBypassed(
        /** track | pad | master */
        val scope: String,
        val trackIndex: Int = 0,
        val padIndex: Int = 0,
        val slot: Int,
        val bypassed: Boolean
    ) : DomainOperation()

    @Serializable
    @SerialName("effect.setParam")
    data class SetEffectParam(
        /** track | pad | master */
        val scope: String,
        val trackIndex: Int = 0,
        val padIndex: Int = 0,
        val slot: Int,
        val paramIndex: Int,
        val value: Float
    ) : DomainOperation()

    @Serializable
    @SerialName("project.exportWav")
    data class ExportWavDownloads(
        val scopeMode: Int = 0,
        val sceneIndex: Int = 0,
        val trackIndex: Int = 0,
        val bars: Int = 4,
        val bitDepth: Int = 16,
        val sampleRate: Int = 48_000
    ) : DomainOperation()
}

@Serializable
enum class SynthParam {
    @SerialName("oscMix") OSC_MIX,
    @SerialName("osc2Detune") OSC2_DETUNE,
    @SerialName("subLevel") SUB_LEVEL,
    @SerialName("noiseLevel") NOISE_LEVEL,
    @SerialName("cutoff") CUTOFF,
    @SerialName("resonance") RESONANCE,
    @SerialName("filterEnvAmount") FILTER_ENV_AMOUNT,
    @SerialName("attack") ATTACK,
    @SerialName("decay") DECAY,
    @SerialName("sustain") SUSTAIN,
    @SerialName("release") RELEASE,
    @SerialName("lfoRate") LFO_RATE,
    @SerialName("lfoDepth") LFO_DEPTH,
    @SerialName("unison") UNISON,
    @SerialName("glide") GLIDE
}

@Serializable
enum class SamplerParam {
    @SerialName("start") START,
    @SerialName("end") END,
    @SerialName("pitchSemitones") PITCH_SEMITONES,
    @SerialName("gain") GAIN,
    @SerialName("cutoff") CUTOFF,
    @SerialName("resonance") RESONANCE,
    @SerialName("attack") ATTACK,
    @SerialName("decay") DECAY,
    @SerialName("sustain") SUSTAIN,
    @SerialName("release") RELEASE,
    @SerialName("loop") LOOP
}

/** Static limits. Requests outside these bounds are rejected before touching UI state. */
object AutomationLimits {
    const val MAX_ACTIONS = 32
    const val MAX_SCREENSHOTS_PER_REQUEST = 4
    const val MAX_WAIT_MS = 30_000L
    const val MAX_HOLD_MS = 5_000L
    const val MAX_TIMEOUT_MS = 120_000L
    const val MIN_TIMEOUT_MS = 250L
    const val MAX_ELEMENTS = 120
    const val MAX_NOTES = 512
    const val MAX_TEXT_LENGTH = 2_000
    const val IDEMPOTENCY_TTL_MS = 120_000L
    const val IDEMPOTENCY_CACHE_SIZE = 32

    fun clampTimeout(timeoutMs: Long): Long = timeoutMs.coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)
    fun clampWait(timeoutMs: Long): Long = timeoutMs.coerceIn(50L, MAX_WAIT_MS)
    fun clampElements(maxElements: Int): Int = maxElements.coerceIn(1, MAX_ELEMENTS)
    fun clampNotes(maxNotes: Int): Int = maxNotes.coerceIn(1, MAX_NOTES)
}

/** Pure validation shared by the RPC runtime and tests. */
internal fun validateAutomationRequest(request: AutomationRequest): AutomationError? {
    if (request.version != AUTOMATION_PROTOCOL_VERSION) {
        return AutomationError(
            code = "unsupported_version",
            message = "Unsupported automation protocol version ${request.version}",
            hint = "This build supports version $AUTOMATION_PROTOCOL_VERSION."
        )
    }
    if (request.method == AutomationMethod.EXECUTE) {
        val options = request.execute
            ?: return AutomationError("invalid_request", "execute options are required")
        if (options.actions.isEmpty()) {
            return AutomationError("invalid_request", "actions must not be empty")
        }
        if (options.actions.size > AutomationLimits.MAX_ACTIONS) {
            return AutomationError(
                "limit_exceeded",
                "At most ${AutomationLimits.MAX_ACTIONS} actions are allowed per batch"
            )
        }
        val screenshotCount = options.actions.count { it is AutomationAction.CaptureScreenshot }
        if (screenshotCount > AutomationLimits.MAX_SCREENSHOTS_PER_REQUEST) {
            return AutomationError(
                "limit_exceeded",
                "At most ${AutomationLimits.MAX_SCREENSHOTS_PER_REQUEST} screenshots are allowed per request"
            )
        }
        for (action in options.actions) {
            if (action is AutomationAction.WaitFor && action.timeoutMs > AutomationLimits.MAX_WAIT_MS) {
                return AutomationError(
                    "limit_exceeded",
                    "waitFor timeout must be <= ${AutomationLimits.MAX_WAIT_MS} ms"
                )
            }
            if (action is AutomationAction.Hold &&
                (action.durationMs < 0 || action.durationMs > AutomationLimits.MAX_HOLD_MS)
            ) {
                return AutomationError(
                    "limit_exceeded",
                    "hold durationMs must be 0..${AutomationLimits.MAX_HOLD_MS}"
                )
            }
            if (action is AutomationAction.SetProgress && !action.value.isFinite()) {
                return AutomationError("invalid_argument", "setProgress value must be finite")
            }
            if (action is AutomationAction.ScrollToIndex && action.index < 0) {
                return AutomationError("invalid_argument", "scrollToIndex index must be >= 0")
            }
            if (action is AutomationAction.Custom && action.label.isBlank()) {
                return AutomationError("invalid_argument", "custom action label must not be blank")
            }
            if (action is AutomationAction.SetText && action.text.length > AutomationLimits.MAX_TEXT_LENGTH) {
                return AutomationError("limit_exceeded", "setText text is too long")
            }
            if (action is AutomationAction.Domain) {
                when (val op = action.operation) {
                    is DomainOperation.PianoNoteDelete -> {
                        if (!action.confirm) {
                            return AutomationError(
                                "confirmation_required",
                                "Piano note deletion requires confirm=true"
                            )
                        }
                        if (request.idempotencyKey == null) {
                            return AutomationError(
                                "idempotency_key_required",
                                "Piano note deletion requires a request idempotencyKey"
                            )
                        }
                    }
                    is DomainOperation.ExportWavDownloads -> {
                        if (request.idempotencyKey == null) {
                            return AutomationError(
                                "idempotency_key_required",
                                "WAV export requires a request idempotencyKey to prevent duplicate files"
                            )
                        }
                    }
                    else -> Unit
                }
            }
        }
    }
    if (request.method == AutomationMethod.INSPECT && request.inspect.maxElements > AutomationLimits.MAX_ELEMENTS) {
        return AutomationError(
            "limit_exceeded",
            "maxElements must be <= ${AutomationLimits.MAX_ELEMENTS}"
        )
    }
    if (request.method == AutomationMethod.SCREENSHOT) {
        request.screenshot?.let {
            if (it.maxWidth !in 120..2_000) {
                return AutomationError("invalid_argument", "screenshot.maxWidth must be 120..2000")
            }
            if (it.quality !in 30..95) {
                return AutomationError("invalid_argument", "screenshot.quality must be 30..95")
            }
        }
    }
    return null
}
