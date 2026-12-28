package com.luma.camera.data.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface EditProjectDao {
    @Query("SELECT * FROM edit_projects ORDER BY updated_at_ms DESC")
    fun observeAll(): Flow<List<EditProjectEntity>>

    @Query("SELECT * FROM edit_projects ORDER BY updated_at_ms DESC")
    suspend fun getAll(): List<EditProjectEntity>

    @Query("SELECT * FROM edit_projects WHERE is_draft = 1 ORDER BY updated_at_ms DESC")
    fun observeDrafts(): Flow<List<EditProjectEntity>>

    @Query("SELECT * FROM edit_projects WHERE media_id = :mediaId LIMIT 1")
    suspend fun getByMediaId(mediaId: Long): EditProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: EditProjectEntity)

    @Query("DELETE FROM edit_projects WHERE media_id = :mediaId")
    suspend fun deleteByMediaId(mediaId: Long)
}
