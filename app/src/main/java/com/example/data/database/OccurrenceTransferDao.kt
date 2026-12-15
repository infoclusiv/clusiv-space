package com.example.data.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.data.model.OccurrenceTransfer

@Dao
interface OccurrenceTransferDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(item: OccurrenceTransfer): Long

    @Query("SELECT * FROM occurrence_transfers ORDER BY dueMillis ASC, id ASC")
    suspend fun getAllDirectly(): List<OccurrenceTransfer>

    @Query("SELECT * FROM occurrence_transfers WHERE ownerId = :uid ORDER BY dueMillis ASC, id ASC")
    suspend fun forOwner(uid: String): List<OccurrenceTransfer>

    // Includes published transfers until the server snapshot acknowledges them.
    @Query("SELECT COUNT(*) FROM occurrence_transfers WHERE ownerId = :uid")
    fun observeUnacknowledgedCount(uid: String): kotlinx.coroutines.flow.Flow<Int>

    @Query("SELECT * FROM occurrence_transfers WHERE id = :id LIMIT 1")
    suspend fun get(id: String): OccurrenceTransfer?

    @Query("UPDATE occurrence_transfers SET published = 1 WHERE id = :id")
    suspend fun markPublished(id: String)

    @Query("UPDATE occurrence_transfers SET completionOverride = :completed, published = 0 WHERE id = :id")
    suspend fun setCompletion(id: String, completed: Boolean)

    @Query("SELECT EXISTS(SELECT 1 FROM occurrence_transfers WHERE id = :id OR seriesCloudId = :id)")
    suspend fun isProtected(id: String): Boolean

    @Query("DELETE FROM occurrence_transfers WHERE id = :id")
    suspend fun delete(id: String)
}
