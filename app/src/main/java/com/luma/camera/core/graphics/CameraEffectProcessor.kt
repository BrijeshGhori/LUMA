package com.luma.camera.core.graphics

import androidx.camera.core.CameraEffect
import androidx.camera.core.SurfaceProcessor
import com.luma.camera.domain.model.FilterParameters
import com.luma.camera.domain.model.FilterPreset

/**
 * Bridges [FilterEngine] to CameraX's [SurfaceProcessor] / [CameraEffect] API.
 *
 * Milestone 2 integration plan:
 * - Construct one [CameraEffect] targeting [CameraEffect.PREVIEW],
 *   [CameraEffect.VIDEO_CAPTURE], and [CameraEffect.IMAGE_CAPTURE].
 * - Attach it to CameraX via `UseCaseGroup.Builder().addEffect(effect)`.
 * - Process frames on a dedicated GL HandlerThread backed by EGL14 + OpenGL ES 3.0.
 * - Because CameraX routes all three targets through the same [SurfaceProcessor],
 *   live preview, captured JPEGs, and recorded MP4s stay visually consistent.
 */
interface CameraEffectProcessor : SurfaceProcessor {
    val targetMask: Int

    fun createCameraEffect(): CameraEffect

    fun updateFilter(preset: FilterPreset?, parameters: FilterParameters? = null)

    fun release()
}
