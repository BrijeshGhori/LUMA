package com.luma.camera.core.graphics

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import com.luma.camera.domain.model.DateStampConfig
import com.luma.camera.domain.model.TimerStampConfig

/**
 * Shared overlay bitmap renderer for Video Studio preview AND offline video export.
 * Reuses [DateStampRenderer.drawStampTextOnCanvas] so Date Stamps and Recording Timer Stamps
 * share identical typography, glow/shadow, outline, background, 9-anchor, and safe-margin math.
 */
object VideoOverlayRenderer {

    fun buildOverlayKey(
        dateStampEnabled: Boolean,
        dateText: String,
        dateConfig: DateStampConfig,
        timerStampEnabled: Boolean,
        timerText: String,
        timerConfig: TimerStampConfig,
    ): String = buildString {
        append(if (dateStampEnabled) "D1:" else "D0:")
        if (dateStampEnabled) {
            append(dateText)
            append('|')
            append(dateConfig.hashCode())
        }
        append(if (timerStampEnabled) ";T1:" else ";T0:")
        if (timerStampEnabled) {
            append(timerText)
            append('|')
            append(timerConfig.hashCode())
        }
    }

    fun renderInto(
        bitmap: Bitmap,
        dateStampEnabled: Boolean,
        dateText: String,
        dateConfig: DateStampConfig,
        timerStampEnabled: Boolean,
        timerText: String,
        timerConfig: TimerStampConfig,
    ) {
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()

        if (dateStampEnabled && dateText.isNotBlank()) {
            DateStampRenderer.drawStampTextOnCanvas(canvas, w, h, dateText, dateConfig)
        }
        if (timerStampEnabled && timerText.isNotBlank()) {
            DateStampRenderer.drawStampTextOnCanvas(canvas, w, h, timerText, timerConfig.toDateStampStyle())
        }
    }

    private fun TimerStampConfig.toDateStampStyle(): DateStampConfig = DateStampConfig(
        presetId = presetId,
        font = font,
        fontWeight = fontWeight,
        letterSpacingEm = letterSpacingEm,
        textAlignment = textAlignment,
        textColorArgb = textColorArgb,
        fontSizeFraction = fontSizeFraction,
        opacity = opacity,
        rotationDegrees = rotationDegrees,
        outlineEnabled = outlineEnabled,
        outlineColorArgb = outlineColorArgb,
        outlineWidthFraction = outlineWidthFraction,
        shadowEnabled = shadowEnabled,
        shadowColorArgb = shadowColorArgb,
        shadowBlurFraction = shadowBlurFraction,
        backgroundEnabled = backgroundEnabled,
        backgroundColorArgb = backgroundColorArgb,
        backgroundOpacity = backgroundOpacity,
        backgroundCornerRadiusFraction = backgroundCornerRadiusFraction,
        backgroundPaddingFraction = backgroundPaddingFraction,
        anchor = anchor,
        offsetXFraction = offsetXFraction,
        offsetYFraction = offsetYFraction,
        marginFraction = marginFraction,
    )
}
