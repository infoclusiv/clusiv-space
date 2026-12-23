package com.example

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.data.model.Reminder
import com.example.ui.AddEditReminderScreen
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReminderDeletionTest {
    @get:Rule val compose = createComposeRule()
    private var deleted: Reminder? = null
    private var dismissed = false

    private fun openEditor(item: Reminder?) {
        compose.setContent {
            MyApplicationTheme {
                AddEditReminderScreen(
                    reminder = item,
                    onDismiss = { dismissed = true },
                    onDelete = { deleted = it },
                    onSave = { _, _, _, _, _, _, _, _, _, _, _, _ -> }
                )
            }
        }
    }

    @Config(qualifiers = "+night")
    @Test fun editorKeepsDarkTextOnLightBackgroundInNightMode() {
        openEditor(null)
        for (tag in listOf("reminder_title_input", "reminder_desc_input")) {
            val field = compose.onNodeWithTag(tag)
            field.performTextInput("Ejemplo")
            val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            field.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) {
                it(layouts)
            }
            assertEquals(androidx.compose.ui.graphics.Color(0xFF132342), layouts.first().layoutInput.style.color)
        }
    }

    @Test fun newReminderHasNoDeleteAction() {
        openEditor(null)
        compose.onNodeWithContentDescription("Eliminar recordatorio").assertDoesNotExist()
    }

    @Test fun onlyConfirmationDeletesAndClosesEditor() {
        val item = Reminder(title = "Prueba", description = "", dateTimeMillis = System.currentTimeMillis() + 60000)
        openEditor(item)
        val button = compose.onNodeWithContentDescription("Eliminar recordatorio")
        button.performClick()
        compose.onNode(hasText("Cancelar") and hasAnyAncestor(isDialog())).performClick()
        compose.waitForIdle()
        assertNull(deleted)
        assertFalse(dismissed)
        button.performClick()
        compose.onNodeWithText("Eliminar").performClick()
        compose.waitForIdle()
        assertEquals(item, deleted)
        assertTrue(dismissed)
    }
}
