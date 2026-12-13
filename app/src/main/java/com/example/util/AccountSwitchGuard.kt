package com.example.util

import android.content.Context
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

    private data class StashPayload(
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
        editor.apply()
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
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(obj.toString())
        tmp.renameTo(file)
    }

    private fun readJournal(context: Context): Triple<TransitionState, String, String?>? {
        val file = journalFile(context)
        if (!file.exists()) return null
        return runCatching {
            val obj = JSONObject(file.readText())
            val state = TransitionState.valueOf(obj.optString("state", "IDLE"))
            val targetUid = obj.optString("targetUid", "")
            val previousUid = obj.optString("previousUid", "").takeIf { it.isNotBlank() }
            Triple(state, targetUid, previousUid)
        }.getOrNull()
    }

    private fun clearJournal(context: Context) {
        journalFile(context).delete()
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

                // 1. Recover any interrupted transition from journal first
                val journal = readJournal(app)
                if (journal != null && journal.first != TransitionState.IDLE && journal.first != TransitionState.COMMITTED) {
                    if (journal.first == TransitionState.STASHING_PREVIOUS) {
                        clearJournal(app)
                    } else {
                        val recoveryTarget = journal.second
                        if (recoveryTarget == newUid) {
                            val stash = try {
                                readStashStrict(stashFile(app, newUid))
                            } catch (e: CorruptStashException) {
                                StashPayload(emptyList(), emptyList())
                            }
                            if (stash.reminders.isNotEmpty() || stash.notes.isNotEmpty()) {
                                restoredReminders = db.withTransaction {
                                    mergeStashIntoDbLocked(reminderDao, noteDao, stash)
                                }
                                switchedOrRestored = true
                            }
                            stashFile(app, newUid).delete()
                            clearJournal(app)
                            prefs.edit().putString(KEY_ACTIVE_UID, newUid).apply()
                        } else {
                            clearJournal(app)
                        }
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
                    editor.apply()

                    val stashFile = stashFile(app, newUid)
                    if (stashFile.exists()) {
                        val stash = readStashStrict(stashFile)
                        if (stash.reminders.isNotEmpty() || stash.notes.isNotEmpty()) {
                            restoredReminders = db.withTransaction {
                                mergeStashIntoDbLocked(reminderDao, noteDao, stash)
                            }
                            switchedOrRestored = restoredReminders.isNotEmpty() || stash.notes.isNotEmpty()
                        }
                        stashFile.delete()
                    }
                    return@withLock
                }

                // Account switch detected with persistent transactional journal protocol
                val previousUid = inferredOwner
                writeJournal(app, TransitionState.STASHING_PREVIOUS, newUid, previousUid)

                val newStashFile = stashFile(app, newUid)
                val incomingStash = if (newStashFile.exists()) readStashStrict(newStashFile) else StashPayload(emptyList(), emptyList())

                if (injectionFailurePoint == "BEFORE_STASH") {
                    throw IllegalStateException("Failure injection: BEFORE_STASH")
                }

                db.withTransaction {
                    val currentReminders = reminderDao.getAllRemindersDirectly()
                    val currentNotes = noteDao.getAllNotesDirectly()
                    cancelledReminders = currentReminders

                    if (currentReminders.isNotEmpty() || currentNotes.isNotEmpty()) {
                        val prevFile = stashFile(app, previousUid)
                        val existingPrev = if (prevFile.exists()) readStashStrict(prevFile) else StashPayload(emptyList(), emptyList())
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

                if (newStashFile.exists()) {
                    newStashFile.delete()
                }
                prefs.edit().putString(KEY_ACTIVE_UID, newUid).apply()
                writeJournal(app, TransitionState.COMMITTED, newUid, previousUid)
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
            val existing = if (file.exists()) readStashStrict(file) else StashPayload(emptyList(), emptyList())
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

    private fun stashFile(context: Context, uid: String): File =
        File(context.filesDir, "account_stash_${sha256Prefix(uid)}.json")

    private fun sha256Prefix(input: String): String {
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
        val tmpFile = File(file.parentFile, "${file.name}.tmp")
        tmpFile.writeText(root.toString())
        if (!tmpFile.renameTo(file)) {
            file.writeText(root.toString())
            tmpFile.delete()
        }
    }

    private fun readStashStrict(file: File): StashPayload {
        if (!file.exists()) return StashPayload(emptyList(), emptyList())
        val text = file.readText()
        if (text.isBlank()) return StashPayload(emptyList(), emptyList())
        val root = try {
            JSONObject(text)
        } catch (e: Exception) {
            throw CorruptStashException("Corrupted stash JSON: ${e.localizedMessage}")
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
