package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.cloud.CloudReminder
import com.example.data.cloud.CloudSnapshotBatch
import com.example.data.database.ReminderDatabase
import com.example.data.model.Note
import com.example.data.model.OccurrenceIdentity
import com.example.data.model.OccurrenceTransfer
import com.example.data.model.Reminder
import com.example.ui.BackupResult
import com.example.ui.NoteViewModel
import com.example.ui.ReminderViewModel
import com.example.util.OccurrenceConflict
import com.example.util.OccurrenceConflictStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.concurrent.CountDownLatch

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AccountIsolationAndBackupRobolectricTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        resetAllState()
    }

    @After
    fun tearDown() {
        resetAllState()
    }

    private fun resetAllState() {
        try {
            val instanceField = ReminderDatabase::class.java.getDeclaredField("INSTANCE")
            instanceField.isAccessible = true
            val existing = instanceField.get(null) as? ReminderDatabase
            instanceField.set(null, null)
            existing?.close()
        } catch (_: Throwable) {
        }
        app.deleteDatabase("reminder_database")
        app.getSharedPreferences("occurrence_conflicts_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("notification_helper_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("sync_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        app.filesDir.listFiles { _, name -> name.startsWith("account_stash_") }?.forEach(File::delete)
        try {
            val loadedField = OccurrenceConflictStore::class.java.getDeclaredField("loaded")
            loadedField.isAccessible = true
            loadedField.setBoolean(OccurrenceConflictStore, false)
            OccurrenceConflictStore.load(app)
        } catch (_: Exception) {
        }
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
    fun backupRoundTripPreservesPendingOccurrenceTransfersAndConflicts() = runBlocking {
        val db = ReminderDatabase.getDatabase(app)
        val now = System.currentTimeMillis()
        val seriesCloudId = "series_backup_1"
        val occ1CloudId = OccurrenceIdentity.of(seriesCloudId, now - 3_600_000L)
        val occ2CloudId = OccurrenceIdentity.of(seriesCloudId, now - 1_800_000L)

        db.reminderDao().insertReminder(
            Reminder(
                title = "Tomar medicina backup",
                description = "Cada día",
                dateTimeMillis = now + 86_400_000L,
                isCompleted = false,
                category = "Salud",
                recurrenceType = "DAILY",
                recurrenceTimes = "08:00",
                cloudId = seriesCloudId
            )
        )
        db.reminderDao().insertReminder(
            Reminder(
                title = "Tomar medicina backup",
                description = "Cada día",
                dateTimeMillis = now - 3_600_000L,
                isCompleted = true,
                category = "Salud",
                recurrenceType = "ONCE",
                cloudId = occ1CloudId
            )
        )
        db.noteDao().insertNote(
            Note(
                title = "Indicaciones médicas",
                content = "Con desayuno",
                category = "Salud",
                createdAtMillis = now - 5_000L,
                cloudId = "note_alpha_1"
            )
        )
        db.occurrenceTransferDao().insert(
            OccurrenceTransfer(
                id = occ1CloudId,
                ownerId = "user_alpha",
                seriesCloudId = seriesCloudId,
                dueMillis = now - 3_600_000L,
                nextMillis = now - 1_800_000L,
                hasOccurrence = true,
                recurrenceType = "DAILY",
                recurrenceDaysOfWeek = "",
                recurrenceDayOfMonth = 0,
                recurrenceTimes = "08:00",
                includeOnHolidays = true,
                completionOverride = true,
                published = false
            )
        )
        db.occurrenceTransferDao().insert(
            OccurrenceTransfer(
                id = occ2CloudId,
                ownerId = "user_alpha",
                seriesCloudId = seriesCloudId,
                dueMillis = now - 1_800_000L,
                nextMillis = now + 86_400_000L,
                hasOccurrence = false,
                recurrenceType = "DAILY",
                recurrenceDaysOfWeek = "",
                recurrenceDayOfMonth = 0,
                recurrenceTimes = "08:00",
                includeOnHolidays = false,
                completionOverride = null,
                published = true
            )
        )
        val conflictTimestamp = now - 500L
        OccurrenceConflictStore.record(
            app,
            OccurrenceConflict(
                transferId = occ1CloudId,
                seriesCloudId = seriesCloudId,
                ownerId = "user_alpha",
                reason = "La serie fue editada en escritorio antes de publicar.",
                detectedAtMillis = conflictTimestamp
            )
        )

        val vm = ReminderViewModel(app, firestoreDb = null, currentUserId = "user_alpha")
        vm.awaitSyncSettingsLoaded()

        val exportLatch = CountDownLatch(1)
        lateinit var result: BackupResult
        vm.exportBackupDirectly {
            result = it
            exportLatch.countDown()
        }
        waitUntil { exportLatch.count == 0L }

        assertNull(result.error)
        assertEquals(2, result.remindersCount)
        assertEquals(1, result.notesCount)
        assertEquals(2, result.pendingTransfersCount)
        assertEquals(1, result.unresolvedConflictsCount)

        // Completely wipe all tables and prefs before restoring
        withContext(Dispatchers.IO) {
            db.clearAllTables()
        }
        app.getSharedPreferences("occurrence_conflicts_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("sync_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        val loadedField = OccurrenceConflictStore::class.java.getDeclaredField("loaded")
        loadedField.isAccessible = true
        loadedField.setBoolean(OccurrenceConflictStore, false)
        assertTrue(OccurrenceConflictStore.load(app).isEmpty())
        assertTrue(db.occurrenceTransferDao().getAllDirectly().isEmpty())

        val vmRestore = ReminderViewModel(app, firestoreDb = null, currentUserId = "user_alpha")
        val importLatch = CountDownLatch(1)
        var restoredR = 0
        var restoredN = 0
        vmRestore.importBackupFromJson(
            result.jsonString,
            onSuccess = { r, n ->
                restoredR = r
                restoredN = n
                importLatch.countDown()
            },
            onError = { fail("Unexpected backup restore error: $it") }
        )
        waitUntil { importLatch.count == 0L }

        assertEquals(2, restoredR)
        assertEquals(1, restoredN)

        val restoredSeries = db.reminderDao().getReminderByCloudId(seriesCloudId)
        val restoredOcc1 = db.reminderDao().getReminderByCloudId(occ1CloudId)
        val restoredNote = db.noteDao().getNoteByCloudId("note_alpha_1")
        assertNotNull(restoredSeries)
        assertNotNull(restoredOcc1)
        assertNotNull(restoredNote)
        assertTrue(restoredOcc1!!.isCompleted)

        val restoredTransfers = db.occurrenceTransferDao().forOwner("user_alpha")
        assertEquals(2, restoredTransfers.size)
        val t1 = restoredTransfers.first { it.id == occ1CloudId }
        assertEquals("user_alpha", t1.ownerId)
        assertEquals(seriesCloudId, t1.seriesCloudId)
        assertEquals(true, t1.completionOverride)
        assertFalse(t1.published)
        val t2 = restoredTransfers.first { it.id == occ2CloudId }
        assertNull(t2.completionOverride)
        assertTrue(t2.published)
        assertFalse(t2.includeOnHolidays)

        val restoredConflicts = OccurrenceConflictStore.load(app)
        assertEquals(1, restoredConflicts.size)
        assertEquals(occ1CloudId, restoredConflicts[0].transferId)
        assertEquals("user_alpha", restoredConflicts[0].ownerId)
        assertEquals("La serie fue editada en escritorio antes de publicar.", restoredConflicts[0].reason)
        assertEquals(conflictTimestamp, restoredConflicts[0].detectedAtMillis)
    }

    @Test
    fun accountSwitchIsolatesRemindersNotesTransfersAndConflictsWithoutDataLoss() = runBlocking {
        val db = ReminderDatabase.getDatabase(app)
        val now = System.currentTimeMillis()
        val aliceSeriesId = "alice_series_1"
        val aliceOccId = OccurrenceIdentity.of(aliceSeriesId, now - 60_000L)

        // Alice workspace with active series, pending occurrence, local unsynced reminder, note, transfer, conflict
        db.reminderDao().insertReminder(
            Reminder(
                title = "Serie Alice",
                description = "Diario",
                dateTimeMillis = now + 86_400_000L,
                recurrenceType = "DAILY",
                recurrenceTimes = "09:00",
                cloudId = aliceSeriesId
            )
        )
        db.reminderDao().insertReminder(
            Reminder(
                title = "Ocurrencia Alice",
                description = "Diario",
                dateTimeMillis = now - 60_000L,
                recurrenceType = "ONCE",
                cloudId = aliceOccId
            )
        )
        db.reminderDao().insertReminder(
            Reminder(
                title = "Local Alice sin cloudId",
                description = "Pendiente",
                dateTimeMillis = now + 3_600_000L,
                recurrenceType = "ONCE",
                cloudId = ""
            )
        )
        db.noteDao().insertNote(
            Note(
                title = "Nota privada Alice",
                content = "Confidencial",
                category = "Personal",
                createdAtMillis = now - 2_000L,
                cloudId = "alice_note_1"
            )
        )
        db.occurrenceTransferDao().insert(
            OccurrenceTransfer(
                id = aliceOccId,
                ownerId = "uid_alice",
                seriesCloudId = aliceSeriesId,
                dueMillis = now - 60_000L,
                nextMillis = now + 86_400_000L,
                hasOccurrence = true,
                recurrenceType = "DAILY",
                recurrenceDaysOfWeek = "",
                recurrenceDayOfMonth = 0,
                recurrenceTimes = "09:00",
                includeOnHolidays = true
            )
        )
        OccurrenceConflictStore.record(
            app,
            OccurrenceConflict(
                transferId = aliceOccId,
                seriesCloudId = aliceSeriesId,
                ownerId = "uid_alice",
                reason = "Conflicto Alice",
                detectedAtMillis = now
            )
        )

        val aliceVm = ReminderViewModel(app, firestoreDb = null, currentUserId = "uid_alice")
        val aliceNoteVm = NoteViewModel(app, firestoreDb = null, currentUserId = "uid_alice")
        aliceVm.awaitSyncSettingsLoaded()
        assertEquals(3, db.reminderDao().getAllRemindersDirectly().size)

        // Switch to Bob -> Room active workspace MUST isolate and hide all Alice items without deleting Alice transfers/conflicts
        val bobVm = ReminderViewModel(app, firestoreDb = null, currentUserId = "uid_bob")
        val bobNoteVm = NoteViewModel(app, firestoreDb = null, currentUserId = "uid_bob")
        bobVm.awaitSyncSettingsLoaded()
        waitUntil { db.reminderDao().getAllRemindersDirectly().isEmpty() && db.noteDao().getAllNotesDirectly().isEmpty() }

        assertTrue("Bob must never receive Alice's reminders", db.reminderDao().getAllRemindersDirectly().isEmpty())
        assertTrue("Bob must never receive Alice's notes", db.noteDao().getAllNotesDirectly().isEmpty())
        assertTrue("Bob must have zero transfers", db.occurrenceTransferDao().forOwner("uid_bob").isEmpty())
        assertTrue("Bob must see zero of Alice's conflicts", bobVm.occurrenceConflicts.first().isEmpty())

        // Alice's pending transfers & conflicts remain intact in outbox/conflict store
        assertEquals(1, db.occurrenceTransferDao().forOwner("uid_alice").size)
        assertEquals(1, OccurrenceConflictStore.load(app).count { it.ownerId == "uid_alice" })

        // Bob receives his own cloud reminder & adds his own note
        bobVm.reconcileCloudBatch(
            CloudSnapshotBatch(
                items = listOf(
                    CloudReminder(
                        id = "bob_rem_1",
                        userId = "uid_bob",
                        title = "Tarea Bob",
                        dateTimeMillis = now + 7_200_000L,
                        completed = false,
                        recurrenceType = "ONCE"
                    )
                ),
                isFromCache = false,
                hasPendingWrites = false
            )
        )
        bobNoteVm.addNote("Nota Bob", "Contenido Bob", "Trabajo")
        waitUntil {
            db.reminderDao().getAllRemindersDirectly().size == 1 &&
                db.noteDao().getAllNotesDirectly().size == 1
        }
        // Bob's reconciliation MUST NOT touch Alice's transfer or Alice's stashed occurrence!
        assertEquals(1, db.occurrenceTransferDao().forOwner("uid_alice").size)

        // Switch back to Alice -> Alice's full local state returns and Bob's state is stashed away!
        val aliceAgainVm = ReminderViewModel(app, firestoreDb = null, currentUserId = "uid_alice")
        NoteViewModel(app, firestoreDb = null, currentUserId = "uid_alice")
        aliceAgainVm.awaitSyncSettingsLoaded()
        waitUntil { db.reminderDao().getReminderByCloudId(aliceOccId) != null }

        val restoredAliceReminders = db.reminderDao().getAllRemindersDirectly()
        val restoredAliceNotes = db.noteDao().getAllNotesDirectly()
        assertEquals(3, restoredAliceReminders.size)
        assertNull("Bob's reminder must not remain in Alice's DB", restoredAliceReminders.firstOrNull { it.cloudId == "bob_rem_1" })
        assertNotNull(restoredAliceReminders.firstOrNull { it.cloudId == aliceSeriesId })
        assertNotNull(restoredAliceReminders.firstOrNull { it.cloudId == aliceOccId })
        assertNotNull(restoredAliceReminders.firstOrNull { it.title == "Local Alice sin cloudId" })

        assertEquals(1, restoredAliceNotes.size)
        assertEquals("alice_note_1", restoredAliceNotes[0].cloudId)
        assertEquals(1, db.occurrenceTransferDao().forOwner("uid_alice").size)
        assertEquals(1, aliceAgainVm.occurrenceConflicts.first().size)
    }

    @Test
    fun importingForeignBackupIntoSecondAccountCannotLeakOrAssignWrongOwner() = runBlocking {
        val db = ReminderDatabase.getDatabase(app)
        val now = System.currentTimeMillis()
        val seriesId = "alice_foreign_series"
        val occId = OccurrenceIdentity.of(seriesId, now - 60_000L)

        db.reminderDao().insertReminder(
            Reminder(
                title = "Serie privada Alice",
                description = "",
                dateTimeMillis = now + 86_400_000L,
                recurrenceType = "DAILY",
                recurrenceTimes = "10:00",
                cloudId = seriesId
            )
        )
        db.reminderDao().insertReminder(
            Reminder(
                title = "Ocurrencia privada Alice",
                description = "",
                dateTimeMillis = now - 60_000L,
                recurrenceType = "ONCE",
                cloudId = occId
            )
        )
        db.occurrenceTransferDao().insert(
            OccurrenceTransfer(
                id = occId,
                ownerId = "uid_alice",
                seriesCloudId = seriesId,
                dueMillis = now - 60_000L,
                nextMillis = now + 86_400_000L,
                hasOccurrence = true,
                recurrenceType = "DAILY",
                recurrenceDaysOfWeek = "",
                recurrenceDayOfMonth = 0,
                recurrenceTimes = "10:00",
                includeOnHolidays = true
            )
        )
        OccurrenceConflictStore.record(
            app,
            OccurrenceConflict(
                transferId = occId,
                seriesCloudId = seriesId,
                ownerId = "uid_alice",
                reason = "Conflicto en la nube",
                detectedAtMillis = now
            )
        )

        val aliceVm = ReminderViewModel(app, firestoreDb = null, currentUserId = "uid_alice")
        val exportLatch = CountDownLatch(1)
        lateinit var aliceBackup: BackupResult
        aliceVm.exportBackupDirectly {
            aliceBackup = it
            exportLatch.countDown()
        }
        waitUntil { exportLatch.count == 0L }

        withContext(Dispatchers.IO) {
            db.clearAllTables()
        }
        app.getSharedPreferences("occurrence_conflicts_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("notification_helper_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("sync_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        app.filesDir.listFiles { _, name -> name.startsWith("account_stash_") }?.forEach(File::delete)
        val loadedField = OccurrenceConflictStore::class.java.getDeclaredField("loaded")
        loadedField.isAccessible = true
        loadedField.setBoolean(OccurrenceConflictStore, false)
        OccurrenceConflictStore.load(app)

        // Bob is signed in and restores a backup originally exported from Alice
        val bobVm = ReminderViewModel(app, firestoreDb = null, currentUserId = "uid_bob")
        bobVm.awaitSyncSettingsLoaded()

        val importLatch = CountDownLatch(1)
        bobVm.importBackupFromJson(
            aliceBackup.jsonString,
            onSuccess = { _, _ -> importLatch.countDown() },
            onError = { fail("Unexpected error: $it") }
        )
        waitUntil { importLatch.count == 0L }

        // Bob must NOT inherit Alice's reminders, occurrence, transfer, or conflict
        assertTrue(db.reminderDao().getAllRemindersDirectly().isEmpty())
        assertTrue(db.occurrenceTransferDao().forOwner("uid_bob").isEmpty())
        assertTrue(bobVm.occurrenceConflicts.first().isEmpty())

        // Alice's transfer & conflict stayed scoped to uid_alice and restore cleanly when Alice signs in
        assertEquals(1, db.occurrenceTransferDao().forOwner("uid_alice").size)
        val aliceSignInVm = ReminderViewModel(app, firestoreDb = null, currentUserId = "uid_alice")
        aliceSignInVm.awaitSyncSettingsLoaded()
        waitUntil { db.reminderDao().getAllRemindersDirectly().size == 2 }
        assertNotNull(db.reminderDao().getReminderByCloudId(occId))
        assertEquals(1, aliceSignInVm.occurrenceConflicts.first().size)
    }
}
