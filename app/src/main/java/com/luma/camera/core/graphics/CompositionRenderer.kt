package com.luma.camera.core.graphics

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import com.luma.camera.domain.model.CompositionState
import com.luma.camera.domain.model.CropRect
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure-Kotlin geometry helpers + Android Bitmap renderer for Phase 3 Composition:
 * quarter-turn rotation, horizontal/vertical flip, auto-inscribed straighten rotation,
 * projective keystone perspective correction, normalized cropping, and rounded corners.
 */
object CompositionRenderer {

    /**
     * Computes the minimum uniform zoom factor needed so a rectangle of size
     * `width x height` rotated by [angleDegrees] completely fills the original frame
     * with zero empty black corners.
     */
    fun computeStraightenScale(width: Int, height: Int, angleDegrees: Float): Float {
        if (width <= 0 || height <= 0 || abs(angleDegrees) <= 0.01f) return 1f
        val rad = Math.toRadians(abs(angleDegrees).toDouble())
        val c = abs(cos(rad)).toFloat()
        val s = abs(sin(rad)).toFloat()
        val w = width.toFloat()
        val h = height.toFloat()
        val scaleW = (w * c + h * s) / w
        val scaleH = (w * s + h * c) / h
        return max(scaleW, scaleH).coerceAtLeast(1f)
    }

    /**
     * Computes the largest centered normalized [CropRect] inside `sourceWidth x sourceHeight`
     * matching [targetWidthOverHeight].
     */
    fun computeAspectCrop(sourceWidth: Int, sourceHeight: Int, targetWidthOverHeight: Float): CropRect {
        if (sourceWidth <= 0 || sourceHeight <= 0 || targetWidthOverHeight <= 0f) return CropRect.FULL
        val srcAspect = sourceWidth.toFloat() / sourceHeight.toFloat()
        return if (srcAspect > targetWidthOverHeight) {
            val wFrac = (targetWidthOverHeight / srcAspect).coerceIn(CropRect.MIN_SIZE, 1f)
            val pad = (1f - wFrac) * 0.5f
            CropRect(left = pad, top = 0f, right = 1f - pad, bottom = 1f)
        } else {
            val hFrac = (srcAspect / targetWidthOverHeight).coerceIn(CropRect.MIN_SIZE, 1f)
            val pad = (1f - hFrac) * 0.5f
            CropRect(left = 0f, top = pad, right = 1f, bottom = 1f - pad)
        }
    }

    /**
     * Computes output dimensions after applying [resizeMaxLongEdge] while preserving aspect ratio.
     */
    fun computeResizedDimensions(width: Int, height: Int, resizeMaxLongEdge: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0 || resizeMaxLongEdge <= 0) return width to height
        val longEdge = max(width, height)
        if (longEdge <= resizeMaxLongEdge) return width to height
        val scale = resizeMaxLongEdge.toFloat() / longEdge.toFloat()
        return (width * scale).roundToInt().coerceAtLeast(1) to (height * scale).roundToInt().coerceAtLeast(1)
    }

    /**
     * Applies rotation, flip, straighten, perspective keystone, and crop (all except rounded corners,
     * which run after color grading & date stamps so corners never get tinted or stamped over).
     */
    fun applyGeometry(source: Bitmap, state: CompositionState): Bitmap {
        var current = source
        val turns = state.normalizedQuarterTurns
        if (turns != 0 || state.flipHorizontal || state.flipVertical) {
            val m = Matrix().apply {
                val cx = current.width / 2f
                val cy = current.height / 2f
                postTranslate(-cx, -cy)
                if (state.flipHorizontal || state.flipVertical) {
                    postScale(if (state.flipHorizontal) -1f else 1f, if (state.flipVertical) -1f else 1f)
                }
                if (turns != 0) {
                    postRotate(turns * 90f)
                }
            }
            val rotated = Bitmap.createBitmap(current, 0, 0, current.width, current.height, m, true)
            if (current !== source && current !== rotated && !current.isRecycled) current.recycle()
            current = rotated
        }

        // Straighten with auto-inscribed scale so no blank triangles appear.
        if (abs(state.straightenDegrees) > 0.05f) {
            val w = current.width
            val h = current.height
            val scale = computeStraightenScale(w, h, state.straightenDegrees)
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val m = Matrix().apply {
                postTranslate(-w / 2f, -h / 2f)
                postRotate(state.straightenDegrees)
                postScale(scale, scale)
                postTranslate(w / 2f, h / 2f)
            }
            canvas.drawBitmap(current, m, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            if (current !== source && current !== out && !current.isRecycled) current.recycle()
            current = out
        }

        // Projective keystone homography via Matrix.setPolyToPoly.
        if (abs(state.perspectiveX) > 0.01f || abs(state.perspectiveY) > 0.01f) {
            val w = current.width.toFloat()
            val h = current.height.toFloat()
            val maxShiftX = w * 0.14f
            val maxShiftY = h * 0.14f
            val px = state.perspectiveX.coerceIn(-1f, 1f) * maxShiftX
            val py = state.perspectiveY.coerceIn(-1f, 1f) * maxShiftY

            // Expand outward on the pinched edge so the image always fills the frame cleanly.
            val src = floatArrayOf(
                0f, 0f,
                w, 0f,
                w, h,
                0f, h,
            )
            val dst = floatArrayOf(
                -py.coerceAtLeast(0f), -px.coerceAtLeast(0f),
                w + py.coerceAtLeast(0f), -(-px).coerceAtLeast(0f),
                w + (-py).coerceAtLeast(0f), h + (-px).coerceAtLeast(0f),
                -(-py).coerceAtLeast(0f), h + px.coerceAtLeast(0f),
            )
            val polyMatrix = Matrix()
            if (polyMatrix.setPolyToPoly(src, 0, dst, 0, 4)) {
                val out = Bitmap.createBitmap(current.width, current.height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(out)
                canvas.drawBitmap(current, polyMatrix, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
                if (current !== source && current !== out && !current.isRecycled) current.recycle()
                current = out
            }
        }

        // Normalized crop extraction.
        if (!state.crop.isFull()) {
            val c = state.crop.clamped()
            val x = (c.left * current.width).roundToInt().coerceIn(0, current.width - 1)
            val y = (c.top * current.height).roundToInt().coerceIn(0, current.height - 1)
            val cw = (c.widthFraction * current.width).roundToInt().coerceIn(1, current.width - x)
            val ch = (c.heightFraction * current.height).roundToInt().coerceIn(1, current.height - y)
            val cropped = Bitmap.createBitmap(current, x, y, cw, ch)
            if (current !== source && current !== cropped && !current.isRecycled) current.recycle()
            current = cropped
        }

        return current
    }

    /**
     * Masks rounded corners cleanly onto an ARGB_8888 transparent canvas.
     * JPEG exports will composite onto a dark/matte background inside [FrameRenderer] or exporter.
     */
    fun applyRoundedCorners(source: Bitmap, cornerRadiusFraction: Float): Bitmap {
        val frac = cornerRadiusFraction.coerceIn(0f, 0.25f)
        if (frac <= 0.001f) return source
        val w = source.width
        val h = source.height
        val radius = min(w, h) * frac
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val path = Path().apply {
            addRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), radius, radius, Path.Direction.CW)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawPath(path, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(source, 0f, 0f, paint)
        paint.xfermode = null
        return out
    }
}
