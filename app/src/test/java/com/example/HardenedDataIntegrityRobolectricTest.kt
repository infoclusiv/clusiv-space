package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.database.ReminderDatabase
import com.example.data.model.Note
import com.example.data.model.OccurrenceIdentity
import com.example.data.model.Reminder
import com.example.ui.BackupResult
import com.example.ui.ReminderViewModel
import com.example.util.AccountSwitchGuard
import com.example.util.OccurrenceConflictStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HardenedDataIntegrityRobolectricTest {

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
            (instanceField.get(null) as? ReminderDatabase)?.close()
            instanceField.set(null, null)
        } catch (_: Throwable) {
        }
        app.deleteDatabase("reminder_database")
        app.getSharedPreferences("occurrence_conflicts_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("sync_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        app.filesDir.listFiles { _, name -> name.startsWith("account_stash_") || name.startsWith("account_transition_journal.json") }?.forEach(File::delete)
        AccountSwitchGuard.injectionFailurePoint = null
    }

    private inline fun waitUntil(timeoutMs: Long = 5000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            if (condition()) return
            Thread.sleep(25)
        }
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertTrue("Condition timed out after ${timeoutMs}ms", condition())
    }

    private suspend fun assertBothAccountsSurvive(point: String) {
        val db = ReminderDatabase.getDatabase(app)
        val now = System.currentTimeMillis()
        val alice = Reminder(title = "Alice", description = "Local only", dateTimeMillis = now + 3600000L,
            cloudId = "alice_1", imageUris = "content://test/alice")
        val aliceLocal = alice.copy(title = "Alice unsynced", cloudId = "", dateTimeMillis = now + 7200000L)
        val aliceNote = Note(title = "Alice note", content = "A", createdAtMillis = now, cloudId = "alice_note")
        val bob = alice.copy(title = "Bob", cloudId = "bob_1", imageUris = "content://test/bob")
        val bobNote = aliceNote.copy(title = "Bob note", content = "B", cloudId = "bob_note")
        AccountSwitchGuard.setActiveCloudUid(app, "uid_alice")
        db.reminderDao().insertReminder(alice)
        db.reminderDao().insertReminder(aliceLocal)
        db.noteDao().insertNote(aliceNote)
        AccountSwitchGuard.stashForeignBackupItems(app, "uid_bob", listOf(bob), listOf(bobNote))

        AccountSwitchGuard.injectionFailurePoint = point
        try {
            AccountSwitchGuard.ensureAccountScope(app, "uid_bob")
            fail("Expected failure at $point")
        } catch (e: IllegalStateException) {
            if (!e.message.orEmpty().contains(point)) throw e
        } finally {
            AccountSwitchGuard.injectionFailurePoint = null
        }

        AccountSwitchGuard.ensureAccountScope(app, "uid_bob")
        assertEquals("uid_bob", AccountSwitchGuard.activeCloudUid(app))
        assertEquals(listOf(bob), db.reminderDao().getAllRemindersDirectly().map { it.copy(id = 0) })
        assertEquals(listOf(bobNote), db.noteDao().getAllNotesDirectly().map { it.copy(id = 0) })

        AccountSwitchGuard.ensureAccountScope(app, "uid_alice")
        assertEquals("uid_alice", AccountSwitchGuard.activeCloudUid(app))
        assertEquals(setOf(alice, aliceLocal), db.reminderDao().getAllRemindersDirectly().map { it.copy(id = 0) }.toSet())
        assertEquals(2, db.reminderDao().getAllRemindersDirectly().size)
        assertEquals(listOf(aliceNote), db.noteDao().getAllNotesDirectly().map { it.copy(id = 0) })

        AccountSwitchGuard.ensureAccountScope(app, "uid_bob")
        assertEquals(listOf(bob), db.reminderDao().getAllRemindersDirectly().map { it.copy(id = 0) })
        assertEquals(listOf(bobNote), db.noteDao().getAllNotesDirectly().map { it.copy(id = 0) })
    }

    @Test
    fun crashSafeAccountSwitchingBeforeStash() = runBlocking {
        assertBothAccountsSurvive("BEFORE_STASH")
    }

    @Test
    fun crashSafeAccountSwitchingAfterStashBeforeWipe() = runBlocking {
        assertBothAccountsSurvive("AFTER_STASH_BEFORE_WIPE")
    }

    @Test
    fun crashSafeAccountSwitchingAfterWipeBeforeRestore() = runBlocking {
        assertBothAccountsSurvive("AFTER_WIPE_BEFORE_RESTORE")
    }

    @Test
    fun crashSafeAccountSwitchingAfterRestoreBeforeCommit() = runBlocking {
        assertBothAccountsSurvive("AFTER_RESTORE_BEFORE_COMMIT")
    }

    @Test
    fun atomicStashReplacementPreservesExistingAndNewRecords() = runBlocking {
        val uid = "uid_atomic_replace"
        val now = System.currentTimeMillis()
        val first = Reminder(title = "Primer recordatorio", description = "", dateTimeMillis = now, cloudId = "first_reminder")
        val second = Reminder(title = "Segundo recordatorio: café", description = "", dateTimeMillis = now + 60000L, cloudId = "second_reminder")
        val note = Note(title = "Nota", content = "Información", createdAtMillis = now, cloudId = "note_atomic")
        AccountSwitchGuard.stashForeignBackupItems(app, uid, listOf(first), emptyList())
        AccountSwitchGuard.stashForeignBackupItems(app, uid, listOf(second), listOf(note))
        val file = AccountSwitchGuard.stashFile(app, uid)
        val restored = AccountSwitchGuard.readStashStrict(file, uid)
        assertEquals(setOf(first, second), restored.reminders.toSet())
        assertEquals(2, restored.reminders.size)
        assertEquals(listOf(note), restored.notes)
        assertFalse(File(file.path + ".new").exists())
    }

    @Test
    fun corruptStashThrowsCorruptStashException() = runBlocking {
        val uid = "someuid"
        val stashFile = AccountSwitchGuard.stashFile(app, uid)
        stashFile.writeText("{ corrupted json structure ...")

        var caught = false
        try {
            AccountSwitchGuard.readStashStrict(stashFile, uid)
        } catch (e: AccountSwitchGuard.CorruptStashException) {
            caught = true
        }
        assertTrue("Corrupt stash must throw CorruptStashException", caught)
    }

    @Test
    fun emptyStashThrowsCorruptStashException() = runBlocking {
        val uid = "emptyuid"
        val stashFile = AccountSwitchGuard.stashFile(app, uid)
        stashFile.writeText("")

        var caught = false
        try {
            AccountSwitchGuard.readStashStrict(stashFile, uid)
        } catch (e: AccountSwitchGuard.CorruptStashException) {
            caught = true
        }
        assertTrue("Empty stash must throw CorruptStashException", caught)
    }

    @Test
    fun restartWithDifferentAuthenticatedAccountIsolatesData() = runBlocking {
        val db = ReminderDatabase.getDatabase(app)
        val now = System.currentTimeMillis()

        db.reminderDao().insertReminder(
            Reminder(title = "Task User 1", description = "", dateTimeMillis = now + 3600_000L, cloudId = "u1_rem")
        )
        AccountSwitchGuard.setActiveCloudUid(app, "user_1")

        AccountSwitchGuard.ensureAccountScope(app, "user_2")
        assertTrue(db.reminderDao().getAllRemindersDirectly().isEmpty())

        AccountSwitchGuard.ensureAccountScope(app, "user_1")
        val restored = db.reminderDao().getAllRemindersDirectly()
        assertEquals(1, restored.size)
        assertEquals("Task User 1", restored[0].title)
    }

    @Test
    fun idempotentBackupRestorationAvoidsDuplicatesAndPreservesCloudIds() = runBlocking {
        val db = ReminderDatabase.getDatabase(app)
        val now = System.currentTimeMillis()
        val seriesCloudId = "series_idempotent_1"
        val occCloudId = OccurrenceIdentity.of(seriesCloudId, now)

        db.reminderDao().insertReminder(
            Reminder(
                title = "Serie Original",
                description = "Desc",
                dateTimeMillis = now + 86_400_000L,
                recurrenceType = "DAILY",
                recurrenceTimes = "09:00",
                cloudId = seriesCloudId
            )
        )
        db.reminderDao().insertReminder(
            Reminder(
                title = "Ocurrencia Original",
                description = "",
                dateTimeMillis = now,
                recurrenceType = "ONCE",
                cloudId = occCloudId
            )
        )
        db.noteDao().insertNote(
            Note(
                title = "Nota Original",
                content = "Contenido",
                category = "General",
                createdAtMillis = now,
                cloudId = "note_idempotent_1"
            )
        )

        val vm = ReminderViewModel(app)
        val exportLatch = CountDownLatch(1)
        lateinit var backup: BackupResult
        vm.exportBackupDirectly {
            backup = it
            exportLatch.countDown()
        }
        waitUntil { exportLatch.count == 0L }
        assertNull(backup.error)

        val importLatch1 = CountDownLatch(1)
        var count1R = 0
        var count1N = 0
        vm.importBackupFromJson(
            backup.jsonString,
            onSuccess = { r, n ->
                count1R = r
                count1N = n
                importLatch1.countDown()
            },
            onError = { fail("Import error: $it") }
        )
        waitUntil { importLatch1.count == 0L }

        val countAfterFirstImport = db.reminderDao().getAllRemindersDirectly().size
        val notesAfterFirstImport = db.noteDao().getAllNotesDirectly().size

        val importLatch2 = CountDownLatch(1)
        var count2R = 0
        var count2N = 0
        vm.importBackupFromJson(
            backup.jsonString,
            onSuccess = { r, n ->
                count2R = r
                count2N = n
                importLatch2.countDown()
            },
            onError = { fail("Import error: $it") }
        )
        waitUntil { importLatch2.count == 0L }

        val countAfterSecondImport = db.reminderDao().getAllRemindersDirectly().size
        val notesAfterSecondImport = db.noteDao().getAllNotesDirectly().size

        assertEquals(countAfterFirstImport, countAfterSecondImport)
        assertEquals(notesAfterFirstImport, notesAfterSecondImport)
        assertEquals(seriesCloudId, db.reminderDao().getReminderByCloudId(seriesCloudId)?.cloudId)
    }

    @Test
    fun occurrenceIdentityProtectionBlocksRecurrenceConversion() = runBlocking {
        val db = ReminderDatabase.getDatabase(app)
        val now = System.currentTimeMillis()
        val seriesCloudId = "series_parent_1"
        val occCloudId = OccurrenceIdentity.of(seriesCloudId, now)

        val occId = db.reminderDao().insertReminder(
            Reminder(
                title = "Ocurrencia Materializada",
                description = "",
                dateTimeMillis = now,
                recurrenceType = "ONCE",
                cloudId = occCloudId
            )
        ).toInt()

        val vm = ReminderViewModel(app)
        val occ = db.reminderDao().getReminderById(occId)!!

        val resultLatch = CountDownLatch(1)
        var successResult = true
        vm.updateReminder(
            reminder = occ,
            title = "Ocurrencia Intentando Convertir",
            description = "",
            dateTimeMillis = now,
            category = "General",
            recurrenceType = "DAILY",
            recurrenceDaysOfWeek = "",
            recurrenceDayOfMonth = 0,
            recurrenceTimes = "08:00",
            onResult = { ok ->
                successResult = ok
                resultLatch.countDown()
            }
        )
        waitUntil { resultLatch.count == 0L }

        assertFalse("Converting materialized occurrence into series must be rejected", successResult)
        val reloaded = db.reminderDao().getReminderById(occId)!!
        assertEquals("ONCE", reloaded.recurrenceType)
        assertEquals(occCloudId, reloaded.cloudId)
    }
}
