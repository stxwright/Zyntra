package com.example

import android.net.Uri
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.core.automation.AutomationJson
import com.example.core.automation.AutomationMethod
import com.example.core.automation.AutomationRequest
import com.example.core.automation.AutomationResponse
import com.example.core.automation.ExecuteOptions
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class AutomationProviderInstrumentedTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val authority = "content://${context.packageName}.automation"

    @Test
    fun providerInspectsLibraryAndExecutesBatchedProjectWorkflow() {
        ActivityScenario.launch(MainActivity::class.java).use {
            val inspect = waitForLibrary()

            val name = "Automation Test ${System.currentTimeMillis() % 100000}"
            val createRequest = AutomationRequest(
                method = AutomationMethod.EXECUTE,
                timeoutMs = 30_000,
                idempotencyKey = "instrumentation-$name",
                execute = ExecuteOptions(
                    actions = listOf(
                        com.example.core.automation.AutomationAction.Domain(
                            com.example.core.automation.DomainOperation.CreateProject(name, 124f)
                        ),
                        com.example.core.automation.AutomationAction.WaitFor(
                            com.example.core.automation.UiCondition.ScreenIs("session"),
                            timeoutMs = 10_000
                        ),
                        com.example.core.automation.AutomationAction.Domain(
                            com.example.core.automation.DomainOperation.SaveProject
                        )
                    )
                )
            )
            val batch = call(createRequest)
            assertTrue("batch should succeed: ${batch.summary}", batch.ok)
            assertEquals("session", batch.screen)
            assertEquals(3, batch.results.size)
            assertTrue(batch.state?.session?.tracks?.isNotEmpty() == true)
            assertTrue(
                "session elements should be discoverable after navigation",
                batch.state?.elements?.any { it.id == "session.menu" } == true
            )

            val replay = call(createRequest)
            assertTrue(replay.replayed)
        }
    }

    @Test
    fun providerReturnsStructuredErrorForMalformedJson() {
        val bundle = context.contentResolver.call(
            Uri.parse(authority),
            "rpc",
            "{not-json",
            null
        ) ?: error("Provider returned null Bundle")
        val inline = bundle.getString("json") ?: error("No inline error response")
        val response = AutomationJson.decodeFromString<AutomationResponse>(inline)
        assertTrue(!response.ok)
        assertEquals("invalid_request", response.error?.code)
    }

    @Test
    fun providerExercisesProgressScrollAndPerformanceActions() {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitForLibrary()
            val scrolled = call(
                AutomationRequest(
                    method = AutomationMethod.EXECUTE,
                    execute = ExecuteOptions(
                        actions = listOf(
                            com.example.core.automation.AutomationAction.ScrollToIndex(
                                id = "project.list",
                                index = 8
                            )
                        )
                    )
                )
            )
            assertTrue("scrollToIndex: ${scrolled.summary}", scrolled.ok)

            val opened = call(
                AutomationRequest(
                    method = AutomationMethod.EXECUTE,
                    timeoutMs = 30_000,
                    execute = ExecuteOptions(
                        actions = listOf(
                            com.example.core.automation.AutomationAction.Domain(
                                com.example.core.automation.DomainOperation.OpenProject("demo_trap_sequence")
                            ),
                            com.example.core.automation.AutomationAction.WaitFor(
                                com.example.core.automation.UiCondition.ScreenIs("session"),
                                timeoutMs = 10_000
                            ),
                            com.example.core.automation.AutomationAction.Domain(
                                com.example.core.automation.DomainOperation.OpenInstrument(1)
                            ),
                            com.example.core.automation.AutomationAction.WaitFor(
                                com.example.core.automation.UiCondition.ScreenIs("instrument"),
                                timeoutMs = 10_000
                            )
                        )
                    )
                )
            )
            assertTrue("open synth: ${opened.summary}", opened.ok)
            val elementIds = opened.state?.elements.orEmpty().map { it.id }
            assertTrue(elementIds.contains("knob_filter_cutoff"))

            val progress = call(
                AutomationRequest(
                    method = AutomationMethod.EXECUTE,
                    execute = ExecuteOptions(
                        actions = listOf(
                            com.example.core.automation.AutomationAction.SetProgress(
                                "knob_filter_cutoff", 0.66f
                            ),
                            com.example.core.automation.AutomationAction.Custom(
                                "knob_filter_cutoff", "Reset"
                            ),
                            com.example.core.automation.AutomationAction.Hold(
                                "instrument.pad.2_2", 200
                            )
                        )
                    )
                )
            )
            assertTrue("progress/pad actions: ${progress.summary}", progress.ok)
            assertEquals(3, progress.results.size)
            assertTrue(progress.results.all { it.ok })
        }
    }

    @Test
    fun providerRunsPianoRollEditingWorkflow() {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitForLibrary()
            val name = "Piano Test ${System.currentTimeMillis() % 100000}"
            val open = call(
                AutomationRequest(
                    method = AutomationMethod.EXECUTE,
                    timeoutMs = 30_000,
                    execute = ExecuteOptions(
                        actions = listOf(
                            com.example.core.automation.AutomationAction.Domain(
                                com.example.core.automation.DomainOperation.CreateProject(name, 120f)
                            ),
                            com.example.core.automation.AutomationAction.WaitFor(
                                com.example.core.automation.UiCondition.ScreenIs("session"),
                                timeoutMs = 10_000
                            ),
                            com.example.core.automation.AutomationAction.Domain(
                                com.example.core.automation.DomainOperation.AddTrack("synth")
                            ),
                            com.example.core.automation.AutomationAction.Domain(
                                com.example.core.automation.DomainOperation.SelectClip(
                                    trackIndex = 1, sceneIndex = 0, createIfMissing = true
                                )
                            ),
                            com.example.core.automation.AutomationAction.Domain(
                                com.example.core.automation.DomainOperation.OpenPianoRoll(1, 0)
                            ),
                            com.example.core.automation.AutomationAction.WaitFor(
                                com.example.core.automation.UiCondition.ScreenIs("piano_roll"),
                                timeoutMs = 10_000
                            )
                        )
                    )
                )
            )
            assertTrue("open piano roll: ${open.summary}", open.ok)
            val piano = open.state?.editor?.pianoRoll
            assertNotNull(piano)
            assertEquals(1, piano!!.trackIndex)

            val existing = piano.notes.firstOrNull()
            val noteId: String
            if (existing != null) {
                noteId = existing.id
                val selected = call(
                    AutomationRequest(
                        method = AutomationMethod.EXECUTE,
                        execute = ExecuteOptions(
                            actions = listOf(
                                com.example.core.automation.AutomationAction.Domain(
                                    com.example.core.automation.DomainOperation.PianoNoteSelect(noteId)
                                ),
                                com.example.core.automation.AutomationAction.WaitFor(
                                    com.example.core.automation.UiCondition.SelectedPianoNote(noteId),
                                    timeoutMs = 4_000
                                )
                            )
                        )
                    )
                )
                assertTrue("select note: ${selected.summary}", selected.ok)
                assertEquals(listOf(noteId), selected.state?.editor?.pianoRoll?.selectedNoteIds)
            } else {
                val created = call(
                    AutomationRequest(
                        method = AutomationMethod.EXECUTE,
                        execute = ExecuteOptions(
                            actions = listOf(
                                com.example.core.automation.AutomationAction.Domain(
                                    com.example.core.automation.DomainOperation.PianoNoteCreate(
                                        note = 60, startBeat = 1f, durationBeats = 0.5f
                                    )
                                )
                            )
                        )
                    )
                )
                assertTrue("create note: ${created.summary}", created.ok)
                noteId = created.state?.editor?.pianoRoll?.selectedNoteIds?.single()
                    ?: error("Created note was not selected")
            }

            val updated = call(
                AutomationRequest(
                    method = AutomationMethod.EXECUTE,
                    execute = ExecuteOptions(
                        actions = listOf(
                            com.example.core.automation.AutomationAction.Domain(
                                com.example.core.automation.DomainOperation.PianoNoteUpdate(
                                    noteId = noteId, velocity = 0.42f
                                )
                            )
                        )
                    )
                )
            )
            assertTrue("update note: ${updated.summary}", updated.ok)
            val updatedNote = updated.state?.editor?.pianoRoll?.notes?.firstOrNull { it.id == noteId }
            assertNotNull(updatedNote)
            assertEquals(0.42f, updatedNote!!.velocity, 0.001f)

            val deleted = call(
                AutomationRequest(
                    method = AutomationMethod.EXECUTE,
                    idempotencyKey = "instrumentation-delete-$noteId",
                    execute = ExecuteOptions(
                        actions = listOf(
                            com.example.core.automation.AutomationAction.Domain(
                                com.example.core.automation.DomainOperation.PianoNoteDelete(listOf(noteId)),
                                confirm = true
                            )
                        )
                    )
                )
            )
            assertTrue("delete note: ${deleted.summary}", deleted.ok)
            assertTrue(
                "deleted note should be absent",
                deleted.state?.editor?.pianoRoll?.notes?.none { it.id == noteId } == true
            )
        }
    }

    private fun waitForLibrary(): AutomationResponse {
        val deadline = SystemClock.uptimeMillis() + 20_000
        var inspect: AutomationResponse? = null
        while (SystemClock.uptimeMillis() < deadline) {
            inspect = call(AutomationRequest(method = AutomationMethod.INSPECT))
            val state = inspect.state
            if (inspect.ok && state?.screen == "library" &&
                state.elements?.any { it.id == "project.create" } == true &&
                state.elements.any { it.id.startsWith("project.item.") }
            ) {
                return inspect
            }
            SystemClock.sleep(250)
        }
        error("Library did not become inspectable: ${inspect?.summary}")
    }

    private fun call(request: AutomationRequest): AutomationResponse {
        val bundle = context.contentResolver.call(
            Uri.parse(authority),
            "rpc",
            AutomationJson.encodeToString(request),
            null
        ) ?: error("Provider returned null Bundle")
        val inline = bundle.getString("json")
        val json = if (!inline.isNullOrBlank()) {
            inline
        } else {
            val path = bundle.getString("path") ?: error("Provider returned no response path")
            File(path).readText()
        }
        return AutomationJson.decodeFromString(json)
    }
}
