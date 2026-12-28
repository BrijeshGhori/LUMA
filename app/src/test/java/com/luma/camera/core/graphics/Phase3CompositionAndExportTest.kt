package com.luma.camera.core.graphics

import com.luma.camera.domain.model.CompositionState
import com.luma.camera.domain.model.CropAspectPreset
import com.luma.camera.domain.model.CropRect
import com.luma.camera.domain.model.EditingState
import com.luma.camera.domain.model.ExportFormat
import com.luma.camera.domain.model.FrameConfig
import com.luma.camera.domain.model.FrameStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class Phase3CompositionAndExportTest {

    @Test
    fun straightenScaleAlwaysCoversOriginalFrameCorners() {
        assertEquals(1f, CompositionRenderer.computeStraightenScale(4000, 3000, 0f), 1e-4f)
        for ((w, h) in listOf(4000 to 3000, 3000 to 4000, 2000 to 2000)) {
            for (angle in listOf(-45f, -15f, -7.5f, 7.5f, 15f, 45f)) {
                val scale = CompositionRenderer.computeStraightenScale(w, h, angle)
                val rad = Math.toRadians(angle.toDouble())
                val c = kotlin.math.abs(cos(rad)).toFloat()
                val s = kotlin.math.abs(sin(rad)).toFloat()
                assertTrue("Scale too small to cover width for ${w}x$h @ $angle°", scale * w >= w * c + h * s - 1f)
                assertTrue("Scale too small to cover height for ${w}x$h @ $angle°", scale * h >= w * s + h * c - 1f)
            }
        }
    }

    @Test
    fun aspectCropCentersAndMatchesTargetRatioExactly() {
        val w = 4000
        val h = 3000
        for (preset in listOf(
            CropAspectPreset.R_1_1,
            CropAspectPreset.R_4_3,
            CropAspectPreset.R_3_2,
            CropAspectPreset.R_4_5,
            CropAspectPreset.R_16_9,
            CropAspectPreset.R_2_39_1,
        )) {
            val targetRatio = preset.widthOverHeight!!
            val crop = CompositionRenderer.computeAspectCrop(w, h, targetRatio)
            val croppedW = crop.widthFraction * w
            val croppedH = crop.heightFraction * h
            assertEquals("Aspect mismatch for ${preset.label}", targetRatio, croppedW / croppedH, 0.02f)
            assertTrue(crop.left >= 0f && crop.top >= 0f && crop.right <= 1f && crop.bottom <= 1f)
            assertEquals(crop.left, 1f - crop.right, 1e-4f)
            assertEquals(crop.top, 1f - crop.bottom, 1e-4f)
        }
    }

    @Test
    fun resizedDimensionsPreserveAspectRatioAndNeverUpscale() {
        assertEquals(4000 to 3000, CompositionRenderer.computeResizedDimensions(4000, 3000, 0))
        assertEquals(1200 to 900, CompositionRenderer.computeResizedDimensions(1200, 900, 2048))
        assertEquals(2048 to 1536, CompositionRenderer.computeResizedDimensions(4000, 3000, 2048))
        assertEquals(810 to 1080, CompositionRenderer.computeResizedDimensions(3000, 4000, 1080))
    }

    @Test
    fun editingStateTracksCompositionAndFrameAsDirtyChanges() {
        val base = EditingState()
        assertFalse(base.hasAnyVisualEffect())
        assertTrue(base.composition.isNeutral())
        assertFalse(base.frame.isEnabled)

        val cropped = base.copy(composition = CompositionState(crop = CropRect(0.1f, 0.1f, 0.9f, 0.9f)))
        assertTrue(cropped.hasChangesComparedTo(base))
        assertTrue(cropped.hasAnyVisualEffect())

        val rotated = base.copy(composition = CompositionState(rotationQuarterTurns = 4))
        assertTrue("Full 360° turn should be neutral", rotated.composition.isNeutral())
        assertFalse(rotated.hasChangesComparedTo(base))

        val framed = base.copy(frame = FrameConfig(style = FrameStyle.POLAROID))
        assertTrue(framed.hasChangesComparedTo(base))
        assertTrue(framed.hasAnyVisualEffect())
    }

    @Test
    fun exportFormatsExposeValidMimeTypesAndExtensions() {
        assertEquals("image/jpeg", ExportFormat.JPEG.mimeType)
        assertEquals("jpg", ExportFormat.JPEG.extension)
        assertEquals("image/png", ExportFormat.PNG.mimeType)
        assertEquals("png", ExportFormat.PNG.extension)
        assertEquals("image/webp", ExportFormat.WEBP.mimeType)
        assertEquals("webp", ExportFormat.WEBP.extension)
    }
}
