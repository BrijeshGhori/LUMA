package com.luma.camera.feature.video

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.luma.camera.core.graphics.CubeLutLoader
import com.luma.camera.core.permissions.LocationCoordinatesProvider
import com.luma.camera.core.storage.MediaStoreStorage
import com.luma.camera.core.video.VideoProbe
import com.luma.camera.core.video.VideoStudioExporter
import com.luma.camera.data.datastore.EditingJsonCodec
import com.luma.camera.data.repository.CustomLutRepository
import com.luma.camera.domain.model.AspectRatioOption
import com.luma.camera.domain.model.DateStampConfig
import com.luma.camera.domain.model.DateStampPreset
import com.luma.camera.domain.model.EditProject
import com.luma.camera.domain.model.EditingState
import com.luma.camera.domain.model.FilterPreset
import com.luma.camera.domain.model.HslMixer
import com.luma.camera.domain.model.MediaItem
import com.luma.camera.domain.model.MediaType
import com.luma.camera.domain.model.RgbCurves
import com.luma.camera.domain.model.ThreeWayColorGrading
import com.luma.camera.domain.model.TimerStampConfig
import com.luma.camera.domain.model.UserLook
import com.luma.camera.domain.model.VideoEditingState
import com.luma.camera.domain.model.VideoExportQuality
import com.luma.camera.domain.repository.EditProjectRepository
import com.luma.camera.domain.repository.MediaRepository
import com.luma.camera.domain.repository.PreferencesRepository
import com.luma.camera.domain.repository.UserLookRepository
import com.luma.camera.feature.filters.FilterCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class VideoEditorViewModel(
    context: Context,
    private val mediaId: Long,
    private val mediaRepository: MediaRepository,
    private val editProjectRepository: EditProjectRepository,
    private val userLookRepository: UserLookRepository,
    private val preferencesRepository: PreferencesRepository,
    private val mediaStoreStorage: MediaStoreStorage,
    private val filterCatalog: FilterCatalog,
    private val customLutRepository: CustomLutRepository,
    val lutLoader: CubeLutLoader,
) : ViewModel() {

    private val appContext = context.applicationContext
    private val exporter = VideoStudioExporter(appContext, mediaStoreStorage, lutLoader)
    private var cachedUserLooks: List<UserLook> = emptyList()

    private val _uiState = MutableStateFlow(
        VideoEditorUiState(
            availableFilters = mergeFilters(emptyList(), customLutRepository.customLuts.value.map { it.toFilterPreset() }),
        ),
    )
    val uiState: StateFlow<VideoEditorUiState> = _uiState.asStateFlow()

    private val undoStack = ArrayDeque<VideoEditingState>()
    private val redoStack = ArrayDeque<VideoEditingState>()
    private var pendingUndoSnapshot: VideoEditingState? = null
    private var exportJob: Job? = null
    private var draftSaveJob: Job? = null
    private var seekToken = 0L

    init {
        observePrefs()
        observeCustomLuts()
        observeUserLooks()
        loadVideo()
    }

    private fun observeCustomLuts() {
        viewModelScope.launch {
            customLutRepository.customLuts.collect { records ->
                val merged = mergeFilters(cachedUserLooks, records.map { it.toFilterPreset() })
                _uiState.update { it.copy(availableFilters = merged) }
            }
        }
    }

    private fun observeUserLooks() {
        viewModelScope.launch {
            userLookRepository.observeAll().collect { looks ->
                cachedUserLooks = looks
                val merged = mergeFilters(looks, customLutRepository.customLuts.value.map { it.toFilterPreset() })
                val tagsMap = looks.associate { it.id to it.tags }
                _uiState.update { it.copy(availableFilters = merged, userLookTagsById = tagsMap) }
            }
        }
    }

    private fun observePrefs() {
        viewModelScope.launch {
            preferencesRepository.preferences.collect { prefs ->
                _uiState.update {
                    it.copy(
                        favoriteFilterIds = prefs.favoriteFilterIds,
                        recentFilterIds = prefs.recentFilterIds,
                        savedDateStampPresets = prefs.savedDateStampPresets,
                    )
                }
            }
        }
    }

    private fun mergeFilters(userLooks: List<UserLook>, lutPresets: List<FilterPreset>): List<FilterPreset> {
        val builtIn = filterCatalog.getPresets()
        val original = builtIn.firstOrNull { it.id == EditingState.ORIGINAL_PRESET_ID }
        val rest = builtIn.filterNot { it.id == EditingState.ORIGINAL_PRESET_ID }
        return listOfNotNull(original) + userLooks.map { it.toFilterPreset() } + lutPresets + rest
    }

    fun findPresetById(id: String): FilterPreset? =
        _uiState.value.availableFilters.firstOrNull { it.id == id } ?: filterCatalog.getById(id)

    private fun loadVideo() {
        viewModelScope.launch {
            val item = mediaRepository.getById(mediaId)
            if (item == null) {
                _uiState.update { it.copy(isLoading = false, errorMessage = "Video not found.") }
                return@launch
            }
            val uri = Uri.parse(item.uriString)
            val probe = VideoProbe.probe(appContext, uri)
            val durationMs = (probe?.durationMs?.takeIf { it > 0L } ?: item.durationMs).coerceAtLeast(0L)
            val displayW = probe?.displayWidth?.takeIf { it > 0 } ?: item.width.coerceAtLeast(1080)
            val displayH = probe?.displayHeight?.takeIf { it > 0 } ?: item.height.coerceAtLeast(1920)
            val prefs = runCatching { preferencesRepository.preferences.first() }.getOrNull()
            val defaultBaseline = VideoEditingState(
                filterState = EditingState(dateStampConfig = prefs?.dateStampConfig ?: DateStampConfig()),
                sourceDurationMs = durationMs,
                trimStartMs = 0L,
                trimEndMs = durationMs,
            )
            val savedProject = runCatching { editProjectRepository.getByMediaId(mediaId) }.getOrNull()
            val hydrated = if (savedProject != null && savedProject.mediaType == MediaType.VIDEO) {
                EditingJsonCodec.decodeVideoEditingState(savedProject.stateJson).let { restored ->
                    if (restored.sourceDurationMs <= 0L && durationMs > 0L) {
                        restored.copy(sourceDurationMs = durationMs, trimEndMs = durationMs)
                    } else {
                        restored
                    }
                }
            } else {
                defaultBaseline
            }
            val baseline = if (savedProject != null && savedProject.mediaType == MediaType.VIDEO && !savedProject.isDraft) {
                hydrated
            } else {
                defaultBaseline
            }

            _uiState.update {
                it.copy(
                    mediaItem = item,
                    displayWidth = displayW,
                    displayHeight = displayH,
                    sourceHasAudio = probe?.hasAudio ?: true,
                    editingState = hydrated,
                    initialEditingState = baseline,
                    savedNotice = if (savedProject?.isDraft == true) "Restored video draft" else null,
                    savedDateStampPresets = prefs?.savedDateStampPresets ?: it.savedDateStampPresets,
                    cameraLabel = LocationCoordinatesProvider.getDeviceCameraLabel(),
                    isLoading = false,
                )
            }

            // Generate lightweight thumbnail strip asynchronously after screen opens.
            val thumbs = VideoProbe.generateThumbnails(appContext, uri, durationMs, count = 10, targetHeightPx = 112)
            _uiState.update {
                it.copy(
                    thumbnails = thumbs,
                    thumbnailSourceBitmap = thumbs.firstOrNull(),
                )
            }
        }
    }

    fun onPlayerPrepared(durationMs: Long) {
        val current = _uiState.value.editingState
        if (durationMs > 0L && current.sourceDurationMs <= 0L) {
            val updated = current.copy(sourceDurationMs = durationMs, trimEndMs = durationMs)
            _uiState.update { it.copy(editingState = updated, initialEditingState = updated) }
        }
    }

    fun onPlaybackPositionChanged(positionMs: Long) {
        _uiState.update { it.copy(currentPositionMs = positionMs) }
    }

    fun onPlaybackEnded() {
        val st = _uiState.value.editingState
        _uiState.update { it.copy(isPlaying = false, currentPositionMs = st.trimStartMs) }
        requestSeek(st.trimStartMs)
    }

    fun togglePlayPause() {
        _uiState.update { it.copy(isPlaying = !it.isPlaying) }
    }

    fun requestSeek(positionMs: Long) {
        val st = _uiState.value.editingState
        val clamped = positionMs.coerceIn(0L, maxOf(st.sourceDurationMs, 0L))
        seekToken += 1L
        _uiState.update { it.copy(currentPositionMs = clamped, seekRequest = seekToken to clamped) }
    }

    fun selectTab(tab: VideoStudioTab) {
        _uiState.update { it.copy(selectedTab = tab) }
    }

    fun selectAdjustment(adj: VideoAdjustment) {
        _uiState.update { it.copy(selectedAdjustment = adj) }
    }

    fun selectFilter(preset: FilterPreset) {
        pushUndo(_uiState.value.editingState)
        val s = _uiState.value.editingState
        val next = s.copy(
            filterState = s.filterState.copy(
                presetId = preset.id,
                intensity = if (preset.id == EditingState.ORIGINAL_PRESET_ID) 0f else preset.defaultIntensity,
            ),
        )
        applyState(next)
        if (preset.id != EditingState.ORIGINAL_PRESET_ID) {
            viewModelScope.launch { preferencesRepository.recordRecentFilter(preset.id) }
        }
    }

    fun toggleFavoriteFilter(presetId: String) {
        viewModelScope.launch { preferencesRepository.toggleFavoriteFilter(presetId) }
    }

    fun setFilterIntensity(intensity: Float) {
        captureUndoStart()
        val s = _uiState.value.editingState
        val normalized = if (s.filterState.presetId == EditingState.ORIGINAL_PRESET_ID) 0f else intensity.coerceIn(0f, 1f)
        applyState(s.copy(filterState = s.filterState.copy(intensity = normalized)))
    }

    fun importCustomLut(uri: Uri) {
        viewModelScope.launch {
            customLutRepository.importLut(uri).fold(
                onSuccess = { (record, preset) ->
                    _uiState.update { state ->
                        val updated = mergeFilters(cachedUserLooks, customLutRepository.customLuts.value.map { it.toFilterPreset() })
                        state.copy(
                            availableFilters = updated,
                            savedNotice = "Imported LUT '${record.displayName}' (${record.size}³)",
                            errorMessage = null,
                        )
                    }
                    selectFilter(preset)
                },
                onFailure = { err ->
                    _uiState.update { it.copy(errorMessage = err.message ?: "Failed to import .cube LUT.") }
                },
            )
        }
    }

    fun deleteCustomLut(presetId: String) {
        viewModelScope.launch {
            val wasSelected = _uiState.value.editingState.filterState.presetId == presetId
            if (customLutRepository.deleteLut(presetId)) {
                if (wasSelected) {
                    findPresetById(EditingState.ORIGINAL_PRESET_ID)?.let { selectFilter(it) }
                }
                _uiState.update { it.copy(savedNotice = "Custom LUT removed.") }
            }
        }
    }

    fun setAdjustmentValue(adj: VideoAdjustment, value: Float) {
        captureUndoStart()
        val s = _uiState.value.editingState
        val fs = s.filterState
        val clamped = value.coerceIn(adj.min, adj.max)
        val nextFs = when (adj) {
            VideoAdjustment.EXPOSURE -> fs.copy(exposure = clamped)
            VideoAdjustment.BRIGHTNESS -> fs.copy(brightness = clamped)
            VideoAdjustment.CONTRAST -> fs.copy(contrast = clamped)
            VideoAdjustment.SATURATION -> fs.copy(saturation = clamped)
            VideoAdjustment.VIBRANCE -> fs.copy(vibrance = clamped)
            VideoAdjustment.TEMPERATURE -> fs.copy(temperature = clamped)
            VideoAdjustment.TINT -> fs.copy(tint = clamped)
            VideoAdjustment.HIGHLIGHTS -> fs.copy(highlights = clamped)
            VideoAdjustment.SHADOWS -> fs.copy(shadows = clamped)
            VideoAdjustment.WHITES -> fs.copy(whites = clamped)
            VideoAdjustment.BLACKS -> fs.copy(blacks = clamped)
            VideoAdjustment.FADE -> fs.copy(fade = clamped)
            VideoAdjustment.GRAIN -> fs.copy(grain = clamped)
            VideoAdjustment.GRAIN_SIZE -> fs.copy(grainSize = clamped)
            VideoAdjustment.GRAIN_COLOR -> fs.copy(grainColor = clamped)
            VideoAdjustment.VIGNETTE -> fs.copy(vignette = clamped)
            VideoAdjustment.BLOOM -> fs.copy(bloom = clamped)
            VideoAdjustment.HALATION -> fs.copy(halation = clamped)
            VideoAdjustment.HALATION_WARMTH -> fs.copy(halationWarmth = clamped)
            VideoAdjustment.LIGHT_LEAK -> fs.copy(lightLeak = clamped)
        }
        applyState(s.copy(filterState = nextFs))
    }

    fun setCurves(curves: RgbCurves) {
        captureUndoStart()
        val s = _uiState.value.editingState
        applyState(s.copy(filterState = s.filterState.copy(curves = curves)))
    }

    fun setHslMixer(mixer: HslMixer) {
        captureUndoStart()
        val s = _uiState.value.editingState
        applyState(s.copy(filterState = s.filterState.copy(hslMixer = mixer)))
    }

    fun setColorGrading(grading: ThreeWayColorGrading) {
        captureUndoStart()
        val s = _uiState.value.editingState
        applyState(s.copy(filterState = s.filterState.copy(colorGrading = grading)))
    }

    fun getAdjustmentValue(adj: VideoAdjustment, s: VideoEditingState): Float {
        val fs = s.filterState
        return when (adj) {
            VideoAdjustment.EXPOSURE -> fs.exposure
            VideoAdjustment.BRIGHTNESS -> fs.brightness
            VideoAdjustment.CONTRAST -> fs.contrast
            VideoAdjustment.SATURATION -> fs.saturation
            VideoAdjustment.VIBRANCE -> fs.vibrance
            VideoAdjustment.TEMPERATURE -> fs.temperature
            VideoAdjustment.TINT -> fs.tint
            VideoAdjustment.HIGHLIGHTS -> fs.highlights
            VideoAdjustment.SHADOWS -> fs.shadows
            VideoAdjustment.WHITES -> fs.whites
            VideoAdjustment.BLACKS -> fs.blacks
            VideoAdjustment.FADE -> fs.fade
            VideoAdjustment.GRAIN -> fs.grain
            VideoAdjustment.GRAIN_SIZE -> fs.grainSize
            VideoAdjustment.GRAIN_COLOR -> fs.grainColor
            VideoAdjustment.VIGNETTE -> fs.vignette
            VideoAdjustment.BLOOM -> fs.bloom
            VideoAdjustment.HALATION -> fs.halation
            VideoAdjustment.HALATION_WARMTH -> fs.halationWarmth
            VideoAdjustment.LIGHT_LEAK -> fs.lightLeak
        }
    }

    fun setTrimRange(startMs: Long, endMs: Long, commitImmediately: Boolean = false) {
        val s = _uiState.value.editingState
        val dur = s.sourceDurationMs.coerceAtLeast(500L)
        val minSpan = 500L.coerceAtMost(dur)
        val safeStart = startMs.coerceIn(0L, (dur - minSpan).coerceAtLeast(0L))
        val safeEnd = endMs.coerceIn(safeStart + minSpan, dur)
        if (commitImmediately) {
            pushUndo(s)
        } else {
            captureUndoStart()
        }
        applyState(s.copy(trimStartMs = safeStart, trimEndMs = safeEnd))
        val pos = _uiState.value.currentPositionMs
        if (pos < safeStart || pos > safeEnd) {
            requestSeek(safeStart)
        }
    }

    fun toggleMute() {
        pushUndo(_uiState.value.editingState)
        val s = _uiState.value.editingState
        applyState(s.copy(isMuted = !s.isMuted))
    }

    fun setVolume(volume: Float) {
        captureUndoStart()
        val s = _uiState.value.editingState
        applyState(s.copy(volume = volume.coerceIn(0f, 1.5f), isMuted = volume <= 0.001f))
    }

    fun toggleDateStamp() {
        pushUndo(_uiState.value.editingState)
        val s = _uiState.value.editingState
        applyState(s.copy(filterState = s.filterState.copy(dateStampEnabled = !s.filterState.dateStampEnabled)))
    }

    fun updateDateStampConfig(immediate: Boolean = false, transform: (DateStampConfig) -> DateStampConfig) {
        val s = _uiState.value.editingState
        if (immediate) pushUndo(s) else captureUndoStart()
        applyState(s.copy(filterState = s.filterState.copy(dateStampConfig = transform(s.filterState.dateStampConfig))))
    }

    fun toggleTimerStamp() {
        pushUndo(_uiState.value.editingState)
        val s = _uiState.value.editingState
        applyState(s.copy(timerStampEnabled = !s.timerStampEnabled))
    }

    fun updateTimerStampConfig(immediate: Boolean = false, transform: (TimerStampConfig) -> TimerStampConfig) {
        val s = _uiState.value.editingState
        if (immediate) pushUndo(s) else captureUndoStart()
        applyState(s.copy(timerStampConfig = transform(s.timerStampConfig)))
    }

    fun dragActiveStampBy(dxFraction: Float, dyFraction: Float) {
        val s = _uiState.value.editingState
        if (s.timerStampEnabled && !s.filterState.dateStampEnabled) {
            captureUndoStart()
            val c = s.timerStampConfig
            applyState(
                s.copy(
                    timerStampConfig = c.copy(
                        offsetXFraction = (c.offsetXFraction + dxFraction).coerceIn(-0.95f, 0.95f),
                        offsetYFraction = (c.offsetYFraction + dyFraction).coerceIn(-0.95f, 0.95f),
                    ),
                ),
            )
        } else if (s.filterState.dateStampEnabled) {
            captureUndoStart()
            val c = s.filterState.dateStampConfig
            applyState(
                s.copy(
                    filterState = s.filterState.copy(
                        dateStampConfig = c.copy(
                            offsetXFraction = (c.offsetXFraction + dxFraction).coerceIn(-0.95f, 0.95f),
                            offsetYFraction = (c.offsetYFraction + dyFraction).coerceIn(-0.95f, 0.95f),
                        ),
                    ),
                ),
            )
        }
    }

    fun selectOutputAspectRatio(option: AspectRatioOption?) {
        pushUndo(_uiState.value.editingState)
        applyState(_uiState.value.editingState.copy(outputAspectRatio = option))
    }

    fun selectExportQuality(quality: VideoExportQuality) {
        pushUndo(_uiState.value.editingState)
        applyState(_uiState.value.editingState.copy(exportQuality = quality))
    }

    fun commitGesture() {
        val snap = pendingUndoSnapshot ?: return
        pendingUndoSnapshot = null
        if (snap.hasChangesComparedTo(_uiState.value.editingState)) {
            pushUndo(snap)
        }
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        redoStack.addLast(_uiState.value.editingState)
        applyState(undoStack.removeLast())
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        undoStack.addLast(_uiState.value.editingState)
        applyState(redoStack.removeLast())
    }

    fun resetAll() {
        val base = _uiState.value.initialEditingState
        if (!_uiState.value.editingState.hasChangesComparedTo(base)) return
        pushUndo(_uiState.value.editingState)
        applyState(base)
    }

    fun requestBack(onProceed: () -> Unit) {
        val state = _uiState.value
        if (state.isExporting || state.showDiscardDialog) return
        commitGesture()
        if (_uiState.value.hasUnsavedChanges) {
            _uiState.update { it.copy(showDiscardDialog = true, isPlaying = false) }
        } else {
            onProceed()
        }
    }

    fun dismissDiscardDialog() {
        _uiState.update { it.copy(showDiscardDialog = false) }
    }

    fun confirmDiscard() {
        draftSaveJob?.cancel()
        undoStack.clear()
        redoStack.clear()
        pendingUndoSnapshot = null
        viewModelScope.launch { editProjectRepository.deleteProject(mediaId) }
        _uiState.update {
            it.copy(
                editingState = it.initialEditingState,
                canUndo = false,
                canRedo = false,
                showDiscardDialog = false,
            )
        }
    }

    fun exportVideo() {
        val current = _uiState.value
        val item = current.mediaItem ?: return
        if (current.isExporting) return

        commitGesture()
        val exportedState = _uiState.value.editingState
        val preset = findPresetById(exportedState.filterState.presetId)

        _uiState.update {
            it.copy(
                isPlaying = false,
                exportStatus = VideoExportStatus.Processing(0f),
                errorMessage = null,
                savedNotice = null,
            )
        }

        exportJob = viewModelScope.launch {
            try {
                val exportTs = System.currentTimeMillis()
                val result = exporter.exportVideo(
                    sourceUri = Uri.parse(item.uriString),
                    editingState = exportedState,
                    preset = preset,
                    recordingTimestampMs = item.createdAtMs,
                    cameraLabel = current.cameraLabel,
                    gpsText = current.gpsText,
                    exportTimestampMs = exportTs,
                    onProgress = { progress ->
                        _uiState.update { it.copy(exportStatus = VideoExportStatus.Processing(progress)) }
                    },
                )
                result.fold(
                    onSuccess = { descriptor ->
                        val newId = mediaRepository.insert(
                            MediaItem(
                                uriString = descriptor.uri.toString(),
                                displayName = descriptor.displayName,
                                mimeType = descriptor.mimeType,
                                type = MediaType.VIDEO,
                                width = descriptor.width,
                                height = descriptor.height,
                                durationMs = descriptor.durationMs,
                                sizeBytes = descriptor.sizeBytes,
                                createdAtMs = exportTs,
                                lensFacing = item.lensFacing,
                                appliedFilterPresetId = exportedState.filterState.presetId
                                    .takeIf { it != EditingState.ORIGINAL_PRESET_ID },
                                lastEditedAtMs = exportTs,
                                parentMediaId = item.id,
                            ),
                        )
                        draftSaveJob?.cancel()
                        editProjectRepository.saveProject(
                            EditProject(
                                mediaId = item.id,
                                mediaType = MediaType.VIDEO,
                                stateJson = EditingJsonCodec.encodeVideoEditingState(exportedState),
                                baselineJson = EditingJsonCodec.encodeVideoEditingState(exportedState),
                                isDraft = false,
                                activeHistoryIndex = 0,
                                history = emptyList(),
                                updatedAtMs = exportTs,
                            ),
                        )
                        _uiState.update {
                            it.copy(
                                initialEditingState = exportedState,
                                exportStatus = VideoExportStatus.Completed(
                                    mediaId = newId,
                                    displayName = descriptor.displayName,
                                    width = descriptor.width,
                                    height = descriptor.height,
                                ),
                                savedNotice = "Exported ${descriptor.width}×${descriptor.height}",
                            )
                        }
                    },
                    onFailure = { error ->
                        val msg = error.message ?: "Video export failed."
                        _uiState.update {
                            it.copy(
                                exportStatus = VideoExportStatus.Failed(msg),
                                errorMessage = msg,
                            )
                        }
                    },
                )
            } catch (ce: CancellationException) {
                _uiState.update { it.copy(exportStatus = VideoExportStatus.Idle, savedNotice = "Export cancelled.") }
                throw ce
            } finally {
                exportJob = null
            }
        }
    }

    fun cancelExport() {
        exportJob?.cancel()
    }

    fun dismissNotice() {
        _uiState.update { it.copy(savedNotice = null, errorMessage = null) }
    }

    private fun captureUndoStart() {
        if (pendingUndoSnapshot == null) pendingUndoSnapshot = _uiState.value.editingState
    }

    private fun pushUndo(snapshot: VideoEditingState) {
        if (undoStack.size >= 25) undoStack.removeFirst()
        undoStack.addLast(snapshot)
        redoStack.clear()
        _uiState.update { it.copy(canUndo = undoStack.isNotEmpty(), canRedo = redoStack.isNotEmpty()) }
    }

    private fun applyState(next: VideoEditingState) {
        _uiState.update {
            it.copy(
                editingState = next,
                canUndo = undoStack.isNotEmpty(),
                canRedo = redoStack.isNotEmpty(),
            )
        }
        val baseline = _uiState.value.initialEditingState
        draftSaveJob?.cancel()
        draftSaveJob = viewModelScope.launch {
            delay(700L)
            if (next.hasChangesComparedTo(baseline)) {
                editProjectRepository.saveProject(
                    EditProject(
                        mediaId = mediaId,
                        mediaType = MediaType.VIDEO,
                        stateJson = EditingJsonCodec.encodeVideoEditingState(next),
                        baselineJson = EditingJsonCodec.encodeVideoEditingState(baseline),
                        isDraft = true,
                        activeHistoryIndex = 0,
                        history = emptyList(),
                        updatedAtMs = System.currentTimeMillis(),
                    ),
                )
            }
        }
    }

    override fun onCleared() {
        exportJob?.cancel()
        draftSaveJob?.cancel()
        _uiState.value.thumbnails.forEach { if (!it.isRecycled) it.recycle() }
        super.onCleared()
    }

    class Factory(
        private val context: Context,
        private val mediaId: Long,
        private val mediaRepository: MediaRepository,
        private val editProjectRepository: EditProjectRepository,
        private val userLookRepository: UserLookRepository,
        private val preferencesRepository: PreferencesRepository,
        private val mediaStoreStorage: MediaStoreStorage,
        private val filterCatalog: FilterCatalog,
        private val customLutRepository: CustomLutRepository,
        private val lutLoader: CubeLutLoader,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(VideoEditorViewModel::class.java))
            return VideoEditorViewModel(
                context = context,
                mediaId = mediaId,
                mediaRepository = mediaRepository,
                editProjectRepository = editProjectRepository,
                userLookRepository = userLookRepository,
                preferencesRepository = preferencesRepository,
                mediaStoreStorage = mediaStoreStorage,
                filterCatalog = filterCatalog,
                customLutRepository = customLutRepository,
                lutLoader = lutLoader,
            ) as T
        }
    }
}
