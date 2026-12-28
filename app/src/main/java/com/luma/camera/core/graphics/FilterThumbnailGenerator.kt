package com.luma.camera.core.graphics

import android.graphics.Bitmap
import android.util.LruCache
import com.luma.camera.domain.model.FilterParameters
import com.luma.camera.domain.model.FilterPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Generates and caches real GPU-filtered preview thumbnails for the filter carousel
 * so users see actual processed image previews instead of flat colored swatches.
 */
class FilterThumbnailGenerator(
    private val filterEngine: FilterEngine,
) {
    private val cache = LruCache<String, Bitmap>(64)
    private var baseSignature: Int = 0

    fun clearIfSourceChanged(signature: Int) {
        if (signature != baseSignature) {
            baseSignature = signature
            cache.evictAll()
        }
    }

    fun getCached(presetId: String): Bitmap? = cache.get(presetId)

    suspend fun getOrRenderThumbnail(
        source: Bitmap,
        preset: FilterPreset,
    ): Bitmap = withContext(Dispatchers.Default) {
        cache.get(preset.id)?.let { return@withContext it }

        val scaled = scaleCenterCrop(source, THUMB_SIZE_PX)
        val result = if (preset.id == "original") {
            scaled
        } else {
            runCatching {
                filterEngine.processBitmap(
                    source = scaled,
                    preset = preset,
                    parameters = FilterParameters(
                        presetId = preset.id,
                        intensity = preset.defaultIntensity,
                    ),
                )
            }.getOrElse { scaled }
        }
        cache.put(preset.id, result)
        result
    }

    private fun scaleCenterCrop(source: Bitmap, size: Int): Bitmap {
        val side = minOf(source.width, source.height).coerceAtLeast(1)
        val x = (source.width - side) / 2
        val y = (source.height - side) / 2
        val cropped = Bitmap.createBitmap(source, x, y, side, side)
        return if (cropped.width == size) {
            cropped
        } else {
            Bitmap.createScaledBitmap(cropped, size, size, true).also {
                if (cropped !== source) cropped.recycle()
            }
        }
    }

    companion object {
        private const val THUMB_SIZE_PX = 96
    }
}
