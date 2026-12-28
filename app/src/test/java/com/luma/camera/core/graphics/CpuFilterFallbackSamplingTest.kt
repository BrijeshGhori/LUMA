package com.luma.camera.core.graphics

import org.junit.Assert.assertEquals
import org.junit.Test

class CpuFilterFallbackSamplingTest {

    // 2x2 ARGB image:
    //  (0,0) = Red   (A=255, R=255, G=0,   B=0)
    //  (1,0) = Green (A=127, R=0,   G=255, B=0)
    //  (0,1) = Blue  (A=255, R=0,   G=0,   B=255)
    //  (1,1) = White (A=0,   R=255, G=255, B=255)
    private val image2x2 = intArrayOf(
        argb(255, 255, 0, 0),
        argb(127, 0, 255, 0),
        argb(255, 0, 0, 255),
        argb(0, 255, 255, 255),
    )

    @Test
    fun `texel centers match original pixels exactly`() {
        assertEquals(image2x2[0], CpuFilterFallback.sampleBilinearArgb(image2x2, 2, 2, 0.25f, 0.25f))
        assertEquals(image2x2[1], CpuFilterFallback.sampleBilinearArgb(image2x2, 2, 2, 0.75f, 0.25f))
        assertEquals(image2x2[2], CpuFilterFallback.sampleBilinearArgb(image2x2, 2, 2, 0.25f, 0.75f))
        assertEquals(image2x2[3], CpuFilterFallback.sampleBilinearArgb(image2x2, 2, 2, 0.75f, 0.75f))
    }

    @Test
    fun `center midpoint averages all four texels across RGBA`() {
        val sample = CpuFilterFallback.sampleBilinearArgb(image2x2, 2, 2, 0.5f, 0.5f)
        // Average A = (255 + 127 + 255 + 0) / 4 = 159.25 -> 159
        // Average R = (255 + 0 + 0 + 255) / 4 = 127.5 -> 128
        // Average G = (0 + 255 + 0 + 255) / 4 = 127.5 -> 128
        // Average B = (0 + 0 + 255 + 255) / 4 = 127.5 -> 128
        assertEquals(159, (sample ushr 24) and 0xFF)
        assertEquals(128, (sample ushr 16) and 0xFF)
        assertEquals(128, (sample ushr 8) and 0xFF)
        assertEquals(128, sample and 0xFF)
    }

    @Test
    fun `edge and out-of-range coordinates clamp identically to GL_CLAMP_TO_EDGE`() {
        assertEquals(image2x2[0], CpuFilterFallback.sampleBilinearArgb(image2x2, 2, 2, 0f, 0f))
        assertEquals(image2x2[0], CpuFilterFallback.sampleBilinearArgb(image2x2, 2, 2, -0.5f, -0.25f))
        assertEquals(image2x2[1], CpuFilterFallback.sampleBilinearArgb(image2x2, 2, 2, 1f, 0f))
        assertEquals(image2x2[2], CpuFilterFallback.sampleBilinearArgb(image2x2, 2, 2, 0f, 1f))
        assertEquals(image2x2[3], CpuFilterFallback.sampleBilinearArgb(image2x2, 2, 2, 1f, 1f))
        assertEquals(image2x2[3], CpuFilterFallback.sampleBilinearArgb(image2x2, 2, 2, 1.5f, 2f))
    }

    @Test
    fun `single pixel texture never indexes out of bounds`() {
        val single = intArrayOf(argb(200, 12, 34, 56))
        assertEquals(single[0], CpuFilterFallback.sampleBilinearArgb(single, 1, 1, 0f, 0f))
        assertEquals(single[0], CpuFilterFallback.sampleBilinearArgb(single, 1, 1, 0.5f, 0.5f))
        assertEquals(single[0], CpuFilterFallback.sampleBilinearArgb(single, 1, 1, 1f, 1f))
    }

    @Test
    fun `sampleBilinearChannel matches sampleBilinearRgb channels`() {
        val rgb = FloatArray(3)
        val u = 0.625f
        val v = 0.375f
        CpuFilterFallback.sampleBilinearRgb(image2x2, 2, 2, u, v, rgb)
        assertEquals(rgb[0], CpuFilterFallback.sampleBilinearChannel(image2x2, 2, 2, u, v, shift = 16), 1e-6f)
        assertEquals(rgb[1], CpuFilterFallback.sampleBilinearChannel(image2x2, 2, 2, u, v, shift = 8), 1e-6f)
        assertEquals(rgb[2], CpuFilterFallback.sampleBilinearChannel(image2x2, 2, 2, u, v, shift = 0), 1e-6f)
    }

    private fun argb(a: Int, r: Int, g: Int, b: Int): Int =
        ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
}
