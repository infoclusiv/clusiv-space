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

data class SpaceProject(val id:String, val category:String, val name:String)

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

    private fun projects(uid:String) = db.collection("users").document(requireUserId(uid)).collection("projects")

    fun observeProjects(uid:String) = projects(uid).snapshots().map { snapshot ->
        snapshot.documents.mapNotNull { doc ->
            SpaceProject(doc.id, doc.getString("category") ?: return@mapNotNull null,
                doc.getString("name") ?: return@mapNotNull null)
        }.sortedBy { it.name.lowercase() }
    }

    suspend fun addProject(uid:String, category:String, name:String):String =
        projects(uid).add(mapOf("category" to category, "name" to name)).await().id

    fun observeMapNotes(userId: String) = db.collection("users").document(requireUserId(userId))
        .collection("mapNotes").snapshots().map { snapshot ->
            readMapNotes(snapshot.documents.mapNotNull { part ->
                MapPart(part.id.substringBeforeLast('_'), part.id.substringAfterLast('_').toIntOrNull() ?: return@mapNotNull null,
                    part.getLong("revision") ?: return@mapNotNull null,
                    part.getLong("count")?.toInt() ?: return@mapNotNull null,
                    part.getString("payload") ?: return@mapNotNull null)
            })
        }

    fun observePausedCategories(userId: String) = observeNames(userId, "categoryPauses")
    fun observeCategoryCatalog(userId: String) = observeNames(userId, "categoryCatalog")

    private fun observeNames(userId: String, preference: String): Flow<Set<String>> = flow {
        val ref = db.collection("users").document(requireUserId(userId))
            .collection("preferences").document(preference)
        ref.snapshots().collect { snapshot ->
            if (snapshot.exists() || !snapshot.metadata.isFromCache) {
                emit((snapshot.get("names") as? List<*>).orEmpty().filterIsInstance<String>().toSet())
            }
        }
    }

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

    suspend fun createReminder(userId: String, reminder: Reminder, cloudId: String, projectId: String = ""): Result<String> {
        val targetId = cloudId.takeIf { VALID_ID_REGEX.matches(it) } ?: generateValidId()
        var docPath = "users/$userId/reminders/$targetId"
        return try {
            val uid = requireUserId(userId)
            val docRef = remindersCollection(uid).document(targetId)
            docPath = docRef.path
            val fields = CloudReminder.toCreateMap(uid, reminder).toMutableMap()
            if (projectId.isNotBlank() && reminder.type=="TASK") fields["projectId"] = projectId
            docRef.set(fields).await()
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
                val updates = CloudReminder.toUpdateMap(reminder).toMutableMap()
                if (reminder.type!="TASK") updates["projectId"] = ""
                docRef.update(updates).await()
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

    fun queueCompletion(userId: String, cloudId: String, completed: Boolean, nextDue: Long? = null) {
        val uid = requireUserId(userId)
        require(VALID_ID_REGEX.matches(cloudId))
        val updates = mutableMapOf<String, Any>("completed" to completed, "updatedAt" to FieldValue.serverTimestamp())
        if (nextDue != null) updates["dateTimeMillis"] = nextDue
        remindersCollection(uid).document(cloudId).update(updates).addOnFailureListener { handleFirestoreError(it, OperationType.UPDATE, "users/$uid/reminders/$cloudId") }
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
                    val fields = CloudReminder.toCreateMap(uid, toCreate).toMutableMap()
                    if (toCreate.type=="TASK") parent.getString("projectId")?.let { fields["projectId"] = it }
                    tx.set(occurrenceRef, fields)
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

    // A restore must never replace an existing document, even if another client writes
    // between the read and the commit. Firestore retries this transaction on contention.
    private suspend fun restoreIfAbsent(
        userId: String,
        cloudId: String,
        collectionName: String,
        payload: Map<String, Any>
    ): Result<String> {
        if (!VALID_ID_REGEX.matches(cloudId)) {
            return Result.failure(IllegalArgumentException("Identificador de restauración inválido"))
        }
        val path = "users/$userId/$collectionName/$cloudId"
        return try {
            val uid = requireUserId(userId)
            val ref = db.collection("users").document(uid).collection(collectionName).document(cloudId)
            db.runTransaction { tx ->
                requireUserId(userId)
                val snapshot = tx.get(ref)
                if (!snapshot.exists()) {
                    tx.set(ref, payload)
                } else {
                    val data = snapshot.data.orEmpty()
                    val expected = payload.filterKeys { it != "createdAt" && it != "updatedAt" }
                    check(expected.all { (key, value) -> data[key] == value }) {
                        "Conflicto: $path ya existe con datos distintos."
                    }
                }
                cloudId
            }.await()
            Result.success(cloudId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun createReminderIfAbsent(userId: String, reminder: Reminder, cloudId: String): Result<String> =
        restoreIfAbsent(userId, cloudId, "reminders", CloudReminder.toCreateMap(userId, reminder))

    suspend fun createNoteIfAbsent(userId: String, note: Note, cloudId: String): Result<String> =
        restoreIfAbsent(userId, cloudId, "notes", CloudNote.toCreateMap(userId, note))

    companion object {
        private val VALID_ID_REGEX = Regex("^[a-zA-Z0-9_\\-]+$")

        fun generateValidId(): String = UUID.randomUUID().toString()
    }
}
