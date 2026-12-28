package com.luma.camera.feature.settings

import com.luma.camera.domain.model.VideoFpsOption
import com.luma.camera.domain.model.VideoQualityOption

/**
 * Settings contract shared between quick camera controls and the future Settings screen.
 */
data class CameraSettingsSnapshot(
    val preferredVideoQuality: VideoQualityOption = VideoQualityOption.FHD_1080P,
    val preferredVideoFps: VideoFpsOption = VideoFpsOption.FPS_30,
    val recordAudioByDefault: Boolean = true,
    val showGrid: Boolean = false,
)
