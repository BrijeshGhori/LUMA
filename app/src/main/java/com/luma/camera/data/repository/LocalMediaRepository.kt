package com.luma.camera.data.repository

import com.luma.camera.data.database.MediaDao
import com.luma.camera.data.database.toDomain
import com.luma.camera.data.database.toEntity
import com.luma.camera.domain.model.MediaItem
import com.luma.camera.domain.model.MediaType
import com.luma.camera.domain.repository.MediaRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class LocalMediaRepository(
    private val mediaDao: MediaDao,
) : MediaRepository {
    override fun observeAllMedia(): Flow<List<MediaItem>> =
        mediaDao.observeAll().map { entities -> entities.map { it.toDomain() } }

    override fun observeMediaByType(type: MediaType): Flow<List<MediaItem>> =
        mediaDao.observeByType(type.name).map { entities -> entities.map { it.toDomain() } }

    override fun observeFavorites(): Flow<List<MediaItem>> =
        mediaDao.observeFavorites().map { entities -> entities.map { it.toDomain() } }

    override fun observeEdited(): Flow<List<MediaItem>> =
        mediaDao.observeEdited().map { entities -> entities.map { it.toDomain() } }

    override fun observeLatestMedia(): Flow<MediaItem?> =
        mediaDao.observeLatest().map { it?.toDomain() }

    override suspend fun getById(id: Long): MediaItem? =
        mediaDao.getById(id)?.toDomain()

    override suspend fun insert(item: MediaItem): Long =
        mediaDao.insert(item.toEntity())

    override suspend fun deleteById(id: Long) {
        mediaDao.deleteById(id)
    }

    override suspend fun setFavorite(id: Long, favorite: Boolean) {
        mediaDao.setFavorite(id, favorite)
    }

    override suspend fun updateAppliedFilter(id: Long, presetId: String?) {
        mediaDao.updateAppliedFilter(id, presetId, System.currentTimeMillis())
    }
}
