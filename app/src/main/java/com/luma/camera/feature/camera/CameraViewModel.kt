package com.luma.camera.feature.camera

import android.net.Uri
import androidx.camera.core.MeteringPoint
import androidx.camera.core.Preview
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.luma.camera.core.camera.CameraController
import com.luma.camera.core.permissions.LocationCoordinatesProvider
import com.luma.camera.data.repository.CustomLutRepository
import com.luma.camera.domain.model.AspectRatioOption
import com.luma.camera.domain.model.CameraError
import com.luma.camera.domain.model.CaptureMode
import com.luma.camera.domain.model.DateStampPreset
import com.luma.camera.domain.model.FilterParameters
import com.luma.camera.domain.model.FilterPreset
import com.luma.camera.domain.model.FlashMode
import com.luma.camera.domain.model.LensFacing
import com.luma.camera.domain.model.MediaItem
import com.luma.camera.domain.model.MediaType
import com.luma.camera.domain.model.UserLook
import com.luma.camera.domain.model.VideoFpsOption
import com.luma.camera.domain.model.VideoQualityOption
import com.luma.camera.domain.repository.MediaRepository
import com.luma.camera.domain.repository.PreferencesRepository
import com.luma.camera.domain.repository.UserLookRepository
import com.luma.camera.feature.filters.FilterCatalog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class CameraViewModel(
    private val cameraController: CameraController,
    private val mediaRepository: MediaRepository,
    private val preferencesRepository: PreferencesRepository,
    private val userLookRepository: UserLookRepository,
    private val filterCatalog: FilterCatalog,
    private val customLutRepository: CustomLutRepository,
) : ViewModel() {

    private var cachedUserLooks: List<UserLook> = emptyList()

    private val _uiState = MutableStateFlow(
        CameraUiState(
            availableFilters = mergeFilters(
                userLooks = emptyList(),
                lutPresets = customLutRepository.customLuts.value.map { it.toFilterPreset() },
            ),
        ),
    )
    val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

    private var hasLoadedPreferences = false

    init {
        observeCameraController()
        observeLatestMedia()
        observePreferences()
        observeCustomLuts()
        observeUserLooks()
    }

    private fun observeCustomLuts() {
        viewModelScope.launch {
            customLutRepository.customLuts.collect { records ->
                val merged = mergeFilters(cachedUserLooks, records.map { it.toFilterPreset() })
                _uiState.update { state ->
                    state.copy(availableFilters = merged)
                }
            }
        }
    }

    private fun observeUserLooks() {
        viewModelScope.launch {
            userLookRepository.observeAll().collect { looks ->
                cachedUserLooks = looks
                val luts = customLutRepository.customLuts.value.map { it.toFilterPreset() }
                val merged = mergeFilters(looks, luts)
                val tagsMap = looks.associate { it.id to it.tags }
                _uiState.update { state ->
                    state.copy(availableFilters = merged, userLookTagsById = tagsMap)
                }
            }
        }
    }

    private fun mergeFilters(userLooks: List<UserLook>, lutPresets: List<FilterPreset>): List<FilterPreset> {
        val builtIn = filterCatalog.getPresets()
        val original = builtIn.firstOrNull { it.id == "original" }
        val rest = builtIn.filterNot { it.id == "original" }
        return listOfNotNull(original) + userLooks.map { it.toFilterPreset() } + lutPresets + rest
    }

    private fun findPresetById(id: String): FilterPreset? =
        _uiState.value.availableFilters.firstOrNull { it.id == id } ?: filterCatalog.getById(id)

    private fun observePreferences() {
        viewModelScope.launch {
            preferencesRepository.preferences.collect { prefs ->
                if (!hasLoadedPreferences) {
                    hasLoadedPreferences = true
                    cameraController.setDateStampEnabled(prefs.dateStampEnabled)
                    cameraController.setDateStampConfig(prefs.dateStampConfig)
                    cameraController.setAspectRatio(prefs.aspectRatio)
                    _uiState.update { state ->
                        state.copy(
                            lensFacing = prefs.preferredLens,
                            flashMode = prefs.flashMode,
                            preferredVideoQuality = prefs.preferredVideoQuality,
                            preferredVideoFps = prefs.preferredVideoFps,
                            aspectRatio = prefs.aspectRatio,
                            recordAudioEnabled = prefs.recordAudioByDefault,
                            showGrid = prefs.showGrid,
                            dateStampEnabled = prefs.dateStampEnabled,
                            dateStampConfig = prefs.dateStampConfig,
                            savedDateStampPresets = prefs.savedDateStampPresets,
                            favoriteFilterIds = prefs.favoriteFilterIds,
                            recentFilterIds = prefs.recentFilterIds,
                        )
                    }
                } else {
                    cameraController.setDateStampEnabled(prefs.dateStampEnabled)
                    cameraController.setDateStampConfig(prefs.dateStampConfig)
                    _uiState.update { state ->
                        state.copy(
                            favoriteFilterIds = prefs.favoriteFilterIds,
                            recentFilterIds = prefs.recentFilterIds,
                            dateStampEnabled = prefs.dateStampEnabled,
                            dateStampConfig = prefs.dateStampConfig,
                            savedDateStampPresets = prefs.savedDateStampPresets,
                        )
                    }
                }
            }
        }
    }

    private fun observeLatestMedia() {
        viewModelScope.launch {
            mediaRepository.observeLatestMedia().collect { item ->
                _uiState.update { it.copy(latestMedia = item) }
            }
        }
    }

    private fun observeCameraController() {
        viewModelScope.launch {
            cameraController.capabilities.collect { caps ->
                _uiState.update { it.copy(capabilities = caps) }
            }
        }
        viewModelScope.launch {
            cameraController.activeLens.collect { lens ->
                _uiState.update { it.copy(lensFacing = lens) }
            }
        }
        viewModelScope.launch {
            cameraController.zoomRatio.collect { zoom ->
                _uiState.update { it.copy(zoomRatio = zoom) }
            }
        }
        viewModelScope.launch {
            cameraController.exposureIndex.collect { evIndex ->
                _uiState.update { it.copy(exposureIndex = evIndex) }
            }
        }
        viewModelScope.launch {
            cameraController.isFinalizingCinemaVideo.collect { finalizing ->
                _uiState.update { it.copy(isFinalizingCinemaVideo = finalizing) }
            }
        }
        viewModelScope.launch {
            cameraController.isBound.collect { bound ->
                _uiState.update { it.copy(isCameraBound = bound) }
            }
        }
        viewModelScope.launch {
            cameraController.isTorchEnabled.collect { enabled ->
                _uiState.update { it.copy(isTorchEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            cameraController.isCapturingPhoto.collect { capturing ->
                _uiState.update { it.copy(isCapturingPhoto = capturing) }
            }
        }
        viewModelScope.launch {
            cameraController.isRecording.collect { recording ->
                _uiState.update { it.copy(isRecordingVideo = recording) }
            }
        }
        viewModelScope.launch {
            cameraController.recordingDurationMs.collect { duration ->
                _uiState.update { it.copy(recordingDurationMs = duration) }
            }
        }
        viewModelScope.launch {
            cameraController.errors.collect { error ->
                _uiState.update { it.copy(errorMessage = error.toUserMessage()) }
            }
        }
    }

    fun attachPreviewSurface(surfaceProvider: Preview.SurfaceProvider) {
        cameraController.setSurfaceProvider(surfaceProvider)
    }

    fun bindCamera(lifecycleOwner: LifecycleOwner) {
        viewModelScope.launch {
            if (!hasLoadedPreferences) {
                val prefs = preferencesRepository.preferences.first()
                hasLoadedPreferences = true
                cameraController.setDateStampEnabled(prefs.dateStampEnabled)
                cameraController.setDateStampConfig(prefs.dateStampConfig)
                _uiState.update {
                    it.copy(
                        lensFacing = prefs.preferredLens,
                        flashMode = prefs.flashMode,
                        preferredVideoQuality = prefs.preferredVideoQuality,
                        preferredVideoFps = prefs.preferredVideoFps,
                        aspectRatio = prefs.aspectRatio,
                        recordAudioEnabled = prefs.recordAudioByDefault,
                        showGrid = prefs.showGrid,
                        dateStampEnabled = prefs.dateStampEnabled,
                        dateStampConfig = prefs.dateStampConfig,
                        savedDateStampPresets = prefs.savedDateStampPresets,
                        favoriteFilterIds = prefs.favoriteFilterIds,
                        recentFilterIds = prefs.recentFilterIds,
                    )
                }
            }
            val current = _uiState.value
            cameraController.bind(
                lifecycleOwner = lifecycleOwner,
                lensFacing = current.lensFacing,
                mode = current.mode,
                flashMode = current.flashMode,
                videoQuality = current.preferredVideoQuality,
                videoFps = current.preferredVideoFps,
            )
        }
    }

    fun onPermissionRevoked() {
        cameraController.unbind()
        _uiState.update { it.copy(isCameraBound = false) }
    }

    fun selectMode(mode: CaptureMode, lifecycleOwner: LifecycleOwner) {
        val current = _uiState.value
        if (current.isRecordingVideo || current.mode == mode) return

        if (current.mode == CaptureMode.VIDEO && current.isTorchEnabled) {
            cameraController.setTorchEnabled(false)
        }

        _uiState.update { it.copy(mode = mode, statusNotice = null) }
        bindCamera(lifecycleOwner)
    }

    fun switchLens(lifecycleOwner: LifecycleOwner) {
        val current = _uiState.value
        if (current.isRecordingVideo || !current.capabilities.canSwitchCamera) return

        val nextLens = if (current.lensFacing == LensFacing.BACK) {
            LensFacing.FRONT
        } else {
            LensFacing.BACK
        }
        _uiState.update { it.copy(lensFacing = nextLens, isExposurePanelVisible = false) }
        viewModelScope.launch {
            preferencesRepository.setPreferredLens(nextLens)
            cameraController.bind(
                lifecycleOwner = lifecycleOwner,
                lensFacing = nextLens,
                mode = _uiState.value.mode,
                flashMode = _uiState.value.flashMode,
                videoQuality = _uiState.value.preferredVideoQuality,
                videoFps = _uiState.value.preferredVideoFps,
            )
        }
    }

    fun onFlashButtonClicked() {
        val current = _uiState.value
        if (!current.capabilities.hasFlashUnit) return

        if (current.mode == CaptureMode.VIDEO) {
            cameraController.setTorchEnabled(!current.isTorchEnabled)
        } else {
            val nextFlash = when (current.flashMode) {
                FlashMode.OFF -> FlashMode.ON
                FlashMode.ON -> FlashMode.AUTO
                FlashMode.AUTO -> FlashMode.OFF
            }
            _uiState.update { it.copy(flashMode = nextFlash) }
            cameraController.setFlashMode(nextFlash)
            viewModelScope.launch { preferencesRepository.setFlashMode(nextFlash) }
        }
    }

    fun cycleAspectRatio() {
        val options = AspectRatioOption.entries
        val next = options[(options.indexOf(_uiState.value.aspectRatio) + 1) % options.size]
        selectAspectRatio(next)
    }

    fun selectAspectRatio(aspectRatio: AspectRatioOption) {
        cameraController.setAspectRatio(aspectRatio)
        _uiState.update { it.copy(aspectRatio = aspectRatio) }
        viewModelScope.launch { preferencesRepository.setAspectRatio(aspectRatio) }
    }

    fun toggleSettingsSheet() {
        _uiState.update { it.copy(isSettingsSheetVisible = !it.isSettingsSheetVisible) }
    }

    fun dismissSettingsSheet() {
        _uiState.update { it.copy(isSettingsSheetVisible = false) }
    }

    fun toggleExposurePanel() {
        val current = _uiState.value
        if (!current.capabilities.isExposureSupported) return
        _uiState.update {
            it.copy(
                isExposurePanelVisible = !it.isExposurePanelVisible,
                isFilterStripVisible = false,
            )
        }
    }

    fun toggleFilterStrip() {
        _uiState.update {
            it.copy(
                isFilterStripVisible = !it.isFilterStripVisible,
                isExposurePanelVisible = false,
            )
        }
    }

    fun selectFilter(preset: FilterPreset, lifecycleOwner: LifecycleOwner) {
        val current = _uiState.value
        val wasOriginal = current.selectedFilterId == "original"
        val isNowOriginal = preset.id == "original"
        val intensity = if (isNowOriginal) 0f else preset.defaultIntensity
        val notice = if (
            current.mode == CaptureMode.VIDEO &&
            !isNowOriginal &&
            current.preferredVideoQuality == VideoQualityOption.UHD_4K
        ) {
            "Live filters record at 1080p for smooth audio & video."
        } else {
            null
        }
        _uiState.update {
            it.copy(
                selectedFilterId = preset.id,
                filterIntensity = intensity,
                statusNotice = notice ?: it.statusNotice,
            )
        }
        if (isNowOriginal) {
            cameraController.setFilter(null, null)
        } else {
            cameraController.setFilter(
                preset = preset,
                parameters = FilterParameters(presetId = preset.id, intensity = intensity),
            )
            viewModelScope.launch { preferencesRepository.recordRecentFilter(preset.id) }
        }

        // In VIDEO mode, bypass StreamSharing/GL when Original is selected so video encodes
        // hardware-direct with zero stutter; rebind only when crossing Original <-> Filtered.
        if (current.mode == CaptureMode.VIDEO && !current.isRecordingVideo && wasOriginal != isNowOriginal) {
            bindCamera(lifecycleOwner)
        }
    }

    fun toggleFavoriteFilter(presetId: String) {
        viewModelScope.launch { preferencesRepository.toggleFavoriteFilter(presetId) }
    }

    fun setFilterIntensity(intensity: Float) {
        val clamped = intensity.coerceIn(0f, 1f)
        val selectedId = _uiState.value.selectedFilterId
        val preset = findPresetById(selectedId) ?: return
        _uiState.update { it.copy(filterIntensity = clamped) }
        cameraController.setFilter(
            preset = preset,
            parameters = FilterParameters(presetId = preset.id, intensity = clamped),
        )
    }

    fun importCustomLut(uri: Uri, lifecycleOwner: LifecycleOwner) {
        viewModelScope.launch {
            val result = customLutRepository.importLut(uri)
            result.fold(
                onSuccess = { (record, preset) ->
                    // Ensure availableFilters includes the imported preset immediately before selecting it.
                    _uiState.update { state ->
                        val updated = mergeFilters(cachedUserLooks, customLutRepository.customLuts.value.map { it.toFilterPreset() })
                        state.copy(
                            availableFilters = updated,
                            statusNotice = "Imported LUT '${record.displayName}' (${record.size}³)",
                            errorMessage = null,
                        )
                    }
                    selectFilter(preset, lifecycleOwner)
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            errorMessage = err.message ?: "Failed to import .cube LUT.",
                        )
                    }
                },
            )
        }
    }

    fun deleteCustomLut(presetId: String, lifecycleOwner: LifecycleOwner) {
        viewModelScope.launch {
            val wasSelected = _uiState.value.selectedFilterId == presetId
            val deleted = customLutRepository.deleteLut(presetId)
            if (deleted) {
                if (wasSelected) {
                    val original = findPresetById("original")
                    if (original != null) selectFilter(original, lifecycleOwner)
                }
                _uiState.update { it.copy(statusNotice = "Custom LUT removed.") }
            }
        }
    }

    fun setExposureIndex(index: Int) {
        cameraController.setExposureCompensationIndex(index)
    }

    fun resetExposure() {
        cameraController.setExposureCompensationIndex(0)
    }

    fun toggleGrid() {
        val next = !_uiState.value.showGrid
        _uiState.update { it.copy(showGrid = next) }
        viewModelScope.launch { preferencesRepository.setShowGrid(next) }
    }

    fun toggleDateStamp() {
        val next = !_uiState.value.dateStampEnabled
        _uiState.update { it.copy(dateStampEnabled = next) }
        cameraController.setDateStampEnabled(next)
        viewModelScope.launch { preferencesRepository.setDateStampEnabled(next) }
    }

    fun selectDateStampPreset(preset: DateStampPreset) {
        val preserveGps = _uiState.value.dateStampConfig.includeGps
        val config = preset.config.copy(presetId = preset.id, includeGps = preserveGps)
        _uiState.update { it.copy(dateStampConfig = config) }
        cameraController.setDateStampConfig(config)
        viewModelScope.launch { preferencesRepository.setDateStampConfig(config) }
    }

    fun setDateStampIncludeGps(enabled: Boolean, appContext: android.content.Context? = null) {
        val config = _uiState.value.dateStampConfig.copy(includeGps = enabled)
        _uiState.update { it.copy(dateStampConfig = config) }
        cameraController.setDateStampConfig(config)
        viewModelScope.launch {
            preferencesRepository.setDateStampConfig(config)
            if (enabled && appContext != null) {
                if (!LocationCoordinatesProvider.isLocationServiceEnabled(appContext)) {
                    _uiState.update {
                        it.copy(statusNotice = "Turn on device Location to save GPS in photos.")
                    }
                    return@launch
                }
                val fix = LocationCoordinatesProvider.getBestLocation(appContext, timeoutMs = 4500L)
                _uiState.update {
                    it.copy(
                        statusNotice = if (fix != null) {
                            "GPS ready: ${LocationCoordinatesProvider.formatLatLon(fix.latitude, fix.longitude)}"
                        } else {
                            "Waiting for GPS fix — step near a window or check Location."
                        },
                    )
                }
            }
        }
    }

    fun toggleAudioEnabled() {
        val next = !_uiState.value.recordAudioEnabled
        _uiState.update { it.copy(recordAudioEnabled = next, statusNotice = null) }
        viewModelScope.launch { preferencesRepository.setRecordAudioByDefault(next) }
    }

    fun selectVideoQuality(option: VideoQualityOption, lifecycleOwner: LifecycleOwner) {
        if (_uiState.value.isRecordingVideo) return
        _uiState.update { it.copy(preferredVideoQuality = option) }
        viewModelScope.launch {
            preferencesRepository.setPreferredVideoQuality(option)
            cameraController.bind(
                lifecycleOwner = lifecycleOwner,
                lensFacing = _uiState.value.lensFacing,
                mode = _uiState.value.mode,
                flashMode = _uiState.value.flashMode,
                videoQuality = option,
                videoFps = _uiState.value.preferredVideoFps,
            )
        }
    }

    fun cycleVideoQuality(lifecycleOwner: LifecycleOwner) {
        val current = _uiState.value
        val options = current.capabilities.supportedVideoQualities
        if (current.isRecordingVideo || options.size <= 1) return
        val nextOption = options[(options.indexOf(current.preferredVideoQuality) + 1) % options.size]
        selectVideoQuality(nextOption, lifecycleOwner)
    }

    fun selectVideoFps(option: VideoFpsOption, lifecycleOwner: LifecycleOwner) {
        if (_uiState.value.isRecordingVideo) return
        _uiState.update { it.copy(preferredVideoFps = option) }
        viewModelScope.launch {
            preferencesRepository.setPreferredVideoFps(option)
            cameraController.bind(
                lifecycleOwner = lifecycleOwner,
                lensFacing = _uiState.value.lensFacing,
                mode = _uiState.value.mode,
                flashMode = _uiState.value.flashMode,
                videoQuality = _uiState.value.preferredVideoQuality,
                videoFps = option,
            )
        }
    }

    fun cycleVideoFps(lifecycleOwner: LifecycleOwner) {
        val current = _uiState.value
        val options = current.capabilities.supportedVideoFps
        if (current.isRecordingVideo || options.size <= 1) return
        val nextFps = options[(options.indexOf(current.preferredVideoFps) + 1) % options.size]
        selectVideoFps(nextFps, lifecycleOwner)
    }

    fun setZoomRatio(ratio: Float) {
        cameraController.setZoomRatio(ratio)
    }

    fun scaleZoomBy(scaleFactor: Float) {
        cameraController.scaleZoomBy(scaleFactor)
    }

    fun focusOnPoint(meteringPoint: MeteringPoint) {
        cameraController.focusOnPoint(meteringPoint)
    }

    fun updateTargetRotation(surfaceRotation: Int) {
        cameraController.updateTargetRotation(surfaceRotation)
    }

    fun updatePreviewDisplayRotation(displayRotation: Int) {
        cameraController.updatePreviewDisplayRotation(displayRotation)
    }

    fun capturePhoto() {
        val current = _uiState.value
        if (!current.isCameraBound || current.isCapturingPhoto) return

        _uiState.update { it.copy(errorMessage = null) }
        viewModelScope.launch {
            val result = cameraController.capturePhoto(
                onCaptureStarted = {
                    // Pulse the shutter blink only when exposure actually begins.
                    _uiState.update { it.copy(shutterPulseToken = System.currentTimeMillis()) }
                },
            )
            result.onSuccess { photo ->
                mediaRepository.insert(
                    MediaItem(
                        uriString = photo.uriString,
                        displayName = photo.displayName,
                        mimeType = "image/jpeg",
                        type = MediaType.PHOTO,
                        width = photo.width,
                        height = photo.height,
                        durationMs = 0L,
                        sizeBytes = photo.sizeBytes,
                        createdAtMs = photo.timestampMs,
                        lensFacing = photo.lensFacing,
                        appliedFilterPresetId = photo.appliedFilterPresetId,
                    ),
                )
            }.onFailure { throwable ->
                _uiState.update {
                    it.copy(errorMessage = throwable.localizedMessage ?: "Failed to capture photo.")
                }
            }
        }
    }

    fun startVideoRecording(withAudio: Boolean, showAudioDeniedNotice: Boolean = false) {
        val current = _uiState.value
        if (!current.isCameraBound || current.isRecordingVideo) return

        // Collapse heavy overlays BEFORE MediaCodec & AudioRecord start so the first 1-2s stay smooth.
        _uiState.update {
            it.copy(
                errorMessage = null,
                isExposurePanelVisible = false,
                isFilterStripVisible = false,
                statusNotice = if (showAudioDeniedNotice) {
                    "Microphone permission denied — recording without audio."
                } else {
                    null
                },
            )
        }

        cameraController.startRecording(
            withAudio = withAudio,
            onStarted = {},
            onFinalized = { result ->
                result.onSuccess { video ->
                    viewModelScope.launch {
                        mediaRepository.insert(
                            MediaItem(
                                uriString = video.uriString,
                                displayName = video.displayName,
                                mimeType = "video/mp4",
                                type = MediaType.VIDEO,
                                width = video.width,
                                height = video.height,
                                durationMs = video.durationMs,
                                sizeBytes = video.sizeBytes,
                                createdAtMs = video.timestampMs,
                                lensFacing = video.lensFacing,
                                appliedFilterPresetId = video.appliedFilterPresetId,
                            ),
                        )
                    }
                }.onFailure { throwable ->
                    _uiState.update {
                        it.copy(errorMessage = throwable.localizedMessage ?: "Failed to save video recording.")
                    }
                }
            },
        )
    }

    fun stopVideoRecording() {
        cameraController.stopRecording()
    }

    fun dismissError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun dismissNotice() {
        _uiState.update { it.copy(statusNotice = null) }
    }

    override fun onCleared() {
        cameraController.release()
        super.onCleared()
    }

    private fun CameraError.toUserMessage(): String = when (this) {
        CameraError.CameraUnavailable -> "No camera is available on this device."
        CameraError.CameraPermissionDenied -> "Camera permission is required."
        CameraError.AudioPermissionDeniedFallback -> "Microphone permission denied — recording without audio."
        is CameraError.BindingFailed -> message
        is CameraError.CaptureFailed -> message
        is CameraError.RecordingFailed -> message
        is CameraError.StorageUnavailable -> message
        is CameraError.CameraRuntimeError -> message
    }

    class Factory(
        private val cameraControllerFactory: () -> CameraController,
        private val mediaRepository: MediaRepository,
        private val preferencesRepository: PreferencesRepository,
        private val userLookRepository: UserLookRepository,
        private val filterCatalog: FilterCatalog,
        private val customLutRepository: CustomLutRepository,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(CameraViewModel::class.java)) {
                "Unknown ViewModel class: ${modelClass.name}"
            }
            return CameraViewModel(
                cameraController = cameraControllerFactory(),
                mediaRepository = mediaRepository,
                preferencesRepository = preferencesRepository,
                userLookRepository = userLookRepository,
                filterCatalog = filterCatalog,
                customLutRepository = customLutRepository,
            ) as T
        }
    }
}
