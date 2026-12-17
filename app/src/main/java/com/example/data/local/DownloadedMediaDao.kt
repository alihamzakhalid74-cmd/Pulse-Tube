package com.example.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadedMediaDao {

    @Query("SELECT * FROM downloaded_media ORDER BY downloadTimestamp DESC")
    fun getAllMedia(): Flow<List<DownloadedMedia>>

    @Query("SELECT * FROM downloaded_media WHERE mediaType = :type ORDER BY downloadTimestamp DESC")
    fun getMediaByType(type: String): Flow<List<DownloadedMedia>>

    @Query("SELECT * FROM downloaded_media WHERE isFavorite = 1 ORDER BY downloadTimestamp DESC")
    fun getFavorites(): Flow<List<DownloadedMedia>>

    @Query("SELECT * FROM downloaded_media WHERE id = :id LIMIT 1")
    suspend fun getMediaById(id: Long): DownloadedMedia?

    @Query("SELECT * FROM downloaded_media WHERE title LIKE '%' || :query || '%' OR author LIKE '%' || :query || '%' ORDER BY downloadTimestamp DESC")
    fun searchMedia(query: String): Flow<List<DownloadedMedia>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMedia(media: DownloadedMedia): Long

    @Update
    suspend fun updateMedia(media: DownloadedMedia)

    @Delete
    suspend fun deleteMedia(media: DownloadedMedia)

    @Query("DELETE FROM downloaded_media WHERE id = :id")
    suspend fun deleteMediaById(id: Long)

    @Query("UPDATE downloaded_media SET isFavorite = :isFavorite WHERE id = :id")
    suspend fun updateFavorite(id: Long, isFavorite: Boolean)

    @Query("SELECT SUM(fileSizeBytes) FROM downloaded_media")
    fun getTotalStorageUsed(): Flow<Long?>

    @Query("SELECT COUNT(*) FROM downloaded_media")
    fun getTotalMediaCount(): Flow<Int>
}
