package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "downloaded_media")
data class DownloadedMedia(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val title: String,
    val author: String,
    val videoUrl: String,
    val mediaType: String, // "AUDIO" or "VIDEO"
    val formatName: String, // e.g., "MP3 (320 kbps)", "1080p Full HD (MP4)"
    val filePath: String,
    val thumbnailPath: String,
    val thumbnailUrl: String,
    val durationSeconds: Long,
    val fileSizeBytes: Long,
    val subtitlePath: String? = null,
    val subtitleLanguage: String? = null,
    val downloadTimestamp: Long = System.currentTimeMillis(),
    val playlistTitle: String? = null,
    val isFavorite: Boolean = false
)
