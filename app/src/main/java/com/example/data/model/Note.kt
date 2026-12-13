package com.example.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "notes",
    indices = [
        Index(value = ["createdAtMillis"]),
        Index(value = ["category"]),
        Index(value = ["cloudId"])
    ]
)
data class Note(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    val title: String,
    val content: String,
    val category: String = "General",
    val createdAtMillis: Long = System.currentTimeMillis(),
    val imageUris: String = "",
    val cloudId: String = ""
)
