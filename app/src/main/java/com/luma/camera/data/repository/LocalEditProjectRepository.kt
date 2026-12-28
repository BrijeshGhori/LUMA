package com.luma.camera.data.repository

import com.luma.camera.data.database.EditProjectDao
import com.luma.camera.data.database.toDomain
import com.luma.camera.data.database.toEntity
import com.luma.camera.domain.model.EditProject
import com.luma.camera.domain.repository.EditProjectRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class LocalEditProjectRepository(
    private val dao: EditProjectDao,
) : EditProjectRepository {
    override fun observeAll(): Flow<List<EditProject>> =
        dao.observeAll().map { rows -> rows.map { it.toDomain() } }

    override fun observeDrafts(): Flow<List<EditProject>> =
        dao.observeDrafts().map { rows -> rows.map { it.toDomain() } }

    override suspend fun getAll(): List<EditProject> =
        dao.getAll().map { it.toDomain() }

    override suspend fun getByMediaId(mediaId: Long): EditProject? =
        dao.getByMediaId(mediaId)?.toDomain()

    override suspend fun saveProject(project: EditProject) {
        dao.upsert(project.toEntity())
    }

    override suspend fun deleteProject(mediaId: Long) {
        dao.deleteByMediaId(mediaId)
    }
}
