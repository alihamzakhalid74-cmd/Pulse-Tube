package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "download_tasks")
data class DownloadTaskItem(
    @PrimaryKey
    val id: String,
    val title: String,
    val author: String,
    val url: String,
    val audioStreamUrl: String? = null,
    val sourceVideoUrl: String = "",
    val userAgent: String = "",
    val mediaType: String, // "AUDIO" or "VIDEO"
    val formatLabel: String, // e.g. "1080p Full HD (MP4)", "M4A High (128 kbps)"
    val resolutionOrBitrate: String,
    val thumbnailUrl: String,
    val targetExtension: String, // "mp4", "m4a", "webm"
    val status: String, // "QUEUED", "DOWNLOADING", "PAUSED", "COMPLETED", "FAILED", "CANCELLED"
    val progressPercent: Int = 0,
    val downloadedBytes: Long = 0,
    val totalBytes: Long = 0,
    val speedFormatted: String = "0 KB/s",
    val etaFormatted: String = "--",
    val errorMessage: String? = null,
    val includeSubtitles: Boolean = false,
    val subtitleLanguage: String? = null,
    val subtitleUrl: String? = null,
    val destinationDirectory: String = "",
    val destinationFilePath: String = "",
    val createdAt: Long = System.currentTimeMillis()
)
