package com.luma.camera.core.camera

import androidx.camera.core.MeteringPoint
import androidx.camera.core.Preview
import androidx.lifecycle.LifecycleOwner
import com.luma.camera.domain.model.AspectRatioOption
import com.luma.camera.domain.model.CameraError
import com.luma.camera.domain.model.CaptureMode
import com.luma.camera.domain.model.CapturePhotoResult
import com.luma.camera.domain.model.CaptureVideoResult
import com.luma.camera.domain.model.DateStampConfig
import com.luma.camera.domain.model.FilterParameters
import com.luma.camera.domain.model.FilterPreset
import com.luma.camera.domain.model.FlashMode
import com.luma.camera.domain.model.LensFacing
import com.luma.camera.domain.model.VideoFpsOption
import com.luma.camera.domain.model.VideoQualityOption
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

interface CameraController {
    val capabilities: StateFlow<CameraCapabilities>
    val activeLens: StateFlow<LensFacing>
    val zoomRatio: StateFlow<Float>
    val exposureIndex: StateFlow<Int>
    val isBound: StateFlow<Boolean>
    val isTorchEnabled: StateFlow<Boolean>
    val isRecording: StateFlow<Boolean>
    val recordingDurationMs: StateFlow<Long>
    val isCapturingPhoto: StateFlow<Boolean>
    val isFinalizingCinemaVideo: StateFlow<Boolean>
    val errors: SharedFlow<CameraError>

    fun setSurfaceProvider(surfaceProvider: Preview.SurfaceProvider)

    suspend fun bind(
        lifecycleOwner: LifecycleOwner,
        lensFacing: LensFacing,
        mode: CaptureMode,
        flashMode: FlashMode,
        videoQuality: VideoQualityOption,
        videoFps: VideoFpsOption,
    )

    fun setFilter(preset: FilterPreset?, parameters: FilterParameters? = null)

    fun setDateStampEnabled(enabled: Boolean)

    fun setDateStampConfig(config: DateStampConfig)

    fun setAspectRatio(aspectRatio: AspectRatioOption)

    fun setFlashMode(flashMode: FlashMode)

    fun setTorchEnabled(enabled: Boolean)

    fun setZoomRatio(ratio: Float)

    fun scaleZoomBy(scaleFactor: Float)

    fun setExposureCompensationIndex(index: Int)

    fun focusOnPoint(meteringPoint: MeteringPoint)

    fun updateTargetRotation(surfaceRotation: Int)

    fun updatePreviewDisplayRotation(displayRotation: Int)

    suspend fun capturePhoto(onCaptureStarted: () -> Unit = {}): Result<CapturePhotoResult>

    fun startRecording(
        withAudio: Boolean,
        onStarted: () -> Unit,
        onFinalized: (Result<CaptureVideoResult>) -> Unit,
    )

    fun stopRecording()

    fun unbind()

    fun release()
}
