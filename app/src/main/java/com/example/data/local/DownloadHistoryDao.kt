package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadHistoryDao {

    @Query("SELECT * FROM download_history ORDER BY timestamp DESC")
    fun getAllHistory(): Flow<List<DownloadHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHistory(entry: DownloadHistoryEntity)

    @Query("DELETE FROM download_history")
    suspend fun clearAllHistory()

    @Query("SELECT SUM(bytesTransferred) FROM download_history")
    fun getTotalBytesTransferred(): Flow<Long?>
}
