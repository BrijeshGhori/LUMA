package com.luma.camera.domain.repository

import com.luma.camera.domain.model.MediaItem
import com.luma.camera.domain.model.MediaType
import kotlinx.coroutines.flow.Flow

interface MediaRepository {
    fun observeAllMedia(): Flow<List<MediaItem>>
    fun observeMediaByType(type: MediaType): Flow<List<MediaItem>>
    fun observeFavorites(): Flow<List<MediaItem>>
    fun observeEdited(): Flow<List<MediaItem>>
    fun observeLatestMedia(): Flow<MediaItem?>
    suspend fun getById(id: Long): MediaItem?
    suspend fun insert(item: MediaItem): Long
    suspend fun deleteById(id: Long)
    suspend fun setFavorite(id: Long, favorite: Boolean)
    suspend fun updateAppliedFilter(id: Long, presetId: String?)
}
