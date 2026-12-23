package com.example

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.database.ReminderDatabase
import com.example.data.model.Reminder
import com.example.receiver.AlarmReceiver
import com.example.ui.AddEditReminderScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.util.NotificationHelper
import com.example.voice.SpanishRegexVoiceReminderParser
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AlarmSoundReminderTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun reminderDefaultsToNoAlarmSound_andRoomPersistsFlag() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, ReminderDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val defaultReminder = Reminder(
                title = "Sin alarma",
                description = "",
                dateTimeMillis = System.currentTimeMillis() + 60_000L
            )
            assertFalse(defaultReminder.playAlarmSound)

            val alarmReminder = Reminder(
                title = "Con alarma",
                description = "",
                dateTimeMillis = System.currentTimeMillis() + 120_000L,
                playAlarmSound = true
            )

            db.reminderDao().insertReminder(defaultReminder)
            db.reminderDao().insertReminder(alarmReminder)

            val all = db.reminderDao().getAllReminders().first()
            assertEquals(2, all.size)
            assertFalse(all[0].playAlarmSound)
            assertTrue(all[1].playAlarmSound)
        } finally {
            db.close()
        }
    }

    @Test
    fun migration8To9_addsPlayAlarmSoundWithDefaultFalse() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_8_9_test.db"
        context.deleteDatabase(dbName)

        val callback = object : SupportSQLiteOpenHelper.Callback(8) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `reminders` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `dateTimeMillis` INTEGER NOT NULL,
                        `isCompleted` INTEGER NOT NULL,
                        `category` TEXT NOT NULL,
                        `recurrenceType` TEXT NOT NULL,
                        `recurrenceDaysOfWeek` TEXT NOT NULL,
                        `recurrenceDayOfMonth` INTEGER NOT NULL,
                        `recurrenceTimes` TEXT NOT NULL,
                        `type` TEXT NOT NULL,
                        `includeOnHolidays` INTEGER NOT NULL,
                        `imageUris` TEXT NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `reminders`
                    (`title`, `description`, `dateTimeMillis`, `isCompleted`, `category`, `recurrenceType`, `recurrenceDaysOfWeek`, `recurrenceDayOfMonth`, `recurrenceTimes`, `type`, `includeOnHolidays`, `imageUris`)
                    VALUES ('Existente', 'Desc', 1800000000000, 0, 'General', 'ONCE', '', 0, '', 'REMINDER', 1, '')
                    """.trimIndent()
                )
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(callback)
                .build()
        )
        val rawDb = helper.writableDatabase
        ReminderDatabase.MIGRATION_8_9.migrate(rawDb)
        rawDb.query("SELECT title, playAlarmSound FROM reminders").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("Existente", cursor.getString(0))
            assertEquals(0, cursor.getInt(1))
        }
        helper.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun addEditReminderScreen_alarmSoundToggle_defaultsOffAndSavesSelection() {
        var savedAlarmSound: Boolean? = null

        composeTestRule.setContent {
            MyApplicationTheme {
                AddEditReminderScreen(
                    reminder = null,
                    onDismiss = {},
                    onDelete = {},
                    onSave = { _, _, _, _, _, _, _, _, _, _, _, playAlarmSound ->
                        savedAlarmSound = playAlarmSound
                    }
                )
            }
        }

        composeTestRule.onNodeWithTag("reminder_title_input").performTextInput("Despertar temprano")
        val toggle = composeTestRule.onNodeWithTag("toggle_alarm_sound")
        toggle.performScrollTo()
        toggle.assertIsOff()
        toggle.performClick()
        toggle.assertIsOn()

        val saveButton = composeTestRule.onNodeWithTag("save_reminder_button")
        saveButton.performScrollTo()
        saveButton.performClick()

        assertEquals(true, savedAlarmSound)
    }

    @Test
    fun addEditReminderScreen_editingAlarmReminder_preservesToggleOn() {
        val existing = Reminder(
            id = 7,
            title = "Tomar medicina",
            description = "",
            dateTimeMillis = System.currentTimeMillis() + 60_000L,
            playAlarmSound = true
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                AddEditReminderScreen(
                    reminder = existing,
                    onDismiss = {},
                    onDelete = {},
                    onSave = { _, _, _, _, _, _, _, _, _, _, _, _ -> }
                )
            }
        }

        val toggle = composeTestRule.onNodeWithTag("toggle_alarm_sound")
        toggle.performScrollTo()
        toggle.assertIsOn()
    }

    @Test
    fun notificationHelper_usesAlarmChannelAndInsistentFlagOnlyWhenEnabled() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val shadowNm = Shadows.shadowOf(notificationManager)

        NotificationHelper.showNotification(
            context = context,
            id = 101,
            title = "Normal",
            message = "Solo notificación",
            category = "General",
            playAlarmSound = false
        )
        val normalNotif = shadowNm.getNotification(101)
        assertNotNull(normalNotif)
        assertEquals(NotificationHelper.CHANNEL_ID, normalNotif.channelId)
        assertEquals(0, normalNotif.flags and Notification.FLAG_INSISTENT)

        NotificationHelper.showNotification(
            context = context,
            id = 102,
            title = "Alarma",
            message = "Con sonido de alarma",
            category = "General",
            playAlarmSound = true
        )
        val alarmNotif = shadowNm.getNotification(102)
        assertNotNull(alarmNotif)
        assertEquals(NotificationHelper.ALARM_CHANNEL_ID, alarmNotif.channelId)
        assertEquals(Notification.FLAG_INSISTENT, alarmNotif.flags and Notification.FLAG_INSISTENT)
        assertEquals(Notification.CATEGORY_ALARM, alarmNotif.category)
        assertTrue(alarmNotif.actions.any { it.title == "Silenciar" })

        // Dismiss action cancels the notification
        AlarmReceiver().onReceive(
            context,
            Intent(context, AlarmReceiver::class.java).apply {
                action = NotificationHelper.ACTION_DISMISS_ALARM
                putExtra("id", 102)
            }
        )
        assertNull(shadowNm.getNotification(102))
    }

    @Test
    fun voiceParser_onlyEnablesAlarmSoundWhenExplicitlyRequested() {
        val parser = SpanishRegexVoiceReminderParser()
        val now = 1_760_000_000_000L

        val normalDraft = parser.parse("Mañana a las 8 am comprar pan", now)
        assertFalse(normalDraft.playAlarmSound)

        val alarmDraft = parser.parse("Mañana a las 6 am despertar con sonido de alarma", now)
        assertTrue(alarmDraft.playAlarmSound)
        assertEquals("Despertar", alarmDraft.title)
    }
}
