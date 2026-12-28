package com.luma.camera.feature.editor

import android.graphics.Bitmap
import com.luma.camera.domain.model.DateStampPreset
import com.luma.camera.domain.model.EditingState
import com.luma.camera.domain.model.ExportOptions
import com.luma.camera.domain.model.FilterPreset
import com.luma.camera.domain.model.HistoryEntry
import com.luma.camera.domain.model.MediaItem
import com.luma.camera.domain.model.RetouchStroke
import com.luma.camera.domain.model.RetouchTool

enum class EditorTab(val label: String) {
    FILTERS("Filters"),
    LIGHT("Light"),
    CURVES("Curves"),
    COLOR("Color"),
    HSL("HSL"),
    GRADE("Grade"),
    EFFECTS("Effects"),
    OPTICS("Optics"),
    RETOUCH("Retouch"),
    CROP("Crop"),
    FRAME("Frame"),
    STAMP("Stamp"),
}

enum class EditorAdjustment(
    val label: String,
    val tab: EditorTab,
    val min: Float,
    val max: Float,
    val defaultValue: Float = 0f,
) {
    // Light
    EXPOSURE("Exposure", EditorTab.LIGHT, -1f, 1f),
    BRIGHTNESS("Brightness", EditorTab.LIGHT, -0.5f, 0.5f),
    CONTRAST("Contrast", EditorTab.LIGHT, -0.5f, 0.6f),
    HIGHLIGHTS("Highlights", EditorTab.LIGHT, -1f, 1f),
    SHADOWS("Shadows", EditorTab.LIGHT, -1f, 1f),
    WHITES("Whites", EditorTab.LIGHT, -1f, 1f),
    BLACKS("Blacks", EditorTab.LIGHT, -1f, 1f),
    FADE("Fade", EditorTab.LIGHT, 0f, 0.4f),

    // Color
    SATURATION("Saturation", EditorTab.COLOR, -1f, 1f),
    VIBRANCE("Vibrance", EditorTab.COLOR, -1f, 1f),
    TEMPERATURE("Temp", EditorTab.COLOR, -1f, 1f),
    TINT("Tint", EditorTab.COLOR, -1f, 1f),

    // Effects
    SHARPNESS("Sharpness", EditorTab.EFFECTS, 0f, 1f),
    GRAIN("Grain", EditorTab.EFFECTS, 0f, 0.25f),
    GRAIN_SIZE("Grain Size", EditorTab.EFFECTS, -0.5f, 1.5f),
    GRAIN_COLOR("Color Grain", EditorTab.EFFECTS, 0f, 1f),
    VIGNETTE("Vignette", EditorTab.EFFECTS, 0f, 0.7f),
    BLOOM("Bloom", EditorTab.EFFECTS, 0f, 0.7f),
    HALATION("Halation", EditorTab.EFFECTS, 0f, 0.6f),
    HALATION_WARMTH("Hal Warmth", EditorTab.EFFECTS, -0.5f, 0.5f),
    CHROMATIC("Chromatic", EditorTab.EFFECTS, 0f, 1f),
    LIGHT_LEAK("Light Leak", EditorTab.EFFECTS, 0f, 0.8f),
    DUST("Dust", EditorTab.EFFECTS, 0f, 0.8f),
    SCRATCHES("Scratches", EditorTab.EFFECTS, 0f, 0.6f),
    DISTORTION("Lens", EditorTab.EFFECTS, -0.25f, 0.25f),
}

/**
 * Explicit lifecycle state machine for non-destructive image export.
 */
sealed interface ExportState {
    data object Idle : ExportState
    data object Processing : ExportState
    data class Completed(
        val mediaId: Long,
        val uriString: String,
        val displayName: String,
        val width: Int,
        val height: Int,
    ) : ExportState

    data class Failed(val message: String) : ExportState
}

/**
 * Deferred navigation targets guarded by the unsaved-changes confirmation dialog.
 */
sealed interface PendingEditorNavigation {
    data object Back : PendingEditorNavigation
    data class OpenMedia(val mediaId: Long) : PendingEditorNavigation
}

data class EditorUiState(
    val mediaItem: MediaItem? = null,
    val sourceBitmap: Bitmap? = null,
    val previewBitmap: Bitmap? = null,
    val editingState: EditingState = EditingState(),
    val initialEditingState: EditingState = EditingState(),
    val availableFilters: List<FilterPreset> = emptyList(),
    val favoriteFilterIds: Set<String> = emptySet(),
    val recentFilterIds: List<String> = emptyList(),
    val savedDateStampPresets: List<DateStampPreset> = emptyList(),
    val userLookTagsById: Map<String, List<String>> = emptyMap(),
    val historyEntries: List<HistoryEntry> = emptyList(),
    val activeHistoryIndex: Int = -1,
    val hasRecoverableDraft: Boolean = false,
    val recoverableDraftTimestampMs: Long? = null,
    val showHistorySheet: Boolean = false,
    val showSaveLookDialog: Boolean = false,
    val showExportSheet: Boolean = false,
    val exportOptions: ExportOptions = ExportOptions(),
    val photoExifTimestampMs: Long? = null,
    val photoHasExifGps: Boolean = false,
    val sourceHasUltraHdr: Boolean = false,
    val selectedTab: EditorTab = EditorTab.FILTERS,
    val selectedAdjustment: EditorAdjustment = EditorAdjustment.EXPOSURE,
    val selectedLightNodeId: String? = null,
    val activeRetouchTool: RetouchTool = RetouchTool.REMOVE,
    val retouchEraserActive: Boolean = false,
    val retouchBrushSize: Float = RetouchStroke.DEFAULT_BRUSH_SIZE,
    val retouchStrength: Float = RetouchStroke.DEFAULT_STRENGTH,
    val isComparingOriginal: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val isLoading: Boolean = true,
    val isRendering: Boolean = false,
    val exportState: ExportState = ExportState.Idle,
    val showDiscardDialog: Boolean = false,
    val pendingNavigation: PendingEditorNavigation? = null,
    val savedNotice: String? = null,
    val errorMessage: String? = null,
) {
    val isExporting: Boolean
        get() = exportState is ExportState.Processing

    val hasUnsavedChanges: Boolean
        get() = editingState.hasChangesComparedTo(initialEditingState)

    val effectiveCaptureTimestampMs: Long
        get() = photoExifTimestampMs ?: mediaItem?.createdAtMs ?: System.currentTimeMillis()
}
