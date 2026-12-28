package com.luma.camera.domain.model

enum class FilterCategory(val displayName: String) {
    ORIGINAL("All"),
    FILM("Film"),
    RETRO_DIGITAL("Retro"),
    CINEMATIC("Cinema"),
    DREAMY("Dreamy"),
    BLACK_WHITE("B&W"),
    CREATIVE("Creative"),
    CUSTOM("Custom"),
}

/**
 * Full photographic & analog special-effects parameters executed by LUMA's unified
 * OpenGL ES / GLSL shader pipeline across live preview, video recording, still capture,
 * and the non-destructive photo editor.
 */
data class FilterLookProfile(
    val exposure: Float = 0f,             // -1..1 EV offset
    val brightness: Float = 0f,           // -0.4..0.4 additive lift
    val contrast: Float = 1f,             // 0.5..1.6
    val saturation: Float = 1f,           // 0..1.9
    val vibrance: Float = 0f,             // -1..1 chroma-weighted saturation
    val highlights: Float = 0f,           // -1..1 highlight recovery/boost
    val shadows: Float = 0f,              // -1..1 shadow lift/crush
    val whites: Float = 0f,               // -1..1 white-point lift/clip
    val blacks: Float = 0f,               // -1..1 black-point lift/crush
    val fade: Float = 0f,                 // 0..0.38 matte black floor
    val curveContrast: Float = 0f,        // 0..0.6 S-curve strength
    val sharpness: Float = 0f,            // 0..1 unsharp boost
    val temperature: Float = 0f,          // -1 (cool) .. +1 (warm)
    val tint: Float = 0f,                 // -1 (green) .. +1 (magenta)
    val monoMix: Float = 0f,              // 0..1 monochrome blend
    val shadowTintR: Float = 0f,
    val shadowTintG: Float = 0f,
    val shadowTintB: Float = 0f,
    val highlightTintR: Float = 0f,
    val highlightTintG: Float = 0f,
    val highlightTintB: Float = 0f,
    val grain: Float = 0f,                // 0..0.25 film grain
    val grainSize: Float = 1f,            // 0.5..2.5 grain scale multiplier
    val grainColor: Float = 0f,           // 0 (mono) .. 1 (subtle colour grain)
    val vignette: Float = 0f,             // 0..0.7 optical vignette
    val bloom: Float = 0f,                // 0..0.7 soft glow / bloom
    val halation: Float = 0f,             // 0..0.6 red/amber highlight halation
    val halationWarmth: Float = 0.5f,     // 0 (deep crimson) .. 1 (warm amber)
    val chromaticAberration: Float = 0f,  // 0..1 RGB edge fringe
    val lightLeak: Float = 0f,            // 0..0.8 warm corner leak
    val dust: Float = 0f,                 // 0..0.8 subtle analog dust specks
    val scratches: Float = 0f,            // 0..0.6 vertical film scratches
    val lensDistortion: Float = 0f,       // -0.3..0.3 barrel/pincushion
    val scanline: Float = 0f,             // 0..0.5 subtle VHS scanlines
    val curves: RgbCurves = RgbCurves.IDENTITY,
    val hslMixer: HslMixer = HslMixer.NEUTRAL,
    val colorGrading: ThreeWayColorGrading = ThreeWayColorGrading.NEUTRAL,
)

interface FilterPreset {
    val id: String
    val displayName: String
    val category: FilterCategory
    val family: FilterFamily
        get() = when (category) {
            FilterCategory.ORIGINAL -> FilterFamily.DAYLIGHT_NEGATIVE
            FilterCategory.FILM -> FilterFamily.DAYLIGHT_NEGATIVE
            FilterCategory.RETRO_DIGITAL -> FilterFamily.COMPACT_NOSTALGIA
            FilterCategory.CINEMATIC -> FilterFamily.TUNGSTEN_CINEMA
            FilterCategory.DREAMY -> FilterFamily.INSTANT_PRINT
            FilterCategory.BLACK_WHITE -> FilterFamily.BLACK_WHITE_LAB
            FilterCategory.CREATIVE -> FilterFamily.CREATIVE_EXPERIMENTAL
            FilterCategory.CUSTOM -> FilterFamily.CUSTOM_LUT
        }
    val description: String
        get() = ""
    val compatibility: FilmCompatibility
        get() = FilmCompatibility()
    val shaderAssetPath: String?
    val lutAssetPath: String?
    val defaultIntensity: Float
    val requiresTemporalHistory: Boolean
    val lookProfile: FilterLookProfile
}

data class FilterParameters(
    val presetId: String = "original",
    val intensity: Float = 1f,
    val exposureOverride: Float = 0f,
    val brightnessOverride: Float = 0f,
    val contrastOverride: Float = 0f,
    val saturationOverride: Float = 0f,
    val vibranceOverride: Float = 0f,
    val highlightsOverride: Float = 0f,
    val shadowsOverride: Float = 0f,
    val whitesOverride: Float = 0f,
    val blacksOverride: Float = 0f,
    val fadeOverride: Float = 0f,
    val sharpnessOverride: Float = 0f,
    val temperatureShift: Float = 0f,
    val tintShift: Float = 0f,
    val grainAmount: Float = 0f,
    val grainSizeOverride: Float = 0f,    // additive offset around preset grainSize (0 = keep)
    val grainColorOverride: Float = 0f,
    val vignetteAmount: Float = 0f,
    val bloomAmount: Float = 0f,
    val halationAmount: Float = 0f,
    val halationWarmthOverride: Float = 0f,
    val chromaticAberrationAmount: Float = 0f,
    val lightLeakAmount: Float = 0f,
    val dustAmount: Float = 0f,
    val scratchesAmount: Float = 0f,
    val lensDistortionAmount: Float = 0f,
    val curvesOverride: RgbCurves = RgbCurves.IDENTITY,
    val hslMixerOverride: HslMixer = HslMixer.NEUTRAL,
    val colorGradingOverride: ThreeWayColorGrading = ThreeWayColorGrading.NEUTRAL,
    val dateStampEnabled: Boolean = false,
    val dateStampConfig: DateStampConfig = DateStampConfig(),
)
