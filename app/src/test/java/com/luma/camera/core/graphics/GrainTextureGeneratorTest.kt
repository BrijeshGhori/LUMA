package com.luma.camera.core.graphics

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class GrainTextureGeneratorTest {

    @Test
    fun `generates deterministic luminance bytes of requested size`() {
        val a = GrainTextureGenerator.generateLuminanceBytes(size = 64, seed = 12345)
        val b = GrainTextureGenerator.generateLuminanceBytes(size = 64, seed = 12345)
        assertEquals(64 * 64, a.size)
        assertArrayEquals(a, b)
    }

    @Test
    fun `grain distribution is centered near mid-grey with organic spread`() {
        val bytes = GrainTextureGenerator.generateLuminanceBytes(size = 128)
        var sum = 0.0
        for (byte in bytes) {
            sum += (byte.toInt() and 0xFF)
        }
        val mean = sum / bytes.size
        var variance = 0.0
        for (byte in bytes) {
            val d = (byte.toInt() and 0xFF) - mean
            variance += d * d
        }
        val stdDev = sqrt(variance / bytes.size)

        // Mean must sit close to neutral 127.5 so grain never shifts overall exposure.
        assertEquals(127.5, mean, 4.0)
        // Spread should be clearly visible (not flat) yet avoid harsh binary clipping.
        assertTrue("Expected organic stdDev in 15..75, got $stdDev", stdDev in 15.0..75.0)
    }
}
