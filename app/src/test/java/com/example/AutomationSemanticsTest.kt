package com.example

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.example.core.automation.SemanticsIndex
import com.example.core.design.RotaryKnob
import com.example.ui.theme.NoteCraftTheme
import com.example.core.automation.SemanticsInspector
import com.example.core.automation.automationId
import com.example.core.automation.automationSelected
import com.example.core.automation.isEnabled
import com.example.core.automation.labelOf
import com.example.core.automation.setTextAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AutomationSemanticsTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `production inspector reads the live compose host and authored ids`() {
        var clicks by mutableIntStateOf(0)
        var text by mutableStateOf("")
        composeRule.setContent {
            Column {
                Button(
                    onClick = { clicks++ },
                    modifier = Modifier.automationId("project.create")
                ) { Text("Create") }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.automationId("project.name")
                )
                Button(
                    onClick = {},
                    enabled = false,
                    modifier = Modifier.automationId("disabled.action")
                ) { Text("Disabled") }
                Box(
                    Modifier
                        .size(12.dp)
                        .automationId("selected.marker")
                        .automationSelected(true)
                )
                Button(
                    onClick = {},
                    modifier = Modifier.automationId("duplicate.action")
                ) { Text("Duplicate A") }
                Button(
                    onClick = {},
                    modifier = Modifier.automationId("duplicate.action")
                ) { Text("Duplicate B") }
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            val root = SemanticsInspector.readRoot(composeRule.activity)
            assertNotNull("production SemanticsInspector must find AndroidComposeView", root)
            val index = SemanticsIndex(root)
            assertTrue(index.isAvailable)

            val create = index.matches("project.create").single()
            assertEquals("Create", labelOf(create.node))
            val click = create.node.config.getOrNull(SemanticsActions.OnClick)
            assertNotNull(click)
            assertTrue(click!!.action?.invoke() == true)

            val field = index.matches("project.name").single()
            assertTrue(setTextAction(field.node, "LLM Set", submit = false))

            val disabled = index.matches("disabled.action").single()
            assertFalse(isEnabled(disabled.node))
            assertEquals(false, index.toElement(disabled).enabled)

            val selected = index.matches("selected.marker").single()
            assertEquals(true, index.toElement(selected).selected)

            assertEquals("authored ids must not silently collapse", 2, index.matches("duplicate.action").size)
        }

        composeRule.waitForIdle()
        assertEquals(1, clicks)
        assertEquals("LLM Set", text)
    }

    @Test
    fun `rotary knob exposes progress and reset semantics`() {
        var received = 0f
        composeRule.setContent {
            NoteCraftTheme {
                RotaryKnob(
                    label = "Cutoff",
                    value = 0.4f,
                    onValueChange = { received = it },
                    accentColor = Color.Red
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            val root = SemanticsInspector.readRoot(composeRule.activity) ?: error("No semantics root")
            val index = SemanticsIndex(root)
            val knob = index.matches("knob_cutoff").single()
            val element = index.toElement(knob)
            assertTrue(element.actions.contains("setProgress"))
            assertTrue(element.actions.contains("reset"))
            val setProgress = knob.node.config.getOrNull(SemanticsActions.SetProgress)
            assertNotNull(setProgress)
            assertTrue(setProgress!!.action?.invoke(0.82f) == true)
        }
        composeRule.waitForIdle()
        assertTrue(received > 0.8f)
    }

    @Test
    fun `derived ids are marked unstable and still resolvable`() {
        composeRule.setContent {
            Button(onClick = {}, modifier = Modifier.size(48.dp)) { Text("Untagged") }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            val root = SemanticsInspector.readRoot(composeRule.activity) ?: error("No semantics root")
            val index = SemanticsIndex(root)
            val untagged = index.all().firstOrNull { it.id.startsWith("auto:") }
            assertNotNull(untagged)
            assertFalse(untagged!!.stable)
            assertTrue(index.matches(untagged.id).isNotEmpty())
        }
    }
}
