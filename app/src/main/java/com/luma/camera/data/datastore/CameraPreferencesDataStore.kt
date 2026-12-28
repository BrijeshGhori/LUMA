package com.luma.camera.data.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.luma.camera.domain.model.AspectRatioOption
import com.luma.camera.domain.model.CameraPreferences
import com.luma.camera.domain.model.DateStampConfig
import com.luma.camera.domain.model.DateStampPreset
import com.luma.camera.domain.model.FlashMode
import com.luma.camera.domain.model.LensFacing
import com.luma.camera.domain.model.VideoFpsOption
import com.luma.camera.domain.model.VideoQualityOption
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.cameraPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "luma_camera_preferences",
)

class CameraPreferencesDataStore(context: Context) {
    private val dataStore = context.applicationContext.cameraPreferencesDataStore

    val preferencesFlow: Flow<CameraPreferences> = dataStore.data
        .catch { exception ->
            if (exception is IOException) emit(emptyPreferences()) else throw exception
        }
        .map { prefs ->
            CameraPreferences(
                preferredLens = prefs[KEY_PREFERRED_LENS]
                    ?.let { runCatching { LensFacing.valueOf(it) }.getOrNull() }
                    ?: LensFacing.BACK,
                flashMode = prefs[KEY_FLASH_MODE]
                    ?.let { runCatching { FlashMode.valueOf(it) }.getOrNull() }
                    ?: FlashMode.OFF,
                preferredVideoQuality = prefs[KEY_VIDEO_QUALITY]
                    ?.let { runCatching { VideoQualityOption.valueOf(it) }.getOrNull() }
                    ?: VideoQualityOption.FHD_1080P,
                preferredVideoFps = prefs[KEY_VIDEO_FPS]
                    ?.let { runCatching { VideoFpsOption.valueOf(it) }.getOrNull() }
                    ?: VideoFpsOption.FPS_30,
                aspectRatio = prefs[KEY_ASPECT_RATIO]
                    ?.let { runCatching { AspectRatioOption.valueOf(it) }.getOrNull() }
                    ?: AspectRatioOption.RATIO_4_3,
                recordAudioByDefault = prefs[KEY_RECORD_AUDIO] ?: true,
                showGrid = prefs[KEY_SHOW_GRID] ?: false,
                dateStampEnabled = prefs[KEY_DATE_STAMP] ?: false,
                dateStampConfig = DateStampJsonCodec.decodeConfig(prefs[KEY_DATE_STAMP_CONFIG]),
                savedDateStampPresets = DateStampJsonCodec.decodePresets(prefs[KEY_DATE_STAMP_PRESETS]),
                favoriteFilterIds = prefs[KEY_FAVORITE_FILTERS] ?: emptySet(),
                recentFilterIds = prefs[KEY_RECENT_FILTERS]
                    ?.split(",")
                    ?.filter { it.isNotBlank() }
                    ?: emptyList(),
            )
        }

    suspend fun setPreferredLens(lensFacing: LensFacing) {
        dataStore.edit { it[KEY_PREFERRED_LENS] = lensFacing.name }
    }

    suspend fun setFlashMode(flashMode: FlashMode) {
        dataStore.edit { it[KEY_FLASH_MODE] = flashMode.name }
    }

    suspend fun setPreferredVideoQuality(quality: VideoQualityOption) {
        dataStore.edit { it[KEY_VIDEO_QUALITY] = quality.name }
    }

    suspend fun setPreferredVideoFps(fps: VideoFpsOption) {
        dataStore.edit { it[KEY_VIDEO_FPS] = fps.name }
    }

    suspend fun setAspectRatio(aspectRatio: AspectRatioOption) {
        dataStore.edit { it[KEY_ASPECT_RATIO] = aspectRatio.name }
    }

    suspend fun setRecordAudioByDefault(enabled: Boolean) {
        dataStore.edit { it[KEY_RECORD_AUDIO] = enabled }
    }

    suspend fun setShowGrid(enabled: Boolean) {
        dataStore.edit { it[KEY_SHOW_GRID] = enabled }
    }

    suspend fun setDateStampEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_DATE_STAMP] = enabled }
    }

    suspend fun setDateStampConfig(config: DateStampConfig) {
        dataStore.edit { it[KEY_DATE_STAMP_CONFIG] = DateStampJsonCodec.encodeConfig(config) }
    }

    suspend fun saveCustomDateStampPreset(preset: DateStampPreset) {
        dataStore.edit { prefs ->
            val current = DateStampJsonCodec.decodePresets(prefs[KEY_DATE_STAMP_PRESETS])
            val updated = listOf(preset.copy(isUserSaved = true)) + current.filterNot { it.id == preset.id }
            prefs[KEY_DATE_STAMP_PRESETS] = DateStampJsonCodec.encodePresets(updated)
        }
    }

    suspend fun deleteCustomDateStampPreset(presetId: String) {
        dataStore.edit { prefs ->
            val current = DateStampJsonCodec.decodePresets(prefs[KEY_DATE_STAMP_PRESETS])
            val updated = current.filterNot { it.id == presetId }
            prefs[KEY_DATE_STAMP_PRESETS] = DateStampJsonCodec.encodePresets(updated)
        }
    }

    suspend fun toggleFavoriteFilter(presetId: String) {
        if (presetId == "original") return
        dataStore.edit { prefs ->
            val current = prefs[KEY_FAVORITE_FILTERS] ?: emptySet()
            prefs[KEY_FAVORITE_FILTERS] = if (presetId in current) {
                current - presetId
            } else {
                current + presetId
            }
        }
    }

    suspend fun recordRecentFilter(presetId: String) {
        if (presetId == "original") return
        dataStore.edit { prefs ->
            val current = prefs[KEY_RECENT_FILTERS]
                ?.split(",")
                ?.filter { it.isNotBlank() }
                ?: emptyList()
            val updated = (listOf(presetId) + current.filterNot { it == presetId }).take(10)
            prefs[KEY_RECENT_FILTERS] = updated.joinToString(",")
        }
    }

    private companion object {
        val KEY_PREFERRED_LENS = stringPreferencesKey("preferred_lens")
        val KEY_FLASH_MODE = stringPreferencesKey("flash_mode")
        val KEY_VIDEO_QUALITY = stringPreferencesKey("preferred_video_quality")
        val KEY_VIDEO_FPS = stringPreferencesKey("preferred_video_fps")
        val KEY_ASPECT_RATIO = stringPreferencesKey("aspect_ratio")
        val KEY_RECORD_AUDIO = booleanPreferencesKey("record_audio_by_default")
        val KEY_SHOW_GRID = booleanPreferencesKey("show_grid")
        val KEY_DATE_STAMP = booleanPreferencesKey("date_stamp_enabled")
        val KEY_DATE_STAMP_CONFIG = stringPreferencesKey("date_stamp_config_json")
        val KEY_DATE_STAMP_PRESETS = stringPreferencesKey("date_stamp_saved_presets_json")
        val KEY_FAVORITE_FILTERS = stringSetPreferencesKey("favorite_filter_ids")
        val KEY_RECENT_FILTERS = stringPreferencesKey("recent_filter_ids")
    }
}
