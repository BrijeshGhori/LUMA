package com.luma.camera.data.repository

import com.luma.camera.data.datastore.CameraPreferencesDataStore
import com.luma.camera.domain.model.AspectRatioOption
import com.luma.camera.domain.model.CameraPreferences
import com.luma.camera.domain.model.DateStampConfig
import com.luma.camera.domain.model.DateStampPreset
import com.luma.camera.domain.model.FlashMode
import com.luma.camera.domain.model.LensFacing
import com.luma.camera.domain.model.VideoFpsOption
import com.luma.camera.domain.model.VideoQualityOption
import com.luma.camera.domain.repository.PreferencesRepository
import kotlinx.coroutines.flow.Flow

class DataStorePreferencesRepository(
    private val preferencesDataStore: CameraPreferencesDataStore,
) : PreferencesRepository {
    override val preferences: Flow<CameraPreferences> = preferencesDataStore.preferencesFlow

    override suspend fun setPreferredLens(lensFacing: LensFacing) {
        preferencesDataStore.setPreferredLens(lensFacing)
    }

    override suspend fun setFlashMode(flashMode: FlashMode) {
        preferencesDataStore.setFlashMode(flashMode)
    }

    override suspend fun setPreferredVideoQuality(quality: VideoQualityOption) {
        preferencesDataStore.setPreferredVideoQuality(quality)
    }

    override suspend fun setPreferredVideoFps(fps: VideoFpsOption) {
        preferencesDataStore.setPreferredVideoFps(fps)
    }

    override suspend fun setAspectRatio(aspectRatio: AspectRatioOption) {
        preferencesDataStore.setAspectRatio(aspectRatio)
    }

    override suspend fun setRecordAudioByDefault(enabled: Boolean) {
        preferencesDataStore.setRecordAudioByDefault(enabled)
    }

    override suspend fun setShowGrid(enabled: Boolean) {
        preferencesDataStore.setShowGrid(enabled)
    }

    override suspend fun setDateStampEnabled(enabled: Boolean) {
        preferencesDataStore.setDateStampEnabled(enabled)
    }

    override suspend fun setDateStampConfig(config: DateStampConfig) {
        preferencesDataStore.setDateStampConfig(config)
    }

    override suspend fun saveCustomDateStampPreset(preset: DateStampPreset) {
        preferencesDataStore.saveCustomDateStampPreset(preset)
    }

    override suspend fun deleteCustomDateStampPreset(presetId: String) {
        preferencesDataStore.deleteCustomDateStampPreset(presetId)
    }

    override suspend fun toggleFavoriteFilter(presetId: String) {
        preferencesDataStore.toggleFavoriteFilter(presetId)
    }

    override suspend fun recordRecentFilter(presetId: String) {
        preferencesDataStore.recordRecentFilter(presetId)
    }
}
