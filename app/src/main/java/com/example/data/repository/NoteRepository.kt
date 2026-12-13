package com.example.data.repository

import com.example.data.database.NoteDao
import com.example.data.model.Note
import kotlinx.coroutines.flow.Flow

class NoteRepository(private val noteDao: NoteDao) {

    val allNotes: Flow<List<Note>> = noteDao.getAllNotes()
    val allCategories: Flow<List<String>> = noteDao.getAllCategories()

    suspend fun getAllNotesDirectly(): List<Note> {
        return noteDao.getAllNotesDirectly()
    }

    suspend fun getNoteByCloudId(cloudId: String): Note? {
        return noteDao.getNoteByCloudId(cloudId)
    }

    suspend fun deleteNoteByCloudId(cloudId: String) {
        noteDao.deleteNoteByCloudId(cloudId)
    }

    suspend fun insertNote(note: Note): Long {
        return noteDao.insertNote(note)
    }

    suspend fun updateNote(note: Note) {
        noteDao.updateNote(note)
    }

    suspend fun deleteNote(note: Note) {
        noteDao.deleteNote(note)
    }
}
