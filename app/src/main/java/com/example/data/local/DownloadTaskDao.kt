package com.example.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadTaskDao {

    @Query("SELECT * FROM download_tasks ORDER BY createdAt DESC")
    fun getAllTasks(): Flow<List<DownloadTaskItem>>

    @Query("SELECT * FROM download_tasks WHERE status IN ('QUEUED', 'DOWNLOADING', 'PAUSED') ORDER BY createdAt ASC")
    fun getActiveQueueTasks(): Flow<List<DownloadTaskItem>>

    @Query("SELECT * FROM download_tasks WHERE status = 'COMPLETED' ORDER BY createdAt DESC")
    fun getCompletedTasks(): Flow<List<DownloadTaskItem>>

    @Query("SELECT * FROM download_tasks WHERE id = :id LIMIT 1")
    suspend fun getTaskById(id: String): DownloadTaskItem?

    @Query("SELECT * FROM download_tasks WHERE status = 'QUEUED' ORDER BY createdAt ASC LIMIT 1")
    suspend fun getNextQueuedTask(): DownloadTaskItem?

    @Query("SELECT COUNT(*) FROM download_tasks WHERE status = 'DOWNLOADING'")
    suspend fun getActiveDownloadingCount(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTask(task: DownloadTaskItem)

    @Update
    suspend fun updateTask(task: DownloadTaskItem)

    @Query("UPDATE download_tasks SET status = :status WHERE id = :id")
    suspend fun updateTaskStatus(id: String, status: String)

    @Query("UPDATE download_tasks SET status = 'PAUSED', speedFormatted = 'Paused', etaFormatted = '--' WHERE id = :id")
    suspend fun markTaskPaused(id: String)

    @Query("UPDATE download_tasks SET status = 'QUEUED', speedFormatted = '0 KB/s', etaFormatted = '--' WHERE status = 'DOWNLOADING'")
    suspend fun requeueInterruptedDownloads()

    @Query("UPDATE download_tasks SET progressPercent = :progress, downloadedBytes = :downloaded, totalBytes = :total, speedFormatted = :speed, etaFormatted = :eta WHERE id = :id")
    suspend fun updateTaskProgress(
        id: String,
        progress: Int,
        downloaded: Long,
        total: Long,
        speed: String,
        eta: String
    )

    @Query("UPDATE download_tasks SET status = 'FAILED', errorMessage = :error WHERE id = :id")
    suspend fun markTaskFailed(id: String, error: String)

    @Delete
    suspend fun deleteTask(task: DownloadTaskItem)

    @Query("DELETE FROM download_tasks WHERE id = :id")
    suspend fun deleteTaskById(id: String)

    @Query("DELETE FROM download_tasks WHERE status = 'COMPLETED'")
    suspend fun clearCompletedTasks()

    @Query("DELETE FROM download_tasks WHERE status = 'FAILED'")
    suspend fun clearFailedTasks()

    @Query("UPDATE download_tasks SET status = 'QUEUED', errorMessage = NULL, progressPercent = 0, downloadedBytes = 0, speedFormatted = '0 KB/s', etaFormatted = '--' WHERE status = 'FAILED'")
    suspend fun retryAllFailedTasks()

    @Query("SELECT * FROM download_tasks WHERE status IN ('QUEUED', 'DOWNLOADING', 'PAUSED') ORDER BY createdAt ASC")
    suspend fun getActiveQueueTasksSnapshot(): List<DownloadTaskItem>
}
