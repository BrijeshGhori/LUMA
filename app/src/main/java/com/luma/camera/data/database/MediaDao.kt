package com.luma.camera.data.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface MediaDao {
    @Query("SELECT * FROM media_items ORDER BY created_at_ms DESC")
    fun observeAll(): Flow<List<MediaEntity>>

    @Query("SELECT * FROM media_items WHERE media_type = :mediaType ORDER BY created_at_ms DESC")
    fun observeByType(mediaType: String): Flow<List<MediaEntity>>

    @Query("SELECT * FROM media_items WHERE is_favorite = 1 ORDER BY created_at_ms DESC")
    fun observeFavorites(): Flow<List<MediaEntity>>

    @Query("SELECT * FROM media_items WHERE last_edited_at_ms IS NOT NULL ORDER BY last_edited_at_ms DESC")
    fun observeEdited(): Flow<List<MediaEntity>>

    @Query("SELECT * FROM media_items ORDER BY created_at_ms DESC LIMIT 1")
    fun observeLatest(): Flow<MediaEntity?>

    @Query("SELECT * FROM media_items WHERE parent_media_id = :parentId ORDER BY created_at_ms DESC")
    fun observeDerivatives(parentId: Long): Flow<List<MediaEntity>>

    @Query("SELECT * FROM media_items WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): MediaEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: MediaEntity): Long

    @Query("DELETE FROM media_items WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("UPDATE media_items SET is_favorite = :favorite WHERE id = :id")
    suspend fun setFavorite(id: Long, favorite: Boolean)

    @Query("UPDATE media_items SET applied_filter_preset_id = :presetId, last_edited_at_ms = :editedAtMs WHERE id = :id")
    suspend fun updateAppliedFilter(id: Long, presetId: String?, editedAtMs: Long)
}
