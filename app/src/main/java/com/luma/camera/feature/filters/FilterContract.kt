package com.luma.camera.feature.filters

import com.luma.camera.domain.model.FilterCategory
import com.luma.camera.domain.model.FilterPreset

/**
 * Registry contract for Milestone 2 OpenGL ES / GLSL filter presets.
 * Deliberately unpopulated in Milestone 1 (no fake filters).
 */
interface FilterCatalog {
    fun getPresets(): List<FilterPreset>
    fun getPresetsByCategory(category: FilterCategory): List<FilterPreset>
    fun getById(id: String): FilterPreset?
}
