package com.luma.camera.data.repository

import com.luma.camera.data.database.UserLookDao
import com.luma.camera.data.database.toDomain
import com.luma.camera.data.database.toEntity
import com.luma.camera.domain.model.UserLook
import com.luma.camera.domain.repository.UserLookRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class LocalUserLookRepository(
    private val dao: UserLookDao,
) : UserLookRepository {
    override fun observeAll(): Flow<List<UserLook>> =
        dao.observeAll().map { rows -> rows.map { it.toDomain() } }

    override suspend fun getAll(): List<UserLook> =
        dao.getAll().map { it.toDomain() }

    override suspend fun save(look: UserLook) {
        dao.upsert(look.toEntity())
    }

    override suspend fun deleteById(id: String) {
        dao.deleteById(id)
    }
}
