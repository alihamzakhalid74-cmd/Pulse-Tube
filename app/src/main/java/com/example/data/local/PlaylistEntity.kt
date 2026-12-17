package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "saved_playlists")
data class PlaylistEntity(
    @PrimaryKey
    val id: String,
    val title: String,
    val channelTitle: String,
    val videoCount: Int,
    val thumbnailUrl: String,
    val addedTimestamp: Long = System.currentTimeMillis()
)
