package com.luma.camera.core.graphics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CubeLutLoaderTest {

    private fun buildIdentityCube(size: Int, includeHeaders: Boolean = true): String {
        val sb = StringBuilder()
        if (includeHeaders) {
            sb.appendLine("# Generated identity LUT")
            sb.appendLine("TITLE \"Identity $size\"")
            sb.appendLine("DOMAIN_MIN 0.0 0.0 0.0")
            sb.appendLine("DOMAIN_MAX 1.0 1.0 1.0")
        }
        sb.appendLine("LUT_3D_SIZE $size")
        val max = (size - 1).toFloat()
        for (b in 0 until size) {
            for (g in 0 until size) {
                for (r in 0 until size) {
                    sb.appendLine("${r / max} ${g / max} ${b / max}")
                }
            }
        }
        return sb.toString()
    }

    @Test
    fun `parses valid identity cube with comments and title`() {
        val lut = CubeLut.parse(buildIdentityCube(size = 5))
        assertEquals("Identity 5", lut.title)
        assertEquals(5, lut.size)
        assertEquals(25, lut.atlasWidth)
        assertEquals(5, lut.atlasHeight)

        val out = FloatArray(3)
        val samples = listOf(
            Triple(0f, 0f, 0f),
            Triple(1f, 0f, 0f),
            Triple(0f, 1f, 0f),
            Triple(0f, 0f, 1f),
            Triple(1f, 1f, 1f),
            Triple(0.37f, 0.62f, 0.19f),
            Triple(0.81f, 0.11f, 0.93f),
        )
        for ((r, g, b) in samples) {
            lut.sampleTrilinear(r, g, b, out)
            assertEquals(r, out[0], 1e-4f)
            assertEquals(g, out[1], 1e-4f)
            assertEquals(b, out[2], 1e-4f)
        }
    }

    @Test
    fun `packs 2D strip atlas with exact b-slice and r-fastest layout`() {
        val lut = CubeLut.parse(buildIdentityCube(size = 3, includeHeaders = false))
        assertNull(lut.title)
        val pixels = lut.buildArgbPixels()
        assertEquals(9 * 3, pixels.size)

        // Texel (x = b * 3 + r, y = g) for r=2 (1.0), g=1 (0.5->128), b=2 (1.0)
        val x = 2 * 3 + 2
        val y = 1
        val px = pixels[y * lut.atlasWidth + x]
        assertEquals(255, (px ushr 24) and 0xFF)
        assertEquals(255, (px ushr 16) and 0xFF)
        assertEquals(128, (px ushr 8) and 0xFF)
        assertEquals(255, px and 0xFF)
    }

    @Test
    fun `applies custom DOMAIN_MIN and DOMAIN_MAX correctly`() {
        val content = """
            TITLE "Custom Domain"
            DOMAIN_MIN 0.2 0.2 0.2
            DOMAIN_MAX 0.8 0.8 0.8
            LUT_3D_SIZE 2
            0.0 0.0 0.0
            1.0 0.0 0.0
            0.0 1.0 0.0
            1.0 1.0 0.0
            0.0 0.0 1.0
            1.0 0.0 1.0
            0.0 1.0 1.0
            1.0 1.0 1.0
        """.trimIndent()
        val lut = CubeLut.parse(content)
        val out = FloatArray(3)
        // Input 0.5 is midpoint of [0.2, 0.8] -> normalized 0.5
        lut.sampleTrilinear(0.5f, 0.5f, 0.5f, out)
        assertEquals(0.5f, out[0], 1e-4f)
        assertEquals(0.5f, out[1], 1e-4f)
        assertEquals(0.5f, out[2], 1e-4f)
        // Input 0.2 clamps to normalized 0.0
        lut.sampleTrilinear(0.2f, 0.8f, 0.2f, out)
        assertEquals(0f, out[0], 1e-4f)
        assertEquals(1f, out[1], 1e-4f)
        assertEquals(0f, out[2], 1e-4f)
    }

    @Test
    fun `rejects 1D cube LUTs`() {
        val bad = "LUT_1D_SIZE 4\n0 0 0\n0.3 0.3 0.3\n0.6 0.6 0.6\n1 1 1"
        val thrown = runCatching { CubeLut.parse(bad) }.exceptionOrNull()
        assertTrue(thrown is IllegalArgumentException)
    }

    @Test
    fun `rejects incomplete cube LUTs`() {
        val bad = "LUT_3D_SIZE 2\n0 0 0\n1 0 0\n0 1 0"
        val thrown = runCatching { CubeLut.parse(bad) }.exceptionOrNull()
        assertTrue(thrown is IllegalArgumentException)
    }

    @Test
    fun `rejects data appearing before LUT_3D_SIZE`() {
        val bad = "0 0 0\nLUT_3D_SIZE 2"
        val thrown = runCatching { CubeLut.parse(bad) }.exceptionOrNull()
        assertTrue(thrown is IllegalArgumentException)
    }
}
