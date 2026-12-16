package com.example.ui.screens

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.data.entity.PanicLogEntity
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h900dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IncidentControlsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun savedDetailsAndNotesRemainEditableAndChangingIncidentDoesNotReuseTheDraft() {
        var audit by mutableStateOf(PanicLogEntity(incidentId = "first", targetApp = "Editor", triggerReason = "Stuck", forensicNotes = "Saved notes"))
        var saved: List<String>? = null
        compose.setContent { MyApplicationTheme {
            IncidentForm(audit, { app, reason, notes -> saved = listOf(app, reason, notes) }, {})
        } }
        compose.onNodeWithText("Saved notes").performTextReplacement("Updated notes")
        compose.onNodeWithText("Save").performClick()
        assertEquals(listOf("Editor", "Stuck", "Updated notes"), saved)
        compose.runOnIdle { audit = PanicLogEntity(incidentId = "second", targetApp = "Browser", forensicNotes = "Another event") }
        compose.onNodeWithText("Browser").assertExists()
        compose.onNodeWithText("Another event").assertExists()
        compose.onNodeWithText("Updated notes").assertDoesNotExist()
    }

    @Test fun terminalRowsShowTheirActualStatusAndStillExposeDetailEditing() {
        var edits = 0
        compose.setContent { MyApplicationTheme {
            IncidentLogItem(PanicLogEntity(incidentType = "DISTRACTION", sourceDevice = "WEAR", incidentStatus = "DISMISSED"), { edits++ })
        } }
        compose.onNodeWithText("DISTRACTION | WEAR | DISMISSED").assertExists()
        compose.onNodeWithText("UNRESOLVED").assertDoesNotExist()
        compose.onNodeWithText("Edit").performClick()
        assertEquals(1, edits)
    }
}
