package com.luma.camera.domain.model

enum class CaptureMode {
    PHOTO,
    VIDEO,
}

enum class LensFacing {
    BACK,
    FRONT,
}

enum class FlashMode {
    OFF,
    ON,
    AUTO,
}

enum class AspectRatioOption(val label: String, val ratioWidth: Float, val ratioHeight: Float) {
    RATIO_4_3("4:3", 3f, 4f),
    RATIO_16_9("16:9", 9f, 16f),
    RATIO_1_1("1:1", 1f, 1f),
    RATIO_2_39_1("2.39:1", 2.39f, 1f),
}

enum class VideoQualityOption(val label: String) {
    UHD_4K("4K"),
    FHD_1080P("1080p"),
}

enum class VideoFpsOption(val fps: Int, val label: String) {
    FPS_30(30, "30 FPS"),
    FPS_60(60, "60 FPS"),
}

enum class MediaType {
    PHOTO,
    VIDEO,
}

data class CameraPreferences(
    val preferredLens: LensFacing = LensFacing.BACK,
    val flashMode: FlashMode = FlashMode.OFF,
    val preferredVideoQuality: VideoQualityOption = VideoQualityOption.FHD_1080P,
    val preferredVideoFps: VideoFpsOption = VideoFpsOption.FPS_30,
    val aspectRatio: AspectRatioOption = AspectRatioOption.RATIO_4_3,
    val recordAudioByDefault: Boolean = true,
    val showGrid: Boolean = false,
    val dateStampEnabled: Boolean = false,
    val dateStampConfig: DateStampConfig = DateStampConfig(),
    val savedDateStampPresets: List<DateStampPreset> = emptyList(),
    val favoriteFilterIds: Set<String> = emptySet(),
    val recentFilterIds: List<String> = emptyList(),
)

data class CapturePhotoResult(
    val uriString: String,
    val displayName: String,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    val timestampMs: Long,
    val lensFacing: LensFacing,
    val appliedFilterPresetId: String? = null,
)

data class CaptureVideoResult(
    val uriString: String,
    val displayName: String,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val sizeBytes: Long,
    val timestampMs: Long,
    val lensFacing: LensFacing,
    val hasAudio: Boolean,
    val appliedFilterPresetId: String? = null,
)

sealed interface CameraError {
    data object CameraUnavailable : CameraError
    data object CameraPermissionDenied : CameraError
    data object AudioPermissionDeniedFallback : CameraError
    data class BindingFailed(val message: String) : CameraError
    data class CaptureFailed(val message: String) : CameraError
    data class RecordingFailed(val message: String) : CameraError
    data class StorageUnavailable(val message: String) : CameraError
    data class CameraRuntimeError(val code: Int, val message: String) : CameraError
}
