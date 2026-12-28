package com.luma.camera.feature.editor

import com.luma.camera.domain.model.FilmLabSearch
import com.luma.camera.domain.model.FilterCategory
import com.luma.camera.domain.model.FilterFamily
import com.luma.camera.domain.model.FilterLookProfile
import com.luma.camera.domain.model.MediaItem
import com.luma.camera.domain.model.MediaType
import com.luma.camera.domain.model.NamedHistoryStack
import com.luma.camera.domain.model.UserLook
import com.luma.camera.feature.filters.LumaFilterCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase2ProjectsAndHistoryTest {

    @Test
    fun namedHistoryStackSupportsUndoRedoJumpAndBranchTruncation() {
        val stack = NamedHistoryStack<String>(maxEntries = 4)
        stack.reset("base", "Original", 100L)
        assertFalse(stack.canUndo)
        assertFalse(stack.canRedo)
        assertEquals(0, stack.activeIndex)

        stack.push("Filter: Portra Warm", "portra", 200L)
        stack.push("Exposure", "exp", 300L)
        stack.push("Curves", "curves", 400L)
        assertEquals(4, stack.entries.size)
        assertEquals(3, stack.activeIndex)
        assertTrue(stack.canUndo)
        assertFalse(stack.canRedo)

        assertEquals("exp", stack.undo())
        assertEquals(2, stack.activeIndex)
        assertTrue(stack.canRedo)

        // Branch edit drops redo tail ("Curves")
        stack.push("HSL Mixer", "hsl", 500L)
        assertEquals(4, stack.entries.size)
        assertEquals("HSL Mixer", stack.current?.label)
        assertNull(stack.redo())

        // Jump straight to Original (index 0)
        assertEquals("base", stack.jumpTo(0))
        assertEquals(0, stack.activeIndex)
        assertTrue(stack.canRedo)

        // Pushing beyond capacity evicts oldest entry
        stack.jumpTo(3)
        stack.push("Grain", "grain", 600L)
        assertEquals(4, stack.entries.size)
        assertEquals("Filter: Portra Warm", stack.entries.first().label)
        assertEquals("Grain", stack.entries.last().label)
    }

    @Test
    fun userLookConvertsToUnifiedFilterPresetWithAccurateCompatibility() {
        val look = UserLook(
            id = "${UserLook.ID_PREFIX}42",
            name = "Evening Amber",
            family = FilterFamily.TUNGSTEN_CINEMA,
            description = "Warm sodium streetlights",
            tags = listOf("night", "amber", "street"),
            basePresetId = "cine_film",
            lookProfile = FilterLookProfile(temperature = 0.25f, halation = 0.2f, dust = 0.15f),
            defaultIntensity = 0.9f,
        )
        val preset = look.toFilterPreset()
        assertEquals(look.id, preset.id)
        assertEquals("Evening Amber", preset.displayName)
        assertEquals(FilterCategory.CUSTOM, preset.category)
        assertEquals(FilterFamily.TUNGSTEN_CINEMA, preset.family)
        assertEquals(0.9f, preset.defaultIntensity, 1e-4f)
        assertTrue(preset.compatibility.liveGradeSupported)
        assertTrue(preset.compatibility.hasApproximations)
        assertTrue("Dust" in preset.compatibility.approximatedInLive)
    }

    @Test
    fun filmLabSearchMatchesNameFamilyDescriptionTagsAndAlwaysKeepsOriginal() {
        val catalog = LumaFilterCatalog()
        val original = catalog.getById("original")!!
        val userLook = UserLook(
            id = "${UserLook.ID_PREFIX}99",
            name = "Monsoon Blue",
            family = FilterFamily.SLIDE_TRANSPARENCY,
            description = "Cool overcast foliage",
            tags = listOf("rain", "moody"),
            lookProfile = FilterLookProfile(temperature = -0.2f),
        )
        val tagMap = mapOf(userLook.id to userLook.tags)
        val preset = userLook.toFilterPreset()

        // Original always visible during search
        assertTrue(FilmLabSearch.matches(original, "zzznomatch", tagMap))
        // Matches name
        assertTrue(FilmLabSearch.matches(preset, "monsoon", tagMap))
        // Matches family
        assertTrue(FilmLabSearch.matches(preset, "slide", tagMap))
        // Matches description
        assertTrue(FilmLabSearch.matches(preset, "foliage", tagMap))
        // Matches tag
        assertTrue(FilmLabSearch.matches(preset, "rain", tagMap))
        // Rejects unrelated query
        assertFalse(FilmLabSearch.matches(preset, "sepia", tagMap))
    }

    @Test
    fun mediaItemLinksDerivativeCopiesViaParentMediaId() {
        val original = MediaItem(
            id = 10L,
            uriString = "content://media/10",
            displayName = "LUMA_10.jpg",
            mimeType = "image/jpeg",
            type = MediaType.PHOTO,
            width = 4000,
            height = 3000,
            createdAtMs = 1000L,
            lensFacing = com.luma.camera.domain.model.LensFacing.BACK,
        )
        val editedCopy = original.copy(
            id = 11L,
            uriString = "content://media/11",
            displayName = "LUMA_10_EDITED.jpg",
            parentMediaId = original.id,
            lastEditedAtMs = 2000L,
        )
        assertNull(original.parentMediaId)
        assertNotNull(editedCopy.parentMediaId)
        assertEquals(10L, editedCopy.parentMediaId)
    }
}
