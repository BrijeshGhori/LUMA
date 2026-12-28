package com.luma.camera.domain.repository

import com.luma.camera.domain.model.AspectRatioOption
import com.luma.camera.domain.model.CameraPreferences
import com.luma.camera.domain.model.DateStampConfig
import com.luma.camera.domain.model.DateStampPreset
import com.luma.camera.domain.model.FlashMode
import com.luma.camera.domain.model.LensFacing
import com.luma.camera.domain.model.VideoFpsOption
import com.luma.camera.domain.model.VideoQualityOption
import kotlinx.coroutines.flow.Flow

interface PreferencesRepository {
    val preferences: Flow<CameraPreferences>
    suspend fun setPreferredLens(lensFacing: LensFacing)
    suspend fun setFlashMode(flashMode: FlashMode)
    suspend fun setPreferredVideoQuality(quality: VideoQualityOption)
    suspend fun setPreferredVideoFps(fps: VideoFpsOption)
    suspend fun setAspectRatio(aspectRatio: AspectRatioOption)
    suspend fun setRecordAudioByDefault(enabled: Boolean)
    suspend fun setShowGrid(enabled: Boolean)
    suspend fun setDateStampEnabled(enabled: Boolean)
    suspend fun setDateStampConfig(config: DateStampConfig)
    suspend fun saveCustomDateStampPreset(preset: DateStampPreset)
    suspend fun deleteCustomDateStampPreset(presetId: String)
    suspend fun toggleFavoriteFilter(presetId: String)
    suspend fun recordRecentFilter(presetId: String)
}
