package com.luma.camera.data.repository

import org.junit.Assert.assertEquals
import org.junit.Test

class CustomLutNamingTest {

    @Test
    fun `cleans filename separators and strips cube extension`() {
        assertEquals(
            "Kodak 2383",
            CustomLutRepository.resolveDisplayName("Kodak_2383.cube", "Ignored Title"),
        )
        assertEquals(
            "Teal Orange 33",
            CustomLutRepository.resolveDisplayName("Teal-Orange__33.CUBE", null),
        )
    }

    @Test
    fun `falls back to LUT title or default name when filename blank`() {
        assertEquals(
            "Fuji Eterna",
            CustomLutRepository.resolveDisplayName(null, "Fuji Eterna"),
        )
        assertEquals(
            "Custom LUT",
            CustomLutRepository.resolveDisplayName(".cube", "   "),
        )
    }

    @Test
    fun `truncates overly long names cleanly`() {
        val name = CustomLutRepository.resolveDisplayName("Very_Long_Cinematic_Film_Emulation_Lut_2026.cube", null)
        assertEquals(22, name.length)
    }
}
