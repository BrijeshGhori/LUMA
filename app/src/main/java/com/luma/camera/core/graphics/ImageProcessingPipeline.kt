package com.luma.camera.core.graphics

import android.graphics.Bitmap
import android.util.Log
import com.luma.camera.domain.model.EditingState
import com.luma.camera.domain.model.FilterPreset
import kotlinx.coroutines.CancellationException

data class ProcessedImageResult(
    val bitmap: Bitmap,
    val usedCpuFallback: Boolean = false,
    val fallbackReason: String? = null,
)

/**
 * Single authoritative image-processing pipeline shared by:
 * 1. Photo editor live preview ([com.luma.camera.feature.editor.EditorViewModel])
 * 2. Full-resolution non-destructive export ([com.luma.camera.core.storage.MediaStoreStorage.exportEditedPhoto])
 * 3. Still camera post-capture grading ([com.luma.camera.core.storage.MediaStoreStorage.applyFilterToSavedPhoto])
 *
 * Guarantees deterministic effect order across preview and export:
 *  Step 0 — Geometry composition (rotate/flip/straighten/perspective/crop) so optical effects align.
 *  Step 0b — Non-destructive brush retouching (Remove / Blur / Pixelate) before color grading & grain.
 *  Step 1 — Resolve effective look profile (preset scaled by intensity + full-weight manual overrides).
 *  Step 2 — Render via OpenGL ES 2.0 `FRAGMENT_SHADER_2D` (or automatic [CpuFilterFallback]).
 *  Step 3 — Burn optional date stamp using the photo's original capture timestamp.
 *  Step 4 — Apply optional rounded corners mask (after grading & stamping).
 *  Step 5 — Apply optional film frame/border with optional EXIF or custom caption.
 */
object ImageProcessingPipeline {

    private const val TAG = "LumaImagePipeline"

    suspend fun render(
        source: Bitmap,
        editingState: EditingState,
        preset: FilterPreset?,
        filterEngine: FilterEngine,
        dateStampTimestampMs: Long,
        deviceCameraName: String = "",
        gpsCoordsText: String? = null,
        skipGeometryAndCrop: Boolean = false,
    ): ProcessedImageResult {
        val params = editingState.toFilterParameters()
        val look = FilterLookResolver.resolve(preset, params)
        val curveLutBytes = FilterLookResolver.buildCurveLutBytes(preset, params)
        val lut = if (filterEngine is LumaFilterEngine) {
            filterEngine.loadLut(preset?.lutAssetPath)
        } else {
            null
        }
        val lutIntensity = if (lut != null && preset != null && preset.id != EditingState.ORIGINAL_PRESET_ID) {
            editingState.intensity.coerceIn(0f, 1f)
        } else {
            0f
        }
        val hasLut = lut != null && lutIntensity > 0.001f
        val comp = editingState.composition
        val needsGeometry = !skipGeometryAndCrop && !comp.isNeutral()
        val needsRetouch = !skipGeometryAndCrop && !editingState.retouch.isNeutral()
        val needsOptics = !editingState.optics.isNeutral()
        val needsCorners = !skipGeometryAndCrop && comp.cornerRadiusFraction > 0.001f
        val needsFrame = !skipGeometryAndCrop && editingState.frame.isEnabled
        val needsShader = FilterLookResolver.hasVisualEffect(look) || hasLut || curveLutBytes != null
        val needsStamp = editingState.dateStampEnabled

        if (!needsGeometry && !needsRetouch && !needsShader && !needsOptics && !needsStamp && !needsCorners && !needsFrame) {
            return ProcessedImageResult(bitmap = source)
        }

        // Step 0: Geometry (rotate, flip, straighten, perspective, crop)
        val composedSource = if (needsGeometry) {
            CompositionRenderer.applyGeometry(source, comp)
        } else {
            source
        }

        // Step 0b: Brush Retouching (Remove / Blur / Pixelate) before grading & grain
        val retouchedSource = if (needsRetouch) {
            val cleaned = RetouchProcessor.apply(composedSource, editingState.retouch)
            if (composedSource !== source && cleaned !== composedSource && !composedSource.isRecycled) {
                composedSource.recycle()
            }
            cleaned
        } else {
            composedSource
        }

        var usedCpuFallback = false
        var fallbackReason: String? = null

        // Step 2: Color grading / curves / HSL / 3-way wheels / LUT / glow / grain
        val gradedBitmap: Bitmap = if (needsShader) {
            try {
                if (filterEngine is LumaFilterEngine) {
                    filterEngine.processBitmapWithLook(
                        source = retouchedSource,
                        look = look,
                        intensity = 1f,
                        lut = lut,
                        lutIntensity = lutIntensity,
                        curveLutBytes = curveLutBytes,
                    )
                } else {
                    val effectivePreset = preset ?: PassThroughPreset
                    filterEngine.processBitmap(
                        source = retouchedSource,
                        preset = effectivePreset,
                        parameters = params,
                    )
                }
            } catch (ce: CancellationException) {
                if (retouchedSource !== source && !retouchedSource.isRecycled) retouchedSource.recycle()
                throw ce
            } catch (gpuError: Throwable) {
                if (gpuError is OutOfMemoryError) {
                    if (retouchedSource !== source && !retouchedSource.isRecycled) retouchedSource.recycle()
                    throw gpuError
                }
                usedCpuFallback = true
                fallbackReason = gpuError.message ?: gpuError::class.java.simpleName
                Log.w(TAG, "GPU shader failed ($fallbackReason); running CPU fallback at ${retouchedSource.width}x${retouchedSource.height}")
                CpuFilterFallback.process(
                    source = retouchedSource,
                    look = look,
                    intensity = 1f,
                    lut = lut,
                    lutIntensity = lutIntensity,
                    curveLutBytes = curveLutBytes,
                )
            }
        } else {
            retouchedSource
        }
        if (retouchedSource !== source && gradedBitmap !== retouchedSource && !retouchedSource.isRecycled) {
            retouchedSource.recycle()
        }

        // Step 2b: Detail & Cinematic Optics (Texture, Clarity, Dehaze, Debanding, Pro-Mist, Anamorphic, Stars, Light Nodes)
        val opticsBitmap = if (needsOptics) {
            val processed = OpticsProcessor.apply(gradedBitmap, editingState.optics)
            if (gradedBitmap !== source && gradedBitmap !== processed && !gradedBitmap.isRecycled) {
                gradedBitmap.recycle()
            }
            processed
        } else {
            gradedBitmap
        }

        // Step 3: Date Stamp
        val stampedBitmap = if (needsStamp) {
            val stamped = DateStampRenderer.drawDateStamp(
                bitmap = opticsBitmap,
                timestampMs = dateStampTimestampMs,
                config = editingState.dateStampConfig,
                deviceCameraName = deviceCameraName,
                gpsCoordsText = gpsCoordsText,
            )
            if (opticsBitmap !== source && opticsBitmap !== stamped && !opticsBitmap.isRecycled) {
                opticsBitmap.recycle()
            }
            stamped
        } else {
            opticsBitmap
        }

        // Step 4: Rounded corners
        val corneredBitmap = if (needsCorners) {
            val rounded = CompositionRenderer.applyRoundedCorners(stampedBitmap, comp.cornerRadiusFraction)
            if (stampedBitmap !== source && stampedBitmap !== rounded && !stampedBitmap.isRecycled) {
                stampedBitmap.recycle()
            }
            rounded
        } else {
            stampedBitmap
        }

        // Step 5: Film frame / border + optional caption
        val finalBitmap = if (needsFrame) {
            val framed = FrameRenderer.applyFrame(
                source = corneredBitmap,
                config = editingState.frame,
                captureTimestampMs = dateStampTimestampMs,
                cameraLabel = deviceCameraName,
            )
            if (corneredBitmap !== source && corneredBitmap !== framed && !corneredBitmap.isRecycled) {
                corneredBitmap.recycle()
            }
            framed
        } else {
            corneredBitmap
        }

        return ProcessedImageResult(
            bitmap = finalBitmap,
            usedCpuFallback = usedCpuFallback,
            fallbackReason = fallbackReason,
        )
    }

    private object PassThroughPreset : FilterPreset {
        override val id: String = EditingState.ORIGINAL_PRESET_ID
        override val displayName: String = "Original"
        override val category = com.luma.camera.domain.model.FilterCategory.ORIGINAL
        override val shaderAssetPath: String? = null
        override val lutAssetPath: String? = null
        override val defaultIntensity: Float = 0f
        override val requiresTemporalHistory: Boolean = false
        override val lookProfile = com.luma.camera.domain.model.FilterLookProfile()
    }
}
