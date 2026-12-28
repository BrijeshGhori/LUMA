package com.luma.camera.core.graphics

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import com.luma.camera.domain.model.DateStampAlignment
import com.luma.camera.domain.model.DateStampAnchor
import com.luma.camera.domain.model.DateStampConfig
import com.luma.camera.domain.model.DateStampFont
import com.luma.camera.domain.model.DateStampWeight
import kotlin.math.roundToInt

/**
 * Single authoritative Date Stamp renderer used identically across:
 * - Camera photo capture (`MediaStoreStorage.applyFilterToSavedPhoto`)
 * - Photo editor live preview (`EditorViewModel`)
 * - Full-resolution non-destructive export (`MediaStoreStorage.exportEditedPhoto`)
 *
 * Always renders proportionally to output image dimensions on a fresh mutable ARGB_8888 copy
 * (preserving alpha and never mutating the caller's source bitmap).
 */
object DateStampRenderer {

    fun drawDateStamp(
        bitmap: Bitmap,
        timestampMs: Long,
        config: DateStampConfig = DateStampConfig(),
        deviceCameraName: String = "",
        gpsCoordsText: String? = null,
        nowTimestampMs: Long = System.currentTimeMillis(),
    ): Bitmap {
        val text = config.resolveDisplayText(
            captureTimestampMs = timestampMs,
            nowTimestampMs = nowTimestampMs,
            deviceCameraName = deviceCameraName,
            gpsCoordsText = gpsCoordsText,
        )
        if (text.isBlank()) return bitmap

        val mutable = bitmap.copy(Bitmap.Config.ARGB_8888, true)
        drawStampTextOnCanvas(Canvas(mutable), mutable.width.toFloat(), mutable.height.toFloat(), text, config)
        return mutable
    }

    /**
     * Draws a styled stamp onto any existing [Canvas] (photo bitmap copy or transparent video
     * overlay bitmap) so Date Stamps and Recording Timer Stamps share 100% identical typography,
     * glow/shadow, outline, background pill, rotation, 9-anchor, and safe-margin math.
     */
    fun drawStampTextOnCanvas(
        canvas: Canvas,
        imgW: Float,
        imgH: Float,
        text: String,
        config: DateStampConfig,
    ) {
        if (text.isBlank() || imgW <= 0f || imgH <= 0f) return
        val maxDim = maxOf(imgW, imgH)
        val minDim = minOf(imgW, imgH)

        val textSize = (maxDim * config.fontSizeFraction.coerceIn(0.01f, 0.12f)).coerceAtLeast(14f)
        val typeface = resolveTypeface(config.font, config.fontWeight)
        val opacity = config.opacity.coerceIn(0f, 1f)
        val lines = text.split('\n')

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.typeface = typeface
            this.textSize = textSize
            color = applyAlpha(config.textColorArgb.toInt(), opacity)
            letterSpacing = config.letterSpacingEm.coerceIn(-0.05f, 0.5f)
            textAlign = when (config.textAlignment) {
                DateStampAlignment.LEFT -> Paint.Align.LEFT
                DateStampAlignment.CENTER -> Paint.Align.CENTER
                DateStampAlignment.RIGHT -> Paint.Align.RIGHT
            }
            if (config.fontWeight == DateStampWeight.MEDIUM) {
                isFakeBoldText = false
            }
        }

        val fm = fillPaint.fontMetrics
        val singleLineH = fm.descent - fm.ascent
        val lineGap = if (lines.size > 1) textSize * 0.22f else 0f
        var maxLineW = 0f
        for (line in lines) {
            val lineW = fillPaint.measureText(line)
            if (lineW > maxLineW) maxLineW = lineW
        }
        val textBlockH = singleLineH * lines.size + lineGap * (lines.size - 1)

        val padX = if (config.backgroundEnabled) textSize * config.backgroundPaddingFraction.coerceIn(0f, 1.5f) * 1.4f else 0f
        val padY = if (config.backgroundEnabled) textSize * config.backgroundPaddingFraction.coerceIn(0f, 1.5f) * 0.85f else 0f
        val outlineExtra = if (config.outlineEnabled) textSize * config.outlineWidthFraction.coerceIn(0.01f, 0.25f) else 0f

        val boxW = maxLineW + padX * 2f + outlineExtra
        val boxH = textBlockH + padY * 2f + outlineExtra

        // Use minDim for balanced safe margins across 1:1, 4:3, 16:9, and 2.39:1.
        val safeMargin = (minDim * config.marginFraction.coerceIn(0f, 0.20f))

        val baseLeft = when (config.anchor) {
            DateStampAnchor.TOP_LEFT, DateStampAnchor.MIDDLE_LEFT, DateStampAnchor.BOTTOM_LEFT ->
                safeMargin
            DateStampAnchor.TOP_CENTER, DateStampAnchor.CENTER, DateStampAnchor.BOTTOM_CENTER ->
                (imgW - boxW) * 0.5f
            DateStampAnchor.TOP_RIGHT, DateStampAnchor.MIDDLE_RIGHT, DateStampAnchor.BOTTOM_RIGHT ->
                imgW - safeMargin - boxW
        }
        val baseTop = when (config.anchor) {
            DateStampAnchor.TOP_LEFT, DateStampAnchor.TOP_CENTER, DateStampAnchor.TOP_RIGHT ->
                safeMargin
            DateStampAnchor.MIDDLE_LEFT, DateStampAnchor.CENTER, DateStampAnchor.MIDDLE_RIGHT ->
                (imgH - boxH) * 0.5f
            DateStampAnchor.BOTTOM_LEFT, DateStampAnchor.BOTTOM_CENTER, DateStampAnchor.BOTTOM_RIGHT ->
                imgH - safeMargin - boxH
        }

        val left = (baseLeft + config.offsetXFraction * imgW).coerceIn(0f, (imgW - boxW).coerceAtLeast(0f))
        val top = (baseTop + config.offsetYFraction * imgH).coerceIn(0f, (imgH - boxH).coerceAtLeast(0f))
        val rect = RectF(left, top, left + boxW, top + boxH)

        canvas.save()
        if (kotlin.math.abs(config.rotationDegrees) > 0.05f) {
            canvas.rotate(config.rotationDegrees.coerceIn(-45f, 45f), rect.centerX(), rect.centerY())
        }

        if (config.backgroundEnabled) {
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = applyAlpha(config.backgroundColorArgb.toInt(), config.backgroundOpacity.coerceIn(0f, 1f) * opacity)
                style = Paint.Style.FILL
            }
            val radius = (minOf(boxW, boxH) * config.backgroundCornerRadiusFraction.coerceIn(0f, 0.5f))
            canvas.drawRoundRect(rect, radius, radius, bgPaint)
        }

        val textX = when (config.textAlignment) {
            DateStampAlignment.LEFT -> rect.left + padX + outlineExtra * 0.5f
            DateStampAlignment.CENTER -> rect.centerX()
            DateStampAlignment.RIGHT -> rect.right - padX - outlineExtra * 0.5f
        }
        var baselineY = rect.top + padY + outlineExtra * 0.5f - fm.ascent

        val shadowPaint = if (config.shadowEnabled) {
            Paint(fillPaint).apply {
                val blur = (textSize * config.shadowBlurFraction.coerceIn(0.02f, 1f)).coerceAtLeast(1f)
                color = applyAlpha(config.shadowColorArgb.toInt(), 0.72f * opacity)
                setShadowLayer(blur, 0f, 0f, applyAlpha(config.shadowColorArgb.toInt(), 0.85f * opacity))
            }
        } else {
            null
        }

        val outlinePaint = if (config.outlineEnabled) {
            Paint(fillPaint).apply {
                style = Paint.Style.STROKE
                strokeWidth = (textSize * config.outlineWidthFraction.coerceIn(0.01f, 0.25f)).coerceAtLeast(1f)
                strokeJoin = Paint.Join.ROUND
                color = applyAlpha(config.outlineColorArgb.toInt(), opacity)
            }
        } else {
            null
        }

        for (line in lines) {
            if (shadowPaint != null) {
                canvas.drawText(line, textX, baselineY, shadowPaint)
            }
            if (outlinePaint != null) {
                canvas.drawText(line, textX, baselineY, outlinePaint)
            }
            canvas.drawText(line, textX, baselineY, fillPaint)
            baselineY += singleLineH + lineGap
        }

        canvas.restore()
    }

    private fun resolveTypeface(font: DateStampFont, weight: DateStampWeight): Typeface {
        val style = if (weight == DateStampWeight.BOLD) Typeface.BOLD else Typeface.NORMAL
        val base = when (font) {
            DateStampFont.DIGITAL_MONO -> Typeface.create(Typeface.MONOSPACE, style)
            DateStampFont.MONOSPACE -> Typeface.create("monospace", style)
            DateStampFont.SANS_SERIF -> Typeface.create("sans-serif", style)
            DateStampFont.SERIF -> Typeface.create(Typeface.SERIF, style)
            DateStampFont.CONDENSED -> Typeface.create("sans-serif-condensed", style)
            DateStampFont.TYPEWRITER -> Typeface.create("serif-monospace", style)
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val numericWeight = when (weight) {
                DateStampWeight.NORMAL -> 400
                DateStampWeight.MEDIUM -> 500
                DateStampWeight.BOLD -> 700
            }
            Typeface.create(base, numericWeight, false)
        } else {
            base
        }
    }

    private fun applyAlpha(argb: Int, alphaMultiplier: Float): Int {
        val origA = Color.alpha(argb)
        val outA = (origA * alphaMultiplier.coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)
        return Color.argb(outA, Color.red(argb), Color.green(argb), Color.blue(argb))
    }
}
