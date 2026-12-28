package com.luma.camera.core.camera

import com.luma.camera.domain.model.LensFacing
import com.luma.camera.domain.model.VideoFpsOption
import com.luma.camera.domain.model.VideoQualityOption

data class CameraCapabilities(
    val hasBackCamera: Boolean = false,
    val hasFrontCamera: Boolean = false,
    val hasFlashUnit: Boolean = false,
    val minZoomRatio: Float = 1f,
    val maxZoomRatio: Float = 1f,
    val isExposureSupported: Boolean = false,
    val exposureMinIndex: Int = 0,
    val exposureMaxIndex: Int = 0,
    val exposureStepEv: Float = 0f,
    val supportedVideoQualities: List<VideoQualityOption> = emptyList(),
    val activeVideoQualityLabel: String = "1080p",
    val supportedVideoFps: List<VideoFpsOption> = listOf(VideoFpsOption.FPS_30),
    val activeVideoFpsLabel: String = "30 FPS",
    val isCombinedBindingActive: Boolean = true,
    val isEffectActive: Boolean = false,
    val isHdrSupported: Boolean = false,
) {
    fun hasLens(lensFacing: LensFacing): Boolean = when (lensFacing) {
        LensFacing.BACK -> hasBackCamera
        LensFacing.FRONT -> hasFrontCamera
    }

    val canSwitchCamera: Boolean
        get() = hasBackCamera && hasFrontCamera

    val quickZoomStops: List<Float>
        get() = buildQuickZoomStops(minZoomRatio, maxZoomRatio)
}
