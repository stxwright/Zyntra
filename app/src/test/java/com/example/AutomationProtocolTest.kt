package com.example

import com.example.core.automation.AutomationAction
import com.example.core.automation.AutomationJson
import com.example.core.automation.AutomationLimits
import com.example.core.automation.AutomationMethod
import com.example.core.automation.AutomationRequest
import com.example.core.automation.DomainOperation
import com.example.core.automation.ExecuteOptions
import com.example.core.automation.InspectOptions
import com.example.core.automation.PianoNoteView
import com.example.core.automation.PianoRollView
import com.example.core.automation.UiCondition
import com.example.core.automation.UiSnapshot
import com.example.core.automation.allowsScreenChange
import com.example.core.automation.checkAutomationExpectations
import com.example.core.automation.validateAutomationRequest
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomationProtocolTest {

    @Test
    fun `protocol round trips typed actions and domain operations`() {
        val request = AutomationRequest(
            requestId = "req-1",
            method = AutomationMethod.EXECUTE,
            timeoutMs = 12_000,
            idempotencyKey = "workflow-1",
            execute = ExecuteOptions(
                actions = listOf(
                    AutomationAction.Tap("project.create", expectedScreen = "library"),
                    AutomationAction.SetText("project.name", "LLM Set"),
                    AutomationAction.WaitFor(UiCondition.ScreenIs("session"), timeoutMs = 3_000),
                    AutomationAction.Domain(
                        DomainOperation.CreateProject(name = "LLM Set", bpm = 124f)
                    )
                )
            )
        )

        val encoded = AutomationJson.encodeToString(request)
        assertTrue("sealed action discriminator should be stable", encoded.contains("\"type\":\"tap\""))
        assertTrue(encoded.contains("\"type\":\"domain\""))
        assertTrue(encoded.contains("project.create"))

        val decoded = AutomationJson.decodeFromString<AutomationRequest>(encoded)
        assertEquals("req-1", decoded.requestId)
        val actions = decoded.execute?.actions ?: error("execute options missing")
        assertEquals(4, actions.size)
        val tap = actions[0] as AutomationAction.Tap
        assertEquals("library", tap.expectedScreen)
        val domain = actions[3] as AutomationAction.Domain
        assertEquals("LLM Set", (domain.operation as DomainOperation.CreateProject).name)
    }

    @Test
    fun `progress scroll and performance actions round trip`() {
        val request = AutomationRequest(
            method = AutomationMethod.EXECUTE,
            execute = ExecuteOptions(
                actions = listOf(
                    AutomationAction.SetProgress("track.volume.t1", 0.72f),
                    AutomationAction.ScrollToIndex("project.list", 12),
                    AutomationAction.Press("drum.pad.0"),
                    AutomationAction.Hold("instrument.pad.2_2", durationMs = 350),
                    AutomationAction.Custom("knob_filter_cutoff", "Reset")
                )
            )
        )
        val encoded = AutomationJson.encodeToString(request)
        assertTrue(encoded.contains("\"type\":\"setProgress\""))
        assertTrue(encoded.contains("\"type\":\"hold\""))
        val decoded = AutomationJson.decodeFromString<AutomationRequest>(encoded)
        val actions = decoded.execute?.actions ?: error("execute options missing")
        assertEquals(5, actions.size)
        assertEquals(0.72f, (actions[0] as AutomationAction.SetProgress).value, 0.001f)
        assertEquals(12, (actions[1] as AutomationAction.ScrollToIndex).index)
        assertEquals(350, (actions[3] as AutomationAction.Hold).durationMs)
        assertEquals("Reset", (actions[4] as AutomationAction.Custom).label)
    }

    @Test
    fun `invalid hold duration is rejected`() {
        val request = AutomationRequest(
            method = AutomationMethod.EXECUTE,
            execute = ExecuteOptions(
                actions = listOf(AutomationAction.Hold("drum.pad.0", durationMs = 9_999))
            )
        )
        assertEquals("limit_exceeded", validateAutomationRequest(request)?.code)
    }

    @Test
    fun `all domain operations serialize with the type discriminator`() {
        val operations = listOf(
            DomainOperation.CreateProject("x"),
            DomainOperation.AddTrack("synth"),
            DomainOperation.SetEffectParam("track", 0, 0, 0, 0, 0.5f),
            DomainOperation.PianoNoteDelete(listOf("n1")),
            DomainOperation.ExportWavDownloads()
        )
        for (op in operations) {
            val encoded = AutomationJson.encodeToString<DomainOperation>(op)
            assertTrue(encoded.contains("\"type\":\""))
            assertNotNull(AutomationJson.decodeFromString<DomainOperation>(encoded))
        }
    }

    @Test
    fun `unknown forward compatible fields are ignored`() {
        val json = """
            {
              "version": 1,
              "requestId": "r",
              "method": "inspect",
              "inspect": {"maxElements": 12, "futureOption": true},
              "futureTopLevel": {"x": 1}
            }
        """.trimIndent()
        val decoded = AutomationJson.decodeFromString<AutomationRequest>(json)
        assertEquals(AutomationMethod.INSPECT, decoded.method)
        assertEquals(12, decoded.inspect.maxElements)
    }

    @Test
    fun `snapshot with piano notes round trips`() {
        val snapshot = com.example.core.automation.UiSnapshot(
            screen = "piano_roll",
            revision = 42,
            capturedAtMs = 123,
            editor = com.example.core.automation.EditorView(
                kind = "piano_roll",
                track = com.example.core.automation.TrackSummary(
                    id = "t1",
                    index = 0,
                    name = "Lead",
                    type = "SUBTRACTIVE_SYNTH",
                    presetName = "Analog Poly",
                    volume = 0.8f,
                    pan = 0f,
                    muted = false,
                    soloed = false
                ),
                pianoRoll = PianoRollView(
                    trackIndex = 0,
                    sceneIndex = 0,
                    clipId = "c1",
                    clipName = "Clip",
                    lengthBars = 1,
                    loopEnabled = true,
                    loopStartBeat = 0f,
                    loopEndBeat = 4f,
                    totalBeats = 4f,
                    gridResolution = "SIXTEENTH",
                    selectedNoteIds = listOf("n1"),
                    notes = listOf(PianoNoteView("n1", 60, 0f, 1f, 0.8f, true)),
                    noteCount = 1
                )
            )
        )
        val decoded = AutomationJson.decodeFromString<com.example.core.automation.UiSnapshot>(
            AutomationJson.encodeToString(snapshot)
        )
        assertNotNull(decoded.editor?.pianoRoll)
        assertEquals("n1", decoded.editor!!.pianoRoll!!.notes.single().id)
    }

    @Test
    fun `limits are clamped and never allow unbounded requests`() {
        assertEquals(AutomationLimits.MAX_ACTIONS, 32)
        assertEquals(AutomationLimits.MAX_TIMEOUT_MS, AutomationLimits.clampTimeout(999_999))
        assertEquals(AutomationLimits.MIN_TIMEOUT_MS, AutomationLimits.clampTimeout(1))
        assertEquals(AutomationLimits.MAX_ELEMENTS, AutomationLimits.clampElements(10_000))
    }

    @Test
    fun `condition discriminators are stable`() {
        val json = AutomationJson.encodeToString<UiCondition>(UiCondition.ScreenIs("session"))
        assertEquals("{\"type\":\"screenIs\",\"screen\":\"session\"}", json)
    }

    @Test
    fun `validation rejects oversized destructive and malformed requests`() {
        val tooMany = AutomationRequest(
            method = AutomationMethod.EXECUTE,
            execute = ExecuteOptions(actions = List(AutomationLimits.MAX_ACTIONS + 1) {
                AutomationAction.Back()
            })
        )
        assertEquals("limit_exceeded", validateAutomationRequest(tooMany)?.code)

        val unconfirmedDelete = AutomationRequest(
            method = AutomationMethod.EXECUTE,
            execute = ExecuteOptions(
                actions = listOf(
                    AutomationAction.Domain(
                        DomainOperation.PianoNoteDelete(listOf("n1")),
                        confirm = false
                    )
                )
            )
        )
        assertEquals("confirmation_required", validateAutomationRequest(unconfirmedDelete)?.code)

        val noIdempotency = AutomationRequest(
            method = AutomationMethod.EXECUTE,
            execute = ExecuteOptions(
                actions = listOf(
                    AutomationAction.Domain(DomainOperation.ExportWavDownloads())
                )
            )
        )
        assertEquals("idempotency_key_required", validateAutomationRequest(noIdempotency)?.code)

        val wrongVersion = AutomationRequest(version = 99)
        assertEquals("unsupported_version", validateAutomationRequest(wrongVersion)?.code)
    }

    @Test
    fun `stale revision and unexpected screen are detected before acting`() {
        val snapshot = UiSnapshot(screen = "session", revision = 7, capturedAtMs = 0)
        val stale = AutomationAction.Tap("clip.slot.t1.0", expectedRevision = 6)
        assertEquals("stale_target", checkAutomationExpectations(stale, snapshot)?.code)

        val wrongScreen = AutomationAction.Tap("project.create", expectedScreen = "library")
        assertEquals("stale_screen", checkAutomationExpectations(wrongScreen, snapshot)?.code)

        val valid = AutomationAction.Tap("clip.slot.t1.0", expectedScreen = "session", expectedRevision = 7)
        assertEquals(null, checkAutomationExpectations(valid, snapshot))
    }

    @Test
    fun `destructive UI ids require explicit confirmation`() {
        assertTrue(com.example.core.automation.isDestructiveAutomationId("project.delete.abc"))
        assertTrue(com.example.core.automation.isDestructiveAutomationId("track.menu.delete.t1"))
        assertTrue(com.example.core.automation.isDestructiveAutomationId("clip.menu.delete.t1.0"))
        assertTrue(com.example.core.automation.isDestructiveAutomationId("piano.note.deleteSelected"))
        assertTrue(com.example.core.automation.isDestructiveAutomationId("effect.2.remove"))
        assertTrue(com.example.core.automation.isDestructiveAutomationId("drum.sample.clear"))
        assertFalse(com.example.core.automation.isDestructiveAutomationId("project.create"))
        assertFalse(com.example.core.automation.isDestructiveAutomationId("piano.note.create"))
    }

    @Test
    fun `batch screen-change policy stops blind continuation but allows postconditions`() {
        val tap = AutomationAction.Tap("clip.slot.t1.0")
        assertFalse(tap.allowsScreenChange("piano_roll"))

        val explicit = AutomationAction.Tap("pianoroll_grid_canvas", expectedScreen = "piano_roll")
        assertTrue(explicit.allowsScreenChange("piano_roll"))

        val wait = AutomationAction.WaitFor(UiCondition.ScreenIs("piano_roll"))
        assertTrue(wait.allowsScreenChange("piano_roll"))

        val back = AutomationAction.Back()
        assertTrue(back.allowsScreenChange("session"))
    }
}
