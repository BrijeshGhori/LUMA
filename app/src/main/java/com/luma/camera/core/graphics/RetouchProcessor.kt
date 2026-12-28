package com.luma.camera.core.graphics

import android.graphics.Bitmap
import android.graphics.Color
import com.luma.camera.domain.model.RetouchPoint
import com.luma.camera.domain.model.RetouchState
import com.luma.camera.domain.model.RetouchStroke
import com.luma.camera.domain.model.RetouchTool
import java.util.ArrayDeque
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure-Kotlin, offline, zero-dependency processor for Phase 5 Brush Retouching:
 * - **Remove (Object Removal / Heal)**: Fast dirty-box multi-scale onion-peel + Gauss-Seidel
 *   harmonic diffusion inpainting with local boundary micro-texture blending and feathered edges.
 * - **Blur**: Soft feathered multi-pass box blur brush (approximates Gaussian blur).
 * - **Pixelate**: Global-grid-aligned mosaic block brush for privacy & creative pixelation.
 *
 * Always operates on the composed source BEFORE color grading/grain so healed areas blend seamlessly.
 */
object RetouchProcessor {

    private const val MAX_INPAINT_DIM = 320

    /**
     * Simplifies a raw gesture stroke by removing points closer than [minSpacing] (in normalized
     * coordinates) and capping length at [maxPoints] while always preserving the start and end.
     */
    fun simplifyStroke(
        rawPoints: List<RetouchPoint>,
        minSpacing: Float = 0.008f,
        maxPoints: Int = RetouchStroke.MAX_POINTS_PER_STROKE,
    ): List<RetouchPoint> {
        if (rawPoints.isEmpty()) return emptyList()
        val clamped = rawPoints.map { it.clamped() }
        if (clamped.size == 1) return clamped

        val filtered = ArrayList<RetouchPoint>(min(clamped.size, maxPoints))
        filtered.add(clamped.first())
        for (i in 1 until clamped.size - 1) {
            val prev = filtered.last()
            val cur = clamped[i]
            if (hypot(cur.x - prev.x, cur.y - prev.y) >= minSpacing) {
                filtered.add(cur)
            }
        }
        filtered.add(clamped.last())

        if (filtered.size <= maxPoints) return filtered
        // Uniformly resample while pinning first and last points.
        return List(maxPoints) { idx ->
            val t = idx.toFloat() / (maxPoints - 1).coerceAtLeast(1)
            val srcIdx = (t * (filtered.size - 1)).roundToInt().coerceIn(0, filtered.lastIndex)
            filtered[srcIdx]
        }
    }

    /**
     * Returns true if normalized coordinate `(x, y)` touches any segment of [stroke]
     * within `stroke.brushSize + hitPadding`. Used by the Eraser gesture tool.
     */
    fun hitTestStroke(
        stroke: RetouchStroke,
        x: Float,
        y: Float,
        hitPadding: Float = 0.015f,
    ): Boolean {
        val pts = stroke.points
        if (pts.isEmpty()) return false
        val threshold = stroke.brushSize + hitPadding
        if (pts.size == 1) {
            return hypot(x - pts[0].x, y - pts[0].y) <= threshold
        }
        for (i in 0 until pts.size - 1) {
            if (pointToSegmentDistance(x, y, pts[i].x, pts[i].y, pts[i + 1].x, pts[i + 1].y) <= threshold) {
                return true
            }
        }
        return false
    }

    /**
     * Pure JVM-testable object-removal solver operating on an ARGB pixel buffer and boolean mask.
     * Pixels where `mask[i] == true` are smoothly reconstructed from the surrounding unmasked
     * border via onion-peel initialization + Gauss-Seidel harmonic diffusion + subtle local
     * boundary micro-texture blending controlled by [textureStrength] (`0..1`).
     */
    fun inpaintPixels(
        srcArgb: IntArray,
        mask: BooleanArray,
        width: Int,
        height: Int,
        textureStrength: Float = 0.45f,
        iterations: Int = 28,
    ): IntArray {
        val total = width * height
        if (total == 0 || srcArgb.size < total || mask.size < total) return srcArgb.copyOf()

        val hasMasked = mask.any { it }
        if (!hasMasked) return srcArgb.copyOf()
        val hasKnown = mask.any { !it }
        if (!hasKnown) return srcArgb.copyOf()

        val outR = FloatArray(total)
        val outG = FloatArray(total)
        val outB = FloatArray(total)
        val outA = IntArray(total)
        val known = BooleanArray(total)

        // Compute average border color for safe fallback initialization & gather edge queue for BFS.
        var borderR = 0.0
        var borderG = 0.0
        var borderB = 0.0
        var borderCount = 0
        val queue = ArrayDeque<Int>()
        val inQueue = BooleanArray(total)
        val fillOrder = IntArray(total)
        var fillCount = 0

        for (i in 0 until total) {
            val p = srcArgb[i]
            outA[i] = (p ushr 24) and 0xFF
            if (!mask[i]) {
                known[i] = true
                outR[i] = ((p ushr 16) and 0xFF).toFloat()
                outG[i] = ((p ushr 8) and 0xFF).toFloat()
                outB[i] = (p and 0xFF).toFloat()
            }
        }

        // Seed BFS with masked pixels touching at least one unmasked 4-neighbor.
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val idx = row + x
                if (!mask[idx]) continue
                var touchesKnown = false
                if (x > 0 && known[idx - 1]) touchesKnown = true
                if (x < width - 1 && known[idx + 1]) touchesKnown = true
                if (y > 0 && known[idx - width]) touchesKnown = true
                if (y < height - 1 && known[idx + width]) touchesKnown = true
                if (touchesKnown) {
                    queue.add(idx)
                    inQueue[idx] = true
                }
            }
        }

        // Compute ring statistics for subtle micro-texture synthesis.
        val textureResiduals = ArrayList<Float>()
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                val idx = row + x
                if (mask[idx]) continue
                var nearMask = false
                if (x > 0 && mask[idx - 1]) nearMask = true
                if (x < width - 1 && mask[idx + 1]) nearMask = true
                if (y > 0 && mask[idx - width]) nearMask = true
                if (y < height - 1 && mask[idx + width]) nearMask = true
                if (nearMask) {
                    borderR += outR[idx]
                    borderG += outG[idx]
                    borderB += outB[idx]
                    borderCount++
                }
            }
        }
        val avgR = if (borderCount > 0) (borderR / borderCount).toFloat() else 128f
        val avgG = if (borderCount > 0) (borderG / borderCount).toFloat() else 128f
        val avgB = if (borderCount > 0) (borderB / borderCount).toFloat() else 128f

        // Sample boundary micro-texture variance (luminance deviation from local 3x3 mean).
        val texStrength = textureStrength.coerceIn(0f, 1f)
        if (texStrength > 0.05f && borderCount > 4) {
            for (y in 1 until height - 1) {
                val row = y * width
                for (x in 1 until width - 1) {
                    val idx = row + x
                    if (mask[idx]) continue
                    val near = mask[idx - 1] || mask[idx + 1] || mask[idx - width] || mask[idx + width]
                    if (!near) continue
                    var sumL = 0f
                    var cnt = 0
                    for (dy in -1..1) {
                        for (dx in -1..1) {
                            val ni = (y + dy) * width + (x + dx)
                            if (!mask[ni]) {
                                sumL += 0.2126f * outR[ni] + 0.7152f * outG[ni] + 0.0722f * outB[ni]
                                cnt++
                            }
                        }
                    }
                    if (cnt >= 3) {
                        val l = 0.2126f * outR[idx] + 0.7152f * outG[idx] + 0.0722f * outB[idx]
                        textureResiduals.add((l - sumL / cnt).coerceIn(-18f, 18f))
                    }
                }
            }
        }

        // Phase 1: Onion-peel weighted average from boundary inward.
        while (queue.isNotEmpty()) {
            val idx = queue.removeFirst()
            val x = idx % width
            val y = idx / width

            var sr = 0f; var sg = 0f; var sb = 0f; var sw = 0f
            for (dy in -1..1) {
                val ny = y + dy
                if (ny < 0 || ny >= height) continue
                for (dx in -1..1) {
                    if (dx == 0 && dy == 0) continue
                    val nx = x + dx
                    if (nx < 0 || nx >= width) continue
                    val ni = ny * width + nx
                    if (known[ni]) {
                        val w = if (dx == 0 || dy == 0) 1.0f else 0.707f
                        sr += outR[ni] * w
                        sg += outG[ni] * w
                        sb += outB[ni] * w
                        sw += w
                    } else if (mask[ni] && !inQueue[ni]) {
                        queue.add(ni)
                        inQueue[ni] = true
                    }
                }
            }

            if (sw > 0f) {
                outR[idx] = sr / sw
                outG[idx] = sg / sw
                outB[idx] = sb / sw
            } else {
                outR[idx] = avgR
                outG[idx] = avgG
                outB[idx] = avgB
            }
            known[idx] = true
            fillOrder[fillCount++] = idx
        }

        // Phase 2: Gauss-Seidel harmonic diffusion for smooth C1 transitions.
        val iters = iterations.coerceIn(4, 60)
        repeat(iters) {
            for (k in 0 until fillCount) {
                val idx = fillOrder[k]
                val x = idx % width
                val y = idx / width
                var sr = 0f; var sg = 0f; var sb = 0f; var cnt = 0
                if (x > 0) { sr += outR[idx - 1]; sg += outG[idx - 1]; sb += outB[idx - 1]; cnt++ }
                if (x < width - 1) { sr += outR[idx + 1]; sg += outG[idx + 1]; sb += outB[idx + 1]; cnt++ }
                if (y > 0) { sr += outR[idx - width]; sg += outG[idx - width]; sb += outB[idx - width]; cnt++ }
                if (y < height - 1) { sr += outR[idx + width]; sg += outG[idx + width]; sb += outB[idx + width]; cnt++ }
                if (cnt > 0) {
                    val inv = 1f / cnt
                    outR[idx] = sr * inv
                    outG[idx] = sg * inv
                    outB[idx] = sb * inv
                }
            }
        }

        // Phase 3: Blend deterministic sampled micro-texture residual so healed area matches grain.
        val result = IntArray(total)
        val hasTex = textureResiduals.size >= 8 && texStrength > 0.05f
        val texCount = textureResiduals.size
        val texGain = texStrength * 0.55f

        for (i in 0 until total) {
            if (!mask[i]) {
                result[i] = srcArgb[i]
                continue
            }
            var r = outR[i]
            var g = outG[i]
            var b = outB[i]
            if (hasTex) {
                val h = hashInt(i * 73856093 xor ((i / width) * 19349663))
                val delta = textureResiduals[h % texCount] * texGain
                r += delta
                g += delta
                b += delta
            }
            val ir = r.roundToInt().coerceIn(0, 255)
            val ig = g.roundToInt().coerceIn(0, 255)
            val ib = b.roundToInt().coerceIn(0, 255)
            result[i] = (outA[i] shl 24) or (ir shl 16) or (ig shl 8) or ib
        }
        return result
    }

    /**
     * Applies all strokes in [retouch] non-destructively onto a mutable copy of [source].
     * Returns [source] directly if [retouch] is neutral.
     */
    fun apply(source: Bitmap, retouch: RetouchState): Bitmap {
        if (retouch.isNeutral()) return source
        val w = source.width
        val h = source.height
        if (w <= 0 || h <= 0) return source

        val out = source.copy(Bitmap.Config.ARGB_8888, true)

        for (stroke in retouch.strokes) {
            if (stroke.points.isEmpty()) continue
            when (stroke.tool) {
                RetouchTool.REMOVE -> applyRemoveStroke(out, stroke)
                RetouchTool.BLUR -> applyBlurStroke(out, stroke)
                RetouchTool.PIXELATE -> applyPixelateStroke(out, stroke)
            }
        }
        return out
    }

    private fun applyRemoveStroke(target: Bitmap, stroke: RetouchStroke) {
        val w = target.width
        val h = target.height
        val shortEdge = min(w, h).toFloat()
        val radiusPx = max(4f, stroke.brushSize * shortEdge)
        val marginPx = ceil(radiusPx * 1.45f).toInt().coerceAtLeast(10)

        val bounds = computeStrokeBounds(stroke, w, h, radiusPx + marginPx) ?: return
        val bx = bounds.left
        val by = bounds.top
        val bw = bounds.width
        val bh = bounds.height
        if (bw < 3 || bh < 3) return

        val patchSrc = IntArray(bw * bh)
        target.getPixels(patchSrc, 0, bw, bx, by, bw, bh)

        // Downsample large patches for interactive speed, then smoothly composite back.
        val maxDim = max(bw, bh)
        val scale = if (maxDim > MAX_INPAINT_DIM) MAX_INPAINT_DIM.toFloat() / maxDim else 1f
        val sw = max(4, (bw * scale).roundToInt())
        val sh = max(4, (bh * scale).roundToInt())

        val workMask = buildFeatherMask(
            stroke = stroke,
            fullW = w,
            fullH = h,
            boxX = bx,
            boxY = by,
            boxW = sw,
            boxH = sh,
            scaleX = bw.toFloat() / sw,
            scaleY = bh.toFloat() / sh,
            radiusPx = radiusPx,
            softness = 0.25f,
        )
        val boolMask = BooleanArray(sw * sh) { workMask[it] > 0.25f }

        val workPixels: IntArray
        val patchBmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888).apply {
            setPixels(patchSrc, 0, bw, 0, 0, bw, bh)
        }
        val scaledBmp = if (sw != bw || sh != bh) {
            Bitmap.createScaledBitmap(patchBmp, sw, sh, true)
        } else {
            patchBmp
        }
        workPixels = IntArray(sw * sh)
        scaledBmp.getPixels(workPixels, 0, sw, 0, 0, sw, sh)

        val healedSmall = inpaintPixels(
            srcArgb = workPixels,
            mask = boolMask,
            width = sw,
            height = sh,
            textureStrength = stroke.strength * 0.65f,
            iterations = 32,
        )

        val healedBmpSmall = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888).apply {
            setPixels(healedSmall, 0, sw, 0, 0, sw, sh)
        }
        val healedFullBmp = if (sw != bw || sh != bh) {
            Bitmap.createScaledBitmap(healedBmpSmall, bw, bh, true)
        } else {
            healedBmpSmall
        }
        val healedFull = IntArray(bw * bh)
        healedFullBmp.getPixels(healedFull, 0, bw, 0, 0, bw, bh)

        // Blend healed patch through full-res feathered alpha mask so surrounding detail stays razor-sharp.
        val fullMask = buildFeatherMask(
            stroke = stroke,
            fullW = w,
            fullH = h,
            boxX = bx,
            boxY = by,
            boxW = bw,
            boxH = bh,
            scaleX = 1f,
            scaleY = 1f,
            radiusPx = radiusPx,
            softness = 0.35f,
        )
        blendOntoPatch(patchSrc, healedFull, fullMask)
        target.setPixels(patchSrc, 0, bw, bx, by, bw, bh)

        if (healedFullBmp !== healedBmpSmall) healedFullBmp.recycle()
        healedBmpSmall.recycle()
        if (scaledBmp !== patchBmp) scaledBmp.recycle()
        patchBmp.recycle()
    }

    private fun applyBlurStroke(target: Bitmap, stroke: RetouchStroke) {
        val w = target.width
        val h = target.height
        val shortEdge = min(w, h).toFloat()
        val radiusPx = max(5f, stroke.brushSize * shortEdge)
        val blurRadius = max(2, (shortEdge * (0.008f + 0.022f * stroke.strength)).roundToInt())
        val marginPx = ceil(radiusPx + blurRadius).toInt()

        val bounds = computeStrokeBounds(stroke, w, h, marginPx.toFloat()) ?: return
        val bx = bounds.left
        val by = bounds.top
        val bw = bounds.width
        val bh = bounds.height
        if (bw < 3 || bh < 3) return

        val patchSrc = IntArray(bw * bh)
        target.getPixels(patchSrc, 0, bw, bx, by, bw, bh)
        val patchBmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888).apply {
            setPixels(patchSrc, 0, bw, 0, 0, bw, bh)
        }

        // Fast smooth blur via downscale + 2-pass separable box blur + bilinear upscale.
        val downFactor = (1f + stroke.strength * 4.5f).coerceAtLeast(1.5f)
        val sw = max(4, (bw / downFactor).roundToInt())
        val sh = max(4, (bh / downFactor).roundToInt())
        val small = Bitmap.createScaledBitmap(patchBmp, sw, sh, true)
        val sp = IntArray(sw * sh)
        small.getPixels(sp, 0, sw, 0, 0, sw, sh)
        val blurredSmall = boxBlurArgb(sp, sw, sh, radius = 2)
        small.setPixels(blurredSmall, 0, sw, 0, 0, sw, sh)
        val upscaled = Bitmap.createScaledBitmap(small, bw, bh, true)
        val blurredFull = IntArray(bw * bh)
        upscaled.getPixels(blurredFull, 0, bw, 0, 0, bw, bh)

        val mask = buildFeatherMask(
            stroke = stroke,
            fullW = w,
            fullH = h,
            boxX = bx,
            boxY = by,
            boxW = bw,
            boxH = bh,
            scaleX = 1f,
            scaleY = 1f,
            radiusPx = radiusPx,
            softness = 0.45f,
        )
        blendOntoPatch(patchSrc, blurredFull, mask)
        target.setPixels(patchSrc, 0, bw, bx, by, bw, bh)

        upscaled.recycle()
        small.recycle()
        patchBmp.recycle()
    }

    private fun applyPixelateStroke(target: Bitmap, stroke: RetouchStroke) {
        val w = target.width
        val h = target.height
        val shortEdge = min(w, h).toFloat()
        val radiusPx = max(5f, stroke.brushSize * shortEdge)
        val blockSize = max(4, (shortEdge * (0.010f + 0.036f * stroke.strength)).roundToInt())

        val bounds = computeStrokeBounds(stroke, w, h, radiusPx + 4f) ?: return
        val bx = bounds.left
        val by = bounds.top
        val bw = bounds.width
        val bh = bounds.height
        if (bw < 3 || bh < 3) return

        val patchSrc = IntArray(bw * bh)
        target.getPixels(patchSrc, 0, bw, bx, by, bw, bh)
        val mosaic = IntArray(bw * bh)

        // Align blocks to global image coordinates so adjacent strokes align cleanly.
        val startTileX = floor(bx.toDouble() / blockSize).toInt() * blockSize
        val startTileY = floor(by.toDouble() / blockSize).toInt() * blockSize

        var ty = startTileY
        while (ty < by + bh) {
            val y0 = max(by, ty) - by
            val y1 = min(by + bh, ty + blockSize) - by
            var tx = startTileX
            while (tx < bx + bw) {
                val x0 = max(bx, tx) - bx
                val x1 = min(bx + bw, tx + blockSize) - bx
                if (x1 > x0 && y1 > y0) {
                    var sr = 0L; var sg = 0L; var sb = 0L; var sa = 0L; var cnt = 0L
                    for (py in y0 until y1) {
                        val row = py * bw
                        for (px in x0 until x1) {
                            val p = patchSrc[row + px]
                            sa += (p ushr 24) and 0xFF
                            sr += (p ushr 16) and 0xFF
                            sg += (p ushr 8) and 0xFF
                            sb += p and 0xFF
                            cnt++
                        }
                    }
                    val avg = Color.argb(
                        (sa / cnt).toInt(),
                        (sr / cnt).toInt(),
                        (sg / cnt).toInt(),
                        (sb / cnt).toInt(),
                    )
                    for (py in y0 until y1) {
                        val row = py * bw
                        for (px in x0 until x1) {
                            mosaic[row + px] = avg
                        }
                    }
                }
                tx += blockSize
            }
            ty += blockSize
        }

        val mask = buildFeatherMask(
            stroke = stroke,
            fullW = w,
            fullH = h,
            boxX = bx,
            boxY = by,
            boxW = bw,
            boxH = bh,
            scaleX = 1f,
            scaleY = 1f,
            radiusPx = radiusPx,
            softness = 0.14f,
        )
        blendOntoPatch(patchSrc, mosaic, mask)
        target.setPixels(patchSrc, 0, bw, bx, by, bw, bh)
    }

    private data class IntBox(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width: Int get() = (right - left).coerceAtLeast(0)
        val height: Int get() = (bottom - top).coerceAtLeast(0)
    }

    private fun computeStrokeBounds(stroke: RetouchStroke, w: Int, h: Int, pad: Float): IntBox? {
        if (stroke.points.isEmpty()) return null
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (pt in stroke.points) {
            val px = pt.x * w
            val py = pt.y * h
            if (px < minX) minX = px
            if (py < minY) minY = py
            if (px > maxX) maxX = px
            if (py > maxY) maxY = py
        }
        val left = floor((minX - pad).toDouble()).toInt().coerceIn(0, w - 1)
        val top = floor((minY - pad).toDouble()).toInt().coerceIn(0, h - 1)
        val right = ceil((maxX + pad).toDouble()).toInt().coerceIn(left + 1, w)
        val bottom = ceil((maxY + pad).toDouble()).toInt().coerceIn(top + 1, h)
        return IntBox(left, top, right, bottom)
    }

    private fun buildFeatherMask(
        stroke: RetouchStroke,
        fullW: Int,
        fullH: Int,
        boxX: Int,
        boxY: Int,
        boxW: Int,
        boxH: Int,
        scaleX: Float,
        scaleY: Float,
        radiusPx: Float,
        softness: Float,
    ): FloatArray {
        val mask = FloatArray(boxW * boxH)
        val pts = stroke.points
        val innerR = radiusPx * (1f - softness.coerceIn(0.05f, 0.9f))
        val span = (radiusPx - innerR).coerceAtLeast(1f)

        val segCount = (pts.size - 1).coerceAtLeast(0)
        val xs = FloatArray(pts.size) { pts[it].x * fullW }
        val ys = FloatArray(pts.size) { pts[it].y * fullH }

        for (y in 0 until boxH) {
            val wy = boxY + (y + 0.5f) * scaleY
            val row = y * boxW
            for (x in 0 until boxW) {
                val wx = boxX + (x + 0.5f) * scaleX
                var minDist = Float.MAX_VALUE
                if (segCount == 0) {
                    minDist = hypot(wx - xs[0], wy - ys[0])
                } else {
                    for (i in 0 until segCount) {
                        val d = pointToSegmentDistance(wx, wy, xs[i], ys[i], xs[i + 1], ys[i + 1])
                        if (d < minDist) minDist = d
                    }
                }
                if (minDist <= radiusPx) {
                    val t = ((radiusPx - minDist) / span).coerceIn(0f, 1f)
                    mask[row + x] = t * t * (3f - 2f * t) // smoothstep feather
                }
            }
        }
        return mask
    }

    private fun blendOntoPatch(dst: IntArray, effect: IntArray, mask: FloatArray) {
        for (i in dst.indices) {
            val a = mask[i]
            if (a <= 0.001f) continue
            val inv = 1f - a
            val p0 = dst[i]
            val p1 = effect[i]
            val alpha = (p0 ushr 24) and 0xFF
            val r = (((p0 ushr 16) and 0xFF) * inv + ((p1 ushr 16) and 0xFF) * a).roundToInt().coerceIn(0, 255)
            val g = (((p0 ushr 8) and 0xFF) * inv + ((p1 ushr 8) and 0xFF) * a).roundToInt().coerceIn(0, 255)
            val b = ((p0 and 0xFF) * inv + (p1 and 0xFF) * a).roundToInt().coerceIn(0, 255)
            dst[i] = (alpha shl 24) or (r shl 16) or (g shl 8) or b
        }
    }

    private fun boxBlurArgb(src: IntArray, w: Int, h: Int, radius: Int): IntArray {
        val temp = IntArray(src.size)
        val out = IntArray(src.size)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var sr = 0; var sg = 0; var sb = 0; var sa = 0; var cnt = 0
                for (dx in -radius..radius) {
                    val nx = (x + dx).coerceIn(0, w - 1)
                    val p = src[row + nx]
                    sa += (p ushr 24) and 0xFF
                    sr += (p ushr 16) and 0xFF
                    sg += (p ushr 8) and 0xFF
                    sb += p and 0xFF
                    cnt++
                }
                temp[row + x] = Color.argb(sa / cnt, sr / cnt, sg / cnt, sb / cnt)
            }
        }
        for (y in 0 until h) {
            for (x in 0 until w) {
                var sr = 0; var sg = 0; var sb = 0; var sa = 0; var cnt = 0
                for (dy in -radius..radius) {
                    val ny = (y + dy).coerceIn(0, h - 1)
                    val p = temp[ny * w + x]
                    sa += (p ushr 24) and 0xFF
                    sr += (p ushr 16) and 0xFF
                    sg += (p ushr 8) and 0xFF
                    sb += p and 0xFF
                    cnt++
                }
                out[y * w + x] = Color.argb(sa / cnt, sr / cnt, sg / cnt, sb / cnt)
            }
        }
        return out
    }

    private fun pointToSegmentDistance(
        px: Float,
        py: Float,
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
    ): Float {
        val dx = bx - ax
        val dy = by - ay
        val lenSq = dx * dx + dy * dy
        if (lenSq <= 1e-6f) return hypot(px - ax, py - ay)
        val t = (((px - ax) * dx + (py - ay) * dy) / lenSq).coerceIn(0f, 1f)
        return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }

    private fun hashInt(seed: Int): Int {
        var x = seed
        x = x xor (x ushr 16)
        x *= 0x7FEB352D
        x = x xor (x ushr 15)
        x *= 0x846CA68B.toInt()
        x = x xor (x ushr 16)
        return x and 0x7FFFFFFF
    }
}
