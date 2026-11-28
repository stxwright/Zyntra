package com.example.core.automation

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.example.core.project.EffectModel
import com.example.core.project.MidiNoteModel
import com.example.core.project.NoteSet
import com.example.core.project.SamplerParamsModel
import com.example.core.project.SynthParamsModel
import com.example.core.project.TrackModel
import com.example.core.project.TrackType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.io.File
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Application-side semantic interaction layer.
 *
 * Threading contract:
 *  - All UI-tree and ViewModel access happens on the Compose main thread.
 *  - Requests are serialized; a second concurrent request receives `busy` instead of
 *    interleaving UI mutations.
 *  - Native audio work remains inside AudioEngineController/the C++ engine. This class only
 *    invokes the same ViewModel entry points the UI uses.
 */
class AutomationRuntime(private val app: Application) {

    private val requestMutex = Mutex()
    private val json = AutomationJson

    @Volatile
    private var host: AutomationHost? = null

    @Volatile
    private var foregroundActivity: Activity? = null

    private var revisionCounter = 0L
    private var lastFingerprint: String? = null

    private data class CachedResponse(val createdAtMs: Long, val response: AutomationResponse)
    private val idempotencyCache = LinkedHashMap<String, CachedResponse>()
    private val startedOperations = LinkedHashMap<String, Long>()

    fun attachHost(newHost: AutomationHost) {
        host = newHost
        revisionCounter += 1
        lastFingerprint = null
    }

    fun detachHost(target: AutomationHost) {
        if (host === target) {
            host = null
            lastFingerprint = null
            revisionCounter += 1
        }
    }

    fun onActivityResumed(activity: Activity) {
        foregroundActivity = activity
    }

    fun onActivityPaused(activity: Activity) {
        if (foregroundActivity === activity) foregroundActivity = null
    }

    fun registerPianoRoll(session: PianoRollAutomationSession) {
        host?.registerPianoRoll(session)
    }

    fun unregisterPianoRoll(session: PianoRollAutomationSession) {
        host?.unregisterPianoRoll(session)
    }

    // ---------------------------------------------------------------------------------------
    // RPC entry point
    // ---------------------------------------------------------------------------------------

    suspend fun handleJson(payload: String): AutomationResponse {
        val started = SystemClock.uptimeMillis()
        val request = try {
            json.decodeFromString<AutomationRequest>(payload)
        } catch (error: Exception) {
            return AutomationResponse(
                requestId = "",
                method = AutomationMethod.STATUS,
                ok = false,
                summary = "Invalid automation request JSON",
                durationMs = SystemClock.uptimeMillis() - started,
                error = AutomationError(
                    code = "invalid_request",
                    message = error.message ?: "Could not decode request",
                    hint = "Use the versioned schema in AutomationProtocol.kt."
                )
            )
        }
        return handle(request, started)
    }

    suspend fun handle(request: AutomationRequest, startedAt: Long = SystemClock.uptimeMillis()): AutomationResponse {
        val requestId = request.requestId.ifBlank { UUID.randomUUID().toString() }
        val normalized = request.copy(
            requestId = requestId,
            timeoutMs = AutomationLimits.clampTimeout(request.timeoutMs)
        )

        validateAutomationRequest(normalized)?.let { error ->
            return baseResponse(normalized, startedAt, ok = false, summary = error.message, error = error)
        }

        val cacheKey = if (normalized.method == AutomationMethod.EXECUTE) cacheKey(normalized) else null
        if (cacheKey != null) {
            replay(cacheKey)?.let { return it }
        }

        if (!requestMutex.tryLock()) {
            return baseResponse(
                normalized,
                startedAt,
                ok = false,
                summary = "Another automation request is in progress",
                error = AutomationError(
                    code = "busy",
                    message = "Concurrent automation requests are not allowed",
                    hint = "Wait for the current request to finish, then inspect the screen again."
                )
            )
        }

        return try {
            val response = withTimeout(normalized.timeoutMs) {
                withContext(Dispatchers.Main.immediate) {
                    dispatch(normalized, startedAt)
                }
            }
            if (response.ok && cacheKey != null) {
                remember(cacheKey, response)
            }
            response
        } catch (_: TimeoutCancellationException) {
            baseResponse(
                normalized,
                startedAt,
                ok = false,
                summary = "Request timed out after ${normalized.timeoutMs} ms",
                error = AutomationError(
                    code = "timeout",
                    message = "The request exceeded its ${normalized.timeoutMs} ms budget",
                    hint = "Inspect the current state before retrying; do not blindly repeat destructive actions."
                )
            )
        } catch (_: CancellationException) {
            throw CancellationException("Automation request cancelled")
        } catch (fault: AutomationFault) {
            baseResponse(normalized, startedAt, ok = false, summary = fault.message, error = fault.toError())
        } catch (error: Exception) {
            baseResponse(
                normalized,
                startedAt,
                ok = false,
                summary = "Automation failed: ${error.message ?: error.javaClass.simpleName}",
                error = AutomationError(
                    code = "internal_error",
                    message = error.message ?: error.javaClass.simpleName,
                    hint = "Inspect the screen and retry with a fresh revision."
                )
            )
        } finally {
            requestMutex.unlock()
        }
    }

    private suspend fun dispatch(request: AutomationRequest, startedAt: Long): AutomationResponse {
        return when (request.method) {
            AutomationMethod.STATUS -> status(request, startedAt)
            AutomationMethod.INSPECT -> inspect(request, startedAt)
            AutomationMethod.EXECUTE -> execute(request, startedAt)
            AutomationMethod.SCREENSHOT -> screenshot(request, startedAt)
        }
    }

    private fun status(request: AutomationRequest, startedAt: Long): AutomationResponse {
        val currentHost = host
        if (currentHost == null) {
            return baseResponse(
                request,
                startedAt,
                ok = true,
                summary = "ZYNTRA app process is running; Compose host is not attached (launch MainActivity first)."
            )
        }
        val read = readSnapshot(currentHost, includeElements = false, includeNotes = false, maxElements = 1)
        return baseResponse(
            request,
            startedAt,
            ok = true,
            summary = "ZYNTRA host attached; screen=${read.snapshot.screen}; revision=${read.snapshot.revision}",
            state = read.snapshot
        )
    }

    private fun inspect(request: AutomationRequest, startedAt: Long): AutomationResponse {
        val currentHost = host ?: throw appNotForeground()
        requireForeground(currentHost)
        val options = request.inspect
        val read = readSnapshot(
            currentHost,
            includeElements = options.includeElements,
            includeNotes = options.includeNotes,
            includeBounds = options.includeBounds,
            maxElements = AutomationLimits.clampElements(options.maxElements)
        )
        val elementSummary = if (options.includeElements) {
            "${read.snapshot.elementCount} elements${if (read.snapshot.truncated) " (truncated)" else ""}"
        } else {
            "elements omitted"
        }
        return baseResponse(
            request,
            startedAt,
            ok = true,
            summary = "screen=${read.snapshot.screen}; revision=${read.snapshot.revision}; " +
                "uiReady=${read.snapshot.uiReady}; $elementSummary; " +
                "selection=track ${read.snapshot.selection.trackIndex}/scene ${read.snapshot.selection.sceneIndex}",
            state = read.snapshot
        )
    }

    // ---------------------------------------------------------------------------------------
    // Batch execution
    // ---------------------------------------------------------------------------------------

    private suspend fun execute(request: AutomationRequest, startedAt: Long): AutomationResponse {
        val currentHost = host ?: throw appNotForeground()
        requireForeground(currentHost)
        val options = request.execute ?: throw AutomationFault(
            "invalid_request", "execute options are required for method=execute"
        )
        val results = ArrayList<ActionResult>(options.actions.size)
        var executed = 0
        var anyFailure = false
        var halted = false
        var haltReason: String? = null
        var screenChanged = false
        var previousScreen = currentHost.screen.value

        for ((index, action) in options.actions.withIndex()) {
            val actionStart = SystemClock.uptimeMillis()
            val before = readSnapshot(currentHost, includeElements = false, includeNotes = true, maxElements = 1)

            val precheck = checkAutomationExpectations(action, before.snapshot)
            if (precheck != null) {
                anyFailure = true
                results.add(
                    ActionResult(
                        index = index,
                        action = actionName(action),
                        ok = false,
                        summary = precheck.message,
                        durationMs = SystemClock.uptimeMillis() - actionStart,
                        screen = before.snapshot.screen,
                        revision = before.snapshot.revision,
                        error = precheck
                    )
                )
                if (options.stopOnFailure) break
                previousScreen = before.snapshot.screen
                continue
            }

            val outcome = try {
                executeAction(currentHost, action, request)
            } catch (fault: AutomationFault) {
                Outcome(ok = false, summary = fault.message, error = fault.toError(), screenshot = null)
            } catch (error: Exception) {
                Outcome(
                    ok = false,
                    summary = "Action failed: ${error.message ?: error.javaClass.simpleName}",
                    error = AutomationError(
                        code = "action_failed",
                        message = error.message ?: error.javaClass.simpleName
                    ),
                    screenshot = null
                )
            }

            executed++
            // Yield to the main looper so Compose can commit popups/dialogs/navigation before
            // the state is read. This is a bounded scheduling yield, not a blind sleep.
            delay(FRAME_YIELD_MS)
            val after = readSnapshot(currentHost, includeElements = false, includeNotes = true, maxElements = 1)
            val changed = before.snapshot.revision != after.snapshot.revision
            results.add(
                ActionResult(
                    index = index,
                    action = actionName(action),
                    ok = outcome.ok,
                    summary = outcome.summary,
                    durationMs = SystemClock.uptimeMillis() - actionStart,
                    screen = after.snapshot.screen,
                    revision = after.snapshot.revision,
                    stateChanged = changed,
                    error = outcome.error,
                    screenshot = outcome.screenshot
                )
            )

            if (!outcome.ok) {
                anyFailure = true
                if (options.stopOnFailure) break
            }

            if (after.snapshot.screen != previousScreen) {
                screenChanged = true
                // A wait/screenshot/back is itself a synchronization step. If it observed the
                // navigation, the next action may continue from the now-confirmed screen.
                val synchronizedHere = action is AutomationAction.WaitFor ||
                    action is AutomationAction.CaptureScreenshot ||
                    action is AutomationAction.Back
                val next = options.actions.getOrNull(index + 1)
                if (!synchronizedHere && next != null && !next.allowsScreenChange(after.snapshot.screen)) {
                    halted = true
                    haltReason = "Screen changed from ${previousScreen} to ${after.snapshot.screen}; " +
                        "remaining actions were not executed. Inspect before continuing."
                    break
                }
                previousScreen = after.snapshot.screen
            }
        }

        val includeElements = options.includeState || anyFailure || halted || screenChanged
        val final = readSnapshot(
            currentHost,
            includeElements = includeElements,
            includeNotes = true,
            maxElements = if (anyFailure) 50 else 60
        )
        val ok = !anyFailure
        val summary = buildString {
            append("${results.count { it.ok }}/${results.size} actions ok")
            append("; screen=${final.snapshot.screen}")
            append("; revision=${final.snapshot.revision}")
            if (halted) append("; halted: ${haltReason ?: "unexpected screen change"}")
            if (anyFailure) {
                results.firstOrNull { !it.ok }?.error?.let { append("; first error=${it.code}: ${it.message}") }
            }
        }
        return baseResponse(
            request,
            startedAt,
            ok = ok,
            summary = summary,
            state = final.snapshot,
            results = results,
            error = results.firstOrNull { !it.ok }?.error,
            halted = halted,
            haltedReason = haltReason,
            remainingActions = (options.actions.size - executed).coerceAtLeast(0)
        )
    }

    private suspend fun executeAction(
        currentHost: AutomationHost,
        action: AutomationAction,
        request: AutomationRequest
    ): Outcome {
        return when (action) {
            is AutomationAction.Tap -> {
                val read = readSnapshot(currentHost, includeElements = false, includeNotes = false, maxElements = 1)
                val entry = resolveSingle(read.index, action.id)
                if (isDestructiveAutomationId(action.id)) {
                    if (!action.confirm) {
                        throw AutomationFault(
                            "confirmation_required",
                            "Tap target '${action.id}' is destructive; set confirm=true"
                        )
                    }
                    if (request.idempotencyKey == null) {
                        throw AutomationFault(
                            "idempotency_key_required",
                            "Destructive UI taps require a request idempotencyKey"
                        )
                    }
                }
                if (!isEnabled(entry.node)) throw disabled(action.id)
                val semanticsAction = if (action.longPress) {
                    entry.node.config.getOrNull(SemanticsActions.OnLongClick)
                } else {
                    entry.node.config.getOrNull(SemanticsActions.OnClick)
                } ?: throw AutomationFault(
                    "action_not_supported",
                    "Element '${action.id}' does not support ${if (action.longPress) "long press" else "tap"}",
                    "Use inspect to read the element's actions list."
                )
                val invoked = semanticsAction.action?.invoke() ?: false
                if (!invoked) throw AutomationFault("action_failed", "Tap on '${action.id}' was rejected by the UI")
                Outcome(
                    ok = true,
                    summary = "Tapped ${action.id} (${read.index.toElement(entry).label ?: read.index.toElement(entry).kind})",
                    error = null,
                    screenshot = null
                )
            }

            is AutomationAction.SetText -> {
                if (action.text.length > AutomationLimits.MAX_TEXT_LENGTH) {
                    throw AutomationFault("invalid_argument", "Text exceeds ${AutomationLimits.MAX_TEXT_LENGTH} characters")
                }
                val read = readSnapshot(currentHost, includeElements = false, includeNotes = false, maxElements = 1)
                val entry = resolveSingle(read.index, action.id)
                if (!isEnabled(entry.node)) throw disabled(action.id)
                if (!setTextAction(entry.node, action.text, action.submit)) {
                    throw AutomationFault(
                        "not_a_text_field",
                        "Element '${action.id}' does not expose a Compose SetText semantics action",
                        "Use inspect to find an element with kind=textField."
                    )
                }
                Outcome(true, "Set text on ${action.id}", null, null)
            }

            is AutomationAction.SetProgress -> {
                val read = readSnapshot(currentHost, includeElements = false, includeNotes = false, maxElements = 1)
                val entry = resolveSingle(read.index, action.id)
                if (!isEnabled(entry.node)) throw disabled(action.id)
                val setter = entry.node.config.getOrNull(SemanticsActions.SetProgress) ?: throw AutomationFault(
                    "action_not_supported",
                    "Element '${action.id}' does not expose a Compose SetProgress semantics action",
                    "Use inspect to find an element with kind=slider or a knob that publishes progress."
                )
                val invoked = setter.action?.invoke(action.value) ?: false
                if (!invoked) throw AutomationFault("action_failed", "SetProgress on '${action.id}' was rejected by the UI")
                Outcome(true, "Set progress on ${action.id} to ${action.value}", null, null)
            }

            is AutomationAction.ScrollToIndex -> {
                val read = readSnapshot(currentHost, includeElements = false, includeNotes = false, maxElements = 1)
                val entry = resolveSingle(read.index, action.id)
                val scroller = entry.node.config.getOrNull(SemanticsActions.ScrollToIndex) ?: throw AutomationFault(
                    "action_not_supported",
                    "Element '${action.id}' does not expose ScrollToIndex"
                )
                val invoked = scroller.action?.invoke(action.index) ?: false
                if (!invoked) throw AutomationFault("action_failed", "ScrollToIndex on '${action.id}' was rejected")
                Outcome(true, "Scrolled ${action.id} to index ${action.index}", null, null)
            }

            is AutomationAction.Press -> {
                val read = readSnapshot(currentHost, includeElements = false, includeNotes = false, maxElements = 1)
                val entry = resolveSingle(read.index, action.id)
                if (!isEnabled(entry.node)) throw disabled(action.id)
                invokeCustomAction(entry.node, "Press", action.id)
                Outcome(true, "Pressed ${action.id}", null, null)
            }

            is AutomationAction.Release -> {
                val read = readSnapshot(currentHost, includeElements = false, includeNotes = false, maxElements = 1)
                val entry = resolveSingle(read.index, action.id)
                invokeCustomAction(entry.node, "Release", action.id)
                Outcome(true, "Released ${action.id}", null, null)
            }

            is AutomationAction.Hold -> {
                val read = readSnapshot(currentHost, includeElements = false, includeNotes = false, maxElements = 1)
                val entry = resolveSingle(read.index, action.id)
                if (!isEnabled(entry.node)) throw disabled(action.id)
                invokeCustomAction(entry.node, "Press", action.id)
                try {
                    delay(action.durationMs.coerceIn(0, AutomationLimits.MAX_HOLD_MS))
                } finally {
                    runCatching { invokeCustomAction(entry.node, "Release", action.id) }
                }
                Outcome(true, "Held ${action.id} for ${action.durationMs} ms", null, null)
            }

            is AutomationAction.Custom -> {
                val read = readSnapshot(currentHost, includeElements = false, includeNotes = false, maxElements = 1)
                val entry = resolveSingle(read.index, action.id)
                if (!isEnabled(entry.node)) throw disabled(action.id)
                invokeCustomAction(entry.node, action.label, action.id)
                Outcome(true, "Invoked custom action '${action.label}' on ${action.id}", null, null)
            }

            is AutomationAction.Scroll -> {
                val read = readSnapshot(currentHost, includeElements = false, includeNotes = false, maxElements = 1)
                val entry = if (action.id == null) {
                    read.index.firstScrollable() ?: throw AutomationFault(
                        "no_scrollable_container", "No scrollable element is visible"
                    )
                } else {
                    resolveSingle(read.index, action.id)
                }
                scrollBy(entry.node, action.direction, action.amount)
                Outcome(true, "Scrolled ${action.direction.name.lowercase()} on ${entry.id}", null, null)
            }

            is AutomationAction.ScrollTo -> {
                val target = action.id
                var found = false
                val steps = action.maxSteps.coerceIn(1, 30)
                for (step in 0 until steps) {
                    val read = readSnapshot(currentHost, includeElements = false, includeNotes = false, maxElements = 1)
                    val matches = read.index.matches(target)
                    if (matches.isNotEmpty() && isVisibleInRoot(read.index, matches.first().node)) {
                        found = true
                        break
                    }
                    val scrollable = read.index.firstScrollable() ?: throw AutomationFault(
                        "no_scrollable_container",
                        "Cannot scroll to '$target': no scrollable element is visible"
                    )
                    scrollBy(scrollable.node, action.direction, 0.75f)
                    delay(FRAME_YIELD_MS)
                    if (step == steps - 1) break
                }
                if (!found) {
                    throw AutomationFault(
                        "element_not_found",
                        "Element '$target' was not found after ${action.maxSteps} scroll steps",
                        "Increase maxSteps or inspect the screen for a different target."
                    )
                }
                Outcome(true, "Scrolled to $target", null, null)
            }

            is AutomationAction.Back -> {
                if (!currentHost.back()) {
                    throw AutomationFault("cannot_go_back", "The current screen has no back destination")
                }
                Outcome(true, "Pressed Back", null, null)
            }

            is AutomationAction.WaitFor -> {
                waitForCondition(currentHost, action.condition, AutomationLimits.clampWait(action.timeoutMs))
                Outcome(true, "Condition satisfied: ${conditionName(action.condition)}", null, null)
            }

            is AutomationAction.CaptureScreenshot -> {
                val activity = currentActivity() ?: throw appNotForeground()
                val shot = captureScreenshot(
                    activity,
                    ScreenshotOptions(
                        maxWidth = action.maxWidth.coerceIn(120, 2_000),
                        format = action.format,
                        quality = action.quality.coerceIn(30, 95)
                    ),
                    request.requestId
                )
                Outcome(true, "Captured screenshot ${shot.path}", null, shot)
            }

            is AutomationAction.Domain -> {
                val summary = executeDomain(currentHost, action, request)
                Outcome(true, summary, null, null)
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Domain operations (all route through StudioViewModel)
    // ---------------------------------------------------------------------------------------

    private suspend fun executeDomain(
        currentHost: AutomationHost,
        action: AutomationAction.Domain,
        request: AutomationRequest
    ): String {
        val vm = currentHost.viewModel
        val set = vm.currentSet.value
        val operation = action.operation

        return when (operation) {
            is DomainOperation.CreateProject -> {
                val name = operation.name.trim()
                if (name.isEmpty() || name.length > 80) {
                    throw AutomationFault("invalid_argument", "Project name must be 1..80 characters")
                }
                if (operation.bpm !in 40f..240f) {
                    throw AutomationFault("invalid_argument", "BPM must be between 40 and 240")
                }
                guardSideEffectStart(request, "project.create")
                val opened = kotlinx.coroutines.CompletableDeferred<Boolean>()
                vm.createNewSet(name, operation.bpm) { opened.complete(true) }
                val completed = withTimeoutOrNull(6_000) { opened.await() } ?: false
                if (!completed) throw AutomationFault("timeout", "Project creation did not complete in time")
                currentHost.navigateTo("session")
                "Created project '${vm.currentSet.value.name}' and opened the session"
            }

            is DomainOperation.OpenProject -> {
                val exists = vm.projects.value.any { it.id == operation.projectId }
                if (!exists) {
                    throw AutomationFault(
                        "element_not_found",
                        "Project '${operation.projectId}' is not in the library",
                        "Inspect the library or wait for the project list to load."
                    )
                }
                val opened = kotlinx.coroutines.CompletableDeferred<Boolean>()
                vm.openSet(operation.projectId) { opened.complete(true) }
                val completed = withTimeoutOrNull(6_000) { opened.await() } ?: false
                if (!completed) throw AutomationFault("timeout", "Project open did not complete in time")
                currentHost.navigateTo("session")
                "Opened project '${vm.currentSet.value.name}'"
            }

            DomainOperation.SaveProject -> {
                vm.saveCurrentSet()
                val saved = withTimeoutOrNull(6_000) {
                    vm.statusMessage.first { it?.startsWith("Saved") == true }
                }
                if (saved == null) throw AutomationFault("timeout", "Save did not report completion in time")
                saved
            }

            is DomainOperation.AddTrack -> {
                val type = parseTrackType(operation.trackType)
                if (set.tracks.size >= 8) {
                    throw AutomationFault("limit_reached", "ZYNTRA supports at most 8 tracks")
                }
                guardSideEffectStart(request, "track.add")
                vm.addTrack(type)
                val newIndex = vm.currentSet.value.tracks.lastIndex
                "Added ${type.label} track at index $newIndex"
            }

            is DomainOperation.SelectTrack -> {
                val index = resolveTrackIndex(set, operation.trackIndex, operation.trackId)
                vm.selectTrack(index)
                "Selected track $index ('${set.tracks[index].name}')"
            }

            is DomainOperation.SetTrackVolume -> {
                val index = requireTrack(set, operation.trackIndex)
                if (operation.volume !in 0f..1.25f) {
                    throw AutomationFault("invalid_argument", "Volume must be between 0 and 1.25")
                }
                vm.setTrackVolume(index, operation.volume)
                "Set track $index volume to ${vm.currentSet.value.tracks[index].volume}"
            }

            is DomainOperation.SetTrackPan -> {
                val index = requireTrack(set, operation.trackIndex)
                if (operation.pan !in -1f..1f) {
                    throw AutomationFault("invalid_argument", "Pan must be between -1 and 1")
                }
                vm.setTrackPan(index, operation.pan)
                "Set track $index pan to ${vm.currentSet.value.tracks[index].pan}"
            }

            is DomainOperation.SetTrackMuted -> {
                val index = requireTrack(set, operation.trackIndex)
                val current = vm.currentSet.value.tracks[index].muted
                if (current != operation.muted) vm.toggleTrackMute(index)
                "Track $index muted=${vm.currentSet.value.tracks[index].muted}"
            }

            is DomainOperation.SetTrackSoloed -> {
                val index = requireTrack(set, operation.trackIndex)
                val current = vm.currentSet.value.tracks[index].soloed
                if (current != operation.soloed) vm.toggleTrackSolo(index)
                "Track $index soloed=${vm.currentSet.value.tracks[index].soloed}"
            }

            is DomainOperation.SelectScene -> {
                requireScene(operation.sceneIndex)
                vm.selectScene(operation.sceneIndex)
                "Selected scene ${operation.sceneIndex + 1}"
            }

            is DomainOperation.LaunchScene -> {
                requireScene(operation.sceneIndex)
                vm.launchScene(operation.sceneIndex)
                "Launched scene ${operation.sceneIndex + 1}"
            }

            is DomainOperation.SelectClip -> {
                requireTrack(set, operation.trackIndex)
                requireScene(operation.sceneIndex)
                val clip = set.tracks[operation.trackIndex].clips[operation.sceneIndex]
                if (clip == null && !operation.createIfMissing) {
                    throw AutomationFault(
                        "element_not_found",
                        "Track ${operation.trackIndex} has no clip in scene ${operation.sceneIndex + 1}",
                        "Use createIfMissing=true or create a clip through the UI."
                    )
                }
                if (clip == null) {
                    vm.createOrOpenClip(operation.trackIndex, operation.sceneIndex)
                } else {
                    vm.selectTrack(operation.trackIndex)
                    vm.selectScene(operation.sceneIndex)
                }
                "Selected clip at track ${operation.trackIndex}, scene ${operation.sceneIndex + 1}"
            }

            is DomainOperation.LaunchClip -> {
                requireTrack(set, operation.trackIndex)
                requireScene(operation.sceneIndex)
                if (set.tracks[operation.trackIndex].clips[operation.sceneIndex] == null) {
                    throw AutomationFault("element_not_found", "Cannot launch an empty clip slot")
                }
                vm.launchClip(operation.trackIndex, operation.sceneIndex)
                "Launched clip at track ${operation.trackIndex}, scene ${operation.sceneIndex + 1}"
            }

            is DomainOperation.OpenPianoRoll -> {
                requireTrack(set, operation.trackIndex)
                requireScene(operation.sceneIndex)
                if (set.tracks[operation.trackIndex].clips[operation.sceneIndex] == null) {
                    throw AutomationFault(
                        "element_not_found",
                        "Cannot open the piano roll for an empty clip slot",
                        "Create or select a clip first."
                    )
                }
                vm.selectTrack(operation.trackIndex)
                vm.selectScene(operation.sceneIndex)
                currentHost.navigateTo("piano_roll")
                "Opened piano roll for track ${operation.trackIndex}, scene ${operation.sceneIndex + 1}"
            }

            is DomainOperation.OpenInstrument -> {
                val index = requireTrack(set, operation.trackIndex)
                vm.selectTrack(index)
                currentHost.navigateTo("instrument")
                "Opened instrument for track $index ('${set.tracks[index].name}')"
            }

            is DomainOperation.PianoNoteSelect -> {
                val session = requirePianoSession(currentHost, set)
                ensureNoteExists(vm, session, operation.noteId)
                session.selectNotes(setOf(operation.noteId))
                if (operation.noteId !in session.selectedNoteIds()) {
                    throw AutomationFault("action_failed", "Piano roll did not apply the note selection")
                }
                "Selected piano note ${operation.noteId}"
            }

            is DomainOperation.PianoNoteCreate -> {
                val session = requirePianoSession(currentHost, set)
                validateNote(operation.note, operation.startBeat, operation.durationBeats, operation.velocity)
                validateNoteForTrack(set, session, operation.note)
                val totalBeats = totalBeatsFor(set, session)
                if (operation.startBeat >= totalBeats) {
                    throw AutomationFault("invalid_argument", "startBeat must be inside the clip (${totalBeats} beats)")
                }
                val safeDur = operation.durationBeats.coerceAtMost((totalBeats - operation.startBeat).coerceAtLeast(0.125f))
                guardSideEffectStart(request, "piano.note.create")
                val note = MidiNoteModel(
                    id = UUID.randomUUID().toString(),
                    note = operation.note,
                    startBeat = operation.startBeat,
                    durationBeats = safeDur,
                    velocity = operation.velocity
                )
                session.createNote(note)
                if (pianoClipNotes(vm, session).none { it.id == note.id }) {
                    throw AutomationFault("action_failed", "Piano roll did not create the note")
                }
                "Created piano note ${note.id} (pitch=${note.note}, beat=${note.startBeat})"
            }

            is DomainOperation.PianoNoteUpdate -> {
                val session = requirePianoSession(currentHost, set)
                ensureNoteExists(vm, session, operation.noteId)
                operation.note?.let {
                    if (it !in 0..127) throw AutomationFault("invalid_argument", "note must be 0..127")
                    validateNoteForTrack(set, session, it)
                }
                operation.startBeat?.let { if (it < 0f) throw AutomationFault("invalid_argument", "startBeat must be >= 0") }
                operation.durationBeats?.let { if (it <= 0f) throw AutomationFault("invalid_argument", "durationBeats must be > 0") }
                operation.velocity?.let { if (it !in 0.01f..1f) throw AutomationFault("invalid_argument", "velocity must be 0.01..1") }
                val totalBeats = totalBeatsFor(set, session)
                session.updateNotes(setOf(operation.noteId)) { note ->
                    note.copy(
                        note = operation.note ?: note.note,
                        startBeat = (operation.startBeat ?: note.startBeat).coerceIn(0f, (totalBeats - 0.05f).coerceAtLeast(0f)),
                        durationBeats = (operation.durationBeats ?: note.durationBeats)
                            .coerceIn(0.125f, (totalBeats - (operation.startBeat ?: note.startBeat)).coerceAtLeast(0.125f)),
                        velocity = (operation.velocity ?: note.velocity).coerceIn(0.01f, 1f)
                    )
                }
                if (pianoClipNotes(vm, session).none { it.id == operation.noteId }) {
                    throw AutomationFault("action_failed", "Piano roll did not update the note")
                }
                "Updated piano note ${operation.noteId}"
            }

            is DomainOperation.PianoNoteDelete -> {
                if (!action.confirm) {
                    throw AutomationFault("confirmation_required", "Piano note deletion requires confirm=true")
                }
                if (request.idempotencyKey == null) {
                    throw AutomationFault("idempotency_key_required", "Destructive operations require an idempotencyKey")
                }
                val session = requirePianoSession(currentHost, set)
                val ids = operation.noteIds.toSet()
                if (ids.isEmpty()) throw AutomationFault("invalid_argument", "noteIds must not be empty")
                ids.forEach { ensureNoteExists(vm, session, it) }
                guardSideEffectStart(request, "piano.note.delete")
                session.deleteNotes(ids)
                val remaining = pianoClipNotes(vm, session).count { it.id in ids }
                if (remaining != 0) throw AutomationFault("action_failed", "$remaining notes were not deleted")
                "Deleted ${ids.size} piano note(s)"
            }

            is DomainOperation.SetBpm -> {
                if (operation.bpm !in 40f..240f) {
                    throw AutomationFault("invalid_argument", "BPM must be between 40 and 240")
                }
                vm.setBpm(operation.bpm)
                "Set BPM to ${vm.currentSet.value.bpm}"
            }

            is DomainOperation.SetSynthParam -> {
                val index = requireTrack(set, operation.trackIndex)
                if (set.tracks[index].type != TrackType.SUBTRACTIVE_SYNTH) {
                    throw AutomationFault("wrong_track_type", "Track $index is not a subtractive synth")
                }
                val value = operation.value.coerceIn(0f, 1f)
                vm.updateSynthParams(index) { applySynthParam(it, operation.param, value) }
                "Set synth ${operation.param.name} on track $index to $value"
            }

            is DomainOperation.SetSamplerParam -> {
                val index = requireTrack(set, operation.trackIndex)
                if (set.tracks[index].type != TrackType.MELODIC_SAMPLER) {
                    throw AutomationFault("wrong_track_type", "Track $index is not a melodic sampler")
                }
                vm.updateSamplerParams(index) { applySamplerParam(it, operation.param, operation.value) }
                "Set sampler ${operation.param.name} on track $index"
            }

            is DomainOperation.SetEffectBypassed -> {
                val effect = resolveEffect(set, operation.scope, operation.trackIndex, operation.padIndex, operation.slot)
                val updated = effect.copy(bypassed = operation.bypassed)
                applyEffectUpdate(vm, operation.scope, operation.trackIndex, operation.padIndex, operation.slot, updated)
                "Effect ${operation.scope}:${operation.slot} bypassed=${operation.bypassed}"
            }

            is DomainOperation.SetEffectParam -> {
                val effect = resolveEffect(set, operation.scope, operation.trackIndex, operation.padIndex, operation.slot)
                if (operation.paramIndex !in effect.params.indices) {
                    throw AutomationFault("invalid_argument", "paramIndex is outside this effect's parameter list")
                }
                if (operation.value !in 0f..1f) {
                    throw AutomationFault("invalid_argument", "Effect parameter values are normalized 0..1")
                }
                val params = effect.params.toMutableList().also { it[operation.paramIndex] = operation.value }
                val updated = effect.copy(params = params)
                applyEffectUpdate(vm, operation.scope, operation.trackIndex, operation.padIndex, operation.slot, updated)
                "Effect ${operation.scope}:${operation.slot} param ${operation.paramIndex}=${operation.value}"
            }

            is DomainOperation.ExportWavDownloads -> {
                if (request.idempotencyKey == null) {
                    throw AutomationFault(
                        "idempotency_key_required",
                        "WAV export creates a file and requires an idempotencyKey to prevent duplicate exports"
                    )
                }
                requireScene(operation.sceneIndex)
                if (operation.scopeMode !in 0..2) throw AutomationFault("invalid_argument", "scopeMode must be 0..2")
                if (operation.scopeMode == 2) requireTrack(set, operation.trackIndex)
                if (operation.bars !in 1..16) throw AutomationFault("invalid_argument", "bars must be 1..16")
                if (operation.bitDepth !in listOf(16, 24, 32)) {
                    throw AutomationFault("invalid_argument", "bitDepth must be 16, 24, or 32")
                }
                if (operation.sampleRate !in listOf(44_100, 48_000)) {
                    throw AutomationFault("invalid_argument", "sampleRate must be 44100 or 48000")
                }
                guardSideEffectStart(request, "project.exportWav")
                val previousResult = vm.lastExportResult.value
                vm.exportWavToDownloads(
                    bitDepth = operation.bitDepth,
                    sampleRate = operation.sampleRate,
                    scopeMode = operation.scopeMode,
                    sceneIndex = operation.sceneIndex,
                    trackIndex = operation.trackIndex,
                    bars = operation.bars
                )
                awaitExportStarted(vm, previousResult)
                "Started WAV export (scope=${operation.scopeMode}, bars=${operation.bars}); use waitFor exportComplete"
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Snapshot construction
    // ---------------------------------------------------------------------------------------

    private data class SnapshotRead(val snapshot: UiSnapshot, val index: SemanticsIndex)

    private fun readSnapshot(
        currentHost: AutomationHost,
        includeElements: Boolean,
        includeNotes: Boolean = true,
        includeBounds: Boolean = false,
        maxElements: Int = 60
    ): SnapshotRead {
        val vm = currentHost.viewModel
        val set = vm.currentSet.value
        val activity = currentHost.activity
        val roots = SemanticsInspector.readRoots(activity)
        val focusScreenId = "screen.${currentHost.screen.value}".takeIf { currentHost.screen.value != "unknown" }
        val index = SemanticsIndex(roots, includeBounds, focusScreenId)
        val telemetry = vm.telemetry.value
        val piano = currentHost.pianoRoll
        val selectedTrack = vm.selectedTrackIndex.value.coerceIn(0, (set.tracks.size - 1).coerceAtLeast(0))
        val selectedScene = vm.selectedSceneIndex.value.coerceIn(0, 7)
        val selectedClip = set.tracks.getOrNull(selectedTrack)?.clips?.get(selectedScene)
        val selectedNoteIds = piano?.selectedNoteIds()?.sorted() ?: emptyList()

        val fingerprint = buildString {
            append(currentHost.screen.value)
            append('|').append(set.id)
            append('|').append(set.modifiedAt)
            append('|').append(set.tracks.size)
            append('|').append(set.scenes.size)
            append('|').append(selectedTrack)
            append('|').append(selectedScene)
            append('|').append(vm.selectedPadIndex.value)
            append('|').append(telemetry.isPlaying)
            append('|').append(telemetry.activeClips)
            append('|').append(telemetry.queuedClips)
            append('|').append(vm.exportProgress.value)
            append('|').append(vm.isResampling.value)
            append('|').append(piano?.clipId)
            append('|').append(selectedNoteIds)
            append('|').append(piano?.notes()?.joinToString(",") { "${it.id}@${it.note}:${it.startBeat}:${it.durationBeats}:${it.velocity}" })
            append('|')
            index.all().forEach {
                append(it.id)
                append(':').append(isEnabled(it.node))
                append(':').append(it.node.config.getOrNull(SemanticsProperties.Selected))
                append(';')
            }
        }
        if (fingerprint != lastFingerprint) {
            revisionCounter += 1
            lastFingerprint = fingerprint
        }
        val revision = revisionCounter

        val elementsResult = if (includeElements) index.elements(maxElements) else null
        val sessionContext = if (currentHost.screen.value in setOf("session", "instrument", "piano_roll")) {
            SessionView(
                selectedTrackIndex = selectedTrack,
                selectedSceneIndex = selectedScene,
                selectedPadIndex = vm.selectedPadIndex.value,
                scenes = set.scenes.mapIndexed { i, scene ->
                    SceneSummary(
                        index = i,
                        id = scene.id,
                        name = scene.name,
                        active = telemetry.isPlaying && telemetry.activeClips.any { it == i }
                    )
                },
                tracks = set.tracks.mapIndexed { i, track ->
                    trackSummary(track, i, telemetry)
                }
            )
        } else null

        val editorContext = when (currentHost.screen.value) {
            "instrument" -> set.tracks.getOrNull(selectedTrack)?.let { track ->
                EditorView(
                    kind = "instrument",
                    track = trackSummary(track, selectedTrack, telemetry),
                    effects = track.effects.mapIndexed { i, fx -> effectSummary(i, fx) },
                    synthPreset = track.presetName.takeIf { track.type == TrackType.SUBTRACTIVE_SYNTH },
                    samplerSampleName = track.samplerParams.sampleName.takeIf { track.type == TrackType.MELODIC_SAMPLER }
                )
            }
            "piano_roll" -> set.tracks.getOrNull(selectedTrack)?.let { track ->
                val clip = track.clips[selectedScene] ?: com.example.core.project.ClipModel(
                    name = "${track.name} ${selectedScene + 1}",
                    colorIndex = track.colorIndex,
                    lengthBars = 1
                )
                val notes = track.clips[selectedScene]?.notes ?: piano?.notes().orEmpty()
                val noteLimit = AutomationLimits.MAX_NOTES
                EditorView(
                    kind = "piano_roll",
                    track = trackSummary(track, selectedTrack, telemetry),
                    effects = emptyList(),
                    pianoRoll = PianoRollView(
                        trackIndex = selectedTrack,
                        sceneIndex = selectedScene,
                        clipId = clip.id,
                        clipName = clip.name,
                        lengthBars = clip.lengthBars,
                        loopEnabled = clip.loopEnabled,
                        loopStartBeat = clip.effectiveLoopStart(set.timeSigNum),
                        loopEndBeat = clip.effectiveLoopEnd(set.timeSigNum),
                        totalBeats = clip.totalBeats(set.timeSigNum),
                        gridResolution = "unknown",
                        selectedNoteIds = selectedNoteIds,
                        notes = if (includeNotes) {
                            notes.take(noteLimit).map {
                                PianoNoteView(it.id, it.note, it.startBeat, it.durationBeats, it.velocity, it.id in selectedNoteIds)
                            }
                        } else emptyList(),
                        noteCount = notes.size,
                        notesTruncated = notes.size > noteLimit
                    )
                )
            }
            else -> null
        }

        val loading = LoadingView(
            isExporting = vm.exportProgress.value != null,
            exportProgress = vm.exportProgress.value,
            isResampling = vm.isResampling.value,
            statusMessage = vm.statusMessage.value,
            missingSamples = vm.missingSamples.value
        )

        val snapshot = UiSnapshot(
            screen = currentHost.screen.value,
            revision = revision,
            capturedAtMs = System.currentTimeMillis(),
            project = ProjectView(
                id = set.id,
                name = set.name,
                bpm = set.bpm,
                timeSigNum = set.timeSigNum,
                timeSigDen = set.timeSigDen,
                rootNote = set.rootNote,
                scale = set.scaleType.displayName,
                trackCount = set.tracks.size,
                sceneCount = set.scenes.size,
                isDemo = set.isDemo,
                modifiedAt = set.modifiedAt,
                canUndo = vm.canUndo.value,
                canRedo = vm.canRedo.value,
                missingSampleCount = vm.missingSamples.value.size
            ),
            library = if (currentHost.screen.value == "library") {
                val allProjects = vm.projects.value
                LibraryView(
                    projects = allProjects.take(50).map {
                        ProjectSummary(it.id, it.name, it.bpm, it.keyLabel, it.trackCount, it.isDemo, it.modifiedAt)
                    },
                    projectCount = allProjects.size,
                    projectsTruncated = allProjects.size > 50
                )
            } else null,
            session = sessionContext,
            editor = editorContext,
            selection = SelectionView(
                trackIndex = selectedTrack,
                trackId = set.tracks.getOrNull(selectedTrack)?.id,
                sceneIndex = selectedScene,
                clipId = selectedClip?.id,
                padIndex = vm.selectedPadIndex.value,
                noteIds = selectedNoteIds
            ),
            transport = TransportView(
                isPlaying = telemetry.isPlaying,
                bar = telemetry.bar,
                beat = telemetry.beat,
                activeClips = telemetry.activeClips,
                queuedClips = telemetry.queuedClips
            ),
            loading = loading,
            elements = elementsResult?.first,
            elementCount = elementsResult?.second ?: index.elements(0).second,
            truncated = elementsResult?.third ?: false,
            semanticsAvailable = index.isAvailable,
            uiReady = index.all().isNotEmpty()
        )
        return SnapshotRead(snapshot, index)
    }

    private fun trackSummary(
        track: TrackModel,
        index: Int,
        telemetry: com.example.core.audio.TransportTelemetryState
    ): TrackSummary = TrackSummary(
        id = track.id,
        index = index,
        name = track.name,
        type = track.type.name,
        presetName = track.presetName,
        volume = track.volume,
        pan = track.pan,
        muted = track.muted,
        soloed = track.soloed,
        clipScenes = track.clips.keys.sorted(),
        activeClip = telemetry.activeClips.getOrElse(index) { -1 }.takeIf { it >= 0 },
        queuedClip = telemetry.queuedClips.getOrElse(index) { -1 }.takeIf { it >= 0 },
        effectCount = track.effects.size
    )

    private fun effectSummary(slot: Int, fx: EffectModel): EffectSummary =
        EffectSummary(slot, fx.type.displayName, fx.bypassed, fx.wetDry, fx.params)

    // ---------------------------------------------------------------------------------------
    // Conditions and expectations
    // ---------------------------------------------------------------------------------------

    private suspend fun waitForCondition(
        currentHost: AutomationHost,
        condition: UiCondition,
        timeoutMs: Long
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            val read = readSnapshot(currentHost, includeElements = false, includeNotes = true, maxElements = 1)
            if (evaluateCondition(currentHost, condition, read)) return
            if (SystemClock.uptimeMillis() >= deadline) {
                throw AutomationFault(
                    "timeout",
                    "Condition '${conditionName(condition)}' was not met within $timeoutMs ms",
                    "Inspect the screen; the current screen is '${read.snapshot.screen}'."
                )
            }
            // Bounded polling interval: we always re-evaluate the real condition and stop at
            // the deadline. A frame clock is not reliably available to a Binder RPC caller.
            delay(FRAME_YIELD_MS)
        }
    }

    private fun evaluateCondition(
        currentHost: AutomationHost,
        condition: UiCondition,
        read: SnapshotRead
    ): Boolean {
        val vm = currentHost.viewModel
        val snapshot = read.snapshot
        return when (condition) {
            is UiCondition.ScreenIs -> {
                if (snapshot.screen != condition.screen) {
                    false
                } else {
                    // The Navigation route can change one frame before the outgoing screen is
                    // removed and the incoming screen is composed. Wait for its root marker too.
                    val marker = "screen.${condition.screen}"
                    snapshot.screen == "unknown" || read.index.matchesAnywhere(marker).isNotEmpty()
                }
            }
            is UiCondition.ElementExists -> read.index.matches(condition.id).isNotEmpty()
            is UiCondition.ElementAbsent -> read.index.matches(condition.id).isEmpty()
            is UiCondition.ElementEnabled -> read.index.matches(condition.id).any { isEnabled(it.node) == condition.enabled }
            is UiCondition.ElementSelected ->
                read.index.matches(condition.id).any {
                    it.node.config.getOrNull(SemanticsProperties.Selected) == condition.selected
                }
            is UiCondition.ProjectExists -> vm.projects.value.any {
                (condition.projectId == null || it.id == condition.projectId) &&
                    (condition.name == null || it.name == condition.name)
            }
            is UiCondition.TransportPlaying -> vm.telemetry.value.isPlaying == condition.playing
            is UiCondition.SelectedTrack -> {
                val index = condition.index
                val id = condition.trackId
                (index == null || vm.selectedTrackIndex.value == index) &&
                    (id == null || vm.currentSet.value.tracks.getOrNull(vm.selectedTrackIndex.value)?.id == id)
            }
            is UiCondition.SelectedClip ->
                vm.selectedTrackIndex.value == condition.trackIndex &&
                    vm.selectedSceneIndex.value == condition.sceneIndex &&
                    vm.currentSet.value.tracks.getOrNull(condition.trackIndex)?.clips?.get(condition.sceneIndex) != null
            is UiCondition.ActiveClip ->
                vm.telemetry.value.isPlaying &&
                    vm.telemetry.value.activeClips.getOrElse(condition.trackIndex) { -1 } == condition.sceneIndex
            is UiCondition.SelectedPianoNote ->
                currentHost.pianoRoll?.selectedNoteIds()?.contains(condition.noteId) == true
            UiCondition.ExportComplete ->
                vm.lastExportResult.value != null && vm.exportProgress.value == null
            UiCondition.LoadingComplete ->
                vm.exportProgress.value == null && !vm.isResampling.value
            is UiCondition.RevisionChanged -> snapshot.revision != condition.sinceRevision
        }
    }

    // ---------------------------------------------------------------------------------------
    // Screenshots
    // ---------------------------------------------------------------------------------------

    private suspend fun screenshot(request: AutomationRequest, startedAt: Long): AutomationResponse {
        val activity = currentActivity() ?: throw appNotForeground()
        if (!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) throw appNotForeground()
        val options = request.screenshot ?: ScreenshotOptions()
        val shot = captureScreenshot(activity, options, request.requestId)
        val state = host?.let {
            readSnapshot(it, includeElements = false, includeNotes = false, maxElements = 1).snapshot
        }
        return baseResponse(
            request,
            startedAt,
            ok = true,
            summary = "Screenshot saved to ${shot.path} (${shot.width}x${shot.height}, ${shot.sizeBytes} bytes)",
            state = state,
            screenshot = shot
        )
    }

    private suspend fun captureScreenshot(
        activity: ComponentActivity,
        options: ScreenshotOptions,
        requestId: String
    ): ScreenshotResult {
        val decor = activity.window?.decorView ?: throw AutomationFault("ui_not_ready", "Activity window is unavailable")
        val width = decor.width
        val height = decor.height
        if (width <= 0 || height <= 0) throw AutomationFault("ui_not_ready", "Activity has no laid-out window yet")

        val scale = min(1f, options.maxWidth.coerceIn(120, 2_000).toFloat() / width.toFloat())
        val outWidth = max(1, (width * scale).roundToInt())
        val outHeight = max(1, (height * scale).roundToInt())
        val full = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val copied = copyWindow(activity, full)
        if (!copied) {
            full.eraseColor(android.graphics.Color.BLACK)
            decor.draw(Canvas(full))
        }
        val scaled = if (outWidth != width || outHeight != height) {
            Bitmap.createScaledBitmap(full, outWidth, outHeight, true)
        } else full

        val dir = app.getExternalFilesDir("automation") ?: File(app.cacheDir, "automation")
        dir.mkdirs()
        val extension = if (options.format == ScreenshotFormat.PNG) "png" else "jpg"
        val safeId = requestId.ifBlank { UUID.randomUUID().toString() }.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val file = File(dir, "screenshot_${safeId}.$extension")
        val format = if (options.format == ScreenshotFormat.PNG) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        val quality = options.quality.coerceIn(30, 95)
        withContext(Dispatchers.IO) {
            file.outputStream().use { out ->
                if (!scaled.compress(format, quality, out)) {
                    throw AutomationFault("screenshot_failed", "Bitmap compression failed")
                }
            }
        }
        if (scaled !== full) scaled.recycle()
        full.recycle()
        return ScreenshotResult(
            path = file.absolutePath,
            mimeType = if (options.format == ScreenshotFormat.PNG) "image/png" else "image/jpeg",
            width = outWidth,
            height = outHeight,
            sizeBytes = file.length()
        )
    }

    private suspend fun copyWindow(activity: ComponentActivity, bitmap: Bitmap): Boolean {
        return suspendCancellableCoroutine { continuation ->
            runCatching {
                PixelCopy.request(
                    activity.window,
                    bitmap,
                    { result ->
                        if (continuation.isActive) continuation.resume(result == PixelCopy.SUCCESS)
                    },
                    Handler(Looper.getMainLooper())
                )
            }.onFailure {
                if (continuation.isActive) continuation.resume(false)
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Response file exchange (used by the debug ContentProvider)
    // ---------------------------------------------------------------------------------------

    fun writeResponseFile(response: AutomationResponse): File {
        val dir = app.getExternalFilesDir("automation") ?: File(app.cacheDir, "automation")
        dir.mkdirs()
        val safeId = response.requestId.ifBlank { UUID.randomUUID().toString() }
            .replace(Regex("[^A-Za-z0-9_-]"), "_")
        val file = File(dir, "response_$safeId.json")
        file.writeText(AutomationJson.encodeToString(response))
        val stale = dir.listFiles { f -> f.name.startsWith("response_") }
            ?.sortedByDescending { it.lastModified() }
            ?.drop(40)
            .orEmpty()
        stale.forEach { it.delete() }
        return file
    }

    // ---------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------

    private fun currentActivity(): ComponentActivity? {
        host?.activity?.takeIf { !it.isFinishing && !it.isDestroyed }?.let { return it }
        return foregroundActivity as? ComponentActivity
    }

    private fun requireForeground(currentHost: AutomationHost) {
        if (!currentHost.activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            throw appNotForeground()
        }
    }

    private fun appNotForeground() = AutomationFault(
        "app_not_foreground",
        "ZYNTRA is not in the foreground or its Compose host is not attached",
        "Launch the app and wait for the library screen, then inspect."
    )

    private fun resolveSingle(index: SemanticsIndex, id: String): IndexedSemanticsNode {
        val matches = index.matches(id)
        if (matches.isEmpty()) {
            throw AutomationFault(
                "element_not_found",
                "No visible UI element has id '$id'",
                "Call inspect. Do not fall back to screenshot coordinates unless the target is genuinely visual.",
                candidates = index.active().mapNotNull { it.id }.distinct().take(12)
            )
        }
        if (matches.size > 1) {
            throw AutomationFault(
                "element_ambiguous",
                "${matches.size} visible elements share id '$id'",
                "Use a more specific automation id; ZYNTRA will not guess.",
                candidates = matches.mapNotNull { labelOf(it.node) }.take(8)
            )
        }
        return matches.single()
    }

    private fun disabled(id: String) = AutomationFault(
        "element_disabled",
        "Element '$id' is disabled",
        "Wait for the required state or choose an enabled element."
    )

    private fun isVisibleInRoot(index: SemanticsIndex, node: SemanticsNode): Boolean {
        val root = index.rootBounds ?: return true
        val b = node.boundsInRoot
        return b.width > 0f && b.height > 0f &&
            b.right > root.left && b.left < root.right &&
            b.bottom > root.top && b.top < root.bottom
    }

    private fun invokeCustomAction(node: SemanticsNode, label: String, id: String) {
        val actions = node.config.getOrNull(SemanticsActions.CustomActions).orEmpty()
        val custom = actions.firstOrNull { it.label.equals(label, ignoreCase = true) }
            ?: throw AutomationFault(
                "action_not_supported",
                "Element '$id' has no '$label' custom accessibility action",
                "Inspect the element's actions; pads expose Press/Release."
            )
        val invoked = custom.action.invoke()
        if (!invoked) throw AutomationFault("action_failed", "$label on '$id' was rejected by the UI")
    }

    private fun scrollBy(node: SemanticsNode, direction: ScrollDirection, amount: Float) {
        val action = node.config.getOrNull(SemanticsActions.ScrollBy) ?: throw AutomationFault(
            "not_scrollable", "Element is not scrollable"
        )
        val fraction = amount.coerceIn(0.05f, 1f)
        val bounds = node.boundsInRoot
        val dx = when (direction) {
            ScrollDirection.LEFT -> -bounds.width * fraction
            ScrollDirection.RIGHT -> bounds.width * fraction
            else -> 0f
        }
        val dy = when (direction) {
            ScrollDirection.UP -> -bounds.height * fraction
            ScrollDirection.DOWN -> bounds.height * fraction
            else -> 0f
        }
        val invoked = action.action?.invoke(dx, dy) ?: false
        if (!invoked) throw AutomationFault("action_failed", "Scroll action was rejected by the UI")
    }


    private fun baseResponse(
        request: AutomationRequest,
        startedAt: Long,
        ok: Boolean,
        summary: String,
        state: UiSnapshot? = null,
        results: List<ActionResult> = emptyList(),
        screenshot: ScreenshotResult? = null,
        error: AutomationError? = null,
        halted: Boolean = false,
        haltedReason: String? = null,
        remainingActions: Int = 0
    ): AutomationResponse = AutomationResponse(
        requestId = request.requestId,
        method = request.method,
        ok = ok,
        summary = summary,
        durationMs = SystemClock.uptimeMillis() - startedAt,
        screen = state?.screen ?: host?.screen?.value,
        revision = state?.revision,
        state = state,
        results = results,
        screenshot = screenshot,
        error = error,
        halted = halted,
        haltedReason = haltedReason,
        remainingActions = remainingActions
    )

    /**
     * If a request times out after starting a side effect, a retry with the same key must not
     * silently perform the side effect again. The caller is told to inspect instead.
     */
    private fun guardSideEffectStart(request: AutomationRequest, operation: String) {
        val key = request.idempotencyKey ?: return
        val now = SystemClock.uptimeMillis()
        startedOperations.entries.removeAll { now - it.value > AutomationLimits.IDEMPOTENCY_TTL_MS }
        val operationKey = "${key}:$operation"
        if (startedOperations.containsKey(operationKey)) {
            throw AutomationFault(
                "operation_already_started",
                "Idempotency key already started '$operation'; inspect before retrying",
                "A previous attempt may have succeeded or may still be running. Do not blindly retry."
            )
        }
        startedOperations[operationKey] = now
    }

    private fun cacheKey(request: AutomationRequest): String? {
        val id = request.idempotencyKey ?: return null
        val payloadHash = request.copy(requestId = "", timeoutMs = 0).hashCode()
        return "$id:$payloadHash"
    }

    private fun remember(key: String, response: AutomationResponse) {
        val now = SystemClock.uptimeMillis()
        idempotencyCache.entries.removeAll { now - it.value.createdAtMs > AutomationLimits.IDEMPOTENCY_TTL_MS }
        idempotencyCache[key] = CachedResponse(now, response)
        while (idempotencyCache.size > AutomationLimits.IDEMPOTENCY_CACHE_SIZE) {
            val oldest = idempotencyCache.entries.minByOrNull { it.value.createdAtMs } ?: break
            idempotencyCache.remove(oldest.key)
        }
    }

    private fun replay(key: String): AutomationResponse? {
        val entry = idempotencyCache[key] ?: return null
        val age = SystemClock.uptimeMillis() - entry.createdAtMs
        if (age > AutomationLimits.IDEMPOTENCY_TTL_MS) {
            idempotencyCache.remove(key)
            return null
        }
        return entry.response.copy(replayed = true, durationMs = entry.response.durationMs)
    }

    private fun actionName(action: AutomationAction): String = when (action) {
        is AutomationAction.Tap -> if (action.longPress) "longPress" else "tap"
        is AutomationAction.SetText -> "setText"
        is AutomationAction.SetProgress -> "setProgress"
        is AutomationAction.ScrollToIndex -> "scrollToIndex"
        is AutomationAction.Press -> "press"
        is AutomationAction.Release -> "release"
        is AutomationAction.Hold -> "hold"
        is AutomationAction.Custom -> "custom:${action.label}"
        is AutomationAction.Scroll -> "scroll"
        is AutomationAction.ScrollTo -> "scrollTo"
        is AutomationAction.Back -> "back"
        is AutomationAction.WaitFor -> "waitFor"
        is AutomationAction.CaptureScreenshot -> "screenshot"
        is AutomationAction.Domain -> "domain:${domainName(action.operation)}"
    }

    private fun domainName(op: DomainOperation): String = when (op) {
        is DomainOperation.CreateProject -> "project.create"
        is DomainOperation.OpenProject -> "project.open"
        DomainOperation.SaveProject -> "project.save"
        is DomainOperation.AddTrack -> "track.add"
        is DomainOperation.SelectTrack -> "track.select"
        is DomainOperation.SetTrackVolume -> "track.volume"
        is DomainOperation.SetTrackPan -> "track.pan"
        is DomainOperation.SetTrackMuted -> "track.mute"
        is DomainOperation.SetTrackSoloed -> "track.solo"
        is DomainOperation.SelectScene -> "scene.select"
        is DomainOperation.LaunchScene -> "scene.launch"
        is DomainOperation.SelectClip -> "clip.select"
        is DomainOperation.LaunchClip -> "clip.launch"
        is DomainOperation.OpenPianoRoll -> "clip.openPianoRoll"
        is DomainOperation.OpenInstrument -> "track.openInstrument"
        is DomainOperation.PianoNoteSelect -> "piano.note.select"
        is DomainOperation.PianoNoteCreate -> "piano.note.create"
        is DomainOperation.PianoNoteUpdate -> "piano.note.update"
        is DomainOperation.PianoNoteDelete -> "piano.note.delete"
        is DomainOperation.SetBpm -> "project.bpm"
        is DomainOperation.SetSynthParam -> "instrument.synthParam"
        is DomainOperation.SetSamplerParam -> "instrument.samplerParam"
        is DomainOperation.SetEffectBypassed -> "effect.setBypassed"
        is DomainOperation.SetEffectParam -> "effect.setParam"
        is DomainOperation.ExportWavDownloads -> "project.exportWav"
    }

    private fun conditionName(condition: UiCondition): String = when (condition) {
        is UiCondition.ScreenIs -> "screenIs(${condition.screen})"
        is UiCondition.ElementExists -> "elementExists(${condition.id})"
        is UiCondition.ElementAbsent -> "elementAbsent(${condition.id})"
        is UiCondition.ElementEnabled -> "elementEnabled(${condition.id}=${condition.enabled})"
        is UiCondition.ElementSelected -> "elementSelected(${condition.id}=${condition.selected})"
        is UiCondition.ProjectExists -> "projectExists(${condition.projectId ?: condition.name})"
        is UiCondition.TransportPlaying -> "transportPlaying(${condition.playing})"
        is UiCondition.SelectedTrack -> "selectedTrack(${condition.index ?: condition.trackId})"
        is UiCondition.SelectedClip -> "selectedClip(${condition.trackIndex},${condition.sceneIndex})"
        is UiCondition.ActiveClip -> "activeClip(${condition.trackIndex},${condition.sceneIndex})"
        is UiCondition.SelectedPianoNote -> "selectedPianoNote(${condition.noteId})"
        UiCondition.ExportComplete -> "exportComplete"
        UiCondition.LoadingComplete -> "loadingComplete"
        is UiCondition.RevisionChanged -> "revisionChanged(${condition.sinceRevision})"
    }

    private fun parseTrackType(raw: String): TrackType = when (raw.trim().lowercase()) {
        "drum", "drum_rack", "drums" -> TrackType.DRUM_RACK
        "synth", "subtractive_synth", "subtractive" -> TrackType.SUBTRACTIVE_SYNTH
        "sampler", "melodic_sampler", "melodic" -> TrackType.MELODIC_SAMPLER
        else -> throw AutomationFault("invalid_argument", "Unknown track type '$raw'")
    }

    private fun resolveTrackIndex(set: NoteSet, index: Int?, trackId: String?): Int {
        if (index != null) return requireTrack(set, index)
        if (trackId != null) {
            val found = set.tracks.indexOfFirst { it.id == trackId }
            if (found < 0) throw AutomationFault("element_not_found", "No track with id '$trackId'")
            return found
        }
        throw AutomationFault("invalid_argument", "Provide trackIndex or trackId")
    }

    private fun requireTrack(set: NoteSet, index: Int): Int {
        if (index !in set.tracks.indices) {
            throw AutomationFault("invalid_argument", "Track index $index is outside 0..${set.tracks.lastIndex}")
        }
        return index
    }

    private fun requireScene(index: Int) {
        if (index !in 0..7) throw AutomationFault("invalid_argument", "Scene index must be 0..7")
    }

    private fun requirePianoSession(host: AutomationHost, set: NoteSet): PianoRollAutomationSession {
        if (host.screen.value != "piano_roll") {
            throw AutomationFault("wrong_screen", "Piano-note operations require the piano_roll screen")
        }
        return host.pianoRoll ?: throw AutomationFault(
            "ui_not_ready",
            "Piano roll automation session is not registered yet",
            "Wait for elementExists(pianoroll_grid_canvas) or inspect again."
        )
    }

    private fun ensureNoteExists(
        vm: com.example.core.project.StudioViewModel,
        session: PianoRollAutomationSession,
        noteId: String
    ) {
        if (pianoClipNotes(vm, session).none { it.id == noteId }) {
            throw AutomationFault(
                "element_not_found",
                "No piano note with id '$noteId' in the current clip",
                "Inspect the piano roll to list note ids."
            )
        }
    }

    /**
     * Reads the ViewModel's authoritative clip notes rather than waiting for a Compose
     * recomposition. mutateSet/updateClip update this synchronously on the main thread.
     */
    private fun pianoClipNotes(
        vm: com.example.core.project.StudioViewModel,
        session: PianoRollAutomationSession
    ): List<MidiNoteModel> {
        return vm.currentSet.value.tracks.getOrNull(session.trackIndex)
            ?.clips?.get(session.sceneIndex)
            ?.notes
            .orEmpty()
    }

    /**
     * Avoids a race where `waitFor(exportComplete)` sees the *previous* export result before the
     * new ViewModel coroutine has set exportProgress.
     */
    private suspend fun awaitExportStarted(
        vm: com.example.core.project.StudioViewModel,
        previousResult: com.example.core.audio.ExportedWavResult?
    ) {
        val observed = withTimeoutOrNull(5_000) {
            while (true) {
                if (vm.exportProgress.value != null) return@withTimeoutOrNull true
                val current = vm.lastExportResult.value
                if (current != null && current !== previousResult) return@withTimeoutOrNull true
                delay(20)
            }
            @Suppress("UNREACHABLE_CODE")
            false
        }
        if (observed != true) {
            throw AutomationFault(
                "timeout",
                "WAV export did not start within 5 seconds",
                "Inspect loading.exportProgress before retrying with a new idempotencyKey."
            )
        }
    }

    private fun validateNote(note: Int, startBeat: Float, durationBeats: Float, velocity: Float) {
        if (note !in 0..127) throw AutomationFault("invalid_argument", "note must be 0..127")
        if (startBeat < 0f) throw AutomationFault("invalid_argument", "startBeat must be >= 0")
        if (durationBeats <= 0f) throw AutomationFault("invalid_argument", "durationBeats must be > 0")
        if (velocity !in 0.01f..1f) throw AutomationFault("invalid_argument", "velocity must be 0.01..1")
    }

    private fun validateNoteForTrack(
        set: NoteSet,
        session: PianoRollAutomationSession,
        note: Int
    ) {
        val track = set.tracks.getOrNull(session.trackIndex)
        if (track?.type == TrackType.DRUM_RACK && note !in 36..51) {
            throw AutomationFault(
                "invalid_argument",
                "Drum-rack piano-roll notes must be in 36..51 (pads 0..15)"
            )
        }
    }

    private fun totalBeatsFor(set: NoteSet, session: PianoRollAutomationSession): Float {
        val track = set.tracks.getOrNull(session.trackIndex) ?: return 4f
        val clip = track.clips[session.sceneIndex] ?: return 4f
        return clip.totalBeats(set.timeSigNum)
    }

    private fun applySynthParam(params: SynthParamsModel, param: SynthParam, value: Float): SynthParamsModel =
        when (param) {
            SynthParam.OSC_MIX -> params.copy(oscMix = value)
            SynthParam.OSC2_DETUNE -> params.copy(osc2Detune = value)
            SynthParam.SUB_LEVEL -> params.copy(subLevel = value)
            SynthParam.NOISE_LEVEL -> params.copy(noiseLevel = value)
            SynthParam.CUTOFF -> params.copy(cutoff = value)
            SynthParam.RESONANCE -> params.copy(resonance = value)
            SynthParam.FILTER_ENV_AMOUNT -> params.copy(filterEnvAmt = value)
            SynthParam.ATTACK -> params.copy(attack = value)
            SynthParam.DECAY -> params.copy(decay = value)
            SynthParam.SUSTAIN -> params.copy(sustain = value)
            SynthParam.RELEASE -> params.copy(release = value)
            SynthParam.LFO_RATE -> params.copy(lfoRate = value)
            SynthParam.LFO_DEPTH -> params.copy(lfoDepth = value)
            SynthParam.UNISON -> params.copy(unison = value)
            SynthParam.GLIDE -> params.copy(glide = value)
        }

    private fun applySamplerParam(params: SamplerParamsModel, param: SamplerParam, value: Float): SamplerParamsModel =
        when (param) {
            SamplerParam.START -> params.copy(startNorm = value.coerceIn(0f, 1f))
            SamplerParam.END -> params.copy(endNorm = value.coerceIn(0f, 1f))
            SamplerParam.PITCH_SEMITONES -> params.copy(pitchSemitones = value.coerceIn(-24f, 24f))
            SamplerParam.GAIN -> params.copy(gain = value.coerceIn(0f, 1.25f))
            SamplerParam.CUTOFF -> params.copy(cutoff = value.coerceIn(0f, 1f))
            SamplerParam.RESONANCE -> params.copy(resonance = value.coerceIn(0f, 1f))
            SamplerParam.ATTACK -> params.copy(attack = value.coerceIn(0f, 1f))
            SamplerParam.DECAY -> params.copy(decay = value.coerceIn(0f, 1f))
            SamplerParam.SUSTAIN -> params.copy(sustain = value.coerceIn(0f, 1f))
            SamplerParam.RELEASE -> params.copy(release = value.coerceIn(0f, 1f))
            SamplerParam.LOOP -> params.copy(loopEnabled = value >= 0.5f)
        }

    private fun resolveEffect(set: NoteSet, scope: String, trackIndex: Int, padIndex: Int, slot: Int): EffectModel {
        val list = when (scope.lowercase()) {
            "track" -> {
                val track = set.tracks.getOrNull(requireTrack(set, trackIndex))
                    ?: throw AutomationFault("invalid_argument", "Unknown track $trackIndex")
                track.effects
            }
            "pad" -> {
                val track = set.tracks.getOrNull(requireTrack(set, trackIndex))
                    ?: throw AutomationFault("invalid_argument", "Unknown track $trackIndex")
                val pad = track.drumPads.firstOrNull { it.index == padIndex }
                    ?: throw AutomationFault("invalid_argument", "Unknown drum pad $padIndex")
                pad.effectivePadEffects()
            }
            "master" -> set.masterEffects
            else -> throw AutomationFault("invalid_argument", "scope must be track, pad, or master")
        }
        val fx = list.getOrNull(slot) ?: throw AutomationFault("element_not_found", "No effect in $scope slot $slot")
        if (fx.type == com.example.core.project.EffectType.NONE) {
            throw AutomationFault("element_not_found", "Effect slot $slot is empty")
        }
        return fx
    }

    private fun applyEffectUpdate(
        vm: com.example.core.project.StudioViewModel,
        scope: String,
        trackIndex: Int,
        padIndex: Int,
        slot: Int,
        effect: EffectModel
    ) {
        when (scope.lowercase()) {
            "track" -> vm.updateTrackEffect(trackIndex, slot, effect)
            "pad" -> vm.updateDrumPadEffect(trackIndex, padIndex, slot, effect)
            "master" -> vm.updateMasterEffect(slot, effect)
            else -> throw AutomationFault("invalid_argument", "scope must be track, pad, or master")
        }
    }

    private data class Outcome(
        val ok: Boolean,
        val summary: String,
        val error: AutomationError?,
        val screenshot: ScreenshotResult?
    )
}

private const val FRAME_YIELD_MS = 16L

/** UI targets that remove data or samples. Domain equivalents have their own confirmations. */
internal fun isDestructiveAutomationId(id: String): Boolean {
    return id.startsWith("project.delete.") ||
        id.startsWith("track.menu.delete.") ||
        id.startsWith("clip.menu.delete.") ||
        id.startsWith("scene.menu.clear.") ||
        id == "piano.clearLoop" ||
        id == "piano.note.deleteSelected" ||
        (id.startsWith("effect.") && id.endsWith(".remove")) ||
        id == "instrument.sampler.clear" ||
        id == "drum.sample.clear"
}

private class AutomationFault(
    val code: String,
    override val message: String,
    val hint: String? = null,
    val candidates: List<String> = emptyList()
) : Exception(message) {
    fun toError(): AutomationError = AutomationError(code, message, hint, candidates)
}

/** Maps a Navigation Compose route to the stable screen names exposed to the LLM. */
fun automationScreenForRoute(route: String?): String {
    if (route.isNullOrBlank()) return "unknown"
    return when {
        route.contains("Library", ignoreCase = true) -> "library"
        route.contains("SampleBrowser", ignoreCase = true) -> "sample_browser"
        route.contains("PianoRoll", ignoreCase = true) -> "piano_roll"
        route.contains("Instrument", ignoreCase = true) -> "instrument"
        route.contains("Session", ignoreCase = true) -> "session"
        route.contains("Settings", ignoreCase = true) -> "settings"
        else -> "unknown"
    }
}

/** Pure stale-target/screen guard used by the batch executor and unit tests. */
internal fun checkAutomationExpectations(action: AutomationAction, snapshot: UiSnapshot): AutomationError? {
    if (action.expectedScreen != null && action.expectedScreen != snapshot.screen) {
        return AutomationError(
            code = "stale_screen",
            message = "Expected screen '${action.expectedScreen}' but current screen is '${snapshot.screen}'",
            hint = "Call inspect and rebuild the action sequence."
        )
    }
    if (action.expectedRevision != null && action.expectedRevision != snapshot.revision) {
        return AutomationError(
            code = "stale_target",
            message = "Expected revision ${action.expectedRevision} but current revision is ${snapshot.revision}",
            hint = "Tap targets may have moved. Inspect again before retrying."
        )
    }
    return null
}

/**
 * After a navigation, only a wait/screenshot/back or an action that explicitly expects the new
 * screen may continue. Everything else stops so the model re-inspects instead of tapping blind.
 */
internal fun AutomationAction.allowsScreenChange(newScreen: String): Boolean {
    if (expectedScreen != null) return expectedScreen == newScreen
    return when (this) {
        is AutomationAction.WaitFor -> true
        is AutomationAction.CaptureScreenshot -> true
        is AutomationAction.Back -> true
        else -> false
    }
}
