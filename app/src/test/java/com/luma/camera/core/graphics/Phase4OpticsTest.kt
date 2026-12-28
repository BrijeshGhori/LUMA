package com.luma.camera.core.graphics

import com.luma.camera.domain.model.EditingState
import com.luma.camera.domain.model.LightLeakPreset
import com.luma.camera.domain.model.LightNode
import com.luma.camera.domain.model.LightNodeType
import com.luma.camera.domain.model.OpticsState
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase4OpticsTest {

    @Test
    fun neutralOpticsReportsNeutralAndMatchesBaseline() {
        val neutral = OpticsState.NEUTRAL
        assertTrue(neutral.isNeutral())
        assertFalse(neutral.hasLeakPreset)
        assertTrue(neutral.approxEquals(OpticsState()))
        val state = EditingState()
        assertFalse(state.hasChangesComparedTo(EditingState()))
        assertFalse(state.hasManualOverrides())
    }

    @Test
    fun opticsChangesTriggerDirtyTrackingAndManualOverrides() {
        val base = EditingState()
        val variants = listOf(
            base.copy(optics = OpticsState(texture = 0.25f)),
            base.copy(optics = OpticsState(clarity = -0.30f)),
            base.copy(optics = OpticsState(dehaze = 0.4f)),
            base.copy(optics = OpticsState(debanding = 0.2f)),
            base.copy(optics = OpticsState(diffusion = 0.5f)),
            base.copy(optics = OpticsState(anamorphicStreak = 0.35f)),
            base.copy(optics = OpticsState(starStrength = 0.6f, starPoints = 6)),
            base.copy(optics = OpticsState(starStrength = 0.6f, starPoints = 16)),
            base.copy(optics = OpticsState(lightNodes = listOf(LightNode(id = "n16", type = LightNodeType.STAR_16)))),
            base.copy(optics = OpticsState(lightLeakPreset = LightLeakPreset.AMBER_EDGE, lightLeakIntensity = 0.5f)),
            base.copy(optics = OpticsState(lightNodes = listOf(LightNode(id = "n1", type = LightNodeType.LENS_FLARE)))),
        )
        for (variant in variants) {
            assertFalse("Expected non-neutral optics for $variant", variant.optics.isNeutral())
            assertTrue("Expected dirty change for $variant", variant.hasChangesComparedTo(base))
            assertTrue("Expected manual override for $variant", variant.hasManualOverrides())
        }
    }

    @Test
    fun lightLeakIntensityIgnoredWhenPresetIsNone() {
        val a = OpticsState(lightLeakPreset = LightLeakPreset.NONE, lightLeakIntensity = 0.1f)
        val b = OpticsState(lightLeakPreset = LightLeakPreset.NONE, lightLeakIntensity = 0.9f)
        assertTrue(a.isNeutral())
        assertTrue(b.isNeutral())
        assertTrue(a.approxEquals(b))
    }

    @Test
    fun lightNodeClampingAndApproxEqualityWorkCorrectly() {
        val unclamped = LightNode(
            id = "flare1",
            type = LightNodeType.ANAMORPHIC_STREAK,
            x = -0.4f,
            y = 1.8f,
            intensity = 2.0f,
            size = 0.01f,
            angleDegrees = 140f,
        ).clamped()
        assertEquals(0f, unclamped.x, 1e-5f)
        assertEquals(1f, unclamped.y, 1e-5f)
        assertEquals(1f, unclamped.intensity, 1e-5f)
        assertEquals(0.08f, unclamped.size, 1e-5f)
        assertEquals(90f, unclamped.angleDegrees, 1e-5f)

        val almostSame = unclamped.copy(x = 0.0004f)
        val different = unclamped.copy(angleDegrees = 80f)
        assertTrue(unclamped.approxEquals(almostSame))
        assertFalse(unclamped.approxEquals(different))
        assertEquals(6, OpticsState.MAX_LIGHT_NODES)
    }

    @Test
    fun buildStarAnglesMatchesRequestedPointCounts() {
        assertArrayEquals(floatArrayOf(0f, 90f), OpticsProcessor.buildStarAngles(4), 1e-4f)
        assertArrayEquals(floatArrayOf(0f, 60f, 120f), OpticsProcessor.buildStarAngles(6), 1e-4f)
        assertArrayEquals(floatArrayOf(0f, 45f, 90f, 135f), OpticsProcessor.buildStarAngles(8), 1e-4f)
        assertArrayEquals(
            floatArrayOf(0f, 22.5f, 45f, 67.5f, 90f, 112.5f, 135f, 157.5f),
            OpticsProcessor.buildStarAngles(16),
            1e-4f,
        )
        // Fallback defaults to 4-point cross star
        assertArrayEquals(floatArrayOf(0f, 90f), OpticsProcessor.buildStarAngles(3), 1e-4f)
    }

    @Test
    fun flareGhostPositionsAlignAlongOpticalAxisThroughCenter() {
        val ghosts = OpticsProcessor.computeFlareGhostPositions(0.2f, 0.3f)
        assertEquals(4, ghosts.size)
        // Every ghost orb must sit on the line from (0.2, 0.3) through (0.5, 0.5)
        val vx = 0.3f
        val vy = 0.2f
        for ((gx, gy) in ghosts) {
            val cross = (gx - 0.2f) * vy - (gy - 0.3f) * vx
            assertEquals("Ghost ($gx, $gy) off optical axis", 0f, cross, 1e-4f)
        }
        // Ghosts beyond t > 1.0 sit on the opposite side of center (0.5, 0.5)
        assertTrue(ghosts.last().first > 0.5f)
        assertTrue(ghosts.last().second > 0.5f)
    }

    @Test
    fun darkChannelVeilDistinguishesClearAndHazyFrames() {
        assertEquals(0f, OpticsProcessor.estimateDarkChannelVeil(intArrayOf()), 1e-5f)

        val darkPixels = IntArray(16) { 0xFF0A0F0C.toInt() }
        val hazyPixels = IntArray(16) { 0xFFB8C4C8.toInt() }
        val saturatedWhite = IntArray(16) { 0xFFFFFFFF.toInt() }

        val darkVeil = OpticsProcessor.estimateDarkChannelVeil(darkPixels)
        val hazyVeil = OpticsProcessor.estimateDarkChannelVeil(hazyPixels)
        val maxVeil = OpticsProcessor.estimateDarkChannelVeil(saturatedWhite)

        assertTrue("Expected low veil for dark scene, got $darkVeil", darkVeil < 0.08f)
        assertTrue("Expected higher veil for hazy scene ($hazyVeil vs $darkVeil)", hazyVeil > 0.55f)
        assertEquals(0.65f, maxVeil, 1e-4f)
    }
}
