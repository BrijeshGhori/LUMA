package com.luma.camera.data.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface UserLookDao {
    @Query("SELECT * FROM user_looks ORDER BY created_at_ms DESC")
    fun observeAll(): Flow<List<UserLookEntity>>

    @Query("SELECT * FROM user_looks ORDER BY created_at_ms DESC")
    suspend fun getAll(): List<UserLookEntity>

    @Query("SELECT * FROM user_looks WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): UserLookEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: UserLookEntity)

    @Query("DELETE FROM user_looks WHERE id = :id")
    suspend fun deleteById(id: String)
}
