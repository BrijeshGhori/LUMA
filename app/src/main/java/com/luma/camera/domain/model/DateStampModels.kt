package com.luma.camera.domain.model

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

enum class DateStampCategory(val label: String) {
    RETRO_DIGITAL("Retro Digital"),
    VINTAGE_FILM("Vintage Film"),
    MINIMAL("Minimal"),
    CINEMATIC("Cinematic"),
    ANALOG("Analog"),
    DIGICAM("Digicam"),
    CUSTOM("Saved"),
}

enum class DateStampFont(val label: String) {
    DIGITAL_MONO("Digital"),
    MONOSPACE("Mono"),
    SANS_SERIF("Sans"),
    SERIF("Serif"),
    CONDENSED("Condensed"),
    TYPEWRITER("Typewriter"),
}

enum class DateStampWeight(val label: String) {
    NORMAL("Regular"),
    MEDIUM("Medium"),
    BOLD("Bold"),
}

enum class DateStampAlignment(val label: String) {
    LEFT("Left"),
    CENTER("Center"),
    RIGHT("Right"),
}

enum class DateStampSourceMode(val label: String) {
    CAPTURE_DATE("Capture"),
    CUSTOM_TEXT("Custom"),
}

enum class DateStampFormat(val label: String, val pattern: String) {
    CLASSIC_QUARTZ("'YY MM DD", "''yy  MM  dd"),
    DD_MM_YYYY("DD/MM/YYYY", "dd/MM/yyyy"),
    MM_DD_YYYY("MM/DD/YYYY", "MM/dd/yyyy"),
    YYYY_MM_DD("YYYY/MM/DD", "yyyy/MM/dd"),
    DD_DASH_MM_YYYY("DD-MM-YYYY", "dd-MM-yyyy"),
    YYYY_DASH_MM_DD("YYYY-MM-DD", "yyyy-MM-dd"),
    DD_MMM_YYYY("DD MMM YYYY", "dd MMM yyyy"),
    MMM_DD_COMMA_YYYY("MMM DD, YYYY", "MMM dd, yyyy"),
    DD_DOT_MM_YY("DD.MM.YY", "dd.MM.yy"),
    YYYY_DOT_MM_DD("YYYY.MM.DD", "yyyy.MM.dd"),
    HH_MM("HH:mm", "HH:mm"),
    HH_MM_SS("HH:mm:ss", "HH:mm:ss"),
    TIME_12H("12h AM/PM", "hh:mm a"),
    DATE_TIME_24H("Date + 24h", "dd/MM/yyyy HH:mm"),
    DATE_TIME_12H("Date + 12h", "MMM dd, yyyy hh:mm a"),
}

enum class DateStampAnchor(val label: String) {
    TOP_LEFT("TL"),
    TOP_CENTER("TC"),
    TOP_RIGHT("TR"),
    MIDDLE_LEFT("ML"),
    CENTER("C"),
    MIDDLE_RIGHT("MR"),
    BOTTOM_LEFT("BL"),
    BOTTOM_CENTER("BC"),
    BOTTOM_RIGHT("BR"),
}

/**
 * Authoritative, editable Date Stamp Studio configuration shared identically by:
 * - Camera capture (`CameraXController` / `MediaStoreStorage`)
 * - Photo editor live preview & drag positioning (`EditorViewModel` / `EditorScreen`)
 * - Full-resolution non-destructive export (`ImageProcessingPipeline` / `DateStampRenderer`)
 * - DataStore persistence (`CameraPreferencesDataStore`)
 */
data class DateStampConfig(
    val presetId: String = DEFAULT_PRESET_ID,
    val sourceMode: DateStampSourceMode = DateStampSourceMode.CAPTURE_DATE,
    val format: DateStampFormat = DateStampFormat.CLASSIC_QUARTZ,
    val customText: String = "",
    val uppercaseText: Boolean = true,
    val includeCameraName: Boolean = false,
    val cameraNameOverride: String = "",
    /** Strictly disabled by default; requires explicit user consent & runtime location permission. */
    val includeGps: Boolean = false,
    val locationText: String = "",
    val font: DateStampFont = DateStampFont.DIGITAL_MONO,
    val fontWeight: DateStampWeight = DateStampWeight.BOLD,
    val letterSpacingEm: Float = 0.06f,
    val textAlignment: DateStampAlignment = DateStampAlignment.RIGHT,
    val textColorArgb: Long = 0xFFFFA858L,
    val fontSizeFraction: Float = 0.026f,
    val opacity: Float = 0.92f,
    val rotationDegrees: Float = 0f,
    val outlineEnabled: Boolean = false,
    val outlineColorArgb: Long = 0xFF000000L,
    val outlineWidthFraction: Float = 0.08f,
    val shadowEnabled: Boolean = true,
    val shadowColorArgb: Long = 0xFFFF5C12L,
    val shadowBlurFraction: Float = 0.30f,
    val backgroundEnabled: Boolean = false,
    val backgroundColorArgb: Long = 0xFF000000L,
    val backgroundOpacity: Float = 0.55f,
    val backgroundCornerRadiusFraction: Float = 0.25f,
    val backgroundPaddingFraction: Float = 0.35f,
    val anchor: DateStampAnchor = DateStampAnchor.BOTTOM_RIGHT,
    val offsetXFraction: Float = 0f,
    val offsetYFraction: Float = 0f,
    val marginFraction: Float = 0.042f,
) {
    /**
     * Formats the final multi-line text drawn onto the photo.
     * Uses [captureTimestampMs] by default so exports match original capture time.
     */
    fun resolveDisplayText(
        captureTimestampMs: Long,
        nowTimestampMs: Long = System.currentTimeMillis(),
        deviceCameraName: String = "",
        gpsCoordsText: String? = null,
    ): String {
        val primary = when (sourceMode) {
            DateStampSourceMode.CAPTURE_DATE -> formatTimestamp(captureTimestampMs, format)
            DateStampSourceMode.CUSTOM_TEXT -> customText.trim().ifEmpty { formatTimestamp(captureTimestampMs, format) }
        }
        val lines = mutableListOf<String>()
        lines.add(if (uppercaseText && sourceMode != DateStampSourceMode.CUSTOM_TEXT) primary.uppercase(Locale.US) else primary)

        val metaParts = mutableListOf<String>()
        if (includeCameraName) {
            val cam = cameraNameOverride.trim().ifEmpty { deviceCameraName.trim() }
            if (cam.isNotEmpty()) metaParts.add(cam)
        }
        val loc = locationText.trim()
        if (loc.isNotEmpty()) {
            metaParts.add(loc)
        } else if (includeGps && !gpsCoordsText.isNullOrBlank()) {
            metaParts.add(gpsCoordsText.trim())
        }
        if (metaParts.isNotEmpty()) {
            lines.add(metaParts.joinToString(" · "))
        }
        return lines.joinToString("\n")
    }

    fun approxEquals(other: DateStampConfig, eps: Float = 1e-4f): Boolean =
        presetId == other.presetId &&
            sourceMode == other.sourceMode &&
            format == other.format &&
            customText == other.customText &&
            uppercaseText == other.uppercaseText &&
            includeCameraName == other.includeCameraName &&
            cameraNameOverride == other.cameraNameOverride &&
            includeGps == other.includeGps &&
            locationText == other.locationText &&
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
        const val DEFAULT_PRESET_ID = "classic_orange_digital"

        fun formatTimestamp(timestampMs: Long, format: DateStampFormat): String =
            SimpleDateFormat(format.pattern, Locale.US).format(Date(timestampMs))
    }
}

data class DateStampPreset(
    val id: String,
    val name: String,
    val category: DateStampCategory,
    val config: DateStampConfig,
    val isUserSaved: Boolean = false,
)
