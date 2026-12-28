package com.luma.camera.core.graphics

import java.io.BufferedReader
import java.io.StringReader
import kotlin.math.floor
import kotlin.math.min

/**
 * Parsed Adobe/Iridas 3D `.cube` Lookup Table (`LUT_3D_SIZE N`, `R`-fastest ordering).
 *
 * Packed as a horizontal 2D RGBA strip atlas of dimensions `(N * N) x N` for full
 * compatibility with OpenGL ES 2.0 (`GL_TEXTURE_2D` instead of ES 3.0 `sampler3D`).
 * Pure Kotlin with zero Android dependencies so it can be unit-tested on the JVM.
 */
class CubeLut(
    val title: String?,
    val size: Int,
    val domainMin: FloatArray = floatArrayOf(0f, 0f, 0f),
    val domainMax: FloatArray = floatArrayOf(1f, 1f, 1f),
    val rgbData: FloatArray,
) {
    val atlasWidth: Int get() = size * size
    val atlasHeight: Int get() = size

    init {
        require(size in MIN_SIZE..MAX_SIZE) { "LUT_3D_SIZE must be in $MIN_SIZE..$MAX_SIZE, got $size." }
        require(domainMin.size == 3 && domainMax.size == 3) { "Domain bounds must have 3 components." }
        val expected = size * size * size * 3
        require(rgbData.size == expected) { "Expected $expected LUT floats for size $size, got ${rgbData.size}." }
    }

    /**
     * Exact trilinear 3D LUT lookup matching the GLSL 2D strip-atlas `applyLut3D` function.
     * Writes normalized `[0, 1]` RGB into [outRgb].
     */
    fun sampleTrilinear(r: Float, g: Float, b: Float, outRgb: FloatArray) {
        val nr = normalizeDomain(r, domainMin[0], domainMax[0])
        val ng = normalizeDomain(g, domainMin[1], domainMax[1])
        val nb = normalizeDomain(b, domainMin[2], domainMax[2])

        val maxIdx = (size - 1).toFloat()
        val fr = nr * maxIdx
        val fg = ng * maxIdx
        val fb = nb * maxIdx

        val r0 = floor(fr).toInt().coerceIn(0, size - 1)
        val g0 = floor(fg).toInt().coerceIn(0, size - 1)
        val b0 = floor(fb).toInt().coerceIn(0, size - 1)
        val r1 = min(r0 + 1, size - 1)
        val g1 = min(g0 + 1, size - 1)
        val b1 = min(b0 + 1, size - 1)

        val tr = fr - r0
        val tg = fg - g0
        val tb = fb - b0

        val i000 = index(r0, g0, b0)
        val i100 = index(r1, g0, b0)
        val i010 = index(r0, g1, b0)
        val i110 = index(r1, g1, b0)
        val i001 = index(r0, g0, b1)
        val i101 = index(r1, g0, b1)
        val i011 = index(r0, g1, b1)
        val i111 = index(r1, g1, b1)

        for (c in 0..2) {
            val c000 = rgbData[i000 + c]
            val c100 = rgbData[i100 + c]
            val c010 = rgbData[i010 + c]
            val c110 = rgbData[i110 + c]
            val c001 = rgbData[i001 + c]
            val c101 = rgbData[i101 + c]
            val c011 = rgbData[i011 + c]
            val c111 = rgbData[i111 + c]

            val c00 = c000 + (c100 - c000) * tr
            val c10 = c010 + (c110 - c010) * tr
            val c01 = c001 + (c101 - c001) * tr
            val c11 = c011 + (c111 - c011) * tr

            val c0 = c00 + (c10 - c00) * tg
            val c1 = c01 + (c11 - c01) * tg
            outRgb[c] = (c0 + (c1 - c0) * tb).coerceIn(0f, 1f)
        }
    }

    /**
     * Packs the 3D LUT into a horizontal 2D RGBA byte array (`(N*N) x N * 4` bytes).
     * Layout: `x = b * N + r`, `y = g`, RGBA unsigned bytes.
     */
    fun buildRgbaBytes(): ByteArray {
        val w = atlasWidth
        val bytes = ByteArray(w * atlasHeight * 4)
        for (b in 0 until size) {
            val sliceOffsetX = b * size
            for (g in 0 until size) {
                val rowBase = g * w
                for (r in 0 until size) {
                    val src = index(r, g, b)
                    val dst = (rowBase + sliceOffsetX + r) * 4
                    bytes[dst] = toByte(rgbData[src])
                    bytes[dst + 1] = toByte(rgbData[src + 1])
                    bytes[dst + 2] = toByte(rgbData[src + 2])
                    bytes[dst + 3] = 0xFF.toByte()
                }
            }
        }
        return bytes
    }

    /** Packs the 3D LUT into packed ARGB `IntArray` (`(N*N) x N`) for tests or inspection. */
    fun buildArgbPixels(): IntArray {
        val w = atlasWidth
        val pixels = IntArray(w * atlasHeight)
        for (b in 0 until size) {
            val sliceOffsetX = b * size
            for (g in 0 until size) {
                val rowBase = g * w
                for (r in 0 until size) {
                    val src = index(r, g, b)
                    val ri = toUByte(rgbData[src])
                    val gi = toUByte(rgbData[src + 1])
                    val bi = toUByte(rgbData[src + 2])
                    pixels[rowBase + sliceOffsetX + r] =
                        (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
                }
            }
        }
        return pixels
    }

    private fun index(r: Int, g: Int, b: Int): Int = ((b * size + g) * size + r) * 3

    private fun normalizeDomain(value: Float, minVal: Float, maxVal: Float): Float {
        val span = maxVal - minVal
        return if (span <= 1e-6f) {
            value.coerceIn(0f, 1f)
        } else {
            ((value - minVal) / span).coerceIn(0f, 1f)
        }
    }

    private fun toUByte(value: Float): Int = (value.coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255)

    private fun toByte(value: Float): Byte = toUByte(value).toByte()

    companion object {
        const val MIN_SIZE = 2
        const val MAX_SIZE = 64

        fun parse(content: String): CubeLut = BufferedReader(StringReader(content)).use { parse(it) }

        fun parse(reader: BufferedReader): CubeLut {
            var title: String? = null
            var size = 0
            val domainMin = floatArrayOf(0f, 0f, 0f)
            val domainMax = floatArrayOf(1f, 1f, 1f)
            var data: FloatArray? = null
            var cursor = 0

            reader.forEachLine { rawLine ->
                val line = rawLine.substringBefore('#').trim()
                if (line.isEmpty()) return@forEachLine

                val tokens = line.split(WHITESPACE_REGEX)
                when (tokens[0].uppercase()) {
                    "TITLE" -> {
                        title = line.substringAfter(' ', "").trim().trim('"').takeIf { it.isNotEmpty() }
                    }
                    "LUT_1D_SIZE" -> {
                        throw IllegalArgumentException("1D .cube LUTs are not supported; expected LUT_3D_SIZE.")
                    }
                    "LUT_3D_SIZE" -> {
                        require(tokens.size >= 2) { "Missing integer value for LUT_3D_SIZE." }
                        val parsedSize = tokens[1].toIntOrNull()
                            ?: throw IllegalArgumentException("Invalid LUT_3D_SIZE: ${tokens[1]}")
                        require(parsedSize in MIN_SIZE..MAX_SIZE) {
                            "LUT_3D_SIZE $parsedSize outside supported range $MIN_SIZE..$MAX_SIZE."
                        }
                        size = parsedSize
                        data = FloatArray(size * size * size * 3)
                    }
                    "DOMAIN_MIN" -> {
                        require(tokens.size >= 4) { "DOMAIN_MIN requires 3 floats." }
                        domainMin[0] = tokens[1].toFloat()
                        domainMin[1] = tokens[2].toFloat()
                        domainMin[2] = tokens[3].toFloat()
                    }
                    "DOMAIN_MAX" -> {
                        require(tokens.size >= 4) { "DOMAIN_MAX requires 3 floats." }
                        domainMax[0] = tokens[1].toFloat()
                        domainMax[1] = tokens[2].toFloat()
                        domainMax[2] = tokens[3].toFloat()
                    }
                    "LUT_3D_INPUT_RANGE" -> {
                        // Ignore optional vendor range header when standard DOMAIN_MIN/MAX apply.
                    }
                    else -> {
                        val target = data
                            ?: throw IllegalArgumentException("LUT data appeared before LUT_3D_SIZE header.")
                        require(tokens.size >= 3) { "Invalid LUT RGB row: '$line'" }
                        require(cursor + 3 <= target.size) { "LUT contains more rows than LUT_3D_SIZE^3." }
                        target[cursor++] = tokens[0].toFloat().coerceIn(0f, 1f)
                        target[cursor++] = tokens[1].toFloat().coerceIn(0f, 1f)
                        target[cursor++] = tokens[2].toFloat().coerceIn(0f, 1f)
                    }
                }
            }

            val finalData = data ?: throw IllegalArgumentException("Missing LUT_3D_SIZE header in .cube file.")
            require(cursor == finalData.size) {
                "Incomplete .cube LUT: expected ${finalData.size / 3} RGB rows, got ${cursor / 3}."
            }
            return CubeLut(
                title = title,
                size = size,
                domainMin = domainMin,
                domainMax = domainMax,
                rgbData = finalData,
            )
        }

        private val WHITESPACE_REGEX = Regex("\\s+")
    }
}
