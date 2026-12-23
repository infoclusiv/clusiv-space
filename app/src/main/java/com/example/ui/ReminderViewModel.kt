package com.example.ui

import com.example.data.model.completedAt

import android.app.AlarmManager
import android.app.Application
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import com.example.data.cloud.CloudReminder
import com.example.data.cloud.settledByServer
import com.example.data.cloud.CloudSnapshotBatch
import com.example.data.cloud.CloudSyncRepository
import com.example.data.cloud.CloudSyncUiState
import com.example.data.database.ReminderDatabase
import com.example.data.model.Note
import com.example.data.model.OccurrenceTransfer
import com.example.data.model.Reminder
import com.example.data.repository.ReminderRepository
import com.example.util.CategoryPauses
import kotlinx.coroutines.flow.combine
import com.example.util.AccountSwitchGuard
import com.example.util.AlarmScheduler
import com.example.util.NotificationHelper
import com.example.util.OccurrenceConflict
import com.example.util.OccurrenceConflictStore
import com.example.util.RecurringOccurrenceCoordinator
import com.example.widget.VoiceReminderWidgetProvider
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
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
    val pendingTransfersCount: Int = 0,
    val unresolvedConflictsCount: Int = 0,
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
    private val scopeReady = CompletableDeferred<Unit>()
    private var cloudSyncJob: Job? = null

    private val pausedCategories = MutableStateFlow(CategoryPauses.read(application, currentUserId))
    val reminders: StateFlow<List<Reminder>> = repository.allReminders.combine(pausedCategories) { items, names ->
        items.filterNot { CategoryPauses.paused(it.category, names) }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val projects = MutableStateFlow<List<com.example.data.cloud.SpaceProject>>(emptyList())
    val taskProjects = MutableStateFlow<Map<String,String>>(emptyMap())
    fun createProject(category:String, name:String, result:(String?)->Unit) {
        viewModelScope.launch {
            val id = try {
                cloudRepository?.addProject(requireNotNull(currentUserId), category, name.trim())
            } catch (e: CancellationException) { throw e }
              catch (e: Exception) { null }
            result(id)
        }
    }

    val mapNotes = MutableStateFlow(com.example.data.cloud.MapNotes())
    private val catalog = MutableStateFlow<Set<String>>(emptySet())
    val spaceNames = catalog.combine(pausedCategories) { names, paused -> names + paused }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())
    val spaceReminders = repository.allReminders.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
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

    private val _uiMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val uiMessages: SharedFlow<String> = _uiMessages.asSharedFlow()

    val unacknowledgedOccurrenceCount: StateFlow<Int?> =
        (currentUserId?.takeIf { it.isNotBlank() }?.let { uid ->
            database.occurrenceTransferDao().observeUnacknowledgedCount(uid).map<Int, Int?> { it }
        } ?: kotlinx.coroutines.flow.flowOf<Int?>(0))
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val occurrenceConflicts: StateFlow<List<OccurrenceConflict>> = OccurrenceConflictStore.conflicts
        .map { list ->
            val uid = currentUserId
            if (uid.isNullOrBlank()) emptyList() else list.filter { it.ownerId == uid }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    init {
        viewModelScope.launch(Dispatchers.IO) {
            OccurrenceConflictStore.load(getApplication())
            val prefs = getApplication<Application>().getSharedPreferences("sync_prefs", Context.MODE_PRIVATE)
            val lastSync = prefs.getLong("sync_last_success", 0L)
            lastSyncTime = lastSync
            lastSyncTimeFlow.value = lastSync
            syncPrefsLoaded.complete(Unit)

            try {
                if (!currentUserId.isNullOrBlank()) {
                    AccountSwitchGuard.ensureAccountScope(getApplication(), currentUserId)
                }
            } finally {
                scopeReady.complete(Unit)
            }

            if (cloudRepository != null && !currentUserId.isNullOrBlank()) {
                viewModelScope.launch(Dispatchers.IO) {
                    cloudRepository.observeProjects(currentUserId)
                        .catch { Log.w(TAG, "Could not sync projects", it) }
                        .collect { projects.value = it }
                }
                viewModelScope.launch(Dispatchers.IO) {
                    cloudRepository.observeMapNotes(currentUserId)
                        .catch { Log.w(TAG, "Could not sync map notes", it) }
                        .collect { mapNotes.value = it }
                }
                viewModelScope.launch(Dispatchers.IO) {
                    cloudRepository.observeCategoryCatalog(currentUserId)
                        .catch { Log.w(TAG, "Could not sync category catalog", it) }
                        .collect { catalog.value = it }
                }
                viewModelScope.launch(Dispatchers.IO) {
                    cloudRepository.observePausedCategories(currentUserId)
                        .catch { Log.w(TAG, "Could not sync paused categories", it) }
                        .collect { names ->
                            CategoryPauses.save(application, currentUserId, names)
                            pausedCategories.value = names
                            repository.getAllRemindersDirectly().forEach {
                                if (CategoryPauses.paused(it.category, names)) {
                                    NotificationHelper.cancelNotification(application, it.id)
                                }
                            }
                            com.example.widget.VoiceReminderWidgetProvider.updateAllWidgets(application)
                        }
                }
                startCloudSync()
            } else if (currentUserId.isNullOrBlank()) {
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

    private suspend fun startCloudSync() {
        val repo = cloudRepository ?: return
        val uid = currentUserId ?: return
        _cloudSyncState.value = CloudSyncUiState.Syncing

        // 1. Assign cloudIds locally immediately, queue Firestore uploads without blocking offline listener attachment
        syncLocalUnsyncedReminders(uid, repo, awaitUpload = false)
        RecurringOccurrenceCoordinator.enqueue(getApplication())

        // Never seed demo data into a signed-in account. An empty initial
        // Firestore snapshot may only represent a cold or offline cache.
        // The authenticated listener below is the source of cloud records.
        // Local-only initialization is unchanged.

        listenForReminders(repo, uid)
    }

    private fun listenForReminders(repo: CloudSyncRepository, uid: String) {
        // Reattach on manual refresh, including after a failed listener.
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
                    taskProjects.value = batch.items.filter { it.projectId.isNotBlank() }.associate { it.id to it.projectId }
                    reconcileCloudBatch(batch)
                }
        }
    }

    private suspend fun syncLocalUnsyncedReminders(
        uid: String,
        repo: CloudSyncRepository,
        awaitUpload: Boolean = true
    ) {
        val toUpload = syncMutex.withLock {
            RecurringOccurrenceCoordinator.mutex.withLock {
                val unsynced = repository.getAllRemindersDirectly().filter { it.cloudId.isBlank() }
                unsynced.map { local ->
                    val newCloudId = CloudSyncRepository.generateValidId()
                    val withCloudId = local.copy(cloudId = newCloudId)
                    repository.updateReminder(withCloudId)
                    withCloudId
                }
            }
        }
        if (toUpload.isEmpty()) return
        if (awaitUpload) {
            for (item in toUpload) {
                repo.createReminder(uid, item, item.cloudId)
            }
        } else {
            viewModelScope.launch(Dispatchers.IO) {
                for (item in toUpload) {
                    repo.createReminder(uid, item, item.cloudId)
                }
            }
        }
    }

    @androidx.annotation.VisibleForTesting
    internal suspend fun reconcileCloudBatch(batch: CloudSnapshotBatch<CloudReminder>) {
        scopeReady.await()
        val app = getApplication<Application>()
        val now = System.currentTimeMillis()
        var changed = false

        syncMutex.withLock {
          RecurringOccurrenceCoordinator.mutex.withLock {
            val transferDao = database.occurrenceTransferDao()
            val uid = currentUserId ?: return@withLock
            val activeScope = AccountSwitchGuard.activeCloudUid(app)
            if (activeScope != null && activeScope != uid) return@withLock
            // Acknowledge only server-confirmed publication; stale cache must not erase the outbox.
            if (!batch.isFromCache && !batch.hasPendingWrites) {
                val byId = batch.items.associateBy { it.id }
                for (entry in transferDao.forOwner(uid)) {
                    if (entry.settledByServer(byId)) {
                        transferDao.delete(entry.id)
                        OccurrenceConflictStore.remove(app, entry.id)
                    }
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
                            if (existing.dateTimeMillis != candidate.dateTimeMillis) NotificationHelper.cancelNotification(app, existing.id)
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

        // A cached or locally pending snapshot is not a server confirmation.
        if (batch.isFromCache || batch.hasPendingWrites) {
            if (_cloudSyncState.value !is CloudSyncUiState.Error) {
                _cloudSyncState.value = CloudSyncUiState.Syncing
            }
            return
        }
        if (currentUserId == null || AccountSwitchGuard.activeCloudUid(app) != currentUserId) return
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

        viewModelScope.launch(Dispatchers.IO) {
            try {
                scopeReady.await()
                listenForReminders(repo, uid)
                RecurringOccurrenceCoordinator.enqueue(getApplication())
                syncLocalUnsyncedReminders(uid, repo, awaitUpload = true)
                val pending = database.occurrenceTransferDao().forOwner(uid).size
                // enqueue() is asynchronous; even a zero count is not proof that
                // every reminder/note write has reached the server.
                isSyncingFlow.value = false
                withContext(Dispatchers.Main) {
                    onComplete(false, if (pending > 0)
                        "Sincronización solicitada. $pending transferencias por confirmar."
                    else "Sincronización solicitada. Consulta el estado de la conexión.")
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
        projectId: String = "",
        onCreated: (Reminder) -> Unit = {}
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            scopeReady.await()
            val finalTime = if (recurrenceType != "ONCE" || recurrenceDaysOfWeek.startsWith("after:")) {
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
                cloudRepository.createReminder(currentUserId, scheduledReminder, cloudId, projectId)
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
            scopeReady.await()
            val toDelete = RecurringOccurrenceCoordinator.mutex.withLock {
                val protected = currentUserId?.let { database.occurrenceTransferDao().forOwner(it) }
                    .orEmpty().flatMap { listOf(it.id, it.seriesCloudId) }.toSet()
                val items = repository.getAllRemindersDirectly().filter {
                    it.isCompleted && it.cloudId !in protected
                }
                for (item in items) repository.deleteReminder(item)
                items
            }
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
            scopeReady.await()
            val deletedLocally = RecurringOccurrenceCoordinator.mutex.withLock {
                if (RecurringOccurrenceCoordinator.isProtected(getApplication(), reminder.cloudId)) {
                    _uiMessages.tryEmit("Espera a que se sincronice esta ocurrencia antes de eliminarla.")
                    return@withLock false
                }
                AlarmScheduler.cancel(getApplication(), reminder)
                NotificationHelper.cancelNotification(getApplication(), reminder.id)
                NotificationHelper.clearNotified(getApplication(), reminder.id)
                repository.deleteReminder(reminder)
                true
            }
            if (!deletedLocally) return@launch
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
        playAlarmSound: Boolean = reminder.playAlarmSound,
        onResult: (Boolean) -> Unit = {}
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            scopeReady.await()
            val updated = RecurringOccurrenceCoordinator.mutex.withLock {
                if (reminder.cloudId.startsWith("occ_") && (recurrenceType != "ONCE" || recurrenceDaysOfWeek.startsWith("after:"))) {
                    _uiMessages.tryEmit("Una ocurrencia materializada no se puede convertir en serie recurrente.")
                    return@withLock null
                }
                if (RecurringOccurrenceCoordinator.isProtected(getApplication(), reminder.cloudId)) {
                    _uiMessages.tryEmit("Espera a que se sincronice esta ocurrencia antes de editarla.")
                    return@withLock null
                }
                AlarmScheduler.cancel(getApplication(), reminder)
                NotificationHelper.cancelNotification(getApplication(), reminder.id)
                NotificationHelper.clearNotified(getApplication(), reminder.id)

                val finalTime = if (recurrenceType != "ONCE" || recurrenceDaysOfWeek.startsWith("after:")) {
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

                val next = reminder.copy(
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

                repository.updateReminder(next)
                AlarmScheduler.schedule(getApplication(), next)
                next
            }
            if (updated == null) {
                withContext(Dispatchers.Main) { onResult(false) }
                return@launch
            }
            VoiceReminderWidgetProvider.updateAllWidgets(getApplication())
            withContext(Dispatchers.Main) { onResult(true) }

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
            scopeReady.await()
            if (reminder.recurrenceType != "ONCE" && !reminder.isCompleted) {
                _uiMessages.tryEmit("Completa la ocurrencia individual, no la serie recurrente.")
                return@launch
            }
            if (RecurringOccurrenceCoordinator.setPendingCompletion(getApplication(), reminder, !reminder.isCompleted)) {
                VoiceReminderWidgetProvider.updateAllWidgets(getApplication())
                return@launch
            }
            val updated = RecurringOccurrenceCoordinator.mutex.withLock {
                val current = repository.getReminderById(reminder.id) ?: reminder
                val cloudId = current.cloudId.ifBlank {
                    if (cloudRepository != null && !currentUserId.isNullOrBlank()) {
                        CloudSyncRepository.generateValidId()
                    } else {
                        ""
                    }
                }
                if (current.dateTimeMillis != reminder.dateTimeMillis || current.isCompleted != reminder.isCompleted) return@launch
                val next = (if (current.isCompleted) current.copy(isCompleted = false)
                    else current.completedAt(System.currentTimeMillis())).copy(cloudId = cloudId)
                if (next.dateTimeMillis != current.dateTimeMillis) {
                    NotificationHelper.cancelNotification(getApplication(), current.id)
                }
                repository.updateReminder(next)

                if (next.isCompleted) {
                    AlarmScheduler.cancel(getApplication(), current)
                    NotificationHelper.cancelNotification(getApplication(), current.id)
                } else {
                    NotificationHelper.clearNotified(getApplication(), current.id)
                    if (next.dateTimeMillis > System.currentTimeMillis()) {
                        AlarmScheduler.schedule(getApplication(), next)
                    }
                }
                next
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

    fun resolveConflictKeepOccurrence(transferId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            scopeReady.await()
            val consumed = RecurringOccurrenceCoordinator.consumeConflictTransfer(getApplication(), transferId)
                ?: return@launch
            val (_, occurrence) = consumed
            RecurringOccurrenceCoordinator.enqueue(getApplication())
            val repo = cloudRepository
            val uid = currentUserId
            if (repo != null && !uid.isNullOrBlank()) {
                if (occurrence != null) {
                    repo.updateReminder(uid, occurrence)
                }
                runCatching {
                    val latest = repo.observeReminders(uid).first()
                    reconcileCloudBatch(latest)
                }
            }
            VoiceReminderWidgetProvider.updateAllWidgets(getApplication())
        }
    }

    fun resolveConflictDiscardLocal(transferId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            scopeReady.await()
            RecurringOccurrenceCoordinator.consumeConflictTransfer(getApplication(), transferId)
            RecurringOccurrenceCoordinator.enqueue(getApplication())
            val repo = cloudRepository
            val uid = currentUserId
            if (repo != null && !uid.isNullOrBlank()) {
                runCatching {
                    val latest = repo.observeReminders(uid).first()
                    reconcileCloudBatch(latest)
                }
            }
            VoiceReminderWidgetProvider.updateAllWidgets(getApplication())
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
                scopeReady.await()
                val (allReminders, allNotes, allTransfers, allConflicts) = RecurringOccurrenceCoordinator.mutex.withLock {
                    val remindersSnapshot = database.reminderDao().getAllRemindersDirectly()
                    val notesSnapshot = database.noteDao().getAllNotesDirectly()
                    val transfersRaw = database.occurrenceTransferDao().getAllDirectly()
                    val transfersSnapshot = if (currentUserId.isNullOrBlank()) {
                        transfersRaw
                    } else {
                        transfersRaw.filter { it.ownerId == currentUserId }
                    }
                    val conflictsRaw = OccurrenceConflictStore.load(getApplication())
                    val conflictsSnapshot = if (currentUserId.isNullOrBlank()) {
                        conflictsRaw
                    } else {
                        conflictsRaw.filter { it.ownerId == currentUserId }
                    }
                    listOf(remindersSnapshot, notesSnapshot, transfersSnapshot, conflictsSnapshot)
                }
                @Suppress("UNCHECKED_CAST")
                val typedReminders = allReminders as List<Reminder>
                @Suppress("UNCHECKED_CAST")
                val typedNotes = allNotes as List<Note>
                @Suppress("UNCHECKED_CAST")
                val typedTransfers = allTransfers as List<OccurrenceTransfer>
                @Suppress("UNCHECKED_CAST")
                val typedConflicts = allConflicts as List<OccurrenceConflict>

                val now = System.currentTimeMillis()
                val activeCount = typedReminders.count { !it.isCompleted }
                val historyCount = typedReminders.size - activeCount

                val rootObj = org.json.JSONObject()
                rootObj.put("version", 3)
                rootObj.put("appName", "Clusiv Space")
                rootObj.put("exportDate", now)
                rootObj.put("ownerId", currentUserId ?: "")
                rootObj.put("totalReminders", typedReminders.size)
                rootObj.put("activeReminders", activeCount)
                rootObj.put("historyReminders", historyCount)
                rootObj.put("totalNotes", typedNotes.size)
                rootObj.put("totalOccurrenceTransfers", typedTransfers.size)
                rootObj.put("totalOccurrenceConflicts", typedConflicts.size)

                val remindersArray = org.json.JSONArray()
                for (reminder in typedReminders) {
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
                    obj.put("cloudId", reminder.cloudId)
                    remindersArray.put(obj)
                }
                rootObj.put("reminders", remindersArray)

                val notesArray = org.json.JSONArray()
                for (note in typedNotes) {
                    val nObj = org.json.JSONObject()
                    nObj.put("title", note.title)
                    nObj.put("content", note.content)
                    nObj.put("category", note.category)
                    nObj.put("createdAtMillis", note.createdAtMillis)
                    nObj.put("imageUris", note.imageUris)
                    nObj.put("cloudId", note.cloudId)
                    notesArray.put(nObj)
                }
                rootObj.put("notes", notesArray)

                val transfersArray = org.json.JSONArray()
                for (transfer in typedTransfers) {
                    val tObj = org.json.JSONObject()
                    tObj.put("id", transfer.id)
                    tObj.put("ownerId", transfer.ownerId)
                    tObj.put("seriesCloudId", transfer.seriesCloudId)
                    tObj.put("dueMillis", transfer.dueMillis)
                    tObj.put("nextMillis", transfer.nextMillis)
                    tObj.put("hasOccurrence", transfer.hasOccurrence)
                    tObj.put("recurrenceType", transfer.recurrenceType)
                    tObj.put("recurrenceDaysOfWeek", transfer.recurrenceDaysOfWeek)
                    tObj.put("recurrenceDayOfMonth", transfer.recurrenceDayOfMonth)
                    tObj.put("recurrenceTimes", transfer.recurrenceTimes)
                    tObj.put("includeOnHolidays", transfer.includeOnHolidays)
                    if (transfer.completionOverride != null) {
                        tObj.put("completionOverride", transfer.completionOverride)
                    } else {
                        tObj.put("completionOverride", org.json.JSONObject.NULL)
                    }
                    tObj.put("published", transfer.published)
                    transfersArray.put(tObj)
                }
                rootObj.put("occurrenceTransfers", transfersArray)

                val conflictsArray = org.json.JSONArray()
                for (conflict in typedConflicts) {
                    val cObj = org.json.JSONObject()
                    cObj.put("transferId", conflict.transferId)
                    cObj.put("seriesCloudId", conflict.seriesCloudId)
                    cObj.put("ownerId", conflict.ownerId)
                    cObj.put("reason", conflict.reason)
                    cObj.put("detectedAtMillis", conflict.detectedAtMillis)
                    conflictsArray.put(cObj)
                }
                rootObj.put("occurrenceConflicts", conflictsArray)

                val jsonOutput = rootObj.toString(4)

                withContext(Dispatchers.Main) {
                    onComplete(
                        BackupResult(
                            jsonString = jsonOutput,
                            remindersCount = typedReminders.size,
                            activeCount = activeCount,
                            historyCount = historyCount,
                            notesCount = typedNotes.size,
                            remindersList = typedReminders,
                            notesList = typedNotes,
                            pendingTransfersCount = typedTransfers.size,
                            unresolvedConflictsCount = typedConflicts.size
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
                scopeReady.await()
                val rawReminders = mutableListOf<Reminder>()
                val rawNotes = mutableListOf<Note>()
                val transfersToImport = mutableListOf<OccurrenceTransfer>()
                val conflictsToImport = mutableListOf<OccurrenceConflict>()
                var backupOwnerId = ""
                val isCloudActive = cloudRepository != null && !currentUserId.isNullOrBlank()

                if (trimmed.startsWith("{")) {
                    val rootObj = org.json.JSONObject(trimmed)
                    backupOwnerId = rootObj.optString("ownerId", "").trim()
                    val remindersArray = rootObj.optJSONArray("reminders")
                    if (remindersArray != null) {
                        for (i in 0 until remindersArray.length()) {
                            val jsonObject = remindersArray.getJSONObject(i)
                            rawReminders.add(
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
                                    cloudId = jsonObject.optString("cloudId", "")
                                )
                            )
                        }
                    }
                    val notesArray = rootObj.optJSONArray("notes")
                    if (notesArray != null) {
                        for (i in 0 until notesArray.length()) {
                            val nObj = notesArray.getJSONObject(i)
                            rawNotes.add(
                                Note(
                                    title = nObj.optString("title", ""),
                                    content = nObj.optString("content", ""),
                                    category = nObj.optString("category", "General"),
                                    createdAtMillis = nObj.optLong("createdAtMillis", System.currentTimeMillis()),
                                    imageUris = nObj.optString("imageUris", ""),
                                    cloudId = nObj.optString("cloudId", "")
                                )
                            )
                        }
                    }
                    val transfersArray = rootObj.optJSONArray("occurrenceTransfers")
                    if (transfersArray != null) {
                        for (i in 0 until transfersArray.length()) {
                            val tObj = transfersArray.getJSONObject(i)
                            val id = tObj.optString("id", "").trim()
                            val seriesCloudId = tObj.optString("seriesCloudId", "").trim()
                            if (id.isBlank() || seriesCloudId.isBlank()) continue
                            val ownerId = tObj.optString("ownerId", "").trim()
                                .ifBlank { backupOwnerId }
                                .ifBlank { currentUserId ?: "" }
                            val completionOverride: Boolean? =
                                if (tObj.has("completionOverride") && !tObj.isNull("completionOverride")) {
                                    tObj.optBoolean("completionOverride")
                                } else {
                                    null
                                }
                            transfersToImport.add(
                                OccurrenceTransfer(
                                    id = id,
                                    ownerId = ownerId,
                                    seriesCloudId = seriesCloudId,
                                    dueMillis = tObj.optLong("dueMillis", 0L),
                                    nextMillis = tObj.optLong("nextMillis", 0L),
                                    hasOccurrence = tObj.optBoolean("hasOccurrence", true),
                                    recurrenceType = tObj.optString("recurrenceType", "ONCE"),
                                    recurrenceDaysOfWeek = tObj.optString("recurrenceDaysOfWeek", ""),
                                    recurrenceDayOfMonth = tObj.optInt("recurrenceDayOfMonth", 0),
                                    recurrenceTimes = tObj.optString("recurrenceTimes", ""),
                                    includeOnHolidays = tObj.optBoolean("includeOnHolidays", true),
                                    completionOverride = completionOverride,
                                    published = tObj.optBoolean("published", false)
                                )
                            )
                        }
                    }
                    val conflictsArray = rootObj.optJSONArray("occurrenceConflicts")
                    if (conflictsArray != null) {
                        for (i in 0 until conflictsArray.length()) {
                            val cObj = conflictsArray.getJSONObject(i)
                            val transferId = cObj.optString("transferId", "").trim()
                            val seriesCloudId = cObj.optString("seriesCloudId", "").trim()
                            if (transferId.isBlank() || seriesCloudId.isBlank()) continue
                            val ownerId = cObj.optString("ownerId", "").trim()
                                .ifBlank { backupOwnerId }
                                .ifBlank { currentUserId ?: "" }
                            conflictsToImport.add(
                                OccurrenceConflict(
                                    transferId = transferId,
                                    seriesCloudId = seriesCloudId,
                                    ownerId = ownerId,
                                    reason = cObj.optString("reason", ""),
                                    detectedAtMillis = cObj.optLong("detectedAtMillis", System.currentTimeMillis())
                                )
                            )
                        }
                    }
                } else if (trimmed.startsWith("[")) {
                    val jsonArray = org.json.JSONArray(trimmed)
                    for (i in 0 until jsonArray.length()) {
                        val jsonObject = jsonArray.getJSONObject(i)
                        rawReminders.add(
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
                                cloudId = jsonObject.optString("cloudId", "")
                            )
                        )
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        onError("El formato no es un JSON válido. Asegúrate de copiar el texto completo de la copia.")
                    }
                    return@launch
                }

                if (rawReminders.isEmpty() && rawNotes.isEmpty() && transfersToImport.isEmpty() && conflictsToImport.isEmpty()) {
                    withContext(Dispatchers.Main) {
                        onError("No se encontraron recordatorios ni notas válidas en la copia de seguridad.")
                    }
                    return@launch
                }

                // Isolate foreign account backups: never allow another account's pending transfers,
                // conflicts, or scoped records to cross into the currently signed-in Firebase account.
                val foreignOwners = buildSet {
                    if (!currentUserId.isNullOrBlank()) {
                        if (backupOwnerId.isNotBlank() && backupOwnerId != currentUserId) add(backupOwnerId)
                        transfersToImport.mapTo(this) { it.ownerId }
                        conflictsToImport.mapTo(this) { it.ownerId }
                        remove("")
                        remove(currentUserId)
                    }
                }
                if (backupOwnerId.isNotBlank() && !currentUserId.isNullOrBlank() && backupOwnerId != currentUserId) {
                    RecurringOccurrenceCoordinator.mutex.withLock {
                        val transferDao = database.occurrenceTransferDao()
                        for (transfer in transfersToImport) {
                            transferDao.insert(transfer)
                        }
                        for (conflict in conflictsToImport) {
                            OccurrenceConflictStore.record(getApplication(), conflict)
                        }
                    }
                    AccountSwitchGuard.stashForeignBackupItems(
                        getApplication(),
                        backupOwnerId,
                        rawReminders,
                        rawNotes
                    )
                    withContext(Dispatchers.Main) {
                        onSuccess(rawReminders.size, rawNotes.size)
                    }
                    return@launch
                }

                val foreignProtectedByOwner = mutableMapOf<String, MutableSet<String>>()
                for (t in transfersToImport) {
                    if (t.ownerId in foreignOwners) {
                        foreignProtectedByOwner.getOrPut(t.ownerId) { mutableSetOf() }.apply {
                            add(t.id)
                            add(t.seriesCloudId)
                        }
                    }
                }
                for (c in conflictsToImport) {
                    if (c.ownerId in foreignOwners) {
                        foreignProtectedByOwner.getOrPut(c.ownerId) { mutableSetOf() }.apply {
                            add(c.transferId)
                            add(c.seriesCloudId)
                        }
                    }
                }

                val stashedForeignByOwner = mutableMapOf<String, MutableList<Reminder>>()
                val activeRemindersInput = mutableListOf<Reminder>()
                for (r in rawReminders) {
                    val matchedOwner = foreignProtectedByOwner.entries
                        .firstOrNull { r.cloudId.isNotBlank() && r.cloudId in it.value }
                        ?.key
                    if (matchedOwner != null) {
                        stashedForeignByOwner.getOrPut(matchedOwner) { mutableListOf() }.add(r)
                    } else {
                        activeRemindersInput.add(r)
                    }
                }
                for ((foreignOwner, items) in stashedForeignByOwner) {
                    AccountSwitchGuard.stashForeignBackupItems(
                        getApplication(),
                        foreignOwner,
                        items,
                        emptyList()
                    )
                }

                val protectedIds = (transfersToImport.flatMap { listOf(it.id, it.seriesCloudId) } +
                    conflictsToImport.flatMap { listOf(it.transferId, it.seriesCloudId) }).toSet()
                val canPreserveCloudIds = currentUserId == null || backupOwnerId.isBlank() || backupOwnerId == currentUserId

                val now = System.currentTimeMillis()
                val scheduledReminders = mutableListOf<Reminder>()
                val uploadedNotes = mutableListOf<Note>()
                var skippedRemindersCount = 0
                var conflictRemindersCount = 0

                RecurringOccurrenceCoordinator.mutex.withLock {
                    database.withTransaction {
                        val noteDao = database.noteDao()
                        val reminderDao = database.reminderDao()
                        val transferDao = database.occurrenceTransferDao()

                        for (note in rawNotes) {
                            val existingNote = note.cloudId.takeIf { it.isNotBlank() }?.let { noteDao.getNoteByCloudId(it) }
                            if (existingNote != null) {
                                continue // Idempotent skip
                            }
                            val preservedId = if (canPreserveCloudIds) note.cloudId else (if (isCloudActive) CloudSyncRepository.generateValidId() else "")
                            val toInsert = note.copy(cloudId = preservedId)
                            noteDao.insertNote(toInsert)
                            uploadedNotes.add(toInsert)
                        }

                        for (reminder in activeRemindersInput) {
                            val existing = reminder.cloudId.takeIf { it.isNotBlank() }?.let { reminderDao.getReminderByCloudId(it) }
                            if (existing != null) {
                                val isIdentical = existing.title == reminder.title &&
                                    existing.dateTimeMillis == reminder.dateTimeMillis &&
                                    existing.isCompleted == reminder.isCompleted &&
                                    existing.recurrenceType == reminder.recurrenceType &&
                                    existing.recurrenceTimes == reminder.recurrenceTimes
                                if (isIdentical) {
                                    skippedRemindersCount++
                                    continue // Idempotent skip
                                } else {
                                    conflictRemindersCount++
                                    continue // Never silently overwrite existing conflicting cloud record
                                }
                            }
                            val preservedId = if (canPreserveCloudIds) {
                                reminder.cloudId
                            } else if (isCloudActive) {
                                CloudSyncRepository.generateValidId()
                            } else {
                                ""
                            }
                            val toInsert = reminder.copy(cloudId = preservedId)
                            val generatedId = repository.insertReminder(toInsert)
                            scheduledReminders.add(toInsert.copy(id = generatedId.toInt()))
                        }

                        for (transfer in transfersToImport) {
                            transferDao.insert(transfer)
                        }
                    }

                    for (conflict in conflictsToImport) {
                        OccurrenceConflictStore.record(getApplication(), conflict)
                    }
                    if (currentUserId == null && backupOwnerId.isNotBlank() &&
                        AccountSwitchGuard.activeCloudUid(getApplication()) == null
                    ) {
                        AccountSwitchGuard.setActiveCloudUid(getApplication(), backupOwnerId)
                    }
                }

                for (scheduledReminder in scheduledReminders) {
                    if (!scheduledReminder.isCompleted && scheduledReminder.dateTimeMillis > now) {
                        AlarmScheduler.schedule(getApplication(), scheduledReminder)
                    }
                }
                com.example.receiver.BootReceiver.checkMissedAndScheduleReminders(
                    getApplication(),
                    forceReschedule = false
                )
                RecurringOccurrenceCoordinator.enqueue(getApplication())
                VoiceReminderWidgetProvider.updateAllWidgets(getApplication())

                if (isCloudActive) {
                    viewModelScope.launch(Dispatchers.IO) {
                        for (scheduledReminder in scheduledReminders) {
                            if (scheduledReminder.cloudId.isNotBlank() && scheduledReminder.cloudId !in protectedIds) {
                                cloudRepository?.createReminderIfAbsent(currentUserId!!, scheduledReminder, scheduledReminder.cloudId)
                                    ?.onFailure { error ->
                                        _uiMessages.emit("Restauración en nube pendiente o en conflicto: ${error.localizedMessage}")
                                    }
                            }
                        }
                        for (note in uploadedNotes) {
                            if (note.cloudId.isNotBlank()) {
                                cloudRepository?.createNoteIfAbsent(currentUserId!!, note, note.cloudId)
                                    ?.onFailure { error ->
                                        _uiMessages.emit("Restauración de nota pendiente o en conflicto: ${error.localizedMessage}")
                                    }
                            }
                        }
                    }
                }

                withContext(Dispatchers.Main) {
                    onSuccess(scheduledReminders.size + stashedForeignByOwner.values.sumOf { it.size }, uploadedNotes.size)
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
