package com.luma.camera.domain.repository

import com.luma.camera.domain.model.EditProject
import kotlinx.coroutines.flow.Flow

interface EditProjectRepository {
    fun observeAll(): Flow<List<EditProject>>
    fun observeDrafts(): Flow<List<EditProject>>
    suspend fun getAll(): List<EditProject>
    suspend fun getByMediaId(mediaId: Long): EditProject?
    suspend fun saveProject(project: EditProject)
    suspend fun deleteProject(mediaId: Long)
}
