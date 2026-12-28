package com.luma.camera.core.graphics

import android.content.Context
import android.util.Log
import android.util.LruCache
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader

/**
 * Loads and caches `.cube` 3D LUT files from either:
 * - Android `assets/` (e.g. `"luts/portra_400.cube"`), or
 * - App-private imported LUT files (`"file:///data/user/0/.../luts/custom_xxx.cube"`).
 *
 * Thread-safe and fault-tolerant: missing or malformed LUT files log a warning and return null
 * without interrupting camera preview or exports.
 */
class CubeLutLoader(context: Context) {
    private val assetManager = context.applicationContext.assets
    private val cache = LruCache<String, CubeLut>(MAX_CACHED_LUTS)

    fun loadFromAssets(assetPath: String?): CubeLut? {
        if (assetPath.isNullOrBlank()) return null
        cache.get(assetPath)?.let { return it }

        return try {
            val stream = if (assetPath.startsWith(FILE_URI_PREFIX)) {
                val file = File(assetPath.removePrefix(FILE_URI_PREFIX))
                if (!file.isFile) {
                    Log.w(TAG, "Custom LUT file not found: ${file.absolutePath}")
                    return null
                }
                FileInputStream(file)
            } else {
                assetManager.open(assetPath)
            }
            val parsed = stream.use { input ->
                BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { reader ->
                    CubeLut.parse(reader)
                }
            }
            cache.put(assetPath, parsed)
            parsed
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load .cube LUT '$assetPath': ${e.message}")
            null
        }
    }

    fun evict(assetPath: String?) {
        if (!assetPath.isNullOrBlank()) {
            cache.remove(assetPath)
        }
    }

    fun clear() {
        cache.evictAll()
    }

    companion object {
        const val FILE_URI_PREFIX = "file://"
        private const val TAG = "LumaCubeLutLoader"
        private const val MAX_CACHED_LUTS = 8
    }
}
