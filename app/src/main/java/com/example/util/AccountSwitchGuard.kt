package com.example.util

import android.content.Context
import android.os.Build
import android.system.Os
import androidx.room.withTransaction
import com.example.data.database.ReminderDatabase
import com.example.data.model.Note
import com.example.data.model.Reminder
import androidx.annotation.VisibleForTesting
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

object AccountSwitchGuard {
    private const val PREFS_NAME = "sync_prefs"
    private const val KEY_ACTIVE_UID = "active_cloud_uid"
    private const val JOURNAL_FILENAME = "account_transition_journal.json"

    val mutex = Mutex()

    enum class TransitionState {
        IDLE,
        STASHING_PREVIOUS,
        STASH_COMMITTED,
        WIPING_CURRENT,
        RESTORING_INCOMING,
        COMMITTED
    }

    class CorruptStashException(message: String) : IllegalStateException(message)

    @VisibleForTesting
    var injectionFailurePoint: String? = null

    data class StashPayload(
        val reminders: List<Reminder>,
        val notes: List<Note>
    )

    fun activeCloudUid(context: Context): String? =
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_ACTIVE_UID, null)

    fun setActiveCloudUid(context: Context, uid: String?) {
        val editor = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
        if (uid.isNullOrBlank()) {
            editor.remove(KEY_ACTIVE_UID)
        } else {
            editor.putString(KEY_ACTIVE_UID, uid)
        }
        check(editor.commit()) { "No se pudo guardar el propietario local." }
    }

    fun seedDoneKey(uid: String?): String =
        if (uid.isNullOrBlank()) "initial_seed_done_v1" else "initial_seed_done_uid_${sha256Prefix(uid)}"

    private fun journalFile(context: Context): File =
        File(context.filesDir, JOURNAL_FILENAME)

    private fun writeJournal(context: Context, state: TransitionState, targetUid: String, previousUid: String?) {
        val obj = JSONObject().apply {
            put("state", state.name)
            put("targetUid", targetUid)
            put("previousUid", previousUid ?: "")
            put("timestamp", System.currentTimeMillis())
        }
        val file = journalFile(context)
        writeAtomic(file, obj.toString())
    }

    private fun readJournal(context: Context): Triple<TransitionState, String, String?>? {
        val file = journalFile(context)
        if (!hasStash(file)) return null
        return runCatching {
            val text = readCommitted(file)
            if (text.isBlank()) throw IllegalStateException("Empty transition journal")
            val obj = JSONObject(text)
            val state = TransitionState.valueOf(obj.getString("state"))
            val targetUid = obj.getString("targetUid")
            val previousUid = obj.getString("previousUid").takeIf { it.isNotBlank() }
            check(state != TransitionState.IDLE && targetUid.isNotBlank() &&
                previousUid != null && previousUid != targetUid) { "Invalid transition journal" }
            Triple(state, targetUid, previousUid)
        }.getOrElse {
            throw CorruptStashException("Corrupted transition journal: ${it.localizedMessage}")
        }
    }

    private fun clearJournal(context: Context) {
        val file = journalFile(context)
        deleteCommitted(file)
    }

    suspend fun ensureAccountScope(context: Context, newUid: String): Boolean {
        val app = context.applicationContext
        if (newUid.isBlank()) return false

        var cancelledReminders: List<Reminder> = emptyList()
        var restoredReminders: List<Reminder> = emptyList()
        var switchedOrRestored = false

        mutex.withLock {
            RecurringOccurrenceCoordinator.mutex.withLock {
                val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val db = ReminderDatabase.getDatabase(app)
                val reminderDao = db.reminderDao()
                val noteDao = db.noteDao()
                val transferDao = db.occurrenceTransferDao()

                // Recovery never destroys the previous workspace unless its durable stash exists.
                val journal = readJournal(app)
                if (journal != null) {
                    val (state, targetUid, previousUid) = journal
                    val activeUid = prefs.getString(KEY_ACTIVE_UID, null)
                    check(previousUid != null) { "Transición sin propietario previo." }
                    check(activeUid == previousUid || activeUid == targetUid) {
                        "Propietario ambiguo; recuperación detenida."
                    }
                    val incomingFile = stashFile(app, targetUid)
                    if (activeUid == targetUid) {
                        // The ownership commit follows the Room commit. Never replay over a committed DB.
                        deleteCommitted(incomingFile)
                        clearJournal(app)
                    } else if (state == TransitionState.STASHING_PREVIOUS) {
                        // The DB is still the previous account. Retry from the beginning without wiping.
                        clearJournal(app)
                    } else {
                        check(state != TransitionState.COMMITTED) { "Diario y propietario inconsistentes." }
                        readStashStrict(stashFile(app, previousUid), previousUid)
                        val incoming = if (hasStash(incomingFile)) readStashStrict(incomingFile, targetUid)
                            else StashPayload(emptyList(), emptyList())
                        // Replace, never merge: the interrupted Room transaction may or may not have committed.
                        db.withTransaction {
                            cancelledReminders = reminderDao.getAllRemindersDirectly()
                            cancelledReminders.forEach { reminderDao.deleteReminder(it) }
                            noteDao.getAllNotesDirectly().forEach { noteDao.deleteNote(it) }
                            restoredReminders = mergeStashIntoDbLocked(reminderDao, noteDao, incoming)
                        }
                        check(prefs.edit().putString(KEY_ACTIVE_UID, targetUid).commit()) {
                            "No se pudo confirmar el propietario restaurado."
                        }
                        deleteCommitted(incomingFile)
                        clearJournal(app)
                        switchedOrRestored = true
                    }
                }

                val recordedActiveUid = prefs.getString(KEY_ACTIVE_UID, null)
                val inferredOwner: String? = if (recordedActiveUid == null) {
                    val foreignOwners = transferDao.getAllDirectly()
                        .map { it.ownerId }
                        .filter { it.isNotBlank() && it != newUid }
                        .distinct()
                    if (foreignOwners.size == 1) {
                        foreignOwners.first()
                    } else {
                        null
                    }
                } else {
                    recordedActiveUid
                }

                if (inferredOwner == null || inferredOwner == newUid) {
                    val hasSeedV1 = prefs.getBoolean("initial_seed_done_v1", false)
                    val editor = prefs.edit().putString(KEY_ACTIVE_UID, newUid)
                    if (recordedActiveUid == null && hasSeedV1 && !prefs.contains(seedDoneKey(newUid))) {
                        editor.putBoolean(seedDoneKey(newUid), true)
                    }
                    check(editor.commit()) { "No se pudo confirmar el propietario local." }

                    val stashF = stashFile(app, newUid)
                    if (hasStash(stashF)) {
                        val stash = readStashStrict(stashF, newUid)
                        if (stash.reminders.isNotEmpty() || stash.notes.isNotEmpty()) {
                            restoredReminders = db.withTransaction {
                                mergeStashIntoDbLocked(reminderDao, noteDao, stash)
                            }
                            switchedOrRestored = restoredReminders.isNotEmpty() || stash.notes.isNotEmpty()
                        }
                        deleteCommitted(stashF)
                    }
                    return@withLock
                }

                // Account switch detected with persistent transactional journal protocol
                val previousUid = inferredOwner
                writeJournal(app, TransitionState.STASHING_PREVIOUS, newUid, previousUid)

                val newStashFile = stashFile(app, newUid)
                val incomingStash = if (hasStash(newStashFile)) readStashStrict(newStashFile, newUid) else StashPayload(emptyList(), emptyList())

                if (injectionFailurePoint == "BEFORE_STASH") {
                    throw IllegalStateException("Failure injection: BEFORE_STASH")
                }

                db.withTransaction {
                    val currentReminders = reminderDao.getAllRemindersDirectly()
                    val currentNotes = noteDao.getAllNotesDirectly()
                    cancelledReminders = currentReminders

                    run {
                        val prevFile = stashFile(app, previousUid)
                        val existingPrev = if (hasStash(prevFile)) readStashStrict(prevFile, previousUid) else StashPayload(emptyList(), emptyList())
                        val mergedPrev = StashPayload(
                            reminders = mergeReminders(existingPrev.reminders, currentReminders),
                            notes = mergeNotes(existingPrev.notes, currentNotes)
                        )
                        writeStashAtomic(prevFile, previousUid, mergedPrev)
                    }
                }

                writeJournal(app, TransitionState.STASH_COMMITTED, newUid, previousUid)

                if (injectionFailurePoint == "AFTER_STASH_BEFORE_WIPE") {
                    throw IllegalStateException("Failure injection: AFTER_STASH_BEFORE_WIPE")
                }

                writeJournal(app, TransitionState.WIPING_CURRENT, newUid, previousUid)

                db.withTransaction {
                    val currentReminders = reminderDao.getAllRemindersDirectly()
                    val currentNotes = noteDao.getAllNotesDirectly()
                    for (r in currentReminders) {
                        reminderDao.deleteReminder(r)
                    }
                    for (n in currentNotes) {
                        noteDao.deleteNote(n)
                    }
                }

                if (injectionFailurePoint == "AFTER_WIPE_BEFORE_RESTORE") {
                    throw IllegalStateException("Failure injection: AFTER_WIPE_BEFORE_RESTORE")
                }

                writeJournal(app, TransitionState.RESTORING_INCOMING, newUid, previousUid)

                db.withTransaction {
                    restoredReminders = incomingStash.reminders.map { item ->
                        val clean = item.copy(id = 0)
                        val id = reminderDao.insertReminder(clean).toInt()
                        clean.copy(id = id)
                    }
                    for (n in incomingStash.notes) {
                        noteDao.insertNote(n.copy(id = 0))
                    }
                }

                if (injectionFailurePoint == "AFTER_RESTORE_BEFORE_COMMIT") {
                    throw IllegalStateException("Failure injection: AFTER_RESTORE_BEFORE_COMMIT")
                }

                check(prefs.edit().putString(KEY_ACTIVE_UID, newUid).commit()) {
                    "No se pudo confirmar el nuevo propietario."
                }
                writeJournal(app, TransitionState.COMMITTED, newUid, previousUid)
                deleteCommitted(newStashFile)
                clearJournal(app)
                switchedOrRestored = true
            }
        }

        if (cancelledReminders.isNotEmpty()) {
            for (r in cancelledReminders) {
                AlarmScheduler.cancel(app, r)
                NotificationHelper.cancelNotification(app, r.id)
            }
        }
        if (restoredReminders.isNotEmpty()) {
            val now = System.currentTimeMillis()
            for (r in restoredReminders) {
                if (!r.isCompleted && (r.dateTimeMillis > now || r.recurrenceType != "ONCE")) {
                    AlarmScheduler.schedule(app, r, allowCatchUp = false)
                }
            }
        }
        return switchedOrRestored
    }

    suspend fun stashForeignBackupItems(
        context: Context,
        ownerId: String,
        reminders: List<Reminder>,
        notes: List<Note>
    ) {
        if (ownerId.isBlank() || (reminders.isEmpty() && notes.isEmpty())) return
        val app = context.applicationContext
        mutex.withLock {
            val file = stashFile(app, ownerId)
            val existing = if (hasStash(file)) readStashStrict(file, ownerId) else StashPayload(emptyList(), emptyList())
            val merged = StashPayload(
                reminders = mergeReminders(existing.reminders, reminders),
                notes = mergeNotes(existing.notes, notes)
            )
            writeStashAtomic(file, ownerId, merged)
        }
    }

    private suspend fun mergeStashIntoDbLocked(
        reminderDao: com.example.data.database.ReminderDao,
        noteDao: com.example.data.database.NoteDao,
        stash: StashPayload
    ): List<Reminder> {
        val inserted = mutableListOf<Reminder>()
        for (item in stash.reminders) {
            val existing = item.cloudId.takeIf { it.isNotBlank() }?.let { reminderDao.getReminderByCloudId(it) }
            if (existing == null) {
                val clean = item.copy(id = 0)
                val id = reminderDao.insertReminder(clean).toInt()
                inserted.add(clean.copy(id = id))
            }
        }
        for (n in stash.notes) {
            val existing = n.cloudId.takeIf { it.isNotBlank() }?.let { noteDao.getNoteByCloudId(it) }
            if (existing == null) {
                noteDao.insertNote(n.copy(id = 0))
            }
        }
        return inserted
    }

    private fun mergeReminders(existing: List<Reminder>, incoming: List<Reminder>): List<Reminder> {
        val byCloudId = existing.filter { it.cloudId.isNotBlank() }.associateBy { it.cloudId }.toMutableMap()
        val localWithoutCloudId = existing.filter { it.cloudId.isBlank() }.toMutableList()
        for (r in incoming) {
            val clean = r.copy(id = 0)
            if (clean.cloudId.isNotBlank()) {
                byCloudId[clean.cloudId] = clean
            } else if (localWithoutCloudId.none {
                    it.title == clean.title && it.dateTimeMillis == clean.dateTimeMillis && it.recurrenceType == clean.recurrenceType
                }
            ) {
                localWithoutCloudId.add(clean)
            }
        }
        return (byCloudId.values + localWithoutCloudId).toList()
    }

    private fun mergeNotes(existing: List<Note>, incoming: List<Note>): List<Note> {
        val byCloudId = existing.filter { it.cloudId.isNotBlank() }.associateBy { it.cloudId }.toMutableMap()
        val localWithoutCloudId = existing.filter { it.cloudId.isBlank() }.toMutableList()
        for (n in incoming) {
            val clean = n.copy(id = 0)
            if (clean.cloudId.isNotBlank()) {
                byCloudId[clean.cloudId] = clean
            } else if (localWithoutCloudId.none {
                    it.title == clean.title && it.content == clean.content && it.createdAtMillis == clean.createdAtMillis
                }
            ) {
                localWithoutCloudId.add(clean)
            }
        }
        return (byCloudId.values + localWithoutCloudId).toList()
    }

    fun stashFile(context: Context, uid: String): File =
        File(context.filesDir, "account_stash_${sha256Prefix(uid)}.json")

    fun sha256Prefix(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }.take(32)
    }

    private fun writeStashAtomic(file: File, ownerId: String, payload: StashPayload) {
        val root = JSONObject().apply {
            put("version", 1)
            put("ownerId", ownerId)
            put("reminders", JSONArray().apply {
                for (r in payload.reminders) {
                    put(JSONObject().apply {
                        put("title", r.title)
                        put("description", r.description)
                        put("dateTimeMillis", r.dateTimeMillis)
                        put("isCompleted", r.isCompleted)
                        put("category", r.category)
                        put("recurrenceType", r.recurrenceType)
                        put("recurrenceDaysOfWeek", r.recurrenceDaysOfWeek)
                        put("recurrenceDayOfMonth", r.recurrenceDayOfMonth)
                        put("recurrenceTimes", r.recurrenceTimes)
                        put("type", r.type)
                        put("includeOnHolidays", r.includeOnHolidays)
                        put("imageUris", r.imageUris)
                        put("playAlarmSound", r.playAlarmSound)
                        put("cloudId", r.cloudId)
                    })
                }
            })
            put("notes", JSONArray().apply {
                for (n in payload.notes) {
                    put(JSONObject().apply {
                        put("title", n.title)
                        put("content", n.content)
                        put("category", n.category)
                        put("createdAtMillis", n.createdAtMillis)
                        put("imageUris", n.imageUris)
                        put("cloudId", n.cloudId)
                    })
                }
            })
        }
        writeAtomic(file, root.toString())
    }

    private fun hasStash(file: File): Boolean =
        file.exists() || File(file.path + ".bak").exists()

    // The platform AtomicFile implementation can use File.renameTo, whose replacement
    // behavior differs on Windows (Robolectric). Require an atomic replacement explicitly.
    // No delete-then-rename or direct write fallback is allowed.
    private fun replaceAtomically(source: File, destination: File) {
        if (Build.VERSION.SDK_INT >= 26) {
            Files.move(source.toPath(), destination.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } else {
            // Android API 24-25: POSIX rename on the same filesystem is atomic.
            Os.rename(source.absolutePath, destination.absolutePath)
        }
    }

    private fun restoreLegacyBackup(file: File) {
        val backup = File(file.path + ".bak")
        if (backup.exists()) replaceAtomically(backup, file)
    }

    private fun readCommitted(file: File): String {
        restoreLegacyBackup(file)
        return file.readText(Charsets.UTF_8)
    }

    private fun deleteCommitted(file: File) {
        restoreLegacyBackup(file)
        // Discard incomplete staging before removing the committed file.
        val staged = File(file.path + ".new")
        check(!staged.exists() || staged.delete()) { "No se pudo limpiar ${staged.name}" }
        check(!file.exists() || file.delete()) { "No se pudo limpiar ${file.name}" }
        check(!hasStash(file)) { "El archivo sigue presente: ${file.name}" }
    }

    private fun writeAtomic(file: File, content: String) {
        restoreLegacyBackup(file)
        val staged = File(file.path + ".new")
        val bytes = content.toByteArray(Charsets.UTF_8)
        // Same directory ensures the staging and destination are on the same filesystem.
        // Close the handle before replacing the file, including on Windows.
        FileOutputStream(staged).use { stream ->
            stream.write(bytes)
            stream.flush()
            stream.fd.sync()
        }
        check(staged.readBytes().contentEquals(bytes)) {
            "No se pudo verificar la escritura temporal de ${file.name}"
        }
        replaceAtomically(staged, file)
        // If replacement fails, propagate the exception and do not advance the journal state.
        // Never remove the committed file on a verification failure.
        check(file.readBytes().contentEquals(bytes)) {
            "No se pudo verificar la escritura de ${file.name}"
        }
    }

    fun readStashStrict(file: File, expectedOwnerId: String? = null): StashPayload {
        if (!hasStash(file)) {
            throw CorruptStashException("Stash file does not exist: ${file.name}")
        }
        val text = try {
            readCommitted(file)
        } catch (e: Exception) {
            throw CorruptStashException("No se pudo leer ${file.name}: ${e.localizedMessage}")
        }
        if (text.isBlank()) {
            throw CorruptStashException("Stash file is empty: ${file.name}")
        }
        val root = try {
            JSONObject(text)
        } catch (e: Exception) {
            throw CorruptStashException("Corrupted stash JSON: ${e.localizedMessage}")
        }
        val ownerId = root.optString("ownerId", "").trim()
        if (ownerId.isBlank() || (expectedOwnerId != null && ownerId != expectedOwnerId)) {
            throw CorruptStashException("Stash owner ID mismatch: expected $expectedOwnerId, found $ownerId")
        }
        if (!root.has("reminders") || !root.has("notes")) {
            throw CorruptStashException("Stash JSON missing required keys")
        }
        val remArr = root.getJSONArray("reminders")
        val reminders = buildList(remArr.length()) {
            for (i in 0 until remArr.length()) {
                val obj = remArr.getJSONObject(i)
                add(
                    Reminder(
                        title = obj.getString("title"),
                        description = obj.optString("description", ""),
                        dateTimeMillis = obj.getLong("dateTimeMillis"),
                        isCompleted = obj.getBoolean("isCompleted"),
                        category = obj.optString("category", "General"),
                        recurrenceType = obj.optString("recurrenceType", "ONCE"),
                        recurrenceDaysOfWeek = obj.optString("recurrenceDaysOfWeek", ""),
                        recurrenceDayOfMonth = obj.optInt("recurrenceDayOfMonth", 0),
                        recurrenceTimes = obj.optString("recurrenceTimes", ""),
                        type = obj.optString("type", "REMINDER"),
                        includeOnHolidays = obj.optBoolean("includeOnHolidays", true),
                        imageUris = obj.optString("imageUris", ""),
                        playAlarmSound = obj.optBoolean("playAlarmSound", false),
                        cloudId = obj.optString("cloudId", "")
                    )
                )
            }
        }
        val noteArr = root.getJSONArray("notes")
        val notes = buildList(noteArr.length()) {
            for (i in 0 until noteArr.length()) {
                val obj = noteArr.getJSONObject(i)
                add(
                    Note(
                        title = obj.getString("title"),
                        content = obj.optString("content", ""),
                        category = obj.optString("category", "General"),
                        createdAtMillis = obj.getLong("createdAtMillis"),
                        imageUris = obj.optString("imageUris", ""),
                        cloudId = obj.optString("cloudId", "")
                    )
                )
            }
        }
        return StashPayload(reminders, notes)
    }
}
