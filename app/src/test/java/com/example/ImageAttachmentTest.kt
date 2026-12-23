package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.database.ReminderDatabase
import com.example.data.model.Note
import com.example.data.model.Reminder
import com.example.ui.AddEditNoteScreen
import com.example.ui.AddEditReminderScreen
import com.example.ui.ReminderApp
import com.example.ui.theme.MyApplicationTheme
import com.example.util.ImageAttachmentHelper
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ImageAttachmentTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun encodeAndParseImagePaths_roundTrip() {
        assertEquals(emptyList<String>(), ImageAttachmentHelper.parseImagePaths(""))
        assertEquals("", ImageAttachmentHelper.encodeImagePaths(emptyList()))

        val paths = listOf("/data/files/attachments/a.jpg", "/data/files/attachments/b.jpg", "/data/files/attachments/a.jpg")
        val encoded = ImageAttachmentHelper.encodeImagePaths(paths)
        val decoded = ImageAttachmentHelper.parseImagePaths(encoded)
        assertEquals(listOf("/data/files/attachments/a.jpg", "/data/files/attachments/b.jpg"), decoded)
    }

    @Test
    fun roomDatabase_persistsImageUrisForNotesAndReminders() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, ReminderDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val encoded = ImageAttachmentHelper.encodeImagePaths(listOf("/tmp/photo1.jpg", "/tmp/photo2.jpg"))
            db.noteDao().insertNote(
                Note(title = "Con foto", content = "Detalle", category = "General", imageUris = encoded)
            )
            db.reminderDao().insertReminder(
                Reminder(
                    title = "Recordatorio con foto",
                    description = "Revisar recibo",
                    dateTimeMillis = System.currentTimeMillis() + 60_000L,
                    imageUris = encoded
                )
            )

            val notes = db.noteDao().getAllNotes().first()
            val reminders = db.reminderDao().getAllReminders().first()

            assertEquals(1, notes.size)
            assertEquals(encoded, notes[0].imageUris)
            assertEquals(1, reminders.size)
            assertEquals(encoded, reminders[0].imageUris)
        } finally {
            db.close()
        }
    }

    @Test
    fun bottomNavigation_placesNotasRightOfProximos() {
        composeTestRule.setContent {
            MyApplicationTheme {
                ReminderApp()
            }
        }

        val proximosBounds = composeTestRule.onNodeWithTag("nav_tab_proximos").fetchSemanticsNode().boundsInRoot
        val notasBounds = composeTestRule.onNodeWithTag("nav_tab_notas").fetchSemanticsNode().boundsInRoot
        val historialBounds = composeTestRule.onNodeWithTag("nav_tab_historial").fetchSemanticsNode().boundsInRoot
        val ajustesBounds = composeTestRule.onNodeWithTag("nav_tab_ajustes").fetchSemanticsNode().boundsInRoot

        assertTrue(proximosBounds.left < notasBounds.left)
        assertTrue(notasBounds.left < historialBounds.left)
        assertTrue(historialBounds.left < ajustesBounds.left)
    }

    @Test
    fun addEditNoteScreen_displaysGalleryAndCameraButtons() {
        composeTestRule.setContent {
            MyApplicationTheme {
                AddEditNoteScreen(
                    note = null,
                    onDismiss = {},
                    onSave = { _, _, _, _ -> }
                )
            }
        }

        composeTestRule.onNodeWithTag("attach_gallery_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("attach_camera_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Galería").assertIsDisplayed()
        composeTestRule.onNodeWithText("Tomar foto").assertIsDisplayed()
    }

    @Test
    fun addEditReminderScreen_displaysGalleryAndCameraButtons() {
        composeTestRule.setContent {
            MyApplicationTheme {
                AddEditReminderScreen(
                    reminder = null,
                    onDismiss = {},
                    onDelete = {},
                    onSave = { _, _, _, _, _, _, _, _, _, _, _, _ -> }
                )
            }
        }

        composeTestRule.onNodeWithTag("attach_gallery_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("attach_camera_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Galería").assertIsDisplayed()
        composeTestRule.onNodeWithText("Tomar foto").assertIsDisplayed()
    }
}
