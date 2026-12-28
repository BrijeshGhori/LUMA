package com.luma.camera.core.graphics

import com.luma.camera.domain.model.EditingState
import com.luma.camera.domain.model.RetouchPoint
import com.luma.camera.domain.model.RetouchState
import com.luma.camera.domain.model.RetouchStroke
import com.luma.camera.domain.model.RetouchTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class Phase5RetouchTest {

    @Test
    fun neutralRetouchReportsCleanState() {
        val base = EditingState()
        assertTrue(RetouchState.NEUTRAL.isNeutral())
        assertFalse(base.hasManualOverrides())
        assertFalse(base.hasChangesComparedTo(EditingState()))
    }

    @Test
    fun addingStrokeMarksEditingStateDirtyAndNonNeutral() {
        val base = EditingState()
        val stroke = RetouchStroke(
            id = "s1",
            tool = RetouchTool.REMOVE,
            points = listOf(RetouchPoint(0.2f, 0.3f), RetouchPoint(0.4f, 0.5f)),
        )
        val edited = base.copy(retouch = RetouchState(listOf(stroke)))
        assertFalse(edited.retouch.isNeutral())
        assertTrue(edited.hasChangesComparedTo(base))
        assertTrue(edited.hasManualOverrides())
        assertFalse(edited.retouch.approxEquals(RetouchState.NEUTRAL))
        assertTrue(edited.retouch.approxEquals(RetouchState(listOf(stroke.copy()))))
    }

    @Test
    fun clampingEnforcesBoundsOnPointsAndStrokes() {
        val clamped = RetouchStroke(
            id = "clamp1",
            tool = RetouchTool.BLUR,
            brushSize = 0.50f,
            strength = -1.0f,
            points = listOf(RetouchPoint(-0.2f, 1.4f)),
        ).clamped()
        assertEquals(RetouchStroke.MAX_BRUSH_SIZE, clamped.brushSize, 1e-5f)
        assertEquals(RetouchStroke.MIN_STRENGTH, clamped.strength, 1e-5f)
        assertEquals(0f, clamped.points[0].x, 1e-5f)
        assertEquals(1f, clamped.points[0].y, 1e-5f)
    }

    @Test
    fun simplifyStrokeRemovesJitterAndCapsLength() {
        assertTrue(RetouchProcessor.simplifyStroke(emptyList()).isEmpty())
        val single = listOf(RetouchPoint(0.5f, 0.5f))
        assertEquals(1, RetouchProcessor.simplifyStroke(single).size)

        val jittery = listOf(
            RetouchPoint(0.10f, 0.10f),
            RetouchPoint(0.101f, 0.101f),
            RetouchPoint(0.102f, 0.100f),
            RetouchPoint(0.30f, 0.30f),
            RetouchPoint(0.301f, 0.302f),
            RetouchPoint(0.60f, 0.60f),
        )
        val simplified = RetouchProcessor.simplifyStroke(jittery, minSpacing = 0.01f)
        assertEquals(3, simplified.size)
        assertEquals(0.10f, simplified.first().x, 1e-5f)
        assertEquals(0.60f, simplified.last().x, 1e-5f)

        val dense = List(300) { i -> RetouchPoint(i / 299f, 0.5f) }
        val capped = RetouchProcessor.simplifyStroke(dense, minSpacing = 0.001f, maxPoints = 50)
        assertEquals(50, capped.size)
        assertEquals(0f, capped.first().x, 1e-5f)
        assertEquals(1f, capped.last().x, 1e-5f)
    }

    @Test
    fun hitTestStrokeMatchesSegmentAndMissesFarPoint() {
        val stroke = RetouchStroke(
            id = "h1",
            tool = RetouchTool.PIXELATE,
            brushSize = 0.04f,
            points = listOf(RetouchPoint(0.2f, 0.5f), RetouchPoint(0.8f, 0.5f)),
        )
        assertTrue(RetouchProcessor.hitTestStroke(stroke, 0.5f, 0.52f))
        assertTrue(RetouchProcessor.hitTestStroke(stroke, 0.2f, 0.5f))
        assertFalse(RetouchProcessor.hitTestStroke(stroke, 0.5f, 0.85f))

        val dot = stroke.copy(points = listOf(RetouchPoint(0.3f, 0.3f)))
        assertTrue(RetouchProcessor.hitTestStroke(dot, 0.32f, 0.31f))
        assertFalse(RetouchProcessor.hitTestStroke(dot, 0.7f, 0.7f))
    }

    @Test
    fun inpaintPixelsRemovesForeignObjectAndPreservesUnmaskedPixels() {
        val w = 24
        val h = 24
        val sky = 0xFF5090D8.toInt() // RGB(80, 144, 216)
        val redSpot = 0xFFFF1010.toInt()
        val src = IntArray(w * h) { sky }
        val mask = BooleanArray(w * h)

        for (y in 9..14) {
            for (x in 9..14) {
                src[y * w + x] = redSpot
                mask[y * w + x] = true
            }
        }

        val healed = RetouchProcessor.inpaintPixels(
            srcArgb = src,
            mask = mask,
            width = w,
            height = h,
            textureStrength = 0f,
            iterations = 32,
        )

        // Every unmasked pixel must remain identical bit-for-bit.
        for (i in src.indices) {
            if (!mask[i]) {
                assertEquals("Unmasked pixel $i changed", src[i], healed[i])
            }
        }

        // Center of removed red object must converge cleanly to sky color.
        val center = healed[12 * w + 12]
        val r = (center ushr 16) and 0xFF
        val g = (center ushr 8) and 0xFF
        val b = center and 0xFF
        assertTrue("Expected red channel near 80, got $r", abs(r - 80) <= 6)
        assertTrue("Expected green channel near 144, got $g", abs(g - 144) <= 6)
        assertTrue("Expected blue channel near 216, got $b", abs(b - 216) <= 6)
    }

    @Test
    fun inpaintPixelsHandlesEmptyAndFullMasksSafely() {
        val src = IntArray(16) { 0xFF224466.toInt() }
        val emptyOut = RetouchProcessor.inpaintPixels(src, BooleanArray(16) { false }, 4, 4)
        val fullOut = RetouchProcessor.inpaintPixels(src, BooleanArray(16) { true }, 4, 4)
        for (i in src.indices) {
            assertEquals(src[i], emptyOut[i])
            assertEquals(src[i], fullOut[i])
        }
    }
}
