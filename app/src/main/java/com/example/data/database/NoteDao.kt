package com.example.data.database

import androidx.room.*
import com.example.data.model.Note
import kotlinx.coroutines.flow.Flow

@Dao
interface NoteDao {
    @Query("SELECT * FROM notes ORDER BY createdAtMillis DESC")
    fun getAllNotes(): Flow<List<Note>>

    @Query("SELECT * FROM notes ORDER BY createdAtMillis DESC")
    suspend fun getAllNotesDirectly(): List<Note>

    @Query("SELECT * FROM notes WHERE cloudId = :cloudId LIMIT 1")
    suspend fun getNoteByCloudId(cloudId: String): Note?

    @Query("DELETE FROM notes WHERE cloudId = :cloudId")
    suspend fun deleteNoteByCloudId(cloudId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNote(note: Note): Long

    @Update
    suspend fun updateNote(note: Note)

    @Delete
    suspend fun deleteNote(note: Note)

    @Query("SELECT DISTINCT category FROM notes ORDER BY category ASC")
    fun getAllCategories(): Flow<List<String>>
}
