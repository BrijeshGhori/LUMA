package com.luma.camera.core.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AspectRatioCropMathTest {

    @Test
    fun `photo center crop produces exact 2_39_1 for landscape and portrait sources`() {
        val landscape = AspectRatioCropMath.computeCenterCropRect(4032, 3024, 2.39f)
        assertEquals(4032, landscape.width)
        assertEquals(1687, landscape.height)
        assertEquals(0, landscape.left)
        assertEquals((3024 - 1687) / 2, landscape.top)
        assertEquals(2.39f, landscape.width.toFloat() / landscape.height, 0.01f)

        val portrait = AspectRatioCropMath.computeCenterCropRect(3024, 4032, 2.39f)
        assertEquals(3024, portrait.width)
        assertEquals(1265, portrait.height)
        assertEquals(0, portrait.left)
        assertEquals((4032 - 1265) / 2, portrait.top)
        assertEquals(2.39f, portrait.width.toFloat() / portrait.height, 0.01f)
    }

    @Test
    fun `video output dimensions are always even and match 2_39_1`() {
        val fhdLandscape = AspectRatioCropMath.computeVideoOutputDimensions(1920, 1080)
        assertEquals(1920, fhdLandscape.width)
        assertEquals(804, fhdLandscape.height)
        assertTrue(fhdLandscape.width % 2 == 0 && fhdLandscape.height % 2 == 0)
        assertEquals(2.39f, fhdLandscape.width.toFloat() / fhdLandscape.height, 0.01f)

        val fhdPortrait = AspectRatioCropMath.computeVideoOutputDimensions(1080, 1920)
        assertEquals(1080, fhdPortrait.width)
        assertEquals(452, fhdPortrait.height)
        assertTrue(fhdPortrait.width % 2 == 0 && fhdPortrait.height % 2 == 0)
        assertEquals(2.39f, fhdPortrait.width.toFloat() / fhdPortrait.height, 0.01f)

        val uhdLandscape = AspectRatioCropMath.computeVideoOutputDimensions(3840, 2160)
        assertEquals(3840, uhdLandscape.width)
        assertEquals(1608, uhdLandscape.height)
        assertTrue(uhdLandscape.width % 2 == 0 && uhdLandscape.height % 2 == 0)
        assertEquals(2.39f, uhdLandscape.width.toFloat() / uhdLandscape.height, 0.01f)
    }

    @Test
    fun `UV crop scale crops vertically on 16_9 and horizontally on ultra-wide sources`() {
        val from16x9 = AspectRatioCropMath.computeUvCropScale(1920, 1080, 2.39f)
        assertEquals(1f, from16x9.scaleX, 1e-4f)
        assertEquals((16f / 9f) / 2.39f, from16x9.scaleY, 1e-4f)

        val fromUltra = AspectRatioCropMath.computeUvCropScale(3000, 1000, 2.39f)
        assertEquals(2.39f / 3f, fromUltra.scaleX, 1e-4f)
        assertEquals(1f, fromUltra.scaleY, 1e-4f)
    }
}
