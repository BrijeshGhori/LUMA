package com.luma.camera.domain.model

import java.util.Locale
import kotlin.math.abs

enum class TimerStampFormat(val label: String) {
    MM_SS("MM:SS"),
    HH_MM_SS("HH:MM:SS"),
    MM_SS_MS("MM:SS.ms"),
    HH_MM_SS_MS("HH:MM:SS.ms"),
}

enum class TimerTimelineMode(val label: String) {
    CLIP_RELATIVE("Clip Start"),
    ORIGINAL_TIMELINE("Original"),
}

enum class TimerUpdateInterval(val label: String, val intervalMs: Long) {
    EVERY_1S("1.0s", 1000L),
    EVERY_250MS("0.25s", 250L),
    EVERY_100MS("0.1s", 100L),
    EVERY_FRAME("30fps", 33L),
}

enum class VideoExportQuality(val label: String, val maxLongEdgePx: Int) {
    SOURCE("Source", 0),
    FHD_1080P("1080p", 1920),
    HD_720P("720p", 1280),
}

/**
 * Editable configuration for the Video Studio elapsed Recording Timer overlay.
 * Shares typography, colour, outline, shadow, background, and 9-anchor placement semantics
 * with [DateStampConfig] so both overlays can be styled consistently or independently.
 */
data class TimerStampConfig(
    val presetId: String = "timer_retro_orange",
    val format: TimerStampFormat = TimerStampFormat.HH_MM_SS,
    val timelineMode: TimerTimelineMode = TimerTimelineMode.CLIP_RELATIVE,
    val updateInterval: TimerUpdateInterval = TimerUpdateInterval.EVERY_1S,
    val prefix: String = "REC ",
    val font: DateStampFont = DateStampFont.DIGITAL_MONO,
    val fontWeight: DateStampWeight = DateStampWeight.BOLD,
    val letterSpacingEm: Float = 0.08f,
    val textAlignment: DateStampAlignment = DateStampAlignment.LEFT,
    val textColorArgb: Long = 0xFFFFA858L,
    val fontSizeFraction: Float = 0.025f,
    val opacity: Float = 0.94f,
    val rotationDegrees: Float = 0f,
    val outlineEnabled: Boolean = false,
    val outlineColorArgb: Long = 0xFF000000L,
    val outlineWidthFraction: Float = 0.08f,
    val shadowEnabled: Boolean = true,
    val shadowColorArgb: Long = 0xFFFF5C12L,
    val shadowBlurFraction: Float = 0.28f,
    val backgroundEnabled: Boolean = false,
    val backgroundColorArgb: Long = 0xFF000000L,
    val backgroundOpacity: Float = 0.55f,
    val backgroundCornerRadiusFraction: Float = 0.25f,
    val backgroundPaddingFraction: Float = 0.32f,
    val anchor: DateStampAnchor = DateStampAnchor.TOP_LEFT,
    val offsetXFraction: Float = 0f,
    val offsetYFraction: Float = 0f,
    val marginFraction: Float = 0.042f,
) {
    /**
     * Formats [rawVideoPositionMs] respecting [timelineMode] and [trimStartMs],
     * quantized to [updateInterval] so preview and export stay frame-consistent.
     */
    fun resolveDisplayText(
        rawVideoPositionMs: Long,
        trimStartMs: Long = 0L,
    ): String {
        val baseMs = when (timelineMode) {
            TimerTimelineMode.CLIP_RELATIVE -> (rawVideoPositionMs - trimStartMs).coerceAtLeast(0L)
            TimerTimelineMode.ORIGINAL_TIMELINE -> rawVideoPositionMs.coerceAtLeast(0L)
        }
        val bucketMs = updateInterval.intervalMs.coerceAtLeast(1L)
        val quantizedMs = (baseMs / bucketMs) * bucketMs
        val formatted = formatTimer(quantizedMs, format)
        val cleanPrefix = prefix
        return if (cleanPrefix.isEmpty()) formatted else "$cleanPrefix$formatted"
    }

    fun approxEquals(other: TimerStampConfig, eps: Float = 1e-4f): Boolean =
        presetId == other.presetId &&
            format == other.format &&
            timelineMode == other.timelineMode &&
            updateInterval == other.updateInterval &&
            prefix == other.prefix &&
            font == other.font &&
            fontWeight == other.fontWeight &&
            abs(letterSpacingEm - other.letterSpacingEm) <= eps &&
            textAlignment == other.textAlignment &&
            textColorArgb == other.textColorArgb &&
            abs(fontSizeFraction - other.fontSizeFraction) <= eps &&
            abs(opacity - other.opacity) <= eps &&
            abs(rotationDegrees - other.rotationDegrees) <= eps &&
            outlineEnabled == other.outlineEnabled &&
            outlineColorArgb == other.outlineColorArgb &&
            abs(outlineWidthFraction - other.outlineWidthFraction) <= eps &&
            shadowEnabled == other.shadowEnabled &&
            shadowColorArgb == other.shadowColorArgb &&
            abs(shadowBlurFraction - other.shadowBlurFraction) <= eps &&
            backgroundEnabled == other.backgroundEnabled &&
            backgroundColorArgb == other.backgroundColorArgb &&
            abs(backgroundOpacity - other.backgroundOpacity) <= eps &&
            abs(backgroundCornerRadiusFraction - other.backgroundCornerRadiusFraction) <= eps &&
            abs(backgroundPaddingFraction - other.backgroundPaddingFraction) <= eps &&
            anchor == other.anchor &&
            abs(offsetXFraction - other.offsetXFraction) <= eps &&
            abs(offsetYFraction - other.offsetYFraction) <= eps &&
            abs(marginFraction - other.marginFraction) <= eps

    companion object {
        fun formatTimer(elapsedMs: Long, format: TimerStampFormat): String {
            val safe = elapsedMs.coerceAtLeast(0L)
            val totalSeconds = safe / 1000L
            val millis = safe % 1000L
            val hours = totalSeconds / 3600L
            val minutes = (totalSeconds % 3600L) / 60L
            val totalMinutes = totalSeconds / 60L
            val seconds = totalSeconds % 60L
            return when (format) {
                TimerStampFormat.MM_SS ->
                    String.format(Locale.US, "%02d:%02d", totalMinutes, seconds)
                TimerStampFormat.HH_MM_SS ->
                    String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
                TimerStampFormat.MM_SS_MS ->
                    String.format(Locale.US, "%02d:%02d.%03d", totalMinutes, seconds, millis)
                TimerStampFormat.HH_MM_SS_MS ->
                    String.format(Locale.US, "%02d:%02d:%02d.%03d", hours, minutes, seconds, millis)
            }
        }

        val presets: List<Pair<String, TimerStampConfig>> = listOf(
            "Retro Orange" to TimerStampConfig(
                presetId = "timer_retro_orange",
                prefix = "REC ",
                format = TimerStampFormat.HH_MM_SS,
                font = DateStampFont.DIGITAL_MONO,
                fontWeight = DateStampWeight.BOLD,
                textColorArgb = 0xFFFFA858L,
                shadowEnabled = true,
                shadowColorArgb = 0xFFFF5C12L,
                backgroundEnabled = false,
            ),
            "Red LCD" to TimerStampConfig(
                presetId = "timer_red_lcd",
                prefix = "● ",
                format = TimerStampFormat.HH_MM_SS,
                font = DateStampFont.DIGITAL_MONO,
                fontWeight = DateStampWeight.BOLD,
                textColorArgb = 0xFFFF4D3AL,
                shadowEnabled = true,
                shadowColorArgb = 0xFFCC1F0CL,
                backgroundEnabled = false,
            ),
            "Yellow Digicam" to TimerStampConfig(
                presetId = "timer_yellow_digicam",
                prefix = "TC ",
                format = TimerStampFormat.MM_SS_MS,
                updateInterval = TimerUpdateInterval.EVERY_100MS,
                font = DateStampFont.MONOSPACE,
                fontWeight = DateStampWeight.BOLD,
                textColorArgb = 0xFFFFE066L,
                shadowEnabled = true,
                shadowColorArgb = 0xFF8C6200L,
                backgroundEnabled = false,
            ),
            "White Minimal" to TimerStampConfig(
                presetId = "timer_white_minimal",
                prefix = "",
                format = TimerStampFormat.MM_SS,
                font = DateStampFont.SANS_SERIF,
                fontWeight = DateStampWeight.MEDIUM,
                letterSpacingEm = 0.05f,
                textColorArgb = 0xFFF5F3EEL,
                shadowEnabled = false,
                backgroundEnabled = true,
                backgroundColorArgb = 0xFF000000L,
                backgroundOpacity = 0.50f,
            ),
            "Green Digital" to TimerStampConfig(
                presetId = "timer_green_digital",
                prefix = "REC ",
                format = TimerStampFormat.HH_MM_SS,
                font = DateStampFont.DIGITAL_MONO,
                fontWeight = DateStampWeight.BOLD,
                textColorArgb = 0xFF66FF88L,
                shadowEnabled = true,
                shadowColorArgb = 0xFF18AA3EL,
                backgroundEnabled = true,
                backgroundColorArgb = 0xFF0A140CL,
                backgroundOpacity = 0.55f,
            ),
        )
    }
}

/**
 * Single authoritative editing state for LUMA Video Studio.
 * Reuses [EditingState] for all filters, `.cube` LUTs, colour grading, and Date Stamp config.
 */
data class VideoEditingState(
    val filterState: EditingState = EditingState(),
    val sourceDurationMs: Long = 0L,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = 0L,
    val isMuted: Boolean = false,
    val volume: Float = 1f,
    val timerStampEnabled: Boolean = false,
    val timerStampConfig: TimerStampConfig = TimerStampConfig(),
    /** `null` preserves the source video's native aspect ratio. */
    val outputAspectRatio: AspectRatioOption? = null,
    val exportQuality: VideoExportQuality = VideoExportQuality.SOURCE,
) {
    val effectiveTrimEndMs: Long
        get() = if (trimEndMs > trimStartMs) trimEndMs else sourceDurationMs

    val trimmedDurationMs: Long
        get() = (effectiveTrimEndMs - trimStartMs).coerceAtLeast(0L)

    fun hasVisualFilterEffect(): Boolean =
        filterState.copy(dateStampEnabled = false).hasAnyVisualEffect()

    fun hasOverlayEffect(): Boolean =
        filterState.dateStampEnabled || timerStampEnabled

    fun requiresAudioReencode(sourceHasAudio: Boolean): Boolean =
        sourceHasAudio && !isMuted && abs(volume - 1f) > 0.02f

    /**
     * Lossless stream-copy is safe whenever no pixel rendering, aspect crop, downscale,
     * overlay compositing, or audio gain adjustment is requested.
     */
    fun canStreamCopy(sourceHasAudio: Boolean): Boolean =
        !hasVisualFilterEffect() &&
            !hasOverlayEffect() &&
            outputAspectRatio == null &&
            exportQuality == VideoExportQuality.SOURCE &&
            !requiresAudioReencode(sourceHasAudio)

    fun hasChangesComparedTo(other: VideoEditingState, eps: Float = 1e-4f): Boolean =
        filterState.hasChangesComparedTo(other.filterState, eps) ||
            trimStartMs != other.trimStartMs ||
            effectiveTrimEndMs != other.effectiveTrimEndMs ||
            isMuted != other.isMuted ||
            abs(volume - other.volume) > eps ||
            timerStampEnabled != other.timerStampEnabled ||
            !timerStampConfig.approxEquals(other.timerStampConfig, eps) ||
            outputAspectRatio != other.outputAspectRatio ||
            exportQuality != other.exportQuality
}

data class VideoOutputSpec(
    val width: Int,
    val height: Int,
    val cropScaleX: Float,
    val cropScaleY: Float,
) {
    companion object {
        fun resolve(
            displayWidth: Int,
            displayHeight: Int,
            targetAspectRatio: AspectRatioOption?,
            exportQuality: VideoExportQuality,
        ): VideoOutputSpec {
            val safeW = displayWidth.coerceAtLeast(2)
            val safeH = displayHeight.coerceAtLeast(2)
            val targetRatio = targetAspectRatio?.let { ratioFor(it, isPortrait = safeH > safeW) }
            val (cropW, cropH, scaleX, scaleY) = if (targetRatio != null) {
                val srcRatio = safeW.toFloat() / safeH.toFloat()
                if (abs(srcRatio - targetRatio) < 0.01f) {
                    Quad(safeW, safeH, 1f, 1f)
                } else if (srcRatio > targetRatio) {
                    val outW = evenAtLeastTwo((safeH * targetRatio))
                    Quad(outW, evenAtLeastTwo(safeH.toFloat()), outW.toFloat() / safeW.toFloat(), 1f)
                } else {
                    val outH = evenAtLeastTwo((safeW / targetRatio))
                    Quad(evenAtLeastTwo(safeW.toFloat()), outH, 1f, outH.toFloat() / safeH.toFloat())
                }
            } else {
                Quad(evenAtLeastTwo(safeW.toFloat()), evenAtLeastTwo(safeH.toFloat()), 1f, 1f)
            }

            val maxEdge = exportQuality.maxLongEdgePx
            val longEdge = maxOf(cropW, cropH)
            return if (maxEdge > 0 && longEdge > maxEdge) {
                val s = maxEdge.toFloat() / longEdge.toFloat()
                VideoOutputSpec(
                    width = evenAtLeastTwo(cropW * s),
                    height = evenAtLeastTwo(cropH * s),
                    cropScaleX = scaleX,
                    cropScaleY = scaleY,
                )
            } else {
                VideoOutputSpec(cropW, cropH, scaleX, scaleY)
            }
        }

        private fun ratioFor(option: AspectRatioOption, isPortrait: Boolean): Float = when (option) {
            AspectRatioOption.RATIO_1_1 -> 1f
            AspectRatioOption.RATIO_4_3 -> if (isPortrait) 3f / 4f else 4f / 3f
            AspectRatioOption.RATIO_16_9 -> if (isPortrait) 9f / 16f else 16f / 9f
            AspectRatioOption.RATIO_2_39_1 -> 2.39f
        }

        private fun evenAtLeastTwo(value: Float): Int {
            val rounded = kotlin.math.round(value / 2f).toInt() * 2
            return rounded.coerceAtLeast(2)
        }

        private data class Quad(val w: Int, val h: Int, val sx: Float, val sy: Float)
    }
}
