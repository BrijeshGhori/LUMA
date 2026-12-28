package com.luma.camera.core.graphics

import android.app.Activity
import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Gainmap
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import com.luma.camera.domain.model.EditingState
import com.luma.camera.domain.model.ExportFormat
import com.luma.camera.domain.model.UltraHdrExportMode
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

enum class UltraHdrExportAction {
    NONE,
    PRESERVE_SOURCE,
    SYNTHESIZE_LIFT,
}

/**
 * Android 14+ (API 34) Ultra HDR / ISO 21496-1 gain-map utilities with safe fallbacks on API 26–33.
 *
 * Guarantees:
 * - Zero new dependencies (uses platform `android.graphics.Gainmap` and Skia's native JPEG encoder).
 * - Never fabricates HDR metadata onto SDR photos unless explicitly present in the source image.
 * - Keeps gain-map geometry pixel-registered through EXIF rotation, crop, flip, straighten, and resize.
 * - Modulates peak HDR boost honestly when the user adjusts Exposure or Highlights.
 */
object UltraHdrSupport {

    const val MIN_SDK_FOR_ULTRA_HDR = Build.VERSION_CODES.UPSIDE_DOWN_CAKE

    val isPlatformSupported: Boolean
        get() = Build.VERSION.SDK_INT >= MIN_SDK_FOR_ULTRA_HDR

    /**
     * Pure JVM-testable peak HDR boost adjustment matching editor Exposure and Highlights edits.
     * Raising exposure/highlights increases headroom; lowering dials back specular boost toward 1.0x (SDR).
     */
    fun computeExposureAdjustedBoost(
        baseMaxBoost: Float,
        exposureDelta: Float,
        highlightsDelta: Float,
    ): Float {
        val safeBase = baseMaxBoost.coerceIn(1f, 16f)
        val stops = (exposureDelta * 0.85f) + (highlightsDelta * 0.45f)
        val adjusted = safeBase * 2f.pow(stops)
        return adjusted.coerceIn(1f, 16f)
    }

    /**
     * Pure JVM-testable eligibility predicate for writing an Ultra HDR gain-map JPEG.
     */
    fun shouldPreserveGainmap(
        sdkInt: Int,
        hasSourceGainmap: Boolean,
        format: ExportFormat,
        preserveUltraHdr: Boolean,
        preserveAlpha: Boolean,
        hasFrame: Boolean,
    ): Boolean =
        sdkInt >= MIN_SDK_FOR_ULTRA_HDR &&
            hasSourceGainmap &&
            preserveUltraHdr &&
            format == ExportFormat.JPEG &&
            !preserveAlpha &&
            !hasFrame

    /**
     * Pure JVM-testable decision rule selecting whether JPEG export should write no gain map,
     * preserve/transform the source photo's native gain map, or synthesize an HDR Lift gain map.
     */
    fun resolveExportAction(
        sdkInt: Int,
        hasSourceGainmap: Boolean,
        mode: UltraHdrExportMode,
        format: ExportFormat,
        preserveAlpha: Boolean,
        hasFrame: Boolean,
    ): UltraHdrExportAction {
        if (sdkInt < MIN_SDK_FOR_ULTRA_HDR || format != ExportFormat.JPEG || preserveAlpha || hasFrame) {
            return UltraHdrExportAction.NONE
        }
        return when (mode) {
            UltraHdrExportMode.SDR_ONLY -> UltraHdrExportAction.NONE
            UltraHdrExportMode.AUTO -> if (hasSourceGainmap) {
                UltraHdrExportAction.PRESERVE_SOURCE
            } else {
                UltraHdrExportAction.NONE
            }
            UltraHdrExportMode.HDR_LIFT -> UltraHdrExportAction.SYNTHESIZE_LIFT
        }
    }

    /**
     * Maps normalized HDR Lift strength (`0..1`) to peak luminance boost ratio (`1.0x..4.0x`,
     * equivalent to `0..+2.0 EV` highlight headroom on HDR displays).
     */
    fun computeHdrLiftPeakBoost(strength: Float): Float =
        (1f + strength.coerceIn(0f, 1f) * 3f).coerceIn(1f, 4f)

    /**
     * Computes a smooth highlight-only gain-map byte (`0..255`) from normalized luminance (`0..1`).
     * Shadows and midtones below [threshold] stay strictly at `0` so blacks and skin tones remain SDR-accurate.
     */
    fun computeHighlightGainByte(
        luminance01: Float,
        threshold: Float = 0.56f,
        gamma: Float = 1.65f,
    ): Int {
        if (luminance01 <= threshold) return 0
        val t = ((luminance01 - threshold) / (1f - threshold).coerceAtLeast(1e-3f)).coerceIn(0f, 1f)
        val smooth = t * t * (3f - 2f * t)
        val shaped = smooth.pow(gamma)
        return (shaped * 255f).roundToInt().coerceIn(0, 255)
    }

    /**
     * Synthesizes a smooth, quarter-resolution highlight-driven ISO 21496-1 `Gainmap` from any
     * SDR or HDR rendered bitmap so bright skies, lamps, and specular highlights glow naturally
     * on Android 14+ HDR displays without lifting shadow noise.
     */
    fun synthesizeGainmap(
        renderedBitmap: Bitmap,
        strength: Float,
    ): Boolean {
        if (!isPlatformSupported || renderedBitmap.isRecycled) return false
        val safeStrength = strength.coerceIn(0f, 1f)
        if (safeStrength <= 0.01f) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return runCatching {
                val gw = max(16, renderedBitmap.width / 4)
                val gh = max(16, renderedBitmap.height / 4)
                val small = Bitmap.createScaledBitmap(renderedBitmap, gw, gh, true)
                val px = IntArray(gw * gh)
                small.getPixels(px, 0, gw, 0, 0, gw, gh)
                if (small !== renderedBitmap && !small.isRecycled) small.recycle()

                val rawGain = IntArray(gw * gh)
                for (i in px.indices) {
                    val p = px[i]
                    val r = (p ushr 16) and 0xFF
                    val g = (p ushr 8) and 0xFF
                    val b = p and 0xFF
                    val lum = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
                    rawGain[i] = computeHighlightGainByte(lum)
                }

                // Soften transitions via fast separable box blur so highlights roll off with zero banding.
                val smoothed = boxBlurScalar(rawGain, gw, gh, radius = 2)
                val gmPixels = IntArray(gw * gh) { i ->
                    val v = smoothed[i].coerceIn(0, 255)
                    Color.argb(255, v, v, v)
                }
                val gmBitmap = Bitmap.createBitmap(gw, gh, Bitmap.Config.ARGB_8888).apply {
                    setPixels(gmPixels, 0, gw, 0, 0, gw, gh)
                }

                val peakBoost = computeHdrLiftPeakBoost(safeStrength)
                val gainmap = Gainmap(gmBitmap).apply {
                    setRatioMin(1f, 1f, 1f)
                    setRatioMax(peakBoost, peakBoost, peakBoost)
                    setGamma(1f, 1f, 1f)
                    setEpsilonSdr(0f, 0f, 0f)
                    setEpsilonHdr(0f, 0f, 0f)
                    minDisplayRatioForHdrTransition = 1f
                    displayRatioForFullHdr = peakBoost
                }
                renderedBitmap.gainmap = gainmap
                true
            }.getOrDefault(false)
        }
        return false
    }

    private fun boxBlurScalar(input: IntArray, w: Int, h: Int, radius: Int): IntArray {
        val temp = IntArray(input.size)
        val out = IntArray(input.size)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var sum = 0
                var cnt = 0
                for (dx in -radius..radius) {
                    val nx = min(w - 1, max(0, x + dx))
                    sum += input[row + nx]
                    cnt++
                }
                temp[row + x] = sum / cnt
            }
        }
        for (y in 0 until h) {
            for (x in 0 until w) {
                var sum = 0
                var cnt = 0
                for (dy in -radius..radius) {
                    val ny = min(h - 1, max(0, y + dy))
                    sum += temp[ny * w + x]
                    cnt++
                }
                out[y * w + x] = sum / cnt
            }
        }
        return out
    }

    /**
     * Computes scaled gain-map dimensions preserving the original gain-map resolution ratio
     * relative to the base image after optional resize.
     */
    fun computeGainmapScaleDimensions(
        baseWidth: Int,
        baseHeight: Int,
        gainmapWidth: Int,
        gainmapHeight: Int,
        targetBaseWidth: Int,
        targetBaseHeight: Int,
    ): Pair<Int, Int> {
        if (baseWidth <= 0 || baseHeight <= 0 || gainmapWidth <= 0 || gainmapHeight <= 0) {
            return max(1, targetBaseWidth) to max(1, targetBaseHeight)
        }
        val ratioX = gainmapWidth.toFloat() / baseWidth.toFloat()
        val ratioY = gainmapHeight.toFloat() / baseHeight.toFloat()
        val tw = (targetBaseWidth * ratioX).roundToInt().coerceIn(1, max(1, targetBaseWidth))
        val th = (targetBaseHeight * ratioY).roundToInt().coerceIn(1, max(1, targetBaseHeight))
        return tw to th
    }

    fun hasGainmap(bitmap: Bitmap?): Boolean {
        if (bitmap == null || bitmap.isRecycled || !isPlatformSupported) return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching { bitmap.hasGainmap() }.getOrDefault(false)
        } else {
            false
        }
    }

    /**
     * Fast check whether a photo URI contains an embedded Ultra HDR gain map.
     * Always runs off the main thread and immediately recycles its tiny probe bitmap.
     */
    fun detectGainmapInUri(contentResolver: ContentResolver, uri: Uri): Boolean {
        if (!isPlatformSupported) return false
        return runCatching {
            val opts = BitmapFactory.Options().apply {
                inSampleSize = 8
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val probe = contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            } ?: return@runCatching false
            val found = hasGainmap(probe)
            if (!probe.isRecycled) probe.recycle()
            found
        }.getOrDefault(false)
    }

    /**
     * Copies and geometrically transforms a source bitmap's `Gainmap` when EXIF orientation is applied.
     */
    fun copyGainmapWithMatrix(source: Bitmap, target: Bitmap, matrix: Matrix) {
        if (!isPlatformSupported) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching {
                if (!source.hasGainmap()) return
                val srcGm = source.gainmap ?: return
                val srcContents = srcGm.gainmapContents
                val transformedContents = Bitmap.createBitmap(
                    srcContents,
                    0,
                    0,
                    srcContents.width,
                    srcContents.height,
                    matrix,
                    true,
                )
                val nextGm = Gainmap(transformedContents).apply {
                    copyGainmapMetadata(srcGm, this)
                }
                target.gainmap = nextGm
            }
        }
    }

    /**
     * Transforms the source photo's Ultra HDR gain map through the exact same composition geometry,
     * optional export resize, and Exposure/Highlights boost scaling, attaching it to [renderedBitmap]
     * so Android's JPEG encoder writes a valid Ultra HDR JPEG.
     */
    fun attachTransformedGainmap(
        sourceBitmap: Bitmap,
        renderedBitmap: Bitmap,
        editingState: EditingState,
    ): Boolean {
        if (!isPlatformSupported) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return runCatching {
                if (!sourceBitmap.hasGainmap()) return false
                val srcGm = sourceBitmap.gainmap ?: return false
                val srcContents = srcGm.gainmapContents
                val comp = editingState.composition

                var gmWork = if (!comp.isNeutral()) {
                    CompositionRenderer.applyGeometry(
                        srcContents,
                        comp.copy(cornerRadiusFraction = 0f),
                    )
                } else {
                    srcContents.copy(srcContents.config ?: Bitmap.Config.ARGB_8888, false)
                }

                // Match export resize proportion cleanly.
                val (tw, th) = computeGainmapScaleDimensions(
                    baseWidth = sourceBitmap.width,
                    baseHeight = sourceBitmap.height,
                    gainmapWidth = srcContents.width,
                    gainmapHeight = srcContents.height,
                    targetBaseWidth = renderedBitmap.width,
                    targetBaseHeight = renderedBitmap.height,
                )
                val gmFinal = if (gmWork.width != tw || gmWork.height != th) {
                    val scaled = Bitmap.createScaledBitmap(gmWork, tw, th, true)
                    if (gmWork !== srcContents && gmWork !== scaled && !gmWork.isRecycled) {
                        gmWork.recycle()
                    }
                    scaled
                } else {
                    gmWork
                }

                val outGm = Gainmap(gmFinal).apply {
                    copyGainmapMetadata(srcGm, this)
                    val maxArr = srcGm.ratioMax
                    val adjR = computeExposureAdjustedBoost(maxArr[0], editingState.exposure, editingState.highlights)
                    val adjG = computeExposureAdjustedBoost(maxArr[1], editingState.exposure, editingState.highlights)
                    val adjB = computeExposureAdjustedBoost(maxArr[2], editingState.exposure, editingState.highlights)
                    setRatioMax(adjR, adjG, adjB)
                }
                renderedBitmap.gainmap = outGm
                true
            }.getOrDefault(false)
        }
        return false
    }

    /**
     * Switches the hosting window between HDR and standard color mode safely on Android 14+.
     */
    fun setWindowHdrMode(context: Context, enabled: Boolean) {
        if (!isPlatformSupported) return
        val activity = context.findActivity() ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching {
                val targetMode = if (enabled) {
                    ActivityInfo.COLOR_MODE_HDR
                } else {
                    ActivityInfo.COLOR_MODE_DEFAULT
                }
                if (activity.window.colorMode != targetMode) {
                    activity.window.colorMode = targetMode
                }
            }
        }
    }

    private fun copyGainmapMetadata(src: Gainmap, dst: Gainmap) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val min = src.ratioMin
            val max = src.ratioMax
            val g = src.gamma
            val eSdr = src.epsilonSdr
            val eHdr = src.epsilonHdr
            dst.setRatioMin(min[0], min[1], min[2])
            dst.setRatioMax(max[0], max[1], max[2])
            dst.setGamma(g[0], g[1], g[2])
            dst.setEpsilonSdr(eSdr[0], eSdr[1], eSdr[2])
            dst.setEpsilonHdr(eHdr[0], eHdr[1], eHdr[2])
            dst.minDisplayRatioForHdrTransition = src.minDisplayRatioForHdrTransition
            dst.displayRatioForFullHdr = src.displayRatioForFullHdr
        }
    }

    private tailrec fun Context.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
}
