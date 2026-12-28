package com.luma.camera.feature.editor

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.luma.camera.core.graphics.CompositionRenderer
import com.luma.camera.core.graphics.FilterEngine
import com.luma.camera.core.graphics.FilterLookResolver
import com.luma.camera.core.graphics.ImageProcessingPipeline
import com.luma.camera.core.graphics.RetouchProcessor
import com.luma.camera.core.graphics.UltraHdrSupport
import com.luma.camera.core.storage.MediaStoreStorage
import com.luma.camera.core.storage.PhotoExifMetadata
import com.luma.camera.data.datastore.EditingJsonCodec
import com.luma.camera.data.repository.CustomLutRepository
import com.luma.camera.domain.model.CompositionState
import com.luma.camera.domain.model.CropAspectPreset
import com.luma.camera.domain.model.CropRect
import com.luma.camera.domain.model.DateStampConfig
import com.luma.camera.domain.model.DateStampCategory
import com.luma.camera.domain.model.DateStampPreset
import com.luma.camera.domain.model.EditProject
import com.luma.camera.domain.model.EditingState
import com.luma.camera.domain.model.ExportOptions
import com.luma.camera.domain.model.FilterFamily
import com.luma.camera.domain.model.FilterPreset
import com.luma.camera.domain.model.FrameConfig
import com.luma.camera.domain.model.HslMixer
import com.luma.camera.domain.model.LightNode
import com.luma.camera.domain.model.LightNodeType
import com.luma.camera.domain.model.MediaItem
import com.luma.camera.domain.model.MediaType
import com.luma.camera.domain.model.NamedHistoryStack
import com.luma.camera.domain.model.OpticsState
import com.luma.camera.domain.model.RetouchState
import com.luma.camera.domain.model.RetouchStroke
import com.luma.camera.domain.model.RetouchTool
import com.luma.camera.domain.model.RgbCurves
import com.luma.camera.domain.model.ThreeWayColorGrading
import com.luma.camera.domain.model.UserLook
import com.luma.camera.domain.repository.EditProjectRepository
import com.luma.camera.domain.repository.MediaRepository
import com.luma.camera.domain.repository.PreferencesRepository
import com.luma.camera.domain.repository.UserLookRepository
import com.luma.camera.feature.datestamp.DateStampCatalog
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

class EditorViewModel(
    private val mediaId: Long,
    private val mediaRepository: MediaRepository,
    private val editProjectRepository: EditProjectRepository,
    private val userLookRepository: UserLookRepository,
    private val preferencesRepository: PreferencesRepository,
    private val mediaStoreStorage: MediaStoreStorage,
    private val filterEngine: FilterEngine,
    private val filterCatalog: FilterCatalog,
    private val customLutRepository: CustomLutRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        EditorUiState(
            availableFilters = mergeFilters(
                userLooks = emptyList(),
                lutPresets = customLutRepository.customLuts.value.map { it.toFilterPreset() },
            ),
        ),
    )
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    private val historyStack = NamedHistoryStack<EditingState>()
    private var renderJob: Job? = null
    private var exportJob: Job? = null
    private var draftSaveJob: Job? = null
    private var pendingUndoLabel: String? = null
    private var pendingUndoSnapshot: EditingState? = null
    private var pendingDraftProject: EditProject? = null
    private var photoExifMetadata: PhotoExifMetadata = PhotoExifMetadata()
    private var cachedUserLooks: List<UserLook> = emptyList()

    init {
        observeFilterPrefs()
        observeCustomLuts()
        observeUserLooks()
        loadMedia()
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
                val lutPresets = customLutRepository.customLuts.value.map { it.toFilterPreset() }
                val merged = mergeFilters(looks, lutPresets)
                val tagsMap = looks.associate { it.id to it.tags }
                _uiState.update { it.copy(availableFilters = merged, userLookTagsById = tagsMap) }
            }
        }
    }

    private fun mergeFilters(userLooks: List<UserLook>, lutPresets: List<FilterPreset>): List<FilterPreset> {
        val builtIn = filterCatalog.getPresets()
        val original = builtIn.firstOrNull { it.id == EditingState.ORIGINAL_PRESET_ID }
        val rest = builtIn.filterNot { it.id == EditingState.ORIGINAL_PRESET_ID }
        return listOfNotNull(original) + userLooks.map { it.toFilterPreset() } + lutPresets + rest
    }

    private fun findPresetById(id: String): FilterPreset? =
        _uiState.value.availableFilters.firstOrNull { it.id == id } ?: filterCatalog.getById(id)

    private fun observeFilterPrefs() {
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

    private fun loadMedia() {
        viewModelScope.launch {
            val item = mediaRepository.getById(mediaId)
            if (item == null) {
                _uiState.update { it.copy(isLoading = false, errorMessage = "Photo not found.") }
                return@launch
            }
            val uri = Uri.parse(item.uriString)
            val bitmap = mediaStoreStorage.decodeOrientedBitmap(uri, PREVIEW_MAX_DIM)
            if (bitmap == null) {
                _uiState.update {
                    it.copy(isLoading = false, errorMessage = "Unable to open photo for editing.")
                }
                return@launch
            }
            val exifMeta = mediaStoreStorage.readPhotoExifMetadata(uri)
            photoExifMetadata = exifMeta
            val prefs = runCatching { preferencesRepository.preferences.first() }.getOrNull()
            val defaultBaseline = EditingState(
                dateStampConfig = prefs?.dateStampConfig ?: DateStampConfig(),
            )
            val savedProject = runCatching { editProjectRepository.getByMediaId(mediaId) }.getOrNull()

            var startState = defaultBaseline
            var startBaseline = defaultBaseline
            var recoverableDraft = false
            var recoverableDraftTs: Long? = null

            if (savedProject != null && savedProject.mediaType == MediaType.PHOTO) {
                if (savedProject.isDraft) {
                    val draftState = EditingJsonCodec.decodeEditingState(savedProject.stateJson)
                    val draftBase = EditingJsonCodec.decodeEditingState(savedProject.baselineJson)
                    if (draftState.hasChangesComparedTo(draftBase)) {
                        pendingDraftProject = savedProject
                        recoverableDraft = true
                        recoverableDraftTs = savedProject.updatedAtMs
                    }
                    historyStack.reset(defaultBaseline, "Original")
                } else {
                    startState = EditingJsonCodec.decodeEditingState(savedProject.stateJson)
                    startBaseline = startState
                    hydrateHistoryFromProject(savedProject, startState)
                }
            } else {
                historyStack.reset(defaultBaseline, "Original")
            }

            _uiState.update {
                it.copy(
                    mediaItem = item,
                    sourceBitmap = bitmap,
                    previewBitmap = bitmap,
                    editingState = startState,
                    initialEditingState = startBaseline,
                    historyEntries = historyStack.toHistoryEntries(EditingJsonCodec::encodeEditingState),
                    activeHistoryIndex = historyStack.activeIndex,
                    canUndo = historyStack.canUndo,
                    canRedo = historyStack.canRedo,
                    hasRecoverableDraft = recoverableDraft,
                    recoverableDraftTimestampMs = recoverableDraftTs,
                    savedDateStampPresets = prefs?.savedDateStampPresets ?: it.savedDateStampPresets,
                    photoExifTimestampMs = exifMeta.captureTimestampMs,
                    photoHasExifGps = !exifMeta.gpsCoordinates.isNullOrBlank(),
                    sourceHasUltraHdr = UltraHdrSupport.hasGainmap(bitmap),
                    isLoading = false,
                )
            }
            if (startState.hasAnyVisualEffect()) {
                applyEditingState(startState, debounceMs = 0L, scheduleDraftSave = false)
            }
        }
    }

    fun resumeRecoverableDraft() {
        val draft = pendingDraftProject ?: return
        pendingDraftProject = null
        val draftState = EditingJsonCodec.decodeEditingState(draft.stateJson)
        val draftBase = EditingJsonCodec.decodeEditingState(draft.baselineJson)
        hydrateHistoryFromProject(draft, draftState)
        _uiState.update {
            it.copy(
                initialEditingState = draftBase,
                hasRecoverableDraft = false,
                recoverableDraftTimestampMs = null,
                savedNotice = "Draft restored",
            )
        }
        applyEditingState(draftState, debounceMs = 0L, scheduleDraftSave = false)
    }

    fun discardRecoverableDraft() {
        pendingDraftProject = null
        _uiState.update { it.copy(hasRecoverableDraft = false, recoverableDraftTimestampMs = null) }
        viewModelScope.launch { editProjectRepository.deleteProject(mediaId) }
    }

    private fun hydrateHistoryFromProject(project: EditProject, fallbackState: EditingState) {
        if (project.history.isEmpty()) {
            historyStack.reset(fallbackState, "Original")
            return
        }
        val restored = project.history.map { entry ->
            NamedHistoryStack.Entry(
                id = entry.id,
                label = entry.label,
                timestampMs = entry.timestampMs,
                state = EditingJsonCodec.decodeEditingState(entry.snapshotJson),
            )
        }
        historyStack.restore(restored, project.activeHistoryIndex)
    }

    fun selectTab(tab: EditorTab) {
        val prevTab = _uiState.value.selectedTab
        val defaultAdj = EditorAdjustment.entries.firstOrNull { it.tab == tab }
            ?: _uiState.value.selectedAdjustment
        _uiState.update { it.copy(selectedTab = tab, selectedAdjustment = defaultAdj) }
        // Entering or leaving CROP or RETOUCH toggles overlay-aligned unframed/uncropped preview.
        if (prevTab == EditorTab.CROP || tab == EditorTab.CROP ||
            prevTab == EditorTab.RETOUCH || tab == EditorTab.RETOUCH
        ) {
            applyEditingState(_uiState.value.editingState, debounceMs = 0L, scheduleDraftSave = false)
        }
    }

    fun selectAdjustment(adjustment: EditorAdjustment) {
        _uiState.update { it.copy(selectedAdjustment = adjustment) }
    }

    fun selectFilter(preset: FilterPreset) {
        val updated = _uiState.value.editingState.copy(
            presetId = preset.id,
            intensity = if (preset.id == EditingState.ORIGINAL_PRESET_ID) 0f else preset.defaultIntensity,
        )
        recordHistoryStep("Filter: ${preset.displayName}", updated)
        applyEditingState(updated, debounceMs = 0L)
        if (preset.id != EditingState.ORIGINAL_PRESET_ID) {
            viewModelScope.launch { preferencesRepository.recordRecentFilter(preset.id) }
        }
    }

    fun toggleFavoriteFilter(presetId: String) {
        viewModelScope.launch { preferencesRepository.toggleFavoriteFilter(presetId) }
    }

    fun setShowHistorySheet(show: Boolean) {
        _uiState.update { it.copy(showHistorySheet = show) }
    }

    fun setShowSaveLookDialog(show: Boolean) {
        _uiState.update { it.copy(showSaveLookDialog = show) }
    }

    fun saveCurrentAsUserLook(
        rawName: String,
        rawDescription: String,
        rawTags: String,
        family: FilterFamily,
    ) {
        val state = _uiState.value.editingState
        val basePreset = findPresetById(state.presetId)
        val resolvedLook = FilterLookResolver.resolve(basePreset, state)
        val name = rawName.trim().ifEmpty { "My Look" }.take(32)
        val description = rawDescription.trim().take(80)
        val tags = rawTags.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(6)
        val newId = "${UserLook.ID_PREFIX}${System.currentTimeMillis()}"
        val look = UserLook(
            id = newId,
            name = name,
            family = family,
            description = description,
            tags = tags,
            basePresetId = state.presetId,
            lookProfile = resolvedLook,
            defaultIntensity = 1f,
            createdAtMs = System.currentTimeMillis(),
        )
        viewModelScope.launch {
            userLookRepository.save(look)
            _uiState.update {
                it.copy(
                    showSaveLookDialog = false,
                    savedNotice = "Saved look '$name' to Film Lab",
                )
            }
        }
    }

    fun deleteUserLook(lookId: String) {
        viewModelScope.launch {
            val wasSelected = _uiState.value.editingState.presetId == lookId
            userLookRepository.deleteById(lookId)
            if (wasSelected) {
                findPresetById(EditingState.ORIGINAL_PRESET_ID)?.let { selectFilter(it) }
            }
            _uiState.update { it.copy(savedNotice = "Custom look removed.") }
        }
    }

    fun importCustomLut(uri: Uri) {
        viewModelScope.launch {
            val result = customLutRepository.importLut(uri)
            result.fold(
                onSuccess = { (record, preset) ->
                    _uiState.update { state ->
                        val updated = mergeFilters(
                            cachedUserLooks,
                            customLutRepository.customLuts.value.map { it.toFilterPreset() },
                        )
                        state.copy(
                            availableFilters = updated,
                            savedNotice = "Imported LUT '${record.displayName}' (${record.size}³)",
                            errorMessage = null,
                        )
                    }
                    selectFilter(preset)
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(errorMessage = err.message ?: "Failed to import .cube LUT.")
                    }
                },
            )
        }
    }

    fun deleteCustomLut(presetId: String) {
        viewModelScope.launch {
            val wasSelected = _uiState.value.editingState.presetId == presetId
            val deleted = customLutRepository.deleteLut(presetId)
            if (deleted) {
                if (wasSelected) {
                    val original = findPresetById(EditingState.ORIGINAL_PRESET_ID)
                    if (original != null) selectFilter(original)
                }
                _uiState.update { it.copy(savedNotice = "Custom LUT removed.") }
            }
        }
    }

    fun setFilterIntensity(intensity: Float) {
        captureSliderUndoStart("Filter intensity")
        val current = _uiState.value.editingState
        val normalized = if (current.presetId == EditingState.ORIGINAL_PRESET_ID) {
            0f
        } else {
            intensity.coerceIn(0f, 1f)
        }
        applyEditingState(current.copy(intensity = normalized), debounceMs = 35L)
    }

    fun setAdjustmentValue(adjustment: EditorAdjustment, value: Float) {
        captureSliderUndoStart(adjustment.label)
        val s = _uiState.value.editingState
        val clamped = value.coerceIn(adjustment.min, adjustment.max)
        val updated = when (adjustment) {
            EditorAdjustment.EXPOSURE -> s.copy(exposure = clamped)
            EditorAdjustment.BRIGHTNESS -> s.copy(brightness = clamped)
            EditorAdjustment.CONTRAST -> s.copy(contrast = clamped)
            EditorAdjustment.HIGHLIGHTS -> s.copy(highlights = clamped)
            EditorAdjustment.SHADOWS -> s.copy(shadows = clamped)
            EditorAdjustment.WHITES -> s.copy(whites = clamped)
            EditorAdjustment.BLACKS -> s.copy(blacks = clamped)
            EditorAdjustment.FADE -> s.copy(fade = clamped)
            EditorAdjustment.SATURATION -> s.copy(saturation = clamped)
            EditorAdjustment.VIBRANCE -> s.copy(vibrance = clamped)
            EditorAdjustment.TEMPERATURE -> s.copy(temperature = clamped)
            EditorAdjustment.TINT -> s.copy(tint = clamped)
            EditorAdjustment.SHARPNESS -> s.copy(sharpness = clamped)
            EditorAdjustment.GRAIN -> s.copy(grain = clamped)
            EditorAdjustment.GRAIN_SIZE -> s.copy(grainSize = clamped)
            EditorAdjustment.GRAIN_COLOR -> s.copy(grainColor = clamped)
            EditorAdjustment.VIGNETTE -> s.copy(vignette = clamped)
            EditorAdjustment.BLOOM -> s.copy(bloom = clamped)
            EditorAdjustment.HALATION -> s.copy(halation = clamped)
            EditorAdjustment.HALATION_WARMTH -> s.copy(halationWarmth = clamped)
            EditorAdjustment.CHROMATIC -> s.copy(chromaticAberration = clamped)
            EditorAdjustment.LIGHT_LEAK -> s.copy(lightLeak = clamped)
            EditorAdjustment.DUST -> s.copy(dust = clamped)
            EditorAdjustment.SCRATCHES -> s.copy(scratches = clamped)
            EditorAdjustment.DISTORTION -> s.copy(lensDistortion = clamped)
        }
        applyEditingState(updated, debounceMs = 35L)
    }

    fun setCurves(curves: RgbCurves) {
        captureSliderUndoStart("Curves")
        applyEditingState(_uiState.value.editingState.copy(curves = curves), debounceMs = 28L)
    }

    fun setHslMixer(mixer: HslMixer) {
        captureSliderUndoStart("HSL Mixer")
        applyEditingState(_uiState.value.editingState.copy(hslMixer = mixer), debounceMs = 28L)
    }

    fun setColorGrading(grading: ThreeWayColorGrading) {
        captureSliderUndoStart("Color Grade")
        applyEditingState(_uiState.value.editingState.copy(colorGrading = grading), debounceMs = 28L)
    }

    fun setShowExportSheet(show: Boolean) {
        _uiState.update { it.copy(showExportSheet = show) }
    }

    fun updateExportOptions(options: ExportOptions) {
        _uiState.update { it.copy(exportOptions = options) }
    }

    fun selectCropAspect(preset: CropAspectPreset) {
        val src = _uiState.value.sourceBitmap
        val current = _uiState.value.editingState
        val turns = current.composition.normalizedQuarterTurns
        val w = if (src != null) (if (turns % 2 == 1) src.height else src.width) else 4
        val h = if (src != null) (if (turns % 2 == 1) src.width else src.height) else 3
        val nextCrop = when {
            preset == CropAspectPreset.ORIGINAL -> CropRect.FULL
            preset == CropAspectPreset.FREE -> current.composition.crop
            preset.widthOverHeight != null -> CompositionRenderer.computeAspectCrop(w, h, preset.widthOverHeight)
            else -> current.composition.crop
        }
        val updated = current.copy(composition = current.composition.copy(aspectPreset = preset, crop = nextCrop))
        recordHistoryStep("Crop: ${preset.label}", updated)
        applyEditingState(updated, debounceMs = 0L)
    }

    fun updateCropRect(crop: CropRect) {
        captureSliderUndoStart("Crop")
        val current = _uiState.value.editingState
        val next = current.copy(composition = current.composition.copy(crop = crop.clamped(), aspectPreset = CropAspectPreset.FREE))
        // Update crop state immediately for smooth handle dragging without re-rendering behind the overlay.
        _uiState.update { it.copy(editingState = next) }
        scheduleDraftPersist(next)
    }

    fun rotateQuarterTurn() {
        val current = _uiState.value.editingState
        val nextComp = current.composition.copy(rotationQuarterTurns = (current.composition.normalizedQuarterTurns + 1) % 4)
        val updated = current.copy(composition = nextComp)
        recordHistoryStep("Rotate 90°", updated)
        applyEditingState(updated, debounceMs = 0L)
    }

    fun toggleFlipHorizontal() {
        val current = _uiState.value.editingState
        val updated = current.copy(composition = current.composition.copy(flipHorizontal = !current.composition.flipHorizontal))
        recordHistoryStep("Flip Horizontal", updated)
        applyEditingState(updated, debounceMs = 0L)
    }

    fun toggleFlipVertical() {
        val current = _uiState.value.editingState
        val updated = current.copy(composition = current.composition.copy(flipVertical = !current.composition.flipVertical))
        recordHistoryStep("Flip Vertical", updated)
        applyEditingState(updated, debounceMs = 0L)
    }

    fun updateCompositionSlider(label: String, transform: (CompositionState) -> CompositionState) {
        captureSliderUndoStart(label)
        val current = _uiState.value.editingState
        applyEditingState(current.copy(composition = transform(current.composition)), debounceMs = 28L)
    }

    fun resetComposition() {
        val current = _uiState.value.editingState
        if (current.composition.isNeutral()) return
        val updated = current.copy(composition = CompositionState.NEUTRAL)
        recordHistoryStep("Reset Crop", updated)
        applyEditingState(updated, debounceMs = 0L)
    }

    fun updateFrame(frame: FrameConfig) {
        captureSliderUndoStart("Frame: ${frame.style.label}")
        applyEditingState(_uiState.value.editingState.copy(frame = frame), debounceMs = 28L)
    }

    fun updateOptics(
        label: String,
        debounceMs: Long,
        transform: (OpticsState) -> OpticsState,
    ) {
        val current = _uiState.value.editingState
        val next = current.copy(optics = transform(current.optics))
        if (debounceMs > 0L) {
            captureSliderUndoStart(label)
        } else {
            recordHistoryStep(label, next)
        }
        applyEditingState(next, debounceMs = debounceMs)
    }

    fun addLightNode(type: LightNodeType) {
        val current = _uiState.value.editingState
        val nodes = current.optics.lightNodes
        if (nodes.size >= OpticsState.MAX_LIGHT_NODES) return
        val offsetIndex = nodes.size
        val node = LightNode(
            id = "ln_${System.currentTimeMillis()}_$offsetIndex",
            type = type,
            x = (0.32f + (offsetIndex % 3) * 0.18f).coerceIn(0.15f, 0.85f),
            y = (0.28f + (offsetIndex / 3) * 0.24f).coerceIn(0.15f, 0.85f),
        )
        val next = current.copy(optics = current.optics.copy(lightNodes = nodes + node))
        _uiState.update { it.copy(selectedLightNodeId = node.id) }
        recordHistoryStep("Add ${type.label}", next)
        applyEditingState(next, debounceMs = 0L)
    }

    fun selectLightNode(id: String) {
        _uiState.update { it.copy(selectedLightNodeId = id) }
    }

    fun moveLightNode(id: String, x: Float, y: Float) {
        val current = _uiState.value.editingState
        val nodes = current.optics.lightNodes
        if (nodes.none { it.id == id }) return
        captureSliderUndoStart("Move light")
        val updatedNodes = nodes.map { node ->
            if (node.id == id) node.copy(x = x, y = y).clamped() else node
        }
        applyEditingState(
            current.copy(optics = current.optics.copy(lightNodes = updatedNodes)),
            debounceMs = 28L,
        )
    }

    fun updateSelectedLightNode(
        label: String,
        debounceMs: Long,
        transform: (LightNode) -> LightNode,
    ) {
        val current = _uiState.value.editingState
        val nodes = current.optics.lightNodes
        val targetId = _uiState.value.selectedLightNodeId ?: nodes.firstOrNull()?.id ?: return
        val updatedNodes = nodes.map { node ->
            if (node.id == targetId) transform(node).clamped() else node
        }
        val next = current.copy(optics = current.optics.copy(lightNodes = updatedNodes))
        if (debounceMs > 0L) {
            captureSliderUndoStart(label)
        } else {
            recordHistoryStep(label, next)
        }
        applyEditingState(next, debounceMs = debounceMs)
    }

    fun deleteLightNode(id: String) {
        val current = _uiState.value.editingState
        val updatedNodes = current.optics.lightNodes.filterNot { it.id == id }
        if (updatedNodes.size == current.optics.lightNodes.size) return
        val nextSelected = if (_uiState.value.selectedLightNodeId == id) {
            updatedNodes.firstOrNull()?.id
        } else {
            _uiState.value.selectedLightNodeId
        }
        val next = current.copy(optics = current.optics.copy(lightNodes = updatedNodes))
        _uiState.update { it.copy(selectedLightNodeId = nextSelected) }
        recordHistoryStep("Delete light", next)
        applyEditingState(next, debounceMs = 0L)
    }

    fun resetOptics() {
        val current = _uiState.value.editingState
        if (current.optics.isNeutral()) return
        val next = current.copy(optics = OpticsState.NEUTRAL)
        _uiState.update { it.copy(selectedLightNodeId = null) }
        recordHistoryStep("Reset optics", next)
        applyEditingState(next, debounceMs = 0L)
    }

    fun selectRetouchTool(tool: RetouchTool) {
        _uiState.update { it.copy(activeRetouchTool = tool, retouchEraserActive = false) }
    }

    fun setRetouchEraserActive(active: Boolean) {
        _uiState.update { it.copy(retouchEraserActive = active && it.editingState.retouch.strokes.isNotEmpty()) }
    }

    fun setRetouchBrushSize(size: Float) {
        _uiState.update {
            it.copy(retouchBrushSize = size.coerceIn(RetouchStroke.MIN_BRUSH_SIZE, RetouchStroke.MAX_BRUSH_SIZE))
        }
    }

    fun setRetouchStrength(strength: Float) {
        _uiState.update {
            it.copy(retouchStrength = strength.coerceIn(RetouchStroke.MIN_STRENGTH, RetouchStroke.MAX_STRENGTH))
        }
    }

    fun commitRetouchStroke(stroke: RetouchStroke) {
        val current = _uiState.value.editingState
        val existing = current.retouch.strokes
        if (existing.size >= RetouchState.MAX_STROKES || stroke.points.isEmpty()) return
        val next = current.copy(retouch = current.retouch.copy(strokes = existing + stroke.clamped()))
        recordHistoryStep("Retouch: ${stroke.tool.label}", next)
        applyEditingState(next, debounceMs = 0L)
    }

    fun eraseRetouchStrokeAt(nx: Float, ny: Float) {
        val current = _uiState.value.editingState
        val existing = current.retouch.strokes
        if (existing.isEmpty()) return
        val remaining = existing.filterNot { RetouchProcessor.hitTestStroke(it, nx, ny) }
        if (remaining.size == existing.size) return
        val next = current.copy(retouch = current.retouch.copy(strokes = remaining))
        if (remaining.isEmpty()) {
            _uiState.update { it.copy(retouchEraserActive = false) }
        }
        recordHistoryStep("Erase retouch", next)
        applyEditingState(next, debounceMs = 0L)
    }

    fun undoLastRetouchStroke() {
        val current = _uiState.value.editingState
        if (current.retouch.strokes.isEmpty()) return
        val nextStrokes = current.retouch.strokes.dropLast(1)
        val next = current.copy(retouch = current.retouch.copy(strokes = nextStrokes))
        if (nextStrokes.isEmpty()) {
            _uiState.update { it.copy(retouchEraserActive = false) }
        }
        recordHistoryStep("Undo retouch stroke", next)
        applyEditingState(next, debounceMs = 0L)
    }

    fun clearRetouchStrokes() {
        val current = _uiState.value.editingState
        if (current.retouch.isNeutral()) return
        val next = current.copy(retouch = RetouchState.NEUTRAL)
        _uiState.update { it.copy(retouchEraserActive = false) }
        recordHistoryStep("Clear retouch", next)
        applyEditingState(next, debounceMs = 0L)
    }

    fun commitSliderGesture() {
        val snapshot = pendingUndoSnapshot ?: return
        val label = pendingUndoLabel ?: "Edit"
        pendingUndoSnapshot = null
        pendingUndoLabel = null
        val current = _uiState.value.editingState
        if (snapshot.hasChangesComparedTo(current)) {
            recordHistoryStep(label, current)
        }
    }

    fun toggleDateStamp() {
        val updated = _uiState.value.editingState.copy(
            dateStampEnabled = !_uiState.value.editingState.dateStampEnabled,
        )
        recordHistoryStep(if (updated.dateStampEnabled) "Date Stamp On" else "Date Stamp Off", updated)
        applyEditingState(updated, debounceMs = 0L)
    }

    fun selectDateStampPreset(preset: DateStampPreset) {
        val nextConfig = preset.config.copy(presetId = preset.id)
        val updated = _uiState.value.editingState.copy(
            dateStampEnabled = true,
            dateStampConfig = nextConfig,
        )
        recordHistoryStep("Stamp: ${preset.name}", updated)
        applyEditingState(updated, debounceMs = 0L)
        viewModelScope.launch { preferencesRepository.setDateStampConfig(nextConfig) }
    }

    fun updateDateStampConfig(
        debounceMs: Long = 35L,
        persistAsDefault: Boolean = false,
        transform: (DateStampConfig) -> DateStampConfig,
    ) {
        val current = _uiState.value.editingState
        val nextConfig = transform(current.dateStampConfig)
        val updated = current.copy(dateStampConfig = nextConfig)
        if (debounceMs > 0L) {
            captureSliderUndoStart("Stamp style")
        } else {
            recordHistoryStep("Stamp style", updated)
        }
        applyEditingState(updated, debounceMs = debounceMs)
        if (persistAsDefault) {
            viewModelScope.launch { preferencesRepository.setDateStampConfig(nextConfig) }
        }
    }

    fun dragDateStampBy(deltaXFraction: Float, deltaYFraction: Float) {
        val current = _uiState.value.editingState
        if (!current.dateStampEnabled) return
        captureSliderUndoStart("Move stamp")
        val cfg = current.dateStampConfig
        val nextConfig = cfg.copy(
            offsetXFraction = (cfg.offsetXFraction + deltaXFraction).coerceIn(-0.95f, 0.95f),
            offsetYFraction = (cfg.offsetYFraction + deltaYFraction).coerceIn(-0.95f, 0.95f),
        )
        applyEditingState(current.copy(dateStampConfig = nextConfig), debounceMs = 24L)
    }

    fun commitDateStampGesture() {
        commitSliderGesture()
    }

    fun resetDateStampToPreset() {
        val current = _uiState.value.editingState
        val preset = DateStampCatalog.getById(
            id = current.dateStampConfig.presetId,
            savedPresets = _uiState.value.savedDateStampPresets,
        ) ?: DateStampCatalog.defaultPreset()
        val resetConfig = preset.config.copy(presetId = preset.id)
        val updated = current.copy(dateStampConfig = resetConfig)
        recordHistoryStep("Reset stamp", updated)
        applyEditingState(updated, debounceMs = 0L)
    }

    fun saveCustomDateStampPreset(rawName: String) {
        val name = rawName.trim().ifEmpty { "My Stamp" }
        val currentConfig = _uiState.value.editingState.dateStampConfig
        val newId = "user_stamp_${System.currentTimeMillis()}"
        val savedConfig = currentConfig.copy(presetId = newId)
        val preset = DateStampPreset(
            id = newId,
            name = name.take(28),
            category = DateStampCategory.CUSTOM,
            config = savedConfig,
            isUserSaved = true,
        )
        viewModelScope.launch {
            preferencesRepository.saveCustomDateStampPreset(preset)
            preferencesRepository.setDateStampConfig(savedConfig)
            _uiState.update {
                it.copy(
                    editingState = it.editingState.copy(dateStampConfig = savedConfig),
                    savedNotice = "Saved stamp preset '${preset.name}'",
                )
            }
        }
    }

    fun deleteCustomDateStampPreset(presetId: String) {
        viewModelScope.launch {
            preferencesRepository.deleteCustomDateStampPreset(presetId)
            val fallback = DateStampCatalog.defaultPreset()
            if (_uiState.value.editingState.dateStampConfig.presetId == presetId) {
                _uiState.update {
                    it.copy(
                        editingState = it.editingState.copy(dateStampConfig = fallback.config),
                    )
                }
            }
            _uiState.update { it.copy(savedNotice = "Removed stamp preset") }
        }
    }

    fun togglePhotoExifGps(enable: Boolean) {
        val item = _uiState.value.mediaItem
        if (!enable || item == null) {
            updateDateStampConfig(debounceMs = 0L) { it.copy(includeGps = enable) }
            return
        }
        viewModelScope.launch {
            val refreshed = mediaStoreStorage.readPhotoExifMetadata(Uri.parse(item.uriString))
            photoExifMetadata = refreshed
            val hasGps = !refreshed.gpsCoordinates.isNullOrBlank()
            _uiState.update {
                it.copy(
                    photoExifTimestampMs = refreshed.captureTimestampMs,
                    photoHasExifGps = hasGps,
                )
            }
            updateDateStampConfig(debounceMs = 0L) { it.copy(includeGps = true) }
            if (!hasGps) {
                _uiState.update {
                    it.copy(savedNotice = "No GPS coordinates in this photo's EXIF.")
                }
            }
        }
    }

    fun refreshDateStampRender() {
        applyEditingState(_uiState.value.editingState, debounceMs = 0L)
    }

    fun setComparingOriginal(comparing: Boolean) {
        _uiState.update { it.copy(isComparingOriginal = comparing) }
    }

    fun undo() {
        val previous = historyStack.undo() ?: return
        syncHistoryUi()
        applyEditingState(previous, debounceMs = 0L)
    }

    fun redo() {
        val next = historyStack.redo() ?: return
        syncHistoryUi()
        applyEditingState(next, debounceMs = 0L)
    }

    fun jumpToHistory(index: Int) {
        val target = historyStack.jumpTo(index) ?: return
        syncHistoryUi()
        applyEditingState(target, debounceMs = 0L)
    }

    fun resetAll() {
        val defaultState = EditingState()
        if (!_uiState.value.editingState.hasChangesComparedTo(defaultState)) return
        _uiState.update { it.copy(selectedLightNodeId = null, retouchEraserActive = false) }
        recordHistoryStep("Reset all", defaultState)
        applyEditingState(defaultState, debounceMs = 0L)
    }

    /**
     * Guards exit / back / opening-another-photo navigation.
     * - If an export is in progress, ignores navigation so the write isn't orphaned.
     * - If unsaved changes exist, shows the discard confirmation dialog once.
     * - Otherwise invokes [onProceed] immediately.
     */
    fun requestNavigation(
        target: PendingEditorNavigation,
        onProceed: (PendingEditorNavigation) -> Unit,
    ) {
        val state = _uiState.value
        if (state.isExporting) return
        if (state.showDiscardDialog) return
        commitSliderGesture()
        if (_uiState.value.hasUnsavedChanges) {
            _uiState.update {
                it.copy(
                    showDiscardDialog = true,
                    pendingNavigation = target,
                )
            }
        } else {
            onProceed(target)
        }
    }

    /** Keeps editing and preserves every adjustment intact. */
    fun dismissDiscardDialog() {
        _uiState.update {
            it.copy(
                showDiscardDialog = false,
                pendingNavigation = null,
            )
        }
    }

    /**
     * Discards the current editing session, restores the baseline state,
     * and returns the pending navigation target to execute.
     */
    fun confirmDiscardChanges(): PendingEditorNavigation? {
        val state = _uiState.value
        val target = state.pendingNavigation
        renderJob?.cancel()
        draftSaveJob?.cancel()
        pendingUndoSnapshot = null
        pendingUndoLabel = null
        historyStack.reset(state.initialEditingState, "Original")
        viewModelScope.launch { editProjectRepository.deleteProject(mediaId) }
        _uiState.update {
            it.copy(
                editingState = it.initialEditingState,
                previewBitmap = it.sourceBitmap,
                historyEntries = historyStack.toHistoryEntries(EditingJsonCodec::encodeEditingState),
                activeHistoryIndex = historyStack.activeIndex,
                canUndo = false,
                canRedo = false,
                isRendering = false,
                selectedLightNodeId = null,
                retouchEraserActive = false,
                showDiscardDialog = false,
                pendingNavigation = null,
            )
        }
        return target
    }

    /**
     * Exports a NEW non-destructive copy using the exact same [ImageProcessingPipeline]
     * and `dateStampTimestampMs` (`mediaItem.createdAtMs`) as the editor preview.
     *
     * Marks the current session as saved (`initialEditingState = exportedState`) ONLY
     * when export completes successfully. Failures keep `hasUnsavedChanges` unchanged.
     */
    fun exportCopy() {
        val currentState = _uiState.value
        val item = currentState.mediaItem ?: return
        if (currentState.exportState is ExportState.Processing) return

        commitSliderGesture()
        val exportedState = _uiState.value.editingState
        val exportOpts = _uiState.value.exportOptions
        val preset = findPresetById(exportedState.presetId)

        _uiState.update {
            it.copy(
                showExportSheet = false,
                exportState = ExportState.Processing,
                errorMessage = null,
                savedNotice = null,
            )
        }

        exportJob = viewModelScope.launch {
            try {
                val exportTimestampMs = System.currentTimeMillis()
                val captureTimestampMs = photoExifMetadata.captureTimestampMs ?: item.createdAtMs
                val result = mediaStoreStorage.exportEditedPhoto(
                    sourceUri = Uri.parse(item.uriString),
                    filterEngine = filterEngine,
                    preset = preset,
                    editingState = exportedState,
                    dateStampTimestampMs = captureTimestampMs,
                    exportTimestampMs = exportTimestampMs,
                    exportOptions = exportOpts,
                )

                result.fold(
                    onSuccess = { descriptor ->
                        val newId = mediaRepository.insert(
                            MediaItem(
                                uriString = descriptor.uri.toString(),
                                displayName = descriptor.displayName,
                                mimeType = descriptor.mimeType,
                                type = MediaType.PHOTO,
                                width = descriptor.width,
                                height = descriptor.height,
                                sizeBytes = descriptor.sizeBytes,
                                createdAtMs = exportTimestampMs,
                                lensFacing = item.lensFacing,
                                appliedFilterPresetId = exportedState.presetId
                                    .takeIf { it != EditingState.ORIGINAL_PRESET_ID },
                                lastEditedAtMs = exportTimestampMs,
                                parentMediaId = item.id,
                            ),
                        )
                        draftSaveJob?.cancel()
                        editProjectRepository.saveProject(
                            EditProject(
                                mediaId = item.id,
                                mediaType = MediaType.PHOTO,
                                stateJson = EditingJsonCodec.encodeEditingState(exportedState),
                                baselineJson = EditingJsonCodec.encodeEditingState(exportedState),
                                isDraft = false,
                                activeHistoryIndex = historyStack.activeIndex,
                                history = historyStack.toHistoryEntries(EditingJsonCodec::encodeEditingState),
                                updatedAtMs = exportTimestampMs,
                            ),
                        )
                        _uiState.update {
                            it.copy(
                                initialEditingState = exportedState,
                                exportState = ExportState.Completed(
                                    mediaId = newId,
                                    uriString = descriptor.uri.toString(),
                                    displayName = descriptor.displayName,
                                    width = descriptor.width,
                                    height = descriptor.height,
                                ),
                                savedNotice = "Saved edited copy (${descriptor.width}×${descriptor.height})",
                                errorMessage = null,
                            )
                        }
                    },
                    onFailure = { error ->
                        val msg = error.message?.takeIf { it.isNotBlank() }
                            ?: "Failed to export edited copy."
                        _uiState.update {
                            it.copy(
                                exportState = ExportState.Failed(msg),
                                errorMessage = msg,
                                savedNotice = null,
                            )
                        }
                    },
                )
            } catch (ce: CancellationException) {
                _uiState.update {
                    it.copy(
                        exportState = ExportState.Idle,
                        savedNotice = null,
                    )
                }
                throw ce
            } finally {
                exportJob = null
            }
        }
    }

    fun cancelExport() {
        exportJob?.cancel()
    }

    fun getAdjustmentValue(adjustment: EditorAdjustment, s: EditingState): Float =
        when (adjustment) {
            EditorAdjustment.EXPOSURE -> s.exposure
            EditorAdjustment.BRIGHTNESS -> s.brightness
            EditorAdjustment.CONTRAST -> s.contrast
            EditorAdjustment.HIGHLIGHTS -> s.highlights
            EditorAdjustment.SHADOWS -> s.shadows
            EditorAdjustment.WHITES -> s.whites
            EditorAdjustment.BLACKS -> s.blacks
            EditorAdjustment.FADE -> s.fade
            EditorAdjustment.SATURATION -> s.saturation
            EditorAdjustment.VIBRANCE -> s.vibrance
            EditorAdjustment.TEMPERATURE -> s.temperature
            EditorAdjustment.TINT -> s.tint
            EditorAdjustment.SHARPNESS -> s.sharpness
            EditorAdjustment.GRAIN -> s.grain
            EditorAdjustment.GRAIN_SIZE -> s.grainSize
            EditorAdjustment.GRAIN_COLOR -> s.grainColor
            EditorAdjustment.VIGNETTE -> s.vignette
            EditorAdjustment.BLOOM -> s.bloom
            EditorAdjustment.HALATION -> s.halation
            EditorAdjustment.HALATION_WARMTH -> s.halationWarmth
            EditorAdjustment.CHROMATIC -> s.chromaticAberration
            EditorAdjustment.LIGHT_LEAK -> s.lightLeak
            EditorAdjustment.DUST -> s.dust
            EditorAdjustment.SCRATCHES -> s.scratches
            EditorAdjustment.DISTORTION -> s.lensDistortion
        }

    fun dismissNotice() {
        _uiState.update {
            val nextExportState = if (it.exportState is ExportState.Failed) {
                ExportState.Idle
            } else {
                it.exportState
            }
            it.copy(
                savedNotice = null,
                errorMessage = null,
                exportState = nextExportState,
            )
        }
    }

    private fun captureSliderUndoStart(label: String) {
        if (pendingUndoSnapshot == null) {
            pendingUndoSnapshot = _uiState.value.editingState
            pendingUndoLabel = label
        }
    }

    private fun recordHistoryStep(label: String, nextState: EditingState) {
        historyStack.push(label, nextState)
        syncHistoryUi()
    }

    private fun syncHistoryUi() {
        _uiState.update {
            it.copy(
                historyEntries = historyStack.toHistoryEntries(EditingJsonCodec::encodeEditingState),
                activeHistoryIndex = historyStack.activeIndex,
                canUndo = historyStack.canUndo,
                canRedo = historyStack.canRedo,
            )
        }
    }

    private fun scheduleDraftPersist(state: EditingState) {
        val baseline = _uiState.value.initialEditingState
        draftSaveJob?.cancel()
        draftSaveJob = viewModelScope.launch {
            delay(DRAFT_SAVE_DEBOUNCE_MS)
            if (state.hasChangesComparedTo(baseline)) {
                editProjectRepository.saveProject(
                    EditProject(
                        mediaId = mediaId,
                        mediaType = MediaType.PHOTO,
                        stateJson = EditingJsonCodec.encodeEditingState(state),
                        baselineJson = EditingJsonCodec.encodeEditingState(baseline),
                        isDraft = true,
                        activeHistoryIndex = historyStack.activeIndex,
                        history = historyStack.toHistoryEntries(EditingJsonCodec::encodeEditingState),
                        updatedAtMs = System.currentTimeMillis(),
                    ),
                )
            }
        }
    }

    private fun applyEditingState(state: EditingState, debounceMs: Long, scheduleDraftSave: Boolean = true) {
        _uiState.update {
            it.copy(
                editingState = state,
                canUndo = historyStack.canUndo,
                canRedo = historyStack.canRedo,
            )
        }
        if (scheduleDraftSave) {
            scheduleDraftPersist(state)
        }
        val source = _uiState.value.sourceBitmap ?: return
        val preset = findPresetById(state.presetId)
        val dateStampMs = photoExifMetadata.captureTimestampMs
            ?: _uiState.value.mediaItem?.createdAtMs
            ?: System.currentTimeMillis()
        // While on CROP tab, preview keeps geometry uncropped so handles align with raw edges.
        // While on RETOUCH tab, hide corners & frame so brush strokes align 1:1 with the image.
        val renderState = when (_uiState.value.selectedTab) {
            EditorTab.CROP -> state.copy(
                composition = state.composition.copy(crop = CropRect.FULL, cornerRadiusFraction = 0f),
                frame = FrameConfig.NONE,
            )
            EditorTab.RETOUCH -> state.copy(
                composition = state.composition.copy(cornerRadiusFraction = 0f),
                frame = FrameConfig.NONE,
            )
            else -> state
        }

        renderJob?.cancel()
        renderJob = viewModelScope.launch {
            if (debounceMs > 0L) delay(debounceMs)
            _uiState.update { it.copy(isRendering = true) }
            val needMeta = renderState.dateStampEnabled || renderState.frame.showExifCaption
            val (cameraName, gpsText) = mediaStoreStorage.resolveStampMetadata(
                dateStampEnabled = needMeta,
                config = renderState.dateStampConfig.copy(
                    includeCameraName = renderState.dateStampConfig.includeCameraName || renderState.frame.showExifCaption,
                ),
                exifMetadata = photoExifMetadata,
                allowDeviceFallback = false,
            )
            val result = runCatching {
                ImageProcessingPipeline.render(
                    source = source,
                    editingState = renderState,
                    preset = preset,
                    filterEngine = filterEngine,
                    dateStampTimestampMs = dateStampMs,
                    deviceCameraName = cameraName,
                    gpsCoordsText = gpsText,
                )
            }
            result.fold(
                onSuccess = { processed ->
                    _uiState.update {
                        it.copy(
                            previewBitmap = processed.bitmap,
                            isRendering = false,
                        )
                    }
                },
                onFailure = { error ->
                    if (error is CancellationException) throw error
                    _uiState.update {
                        it.copy(
                            isRendering = false,
                            errorMessage = error.message ?: "Preview render failed.",
                        )
                    }
                },
            )
        }
    }

    override fun onCleared() {
        renderJob?.cancel()
        exportJob?.cancel()
        draftSaveJob?.cancel()
        (filterEngine as? com.luma.camera.core.graphics.LumaFilterEngine)
            ?.trimOffscreenMemory(aggressive = false)
        super.onCleared()
    }

    private companion object {
        const val PREVIEW_MAX_DIM = 1440
        const val DRAFT_SAVE_DEBOUNCE_MS = 600L
    }

    class Factory(
        private val mediaId: Long,
        private val mediaRepository: MediaRepository,
        private val editProjectRepository: EditProjectRepository,
        private val userLookRepository: UserLookRepository,
        private val preferencesRepository: PreferencesRepository,
        private val mediaStoreStorage: MediaStoreStorage,
        private val filterEngine: FilterEngine,
        private val filterCatalog: FilterCatalog,
        private val customLutRepository: CustomLutRepository,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(EditorViewModel::class.java)) {
                "Unknown ViewModel class: ${modelClass.name}"
            }
            return EditorViewModel(
                mediaId = mediaId,
                mediaRepository = mediaRepository,
                editProjectRepository = editProjectRepository,
                userLookRepository = userLookRepository,
                preferencesRepository = preferencesRepository,
                mediaStoreStorage = mediaStoreStorage,
                filterEngine = filterEngine,
                filterCatalog = filterCatalog,
                customLutRepository = customLutRepository,
            ) as T
        }
    }
}
