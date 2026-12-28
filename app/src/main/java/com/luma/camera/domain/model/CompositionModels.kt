package com.luma.camera.domain.model

import kotlin.math.abs

enum class CropAspectPreset(val label: String, val widthOverHeight: Float?) {
    ORIGINAL("Orig", null),
    FREE("Free", null),
    R_1_1("1:1", 1f),
    R_4_3("4:3", 4f / 3f),
    R_3_2("3:2", 3f / 2f),
    R_4_5("4:5", 4f / 5f),
    R_16_9("16:9", 16f / 9f),
    R_2_39_1("2.39:1", 2.39f),
}

/**
 * Normalized crop rectangle inside the post-rotation/straighten image frame (`0..1`).
 */
data class CropRect(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
) {
    val widthFraction: Float get() = (right - left).coerceAtLeast(MIN_SIZE)
    val heightFraction: Float get() = (bottom - top).coerceAtLeast(MIN_SIZE)

    fun isFull(eps: Float = EPS): Boolean =
        abs(left) <= eps && abs(top) <= eps && abs(right - 1f) <= eps && abs(bottom - 1f) <= eps

    fun clamped(): CropRect {
        val l = left.coerceIn(0f, 1f - MIN_SIZE)
        val t = top.coerceIn(0f, 1f - MIN_SIZE)
        val r = right.coerceIn(l + MIN_SIZE, 1f)
        val b = bottom.coerceIn(t + MIN_SIZE, 1f)
        return CropRect(l, t, r, b)
    }

    fun approxEquals(other: CropRect, eps: Float = EPS): Boolean =
        abs(left - other.left) <= eps &&
            abs(top - other.top) <= eps &&
            abs(right - other.right) <= eps &&
            abs(bottom - other.bottom) <= eps

    companion object {
        const val EPS = 1e-3f
        const val MIN_SIZE = 0.12f
        val FULL = CropRect(0f, 0f, 1f, 1f)
    }
}

/**
 * Non-destructive geometry state applied deterministically before color grading
 * (so vignettes, light leaks, grain, and stamps align with the final composition).
 */
data class CompositionState(
    val crop: CropRect = CropRect.FULL,
    val aspectPreset: CropAspectPreset = CropAspectPreset.ORIGINAL,
    val rotationQuarterTurns: Int = 0,     // 0, 1, 2, 3 (90° CW steps)
    val straightenDegrees: Float = 0f,     // -45..+45°
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val perspectiveX: Float = 0f,          // -1..+1 horizontal keystone
    val perspectiveY: Float = 0f,          // -1..+1 vertical keystone
    val cornerRadiusFraction: Float = 0f,  // 0..0.25 of short edge
) {
    val normalizedQuarterTurns: Int
        get() = ((rotationQuarterTurns % 4) + 4) % 4

    fun isNeutral(eps: Float = 1e-4f): Boolean =
        crop.isFull() &&
            normalizedQuarterTurns == 0 &&
            abs(straightenDegrees) <= eps &&
            !flipHorizontal &&
            !flipVertical &&
            abs(perspectiveX) <= eps &&
            abs(perspectiveY) <= eps &&
            cornerRadiusFraction <= eps

    fun approxEquals(other: CompositionState, eps: Float = 1e-4f): Boolean =
        crop.approxEquals(other.crop) &&
            aspectPreset == other.aspectPreset &&
            normalizedQuarterTurns == other.normalizedQuarterTurns &&
            abs(straightenDegrees - other.straightenDegrees) <= eps &&
            flipHorizontal == other.flipHorizontal &&
            flipVertical == other.flipVertical &&
            abs(perspectiveX - other.perspectiveX) <= eps &&
            abs(perspectiveY - other.perspectiveY) <= eps &&
            abs(cornerRadiusFraction - other.cornerRadiusFraction) <= eps

    companion object {
        val NEUTRAL = CompositionState()
    }
}

enum class FrameCategory(val label: String) {
    ALL("All"),
    CLASSIC("Classic"),
    FILM("35mm & Film"),
    CINEMATIC("Cinema"),
    DIGITAL("Digital"),
    VINTAGE("Vintage"),
    CREATIVE("Creative"),
}

/**
 * Classifies whether a frame reproduces documented physical dimensions,
 * draws inspiration from classic analog formats, or is an original LUMA design.
 */
enum class FrameAuthenticity(val badge: String) {
    FORMAT_REPRODUCTION("FORMAT"),
    INSPIRED("INSPIRED"),
    LUMA_ORIGINAL("LUMA"),
}

enum class FrameTexture(val label: String) {
    NONE("Smooth"),
    PAPER("Paper"),
    GRAIN("Grain"),
    MARBLE("Marble"),
    BRUSHED_METAL("Metal"),
    VINTAGE_LINEN("Linen"),
}

enum class FrameCaptionPosition(val label: String) {
    BOTTOM_CENTER("Bottom"),
    BOTTOM_LEFT("Bot Left"),
    BOTTOM_RIGHT("Bot Right"),
    TOP_CENTER("Top"),
}

enum class FrameStyle(
    val label: String,
    val category: FrameCategory,
    val defaultColorArgb: Long,
    val defaultBorder: Float,
    val aspectLabel: String = "Auto",
    val authenticity: FrameAuthenticity = FrameAuthenticity.LUMA_ORIGINAL,
    val defaultSecondaryArgb: Long = 0xFFD4AF37L,
    val defaultBackgroundArgb: Long = 0xFF0E0E10L,
    val defaultPadding: Float = 0f,
    val defaultInnerBorder: Float = 0f,
    val defaultOuterBorder: Float = 0f,
    val defaultCornerRadius: Float = 0f,
    val defaultTexture: FrameTexture = FrameTexture.NONE,
    val defaultShadow: Float = 0f,
    val defaultGrain: Float = 0f,
) {
    // Existing styles (preserved verbatim for backwards compatibility)
    NONE("None", FrameCategory.CLASSIC, 0xFFF7F5F0L, 0.06f, aspectLabel = "Orig", authenticity = FrameAuthenticity.LUMA_ORIGINAL),
    MINIMAL_WHITE("White", FrameCategory.CLASSIC, 0xFFF8F7F4L, 0.055f, aspectLabel = "Auto", authenticity = FrameAuthenticity.LUMA_ORIGINAL),
    MINIMAL_BLACK("Black", FrameCategory.CLASSIC, 0xFF0C0C0EL, 0.055f, aspectLabel = "Auto", authenticity = FrameAuthenticity.LUMA_ORIGINAL),
    POLAROID("Instant", FrameCategory.FILM, 0xFFF5F2EBL, 0.057f, aspectLabel = "1:1", authenticity = FrameAuthenticity.FORMAT_REPRODUCTION, defaultShadow = 0.22f, defaultTexture = FrameTexture.PAPER),
    CONTACT_SHEET("Film Strip", FrameCategory.FILM, 0xFF0B0A09L, 0.229f, aspectLabel = "3:2", authenticity = FrameAuthenticity.FORMAT_REPRODUCTION, defaultSecondaryArgb = 0xFFDAAE66L),
    CINEMA_MATTE("Cinema", FrameCategory.CINEMATIC, 0xFF050506L, 0.08f, aspectLabel = "2.39:1", authenticity = FrameAuthenticity.INSPIRED),
    WARM_CREAM("Archival", FrameCategory.VINTAGE, 0xFFEFE6D6L, 0.065f, aspectLabel = "Auto", authenticity = FrameAuthenticity.INSPIRED, defaultTexture = FrameTexture.PAPER, defaultGrain = 0.08f),

    // Classic & Minimal (7)
    THIN_WHITE("Thin White", FrameCategory.CLASSIC, 0xFFFAF9F6L, 0.022f, aspectLabel = "Auto", authenticity = FrameAuthenticity.LUMA_ORIGINAL),
    THIN_BLACK("Thin Black", FrameCategory.CLASSIC, 0xFF0B0B0DL, 0.022f, aspectLabel = "Auto", authenticity = FrameAuthenticity.LUMA_ORIGINAL),
    DOUBLE_LINE("Double Line", FrameCategory.CLASSIC, 0xFFF7F5F0L, 0.065f, aspectLabel = "Auto", authenticity = FrameAuthenticity.LUMA_ORIGINAL, defaultSecondaryArgb = 0xFF222226L, defaultInnerBorder = 0.004f, defaultOuterBorder = 0.004f, defaultPadding = 0.025f),
    GALLERY_FRAME("Gallery", FrameCategory.CLASSIC, 0xFFF8F6F2L, 0.09f, aspectLabel = "Auto", authenticity = FrameAuthenticity.INSPIRED, defaultSecondaryArgb = 0xFF1D1D20L, defaultPadding = 0.03f, defaultInnerBorder = 0.004f, defaultOuterBorder = 0.018f, defaultShadow = 0.32f, defaultTexture = FrameTexture.PAPER),
    MINIMAL_WHITE_MAT("White Mat", FrameCategory.CLASSIC, 0xFFFDFCFAL, 0.11f, aspectLabel = "Auto", authenticity = FrameAuthenticity.INSPIRED, defaultSecondaryArgb = 0xFFE2DFD8L, defaultInnerBorder = 0.003f, defaultShadow = 0.16f, defaultTexture = FrameTexture.PAPER),
    MINIMAL_BLACK_MAT("Black Mat", FrameCategory.CLASSIC, 0xFF0D0D10L, 0.11f, aspectLabel = "Auto", authenticity = FrameAuthenticity.INSPIRED, defaultSecondaryArgb = 0xFF2E2E34L, defaultInnerBorder = 0.003f, defaultShadow = 0.25f),
    ROUNDED_POLAROID("Round Instant", FrameCategory.CLASSIC, 0xFFF6F3ECL, 0.057f, aspectLabel = "1:1", authenticity = FrameAuthenticity.INSPIRED, defaultCornerRadius = 0.045f, defaultShadow = 0.25f, defaultTexture = FrameTexture.PAPER),

    // Film & Analog (8 — exact ISO 1007 / KS-1870 / ISO 732 / ISO 1755 / SX-70 proportions)
    KODAK_PORTRA_400("Warm CN-400", FrameCategory.FILM, 0xFF0E0C0AL, 0.229f, aspectLabel = "3:2", authenticity = FrameAuthenticity.FORMAT_REPRODUCTION, defaultSecondaryArgb = 0xFFE6A84AL, defaultGrain = 0.06f),
    KODAK_GOLD_200("Amber GD-200", FrameCategory.FILM, 0xFF120E09L, 0.229f, aspectLabel = "3:2", authenticity = FrameAuthenticity.FORMAT_REPRODUCTION, defaultSecondaryArgb = 0xFFF0B43CL, defaultGrain = 0.07f),
    FUJIFILM_FRAME("Cool SP-400", FrameCategory.FILM, 0xFF09100EL, 0.229f, aspectLabel = "3:2", authenticity = FrameAuthenticity.FORMAT_REPRODUCTION, defaultSecondaryArgb = 0xFF63C488L, defaultGrain = 0.06f),
    NEGATIVE_35MM("35mm C-41 Neg", FrameCategory.FILM, 0xFF472816L, 0.229f, aspectLabel = "3:2", authenticity = FrameAuthenticity.FORMAT_REPRODUCTION, defaultSecondaryArgb = 0xFFE8A45BL, defaultGrain = 0.09f),
    MEDIUM_FORMAT_120("120 Medium Fmt", FrameCategory.FILM, 0xFF0C0C0DL, 0.052f, aspectLabel = "6×7", authenticity = FrameAuthenticity.FORMAT_REPRODUCTION, defaultSecondaryArgb = 0xFFD9C59EL, defaultPadding = 0.010f, defaultGrain = 0.05f),
    VINTAGE_CONTACT_SHEET("Contact Sheet", FrameCategory.FILM, 0xFF0E0E10L, 0.21f, aspectLabel = "3:2", authenticity = FrameAuthenticity.INSPIRED, defaultSecondaryArgb = 0xFFE0743EL, defaultInnerBorder = 0.004f, defaultGrain = 0.08f),
    RETRO_SLIDE_MOUNT("2×2 Slide Mount", FrameCategory.FILM, 0xFFECE7DBL, 0.145f, aspectLabel = "35×23", authenticity = FrameAuthenticity.FORMAT_REPRODUCTION, defaultSecondaryArgb = 0xFF8C8578L, defaultInnerBorder = 0.006f, defaultCornerRadius = 0.038f, defaultShadow = 0.35f, defaultTexture = FrameTexture.PAPER),
    INSTANT_CLASSIC("Instant Classic", FrameCategory.FILM, 0xFFF3EFE6L, 0.057f, aspectLabel = "88×107", authenticity = FrameAuthenticity.FORMAT_REPRODUCTION, defaultSecondaryArgb = 0xFFD5CEC0L, defaultInnerBorder = 0.003f, defaultShadow = 0.28f, defaultTexture = FrameTexture.PAPER, defaultGrain = 0.04f),

    // Cinematic (7 — SMPTE / DCI ratios)
    CINEMA_16_9("16:9 Matte", FrameCategory.CINEMATIC, 0xFF020203L, 0.04f, aspectLabel = "16:9", authenticity = FrameAuthenticity.FORMAT_REPRODUCTION),
    CINEMA_235("2.35:1 Classic", FrameCategory.CINEMATIC, 0xFF020203L, 0.04f, aspectLabel = "2.35:1", authenticity = FrameAuthenticity.FORMAT_REPRODUCTION, defaultSecondaryArgb = 0xFF8C7E66L),
    CINEMA_WIDESCREEN_MATTE("Widescreen", FrameCategory.CINEMATIC, 0xFF060608L, 0.075f, aspectLabel = "1.85:1", authenticity = FrameAuthenticity.INSPIRED, defaultSecondaryArgb = 0xFF424248L, defaultInnerBorder = 0.002f),
    ULTRA_WIDE_239("2.39:1 Scope", FrameCategory.CINEMATIC, 0xFF030304L, 0.04f, aspectLabel = "2.39:1", authenticity = FrameAuthenticity.FORMAT_REPRODUCTION, defaultSecondaryArgb = 0xFF9C8456L),
    LETTERBOX("Letterbox", FrameCategory.CINEMATIC, 0xFF000000L, 0.10f, aspectLabel = "2.39:1", authenticity = FrameAuthenticity.FORMAT_REPRODUCTION),
    MOVIE_POSTER("Movie Poster", FrameCategory.CINEMATIC, 0xFF09090BL, 0.07f, aspectLabel = "2:3", authenticity = FrameAuthenticity.INSPIRED, defaultSecondaryArgb = 0xFFC7B99CL, defaultPadding = 0.01f, defaultInnerBorder = 0.002f),
    CINEMATIC_BLACK_MATTE("Cinema Black", FrameCategory.CINEMATIC, 0xFF08080AL, 0.105f, aspectLabel = "Auto", authenticity = FrameAuthenticity.LUMA_ORIGINAL, defaultSecondaryArgb = 0xFF28282DL, defaultInnerBorder = 0.002f, defaultGrain = 0.05f),

    // Digital Camera Frames (2)
    DIGITAL_COMPACT_CCD("CCD 2005", FrameCategory.DIGITAL, 0xFF101216L, 0.068f, aspectLabel = "4:3", authenticity = FrameAuthenticity.INSPIRED, defaultSecondaryArgb = 0xFFF2B15AL, defaultInnerBorder = 0.003f, defaultGrain = 0.03f),
    DIGITAL_RANGEFINDER("Digital Compact", FrameCategory.DIGITAL, 0xFFF2F1EEL, 0.068f, aspectLabel = "4:3", authenticity = FrameAuthenticity.LUMA_ORIGINAL, defaultSecondaryArgb = 0xFF3E4248L, defaultInnerBorder = 0.002f),

    // Vintage & Artistic (8)
    VINTAGE_CREAM("Vintage Cream", FrameCategory.VINTAGE, 0xFFF1E8D5L, 0.075f, aspectLabel = "Auto", authenticity = FrameAuthenticity.INSPIRED, defaultSecondaryArgb = 0xFFBFA986L, defaultInnerBorder = 0.004f, defaultTexture = FrameTexture.PAPER, defaultGrain = 0.10f),
    RETRO_PAPER("Retro Paper", FrameCategory.VINTAGE, 0xFFEAE0CCL, 0.082f, aspectLabel = "Auto", authenticity = FrameAuthenticity.INSPIRED, defaultSecondaryArgb = 0xFF8C7A60L, defaultPadding = 0.014f, defaultTexture = FrameTexture.VINTAGE_LINEN, defaultGrain = 0.14f),
    AGED_PHOTOGRAPH("Aged Photo", FrameCategory.VINTAGE, 0xFFD9C7A6L, 0.085f, aspectLabel = "Auto", authenticity = FrameAuthenticity.INSPIRED, defaultSecondaryArgb = 0xFF6B5338L, defaultInnerBorder = 0.005f, defaultTexture = FrameTexture.PAPER, defaultGrain = 0.22f),
    SEPIA_ARCHIVE("Sepia Archive", FrameCategory.VINTAGE, 0xFFE2D0B4L, 0.085f, aspectLabel = "Auto", authenticity = FrameAuthenticity.INSPIRED, defaultSecondaryArgb = 0xFF5B4229L, defaultPadding = 0.018f, defaultInnerBorder = 0.004f, defaultOuterBorder = 0.005f, defaultTexture = FrameTexture.PAPER, defaultGrain = 0.15f),
    NEWSPAPER_PRINT("Newspaper", FrameCategory.VINTAGE, 0xFFE6E0D3L, 0.08f, aspectLabel = "Auto", authenticity = FrameAuthenticity.INSPIRED, defaultSecondaryArgb = 0xFF202022L, defaultPadding = 0.014f, defaultInnerBorder = 0.003f, defaultTexture = FrameTexture.GRAIN, defaultGrain = 0.18f),
    SCRAPBOOK("Scrapbook", FrameCategory.VINTAGE, 0xFFC5A982L, 0.095f, aspectLabel = "Auto", authenticity = FrameAuthenticity.INSPIRED, defaultSecondaryArgb = 0xFFEADFC7L, defaultPadding = 0.012f, defaultShadow = 0.28f, defaultTexture = FrameTexture.PAPER, defaultGrain = 0.12f),
    CLASSIC_POSTCARD("Postcard", FrameCategory.VINTAGE, 0xFFF4ECDBL, 0.08f, aspectLabel = "3:2", authenticity = FrameAuthenticity.INSPIRED, defaultSecondaryArgb = 0xFF7D6E59L, defaultInnerBorder = 0.003f, defaultTexture = FrameTexture.PAPER, defaultGrain = 0.09f),
    VINTAGE_ALBUM("Album", FrameCategory.VINTAGE, 0xFF211C18L, 0.105f, aspectLabel = "Auto", authenticity = FrameAuthenticity.INSPIRED, defaultSecondaryArgb = 0xFF0A0908L, defaultPadding = 0.016f, defaultShadow = 0.30f, defaultTexture = FrameTexture.VINTAGE_LINEN, defaultGrain = 0.10f),

    // Creative & Premium (8)
    LUXURY_GOLD_EDGE("Gold Edge", FrameCategory.CREATIVE, 0xFF101012L, 0.075f, aspectLabel = "Auto", authenticity = FrameAuthenticity.LUMA_ORIGINAL, defaultSecondaryArgb = 0xFFD4AF37L, defaultPadding = 0.022f, defaultInnerBorder = 0.006f, defaultOuterBorder = 0.012f, defaultTexture = FrameTexture.BRUSHED_METAL, defaultShadow = 0.35f),
    SILVER_METALLIC_EDGE("Silver Edge", FrameCategory.CREATIVE, 0xFF141518L, 0.075f, aspectLabel = "Auto", authenticity = FrameAuthenticity.LUMA_ORIGINAL, defaultSecondaryArgb = 0xFFC8CDD4L, defaultPadding = 0.022f, defaultInnerBorder = 0.006f, defaultOuterBorder = 0.012f, defaultTexture = FrameTexture.BRUSHED_METAL, defaultShadow = 0.35f),
    WHITE_MARBLE("White Marble", FrameCategory.CREATIVE, 0xFFF2F1EEL, 0.095f, aspectLabel = "Auto", authenticity = FrameAuthenticity.LUMA_ORIGINAL, defaultSecondaryArgb = 0xFF9EA2A8L, defaultInnerBorder = 0.003f, defaultTexture = FrameTexture.MARBLE, defaultShadow = 0.22f),
    BLACK_MARBLE("Black Marble", FrameCategory.CREATIVE, 0xFF121316L, 0.095f, aspectLabel = "Auto", authenticity = FrameAuthenticity.LUMA_ORIGINAL, defaultSecondaryArgb = 0xFFC5B07EL, defaultInnerBorder = 0.003f, defaultTexture = FrameTexture.MARBLE, defaultShadow = 0.28f),
    SOFT_SHADOW("Soft Shadow", FrameCategory.CREATIVE, 0xFFF5F3EEL, 0.085f, aspectLabel = "Auto", authenticity = FrameAuthenticity.LUMA_ORIGINAL, defaultBackgroundArgb = 0xFFEAE7E0L, defaultCornerRadius = 0.018f, defaultShadow = 0.65f),
    FLOATING_PHOTO("Floating", FrameCategory.CREATIVE, 0xFF1B1C20L, 0.11f, aspectLabel = "Auto", authenticity = FrameAuthenticity.LUMA_ORIGINAL, defaultBackgroundArgb = 0xFF1B1C20L, defaultCornerRadius = 0.024f, defaultShadow = 0.85f),
    GRADIENT_BORDER("Gradient", FrameCategory.CREATIVE, 0xFFFF9A62L, 0.075f, aspectLabel = "Auto", authenticity = FrameAuthenticity.LUMA_ORIGINAL, defaultSecondaryArgb = 0xFF5D3FD3L, defaultInnerBorder = 0.003f, defaultCornerRadius = 0.018f),
    NEON_EDGE("Neon Edge", FrameCategory.CREATIVE, 0xFF0A0A12L, 0.08f, aspectLabel = "Auto", authenticity = FrameAuthenticity.LUMA_ORIGINAL, defaultSecondaryArgb = 0xFF00F0FFL, defaultInnerBorder = 0.008f, defaultBackgroundArgb = 0xFF07070CL, defaultCornerRadius = 0.02f);

    fun toDefaultConfig(): FrameConfig = FrameConfig(
        style = this,
        borderFraction = defaultBorder,
        paddingFraction = defaultPadding,
        innerBorderFraction = defaultInnerBorder,
        outerBorderFraction = defaultOuterBorder,
        colorArgb = defaultColorArgb,
        secondaryColorArgb = defaultSecondaryArgb,
        backgroundColorArgb = defaultBackgroundArgb,
        innerCornerRadiusFraction = defaultCornerRadius,
        texture = defaultTexture,
        shadowIntensity = defaultShadow,
        grainAmount = defaultGrain,
    )
}

data class FrameConfig(
    val style: FrameStyle = FrameStyle.NONE,
    val borderFraction: Float = 0.06f,           // 0.01..0.28 thickness
    val paddingFraction: Float = 0f,             // 0..0.14 inner mat padding
    val innerBorderFraction: Float = 0f,         // 0..0.025 inner keyline
    val outerBorderFraction: Float = 0f,         // 0..0.04 outer frame edge
    val colorArgb: Long = 0xFFF8F7F4L,
    val secondaryColorArgb: Long = 0xFFD4AF37L,  // accent / keyline / gradient end
    val backgroundColorArgb: Long = 0xFF0E0E10L, // outer canvas backdrop
    val innerCornerRadiusFraction: Float = 0f,   // 0..0.12 photo corners inside frame
    val texture: FrameTexture = FrameTexture.NONE,
    val shadowIntensity: Float = 0f,             // 0..1 drop shadow
    val grainAmount: Float = 0f,                 // 0..0.4 border grain
    val paperTone: Float = 0f,                   // -1 (cool cotton) .. +1 (warm ivory)
    val intensity: Float = 1f,                   // 0..1 frame effect opacity/strength
    val rotationDegrees: Float = 0f,             // -15..+15 framed print tilt over backdrop
    val showExifCaption: Boolean = false,
    val captionText: String = "",
    val captionPosition: FrameCaptionPosition = FrameCaptionPosition.BOTTOM_CENTER,
) {
    val isEnabled: Boolean get() = style != FrameStyle.NONE && intensity > 0.005f

    fun approxEquals(other: FrameConfig, eps: Float = 1e-4f): Boolean =
        style == other.style &&
            abs(borderFraction - other.borderFraction) <= eps &&
            abs(paddingFraction - other.paddingFraction) <= eps &&
            abs(innerBorderFraction - other.innerBorderFraction) <= eps &&
            abs(outerBorderFraction - other.outerBorderFraction) <= eps &&
            colorArgb == other.colorArgb &&
            secondaryColorArgb == other.secondaryColorArgb &&
            backgroundColorArgb == other.backgroundColorArgb &&
            abs(innerCornerRadiusFraction - other.innerCornerRadiusFraction) <= eps &&
            texture == other.texture &&
            abs(shadowIntensity - other.shadowIntensity) <= eps &&
            abs(grainAmount - other.grainAmount) <= eps &&
            abs(paperTone - other.paperTone) <= eps &&
            abs(intensity - other.intensity) <= eps &&
            abs(rotationDegrees - other.rotationDegrees) <= eps &&
            showExifCaption == other.showExifCaption &&
            captionText == other.captionText &&
            captionPosition == other.captionPosition

    companion object {
        val NONE = FrameConfig()
    }
}

enum class ExportFormat(val label: String, val mimeType: String, val extension: String) {
    JPEG("JPEG", "image/jpeg", "jpg"),
    PNG("PNG", "image/png", "png"),
    WEBP("WEBP", "image/webp", "webp"),
}

enum class ExportResizeOption(val label: String, val maxLongEdgePx: Int) {
    ORIGINAL("Original", 0),
    LONG_4096("4K", 4096),
    LONG_2048("2048px", 2048),
    LONG_1080("1080px", 1080),
}

enum class ExportColorSpace(val label: String) {
    SRGB("sRGB"),
    DISPLAY_P3("Display P3"),
}

enum class UltraHdrExportMode(val label: String) {
    AUTO("Keep HDR"),
    HDR_LIFT("HDR Lift"),
    SDR_ONLY("SDR Only"),
}

data class ExportOptions(
    val format: ExportFormat = ExportFormat.JPEG,
    val quality: Int = 96, // 60..100 (ignored for lossless PNG)
    val resize: ExportResizeOption = ExportResizeOption.ORIGINAL,
    val colorSpace: ExportColorSpace = ExportColorSpace.SRGB,
    val ultraHdrMode: UltraHdrExportMode = UltraHdrExportMode.AUTO,
    val hdrLiftStrength: Float = 0.55f, // 0.15..1.0 (used only when ultraHdrMode == HDR_LIFT)
)
