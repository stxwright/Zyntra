package com.example.core.automation

import androidx.activity.ComponentActivity
import com.example.core.project.MidiNoteModel
import com.example.core.project.StudioViewModel
import kotlinx.coroutines.flow.MutableStateFlow

/** Navigation seam implemented by the Compose host. All calls happen on the UI thread. */
interface AutomationNavigator {
    fun navigate(screen: String): Boolean
}

/**
 * A screen-provided semantic session for the piano roll.
 *
 * The piano-roll notes are painted on a Canvas, so they have no individual Compose semantics
 * nodes. This session exposes the same in-screen operations the pointer handlers use, without
 * duplicating domain or persistence logic.
 */
class PianoRollAutomationSession(
    val trackIndex: Int,
    val sceneIndex: Int,
    val clipId: String,
    private val notesProvider: () -> List<MidiNoteModel>,
    private val selectedProvider: () -> Set<String>,
    private val select: (Set<String>) -> Unit,
    private val create: (MidiNoteModel) -> Unit,
    private val update: (Set<String>, (MidiNoteModel) -> MidiNoteModel) -> Unit,
    private val delete: (Set<String>) -> Unit
) {
    fun notes(): List<MidiNoteModel> = notesProvider()
    fun selectedNoteIds(): Set<String> = selectedProvider()
    fun selectNotes(ids: Set<String>) = select(ids)
    fun createNote(note: MidiNoteModel) = create(note)
    fun updateNotes(ids: Set<String>, transform: (MidiNoteModel) -> MidiNoteModel) = update(ids, transform)
    fun deleteNotes(ids: Set<String>) = delete(ids)
}

/**
 * The live application/UI target for automation. The Compose host owns its lifetime and
 * registers/deregisters it with [AutomationRuntime].
 */
class AutomationHost(
    val activity: ComponentActivity,
    val viewModel: StudioViewModel,
    private val navigator: AutomationNavigator
) {
    val screen = MutableStateFlow("unknown")
    var pianoRoll: PianoRollAutomationSession? = null
        private set

    fun navigateTo(screenName: String): Boolean = navigator.navigate(screenName)

    /**
     * Dispatch the platform back event so existing Activity BackHandlers run (for example the
     * Session screen saves and exits the project before popping).
     */
    fun back(): Boolean {
        val dispatcher = activity.onBackPressedDispatcher
        if (!dispatcher.hasEnabledCallbacks()) return false
        dispatcher.onBackPressed()
        return true
    }

    fun registerPianoRoll(session: PianoRollAutomationSession) {
        pianoRoll = session
    }

    fun unregisterPianoRoll(session: PianoRollAutomationSession) {
        if (pianoRoll === session) pianoRoll = null
    }
}
