package com.luma.camera.core.camera

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.view.OrientationEventListener
import android.view.Surface
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.DynamicRange
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.MeteringPoint
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ZoomState
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.AudioStats
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Observer
import com.luma.camera.core.graphics.CameraEffectProcessor
import com.luma.camera.core.graphics.FilterEngine
import com.luma.camera.core.graphics.LumaSurfaceProcessor
import com.luma.camera.core.permissions.LocationCoordinatesProvider
import com.luma.camera.core.permissions.PermissionManager
import com.luma.camera.core.storage.MediaStoreStorage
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class CameraXController(
    context: Context,
    private val mediaStoreStorage: MediaStoreStorage,
    private val filterEngine: FilterEngine,
) : CameraController {

    private val appContext = context.applicationContext
    private val mainExecutor: Executor = ContextCompat.getMainExecutor(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var effectProcessor: CameraEffectProcessor? = LumaSurfaceProcessor(
        filterEngine = filterEngine,
        onEffectError = { throwable ->
            _errors.tryEmit(
                CameraError.CameraRuntimeError(
                    code = -1,
                    message = throwable.localizedMessage ?: "Live filter renderer error.",
                ),
            )
        },
    )

    private var cameraProvider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var observedCameraInfo: CameraInfo? = null
    private var surfaceProvider: Preview.SurfaceProvider? = null

    private var previewUseCase: Preview? = null
    private var imageCaptureUseCase: ImageCapture? = null
    private var videoCaptureUseCase: VideoCapture<Recorder>? = null
    private var activeRecording: Recording? = null
    private var activeRecordingFileName: String = ""
    private var activeRecordingStartedMs: Long = 0L
    private var activeRecordingHasAudio: Boolean = false
    private var activeRecordingLens: LensFacing = LensFacing.BACK
    private var activeRecordingFilterId: String? = null
    private var activeRecordingAspectRatio: AspectRatioOption = AspectRatioOption.RATIO_4_3
    private var currentRotation: Int = Surface.ROTATION_0
    private var previewDisplayRotation: Int = Surface.ROTATION_0
    private var currentFlashMode: FlashMode = FlashMode.OFF
    private var activePreset: FilterPreset? = null
    private var activeParameters: FilterParameters? = null
    private var dateStampEnabled: Boolean = false
    private var dateStampConfig: DateStampConfig = DateStampConfig()

    private val _capabilities = MutableStateFlow(CameraCapabilities())
    override val capabilities: StateFlow<CameraCapabilities> = _capabilities.asStateFlow()

    private val _activeLens = MutableStateFlow(LensFacing.BACK)
    override val activeLens: StateFlow<LensFacing> = _activeLens.asStateFlow()

    private val _zoomRatio = MutableStateFlow(1f)
    override val zoomRatio: StateFlow<Float> = _zoomRatio.asStateFlow()

    private val _exposureIndex = MutableStateFlow(0)
    override val exposureIndex: StateFlow<Int> = _exposureIndex.asStateFlow()

    private val _isBound = MutableStateFlow(false)
    override val isBound: StateFlow<Boolean> = _isBound.asStateFlow()

    private val _isTorchEnabled = MutableStateFlow(false)
    override val isTorchEnabled: StateFlow<Boolean> = _isTorchEnabled.asStateFlow()

    private val _isRecording = MutableStateFlow(false)
    override val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _recordingDurationMs = MutableStateFlow(0L)
    override val recordingDurationMs: StateFlow<Long> = _recordingDurationMs.asStateFlow()

    // Independent monotonic timer so elapsed duration stays accurate across focus loss & status gaps.
    private val timerHandler = Handler(Looper.getMainLooper())
    private var recordingStartElapsedNanos: Long = 0L
    private val recordingTimerTick = object : Runnable {
        override fun run() {
            if (!_isRecording.value || recordingStartElapsedNanos <= 0L) return
            val elapsedMs = ((SystemClock.elapsedRealtimeNanos() - recordingStartElapsedNanos) / 1_000_000L)
                .coerceAtLeast(0L)
            if (elapsedMs > _recordingDurationMs.value) {
                _recordingDurationMs.value = elapsedMs
            }
            timerHandler.postDelayed(this, RECORDING_TIMER_TICK_MS)
        }
    }

    private val _isCapturingPhoto = MutableStateFlow(false)
    override val isCapturingPhoto: StateFlow<Boolean> = _isCapturingPhoto.asStateFlow()

    private val _isFinalizingCinemaVideo = MutableStateFlow(false)
    override val isFinalizingCinemaVideo: StateFlow<Boolean> = _isFinalizingCinemaVideo.asStateFlow()

    private val cinemaVideoCropper = CinematicVideoCropper(appContext)

    @Volatile
    private var activeAspectRatio: AspectRatioOption = AspectRatioOption.RATIO_4_3

    private val _errors = MutableSharedFlow<CameraError>(extraBufferCapacity = 8)
    override val errors: SharedFlow<CameraError> = _errors.asSharedFlow()

    private val zoomObserver = Observer<ZoomState> { zoomState ->
        _zoomRatio.value = zoomState.zoomRatio
        val current = _capabilities.value
        if (current.minZoomRatio != zoomState.minZoomRatio ||
            current.maxZoomRatio != zoomState.maxZoomRatio
        ) {
            _capabilities.value = current.copy(
                minZoomRatio = zoomState.minZoomRatio,
                maxZoomRatio = zoomState.maxZoomRatio,
            )
        }
    }

    private val cameraStateObserver = Observer<CameraState> { state ->
        val error = state.error ?: return@Observer
        val message = when (error.code) {
            CameraState.ERROR_MAX_CAMERAS_IN_USE -> "Maximum number of cameras are already in use."
            CameraState.ERROR_CAMERA_IN_USE -> "Camera is currently in use by another app."
            CameraState.ERROR_OTHER_RECOVERABLE_ERROR -> "Camera encountered a recoverable error."
            CameraState.ERROR_STREAM_CONFIG -> "Camera stream configuration failed."
            CameraState.ERROR_CAMERA_DISABLED -> "Camera is disabled by device policy."
            CameraState.ERROR_CAMERA_FATAL_ERROR -> "Camera encountered a fatal hardware error."
            CameraState.ERROR_DO_NOT_DISTURB_MODE_ENABLED ->
                "Camera unavailable while Do Not Disturb restricts access."
            else -> "Camera error (code ${error.code})."
        }
        _errors.tryEmit(CameraError.CameraRuntimeError(error.code, message))
    }

    private val orientationListener = object : OrientationEventListener(appContext) {
        override fun onOrientationChanged(orientation: Int) {
            if (orientation == ORIENTATION_UNKNOWN) return
            val rotation = when (orientation) {
                in 45 until 135 -> Surface.ROTATION_270
                in 135 until 225 -> Surface.ROTATION_180
                in 225 until 315 -> Surface.ROTATION_90
                else -> Surface.ROTATION_0
            }
            if (rotation != currentRotation) {
                updateTargetRotation(rotation)
            }
        }
    }

    init {
        if (orientationListener.canDetectOrientation()) {
            orientationListener.enable()
        }
    }

    override fun setSurfaceProvider(surfaceProvider: Preview.SurfaceProvider) {
        this.surfaceProvider = surfaceProvider
        previewUseCase?.setSurfaceProvider(surfaceProvider)
    }

    override fun setFilter(preset: FilterPreset?, parameters: FilterParameters?) {
        activePreset = preset
        activeParameters = parameters
        effectProcessor?.updateFilter(preset, parameters) ?: filterEngine.setPreset(preset, parameters)
    }

    override fun setDateStampEnabled(enabled: Boolean) {
        dateStampEnabled = enabled
    }

    override fun setDateStampConfig(config: DateStampConfig) {
        dateStampConfig = config
    }

    override fun setAspectRatio(aspectRatio: AspectRatioOption) {
        activeAspectRatio = aspectRatio
        val engine = filterEngine
        if (engine is com.luma.camera.core.graphics.LumaFilterEngine) {
            engine.setTargetAspectRatio(
                if (aspectRatio == AspectRatioOption.RATIO_2_39_1) {
                    AspectRatioCropMath.CINEMA_SCOPE_RATIO
                } else {
                    null
                },
            )
        }
    }

    override suspend fun bind(
        lifecycleOwner: LifecycleOwner,
        lensFacing: LensFacing,
        mode: CaptureMode,
        flashMode: FlashMode,
        videoQuality: VideoQualityOption,
        videoFps: VideoFpsOption,
    ) {
        if (activeRecording != null) {
            stopRecording()
        }

        val provider = try {
            ensureCameraProvider()
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            _isBound.value = false
            _errors.tryEmit(
                CameraError.BindingFailed(e.localizedMessage ?: "Failed to initialize camera provider."),
            )
            return
        }

        val hasBack = runCatching { provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) }.getOrDefault(false)
        val hasFront = runCatching { provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) }.getOrDefault(false)

        if (!hasBack && !hasFront) {
            _isBound.value = false
            _capabilities.value = CameraCapabilities(hasBackCamera = false, hasFrontCamera = false)
            _errors.tryEmit(CameraError.CameraUnavailable)
            return
        }

        val resolvedLens = when {
            lensFacing == LensFacing.BACK && hasBack -> LensFacing.BACK
            lensFacing == LensFacing.FRONT && hasFront -> LensFacing.FRONT
            hasBack -> LensFacing.BACK
            else -> LensFacing.FRONT
        }

        val cameraSelector = resolvedLens.toCameraSelector()
        val supportedQualities = querySupportedVideoQualities(provider, cameraSelector)
        val availableFpsRanges = querySupportedFpsRanges(provider, cameraSelector)
        val supportedFpsOptions = resolveSupportedFpsOptions(availableFpsRanges)
        val effectiveFps = if (videoFps in supportedFpsOptions) {
            videoFps
        } else {
            supportedFpsOptions.firstOrNull() ?: VideoFpsOption.FPS_30
        }
        val targetFpsRange = resolveTargetFpsRange(effectiveFps, availableFpsRanges)
        val hasActiveFilter = activePreset != null && activePreset?.id != "original"
        // Hardware evidence on physical device (V2502): routing 4K (2160x3840) through
        // StreamSharing/EGL + c2.qti.avc.encoder drops video to 11-25 FPS and causes
        // Media3MuxerImpl to truncate the audio track, whereas filtered 1080p runs at a
        // locked 30.02 FPS with 0 gaps and full audio, and unfiltered 4K runs direct at 29.74 FPS.
        val effectiveVideoQuality = if (
            mode == CaptureMode.VIDEO &&
            hasActiveFilter &&
            videoQuality == VideoQualityOption.UHD_4K
        ) {
            VideoQualityOption.FHD_1080P
        } else {
            videoQuality
        }
        val qualitySelector = buildQualitySelector(effectiveVideoQuality, supportedQualities)

        val supportsUltraHdr = mode == CaptureMode.PHOTO &&
            !hasActiveFilter &&
            querySupportsUltraHdrJpeg(provider, cameraSelector)
        val preview = buildPreviewUseCase(mode)
        var imageCapture = buildImageCaptureUseCase(flashMode, useUltraHdr = supportsUltraHdr)
        val videoCapture = buildVideoCaptureUseCase(qualitySelector, targetFpsRange)

        surfaceProvider?.let { preview.setSurfaceProvider(it) }

        detachCameraObservers()
        provider.unbindAll()

        var effectBound = false
        val processor = effectProcessor
        val primaryUseCase = if (mode == CaptureMode.VIDEO) videoCapture else imageCapture
        val expectsUhd4k = mode == CaptureMode.VIDEO &&
            effectiveVideoQuality == VideoQualityOption.UHD_4K &&
            Quality.UHD in supportedQualities
        // Skip StreamSharing/GL when:
        // - VIDEO mode with Original (keeps hardware-direct ISP -> MediaCodec with zero lag).
        // - PHOTO mode with Original on Ultra HDR-capable hardware (preserves hardware gain map!).
        val shouldAttachEffect = processor != null &&
            (hasActiveFilter || (mode == CaptureMode.PHOTO && !supportsUltraHdr))

        // Bind dedicated mode pair (Preview + VideoCapture at 16:9 in VIDEO mode,
        // Preview + ImageCapture at 4:3 in PHOTO mode).
        var boundCamera: Camera? = if (shouldAttachEffect) {
            try {
                val group = UseCaseGroup.Builder()
                    .addUseCase(preview)
                    .addUseCase(primaryUseCase)
                    .addEffect(processor.createCameraEffect())
                    .build()
                provider.bindToLifecycle(lifecycleOwner, cameraSelector, group).also {
                    effectBound = true
                }
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }

        // If StreamSharing/CameraEffect downgraded an explicit 4K request below 4K,
        // rebind cleanly without the GL effect so the video records at true 4K.
        if (boundCamera != null && effectBound && expectsUhd4k) {
            val boundSize = videoCapture.resolutionInfo?.resolution
            val longEdge = if (boundSize != null) maxOf(boundSize.width, boundSize.height) else 0
            if (longEdge in 1 until 3600) {
                provider.unbindAll()
                boundCamera = null
                effectBound = false
            }
        }

        // Fallback without CameraEffect (strict hardware stream limits, true 4K, or Ultra HDR quirk)
        if (boundCamera == null) {
            try {
                provider.unbindAll()
                val fallbackGroup = UseCaseGroup.Builder()
                    .addUseCase(preview)
                    .addUseCase(primaryUseCase)
                    .build()
                boundCamera = provider.bindToLifecycle(lifecycleOwner, cameraSelector, fallbackGroup).also {
                    effectBound = false
                }
            } catch (fallbackError: Exception) {
                if (supportsUltraHdr && mode == CaptureMode.PHOTO) {
                    try {
                        provider.unbindAll()
                        imageCapture = buildImageCaptureUseCase(flashMode, useUltraHdr = false)
                        val sdrGroup = UseCaseGroup.Builder()
                            .addUseCase(preview)
                            .addUseCase(imageCapture)
                            .build()
                        boundCamera = provider.bindToLifecycle(lifecycleOwner, cameraSelector, sdrGroup).also {
                            effectBound = false
                        }
                    } catch (sdrError: Exception) {
                        _isBound.value = false
                        _errors.tryEmit(
                            CameraError.BindingFailed(
                                sdrError.localizedMessage ?: "Unable to bind camera use cases on this device.",
                            ),
                        )
                        return
                    }
                } else {
                    _isBound.value = false
                    _errors.tryEmit(
                        CameraError.BindingFailed(
                            fallbackError.localizedMessage ?: "Unable to bind camera use cases on this device.",
                        ),
                    )
                    return
                }
            }
        }

        if (boundCamera == null) {
            _isBound.value = false
            _errors.tryEmit(CameraError.CameraUnavailable)
            return
        }

        val combinedBinding = false
        val actualVideoSize = if (mode == CaptureMode.VIDEO) {
            videoCapture.resolutionInfo?.resolution
        } else {
            null
        }

        camera = boundCamera
        previewUseCase = preview
        imageCaptureUseCase = if (mode == CaptureMode.PHOTO) imageCapture else null
        videoCaptureUseCase = if (mode == CaptureMode.VIDEO) videoCapture else null
        currentFlashMode = flashMode
        _activeLens.value = resolvedLens
        _isTorchEnabled.value = false
        _exposureIndex.value = boundCamera.cameraInfo.exposureState.exposureCompensationIndex
        _zoomRatio.value = boundCamera.cameraInfo.zoomState.value?.zoomRatio ?: 1f
        _isBound.value = true

        attachCameraObservers(boundCamera.cameraInfo)
        updateCapabilities(
            cameraInfo = boundCamera.cameraInfo,
            hasBack = hasBack,
            hasFront = hasFront,
            supportedQualities = supportedQualities,
            preferredQuality = effectiveVideoQuality,
            actualVideoWidth = actualVideoSize?.width ?: 0,
            actualVideoHeight = actualVideoSize?.height ?: 0,
            supportedFps = supportedFpsOptions,
            activeFps = effectiveFps,
            combinedBinding = combinedBinding,
            effectActive = effectBound,
        )
    }

    override fun setFlashMode(flashMode: FlashMode) {
        currentFlashMode = flashMode
        imageCaptureUseCase?.flashMode = flashMode.toImageCaptureFlashMode()
    }

    override fun setTorchEnabled(enabled: Boolean) {
        val activeCamera = camera ?: return
        if (!activeCamera.cameraInfo.hasFlashUnit()) return
        activeCamera.cameraControl.enableTorch(enabled)
        _isTorchEnabled.value = enabled
    }

    override fun setZoomRatio(ratio: Float) {
        val activeCamera = camera ?: return
        val zoomState = activeCamera.cameraInfo.zoomState.value ?: return
        val clamped = ratio.coerceIn(zoomState.minZoomRatio, zoomState.maxZoomRatio)
        activeCamera.cameraControl.setZoomRatio(clamped)
    }

    override fun scaleZoomBy(scaleFactor: Float) {
        val activeCamera = camera ?: return
        val zoomState = activeCamera.cameraInfo.zoomState.value ?: return
        val target = (zoomState.zoomRatio * scaleFactor)
            .coerceIn(zoomState.minZoomRatio, zoomState.maxZoomRatio)
        activeCamera.cameraControl.setZoomRatio(target)
    }

    override fun setExposureCompensationIndex(index: Int) {
        val activeCamera = camera ?: return
        val state = activeCamera.cameraInfo.exposureState
        if (!state.isExposureCompensationSupported) return
        val range = state.exposureCompensationRange
        val clamped = index.coerceIn(range.lower, range.upper)
        activeCamera.cameraControl.setExposureCompensationIndex(clamped)
        _exposureIndex.value = clamped
    }

    override fun focusOnPoint(meteringPoint: MeteringPoint) {
        val activeCamera = camera ?: return
        val action = FocusMeteringAction.Builder(
            meteringPoint,
            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE,
        )
            .setAutoCancelDuration(3, TimeUnit.SECONDS)
            .build()
        activeCamera.cameraControl.startFocusAndMetering(action)
    }

    override fun updateTargetRotation(surfaceRotation: Int) {
        currentRotation = surfaceRotation
        imageCaptureUseCase?.targetRotation = surfaceRotation
        videoCaptureUseCase?.targetRotation = surfaceRotation
    }

    override fun updatePreviewDisplayRotation(displayRotation: Int) {
        previewDisplayRotation = displayRotation
        previewUseCase?.targetRotation = displayRotation
    }

    override suspend fun capturePhoto(onCaptureStarted: () -> Unit): Result<CapturePhotoResult> {
        val capture = imageCaptureUseCase
            ?: return Result.failure(IllegalStateException("Photo capture is not ready."))

        if (!PermissionManager.hasStorageWritePermission(appContext)) {
            return Result.failure(SecurityException("Storage permission required on this Android version."))
        }

        if (_isCapturingPhoto.value) {
            return Result.failure(IllegalStateException("Capture already in progress."))
        }

        _isCapturingPhoto.value = true
        val timestampMs = System.currentTimeMillis()
        val lens = _activeLens.value
        val presetSnapshot = activePreset
        val paramsSnapshot = activeParameters
        val captureLocation = if (dateStampConfig.includeGps) {
            LocationCoordinatesProvider.getBestLocation(appContext, timeoutMs = 2500L)
        } else {
            null
        }
        Log.d(
            "LumaGPS",
            "capturePhoto: includeGps=${dateStampConfig.includeGps} hasLocation=${captureLocation != null}",
        )
        val (displayName, outputOptions) = mediaStoreStorage.createPhotoOutputOptions(
            isFrontCamera = lens == LensFacing.FRONT,
            timestampMs = timestampMs,
            location = captureLocation,
        )
        capture.flashMode = currentFlashMode.toImageCaptureFlashMode()
        capture.targetRotation = currentRotation

        return try {
            val savedUri = suspendCancellableCoroutine<Uri> { continuation ->
                capture.takePicture(
                    outputOptions,
                    mainExecutor,
                    object : ImageCapture.OnImageSavedCallback {
                        override fun onCaptureStarted() {
                            onCaptureStarted()
                        }

                        override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                            val uri = outputFileResults.savedUri
                            if (uri != null) {
                                continuation.resume(uri)
                            } else {
                                continuation.resumeWithException(
                                    IllegalStateException("Photo saved without a MediaStore URI."),
                                )
                            }
                        }

                        override fun onError(exception: ImageCaptureException) {
                            continuation.resumeWithException(exception)
                        }
                    },
                )
            }

            // Apply center 2.39:1 crop (when selected), exact GLSL/LUT shader, and optional date stamp while preserving EXIF.
            val stamp = dateStampEnabled
            val stampConfigSnapshot = dateStampConfig
            val aspectSnapshot = activeAspectRatio
            val needsFilter = presetSnapshot != null && presetSnapshot.id != "original"
            val needsCrop = aspectSnapshot == AspectRatioOption.RATIO_2_39_1
            val appliedPresetId = if (needsFilter || stamp || needsCrop) {
                val effectiveParams = (paramsSnapshot ?: FilterParameters(
                    presetId = presetSnapshot?.id ?: "original",
                    intensity = presetSnapshot?.defaultIntensity ?: 0f,
                )).copy(
                    dateStampEnabled = stamp,
                    dateStampConfig = stampConfigSnapshot,
                )
                val applied = mediaStoreStorage.applyFilterToSavedPhoto(
                    uri = savedUri,
                    filterEngine = filterEngine,
                    preset = presetSnapshot,
                    parameters = effectiveParams,
                    timestampMs = timestampMs,
                    targetAspectRatio = aspectSnapshot,
                    fallbackGpsLocation = captureLocation,
                )
                if (applied && needsFilter) presetSnapshot?.id else null
            } else {
                if (captureLocation != null) {
                    mediaStoreStorage.writeGpsToSavedPhoto(savedUri, captureLocation)
                }
                null
            }

            val descriptor = mediaStoreStorage.inspectPhotoMetadata(savedUri, displayName)
            Result.success(
                CapturePhotoResult(
                    uriString = descriptor.uri.toString(),
                    displayName = descriptor.displayName,
                    width = descriptor.width,
                    height = descriptor.height,
                    sizeBytes = descriptor.sizeBytes,
                    timestampMs = timestampMs,
                    lensFacing = lens,
                    appliedFilterPresetId = appliedPresetId,
                ),
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            _isCapturingPhoto.value = false
        }
    }

    @SuppressLint("MissingPermission")
    override fun startRecording(
        withAudio: Boolean,
        onStarted: () -> Unit,
        onFinalized: (Result<CaptureVideoResult>) -> Unit,
    ) {
        val videoCapture = videoCaptureUseCase
        if (videoCapture == null) {
            onFinalized(Result.failure(IllegalStateException("Video recording is not ready.")))
            return
        }

        if (activeRecording != null) return

        if (!PermissionManager.hasStorageWritePermission(appContext)) {
            onFinalized(Result.failure(SecurityException("Storage permission required on this Android version.")))
            return
        }

        val timestampMs = System.currentTimeMillis()
        val lens = _activeLens.value
        val (displayName, outputOptions) = mediaStoreStorage.createVideoOutputOptions(timestampMs)
        val allowAudio = withAudio && PermissionManager.hasAudioPermission(appContext)

        activeRecordingFileName = displayName
        activeRecordingStartedMs = timestampMs
        activeRecordingHasAudio = allowAudio
        activeRecordingLens = lens
        activeRecordingFilterId = activePreset?.id?.takeIf { it != "original" }
        activeRecordingAspectRatio = activeAspectRatio
        videoCapture.targetRotation = currentRotation

        var pending = videoCapture.output.prepareRecording(appContext, outputOptions)
        if (allowAudio) {
            pending = pending.withAudioEnabled()
        }

        var reportedAudioIssue = false
        activeRecording = pending.start(mainExecutor) { event ->
            when (event) {
                is VideoRecordEvent.Start -> {
                    Log.i(TAG, "Recording started: audio=$allowAudio filter=$activeRecordingFilterId file=$displayName")
                    recordingStartElapsedNanos = SystemClock.elapsedRealtimeNanos()
                    _isRecording.value = true
                    _recordingDurationMs.value = 0L
                    timerHandler.removeCallbacks(recordingTimerTick)
                    timerHandler.postDelayed(recordingTimerTick, RECORDING_TIMER_TICK_MS)
                    onStarted()
                }

                is VideoRecordEvent.Status -> {
                    val statsMs = event.recordingStats.recordedDurationNanos / 1_000_000L
                    val monoMs = if (recordingStartElapsedNanos > 0L) {
                        ((SystemClock.elapsedRealtimeNanos() - recordingStartElapsedNanos) / 1_000_000L).coerceAtLeast(0L)
                    } else {
                        0L
                    }
                    _recordingDurationMs.value = maxOf(statsMs, monoMs)
                    if (allowAudio && !reportedAudioIssue) {
                        val audioState = event.recordingStats.audioStats.audioState
                        if (audioState == AudioStats.AUDIO_STATE_ENCODER_ERROR ||
                            audioState == AudioStats.AUDIO_STATE_SOURCE_ERROR ||
                            audioState == AudioStats.AUDIO_STATE_MUTED
                        ) {
                            reportedAudioIssue = true
                            val reason = event.recordingStats.audioStats.errorCause?.localizedMessage
                                ?: "Audio track interrupted (state $audioState)."
                            Log.e(TAG, "Audio failure during recording: $reason", event.recordingStats.audioStats.errorCause)
                            _errors.tryEmit(CameraError.RecordingFailed(reason))
                        }
                    }
                }

                is VideoRecordEvent.Finalize -> {
                    val fileName = activeRecordingFileName
                    val startedMs = activeRecordingStartedMs
                    val hasAudio = activeRecordingHasAudio
                    val recordedLens = activeRecordingLens
                    val filterId = activeRecordingFilterId
                    val recordedAspect = activeRecordingAspectRatio
                    val fallbackDurationMs = event.recordingStats.recordedDurationNanos / 1_000_000L
                    val fallbackSizeBytes = event.recordingStats.numBytesRecorded
                    val finalAudioState = event.recordingStats.audioStats.audioState
                    Log.i(
                        TAG,
                        "Recording finalized: err=${event.error} durMs=$fallbackDurationMs bytes=$fallbackSizeBytes audioState=$finalAudioState filter=$filterId",
                    )

                    activeRecording = null
                    timerHandler.removeCallbacks(recordingTimerTick)
                    recordingStartElapsedNanos = 0L
                    _isRecording.value = false
                    _recordingDurationMs.value = 0L

                    val outputUri = event.outputResults.outputUri
                    val isUsableOutput = outputUri != Uri.EMPTY && (
                        !event.hasError() ||
                            event.error == VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED ||
                            event.error == VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED ||
                            event.error == VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE
                        )

                    if (!isUsableOutput) {
                        val message = event.cause?.localizedMessage
                            ?: "Recording failed (error code ${event.error})."
                        onFinalized(Result.failure(IllegalStateException(message)))
                        return@start
                    }

                    scope.launch {
                        if (recordedAspect == AspectRatioOption.RATIO_2_39_1) {
                            _isFinalizingCinemaVideo.value = true
                            try {
                                val cropResult = cinemaVideoCropper.cropToCinemaScope(outputUri)
                                cropResult.onFailure { err ->
                                    _errors.tryEmit(
                                        CameraError.RecordingFailed(
                                            "Saved 16:9 clip (2.39:1 crop failed: ${err.message ?: "codec error"}).",
                                        ),
                                    )
                                }
                            } finally {
                                _isFinalizingCinemaVideo.value = false
                            }
                        }
                        val descriptor = mediaStoreStorage.inspectVideoMetadata(
                            uri = outputUri,
                            fallbackDisplayName = fileName,
                            fallbackDurationMs = fallbackDurationMs,
                            fallbackSizeBytes = fallbackSizeBytes,
                        )
                        onFinalized(
                            Result.success(
                                CaptureVideoResult(
                                    uriString = descriptor.uri.toString(),
                                    displayName = descriptor.displayName,
                                    width = descriptor.width,
                                    height = descriptor.height,
                                    durationMs = descriptor.durationMs,
                                    sizeBytes = descriptor.sizeBytes,
                                    timestampMs = startedMs,
                                    lensFacing = recordedLens,
                                    hasAudio = hasAudio,
                                    appliedFilterPresetId = filterId,
                                ),
                            ),
                        )
                    }
                }
            }
        }
    }

    override fun stopRecording() {
        activeRecording?.stop()
    }

    override fun unbind() {
        if (activeRecording != null) {
            stopRecording()
        }
        detachCameraObservers()
        cameraProvider?.unbindAll()
        camera = null
        previewUseCase = null
        imageCaptureUseCase = null
        videoCaptureUseCase = null
        _isBound.value = false
        _isTorchEnabled.value = false
    }

    override fun release() {
        timerHandler.removeCallbacks(recordingTimerTick)
        recordingStartElapsedNanos = 0L
        orientationListener.disable()
        unbind()
        effectProcessor?.release()
        effectProcessor = null
        scope.cancel()
    }

    private suspend fun ensureCameraProvider(): ProcessCameraProvider {
        cameraProvider?.let { return it }
        return withContext(Dispatchers.Main.immediate) {
            val future = ProcessCameraProvider.getInstance(appContext)
            suspendCancellableCoroutine { continuation ->
                future.addListener(
                    {
                        try {
                            val provider = future.get()
                            cameraProvider = provider
                            continuation.resume(provider)
                        } catch (e: Exception) {
                            continuation.resumeWithException(e)
                        }
                    },
                    mainExecutor,
                )
            }
        }
    }

    private fun buildPreviewUseCase(mode: CaptureMode): Preview {
        val aspectStrategy = if (mode == CaptureMode.VIDEO) {
            AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
        } else {
            AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
        }
        val resolutionSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(aspectStrategy)
            .build()
        return Preview.Builder()
            .setResolutionSelector(resolutionSelector)
            .setTargetRotation(previewDisplayRotation)
            .build()
    }

    private fun querySupportsUltraHdrJpeg(
        provider: ProcessCameraProvider,
        selector: CameraSelector,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
        return runCatching {
            val info = provider.getCameraInfo(selector)
            val caps = ImageCapture.getImageCaptureCapabilities(info)
            ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR in caps.supportedOutputFormats
        }.getOrDefault(false)
    }

    private fun buildImageCaptureUseCase(
        flashMode: FlashMode,
        useUltraHdr: Boolean = false,
    ): ImageCapture {
        val resolutionSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
            .build()
        val builder = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .setResolutionSelector(resolutionSelector)
            .setFlashMode(flashMode.toImageCaptureFlashMode())
            .setTargetRotation(currentRotation)
        if (useUltraHdr && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            builder.setOutputFormat(ImageCapture.OUTPUT_FORMAT_JPEG_ULTRA_HDR)
        }
        return builder.build()
    }

    private fun buildVideoCaptureUseCase(
        qualitySelector: QualitySelector,
        targetFpsRange: Range<Int>,
    ): VideoCapture<Recorder> {
        val recorder = Recorder.Builder()
            .setQualitySelector(qualitySelector)
            .setAspectRatio(AspectRatio.RATIO_16_9)
            .build()
        return VideoCapture.Builder(recorder)
            .setTargetFrameRate(targetFpsRange)
            .setTargetRotation(currentRotation)
            .build()
    }

    private fun querySupportedVideoQualities(
        provider: ProcessCameraProvider,
        selector: CameraSelector,
    ): List<Quality> = runCatching {
        val info = provider.getCameraInfo(selector)
        Recorder.getVideoCapabilities(info).getSupportedQualities(DynamicRange.SDR)
    }.getOrDefault(emptyList())

    @OptIn(ExperimentalCamera2Interop::class)
    private fun querySupportedFpsRanges(
        provider: ProcessCameraProvider,
        selector: CameraSelector,
    ): Array<Range<Int>>? = runCatching {
        val info = provider.getCameraInfo(selector)
        Camera2CameraInfo.from(info)
            .getCameraCharacteristic(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
    }.getOrNull()

    private fun attachCameraObservers(cameraInfo: CameraInfo) {
        observedCameraInfo = cameraInfo
        cameraInfo.zoomState.observeForever(zoomObserver)
        cameraInfo.cameraState.observeForever(cameraStateObserver)
    }

    private fun detachCameraObservers() {
        observedCameraInfo?.let { info ->
            info.zoomState.removeObserver(zoomObserver)
            info.cameraState.removeObserver(cameraStateObserver)
        }
        observedCameraInfo = null
    }

    private fun updateCapabilities(
        cameraInfo: CameraInfo,
        hasBack: Boolean,
        hasFront: Boolean,
        supportedQualities: List<Quality>,
        preferredQuality: VideoQualityOption,
        actualVideoWidth: Int,
        actualVideoHeight: Int,
        supportedFps: List<VideoFpsOption>,
        activeFps: VideoFpsOption,
        combinedBinding: Boolean,
        effectActive: Boolean,
    ) {
        val zoomState = cameraInfo.zoomState.value
        val exposureState = cameraInfo.exposureState
        val supportsHdr = runCatching {
            Recorder.getVideoCapabilities(cameraInfo).supportedDynamicRanges
                .any { it != DynamicRange.SDR }
        }.getOrDefault(false)
        val fallbackLabel = resolveActiveQualityLabel(preferredQuality, supportedQualities)
        val activeQualityLabel = if (actualVideoWidth > 0 && actualVideoHeight > 0) {
            formatBoundVideoQualityLabel(actualVideoWidth, actualVideoHeight, fallbackLabel)
        } else {
            fallbackLabel
        }

        _capabilities.value = CameraCapabilities(
            hasBackCamera = hasBack,
            hasFrontCamera = hasFront,
            hasFlashUnit = cameraInfo.hasFlashUnit(),
            minZoomRatio = zoomState?.minZoomRatio ?: 1f,
            maxZoomRatio = zoomState?.maxZoomRatio ?: 1f,
            isExposureSupported = exposureState.isExposureCompensationSupported,
            exposureMinIndex = exposureState.exposureCompensationRange.lower,
            exposureMaxIndex = exposureState.exposureCompensationRange.upper,
            exposureStepEv = exposureState.exposureCompensationStep.toFloat(),
            supportedVideoQualities = buildSelectableVideoQualities(supportedQualities),
            activeVideoQualityLabel = activeQualityLabel,
            supportedVideoFps = supportedFps,
            activeVideoFpsLabel = activeFps.label,
            isCombinedBindingActive = combinedBinding,
            isEffectActive = effectActive,
            isHdrSupported = supportsHdr,
        )
    }

    private companion object {
        const val TAG = "LumaRecorder"
        const val RECORDING_TIMER_TICK_MS = 100L
    }
}
