package com.luma.camera.core.camera

import kotlin.math.roundToInt

/**
 * Pure Kotlin aspect-ratio crop geometry shared across:
 * - Still photo capture cropping (`MediaStoreStorage`)
 * - GPU 2.39:1 video cropper (`CinematicVideoCropper`)
 * - Live OES aspect-aware vignette/light-leak scaling (`LumaFilterEngine`)
 * - Unit tests
 */
object AspectRatioCropMath {

    const val CINEMA_SCOPE_RATIO = 2.39f

    data class PixelCropRect(
        val left: Int,
        val top: Int,
        val width: Int,
        val height: Int,
    )

    data class NormalizedCropScale(
        val scaleX: Float,
        val scaleY: Float,
    )

    data class EvenDimensions(
        val width: Int,
        val height: Int,
    )

    /**
     * Computes the largest centered pixel crop rectangle inside [sourceWidth] x [sourceHeight]
     * matching [targetWidthOverHeight] without stretching or distortion.
     *
     * When [forceEvenDimensions] is true, width and height are rounded to even integers
     * for hardware H.264/HEVC codec compatibility.
     */
    fun computeCenterCropRect(
        sourceWidth: Int,
        sourceHeight: Int,
        targetWidthOverHeight: Float,
        forceEvenDimensions: Boolean = false,
    ): PixelCropRect {
        require(sourceWidth > 0 && sourceHeight > 0) { "Source dimensions must be positive." }
        require(targetWidthOverHeight > 0f) { "Target aspect ratio must be positive." }

        val sourceRatio = sourceWidth.toFloat() / sourceHeight.toFloat()
        var cropW: Int
        var cropH: Int

        if (sourceRatio > targetWidthOverHeight) {
            // Source is wider than target -> crop left & right.
            cropH = sourceHeight
            cropW = (sourceHeight * targetWidthOverHeight).roundToInt().coerceIn(2, sourceWidth)
        } else {
            // Source is taller than target -> crop top & bottom.
            cropW = sourceWidth
            cropH = (sourceWidth / targetWidthOverHeight).roundToInt().coerceIn(2, sourceHeight)
        }

        if (forceEvenDimensions) {
            cropW = makeEvenAtLeastTwo(cropW, sourceWidth)
            cropH = makeEvenAtLeastTwo(cropH, sourceHeight)
        }

        val left = ((sourceWidth - cropW) / 2).coerceAtLeast(0)
        val top = ((sourceHeight - cropH) / 2).coerceAtLeast(0)
        return PixelCropRect(left = left, top = top, width = cropW, height = cropH)
    }

    /**
     * Returns encoder output dimensions for a centered crop inside display-oriented
     * [displayWidth] x [displayHeight], guaranteed even for H.264/HEVC compatibility.
     */
    fun computeVideoOutputDimensions(
        displayWidth: Int,
        displayHeight: Int,
        targetWidthOverHeight: Float = CINEMA_SCOPE_RATIO,
    ): EvenDimensions {
        val rect = computeCenterCropRect(
            sourceWidth = displayWidth,
            sourceHeight = displayHeight,
            targetWidthOverHeight = targetWidthOverHeight,
            forceEvenDimensions = true,
        )
        return EvenDimensions(width = rect.width, height = rect.height)
    }

    /**
     * Returns normalized UV scale factors inside `[0, 1]` to center-crop a texture of
     * aspect [sourceWidthOverHeight] to [targetWidthOverHeight] without stretching.
     */
    fun computeUvCropScale(
        sourceWidth: Int,
        sourceHeight: Int,
        targetWidthOverHeight: Float = CINEMA_SCOPE_RATIO,
    ): NormalizedCropScale {
        val safeW = sourceWidth.coerceAtLeast(1).toFloat()
        val safeH = sourceHeight.coerceAtLeast(1).toFloat()
        val sourceRatio = safeW / safeH
        return if (sourceRatio > targetWidthOverHeight) {
            NormalizedCropScale(
                scaleX = (targetWidthOverHeight / sourceRatio).coerceIn(0f, 1f),
                scaleY = 1f,
            )
        } else {
            NormalizedCropScale(
                scaleX = 1f,
                scaleY = (sourceRatio / targetWidthOverHeight).coerceIn(0f, 1f),
            )
        }
    }

    private fun makeEvenAtLeastTwo(value: Int, maxVal: Int): Int {
        val maxEven = maxVal and 1.inv()
        val roundedEven = (value / 2f).roundToInt() * 2
        return roundedEven.coerceIn(2, maxEven.coerceAtLeast(2))
    }
}
