package com.luma.camera.feature.camera

import com.luma.camera.core.camera.CameraCapabilities
import com.luma.camera.domain.model.AspectRatioOption
import com.luma.camera.domain.model.CaptureMode
import com.luma.camera.domain.model.DateStampConfig
import com.luma.camera.domain.model.DateStampPreset
import com.luma.camera.domain.model.FilterPreset
import com.luma.camera.domain.model.FlashMode
import com.luma.camera.domain.model.LensFacing
import com.luma.camera.domain.model.MediaItem
import com.luma.camera.domain.model.VideoFpsOption
import com.luma.camera.domain.model.VideoQualityOption

data class CameraUiState(
    val mode: CaptureMode = CaptureMode.PHOTO,
    val lensFacing: LensFacing = LensFacing.BACK,
    val flashMode: FlashMode = FlashMode.OFF,
    val isTorchEnabled: Boolean = false,
    val aspectRatio: AspectRatioOption = AspectRatioOption.RATIO_4_3,
    val preferredVideoQuality: VideoQualityOption = VideoQualityOption.FHD_1080P,
    val preferredVideoFps: VideoFpsOption = VideoFpsOption.FPS_30,
    val recordAudioEnabled: Boolean = true,
    val showGrid: Boolean = false,
    val dateStampEnabled: Boolean = false,
    val dateStampConfig: DateStampConfig = DateStampConfig(),
    val savedDateStampPresets: List<DateStampPreset> = emptyList(),
    val isExposurePanelVisible: Boolean = false,
    val isFilterStripVisible: Boolean = false,
    val isSettingsSheetVisible: Boolean = false,
    val availableFilters: List<FilterPreset> = emptyList(),
    val userLookTagsById: Map<String, List<String>> = emptyMap(),
    val favoriteFilterIds: Set<String> = emptySet(),
    val recentFilterIds: List<String> = emptyList(),
    val selectedFilterId: String = "original",
    val filterIntensity: Float = 0.9f,
    val zoomRatio: Float = 1f,
    val exposureIndex: Int = 0,
    val isCameraBound: Boolean = false,
    val isCapturingPhoto: Boolean = false,
    val isRecordingVideo: Boolean = false,
    val isFinalizingCinemaVideo: Boolean = false,
    val recordingDurationMs: Long = 0L,
    val capabilities: CameraCapabilities = CameraCapabilities(),
    val latestMedia: MediaItem? = null,
    val errorMessage: String? = null,
    val statusNotice: String? = null,
    val shutterPulseToken: Long = 0L,
)
