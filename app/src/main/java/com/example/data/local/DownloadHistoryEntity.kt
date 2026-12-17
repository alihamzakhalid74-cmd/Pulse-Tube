package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "download_history")
data class DownloadHistoryEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val taskId: String,
    val title: String,
    val author: String,
    val mediaType: String, // "AUDIO" or "VIDEO"
    val formatLabel: String,
    val bytesTransferred: Long,
    val networkType: String, // "Wi-Fi", "Mobile Data", "Other"
    val status: String, // "COMPLETED" or "FAILED"
    val thumbnailUrl: String = "",
    val timestamp: Long = System.currentTimeMillis()
)
