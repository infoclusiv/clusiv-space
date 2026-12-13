package com.example.ui

import android.app.AlarmManager
import android.app.Application
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import com.example.data.cloud.CloudReminder
import com.example.data.cloud.CloudSnapshotBatch
import com.example.data.cloud.CloudSyncRepository
import com.example.data.cloud.CloudSyncUiState
import com.example.data.database.ReminderDatabase
import com.example.data.model.Reminder
import com.example.data.repository.ReminderRepository
import com.example.util.AlarmScheduler
import com.example.util.NotificationHelper
import com.example.util.RecurringOccurrenceCoordinator
import com.example.widget.VoiceReminderWidgetProvider
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Calendar

data class BackupResult(
    val jsonString: String,
    val remindersCount: Int,
    val activeCount: Int,
    val historyCount: Int,
    val notesCount: Int,
    val remindersList: List<Reminder> = emptyList(),
    val notesList: List<com.example.data.model.Note> = emptyList(),
    val error: String? = null
)

class ReminderViewModel @JvmOverloads constructor(
    application: Application,
    firestoreDb: FirebaseFirestore? = null,
    private val currentUserId: String? = null
) : AndroidViewModel(application) {

    private val database: ReminderDatabase = ReminderDatabase.getDatabase(application)
    private val repository: ReminderRepository = ReminderRepository(database.reminderDao())
    private val cloudRepository: CloudSyncRepository? = firestoreDb?.let { CloudSyncRepository(it) }
    private val syncMutex = Mutex()
    private var cloudSyncJob: Job? = null

    val reminders: StateFlow<List<Reminder>> = repository.allReminders.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private val syncPrefsLoaded = CompletableDeferred<Unit>()

    @Volatile
    var isAutoSyncEnabled: Boolean = true
        private set

    @Volatile
    var syncUrl: String = ""
        private set

    @Volatile
    var lastSyncTime: Long = 0L
        private set

    val isAutoSyncEnabledFlow = MutableStateFlow(true)
    val syncUrlFlow = MutableStateFlow("")
    val lastSyncTimeFlow = MutableStateFlow(0L)
    val isSyncingFlow = MutableStateFlow(false)

    private val _cloudSyncState = MutableStateFlow<CloudSyncUiState>(CloudSyncUiState.Idle)
    val cloudSyncState: StateFlow<CloudSyncUiState> = _cloudSyncState.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val prefs = getApplication<Application>().getSharedPreferences("sync_prefs", Context.MODE_PRIVATE)
            val lastSync = prefs.getLong("sync_last_success", 0L)
            lastSyncTime = lastSync
            lastSyncTimeFlow.value = lastSync
            syncPrefsLoaded.complete(Unit)

            if (cloudRepository != null && !currentUserId.isNullOrBlank()) {
                startCloudSync(prefs)
            } else {
                val existing = repository.getAllRemindersDirectly()
                if (existing.isEmpty() && !prefs.getBoolean("initial_seed_done_v1", false)) {
                    seedInitialReminders()
                    prefs.edit().putBoolean("initial_seed_done_v1", true).apply()
                }
            }

            // Check for any missed reminders without redundantly rescheduling already-active alarms
            com.example.receiver.BootReceiver.checkMissedAndScheduleReminders(
                application,
                forceReschedule = false
            )
        }
    }

    private suspend fun startCloudSync(prefs: android.content.SharedPreferences) {
        val repo = cloudRepository ?: return
        val uid = currentUserId ?: return
        _cloudSyncState.value = CloudSyncUiState.Syncing

        // 1. Push any local-only reminders created before Google Sign-In
        syncLocalUnsyncedReminders(uid, repo)

        // 2. Check initial cloud snapshot before deciding whether to seed sample reminders
        if (!prefs.getBoolean("initial_seed_done_v1", false)) {
            val localCount = repository.getAllRemindersDirectly().size
            if (localCount == 0) {
                try {
                    val firstBatch = repo.observeReminders(uid).first()
                    if (firstBatch.items.isEmpty()) {
                        seedInitialReminders()
                        syncLocalUnsyncedReminders(uid, repo)
                    }
                    prefs.edit().putBoolean("initial_seed_done_v1", true).apply()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Snapshot listener below handles error state cleanly
                }
            } else {
                prefs.edit().putBoolean("initial_seed_done_v1", true).apply()
            }
        }

        // 3. Attach real-time Firestore snapshot listener
        cloudSyncJob?.cancel()
        cloudSyncJob = viewModelScope.launch(Dispatchers.IO) {
            repo.observeReminders(uid)
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val rootError = firestoreError ?: error
                    Log.w(TAG, "Error observing cloud reminders", rootError)
                    _cloudSyncState.value = CloudSyncUiState.Error(
                        rootError.localizedMessage ?: "Error al sincronizar recordatorios."
                    )
                }
                .collect { batch ->
                    reconcileCloudBatch(batch)
                }
        }
    }

    private suspend fun syncLocalUnsyncedReminders(uid: String, repo: CloudSyncRepository) {
        syncMutex.withLock {
            val unsynced = repository.getAllRemindersDirectly().filter { it.cloudId.isBlank() }
            for (local in unsynced) {
                val newCloudId = CloudSyncRepository.generateValidId()
                val withCloudId = local.copy(cloudId = newCloudId)
                repository.updateReminder(withCloudId)
                repo.createReminder(uid, withCloudId, newCloudId)
            }
        }
    }

    private suspend fun reconcileCloudBatch(batch: CloudSnapshotBatch<CloudReminder>) {
        val app = getApplication<Application>()
        val now = System.currentTimeMillis()
        var changed = false

        syncMutex.withLock {
          RecurringOccurrenceCoordinator.mutex.withLock {
            val transferDao = database.occurrenceTransferDao()
            val uid = currentUserId ?: return@withLock
            // Acknowledge only server-confirmed publication; stale cache must not erase the outbox.
            if (!batch.isFromCache && !batch.hasPendingWrites) {
                val byId = batch.items.associateBy { it.id }
                for (entry in transferDao.forOwner(uid).filter { it.published }) {
                    val parent = byId[entry.seriesCloudId]
                    val occurrence = byId[entry.id]
                    val acknowledged = parent != null && parent.dateTimeMillis >= entry.nextMillis &&
                        (!entry.hasOccurrence || (occurrence != null &&
                            occurrence.dateTimeMillis == entry.dueMillis &&
                            (entry.completionOverride == null || occurrence.completed == entry.completionOverride)))
                    if (acknowledged) transferDao.delete(entry.id)
                }
            }
            val protected = transferDao.forOwner(uid).flatMap { listOf(it.id, it.seriesCloudId) }.toSet()
            for (cloudItem in batch.items) {
                if (cloudItem.id in protected) continue
                val existing = repository.getReminderByCloudId(cloudItem.id)
                if (existing == null) {
                    val toInsert = cloudItem.toLocalReminder(existingLocalId = 0)
                    val newId = repository.insertReminder(toInsert).toInt()
                    val inserted = toInsert.copy(id = newId)
                    if (!inserted.isCompleted && inserted.dateTimeMillis > now) {
                        AlarmScheduler.schedule(app, inserted)
                    }
                    changed = true
                } else {
                    val candidate = cloudItem.toLocalReminder(
                        existingLocalId = existing.id,
                        existingImageUris = existing.imageUris
                    )
                    if (existing != candidate) {
                        repository.updateReminder(candidate)
                        AlarmScheduler.cancel(app, existing)
                        if (candidate.isCompleted || candidate.dateTimeMillis <= now) {
                            NotificationHelper.cancelNotification(app, existing.id)
                        } else {
                            NotificationHelper.clearNotified(app, existing.id)
                            AlarmScheduler.schedule(app, candidate)
                        }
                        changed = true
                    }
                }
            }

            if (!batch.isFromCache && !batch.hasPendingWrites) {
                val cloudIds = batch.items.map { it.id }.toSet()
                val locals = repository.getAllRemindersDirectly()
                for (local in locals) {
                    if (local.cloudId.isNotBlank() && local.cloudId !in cloudIds && local.cloudId !in protected) {
                        AlarmScheduler.cancel(app, local)
                        NotificationHelper.cancelNotification(app, local.id)
                        repository.deleteReminder(local)
                        changed = true
                    }
                }
            }
          }
        }

        if (changed) {
            VoiceReminderWidgetProvider.updateAllWidgets(app)
        }

        val syncCompletedAt = System.currentTimeMillis()
        lastSyncTime = syncCompletedAt
        lastSyncTimeFlow.value = syncCompletedAt
        app.getSharedPreferences("sync_prefs", Context.MODE_PRIVATE)
            .edit()
            .putLong("sync_last_success", syncCompletedAt)
            .apply()
        _cloudSyncState.value = CloudSyncUiState.Active(syncCompletedAt)
    }

    fun stopCloudSync() {
        cloudSyncJob?.cancel()
        cloudSyncJob = null
    }

    fun syncNow(onComplete: (Boolean, String) -> Unit = { _, _ -> }) {
        val repo = cloudRepository
        val uid = currentUserId
        if (repo == null || uid.isNullOrBlank()) {
            onComplete(false, "Inicia sesión con Google para sincronizar en la nube.")
            return
        }
        if (isSyncingFlow.value) return
        isSyncingFlow.value = true
        _cloudSyncState.value = CloudSyncUiState.Syncing

        viewModelScope.launch(Dispatchers.IO) {
            try {
                syncLocalUnsyncedReminders(uid, repo)
                val now = System.currentTimeMillis()
                lastSyncTime = now
                lastSyncTimeFlow.value = now
                getApplication<Application>().getSharedPreferences("sync_prefs", Context.MODE_PRIVATE)
                    .edit()
                    .putLong("sync_last_success", now)
                    .apply()
                _cloudSyncState.value = CloudSyncUiState.Active(now)
                isSyncingFlow.value = false
                withContext(Dispatchers.Main) {
                    onComplete(true, "Sincronización en la nube actualizada.")
                }
            } catch (e: CancellationException) {
                isSyncingFlow.value = false
                throw e
            } catch (e: Exception) {
                isSyncingFlow.value = false
                val msg = e.localizedMessage ?: "Error al sincronizar con la nube."
                _cloudSyncState.value = CloudSyncUiState.Error(msg)
                withContext(Dispatchers.Main) {
                    onComplete(false, msg)
                }
            }
        }
    }

    suspend fun awaitSyncSettingsLoaded() {
        syncPrefsLoaded.await()
    }

    private suspend fun seedInitialReminders() {
        fun getTime(dayOffset: Int, hour: Int, minute: Int): Long {
            val c = Calendar.getInstance().apply {
                add(Calendar.DAY_OF_YEAR, dayOffset)
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            return c.timeInMillis
        }

        val samples = listOf(
            Reminder(
                title = "Empacar los audífonos",
                description = "",
                dateTimeMillis = getTime(0, 16, 45),
                category = "General",
                recurrenceType = "WEEKLY",
                recurrenceDaysOfWeek = "2,3,4,5",
                recurrenceTimes = "16:45"
            ),
            Reminder(
                title = "Revisar correos importantes",
                description = "",
                dateTimeMillis = getTime(1, 8, 0),
                category = "Trabajo",
                recurrenceType = "ONCE"
            ),
            Reminder(
                title = "Preparar informe semanal",
                description = "",
                dateTimeMillis = getTime(1, 14, 0),
                category = "Trabajo",
                recurrenceType = "WEEKLY",
                recurrenceDaysOfWeek = "3",
                recurrenceTimes = "14:00"
            )
        )

        val insertedReminders = database.withTransaction {
            samples.map { sample ->
                val id = repository.insertReminder(sample)
                sample.copy(id = id.toInt())
            }
        }
        for (scheduled in insertedReminders) {
            AlarmScheduler.schedule(getApplication(), scheduled)
        }
    }

    fun addReminder(
        title: String,
        description: String,
        dateTimeMillis: Long,
        category: String,
        recurrenceType: String = "ONCE",
        recurrenceDaysOfWeek: String = "",
        recurrenceDayOfMonth: Int = 0,
        recurrenceTimes: String = "",
        type: String = "REMINDER",
        includeOnHolidays: Boolean = true,
        imageUris: String = "",
        playAlarmSound: Boolean = false,
        onCreated: (Reminder) -> Unit = {}
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val finalTime = if (recurrenceType != "ONCE") {
                com.example.data.model.calculateNextOccurrence(
                    dateTimeMillis,
                    recurrenceType,
                    recurrenceDaysOfWeek,
                    recurrenceDayOfMonth,
                    recurrenceTimes,
                    includeOnHolidays
                )
            } else {
                dateTimeMillis
            }

            val cloudId = if (cloudRepository != null && !currentUserId.isNullOrBlank()) {
                CloudSyncRepository.generateValidId()
            } else {
                ""
            }

            val reminder = Reminder(
                title = title,
                description = description,
                dateTimeMillis = finalTime,
                category = category,
                isCompleted = false,
                recurrenceType = recurrenceType,
                recurrenceDaysOfWeek = recurrenceDaysOfWeek,
                recurrenceDayOfMonth = recurrenceDayOfMonth,
                recurrenceTimes = recurrenceTimes,
                type = type,
                includeOnHolidays = includeOnHolidays,
                imageUris = imageUris,
                playAlarmSound = playAlarmSound,
                cloudId = cloudId
            )
            val generatedId = repository.insertReminder(reminder)
            val scheduledReminder = reminder.copy(id = generatedId.toInt())

            NotificationHelper.clearNotified(getApplication(), scheduledReminder.id)
            AlarmScheduler.schedule(getApplication(), scheduledReminder)
            VoiceReminderWidgetProvider.updateAllWidgets(getApplication())

            if (cloudRepository != null && !currentUserId.isNullOrBlank()) {
                cloudRepository.createReminder(currentUserId, scheduledReminder, cloudId)
                    .onFailure { err ->
                        _cloudSyncState.value = CloudSyncUiState.Error(
                            err.localizedMessage ?: "No se pudo subir el recordatorio a la nube."
                        )
                    }
            }

            withContext(Dispatchers.Main) {
                onCreated(scheduledReminder)
            }
        }
    }

    fun addReminderFromDraft(
        draft: com.example.voice.VoiceReminderDraft,
        onCreated: (Reminder) -> Unit = {}
    ) {
        val targetCal = Calendar.getInstance().apply {
            set(Calendar.YEAR, draft.year)
            set(Calendar.MONTH, draft.month)
            set(Calendar.DAY_OF_MONTH, draft.dayOfMonth)
            set(Calendar.HOUR_OF_DAY, draft.hour)
            set(Calendar.MINUTE, draft.minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        val finalTitle = draft.title.trim()
            .ifBlank { draft.rawTranscript.trim() }
            .ifBlank { "Recordatorio por voz" }

        val recurrenceDays = if (draft.recurrenceType == "WEEKLY") {
            draft.weeklyDays.joinToString(",")
        } else {
            ""
        }

        val recurrenceDayOfMonth = if (draft.recurrenceType == "MONTHLY") {
            draft.dayOfMonth
        } else {
            0
        }

        val defaultHm = String.format(java.util.Locale.US, "%02d:%02d", draft.hour, draft.minute)
        val recurrenceTimes = when (draft.recurrenceType) {
            "WEEKLY" -> {
                draft.weeklyDays.flatMap { d ->
                    val times = draft.weeklyDayTimes[d]?.takeIf { it.isNotEmpty() }
                        ?: draft.dailyTimes.ifEmpty { listOf(defaultHm) }
                    times.map { t -> "$d-$t" }
                }.joinToString(",")
            }
            "DAILY" -> {
                draft.dailyTimes.ifEmpty { listOf(defaultHm) }.joinToString(",")
            }
            else -> ""
        }

        addReminder(
            title = finalTitle,
            description = draft.description,
            dateTimeMillis = targetCal.timeInMillis,
            category = "General",
            recurrenceType = draft.recurrenceType,
            recurrenceDaysOfWeek = recurrenceDays,
            recurrenceDayOfMonth = recurrenceDayOfMonth,
            recurrenceTimes = recurrenceTimes,
            type = draft.type,
            includeOnHolidays = draft.includeOnHolidays,
            imageUris = "",
            playAlarmSound = draft.playAlarmSound,
            onCreated = onCreated
        )
    }

    fun deleteAllHistoryReminders() {
        viewModelScope.launch(Dispatchers.IO) {
            val protected = currentUserId?.let { database.occurrenceTransferDao().forOwner(it) }
                .orEmpty().flatMap { listOf(it.id, it.seriesCloudId) }.toSet()
            val toDelete = repository.getAllRemindersDirectly().filter {
                it.isCompleted && it.cloudId !in protected
            }
            for (item in toDelete) repository.deleteReminder(item)
            VoiceReminderWidgetProvider.updateAllWidgets(getApplication())

            if (cloudRepository != null && !currentUserId.isNullOrBlank()) {
                for (item in toDelete) {
                    if (item.cloudId.isNotBlank()) {
                        cloudRepository.deleteReminder(currentUserId, item.cloudId)
                    }
                }
            }
        }
    }

    fun deleteReminder(reminder: Reminder) {
        viewModelScope.launch(Dispatchers.IO) {
            if (RecurringOccurrenceCoordinator.isProtected(getApplication(), reminder.cloudId)) {
                _cloudSyncState.value = CloudSyncUiState.Error("Espera a que se sincronice esta ocurrencia antes de eliminarla.")
                return@launch
            }
            AlarmScheduler.cancel(getApplication(), reminder)
            NotificationHelper.cancelNotification(getApplication(), reminder.id)
            NotificationHelper.clearNotified(getApplication(), reminder.id)
            repository.deleteReminder(reminder)
            VoiceReminderWidgetProvider.updateAllWidgets(getApplication())

            if (cloudRepository != null && !currentUserId.isNullOrBlank() && reminder.cloudId.isNotBlank()) {
                cloudRepository.deleteReminder(currentUserId, reminder.cloudId)
                    .onFailure { err ->
                        _cloudSyncState.value = CloudSyncUiState.Error(
                            err.localizedMessage ?: "No se pudo eliminar en la nube."
                        )
                    }
            }
        }
    }

    fun updateReminder(
        reminder: Reminder,
        title: String,
        description: String,
        dateTimeMillis: Long,
        category: String,
        recurrenceType: String,
        recurrenceDaysOfWeek: String,
        recurrenceDayOfMonth: Int,
        recurrenceTimes: String = "",
        type: String = "REMINDER",
        includeOnHolidays: Boolean = true,
        imageUris: String = "",
        playAlarmSound: Boolean = reminder.playAlarmSound
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            if (RecurringOccurrenceCoordinator.isProtected(getApplication(), reminder.cloudId)) {
                _cloudSyncState.value = CloudSyncUiState.Error("Espera a que se sincronice esta ocurrencia antes de editarla.")
                return@launch
            }
            AlarmScheduler.cancel(getApplication(), reminder)
            NotificationHelper.cancelNotification(getApplication(), reminder.id)
            NotificationHelper.clearNotified(getApplication(), reminder.id)

            val finalTime = if (recurrenceType != "ONCE") {
                com.example.data.model.calculateNextOccurrence(
                    dateTimeMillis,
                    recurrenceType,
                    recurrenceDaysOfWeek,
                    recurrenceDayOfMonth,
                    recurrenceTimes,
                    includeOnHolidays
                )
            } else {
                dateTimeMillis
            }

            val cloudId = reminder.cloudId.ifBlank {
                if (cloudRepository != null && !currentUserId.isNullOrBlank()) {
                    CloudSyncRepository.generateValidId()
                } else {
                    ""
                }
            }

            val updated = reminder.copy(
                title = title,
                description = description,
                dateTimeMillis = finalTime,
                category = category,
                isCompleted = false,
                recurrenceType = recurrenceType,
                recurrenceDaysOfWeek = recurrenceDaysOfWeek,
                recurrenceDayOfMonth = recurrenceDayOfMonth,
                recurrenceTimes = recurrenceTimes,
                type = type,
                includeOnHolidays = includeOnHolidays,
                imageUris = imageUris,
                playAlarmSound = playAlarmSound,
                cloudId = cloudId
            )

            repository.updateReminder(updated)
            AlarmScheduler.schedule(getApplication(), updated)
            VoiceReminderWidgetProvider.updateAllWidgets(getApplication())

            if (cloudRepository != null && !currentUserId.isNullOrBlank()) {
                cloudRepository.updateReminder(currentUserId, updated)
                    .onFailure { err ->
                        _cloudSyncState.value = CloudSyncUiState.Error(
                            err.localizedMessage ?: "No se pudo actualizar en la nube."
                        )
                    }
            }
        }
    }

    fun toggleReminderCompletion(reminder: Reminder) {
        viewModelScope.launch(Dispatchers.IO) {
            if (reminder.recurrenceType != "ONCE" && !reminder.isCompleted) {
                _cloudSyncState.value = CloudSyncUiState.Error("Completa la ocurrencia individual, no la serie recurrente.")
                return@launch
            }
            if (RecurringOccurrenceCoordinator.setPendingCompletion(getApplication(), reminder, !reminder.isCompleted)) {
                VoiceReminderWidgetProvider.updateAllWidgets(getApplication())
                return@launch
            }
            val cloudId = reminder.cloudId.ifBlank {
                if (cloudRepository != null && !currentUserId.isNullOrBlank()) {
                    CloudSyncRepository.generateValidId()
                } else {
                    ""
                }
            }
            val updated = reminder.copy(
                isCompleted = !reminder.isCompleted,
                cloudId = cloudId
            )
            repository.updateReminder(updated)

            if (updated.isCompleted) {
                AlarmScheduler.cancel(getApplication(), reminder)
                NotificationHelper.cancelNotification(getApplication(), reminder.id)
            } else {
                NotificationHelper.clearNotified(getApplication(), reminder.id)
                if (updated.dateTimeMillis > System.currentTimeMillis()) {
                    AlarmScheduler.schedule(getApplication(), updated)
                }
            }
            VoiceReminderWidgetProvider.updateAllWidgets(getApplication())

            if (cloudRepository != null && !currentUserId.isNullOrBlank()) {
                cloudRepository.updateReminder(currentUserId, updated)
                    .onFailure { err ->
                        _cloudSyncState.value = CloudSyncUiState.Error(
                            err.localizedMessage ?: "No se pudo sincronizar el estado."
                        )
                    }
            }
        }
    }

    fun checkExactAlarmPermission(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val alarmManager = getApplication<Application>().getSystemService(Context.ALARM_SERVICE) as AlarmManager
            return alarmManager.canScheduleExactAlarms()
        }
        return true
    }

    fun exportBackupDirectly(onComplete: (BackupResult) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val allReminders = database.reminderDao().getAllRemindersDirectly()
                val allNotes = database.noteDao().getAllNotesDirectly()

                val now = System.currentTimeMillis()
                val activeCount = allReminders.count {
                    !it.isCompleted
                }
                val historyCount = allReminders.size - activeCount

                val rootObj = org.json.JSONObject()
                rootObj.put("version", 2)
                rootObj.put("appName", "Recordatorios")
                rootObj.put("exportDate", now)
                rootObj.put("totalReminders", allReminders.size)
                rootObj.put("activeReminders", activeCount)
                rootObj.put("historyReminders", historyCount)
                rootObj.put("totalNotes", allNotes.size)

                val remindersArray = org.json.JSONArray()
                for (reminder in allReminders) {
                    val obj = org.json.JSONObject()
                    obj.put("title", reminder.title)
                    obj.put("description", reminder.description)
                    obj.put("dateTimeMillis", reminder.dateTimeMillis)
                    obj.put("isCompleted", reminder.isCompleted)
                    obj.put("category", reminder.category)
                    obj.put("recurrenceType", reminder.recurrenceType)
                    obj.put("recurrenceDaysOfWeek", reminder.recurrenceDaysOfWeek)
                    obj.put("recurrenceDayOfMonth", reminder.recurrenceDayOfMonth)
                    obj.put("recurrenceTimes", reminder.recurrenceTimes)
                    obj.put("type", reminder.type)
                    obj.put("includeOnHolidays", reminder.includeOnHolidays)
                    obj.put("imageUris", reminder.imageUris)
                    obj.put("playAlarmSound", reminder.playAlarmSound)
                    remindersArray.put(obj)
                }
                rootObj.put("reminders", remindersArray)

                val notesArray = org.json.JSONArray()
                for (note in allNotes) {
                    val nObj = org.json.JSONObject()
                    nObj.put("title", note.title)
                    nObj.put("content", note.content)
                    nObj.put("category", note.category)
                    nObj.put("createdAtMillis", note.createdAtMillis)
                    nObj.put("imageUris", note.imageUris)
                    notesArray.put(nObj)
                }
                rootObj.put("notes", notesArray)

                val jsonOutput = rootObj.toString(4)

                withContext(Dispatchers.Main) {
                    onComplete(
                        BackupResult(
                            jsonString = jsonOutput,
                            remindersCount = allReminders.size,
                            activeCount = activeCount,
                            historyCount = historyCount,
                            notesCount = allNotes.size,
                            remindersList = allReminders,
                            notesList = allNotes
                        )
                    )
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    onComplete(
                        BackupResult(
                            jsonString = "",
                            remindersCount = 0,
                            activeCount = 0,
                            historyCount = 0,
                            notesCount = 0,
                            error = e.localizedMessage ?: "Error al generar la copia de seguridad."
                        )
                    )
                }
            }
        }
    }

    fun exportBackupAsJson(): String {
        return try {
            val list = reminders.value
            val jsonArray = org.json.JSONArray()
            for (reminder in list) {
                val jsonObject = org.json.JSONObject()
                jsonObject.put("title", reminder.title)
                jsonObject.put("description", reminder.description)
                jsonObject.put("dateTimeMillis", reminder.dateTimeMillis)
                jsonObject.put("isCompleted", reminder.isCompleted)
                jsonObject.put("category", reminder.category)
                jsonObject.put("recurrenceType", reminder.recurrenceType)
                jsonObject.put("recurrenceDaysOfWeek", reminder.recurrenceDaysOfWeek)
                jsonObject.put("recurrenceDayOfMonth", reminder.recurrenceDayOfMonth)
                jsonObject.put("recurrenceTimes", reminder.recurrenceTimes)
                jsonObject.put("type", reminder.type)
                jsonObject.put("includeOnHolidays", reminder.includeOnHolidays)
                jsonObject.put("playAlarmSound", reminder.playAlarmSound)
                jsonArray.put(jsonObject)
            }
            jsonArray.toString(4)
        } catch (e: Exception) {
            ""
        }
    }

    fun importBackupFromJson(
        jsonString: String,
        onSuccess: (remindersCount: Int, notesCount: Int) -> Unit,
        onError: (String) -> Unit
    ) {
        val trimmed = jsonString.trim()
        if (trimmed.isBlank()) {
            onError("El texto de la copia de seguridad está vacío.")
            return
        }

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val remindersToImport = mutableListOf<Reminder>()
                val notesToImport = mutableListOf<com.example.data.model.Note>()
                val isCloudActive = cloudRepository != null && !currentUserId.isNullOrBlank()

                if (trimmed.startsWith("{")) {
                    val rootObj = org.json.JSONObject(trimmed)
                    val remindersArray = rootObj.optJSONArray("reminders")
                    if (remindersArray != null) {
                        for (i in 0 until remindersArray.length()) {
                            val jsonObject = remindersArray.getJSONObject(i)
                            remindersToImport.add(
                                Reminder(
                                    title = jsonObject.optString("title", ""),
                                    description = jsonObject.optString("description", ""),
                                    dateTimeMillis = jsonObject.optLong("dateTimeMillis", System.currentTimeMillis()),
                                    isCompleted = jsonObject.optBoolean("isCompleted", false),
                                    category = jsonObject.optString("category", "General"),
                                    recurrenceType = jsonObject.optString("recurrenceType", "ONCE"),
                                    recurrenceDaysOfWeek = jsonObject.optString("recurrenceDaysOfWeek", ""),
                                    recurrenceDayOfMonth = jsonObject.optInt("recurrenceDayOfMonth", 0),
                                    recurrenceTimes = jsonObject.optString("recurrenceTimes", ""),
                                    type = jsonObject.optString("type", "REMINDER"),
                                    includeOnHolidays = jsonObject.optBoolean("includeOnHolidays", true),
                                    imageUris = jsonObject.optString("imageUris", ""),
                                    playAlarmSound = jsonObject.optBoolean("playAlarmSound", false),
                                    cloudId = if (isCloudActive) CloudSyncRepository.generateValidId() else ""
                                )
                            )
                        }
                    }
                    val notesArray = rootObj.optJSONArray("notes")
                    if (notesArray != null) {
                        for (i in 0 until notesArray.length()) {
                            val nObj = notesArray.getJSONObject(i)
                            notesToImport.add(
                                com.example.data.model.Note(
                                    title = nObj.optString("title", ""),
                                    content = nObj.optString("content", ""),
                                    category = nObj.optString("category", "General"),
                                    createdAtMillis = nObj.optLong("createdAtMillis", System.currentTimeMillis()),
                                    imageUris = nObj.optString("imageUris", ""),
                                    cloudId = if (isCloudActive) CloudSyncRepository.generateValidId() else ""
                                )
                            )
                        }
                    }
                } else if (trimmed.startsWith("[")) {
                    val jsonArray = org.json.JSONArray(trimmed)
                    for (i in 0 until jsonArray.length()) {
                        val jsonObject = jsonArray.getJSONObject(i)
                        remindersToImport.add(
                            Reminder(
                                title = jsonObject.optString("title", ""),
                                description = jsonObject.optString("description", ""),
                                dateTimeMillis = jsonObject.optLong("dateTimeMillis", System.currentTimeMillis()),
                                isCompleted = jsonObject.optBoolean("isCompleted", false),
                                category = jsonObject.optString("category", "General"),
                                recurrenceType = jsonObject.optString("recurrenceType", "ONCE"),
                                recurrenceDaysOfWeek = jsonObject.optString("recurrenceDaysOfWeek", ""),
                                recurrenceDayOfMonth = jsonObject.optInt("recurrenceDayOfMonth", 0),
                                recurrenceTimes = jsonObject.optString("recurrenceTimes", ""),
                                type = jsonObject.optString("type", "REMINDER"),
                                includeOnHolidays = jsonObject.optBoolean("includeOnHolidays", true),
                                imageUris = jsonObject.optString("imageUris", ""),
                                playAlarmSound = jsonObject.optBoolean("playAlarmSound", false),
                                cloudId = if (isCloudActive) CloudSyncRepository.generateValidId() else ""
                            )
                        )
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        onError("El formato no es un JSON válido. Asegúrate de copiar el texto completo de la copia.")
                    }
                    return@launch
                }

                if (remindersToImport.isEmpty() && notesToImport.isEmpty()) {
                    withContext(Dispatchers.Main) {
                        onError("No se encontraron recordatorios ni notas válidas en la copia de seguridad.")
                    }
                    return@launch
                }

                val now = System.currentTimeMillis()
                val scheduledReminders = database.withTransaction {
                    val noteDao = database.noteDao()
                    for (note in notesToImport) {
                        noteDao.insertNote(note)
                    }
                    remindersToImport.map { reminder ->
                        val generatedId = repository.insertReminder(reminder)
                        reminder.copy(id = generatedId.toInt())
                    }
                }

                for (scheduledReminder in scheduledReminders) {
                    if (!scheduledReminder.isCompleted && scheduledReminder.dateTimeMillis > now) {
                        AlarmScheduler.schedule(getApplication(), scheduledReminder)
                    }
                    if (isCloudActive && scheduledReminder.cloudId.isNotBlank()) {
                        cloudRepository?.createReminder(currentUserId!!, scheduledReminder, scheduledReminder.cloudId)
                    }
                }
                if (isCloudActive) {
                    for (note in notesToImport) {
                        if (note.cloudId.isNotBlank()) {
                            cloudRepository?.createNote(currentUserId!!, note, note.cloudId)
                        }
                    }
                }
                VoiceReminderWidgetProvider.updateAllWidgets(getApplication())

                withContext(Dispatchers.Main) {
                    onSuccess(remindersToImport.size, notesToImport.size)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    onError("Error al restaurar: ${e.localizedMessage ?: "Verifica el formato del texto"}")
                }
            }
        }
    }

    fun importBackupFromJson(jsonString: String, onSuccess: (Int) -> Unit, onError: (String) -> Unit) {
        importBackupFromJson(
            jsonString = jsonString,
            onSuccess = { rCount, _ -> onSuccess(rCount) },
            onError = onError
        )
    }

    fun updateSyncSettings(url: String, autoSync: Boolean) {
        val cleanUrl = url.trim()
        syncUrl = cleanUrl
        isAutoSyncEnabled = autoSync
        syncUrlFlow.value = cleanUrl
        isAutoSyncEnabledFlow.value = autoSync
    }

    fun syncWithServer(onComplete: (Boolean, String) -> Unit = { _, _ -> }) {
        syncNow(onComplete)
    }

    override fun onCleared() {
        super.onCleared()
        stopCloudSync()
    }

    private companion object {
        const val TAG = "ReminderVM"
    }
}
