package com.luma.camera.core.graphics

import com.luma.camera.domain.model.CompositionState
import com.luma.camera.domain.model.EditingState
import com.luma.camera.domain.model.FrameAuthenticity
import com.luma.camera.domain.model.FrameCaptionPosition
import com.luma.camera.domain.model.FrameCategory
import com.luma.camera.domain.model.FrameStyle
import com.luma.camera.domain.model.FrameTexture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase3FrameStudioTest {

    @Test
    fun allOriginalAndNewFrameStylesExistAcrossAllSixFamilies() {
        // 7 existing + 7 classic + 8 film + 7 cinema + 2 digital + 8 vintage + 8 creative = 47
        assertEquals(47, FrameStyle.entries.size)
        val existing = listOf(
            FrameStyle.NONE,
            FrameStyle.MINIMAL_WHITE,
            FrameStyle.MINIMAL_BLACK,
            FrameStyle.POLAROID,
            FrameStyle.CONTACT_SHEET,
            FrameStyle.CINEMA_MATTE,
            FrameStyle.WARM_CREAM,
        )
        for (s in existing) {
            assertTrue(s in FrameStyle.entries)
        }
        for (cat in FrameCategory.entries.filter { it != FrameCategory.ALL }) {
            val count = FrameStyle.entries.count { it != FrameStyle.NONE && it.category == cat }
            assertTrue("Category $cat must have frames", count >= 2)
        }
        for (style in FrameStyle.entries) {
            assertTrue("Every frame needs an aspect ratio label", style.aspectLabel.isNotBlank())
            assertTrue("Every frame needs an authenticity classification", style.authenticity in FrameAuthenticity.entries)
        }
    }

    @Test
    fun physicalFilmProportionsMatchDocumentedSpecifications() {
        // SX-70 / 600 Instant: bottom chin = 23.5mm / 4.5mm = 5.22x side border
        val instant = FrameStyle.INSTANT_CLASSIC.toDefaultConfig()
        val mInstant = FrameRenderer.computeFrameMetrics(2000, 2000, instant)
        val ratio = mInstant.padBottom.toFloat() / mInstant.padLeft.toFloat()
        assertEquals(5.22f, ratio, 0.08f)

        // ISO 1007 35mm film strip: 5.5mm rails on 24mm gate short edge = 0.229
        val strip = FrameStyle.CONTACT_SHEET.toDefaultConfig()
        val mStripLand = FrameRenderer.computeFrameMetrics(3600, 2400, strip)
        assertEquals(0.229f, mStripLand.padTop.toFloat() / 2400f, 0.01f)
        assertTrue("Landscape 35mm strip places rails on top/bottom", mStripLand.padTop > mStripLand.padLeft)

        val mStripPort = FrameRenderer.computeFrameMetrics(2400, 3600, strip)
        assertTrue("Portrait 35mm strip places rails on left/right", mStripPort.padLeft > mStripPort.padTop)

        // ISO 732 Medium Format 120: slim rebate (~0.049-0.052) with no sprocket rails
        val mf120 = FrameStyle.MEDIUM_FORMAT_120.toDefaultConfig()
        val m120 = FrameRenderer.computeFrameMetrics(3000, 3000, mf120)
        assertTrue(m120.padTop.toFloat() / 3000f < 0.08f)
    }

    @Test
    fun everyFrameStyleComputesValidUnstretchedMetricsForPortraitLandscapeAndSquare() {
        val dims = listOf(4000 to 3000, 3000 to 4000, 3000 to 3000)
        for (style in FrameStyle.entries) {
            val cfg = style.toDefaultConfig()
            for ((w, h) in dims) {
                val m = FrameRenderer.computeFrameMetrics(w, h, cfg)
                assertEquals("Source width must never stretch for $style", w, m.srcWidth)
                assertEquals("Source height must never stretch for $style", h, m.srcHeight)
                if (style == FrameStyle.NONE) {
                    assertEquals(w, m.outWidth)
                    assertEquals(h, m.outHeight)
                } else {
                    assertTrue("Output width must exceed source for $style", m.outWidth >= w)
                    assertTrue("Output height must exceed source for $style", m.outHeight >= h)
                    assertEquals(w + m.padLeft + m.padRight, m.outWidth)
                    assertEquals(h + m.padTop + m.padBottom, m.outHeight)
                }
            }
        }
    }

    @Test
    fun thicknessPaddingInnerOuterBordersAndRefinementFieldsAreDirtyTracked() {
        val base = EditingState(frame = FrameStyle.GALLERY_FRAME.toDefaultConfig())
        assertFalse(base.hasChangesComparedTo(base.copy()))
        assertTrue(base.copy(frame = base.frame.copy(paperTone = 0.5f)).hasChangesComparedTo(base))
        assertTrue(base.copy(frame = base.frame.copy(intensity = 0.7f)).hasChangesComparedTo(base))
        assertTrue(base.copy(frame = base.frame.copy(rotationDegrees = 4f)).hasChangesComparedTo(base))
        assertTrue(base.copy(frame = base.frame.copy(paddingFraction = 0.05f)).hasChangesComparedTo(base))
        assertTrue(base.copy(frame = base.frame.copy(innerBorderFraction = 0.01f)).hasChangesComparedTo(base))
        assertTrue(base.copy(frame = base.frame.copy(outerBorderFraction = 0.025f)).hasChangesComparedTo(base))
        assertTrue(base.copy(frame = base.frame.copy(texture = FrameTexture.MARBLE)).hasChangesComparedTo(base))
        assertTrue(base.copy(frame = base.frame.copy(captionPosition = FrameCaptionPosition.TOP_CENTER)).hasChangesComparedTo(base))

        // Zero intensity disables frame cleanly
        assertFalse(base.frame.copy(intensity = 0f).isEnabled)

        // Standalone rounded corners vs inside frame
        val cornerOnly = EditingState(composition = CompositionState(cornerRadiusFraction = 0.06f))
        assertTrue(cornerOnly.composition.cornerRadiusFraction > 0f && !cornerOnly.frame.isEnabled)
    }

    @Test
    fun captionPlacementAddsSpaceOnTopOrBottomWithoutClipping() {
        val bot = FrameStyle.MINIMAL_WHITE.toDefaultConfig().copy(
            showExifCaption = true,
            captionPosition = FrameCaptionPosition.BOTTOM_CENTER,
        )
        val top = bot.copy(captionPosition = FrameCaptionPosition.TOP_CENTER)
        val mBot = FrameRenderer.computeFrameMetrics(2000, 1500, bot)
        val mTop = FrameRenderer.computeFrameMetrics(2000, 1500, top)
        assertTrue(mBot.padBottom > mBot.padTop)
        assertTrue(mTop.padTop > mTop.padBottom)
        assertEquals(mBot.outHeight, mTop.outHeight)
    }
}
