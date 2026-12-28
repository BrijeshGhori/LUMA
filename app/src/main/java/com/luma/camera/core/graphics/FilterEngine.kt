package com.luma.camera.core.graphics

import android.graphics.Bitmap
import com.luma.camera.domain.model.FilterParameters
import com.luma.camera.domain.model.FilterPreset
import kotlinx.coroutines.flow.StateFlow

/**
 * Core GPU shader engine contract for Milestone 2 (OpenGL ES / GLSL).
 * Designed so a single shader/LUT definition can drive live preview frames,
 * captured still photos, and encoded video frames identically.
 */
interface FilterEngine {
    val activePreset: StateFlow<FilterPreset?>
    val activeParameters: StateFlow<FilterParameters?>

    /** Prepares EGL/OpenGL resources on the caller's GL thread. */
    fun initialize()

    /** Selects a preset and optional parameter overrides (null clears the effect). */
    fun setPreset(preset: FilterPreset?, parameters: FilterParameters? = null)

    /**
     * Renders an external OES texture (from CameraX SurfaceRequest) into the currently bound
     * EGL framebuffer using the active GLSL shader program.
     */
    fun renderExternalTexture(
        textureId: Int,
        transformMatrix: FloatArray,
        width: Int,
        height: Int,
        timestampNanos: Long,
    )

    /**
     * Applies the exact same shader pipeline offscreen to a still Bitmap (for editor/export
     * or software-fallback still processing).
     */
    suspend fun processBitmap(
        source: Bitmap,
        preset: FilterPreset,
        parameters: FilterParameters,
    ): Bitmap

    /** Releases compiled shaders, LUT textures, FBOs, and EGL resources. */
    fun release()
}
