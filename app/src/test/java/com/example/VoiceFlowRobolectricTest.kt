package com.example

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.Reminder
import com.example.ui.ReminderApp
import com.example.ui.ReminderViewModel
import com.example.ui.theme.MyApplicationTheme
import com.example.voice.VoiceReminderDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VoiceFlowRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `voice mic fab is displayed and at least as large as manual plus fab`() {
        composeTestRule.setContent {
            MyApplicationTheme {
                ReminderApp()
            }
        }

        val micNode = composeTestRule.onNodeWithTag("voice_add_reminder_fab")
        val addNode = composeTestRule.onNodeWithTag("add_reminder_fab")

        micNode.assertIsDisplayed()
        addNode.assertIsDisplayed()

        val micBounds = micNode.getUnclippedBoundsInRoot()
        val addBounds = addNode.getUnclippedBoundsInRoot()

        val micWidth = micBounds.right - micBounds.left
        val addWidth = addBounds.right - addBounds.left
        assertTrue("Mic FAB should be at least as wide as + FAB", micWidth >= addWidth)
        assertTrue("Mic FAB should be positioned below + FAB as primary bottom button", micBounds.top > addBounds.top)
    }

    @Test
    fun `addReminderFromDraft automatically persists and returns scheduled reminder`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val viewModel = ReminderViewModel(app)

        val cal = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, 1)
            set(Calendar.HOUR_OF_DAY, 15)
            set(Calendar.MINUTE, 30)
        }

        val draft = VoiceReminderDraft(
            rawTranscript = "Recuérdame mañana a las 3:30 pm llamar al doctor sin festivos",
            title = "Llamar al doctor",
            description = "Llevar exámenes",
            year = cal.get(Calendar.YEAR),
            month = cal.get(Calendar.MONTH),
            dayOfMonth = cal.get(Calendar.DAY_OF_MONTH),
            hour = 15,
            minute = 30,
            recurrenceType = "ONCE",
            weeklyDays = setOf(cal.get(Calendar.DAY_OF_WEEK)),
            dailyTimes = listOf("15:30"),
            type = "REMINDER",
            includeOnHolidays = false,
            detectedSummary = listOf("Mañana", "15:30")
        )

        val latch = CountDownLatch(1)
        var created: Reminder? = null

        viewModel.addReminderFromDraft(draft) { reminder ->
            created = reminder
            latch.countDown()
        }

        // Robolectric main looper may need idling; pump main looper while waiting
        var waited = 0
        while (latch.count > 0 && waited < 40) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            Thread.sleep(50)
            waited++
        }
        org.robolectric.shadows.ShadowLooper.idleMainLooper()

        assertTrue("Reminder should be saved via callback", latch.await(2, TimeUnit.SECONDS))
        assertEquals("Llamar al doctor", created?.title)
        assertEquals("Llevar exámenes", created?.description)
        assertFalse(created?.includeOnHolidays ?: true)
        assertTrue((created?.id ?: 0) > 0)
    }
}
