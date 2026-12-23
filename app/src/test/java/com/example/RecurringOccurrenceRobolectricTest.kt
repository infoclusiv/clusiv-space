package com.example

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.cloud.CloudReminder
import com.example.data.database.ReminderDatabase
import com.example.data.model.Note
import com.example.data.model.OccurrenceIdentity
import com.example.data.model.OccurrenceTransfer
import com.example.data.model.Reminder
import com.example.receiver.AlarmReceiver
import com.example.receiver.BootReceiver
import com.example.ui.BackupResult
import com.example.ui.ReminderApp
import com.example.ui.ReminderViewModel
import com.example.ui.SearchRemindersScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.util.AlarmScheduler
import com.example.util.NotificationHelper
import com.example.util.OccurrenceConflict
import com.example.util.OccurrenceConflictStore
import com.example.util.RecurringOccurrenceCoordinator
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.Calendar
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RecurringOccurrenceRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        resetSingletonsAndStorage()
    }

    @After
    fun tearDown() {
        resetSingletonsAndStorage()
    }

    private fun resetSingletonsAndStorage() {
        try {
            val instanceField = ReminderDatabase::class.java.getDeclaredField("INSTANCE")
            instanceField.isAccessible = true
            val existing = instanceField.get(null) as? ReminderDatabase
            existing?.close()
            instanceField.set(null, null)
        } catch (_: Exception) {
        }
        app.deleteDatabase("reminder_database")
        app.getSharedPreferences("occurrence_conflicts_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("notification_helper_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("sync_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        try {
            val loadedField = OccurrenceConflictStore::class.java.getDeclaredField("loaded")
            loadedField.isAccessible = true
            loadedField.setBoolean(OccurrenceConflictStore, false)
            OccurrenceConflictStore.load(app)
        } catch (_: Exception) {
        }
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancelAll()
    }

    private inline fun waitUntil(timeoutMs: Long = 5000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper()
            if (condition()) return
            Thread.sleep(25)
        }
        ShadowLooper.idleMainLooper()
        assertTrue("Condition timed out after ${timeoutMs}ms", condition())
    }

    @Test
    fun roomMigration10To11PreservesAllUserDataAndSchema() = runBlocking {
        // 1. Build a real v10 SQLite database with legacy user data
        val config = SupportSQLiteOpenHelper.Configuration.builder(app)
            .name("reminder_database")
            .callback(object : SupportSQLiteOpenHelper.Callback(10) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE IF NOT EXISTS `reminders` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `description` TEXT NOT NULL, `dateTimeMillis` INTEGER NOT NULL, `isCompleted` INTEGER NOT NULL, `category` TEXT NOT NULL, `recurrenceType` TEXT NOT NULL, `recurrenceDaysOfWeek` TEXT NOT NULL, `recurrenceDayOfMonth` INTEGER NOT NULL, `recurrenceTimes` TEXT NOT NULL, `type` TEXT NOT NULL, `includeOnHolidays` INTEGER NOT NULL, `imageUris` TEXT NOT NULL, `playAlarmSound` INTEGER NOT NULL, `cloudId` TEXT NOT NULL)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_reminders_dateTimeMillis` ON `reminders` (`dateTimeMillis`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_reminders_isCompleted` ON `reminders` (`isCompleted`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_reminders_cloudId` ON `reminders` (`cloudId`)")
                    db.execSQL("CREATE TABLE IF NOT EXISTS `notes` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `content` TEXT NOT NULL, `category` TEXT NOT NULL, `createdAtMillis` INTEGER NOT NULL, `imageUris` TEXT NOT NULL, `cloudId` TEXT NOT NULL)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_createdAtMillis` ON `notes` (`createdAtMillis`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_category` ON `notes` (`category`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_cloudId` ON `notes` (`cloudId`)")
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()

        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        val rawDb = helper.writableDatabase
        rawDb.execSQL(
            """
            INSERT INTO reminders (
                id, title, description, dateTimeMillis, isCompleted, category,
                recurrenceType, recurrenceDaysOfWeek, recurrenceDayOfMonth, recurrenceTimes,
                type, includeOnHolidays, imageUris, playAlarmSound, cloudId
            ) VALUES (
                101, 'Medicina diaria', 'Tomar con agua', 1760000000000, 0, 'Salud',
                'DAILY', '', 0, '08:00,20:00',
                'REMINDER', 0, 'content://media/external/images/media/1|content://media/external/images/media/2', 1, 'cloud_series_101'
            )
            """.trimIndent()
        )
        rawDb.execSQL(
            """
            INSERT INTO reminders (
                id, title, description, dateTimeMillis, isCompleted, category,
                recurrenceType, recurrenceDaysOfWeek, recurrenceDayOfMonth, recurrenceTimes,
                type, includeOnHolidays, imageUris, playAlarmSound, cloudId
            ) VALUES (
                102, 'Entregar informe', 'Mensual contable', 1760500000000, 0, 'Trabajo',
                'MONTHLY', '', 15, '09:30',
                'TASK', 1, '', 0, 'cloud_task_102'
            )
            """.trimIndent()
        )
        rawDb.execSQL(
            """
            INSERT INTO notes (
                id, title, content, category, createdAtMillis, imageUris, cloudId
            ) VALUES (
                201, 'Receta médica', 'Indicaciones completas', 'Salud', 1759000000000,
                'content://media/external/images/media/9', 'cloud_note_201'
            )
            """.trimIndent()
        )
        rawDb.close()
        helper.close()

        // 2. Open with Room at version 11 using MIGRATION_10_11
        val migratedDb = ReminderDatabase.getDatabase(app)
        val reminders = migratedDb.reminderDao().getAllRemindersDirectly()
        val notes = migratedDb.noteDao().getAllNotesDirectly()

        assertEquals(2, reminders.size)
        val daily = reminders.first { it.id == 101 }
        assertEquals("Medicina diaria", daily.title)
        assertEquals("Salud", daily.category)
        assertEquals("DAILY", daily.recurrenceType)
        assertEquals("08:00,20:00", daily.recurrenceTimes)
        assertEquals(false, daily.includeOnHolidays)
        assertEquals(true, daily.playAlarmSound)
        assertEquals("content://media/external/images/media/1|content://media/external/images/media/2", daily.imageUris)
        assertEquals("cloud_series_101", daily.cloudId)

        val task = reminders.first { it.id == 102 }
        assertEquals("TASK", task.type)
        assertEquals("MONTHLY", task.recurrenceType)
        assertEquals(15, task.recurrenceDayOfMonth)

        assertEquals(1, notes.size)
        assertEquals("Receta médica", notes[0].title)
        assertEquals("content://media/external/images/media/9", notes[0].imageUris)
        assertEquals("cloud_note_201", notes[0].cloudId)

        // 3. Verify occurrence_transfers table is usable after migration
        val transfer = OccurrenceTransfer(
            id = OccurrenceIdentity.of("cloud_series_101", 1760000000000),
            ownerId = "user_1",
            seriesCloudId = "cloud_series_101",
            dueMillis = 1760000000000,
            nextMillis = 1760043200000,
            hasOccurrence = true,
            recurrenceType = "DAILY",
            recurrenceDaysOfWeek = "",
            recurrenceDayOfMonth = 0,
            recurrenceTimes = "08:00,20:00",
            includeOnHolidays = false
        )
        migratedDb.occurrenceTransferDao().insert(transfer)
        assertTrue(migratedDb.occurrenceTransferDao().isProtected("cloud_series_101"))
        assertTrue(migratedDb.occurrenceTransferDao().isProtected(transfer.id))
    }

    @Test
    fun alarmDeliveryMaterializesOccurrenceWithoutCompletingAndAdvancesSeries() = runBlocking {
        val db = ReminderDatabase.getDatabase(app)
        val dao = db.reminderDao()
        val now = System.currentTimeMillis()
        val due = now - 5_000L

        val seriesId = dao.insertReminder(
            Reminder(
                title = "Tomar vitamina",
                description = "Con desayuno",
                dateTimeMillis = due,
                isCompleted = false,
                category = "Salud",
                recurrenceType = "DAILY",
                recurrenceTimes = "08:00,20:00",
                includeOnHolidays = true
            )
        ).toInt()

        val intent = Intent(app, AlarmReceiver::class.java).apply {
            putExtra("id", seriesId)
            putExtra("scheduledDueMillis", due)
        }
        AlarmReceiver().onReceive(app, intent)

        waitUntil { dao.getAllRemindersDirectly().size == 2 }

        val all = dao.getAllRemindersDirectly()
        val series = all.first { it.id == seriesId }
        val occurrence = all.first { it.id != seriesId }

        // Series stayed active and advanced to next occurrence
        assertFalse(series.isCompleted)
        assertEquals("DAILY", series.recurrenceType)
        assertTrue(series.dateTimeMillis > due)

        // Materialized occurrence is an uncompleted ONCE item at original due time
        assertEquals("ONCE", occurrence.recurrenceType)
        assertFalse(occurrence.isCompleted)
        assertEquals(due, occurrence.dateTimeMillis)
        assertEquals("Tomar vitamina", occurrence.title)

        // Notification was posted against the occurrence ID, NOT the series ID
        val nm = shadowOf(app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
        assertNotNull(nm.getNotification(occurrence.id))
        assertNull(nm.getNotification(seriesId))
    }

    @Test
    fun duplicateAlarmDeliveryProducesOnlyOneOccurrence() = runBlocking {
        val db = ReminderDatabase.getDatabase(app)
        val dao = db.reminderDao()
        val due = System.currentTimeMillis() - 10_000L

        val seriesId = dao.insertReminder(
            Reminder(
                title = "Pausa activa",
                description = "",
                dateTimeMillis = due,
                recurrenceType = "DAILY",
                recurrenceTimes = "10:00"
            )
        ).toInt()

        val receiver = AlarmReceiver()
        val intent1 = Intent(app, AlarmReceiver::class.java).apply {
            putExtra("id", seriesId)
            putExtra("scheduledDueMillis", due)
        }
        val intent2 = Intent(app, AlarmReceiver::class.java).apply {
            putExtra("id", seriesId)
            putExtra("scheduledDueMillis", due)
        }

        receiver.onReceive(app, intent1)
        receiver.onReceive(app, intent2)

        waitUntil { dao.getAllRemindersDirectly().size == 2 }
        // Give any concurrent second coroutine time to finish
        Thread.sleep(150)
        assertEquals(2, dao.getAllRemindersDirectly().size)
    }

    @Test
    fun completingOccurrenceFromNotificationLeavesSeriesActiveAndAllowsNextRecurrence() = runBlocking {
        val db = ReminderDatabase.getDatabase(app)
        val dao = db.reminderDao()
        val baseCal = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, -1)
            set(Calendar.HOUR_OF_DAY, 9)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val firstDue = baseCal.timeInMillis

        val seriesId = dao.insertReminder(
            Reminder(
                title = "Revisar presión",
                description = "",
                dateTimeMillis = firstDue,
                recurrenceType = "DAILY",
                recurrenceTimes = "09:00,21:00"
            )
        ).toInt()

        // Fire first occurrence
        val split1 = RecurringOccurrenceCoordinator.split(app, seriesId, firstDue)
        assertNotNull(split1)
        val occ1 = split1!!.occurrence!!
        NotificationHelper.showNotification(app, occ1.id, occ1.title, "", occ1.category)

        // Attempt legacy MARK_COMPLETED on series ID -> must NOT complete the series
        AlarmReceiver().onReceive(
            app,
            Intent(app, AlarmReceiver::class.java).apply {
                action = "com.example.action.MARK_COMPLETED"
                putExtra("id", seriesId)
            }
        )
        Thread.sleep(150)
        assertFalse(dao.getReminderById(seriesId)!!.isCompleted)

        // Complete occurrence 1 directly from notification action
        AlarmReceiver().onReceive(
            app,
            Intent(app, AlarmReceiver::class.java).apply {
                action = "com.example.action.MARK_COMPLETED"
                putExtra("id", occ1.id)
            }
        )
        waitUntil { dao.getReminderById(occ1.id)?.isCompleted == true }

        // Series remains uncompleted & scheduled for next recurrence
        val seriesAfterOcc1 = dao.getReminderById(seriesId)!!
        assertFalse(seriesAfterOcc1.isCompleted)
        assertTrue(seriesAfterOcc1.dateTimeMillis > firstDue)

        // Notification for occ1 was cancelled
        val nm = shadowOf(app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
        assertNull(nm.getNotification(occ1.id))

        // Fire second occurrence while third is scheduled; also verify previous incomplete ones remain independent
        val secondDue = seriesAfterOcc1.dateTimeMillis
        if (secondDue <= System.currentTimeMillis()) {
            val split2 = RecurringOccurrenceCoordinator.split(app, seriesId, secondDue)!!
            val occ2 = split2.occurrence!!
            assertFalse(occ2.isCompleted)
            assertTrue(dao.getReminderById(occ1.id)!!.isCompleted)
            assertFalse(dao.getReminderById(seriesId)!!.isCompleted)
        }
    }

    @Test
    fun receivingNextRecurrenceWhilePreviousOccurrencesRemainIncomplete() = runBlocking {
        val db = ReminderDatabase.getDatabase(app)
        val dao = db.reminderDao()
        val now = System.currentTimeMillis()
        val due1 = now - 12L * 60 * 60 * 1000L // 12 hours ago (09:00 / earlier)
        val c1 = Calendar.getInstance().apply {
            timeInMillis = due1
            set(Calendar.HOUR_OF_DAY, 8)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val firstDue = c1.timeInMillis

        val seriesId = dao.insertReminder(
            Reminder(
                title = "Tomar agua",
                description = "",
                dateTimeMillis = firstDue,
                recurrenceType = "DAILY",
                recurrenceTimes = "08:00,08:05"
            )
        ).toInt()

        val split1 = RecurringOccurrenceCoordinator.split(app, seriesId, firstDue)!!
        val occ1 = split1.occurrence!!
        val secondDue = split1.next.dateTimeMillis
        assertTrue(secondDue <= System.currentTimeMillis())

        val split2 = RecurringOccurrenceCoordinator.split(app, seriesId, secondDue)!!
        val occ2 = split2.occurrence!!

        // Both occurrences remain uncompleted independently alongside the active series
        val all = dao.getAllRemindersDirectly()
        assertEquals(3, all.size)
        assertFalse(dao.getReminderById(occ1.id)!!.isCompleted)
        assertFalse(dao.getReminderById(occ2.id)!!.isCompleted)
        assertFalse(dao.getReminderById(seriesId)!!.isCompleted)
        assertTrue(dao.getReminderById(seriesId)!!.dateTimeMillis > secondDue)
    }

    @Test
    fun signedOutCloudSeriesDoesNotTriggerInfiniteCatchUpAlarmLoop() = runBlocking {
        val db = ReminderDatabase.getDatabase(app)
        val dao = db.reminderDao()
        val pastDue = System.currentTimeMillis() - 60_000L

        val seriesId = dao.insertReminder(
            Reminder(
                title = "Serie en la nube",
                description = "",
                dateTimeMillis = pastDue,
                recurrenceType = "DAILY",
                recurrenceTimes = "09:00",
                cloudId = "cloud_series_signed_out"
            )
        ).toInt()

        AlarmReceiver().onReceive(
            app,
            Intent(app, AlarmReceiver::class.java).apply {
                putExtra("id", seriesId)
                putExtra("scheduledDueMillis", pastDue)
            }
        )
        Thread.sleep(150)
        ShadowLooper.idleMainLooper()

        // Signed-out cloud series must NOT split and must NOT schedule a 1s catch-up alarm loop
        assertEquals(1, dao.getAllRemindersDirectly().size)
        val alarmManager = shadowOf(app.getSystemService(Context.ALARM_SERVICE) as AlarmManager)
        assertEquals(0, alarmManager.scheduledAlarms.size)
    }

    @Test
    fun bootReceiverCatchesUpMissedRecurrencesAndPreservesOverdueOccurrences() = runBlocking {
        val db = ReminderDatabase.getDatabase(app)
        val dao = db.reminderDao()
        val twoDaysAgo = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, -2)
            set(Calendar.HOUR_OF_DAY, 7)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val seriesId = dao.insertReminder(
            Reminder(
                title = "Ejercicio matutino",
                description = "",
                dateTimeMillis = twoDaysAgo,
                recurrenceType = "DAILY",
                recurrenceTimes = "07:00"
            )
        ).toInt()

        val overdueOnceId = dao.insertReminder(
            Reminder(
                title = "Cita pendiente vencida",
                description = "",
                dateTimeMillis = System.currentTimeMillis() - 3_600_000L,
                recurrenceType = "ONCE",
                isCompleted = false
            )
        ).toInt()

        BootReceiver.checkMissedAndScheduleReminders(app, forceReschedule = true)

        val all = dao.getAllRemindersDirectly()
        val series = all.first { it.id == seriesId }
        assertTrue("Series should catch up to the future", series.dateTimeMillis > System.currentTimeMillis())

        val occurrences = all.filter { it.title == "Ejercicio matutino" && it.id != seriesId }
        assertTrue("Missed occurrences should be materialized", occurrences.size >= 2)
        assertTrue(occurrences.all { !it.isCompleted && it.recurrenceType == "ONCE" })

        val overdueOnce = all.first { it.id == overdueOnceId }
        assertFalse(overdueOnce.isCompleted)
        assertTrue(AlarmScheduler.isScheduled(app, seriesId))
    }

    @Test
    fun overdueIncompleteRemindersRemainInProximosAndSearchProximos() = runBlocking {
        val db = ReminderDatabase.getDatabase(app)
        val dao = db.reminderDao()
        val pastDue = System.currentTimeMillis() - 7_200_000L
        dao.insertReminder(
            Reminder(
                title = "Factura vencida",
                description = "Pagar hoy",
                dateTimeMillis = pastDue,
                isCompleted = false,
                recurrenceType = "ONCE"
            )
        )
        dao.insertReminder(
            Reminder(
                title = "Factura pagada",
                description = "Listo",
                dateTimeMillis = pastDue,
                isCompleted = true,
                recurrenceType = "ONCE"
            )
        )

        val initialReminders = dao.getAllRemindersDirectly()
        val viewModel = ReminderViewModel(app)
        composeTestRule.setContent {
            MyApplicationTheme {
                SearchRemindersScreen(
                    reminders = initialReminders,
                    searchQuery = "Factura",
                    searchScopeTab = "Próximos",
                    onSearchScopeTabChange = {},
                    onClearQuery = {},
                    currentTimeMillis = System.currentTimeMillis(),
                    onEditReminderClick = {},
                    viewModel = viewModel
                )
            }
        }

        composeTestRule.onNodeWithText("Factura vencida").assertIsDisplayed()
        composeTestRule.onNodeWithText("Factura pagada").assertDoesNotExist()
    }

    @Test
    fun conflictStoreAndUiCardDisplayAndResolveConflicts() {
        val conflict = OccurrenceConflict(
            transferId = OccurrenceIdentity.of("series_1", 1000L),
            seriesCloudId = "series_1",
            ownerId = "user_abc",
            reason = "La serie cambió en la nube antes de publicar esta ocurrencia.",
            detectedAtMillis = System.currentTimeMillis()
        )
        OccurrenceConflictStore.record(app, conflict)

        // Force reload from disk to prove durability across restarts
        val loadedField = OccurrenceConflictStore::class.java.getDeclaredField("loaded")
        loadedField.isAccessible = true
        loadedField.setBoolean(OccurrenceConflictStore, false)
        val reloaded = OccurrenceConflictStore.load(app)
        assertEquals(1, reloaded.size)
        assertEquals(conflict.transferId, reloaded[0].transferId)

        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val viewModel = ReminderViewModel(app, firestoreDb = null, currentUserId = "user_abc")
        composeTestRule.setContent {
            MyApplicationTheme {
                ReminderApp(viewModel = viewModel)
            }
        }

        composeTestRule.onNodeWithTag("occurrence_conflict_card_${conflict.transferId}").assertIsDisplayed()
        composeTestRule.onNodeWithTag("conflict_discard_button_${conflict.transferId}").performClick()
        composeTestRule.waitForIdle()

        waitUntil { OccurrenceConflictStore.load(app).isEmpty() }
    }

    @Test
    fun backupExportAndImportPreservesOccurrencesAttachmentsAndRecurrenceSettings() = runBlocking {
        val db = ReminderDatabase.getDatabase(app)
        val now = System.currentTimeMillis()
        val pastDue = now - 3_600_000L

        db.reminderDao().insertReminder(
            Reminder(
                title = "Serie semanal",
                description = "Reunión",
                dateTimeMillis = now + 86_400_000L,
                isCompleted = false,
                category = "Trabajo",
                recurrenceType = "WEEKLY",
                recurrenceDaysOfWeek = "2,4",
                recurrenceTimes = "2-09:00,4-14:00",
                type = "REMINDER",
                includeOnHolidays = false,
                imageUris = "content://img/1",
                playAlarmSound = true
            )
        )
        db.reminderDao().insertReminder(
            Reminder(
                title = "Ocurrencia vencida sin completar",
                description = "",
                dateTimeMillis = pastDue,
                isCompleted = false,
                category = "Trabajo",
                recurrenceType = "ONCE",
                type = "TASK"
            )
        )
        db.noteDao().insertNote(
            Note(
                title = "Nota respaldo",
                content = "Contenido importante",
                category = "Personal",
                createdAtMillis = now - 10_000L,
                imageUris = "content://img/note1"
            )
        )

        val vm = ReminderViewModel(app)
        val exportLatch = CountDownLatch(1)
        lateinit var backupResult: BackupResult
        vm.exportBackupDirectly {
            backupResult = it
            exportLatch.countDown()
        }
        waitUntil { exportLatch.count == 0L }

        assertNull(backupResult.error)
        assertEquals(2, backupResult.remindersCount)
        assertEquals(2, backupResult.activeCount) // Overdue incomplete occurrence MUST count as active
        assertEquals(0, backupResult.historyCount)
        assertEquals(1, backupResult.notesCount)

        // Wipe DB and restore from JSON backup
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            db.clearAllTables()
        }
        assertEquals(0, db.reminderDao().getAllRemindersDirectly().size)

        val importLatch = CountDownLatch(1)
        var importedR = 0
        var importedN = 0
        vm.importBackupFromJson(
            backupResult.jsonString,
            onSuccess = { r, n ->
                importedR = r
                importedN = n
                importLatch.countDown()
            },
            onError = { fail("Unexpected restore error: $it") }
        )
        waitUntil { importLatch.count == 0L }

        assertEquals(2, importedR)
        assertEquals(1, importedN)

        val restoredReminders = db.reminderDao().getAllRemindersDirectly()
        val restoredSeries = restoredReminders.first { it.title == "Serie semanal" }
        assertEquals("WEEKLY", restoredSeries.recurrenceType)
        assertEquals("2,4", restoredSeries.recurrenceDaysOfWeek)
        assertEquals("2-09:00,4-14:00", restoredSeries.recurrenceTimes)
        assertFalse(restoredSeries.includeOnHolidays)
        assertTrue(restoredSeries.playAlarmSound)
        assertEquals("content://img/1", restoredSeries.imageUris)

        val restoredOcc = restoredReminders.first { it.title == "Ocurrencia vencida sin completar" }
        assertFalse(restoredOcc.isCompleted)
        assertEquals("TASK", restoredOcc.type)

        val restoredNotes = db.noteDao().getAllNotesDirectly()
        assertEquals(1, restoredNotes.size)
        assertEquals("content://img/note1", restoredNotes[0].imageUris)
    }

    @Test
    fun cloudReminderPayloadMatchesFirestoreRulesKeys() {
        val occId = OccurrenceIdentity.of("series_123", 1760000000000L)
        val reminder = Reminder(
            title = "Medicamento",
            description = "1 pastilla",
            dateTimeMillis = 1760000000000L,
            isCompleted = false,
            category = "Salud",
            recurrenceType = "ONCE",
            cloudId = occId
        )
        val createMap = CloudReminder.toCreateMap("uid_test", reminder)
        val expectedCreateKeys = setOf(
            "userId", "title", "description", "dateTimeMillis",
            "completed", "category", "recurrenceType",
            "recurrenceDaysOfWeek", "recurrenceDayOfMonth",
            "recurrenceTimes", "type", "includeOnHolidays",
            "playAlarmSound", "createdAt", "updatedAt"
        )
        assertEquals(expectedCreateKeys, createMap.keys)
        assertFalse("Must never include @DocumentId id field", createMap.containsKey("id"))

        val updateMap = CloudReminder.toUpdateMap(reminder)
        assertFalse(updateMap.containsKey("createdAt"))
        assertFalse(updateMap.containsKey("userId"))
        assertFalse(updateMap.containsKey("id"))
    }

    @Test
    fun completingOccurrenceFromDesktopMarksOnlyOccurrenceCompletedAndKeepsSeriesActive() = runBlocking {
        val db = ReminderDatabase.getDatabase(app)
        val dao = db.reminderDao()
        val now = System.currentTimeMillis()
        val due = now - 60_000L
        val nextDue = now + 86_400_000L
        val seriesCloudId = "series_desktop_1"
        val occCloudId = OccurrenceIdentity.of(seriesCloudId, due)

        val seriesId = dao.insertReminder(
            Reminder(
                title = "Tomar medicina",
                description = "Diario",
                dateTimeMillis = nextDue,
                isCompleted = false,
                category = "Salud",
                recurrenceType = "DAILY",
                recurrenceTimes = "09:00",
                cloudId = seriesCloudId
            )
        ).toInt()
        val occId = dao.insertReminder(
            Reminder(
                title = "Tomar medicina",
                description = "Diario",
                dateTimeMillis = due,
                isCompleted = false,
                category = "Salud",
                recurrenceType = "ONCE",
                cloudId = occCloudId
            )
        ).toInt()

        NotificationHelper.showNotification(app, occId, "Tomar medicina", "Diario", "Salud")
        val vm = ReminderViewModel(app, firestoreDb = null, currentUserId = "uid_desktop")

        // FlowSpace marks ONLY the occurrence completed in Firestore
        val cloudSeries = CloudReminder(
            id = seriesCloudId,
            userId = "uid_desktop",
            title = "Tomar medicina",
            description = "Diario",
            dateTimeMillis = nextDue,
            completed = false,
            category = "Salud",
            recurrenceType = "DAILY",
            recurrenceTimes = "09:00"
        )
        val cloudOccurrenceCompleted = CloudReminder(
            id = occCloudId,
            userId = "uid_desktop",
            title = "Tomar medicina",
            description = "Diario",
            dateTimeMillis = due,
            completed = true,
            category = "Salud",
            recurrenceType = "ONCE"
        )
        vm.reconcileCloudBatch(
            com.example.data.cloud.CloudSnapshotBatch(
                items = listOf(cloudSeries, cloudOccurrenceCompleted),
                isFromCache = false,
                hasPendingWrites = false
            )
        )

        val updatedOcc = dao.getReminderById(occId)!!
        val updatedSeries = dao.getReminderById(seriesId)!!
        assertTrue("Desktop completion must complete the occurrence locally", updatedOcc.isCompleted)
        assertFalse("Desktop completion of occurrence must NOT complete series", updatedSeries.isCompleted)
        assertEquals(nextDue, updatedSeries.dateTimeMillis)
        val nm = shadowOf(app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
        assertNull("Notification for desktop-completed occurrence should be cancelled", nm.getNotification(occId))
    }

    @Test
    fun staleCachedSnapshotsNeverOverwritePendingOccurrenceTransfers() = runBlocking {
        val db = ReminderDatabase.getDatabase(app)
        val dao = db.reminderDao()
        val transferDao = db.occurrenceTransferDao()
        val now = System.currentTimeMillis()
        val due = now - 60_000L
        val nextDue = now + 86_400_000L
        val seriesCloudId = "series_offline_cache"
        val occCloudId = OccurrenceIdentity.of(seriesCloudId, due)

        dao.insertReminder(
            Reminder(
                title = "Serie offline",
                description = "",
                dateTimeMillis = nextDue,
                isCompleted = false,
                recurrenceType = "DAILY",
                recurrenceTimes = "10:00",
                cloudId = seriesCloudId
            )
        )
        dao.insertReminder(
            Reminder(
                title = "Serie offline",
                description = "",
                dateTimeMillis = due,
                isCompleted = false,
                recurrenceType = "ONCE",
                cloudId = occCloudId
            )
        )
        transferDao.insert(
            OccurrenceTransfer(
                id = occCloudId,
                ownerId = "uid_offline",
                seriesCloudId = seriesCloudId,
                dueMillis = due,
                nextMillis = nextDue,
                hasOccurrence = true,
                recurrenceType = "DAILY",
                recurrenceDaysOfWeek = "",
                recurrenceDayOfMonth = 0,
                recurrenceTimes = "10:00",
                includeOnHolidays = true,
                published = true
            )
        )

        val vm = ReminderViewModel(app, firestoreDb = null, currentUserId = "uid_offline")

        // Stale cache snapshot with old due date and missing occurrence
        val staleSeries = CloudReminder(
            id = seriesCloudId,
            userId = "uid_offline",
            title = "Serie offline",
            description = "",
            dateTimeMillis = due,
            completed = false,
            recurrenceType = "DAILY",
            recurrenceTimes = "10:00"
        )
        vm.reconcileCloudBatch(
            com.example.data.cloud.CloudSnapshotBatch(
                items = listOf(staleSeries),
                isFromCache = true,
                hasPendingWrites = false
            )
        )

        // Outbox & local occurrence & advanced series must remain protected
        assertNotNull(transferDao.get(occCloudId))
        assertNotNull(dao.getReminderByCloudId(occCloudId))
        assertEquals(nextDue, dao.getReminderByCloudId(seriesCloudId)!!.dateTimeMillis)

        // Now server confirms both advanced series & created occurrence -> outbox acknowledged & cleared
        val confirmedSeries = staleSeries.copy(dateTimeMillis = nextDue)
        val confirmedOcc = CloudReminder(
            id = occCloudId,
            userId = "uid_offline",
            title = "Serie offline",
            description = "",
            dateTimeMillis = due,
            completed = false,
            recurrenceType = "ONCE"
        )
        vm.reconcileCloudBatch(
            com.example.data.cloud.CloudSnapshotBatch(
                items = listOf(confirmedSeries, confirmedOcc),
                isFromCache = false,
                hasPendingWrites = false
            )
        )
        assertNull("Confirmed server snapshot should clean up published outbox row", transferDao.get(occCloudId))

        // Recreate the race where desktop deletes before the phone acknowledges publication.
        transferDao.insert(OccurrenceTransfer(occCloudId, "uid_offline", seriesCloudId, due,
            nextDue, true, "DAILY", "", 0, "10:00", true, published = true))
        val removed = com.example.data.cloud.CloudSnapshotBatch(listOf(confirmedSeries), false, false)
        vm.reconcileCloudBatch(removed.copy(isFromCache = true))
        vm.reconcileCloudBatch(removed.copy(hasPendingWrites = true))
        assertNotNull(dao.getReminderByCloudId(occCloudId))
        vm.reconcileCloudBatch(removed)
        assertNull(dao.getReminderByCloudId(occCloudId))
        assertNull(transferDao.get(occCloudId))
        assertEquals(nextDue, dao.getReminderByCloudId(seriesCloudId)!!.dateTimeMillis)
    }
}
