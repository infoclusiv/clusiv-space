package com.example.ui

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.cloud.CloudNote
import com.example.data.cloud.CloudSnapshotBatch
import com.example.data.cloud.CloudSyncRepository
import com.example.data.cloud.CloudSyncUiState
import com.example.data.database.ReminderDatabase
import com.example.data.model.Note
import com.example.data.repository.NoteRepository
import com.example.util.AccountSwitchGuard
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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class NoteViewModel @JvmOverloads constructor(
    application: Application,
    firestoreDb: FirebaseFirestore? = null,
    private val currentUserId: String? = null
) : AndroidViewModel(application) {

    private val repository: NoteRepository
    private val cloudRepository: CloudSyncRepository? = firestoreDb?.let { CloudSyncRepository(it) }
    private val syncMutex = Mutex()
    private val scopeReady = CompletableDeferred<Unit>()
    private var cloudSyncJob: Job? = null

    private val _cloudSyncState = MutableStateFlow<CloudSyncUiState>(CloudSyncUiState.Idle)
    val cloudSyncState: StateFlow<CloudSyncUiState> = _cloudSyncState.asStateFlow()

    init {
        val noteDao = ReminderDatabase.getDatabase(application).noteDao()
        repository = NoteRepository(noteDao)

        if (!currentUserId.isNullOrBlank()) {
            if (cloudRepository != null) {
                startCloudSync()
            } else {
                viewModelScope.launch(Dispatchers.IO) {
                    try {
                        AccountSwitchGuard.ensureAccountScope(getApplication(), currentUserId)
                    } finally {
                        scopeReady.complete(Unit)
                    }
                }
            }
        } else {
            scopeReady.complete(Unit)
        }
    }

    val allNotes: StateFlow<List<Note>> = repository.allNotes.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val allCategories: StateFlow<List<String>> = repository.allCategories.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private fun startCloudSync() {
        val repo = cloudRepository ?: return
        val uid = currentUserId ?: return
        cloudSyncJob?.cancel()
        cloudSyncJob = viewModelScope.launch(Dispatchers.IO) {
            _cloudSyncState.value = CloudSyncUiState.Syncing
            try {
                AccountSwitchGuard.ensureAccountScope(getApplication(), uid)
            } finally {
                scopeReady.complete(Unit)
            }
            syncLocalUnsyncedNotes(uid, repo)

            repo.observeNotes(uid)
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val rootError = firestoreError ?: error
                    Log.w(TAG, "Error observing cloud notes", rootError)
                    _cloudSyncState.value = CloudSyncUiState.Error(
                        rootError.localizedMessage ?: "Error al sincronizar notas."
                    )
                }
                .collect { batch ->
                    reconcileCloudNotes(batch)
                }
        }
    }

    private suspend fun syncLocalUnsyncedNotes(uid: String, repo: CloudSyncRepository) {
        syncMutex.withLock {
            val unsynced = repository.getAllNotesDirectly().filter { it.cloudId.isBlank() }
            for (local in unsynced) {
                val newCloudId = CloudSyncRepository.generateValidId()
                val withCloudId = local.copy(cloudId = newCloudId)
                repository.updateNote(withCloudId)
                repo.createNote(uid, withCloudId, newCloudId)
            }
        }
    }

    private suspend fun reconcileCloudNotes(batch: CloudSnapshotBatch<CloudNote>) {
        syncMutex.withLock {
            for (cloudNote in batch.items) {
                val existing = repository.getNoteByCloudId(cloudNote.id)
                if (existing == null) {
                    repository.insertNote(cloudNote.toLocalNote(existingLocalId = 0))
                } else {
                    val candidate = cloudNote.toLocalNote(
                        existingLocalId = existing.id,
                        existingImageUris = existing.imageUris
                    )
                    if (existing != candidate) {
                        repository.updateNote(candidate)
                    }
                }
            }

            if (!batch.isFromCache && !batch.hasPendingWrites) {
                val cloudIds = batch.items.map { it.id }.toSet()
                val locals = repository.getAllNotesDirectly()
                for (local in locals) {
                    if (local.cloudId.isNotBlank() && local.cloudId !in cloudIds) {
                        repository.deleteNote(local)
                    }
                }
            }
        }
        if (!batch.isFromCache && !batch.hasPendingWrites) {
            _cloudSyncState.value = CloudSyncUiState.Active(System.currentTimeMillis())
        } else if (_cloudSyncState.value !is CloudSyncUiState.Error) {
            _cloudSyncState.value = CloudSyncUiState.Syncing
        }
    }

    fun syncNow() {
        val repo = cloudRepository ?: return
        val uid = currentUserId ?: return
        viewModelScope.launch(Dispatchers.IO) {
            scopeReady.await()
            syncLocalUnsyncedNotes(uid, repo)
        }
    }

    fun stopCloudSync() {
        cloudSyncJob?.cancel()
        cloudSyncJob = null
    }

    fun addNote(title: String, content: String, category: String, imageUris: String = "") {
        viewModelScope.launch(Dispatchers.IO) {
            scopeReady.await()
            val cloudId = if (cloudRepository != null && !currentUserId.isNullOrBlank()) {
                CloudSyncRepository.generateValidId()
            } else {
                ""
            }
            val note = Note(
                title = title,
                content = content,
                category = category,
                imageUris = imageUris,
                cloudId = cloudId
            )
            repository.insertNote(note)

            if (cloudRepository != null && !currentUserId.isNullOrBlank()) {
                cloudRepository.createNote(currentUserId, note, cloudId)
                    .onFailure { err ->
                        _cloudSyncState.value = CloudSyncUiState.Error(
                            err.localizedMessage ?: "No se pudo subir la nota a la nube."
                        )
                    }
            }
        }
    }

    fun updateNote(note: Note, title: String, content: String, category: String, imageUris: String = "") {
        viewModelScope.launch(Dispatchers.IO) {
            scopeReady.await()
            val cloudId = note.cloudId.ifBlank {
                if (cloudRepository != null && !currentUserId.isNullOrBlank()) {
                    CloudSyncRepository.generateValidId()
                } else {
                    ""
                }
            }
            val updated = note.copy(
                title = title,
                content = content,
                category = category,
                imageUris = imageUris,
                cloudId = cloudId
            )
            repository.updateNote(updated)

            if (cloudRepository != null && !currentUserId.isNullOrBlank()) {
                cloudRepository.updateNote(currentUserId, updated)
                    .onFailure { err ->
                        _cloudSyncState.value = CloudSyncUiState.Error(
                            err.localizedMessage ?: "No se pudo actualizar la nota en la nube."
                        )
                    }
            }
        }
    }

    fun deleteNote(note: Note) {
        viewModelScope.launch(Dispatchers.IO) {
            scopeReady.await()
            repository.deleteNote(note)
            if (cloudRepository != null && !currentUserId.isNullOrBlank() && note.cloudId.isNotBlank()) {
                cloudRepository.deleteNote(currentUserId, note.cloudId)
                    .onFailure { err ->
                        _cloudSyncState.value = CloudSyncUiState.Error(
                            err.localizedMessage ?: "No se pudo eliminar la nota en la nube."
                        )
                    }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        stopCloudSync()
    }

    private companion object {
        const val TAG = "NoteVM"
    }
}
