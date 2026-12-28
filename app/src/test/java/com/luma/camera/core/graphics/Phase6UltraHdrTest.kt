package com.luma.camera.core.graphics

import com.luma.camera.domain.model.ExportFormat
import com.luma.camera.domain.model.UltraHdrExportMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase6UltraHdrTest {

    @Test
    fun exposureAdjustedBoostPreservesBaseWhenNeutral() {
        assertEquals(4.0f, UltraHdrSupport.computeExposureAdjustedBoost(4.0f, 0f, 0f), 1e-4f)
        assertEquals(1.0f, UltraHdrSupport.computeExposureAdjustedBoost(0.5f, 0f, 0f), 1e-4f)
        assertEquals(16.0f, UltraHdrSupport.computeExposureAdjustedBoost(32.0f, 0f, 0f), 1e-4f)
    }

    @Test
    fun exposureAdjustedBoostScalesHeadroomMonotonicallyAndClamps() {
        val base = 4.0f
        val brighter = UltraHdrSupport.computeExposureAdjustedBoost(base, exposureDelta = 0.6f, highlightsDelta = 0.2f)
        val darker = UltraHdrSupport.computeExposureAdjustedBoost(base, exposureDelta = -0.6f, highlightsDelta = -0.2f)
        assertTrue("Expected brighter boost > base ($brighter)", brighter > base)
        assertTrue("Expected darker boost < base ($darker)", darker < base)
        assertEquals(1.0f, UltraHdrSupport.computeExposureAdjustedBoost(1.1f, -1f, -1f), 1e-4f)
        assertEquals(16.0f, UltraHdrSupport.computeExposureAdjustedBoost(12.0f, 1f, 1f), 1e-4f)
    }

    @Test
    fun shouldPreserveGainmapEnforcesAllEligibilityConstraints() {
        assertTrue(
            UltraHdrSupport.shouldPreserveGainmap(
                sdkInt = 34,
                hasSourceGainmap = true,
                format = ExportFormat.JPEG,
                preserveUltraHdr = true,
                preserveAlpha = false,
                hasFrame = false,
            ),
        )
        assertFalse(
            "API < 34 must disable Ultra HDR",
            UltraHdrSupport.shouldPreserveGainmap(33, true, ExportFormat.JPEG, true, false, false),
        )
        assertFalse(
            "SDR source must not claim Ultra HDR",
            UltraHdrSupport.shouldPreserveGainmap(34, false, ExportFormat.JPEG, true, false, false),
        )
        assertFalse(
            "User toggle off must export SDR",
            UltraHdrSupport.shouldPreserveGainmap(34, true, ExportFormat.JPEG, false, false, false),
        )
        assertFalse(
            "PNG cannot embed Ultra HDR JPEG gain map",
            UltraHdrSupport.shouldPreserveGainmap(34, true, ExportFormat.PNG, true, false, false),
        )
        assertFalse(
            "WEBP cannot embed Ultra HDR JPEG gain map",
            UltraHdrSupport.shouldPreserveGainmap(34, true, ExportFormat.WEBP, true, false, false),
        )
        assertFalse(
            "Alpha corners disable Ultra HDR",
            UltraHdrSupport.shouldPreserveGainmap(34, true, ExportFormat.JPEG, true, true, false),
        )
        assertFalse(
            "Frame border disables unframed Ultra HDR map",
            UltraHdrSupport.shouldPreserveGainmap(34, true, ExportFormat.JPEG, true, false, true),
        )
    }

    @Test
    fun computeGainmapScaleDimensionsPreservesAspectRatio() {
        // Classic half-resolution Ultra HDR gain map (2000x1500 on 4000x3000 base) resized to 2048x1536
        val (tw, th) = UltraHdrSupport.computeGainmapScaleDimensions(
            baseWidth = 4000,
            baseHeight = 3000,
            gainmapWidth = 2000,
            gainmapHeight = 1500,
            targetBaseWidth = 2048,
            targetBaseHeight = 1536,
        )
        assertEquals(1024, tw)
        assertEquals(768, th)

        // Full-res gain map matches target base dimensions
        val (fw, fh) = UltraHdrSupport.computeGainmapScaleDimensions(1000, 1000, 1000, 1000, 1080, 1080)
        assertEquals(1080, fw)
        assertEquals(1080, fh)

        // Zero source dimensions fall back safely to target base dimensions
        val (sw, sh) = UltraHdrSupport.computeGainmapScaleDimensions(0, 0, 0, 0, 800, 600)
        assertEquals(800, sw)
        assertEquals(600, sh)
    }

    @Test
    fun resolveExportActionDistinguishesAutoLiftAndSdrOnly() {
        assertEquals(
            UltraHdrExportAction.PRESERVE_SOURCE,
            UltraHdrSupport.resolveExportAction(34, true, UltraHdrExportMode.AUTO, ExportFormat.JPEG, false, false),
        )
        assertEquals(
            UltraHdrExportAction.NONE,
            UltraHdrSupport.resolveExportAction(34, false, UltraHdrExportMode.AUTO, ExportFormat.JPEG, false, false),
        )
        assertEquals(
            UltraHdrExportAction.SYNTHESIZE_LIFT,
            UltraHdrSupport.resolveExportAction(34, false, UltraHdrExportMode.HDR_LIFT, ExportFormat.JPEG, false, false),
        )
        assertEquals(
            UltraHdrExportAction.SYNTHESIZE_LIFT,
            UltraHdrSupport.resolveExportAction(36, true, UltraHdrExportMode.HDR_LIFT, ExportFormat.JPEG, false, false),
        )
        assertEquals(
            UltraHdrExportAction.NONE,
            UltraHdrSupport.resolveExportAction(34, true, UltraHdrExportMode.SDR_ONLY, ExportFormat.JPEG, false, false),
        )
        assertEquals(
            UltraHdrExportAction.NONE,
            UltraHdrSupport.resolveExportAction(33, false, UltraHdrExportMode.HDR_LIFT, ExportFormat.JPEG, false, false),
        )
        assertEquals(
            UltraHdrExportAction.NONE,
            UltraHdrSupport.resolveExportAction(34, false, UltraHdrExportMode.HDR_LIFT, ExportFormat.PNG, false, false),
        )
        assertEquals(
            UltraHdrExportAction.NONE,
            UltraHdrSupport.resolveExportAction(34, false, UltraHdrExportMode.HDR_LIFT, ExportFormat.JPEG, false, true),
        )
    }

    @Test
    fun hdrLiftPeakBoostAndHighlightGainCurveBehaveCleanly() {
        assertEquals(1.0f, UltraHdrSupport.computeHdrLiftPeakBoost(0f), 1e-4f)
        assertEquals(2.65f, UltraHdrSupport.computeHdrLiftPeakBoost(0.55f), 1e-4f)
        assertEquals(4.0f, UltraHdrSupport.computeHdrLiftPeakBoost(1.0f), 1e-4f)
        assertEquals(4.0f, UltraHdrSupport.computeHdrLiftPeakBoost(2.0f), 1e-4f)

        // Shadows and midtones stay strictly zero so blacks/skin tones stay SDR-accurate.
        assertEquals(0, UltraHdrSupport.computeHighlightGainByte(0.0f))
        assertEquals(0, UltraHdrSupport.computeHighlightGainByte(0.40f))
        assertEquals(0, UltraHdrSupport.computeHighlightGainByte(0.56f))

        // Bright highlights ramp monotonically up to 255.
        val midHi = UltraHdrSupport.computeHighlightGainByte(0.75f)
        val bright = UltraHdrSupport.computeHighlightGainByte(0.92f)
        val white = UltraHdrSupport.computeHighlightGainByte(1.0f)
        assertTrue("Expected highlight gain > 0, got $midHi", midHi in 1..254)
        assertTrue("Expected monotonic ramp ($bright > $midHi)", bright > midHi)
        assertEquals(255, white)
    }
}
