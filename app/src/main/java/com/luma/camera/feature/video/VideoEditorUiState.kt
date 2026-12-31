package com.luma.camera.feature.video

import android.graphics.Bitmap
import com.luma.camera.domain.model.DateStampPreset
import com.luma.camera.domain.model.FilterPreset
import com.luma.camera.domain.model.MediaItem
import com.luma.camera.domain.model.VideoEditingState

enum class VideoStudioTab(val label: String) {
    FILTERS("Filters"),
    ADJUST("Adjust"),
    CURVES("Curves"),
    HSL("HSL"),
    GRADE("Grade"),
    TRIM("Trim"),
    AUDIO("Audio"),
    STAMP("Stamp"),
    EXPORT("Output"),
}

enum class VideoAdjustment(
    val label: String,
    val min: Float,
    val max: Float,
    val defaultValue: Float = 0f,
) {
    EXPOSURE("Exposure", -1f, 1f),
    BRIGHTNESS("Brightness", -0.5f, 0.5f),
    CONTRAST("Contrast", -0.5f, 0.6f),
    SATURATION("Saturation", -1f, 1f),
    VIBRANCE("Vibrance", -1f, 1f),
    TEMPERATURE("Temp", -1f, 1f),
    TINT("Tint", -1f, 1f),
    HIGHLIGHTS("Highlights", -1f, 1f),
    SHADOWS("Shadows", -1f, 1f),
    WHITES("Whites", -1f, 1f),
    BLACKS("Blacks", -1f, 1f),
    FADE("Fade", 0f, 0.4f),
    GRAIN("Grain", 0f, 0.25f),
    GRAIN_SIZE("Grain Size", -0.5f, 1.5f),
    GRAIN_COLOR("Color Grain", 0f, 1f),
    VIGNETTE("Vignette", 0f, 0.7f),
    BLOOM("Bloom", 0f, 0.7f),
    HALATION("Halation", 0f, 0.6f),
    HALATION_WARMTH("Hal Warmth", -0.5f, 0.5f),
    LIGHT_LEAK("Light Leak", 0f, 0.8f),
}

sealed interface VideoExportStatus {
    data object Idle : VideoExportStatus
    data class Processing(val progress: Float) : VideoExportStatus
    data class Completed(val mediaId: Long, val displayName: String, val width: Int, val height: Int) : VideoExportStatus
    data class Failed(val message: String) : VideoExportStatus
}

data class VideoEditorUiState(
    val mediaItem: MediaItem? = null,
    val displayWidth: Int = 1080,
    val displayHeight: Int = 1920,
    val sourceHasAudio: Boolean = true,
    val editingState: VideoEditingState = VideoEditingState(),
    val initialEditingState: VideoEditingState = VideoEditingState(),
    val availableFilters: List<FilterPreset> = emptyList(),
    val userLookTagsById: Map<String, List<String>> = emptyMap(),
    val favoriteFilterIds: Set<String> = emptySet(),
    val recentFilterIds: List<String> = emptyList(),
    val savedDateStampPresets: List<DateStampPreset> = emptyList(),
    val thumbnails: List<Bitmap> = emptyList(),
    val thumbnailSourceBitmap: Bitmap? = null,
    val selectedTab: VideoStudioTab = VideoStudioTab.FILTERS,
    val selectedAdjustment: VideoAdjustment = VideoAdjustment.EXPOSURE,
    val isPlaying: Boolean = false,
    val currentPositionMs: Long = 0L,
    val seekRequest: Pair<Long, Long>? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val isLoading: Boolean = true,
    val exportStatus: VideoExportStatus = VideoExportStatus.Idle,
    val showDiscardDialog: Boolean = false,
    val savedNotice: String? = null,
    val errorMessage: String? = null,
    val cameraLabel: String = "",
    val gpsText: String? = null,
) {
    val isExporting: Boolean get() = exportStatus is VideoExportStatus.Processing
    val hasUnsavedChanges: Boolean get() = editingState.hasChangesComparedTo(initialEditingState)
}
