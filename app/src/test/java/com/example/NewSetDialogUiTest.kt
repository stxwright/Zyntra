package com.example

import android.net.Uri
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.feature.library.SetLibraryScreen
import com.example.ui.theme.NoteCraftTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NewSetDialogUiTest {

    @get:Rule
    val composeRule = createComposeRule()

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
