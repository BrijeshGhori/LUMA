package com.luma.camera.feature.filters

import com.luma.camera.domain.model.FilmCompatibility
import com.luma.camera.domain.model.FilterCategory
import com.luma.camera.domain.model.FilterFamily
import com.luma.camera.domain.model.FilterLookProfile

/**
 * Metadata registry assigning original LUMA Film Lab families, descriptions, and
 * accurate live-OES compatibility declarations to every built-in preset.
 */
internal object FilmLabMetadata {

    private val familyOverrides: Map<String, FilterFamily> = mapOf(
        // Slide & Transparency
        "ektar_vivid" to FilterFamily.SLIDE_TRANSPARENCY,
        "vintage_print" to FilterFamily.SLIDE_TRANSPARENCY,
        // Tungsten & Cinema
        "cine_film" to FilterFamily.TUNGSTEN_CINEMA,
        // Instant Print
        "polaroid" to FilterFamily.INSTANT_PRINT,
        "old_memories" to FilterFamily.INSTANT_PRINT,
        "soft_analog" to FilterFamily.INSTANT_PRINT,
        // Camera Character
        "classic_35mm" to FilterFamily.CAMERA_CHARACTER,
        "ccd_camera" to FilterFamily.CAMERA_CHARACTER,
        "digicam_2005" to FilterFamily.CAMERA_CHARACTER,
        "disposable_cam" to FilterFamily.CAMERA_CHARACTER,
    )

    private val descriptions: Map<String, String> = mapOf(
        "original" to "Unprocessed sensor image",
        "portra_warm" to "Warm skin tones, lifted shadows, gentle golden highlights",
        "portra_soft" to "Airy pastel negative with restrained contrast and soft bloom",
        "gold_200" to "Sunny consumer warmth with rich amber midtones",
        "fuji_400" to "Cool green shadows and balanced everyday daylight tone",
        "classic_35mm" to "Timeless street negative with subtle halation and grain",
        "ektar_vivid" to "Punchy landscape saturation with deep crisp blacks",
        "cine_film" to "Theatrical wide-latitude negative with cool shadows",
        "faded_negative" to "Sun-aged matte negative with softened blacks",
        "soft_analog" to "Gentle warm emulsion with delicate halation",
        "vintage_print" to "Dense archival print contrast with warm highlights",
        "ccd_camera" to "Early-2000s cool compact sensor with crisp contrast",
        "y2k_flash" to "Punchy direct-flash nostalgia with bright faces",
        "digicam_2005" to "Warm pocket digital tone with subtle blooming highlights",
        "disposable_cam" to "Plastic-lens party snap with warm leak and vignette",
        "polaroid" to "Creamy instant print with cool shadow depth",
        "old_memories" to "Faded shoebox warmth with lifted shadow floor",
    )

    fun resolveFamily(id: String, category: FilterCategory): FilterFamily =
        familyOverrides[id] ?: when (category) {
            FilterCategory.ORIGINAL -> FilterFamily.DAYLIGHT_NEGATIVE
            FilterCategory.FILM -> FilterFamily.DAYLIGHT_NEGATIVE
            FilterCategory.RETRO_DIGITAL -> FilterFamily.COMPACT_NOSTALGIA
            FilterCategory.CINEMATIC -> FilterFamily.TUNGSTEN_CINEMA
            FilterCategory.DREAMY -> FilterFamily.INSTANT_PRINT
            FilterCategory.BLACK_WHITE -> FilterFamily.BLACK_WHITE_LAB
            FilterCategory.CREATIVE -> FilterFamily.CREATIVE_EXPERIMENTAL
            FilterCategory.CUSTOM -> FilterFamily.CUSTOM_LUT
        }

    fun resolveDescription(id: String, family: FilterFamily): String =
        descriptions[id] ?: "${family.displayName} look · adjustable intensity & grain"

    fun computeCompatibility(look: FilterLookProfile): FilmCompatibility {
        val approx = mutableListOf<String>()
        if (look.dust > 0.001f) approx.add("Dust")
        if (look.scratches > 0.001f) approx.add("Scratches")
        if (look.chromaticAberration > 0.001f) approx.add("Chromatic")
        if (kotlin.math.abs(look.lensDistortion) > 0.001f) approx.add("Distortion")
        if (look.sharpness > 0.001f) approx.add("Sharpness")
        if (look.scanline > 0.001f) approx.add("Scanlines")
        return FilmCompatibility(
            liveGradeSupported = true,
            approximatedInLive = approx,
            notes = if (approx.isEmpty()) {
                "Full parity across Live Camera, Photo Studio, and Video Studio."
            } else {
                "Live camera/video grades core color, curve, HSL, LUT, grain, bloom & halation; ${approx.joinToString(", ")} applied at full quality in still photos & editor."
            },
        )
    }
}
