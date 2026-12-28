package com.luma.camera.core.camera

import android.util.Range
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import com.luma.camera.domain.model.FlashMode
import com.luma.camera.domain.model.LensFacing
import com.luma.camera.domain.model.VideoFpsOption
import com.luma.camera.domain.model.VideoQualityOption

fun LensFacing.toCameraSelector(): CameraSelector = when (this) {
    LensFacing.BACK -> CameraSelector.DEFAULT_BACK_CAMERA
    LensFacing.FRONT -> CameraSelector.DEFAULT_FRONT_CAMERA
}

fun FlashMode.toImageCaptureFlashMode(): Int = when (this) {
    FlashMode.OFF -> ImageCapture.FLASH_MODE_OFF
    FlashMode.ON -> ImageCapture.FLASH_MODE_ON
    FlashMode.AUTO -> ImageCapture.FLASH_MODE_AUTO
}

fun Quality.toVideoQualityOption(): VideoQualityOption? = when (this) {
    Quality.UHD -> VideoQualityOption.UHD_4K
    Quality.FHD -> VideoQualityOption.FHD_1080P
    else -> null
}

fun VideoQualityOption.toCameraXQuality(): Quality = when (this) {
    VideoQualityOption.UHD_4K -> Quality.UHD
    VideoQualityOption.FHD_1080P -> Quality.FHD
}

fun buildSelectableVideoQualities(supported: List<Quality>): List<VideoQualityOption> =
    listOf(VideoQualityOption.UHD_4K, VideoQualityOption.FHD_1080P)
        .filter { it.toCameraXQuality() in supported }
        .ifEmpty { listOf(VideoQualityOption.FHD_1080P) }

fun buildQualitySelector(
    preferred: VideoQualityOption,
    supported: List<Quality>,
): QualitySelector {
    val target = preferred.toCameraXQuality()
    val effectiveTarget = if (supported.isEmpty() || target in supported) {
        target
    } else {
        when {
            Quality.FHD in supported -> Quality.FHD
            Quality.UHD in supported -> Quality.UHD
            Quality.HD in supported -> Quality.HD
            Quality.SD in supported -> Quality.SD
            else -> supported.first()
        }
    }
    return QualitySelector.from(
        effectiveTarget,
        FallbackStrategy.lowerQualityOrHigherThan(effectiveTarget),
    )
}

fun formatBoundVideoQualityLabel(
    width: Int,
    height: Int,
    fallbackLabel: String,
): String {
    val longEdge = maxOf(width, height)
    return when {
        longEdge >= 3600 -> VideoQualityOption.UHD_4K.label
        longEdge >= 1800 -> VideoQualityOption.FHD_1080P.label
        longEdge >= 1200 -> "720p"
        longEdge > 0 -> "480p"
        else -> fallbackLabel
    }
}

fun resolveActiveQualityLabel(
    preferred: VideoQualityOption,
    supported: List<Quality>,
): String {
    if (supported.isEmpty()) return preferred.label
    val target = preferred.toCameraXQuality()
    if (target in supported) return preferred.label
    return when {
        Quality.FHD in supported -> VideoQualityOption.FHD_1080P.label
        Quality.UHD in supported -> VideoQualityOption.UHD_4K.label
        Quality.HD in supported -> "720p"
        Quality.SD in supported -> "480p"
        else -> preferred.label
    }
}

fun resolveSupportedFpsOptions(availableRanges: Array<Range<Int>>?): List<VideoFpsOption> {
    if (availableRanges.isNullOrEmpty()) return listOf(VideoFpsOption.FPS_30)
    val supports60 = availableRanges.any { it.upper >= 60 }
    val supports30 = availableRanges.any { it.upper >= 30 }
    return buildList {
        if (supports30 || !supports60) add(VideoFpsOption.FPS_30)
        if (supports60) add(VideoFpsOption.FPS_60)
    }
}

fun resolveTargetFpsRange(
    desired: VideoFpsOption,
    availableRanges: Array<Range<Int>>?,
): Range<Int> {
    val target = desired.fps
    if (availableRanges.isNullOrEmpty()) return Range(target, target)
    // Prefer a fixed [target, target] range; otherwise choose the best range reaching target.
    availableRanges.firstOrNull { it.lower == target && it.upper == target }?.let { return it }
    availableRanges
        .filter { it.upper == target }
        .maxByOrNull { it.lower }
        ?.let { return it }
    availableRanges
        .filter { it.upper >= 30 }
        .maxByOrNull { it.lower }
        ?.let { return it }
    return Range(30, 30)
}

fun buildQuickZoomStops(minZoomRatio: Float, maxZoomRatio: Float): List<Float> {
    if (maxZoomRatio <= minZoomRatio + 0.05f) return listOf(1f)
    val stops = mutableListOf<Float>()
    if (minZoomRatio < 0.9f) {
        stops += ((minZoomRatio * 10f).toInt() / 10f).coerceAtLeast(0.5f)
    }
    stops += 1f
    if (maxZoomRatio >= 2f) {
        stops += 2f
    }
    if (maxZoomRatio >= 5f) {
        stops += 5f
    }
    return stops.distinct().sorted()
}
