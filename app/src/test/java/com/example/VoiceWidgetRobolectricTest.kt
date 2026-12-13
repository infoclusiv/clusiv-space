package com.example

import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.model.Reminder
import com.example.ui.TestAuthSession
import com.example.ui.testAuthSessionOverride
import com.example.widget.VoiceReminderWidgetProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VoiceWidgetRobolectricTest {

    private val composeTestRule = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain
        .outerRule(object : ExternalResource() {
            override fun before() {
                testAuthSessionOverride = TestAuthSession(
                    uid = "widget_test_user",
                    displayName = "Widget Test",
                    email = "widget-test@example.com"
                )
            }

            override fun after() {
                testAuthSessionOverride = null
            }
        })
        .around(composeTestRule)

    @Test
    fun `widget selects responsive layout based on width`() {
        assertEquals(
            R.layout.widget_voice_reminder_compact,
            VoiceReminderWidgetProvider.resolveLayoutResForWidth(64)
        )
        assertEquals(
            R.layout.widget_voice_reminder_compact,
            VoiceReminderWidgetProvider.resolveLayoutResForWidth(140)
        )
        assertEquals(
            R.layout.widget_voice_reminder_medium,
            VoiceReminderWidgetProvider.resolveLayoutResForWidth(170)
        )
        assertEquals(
            R.layout.widget_voice_reminder_wide,
            VoiceReminderWidgetProvider.resolveLayoutResForWidth(260)
        )
    }

    @Test
    fun `widget remote views inflate cleanly and display upcoming reminder in wide mode`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val parent = FrameLayout(context)

        val compactViews = VoiceReminderWidgetProvider.buildRemoteViews(context, 70, null)
        val compactRoot = compactViews.apply(context, parent)
        assertNotNull(compactRoot.findViewById<View>(R.id.widget_voice_button))

        val mediumViews = VoiceReminderWidgetProvider.buildRemoteViews(context, 170, null)
        val mediumRoot = mediumViews.apply(context, parent)
        assertNotNull(mediumRoot.findViewById<View>(R.id.widget_voice_button))

        val sampleReminder = Reminder(
            id = 1,
            title = "Comprar café",
            description = "",
            dateTimeMillis = System.currentTimeMillis() + 3_600_000L
        )
        val wideViews = VoiceReminderWidgetProvider.buildRemoteViews(context, 280, sampleReminder)
        val wideRoot = wideViews.apply(context, parent)
        assertNotNull(wideRoot.findViewById<View>(R.id.widget_voice_button))
        val titleView = wideRoot.findViewById<TextView>(R.id.widget_next_title)
        assertEquals("Comprar café", titleView.text.toString())
    }

    @Test
    fun `widget pending intent targets MainActivity with voice action`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pendingIntent = VoiceReminderWidgetProvider.createVoiceReminderPendingIntent(context)
        val shadowPi = Shadows.shadowOf(pendingIntent)
        val savedIntent = shadowPi.savedIntent

        assertEquals(VoiceReminderWidgetProvider.ACTION_CREATE_VOICE_REMINDER, savedIntent.action)
        assertEquals(MainActivity::class.java.name, savedIntent.component?.className)
    }

    @Test
    fun `tapping widget opens VoiceCaptureFullScreen immediately on MainActivity`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val app = context.applicationContext as android.app.Application
        Shadows.shadowOf(app).grantPermissions(
            android.Manifest.permission.RECORD_AUDIO,
            android.Manifest.permission.POST_NOTIFICATIONS
        )
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            action = VoiceReminderWidgetProvider.ACTION_CREATE_VOICE_REMINDER
        }

        val originalIntent = composeTestRule.activity.intent
        composeTestRule.mainClock.autoAdvance = false
        try {
            composeTestRule.runOnUiThread {
                InstrumentationRegistry.getInstrumentation()
                    .callActivityOnNewIntent(composeTestRule.activity, launchIntent)
            }
            composeTestRule.mainClock.advanceTimeBy(400L)
            composeTestRule.onNodeWithTag("voice_fullscreen_container").assertIsDisplayed()
            composeTestRule.onNodeWithTag("voice_fullscreen_close_button").performClick()
            composeTestRule.mainClock.advanceTimeBy(400L)
        } finally {
            composeTestRule.runOnUiThread {
                composeTestRule.activity.intent = originalIntent
            }
            composeTestRule.mainClock.autoAdvance = true
        }
    }
}
