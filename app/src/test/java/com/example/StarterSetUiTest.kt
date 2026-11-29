package com.example

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import android.net.Uri
import com.example.core.audio.TransportTelemetryState
import com.example.core.common.GlobalQuantization
import com.example.core.common.ScaleType
import com.example.core.project.StarterSetFactory
import com.example.core.project.TrackType
import com.example.feature.library.SetLibraryScreen
import com.example.feature.session.SessionViewScreen
import com.example.ui.theme.NoteCraftTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StarterSetUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `session view renders the three starter tracks`() {
        val set = StarterSetFactory.create("Three Track", 120f, emptyList(), emptyList(), Random(0))

        composeRule.setContent {
            NoteCraftTheme {
                SessionViewScreen(
                    set = set,
                    telemetry = TransportTelemetryState(),
                    metronomeEnabled = false,
                    isResampling = false,
                    canUndo = false,
                    canRedo = false,
                    missingSamples = emptyList(),
                    onBackToLibrary = {},
                    onOpenTrackInstrument = {},
                    onOpenClipPianoRoll = { _, _ -> },
                    onAddTrack = { _: TrackType -> },
                    onRenameTrack = { _, _ -> },
                    onDuplicateTrack = {},
                    onDeleteTrack = {},
                    onChangeTrackColor = { _, _ -> },
                    onMoveTrack = { _, _ -> },
                    onCreateOrOpenClip = { _, _ -> },
                    onLaunchClip = { _, _ -> },
                    onStopTrackClip = {},
                    onDuplicateClip = { _, _ -> },
                    onRenameClip = { _, _, _ -> },
                    onChangeClipColor = { _, _, _ -> },
                    onDeleteClip = { _, _ -> },
                    onLaunchScene = {},
                    onRenameScene = { _, _ -> },
                    onDuplicateScene = {},
                    onDeleteScene = {},
                    onSwapScenes = { _, _ -> },
                    onTogglePlay = {},
                    onRestart = {},
                    onBpmChange = {},
                    onSwingChange = {},
                    onToggleMetronome = {},
                    onQuantizationChange = { _: GlobalQuantization -> },
                    onKeyScaleChange = { _, _: ScaleType -> },
                    onUndo = {},
                    onRedo = {},
                    onCapture = {},
                    onToggleResample = {},
                    onSaveSet = {},
                    onOpenExport = {},
                    onOpenSampleBrowser = {},
                    onOpenSettings = {},
                    onOpenMasterFx = {},
                    onTrackVolume = { _, _ -> },
                    onTrackPan = { _, _ -> },
                    onToggleMute = {},
                    onToggleSolo = {},
                    onMasterVolume = {},
                    onDismissMissingSamples = {}
                )
            }
        }

        composeRule.onNodeWithTag("track_header_0").assertIsDisplayed()
        composeRule.onNodeWithTag("track_header_1").assertIsDisplayed()
        composeRule.onNodeWithTag("track_header_2").assertIsDisplayed()
        composeRule.onNodeWithTag("track_header_3").assertDoesNotExist()
    }

    @Test
    fun `new set dialog has no tempo control`() {
        composeRule.setContent {
            NoteCraftTheme {
                SetLibraryScreen(
                    projects = emptyList(),
                    autosaveRecovery = null,
                    previewingSetId = null,
                    isPlaying = false,
                    showOnboarding = false,
                    onOpenSet = { _: String -> },
                    onCreateSet = { _: String -> },
                    onRenameSet = { _, _ -> },
                    onDuplicateSet = { _: String -> },
                    onDeleteSet = { _: String -> },
                    onPreviewSet = { _: String -> },
                    onImportSet = { _: Uri -> },
                    onExportSet = { _, _ -> },
                    onRecoverAutosave = {},
                    onDismissAutosave = {},
                    onOpenSettings = {},
                    onDismissOnboarding = {}
                )
            }
        }

        composeRule.onNodeWithTag("new_set_button").performClick()
        composeRule.onNodeWithText("Create New Set").assertIsDisplayed()
        composeRule.onNodeWithTag("new_set_name_input").assertIsDisplayed()
        composeRule.onAllNodesWithText("Tempo:", substring = true).assertCountEquals(0)
    }
}
