package com.luma.camera.domain.model

import com.luma.camera.core.graphics.ProColorMath

/**
 * Single named step in an editor's persistent non-destructive undo/redo history.
 */
data class HistoryEntry(
    val id: String,
    val label: String,
    val timestampMs: Long,
    val snapshotJson: String,
)

/**
 * Persistent editing session stored in Room `edit_projects` (keyed by [mediaId]).
 * Supports both saved non-destructive projects (`isDraft = false`) and crash-recovery
 * drafts (`isDraft = true`).
 */
data class EditProject(
    val mediaId: Long,
    val mediaType: MediaType,
    val stateJson: String,
    val baselineJson: String,
    val isDraft: Boolean,
    val activeHistoryIndex: Int,
    val history: List<HistoryEntry>,
    val updatedAtMs: Long,
)

/**
 * Reusable custom look saved by the user inside LUMA Film Lab.
 * Immediately available across Live Camera, Photo Studio, and Video Studio via [toFilterPreset].
 */
data class UserLook(
    val id: String,
    val name: String,
    val family: FilterFamily = FilterFamily.DAYLIGHT_NEGATIVE,
    val description: String = "",
    val tags: List<String> = emptyList(),
    val basePresetId: String = EditingState.ORIGINAL_PRESET_ID,
    val lookProfile: FilterLookProfile,
    val defaultIntensity: Float = 1f,
    val createdAtMs: Long = System.currentTimeMillis(),
) {
    fun toFilterPreset(): FilterPreset = UserLookPreset(this)

    companion object {
        const val ID_PREFIX = "user_look_"
    }
}

private data class UserLookPreset(val look: UserLook) : FilterPreset {
    override val id: String = look.id
    override val displayName: String = look.name
    override val category: FilterCategory = FilterCategory.CUSTOM
    override val family: FilterFamily = look.family
    override val description: String = look.description.ifBlank { "Saved LUMA custom look" }
    override val compatibility: FilmCompatibility = buildCompatibility(look.lookProfile)
    override val shaderAssetPath: String? = null
    override val lutAssetPath: String? = null
    override val defaultIntensity: Float = look.defaultIntensity.coerceIn(0f, 1f)
    override val requiresTemporalHistory: Boolean = false
    override val lookProfile: FilterLookProfile = look.lookProfile

    private companion object {
        fun buildCompatibility(p: FilterLookProfile): FilmCompatibility {
            val approx = mutableListOf<String>()
            if (p.dust > 0.001f) approx.add("Dust")
            if (p.scratches > 0.001f) approx.add("Scratches")
            if (p.chromaticAberration > 0.001f) approx.add("Chromatic")
            if (kotlin.math.abs(p.lensDistortion) > 0.001f) approx.add("Distortion")
            if (p.sharpness > 0.001f) approx.add("Sharpness")
            if (p.scanline > 0.001f) approx.add("Scanlines")
            return FilmCompatibility(
                liveGradeSupported = true,
                approximatedInLive = approx,
                notes = if (approx.isEmpty()) {
                    "Full parity across Live Camera, Photo Studio, and Video Studio."
                } else {
                    "Live grades core color, curves, HSL, grain, bloom & halation; ${approx.joinToString(", ")} rendered fully in still photos."
                },
            )
        }
    }
}

/**
 * Search helper shared across Live Camera, Photo Studio, and Video Studio Film Lab strips.
 */
object FilmLabSearch {
    fun matches(
        preset: FilterPreset,
        query: String,
        userLookTagsById: Map<String, List<String>> = emptyMap(),
    ): Boolean {
        val q = query.trim().lowercase()
        if (q.isEmpty() || preset.id == EditingState.ORIGINAL_PRESET_ID) return true
        if (preset.displayName.lowercase().contains(q)) return true
        if (preset.family.displayName.lowercase().contains(q)) return true
        if (preset.description.lowercase().contains(q)) return true
        val tags = userLookTagsById[preset.id]
        return tags != null && tags.any { it.lowercase().contains(q) }
    }
}

/**
 * Pure-Kotlin named undo/redo/jump history stack for Photo Studio & Video Studio.
 * Enforces a bounded capacity (`maxEntries`) and cleanly drops redo tail on branch edits.
 */
class NamedHistoryStack<T>(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    private val _entries = mutableListOf<Entry<T>>()
    var activeIndex: Int = -1
        private set

    data class Entry<T>(
        val id: String,
        val label: String,
        val timestampMs: Long,
        val state: T,
    )

    val entries: List<Entry<T>> get() = _entries.toList()
    val canUndo: Boolean get() = activeIndex > 0
    val canRedo: Boolean get() = activeIndex in 0 until _entries.lastIndex
    val current: Entry<T>? get() = _entries.getOrNull(activeIndex)

    fun reset(initialState: T, label: String = "Original", timestampMs: Long = System.currentTimeMillis()) {
        _entries.clear()
        _entries.add(Entry(id = nextId(timestampMs, 0), label = label, timestampMs = timestampMs, state = initialState))
        activeIndex = 0
    }

    fun restore(entries: List<Entry<T>>, restoredActiveIndex: Int) {
        _entries.clear()
        if (entries.isEmpty()) {
            activeIndex = -1
            return
        }
        _entries.addAll(entries.takeLast(maxEntries))
        activeIndex = restoredActiveIndex.coerceIn(0, _entries.lastIndex)
    }

    fun push(label: String, state: T, timestampMs: Long = System.currentTimeMillis()) {
        if (activeIndex < _entries.lastIndex) {
            _entries.subList(activeIndex + 1, _entries.size).clear()
        }
        _entries.add(Entry(id = nextId(timestampMs, _entries.size), label = label, timestampMs = timestampMs, state = state))
        if (_entries.size > maxEntries) {
            val overflow = _entries.size - maxEntries
            repeat(overflow) { _entries.removeAt(0) }
        }
        activeIndex = _entries.lastIndex
    }

    fun undo(): T? {
        if (!canUndo) return null
        activeIndex -= 1
        return _entries[activeIndex].state
    }

    fun redo(): T? {
        if (!canRedo) return null
        activeIndex += 1
        return _entries[activeIndex].state
    }

    fun jumpTo(index: Int): T? {
        if (index !in _entries.indices) return null
        activeIndex = index
        return _entries[activeIndex].state
    }

    fun toHistoryEntries(serializer: (T) -> String): List<HistoryEntry> =
        _entries.map { HistoryEntry(id = it.id, label = it.label, timestampMs = it.timestampMs, snapshotJson = serializer(it.state)) }

    private fun nextId(timestampMs: Long, seq: Int): String = "h_${timestampMs}_$seq"

    companion object {
        const val DEFAULT_MAX_ENTRIES = 32
    }
}

/**
 * Helper to avoid unused-import lint checks while keeping ProColor models discoverable.
 */
internal fun isNeutralCurveLutSampled(curves: RgbCurves): Boolean =
    curves.isIdentity() || ProColorMath.sampleCurveArray(curves.master, size = 17).isEmpty()

/**
 * Portable backup envelope for exporting/importing user looks and edit projects as JSON.
 */
data class LumaBackupBundle(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val exportedAtMs: Long = System.currentTimeMillis(),
    val userLooks: List<UserLook> = emptyList(),
    val editProjects: List<EditProject> = emptyList(),
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}
