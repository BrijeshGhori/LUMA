package com.luma.camera.feature.editor

import com.luma.camera.core.graphics.FilterLookResolver
import com.luma.camera.domain.model.EditingState
import com.luma.camera.domain.model.FilterCategory
import com.luma.camera.domain.model.FilterLookProfile
import com.luma.camera.feature.filters.LumaFilterPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditingStateTest {

    private val samplePreset = LumaFilterPreset(
        id = "portra_warm",
        displayName = "Portra Warm",
        category = FilterCategory.FILM,
        defaultIntensity = 0.9f,
        lookProfile = FilterLookProfile(
            exposure = 0.2f,
            contrast = 1.2f,
            saturation = 1.1f,
            temperature = 0.4f,
            grain = 0.08f,
            vignette = 0.2f,
            bloom = 0.3f,
            lightLeak = 0.25f,
        ),
    )

    @Test
    fun `initial editing state has no unsaved changes`() {
        val baseline = EditingState()
        val current = EditingState()
        assertFalse(current.hasChangesComparedTo(baseline))
        assertFalse(current.hasAnyVisualEffect())
    }

    @Test
    fun `single brightness edit marks dirty and restoring clears dirty`() {
        val baseline = EditingState()
        val edited = baseline.copy(brightness = 0.25f)
        assertTrue(edited.hasChangesComparedTo(baseline))
        assertTrue(edited.hasAnyVisualEffect())

        val restored = edited.copy(brightness = 0f)
        assertFalse(restored.hasChangesComparedTo(baseline))
    }

    @Test
    fun `float tolerance ignores slider rounding noise around baseline`() {
        val baseline = EditingState(exposure = 0.1f, temperature = -0.2f)
        val tinyDrift = baseline.copy(exposure = 0.10004f, temperature = -0.19995f)
        assertFalse(tinyDrift.hasChangesComparedTo(baseline))

        val realChange = baseline.copy(exposure = 0.105f)
        assertTrue(realChange.hasChangesComparedTo(baseline))
    }

    @Test
    fun `original preset ignores intensity difference for dirty detection`() {
        val baseline = EditingState(presetId = EditingState.ORIGINAL_PRESET_ID, intensity = 0f)
        val staleIntensity = EditingState(presetId = EditingState.ORIGINAL_PRESET_ID, intensity = 0.8f)
        assertFalse(staleIntensity.hasChangesComparedTo(baseline))
    }

    @Test
    fun `preset change marks dirty and switching back to original clears dirty`() {
        val baseline = EditingState()
        val withPreset = baseline.copy(presetId = "portra_warm", intensity = 0.9f)
        assertTrue(withPreset.hasChangesComparedTo(baseline))

        val reverted = withPreset.copy(presetId = EditingState.ORIGINAL_PRESET_ID, intensity = 0f)
        assertFalse(reverted.hasChangesComparedTo(baseline))
    }

    @Test
    fun `date stamp toggle marks dirty and toggling back clears dirty`() {
        val baseline = EditingState()
        val stamped = baseline.copy(dateStampEnabled = true)
        assertTrue(stamped.hasChangesComparedTo(baseline))
        assertTrue(stamped.hasAnyVisualEffect())

        val unstamped = stamped.copy(dateStampEnabled = false)
        assertFalse(unstamped.hasChangesComparedTo(baseline))
    }

    @Test
    fun `combined edits match roundtrip through FilterParameters`() {
        val state = EditingState(
            presetId = "portra_warm",
            intensity = 0.65f,
            exposure = 0.3f,
            brightness = -0.1f,
            contrast = 0.2f,
            highlights = -0.4f,
            shadows = 0.35f,
            fade = 0.12f,
            saturation = 0.25f,
            temperature = 0.4f,
            tint = -0.15f,
            sharpness = 0.3f,
            grain = 0.08f,
            vignette = 0.25f,
            bloom = 0.2f,
            halation = 0.15f,
            chromaticAberration = 0.1f,
            lightLeak = 0.3f,
            dust = 0.2f,
            scratches = 0.1f,
            lensDistortion = -0.05f,
            dateStampEnabled = true,
        )
        val roundTripped = EditingState.fromFilterParameters(state.toFilterParameters())
        assertFalse(roundTripped.hasChangesComparedTo(state))
    }

    @Test
    fun `FilterLookResolver applies manual overrides at full weight even when preset intensity is zero`() {
        val state = EditingState(
            presetId = "portra_warm",
            intensity = 0f,
            brightness = 0.3f,
            vignette = 0.4f,
            bloom = 0.25f,
            lightLeak = 0.35f,
        )
        val resolved = FilterLookResolver.resolve(samplePreset, state)
        assertEquals(0f, resolved.exposure, 1e-4f)
        assertEquals(0.3f, resolved.brightness, 1e-4f)
        assertEquals(0.4f, resolved.vignette, 1e-4f)
        assertEquals(0.25f, resolved.bloom, 1e-4f)
        assertEquals(0.35f, resolved.lightLeak, 1e-4f)
        assertTrue(FilterLookResolver.hasVisualEffect(resolved))
    }

    @Test
    fun `FilterLookResolver scales preset look by intensity and adds overrides`() {
        val state = EditingState(
            presetId = "portra_warm",
            intensity = 0.5f,
            exposure = 0.1f,
            contrast = 0.15f,
            grain = 0.05f,
        )
        val resolved = FilterLookResolver.resolve(samplePreset, state)
        // Preset exposure 0.2 * 0.5 + override 0.1 = 0.2
        assertEquals(0.2f, resolved.exposure, 1e-4f)
        // Preset contrast (1 + (1.2 - 1) * 0.5 = 1.1) + override 0.15 = 1.25
        assertEquals(1.25f, resolved.contrast, 1e-4f)
        // Preset grain 0.08 * 0.5 + override 0.05 = 0.09
        assertEquals(0.09f, resolved.grain, 1e-4f)
        // Preset lightLeak 0.25 * 0.5 = 0.125
        assertEquals(0.125f, resolved.lightLeak, 1e-4f)
    }

    @Test
    fun `FilterLookResolver preserves manual overrides when preset is null`() {
        val state = EditingState(
            presetId = "unknown_preset",
            intensity = 0.5f,
            temperature = 0.3f,
            tint = -0.2f,
            saturation = 0.4f,
        )
        val resolved = FilterLookResolver.resolve(null, state)
        assertEquals(0.3f, resolved.temperature, 1e-4f)
        assertEquals(-0.2f, resolved.tint, 1e-4f)
        assertEquals(1.4f, resolved.saturation, 1e-4f)
        assertTrue(FilterLookResolver.hasVisualEffect(resolved))
    }

    @Test
    fun `FilterLookResolver clamps combined values safely`() {
        val state = EditingState(
            presetId = "portra_warm",
            intensity = 1f,
            contrast = 1.0f,
            saturation = 1.5f,
            grain = 0.5f,
            vignette = 0.9f,
        )
        val resolved = FilterLookResolver.resolve(samplePreset, state)
        assertEquals(1.8f, resolved.contrast, 1e-4f)
        assertEquals(2.0f, resolved.saturation, 1e-4f)
        assertEquals(0.25f, resolved.grain, 1e-4f)
        assertEquals(0.75f, resolved.vignette, 1e-4f)
    }

    @Test
    fun `saved baseline clears unsaved changes while failed state preserves dirty flag`() {
        val edited = EditingState(brightness = 0.2f, grain = 0.06f)
        val beforeSave = EditorUiState(
            editingState = edited,
            initialEditingState = EditingState(),
            exportState = ExportState.Idle,
        )
        assertTrue(beforeSave.hasUnsavedChanges)

        val afterFailure = beforeSave.copy(exportState = ExportState.Failed("Disk full"))
        assertTrue(afterFailure.hasUnsavedChanges)

        val afterSuccess = beforeSave.copy(
            initialEditingState = edited,
            exportState = ExportState.Completed(
                mediaId = 42L,
                uriString = "content://media/42",
                displayName = "LUMA_EDIT_test.jpg",
                width = 4000,
                height = 3000,
            ),
        )
        assertFalse(afterSuccess.hasUnsavedChanges)
    }
}
