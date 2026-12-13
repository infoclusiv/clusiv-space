package com.example.data.cloud

import android.content.Context
import com.example.R
import com.example.data.model.Note
import com.example.data.model.Reminder
import com.example.data.model.OccurrenceTransfer
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.UUID

class CloudSyncRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(expectedUserId: String? = null): String {
        val uid = auth.currentUser?.uid
            ?: throw IllegalStateException("El usuario debe iniciar sesión con Google para sincronizar.")
        if (expectedUserId != null) {
            check(uid == expectedUserId) { "La sesión activa cambió; operación rechazada." }
        }
        return uid
    }

    private fun remindersCollection(uid: String) =
        db.collection("users").document(uid).collection("reminders")

    private fun notesCollection(uid: String) =
        db.collection("users").document(uid).collection("notes")

    fun observeReminders(userId: String): Flow<CloudSnapshotBatch<CloudReminder>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/reminders"
        emitAll(
            remindersCollection(uid)
                .snapshots(MetadataChanges.INCLUDE)
                .map { snapshot ->
                    CloudSnapshotBatch(
                        items = snapshot.toObjects(
                            CloudReminder::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        ),
                        isFromCache = snapshot.metadata.isFromCache,
                        hasPendingWrites = snapshot.metadata.hasPendingWrites()
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeNotes(userId: String): Flow<CloudSnapshotBatch<CloudNote>> = flow {
        val uid = requireUserId(userId)
        val path = "users/$uid/notes"
        emitAll(
            notesCollection(uid)
                .snapshots(MetadataChanges.INCLUDE)
                .map { snapshot ->
                    CloudSnapshotBatch(
                        items = snapshot.toObjects(
                            CloudNote::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        ),
                        isFromCache = snapshot.metadata.isFromCache,
                        hasPendingWrites = snapshot.metadata.hasPendingWrites()
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun createReminder(userId: String, reminder: Reminder, cloudId: String): Result<String> {
        val targetId = cloudId.takeIf { VALID_ID_REGEX.matches(it) } ?: generateValidId()
        var docPath = "users/$userId/reminders/$targetId"
        return try {
            val uid = requireUserId(userId)
            val docRef = remindersCollection(uid).document(targetId)
            docPath = docRef.path
            docRef.set(CloudReminder.toCreateMap(uid, reminder)).await()
            Result.success(targetId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateReminder(userId: String, reminder: Reminder): Result<String> {
        val cloudId = reminder.cloudId.takeIf { VALID_ID_REGEX.matches(it) }
            ?: return createReminder(userId, reminder, generateValidId())
        var docPath = "users/$userId/reminders/$cloudId"
        return try {
            val uid = requireUserId(userId)
            val docRef = remindersCollection(uid).document(cloudId)
            docPath = docRef.path
            try {
                docRef.update(CloudReminder.toUpdateMap(reminder)).await()
            } catch (notFound: FirebaseFirestoreException) {
                if (notFound.code == FirebaseFirestoreException.Code.NOT_FOUND) {
                    docRef.set(CloudReminder.toCreateMap(uid, reminder)).await()
                } else {
                    throw notFound
                }
            }
            Result.success(cloudId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    fun queueCompletion(userId: String, cloudId: String, completed: Boolean) {
        val uid = requireUserId(userId)
        require(VALID_ID_REGEX.matches(cloudId))
        remindersCollection(uid).document(cloudId).update(mapOf(
            "completed" to completed,
            "updatedAt" to FieldValue.serverTimestamp()
        )).addOnFailureListener { handleFirestoreError(it, OperationType.UPDATE, "users/$uid/reminders/$cloudId") }
    }

    suspend fun updateReminderStatus(
        userId: String?,
        cloudId: String,
        isCompleted: Boolean,
        dateTimeMillis: Long
    ): Result<Unit> {
        if (cloudId.isBlank() || !VALID_ID_REGEX.matches(cloudId)) {
            return Result.success(Unit)
        }
        var docPath = "users/${userId ?: auth.currentUser?.uid ?: "unauthenticated"}/reminders/$cloudId"
        return try {
            val uid = requireUserId(userId)
            val docRef = remindersCollection(uid).document(cloudId)
            docPath = docRef.path
            docRef.update(
                mapOf(
                    "completed" to isCompleted,
                    "dateTimeMillis" to dateTimeMillis,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    class OccurrenceConflictException(
        val transferId: String,
        val seriesCloudId: String,
        message: String
    ) : IllegalStateException(message)

    /**
     * Existing Firestore schema: materialized occurrences are ordinary ONCE documents.
     * The old due date is the compare-and-set guard. Never resurrect a deleted series.
     */
    suspend fun publishOccurrence(entry: OccurrenceTransfer, occurrence: Reminder?) {
        val uid = requireUserId(entry.ownerId)
        val seriesRef = remindersCollection(uid).document(entry.seriesCloudId)
        val occurrenceRef = remindersCollection(uid).document(entry.id)
        db.runTransaction { tx ->
            val parent = tx.get(seriesRef)
            val existing = if (entry.hasOccurrence) tx.get(occurrenceRef) else null
            if (!parent.exists()) {
                throw OccurrenceConflictException(
                    entry.id,
                    entry.seriesCloudId,
                    "La serie fue eliminada en otro dispositivo; la ocurrencia se conservó localmente."
                )
            }
            val parentDue = parent.getLong("dateTimeMillis")
                ?: throw OccurrenceConflictException(
                    entry.id,
                    entry.seriesCloudId,
                    "La fecha de la serie en la nube no es válida; transferencia retenida localmente."
                )
            if (existing?.exists() == true && existing.getString("recurrenceType") != "ONCE") {
                throw OccurrenceConflictException(
                    entry.id,
                    entry.seriesCloudId,
                    "Conflicto de identidad en la ocurrencia; transferencia retenida localmente."
                )
            }
            if (parentDue == entry.dueMillis) {
                val scheduleMatches = parent.getBoolean("completed") == false &&
                    parent.getString("recurrenceType") == entry.recurrenceType &&
                    parent.getString("recurrenceDaysOfWeek") == entry.recurrenceDaysOfWeek &&
                    parent.getLong("recurrenceDayOfMonth") == entry.recurrenceDayOfMonth.toLong() &&
                    parent.getString("recurrenceTimes") == entry.recurrenceTimes &&
                    parent.getBoolean("includeOnHolidays") == entry.includeOnHolidays
                if (!scheduleMatches) {
                    throw OccurrenceConflictException(
                        entry.id,
                        entry.seriesCloudId,
                        "La serie cambió en la nube antes de publicar esta ocurrencia."
                    )
                }
                if (entry.hasOccurrence && existing?.exists() != true) {
                    val local = requireNotNull(occurrence)
                    val toCreate = if (entry.completionOverride != null) {
                        local.copy(isCompleted = entry.completionOverride)
                    } else {
                        local
                    }
                    tx.set(occurrenceRef, CloudReminder.toCreateMap(uid, toCreate))
                }
                tx.update(seriesRef, mapOf(
                    "dateTimeMillis" to entry.nextMillis,
                    "updatedAt" to FieldValue.serverTimestamp()
                ))
            } else {
                val alreadyAdvancedWithOccurrence =
                    parentDue >= entry.nextMillis && (!entry.hasOccurrence || existing?.exists() == true)
                if (!alreadyAdvancedWithOccurrence) {
                    throw OccurrenceConflictException(
                        entry.id,
                        entry.seriesCloudId,
                        "La fecha de la serie cambió concurrentemente en otro dispositivo."
                    )
                }
            }
            if (existing?.exists() == true && entry.completionOverride != null) {
                tx.update(occurrenceRef, mapOf(
                    "completed" to entry.completionOverride,
                    "updatedAt" to FieldValue.serverTimestamp()
                ))
            }
            Unit
        }.await()
    }

    suspend fun deleteReminder(userId: String, cloudId: String): Result<Unit> {
        if (cloudId.isBlank() || !VALID_ID_REGEX.matches(cloudId)) {
            return Result.success(Unit)
        }
        var docPath = "users/$userId/reminders/$cloudId"
        return try {
            val uid = requireUserId(userId)
            val docRef = remindersCollection(uid).document(cloudId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun createNote(userId: String, note: Note, cloudId: String): Result<String> {
        val targetId = cloudId.takeIf { VALID_ID_REGEX.matches(it) } ?: generateValidId()
        var docPath = "users/$userId/notes/$targetId"
        return try {
            val uid = requireUserId(userId)
            val docRef = notesCollection(uid).document(targetId)
            docPath = docRef.path
            docRef.set(CloudNote.toCreateMap(uid, note)).await()
            Result.success(targetId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateNote(userId: String, note: Note): Result<String> {
        val cloudId = note.cloudId.takeIf { VALID_ID_REGEX.matches(it) }
            ?: return createNote(userId, note, generateValidId())
        var docPath = "users/$userId/notes/$cloudId"
        return try {
            val uid = requireUserId(userId)
            val docRef = notesCollection(uid).document(cloudId)
            docPath = docRef.path
            try {
                docRef.update(CloudNote.toUpdateMap(note)).await()
            } catch (notFound: FirebaseFirestoreException) {
                if (notFound.code == FirebaseFirestoreException.Code.NOT_FOUND) {
                    docRef.set(CloudNote.toCreateMap(uid, note)).await()
                } else {
                    throw notFound
                }
            }
            Result.success(cloudId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteNote(userId: String, cloudId: String): Result<Unit> {
        if (cloudId.isBlank() || !VALID_ID_REGEX.matches(cloudId)) {
            return Result.success(Unit)
        }
        var docPath = "users/$userId/notes/$cloudId"
        return try {
            val uid = requireUserId(userId)
            val docRef = notesCollection(uid).document(cloudId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun createReminderIfAbsent(userId: String, reminder: Reminder, cloudId: String): Result<String> {
        val targetId = cloudId.takeIf { VALID_ID_REGEX.matches(it) } ?: generateValidId()
        var docPath = "users/$userId/reminders/$targetId"
        return try {
            val uid = requireUserId(userId)
            val docRef = remindersCollection(uid).document(targetId)
            docPath = docRef.path
            val snapshot = docRef.get().await()
            if (snapshot.exists()) {
                val existingMap = snapshot.data ?: emptyMap<String, Any>()
                val existingTitle = existingMap["title"] as? String ?: ""
                val existingDateTime = (existingMap["dateTimeMillis"] as? Number)?.toLong() ?: 0L
                val existingCompleted = existingMap["completed"] as? Boolean ?: false
                if (existingTitle == reminder.title && existingDateTime == reminder.dateTimeMillis && existingCompleted == reminder.isCompleted) {
                    Result.success(targetId)
                } else {
                    Result.failure(IllegalStateException("Conflict: remote reminder $targetId already exists with different data"))
                }
            } else {
                docRef.set(CloudReminder.toCreateMap(uid, reminder)).await()
                Result.success(targetId)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun createNoteIfAbsent(userId: String, note: Note, cloudId: String): Result<String> {
        val targetId = cloudId.takeIf { VALID_ID_REGEX.matches(it) } ?: generateValidId()
        var docPath = "users/$userId/notes/$targetId"
        return try {
            val uid = requireUserId(userId)
            val docRef = notesCollection(uid).document(targetId)
            docPath = docRef.path
            val snapshot = docRef.get().await()
            if (snapshot.exists()) {
                val existingMap = snapshot.data ?: emptyMap<String, Any>()
                val existingTitle = existingMap["title"] as? String ?: ""
                val existingContent = existingMap["content"] as? String ?: ""
                if (existingTitle == note.title && existingContent == note.content) {
                    Result.success(targetId)
                } else {
                    Result.failure(IllegalStateException("Conflict: remote note $targetId already exists with different data"))
                }
            } else {
                docRef.set(CloudNote.toCreateMap(uid, note)).await()
                Result.success(targetId)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    companion object {
        private val VALID_ID_REGEX = Regex("^[a-zA-Z0-9_\\-]+$")

        fun generateValidId(): String = UUID.randomUUID().toString()
    }
}
