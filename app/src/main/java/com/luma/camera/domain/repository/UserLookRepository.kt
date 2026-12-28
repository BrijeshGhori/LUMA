package com.luma.camera.domain.repository

import com.luma.camera.domain.model.UserLook
import kotlinx.coroutines.flow.Flow

interface UserLookRepository {
    fun observeAll(): Flow<List<UserLook>>
    suspend fun getAll(): List<UserLook>
    suspend fun save(look: UserLook)
    suspend fun deleteById(id: String)
}
