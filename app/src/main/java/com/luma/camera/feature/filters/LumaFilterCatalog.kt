package com.luma.camera.feature.filters

import com.luma.camera.domain.model.ColorGradeWheel
import com.luma.camera.domain.model.CurvePoint
import com.luma.camera.domain.model.FilmCompatibility
import com.luma.camera.domain.model.FilterCategory
import com.luma.camera.domain.model.FilterFamily
import com.luma.camera.domain.model.FilterLookProfile
import com.luma.camera.domain.model.FilterPreset
import com.luma.camera.domain.model.HslBand
import com.luma.camera.domain.model.HslBandShift
import com.luma.camera.domain.model.HslMixer
import com.luma.camera.domain.model.RgbCurves
import com.luma.camera.domain.model.ThreeWayColorGrading

data class LumaFilterPreset(
    override val id: String,
    override val displayName: String,
    override val category: FilterCategory,
    override val lookProfile: FilterLookProfile,
    override val defaultIntensity: Float = 0.88f,
    override val shaderAssetPath: String? = null,
    override val lutAssetPath: String? = null,
    override val requiresTemporalHistory: Boolean = false,
    private val familyOverride: FilterFamily? = null,
    private val descriptionOverride: String? = null,
) : FilterPreset {
    override val family: FilterFamily
        get() = familyOverride ?: FilmLabMetadata.resolveFamily(id, category)

    override val description: String
        get() = descriptionOverride ?: FilmLabMetadata.resolveDescription(id, family)

    override val compatibility: FilmCompatibility
        get() = FilmLabMetadata.computeCompatibility(lookProfile)
}

/**
 * Unified LUMA Film Lab catalog (64 curated original presets across 8 built-in families
 * plus Original, and user-imported `.cube` LUTs).
 * Shared identically by Live Camera, Photo Studio, and Video Studio.
 */
class LumaFilterCatalog : FilterCatalog {

    private val presets: List<LumaFilterPreset> = listOf(
        // Original
        LumaFilterPreset(
            id = "original",
            displayName = "Original",
            category = FilterCategory.ORIGINAL,
            defaultIntensity = 0f,
            lookProfile = FilterLookProfile(),
        ),

        // ── A. FILM (10) ───────────────────────────────────────────────────────
        LumaFilterPreset(
            id = "portra_warm",
            displayName = "Portra Warm",
            category = FilterCategory.FILM,
            defaultIntensity = 0.90f,
            lookProfile = FilterLookProfile(
                exposure = 0.08f, contrast = 1.05f, saturation = 1.08f, shadows = 0.14f,
                fade = 0.07f, curveContrast = 0.18f, temperature = 0.24f, tint = 0.04f,
                shadowTintR = 0.06f, shadowTintG = 0.04f, highlightTintR = 0.16f, highlightTintG = 0.09f,
                highlightTintB = -0.04f, grain = 0.04f, vignette = 0.12f,
            ),
        ),
        LumaFilterPreset(
            id = "portra_soft",
            displayName = "Portra Soft",
            category = FilterCategory.FILM,
            defaultIntensity = 0.88f,
            lookProfile = FilterLookProfile(
                exposure = 0.10f, contrast = 0.94f, saturation = 0.94f, highlights = -0.15f,
                shadows = 0.22f, fade = 0.12f, temperature = 0.14f, tint = 0.05f,
                highlightTintR = 0.12f, highlightTintG = 0.07f, grain = 0.032f, bloom = 0.12f,
            ),
        ),
        LumaFilterPreset(
            id = "gold_200",
            displayName = "Gold 200",
            category = FilterCategory.FILM,
            defaultIntensity = 0.90f,
            lookProfile = FilterLookProfile(
                exposure = 0.04f, contrast = 1.12f, saturation = 1.16f, curveContrast = 0.25f,
                temperature = 0.34f, tint = -0.04f, shadowTintR = 0.05f, shadowTintG = 0.04f,
                shadowTintB = -0.06f, highlightTintR = 0.20f, highlightTintG = 0.13f, highlightTintB = -0.08f,
                grain = 0.05f, vignette = 0.16f,
            ),
        ),
        LumaFilterPreset(
            id = "fuji_400",
            displayName = "Fuji 400",
            category = FilterCategory.FILM,
            defaultIntensity = 0.90f,
            lookProfile = FilterLookProfile(
                exposure = 0.05f, contrast = 1.08f, saturation = 1.04f, shadows = 0.12f,
                fade = 0.06f, temperature = -0.08f, tint = -0.16f,
                shadowTintR = -0.04f, shadowTintG = 0.09f, shadowTintB = 0.04f,
                highlightTintR = 0.06f, highlightTintG = 0.05f, highlightTintB = 0.04f,
                grain = 0.045f, vignette = 0.10f,
            ),
        ),
        LumaFilterPreset(
            id = "classic_35mm",
            displayName = "Classic 35mm",
            category = FilterCategory.FILM,
            defaultIntensity = 0.92f,
            lookProfile = FilterLookProfile(
                exposure = 0.02f, contrast = 1.14f, saturation = 0.98f, curveContrast = 0.22f,
                fade = 0.09f, temperature = 0.12f, shadowTintR = 0.03f, shadowTintG = 0.02f,
                highlightTintR = 0.10f, highlightTintG = 0.08f, grain = 0.065f, vignette = 0.22f,
                halation = 0.12f,
            ),
        ),
        LumaFilterPreset(
            id = "ektar_vivid",
            displayName = "Ektar Vivid",
            category = FilterCategory.FILM,
            defaultIntensity = 0.88f,
            lookProfile = FilterLookProfile(
                exposure = 0.0f, contrast = 1.22f, saturation = 1.38f, curveContrast = 0.30f,
                sharpness = 0.15f, temperature = 0.10f, shadowTintB = 0.06f,
                highlightTintR = 0.12f, highlightTintG = 0.04f, grain = 0.03f, vignette = 0.14f,
            ),
        ),
        LumaFilterPreset(
            id = "cine_film",
            displayName = "Cine Film",
            category = FilterCategory.FILM,
            defaultIntensity = 0.90f,
            lookProfile = FilterLookProfile(
                exposure = -0.02f, contrast = 1.16f, saturation = 0.95f, fade = 0.08f,
                curveContrast = 0.24f, temperature = -0.10f, shadowTintR = -0.08f,
                shadowTintG = 0.06f, shadowTintB = 0.14f, highlightTintR = 0.16f,
                highlightTintG = 0.09f, highlightTintB = -0.06f, grain = 0.055f,
                halation = 0.24f, vignette = 0.22f,
            ),
        ),
        LumaFilterPreset(
            id = "faded_negative",
            displayName = "Faded Neg",
            category = FilterCategory.FILM,
            defaultIntensity = 0.88f,
            lookProfile = FilterLookProfile(
                exposure = 0.08f, contrast = 0.88f, saturation = 0.78f, shadows = 0.28f,
                fade = 0.22f, temperature = 0.10f, tint = -0.05f,
                shadowTintR = 0.04f, shadowTintG = 0.08f, shadowTintB = 0.06f, grain = 0.06f,
            ),
        ),
        LumaFilterPreset(
            id = "soft_analog",
            displayName = "Soft Analog",
            category = FilterCategory.FILM,
            defaultIntensity = 0.86f,
            lookProfile = FilterLookProfile(
                exposure = 0.06f, contrast = 0.96f, saturation = 0.90f, fade = 0.14f,
                temperature = 0.18f, highlightTintR = 0.12f, highlightTintG = 0.08f,
                grain = 0.048f, bloom = 0.18f, vignette = 0.14f,
            ),
        ),
        LumaFilterPreset(
            id = "vintage_print",
            displayName = "Vintage Print",
            category = FilterCategory.FILM,
            defaultIntensity = 0.92f,
            lookProfile = FilterLookProfile(
                exposure = 0.03f, contrast = 1.04f, saturation = 0.82f, fade = 0.17f,
                temperature = 0.28f, tint = -0.02f, shadowTintR = 0.10f, shadowTintG = 0.06f,
                shadowTintB = -0.04f, highlightTintR = 0.18f, highlightTintG = 0.14f,
                highlightTintB = -0.06f, grain = 0.07f, vignette = 0.28f, dust = 0.12f,
            ),
        ),

        // ── B. RETRO / DIGITAL (10) ────────────────────────────────────────────
        LumaFilterPreset(
            id = "ccd_camera",
            displayName = "CCD Camera",
            category = FilterCategory.RETRO_DIGITAL,
            defaultIntensity = 0.90f,
            lookProfile = FilterLookProfile(
                exposure = 0.04f, contrast = 1.18f, saturation = 1.18f, sharpness = 0.22f,
                temperature = -0.14f, tint = 0.08f, shadowTintB = 0.10f,
                highlightTintR = 0.06f, highlightTintG = 0.08f, highlightTintB = 0.12f,
                grain = 0.03f, chromaticAberration = 0.12f, vignette = 0.16f,
            ),
        ),
        LumaFilterPreset(
            id = "y2k_flash",
            displayName = "Y2K Flash",
            category = FilterCategory.RETRO_DIGITAL,
            defaultIntensity = 0.90f,
            lookProfile = FilterLookProfile(
                exposure = 0.14f, contrast = 1.20f, saturation = 1.24f, highlights = 0.22f,
                fade = 0.03f, temperature = -0.18f, tint = 0.20f,
                shadowTintR = 0.04f, shadowTintB = 0.18f, highlightTintR = 0.10f,
                highlightTintG = 0.08f, highlightTintB = 0.16f, grain = 0.04f,
                chromaticAberration = 0.18f, vignette = 0.30f,
            ),
        ),
        LumaFilterPreset(
            id = "digicam_2005",
            displayName = "Digicam 05",
            category = FilterCategory.RETRO_DIGITAL,
            defaultIntensity = 0.88f,
            lookProfile = FilterLookProfile(
                exposure = 0.06f, contrast = 1.14f, saturation = 1.06f, sharpness = 0.28f,
                temperature = 0.08f, tint = -0.10f, shadowTintG = 0.07f, shadowTintB = 0.04f,
                grain = 0.042f, lensDistortion = 0.06f, vignette = 0.14f,
            ),
        ),
        LumaFilterPreset(
            id = "disposable_cam",
            displayName = "Disposable",
            category = FilterCategory.RETRO_DIGITAL,
            defaultIntensity = 0.92f,
            lookProfile = FilterLookProfile(
                exposure = 0.04f, contrast = 1.12f, saturation = 1.08f, fade = 0.12f,
                temperature = 0.16f, tint = -0.12f, shadowTintR = -0.02f, shadowTintG = 0.10f,
                shadowTintB = 0.02f, grain = 0.075f, vignette = 0.32f, lightLeak = 0.22f,
                lensDistortion = 0.08f,
            ),
        ),
        LumaFilterPreset(
            id = "vhs_tape",
            displayName = "VHS",
            category = FilterCategory.RETRO_DIGITAL,
            defaultIntensity = 0.92f,
            lookProfile = FilterLookProfile(
                exposure = 0.02f, contrast = 1.06f, saturation = 1.14f, fade = 0.14f,
                temperature = 0.04f, tint = 0.14f, shadowTintR = 0.08f, shadowTintB = 0.14f,
                grain = 0.09f, chromaticAberration = 0.34f, scanline = 0.28f, vignette = 0.22f,
            ),
        ),
        LumaFilterPreset(
            id = "retro_90s",
            displayName = "Retro 90s",
            category = FilterCategory.RETRO_DIGITAL,
            defaultIntensity = 0.90f,
            lookProfile = FilterLookProfile(
                exposure = 0.02f, contrast = 1.08f, saturation = 0.92f, fade = 0.15f,
                temperature = 0.30f, tint = -0.06f, shadowTintR = 0.08f, shadowTintG = 0.06f,
                shadowTintB = -0.06f, highlightTintR = 0.16f, highlightTintG = 0.11f,
                highlightTintB = -0.08f, grain = 0.065f, vignette = 0.24f,
            ),
        ),
        LumaFilterPreset(
            id = "polaroid",
            displayName = "Polaroid",
            category = FilterCategory.RETRO_DIGITAL,
            defaultIntensity = 0.90f,
            lookProfile = FilterLookProfile(
                exposure = 0.08f, contrast = 0.96f, saturation = 0.94f, shadows = 0.20f,
                fade = 0.18f, temperature = 0.18f, tint = 0.06f,
                shadowTintR = 0.06f, shadowTintG = 0.08f, shadowTintB = 0.10f,
                highlightTintR = 0.18f, highlightTintG = 0.14f, grain = 0.05f,
                bloom = 0.16f, vignette = 0.26f,
            ),
        ),
        LumaFilterPreset(
            id = "old_memories",
            displayName = "Old Memories",
            category = FilterCategory.RETRO_DIGITAL,
            defaultIntensity = 0.90f,
            lookProfile = FilterLookProfile(
                exposure = 0.04f, contrast = 0.92f, saturation = 0.68f, fade = 0.22f,
                temperature = 0.36f, shadowTintR = 0.12f, shadowTintG = 0.08f,
                highlightTintR = 0.18f, highlightTintG = 0.12f, grain = 0.085f,
                dust = 0.26f, scratches = 0.16f, vignette = 0.32f,
            ),
        ),
        LumaFilterPreset(
            id = "summer_2000",
            displayName = "Summer 2000",
            category = FilterCategory.RETRO_DIGITAL,
            defaultIntensity = 0.88f,
            lookProfile = FilterLookProfile(
                exposure = 0.10f, contrast = 1.08f, saturation = 1.24f, fade = 0.08f,
                temperature = 0.28f, tint = 0.08f, highlightTintR = 0.18f, highlightTintG = 0.14f,
                bloom = 0.22f, grain = 0.038f, lightLeak = 0.16f,
            ),
        ),
        LumaFilterPreset(
            id = "digital_nostalgia",
            displayName = "Nostalgia",
            category = FilterCategory.RETRO_DIGITAL,
            defaultIntensity = 0.88f,
            lookProfile = FilterLookProfile(
                exposure = 0.02f, contrast = 1.04f, saturation = 0.88f, fade = 0.12f,
                temperature = -0.06f, tint = 0.08f, shadowTintR = 0.04f, shadowTintB = 0.12f,
                highlightTintR = 0.14f, highlightTintG = 0.08f, grain = 0.055f,
                chromaticAberration = 0.14f, vignette = 0.20f,
            ),
        ),

        // ── C. CINEMATIC (10) ──────────────────────────────────────────────────
        LumaFilterPreset(
            id = "teal_orange",
            displayName = "Teal Orange",
            category = FilterCategory.CINEMATIC,
            defaultIntensity = 0.90f,
            lookProfile = FilterLookProfile(
                exposure = -0.02f, contrast = 1.20f, saturation = 1.12f, curveContrast = 0.28f,
                shadowTintR = -0.16f, shadowTintG = 0.08f, shadowTintB = 0.22f,
                highlightTintR = 0.24f, highlightTintG = 0.10f, highlightTintB = -0.12f,
                grain = 0.035f, vignette = 0.24f,
            ),
        ),
        LumaFilterPreset(
            id = "moody_blue",
            displayName = "Moody Blue",
            category = FilterCategory.CINEMATIC,
            defaultIntensity = 0.90f,
            lookProfile = FilterLookProfile(
                exposure = -0.08f, contrast = 1.16f, saturation = 0.78f, fade = 0.08f,
                temperature = -0.32f, shadowTintR = -0.08f, shadowTintG = 0.04f,
                shadowTintB = 0.24f, highlightTintB = 0.10f, grain = 0.045f, vignette = 0.30f,
            ),
        ),
        LumaFilterPreset(
            id = "golden_hour",
            displayName = "Golden Hour",
            category = FilterCategory.CINEMATIC,
            defaultIntensity = 0.90f,
            lookProfile = FilterLookProfile(
                exposure = 0.08f, contrast = 1.10f, saturation = 1.16f, shadows = 0.14f,
                temperature = 0.42f, tint = 0.06f, highlightTintR = 0.26f, highlightTintG = 0.14f,
                highlightTintB = -0.10f, bloom = 0.26f, halation = 0.18f, vignette = 0.14f,
            ),
        ),
        LumaFilterPreset(
            id = "midnight",
            displayName = "Midnight",
            category = FilterCategory.CINEMATIC,
            defaultIntensity = 0.92f,
            lookProfile = FilterLookProfile(
                exposure = -0.16f, contrast = 1.24f, saturation = 0.86f, shadows = -0.14f,
                temperature = -0.38f, shadowTintR = -0.10f, shadowTintG = -0.02f,
                shadowTintB = 0.26f, highlightTintR = 0.04f, highlightTintB = 0.16f,
                grain = 0.055f, vignette = 0.36f,
            ),
        ),
        LumaFilterPreset(
            id = "dark_cinema",
            displayName = "Dark Cinema",
            category = FilterCategory.CINEMATIC,
            defaultIntensity = 0.92f,
            lookProfile = FilterLookProfile(
                exposure = -0.12f, contrast = 1.28f, saturation = 0.72f, curveContrast = 0.36f,
                fade = 0.04f, temperature = -0.10f, shadowTintR = -0.06f, shadowTintG = 0.04f,
                shadowTintB = 0.10f, grain = 0.05f, vignette = 0.38f,
            ),
        ),
        LumaFilterPreset(
            id = "warm_shadows",
            displayName = "Warm Shadows",
            category = FilterCategory.CINEMATIC,
            defaultIntensity = 0.88f,
            lookProfile = FilterLookProfile(
                exposure = 0.02f, contrast = 1.12f, saturation = 0.98f, shadows = 0.18f,
                fade = 0.10f, temperature = 0.22f, shadowTintR = 0.16f, shadowTintG = 0.06f,
                shadowTintB = -0.04f, grain = 0.042f, vignette = 0.20f,
            ),
        ),
        LumaFilterPreset(
            id = "desaturated_film",
            displayName = "Desat Film",
            category = FilterCategory.CINEMATIC,
            defaultIntensity = 0.90f,
            lookProfile = FilterLookProfile(
                exposure = -0.02f, contrast = 1.14f, saturation = 0.56f, fade = 0.12f,
                curveContrast = 0.20f, temperature = -0.06f, grain = 0.06f, vignette = 0.22f,
            ),
        ),
        LumaFilterPreset(
            id = "urban_night",
            displayName = "Urban Night",
            category = FilterCategory.CINEMATIC,
            defaultIntensity = 0.90f,
            lookProfile = FilterLookProfile(
                exposure = -0.06f, contrast = 1.22f, saturation = 1.10f, temperature = -0.20f,
                tint = 0.12f, shadowTintR = -0.10f, shadowTintG = 0.06f, shadowTintB = 0.20f,
                highlightTintR = 0.20f, highlightTintG = 0.06f, highlightTintB = 0.08f,
                halation = 0.28f, grain = 0.055f, vignette = 0.28f,
            ),
        ),
        LumaFilterPreset(
            id = "sunset_cinema",
            displayName = "Sunset Cine",
            category = FilterCategory.CINEMATIC,
            defaultIntensity = 0.90f,
            lookProfile = FilterLookProfile(
                exposure = 0.04f, contrast = 1.16f, saturation = 1.18f, temperature = 0.36f,
                tint = 0.18f, shadowTintR = 0.06f, shadowTintB = 0.14f,
                highlightTintR = 0.26f, highlightTintG = 0.08f, highlightTintB = -0.06f,
                bloom = 0.22f, halation = 0.20f, vignette = 0.20f,
            ),
        ),
        LumaFilterPreset(
            id = "soft_drama",
            displayName = "Soft Drama",
            category = FilterCategory.CINEMATIC,
            defaultIntensity = 0.88f,
            lookProfile = FilterLookProfile(
                exposure = -0.04f, contrast = 1.18f, saturation = 0.82f, shadows = -0.10f,
                highlights = -0.14f, fade = 0.11f, curveContrast = 0.26f,
                grain = 0.04f, vignette = 0.28f,
            ),
        ),

        // ── D. DREAMY (8) ──────────────────────────────────────────────────────
        LumaFilterPreset(
            id = "soft_bloom",
            displayName = "Soft Bloom",
            category = FilterCategory.DREAMY,
            defaultIntensity = 0.88f,
            lookProfile = FilterLookProfile(
                exposure = 0.12f, contrast = 0.94f, saturation = 1.02f, fade = 0.10f,
                temperature = 0.10f, bloom = 0.44f, grain = 0.025f, vignette = 0.08f,
            ),
        ),
        LumaFilterPreset(
            id = "pastel_dreams",
            displayName = "Pastel",
            category = FilterCategory.DREAMY,
            defaultIntensity = 0.88f,
            lookProfile = FilterLookProfile(
                exposure = 0.16f, contrast = 0.86f, saturation = 0.92f, shadows = 0.28f,
                fade = 0.16f, tint = 0.14f, shadowTintR = 0.08f, shadowTintB = 0.12f,
                highlightTintR = 0.14f, highlightTintG = 0.08f, bloom = 0.30f,
            ),
        ),
        LumaFilterPreset(
            id = "cloudy",
            displayName = "Cloudy",
            category = FilterCategory.DREAMY,
            defaultIntensity = 0.86f,
            lookProfile = FilterLookProfile(
                exposure = 0.08f, contrast = 0.88f, saturation = 0.82f, fade = 0.18f,
                temperature = -0.14f, shadowTintB = 0.10f, highlightTintR = 0.04f,
                highlightTintB = 0.08f, bloom = 0.24f,
            ),
        ),
        LumaFilterPreset(
            id = "lavender",
            displayName = "Lavender",
            category = FilterCategory.DREAMY,
            defaultIntensity = 0.88f,
            lookProfile = FilterLookProfile(
                exposure = 0.10f, contrast = 0.96f, saturation = 0.96f, fade = 0.12f,
                temperature = -0.14f, tint = 0.30f, shadowTintR = 0.10f, shadowTintB = 0.20f,
                highlightTintR = 0.14f, highlightTintB = 0.14f, bloom = 0.26f,
            ),
        ),
        LumaFilterPreset(
            id = "peach_glow",
            displayName = "Peach Glow",
            category = FilterCategory.DREAMY,
            defaultIntensity = 0.88f,
            lookProfile = FilterLookProfile(
                exposure = 0.12f, contrast = 0.96f, saturation = 1.06f, fade = 0.10f,
                temperature = 0.26f, tint = 0.18f, highlightTintR = 0.24f, highlightTintG = 0.10f,
                bloom = 0.32f, halation = 0.14f,
            ),
        ),
        LumaFilterPreset(
            id = "dreamlight",
            displayName = "Dreamlight",
            category = FilterCategory.DREAMY,
            defaultIntensity = 0.90f,
            lookProfile = FilterLookProfile(
                exposure = 0.14f, contrast = 0.92f, saturation = 1.04f, shadows = 0.22f,
                fade = 0.12f, temperature = 0.18f, bloom = 0.50f, halation = 0.22f,
                lightLeak = 0.14f,
            ),
        ),
        LumaFilterPreset(
            id = "soft_focus",
            displayName = "Soft Focus",
            category = FilterCategory.DREAMY,
            defaultIntensity = 0.86f,
            lookProfile = FilterLookProfile(
                exposure = 0.08f, contrast = 0.90f, saturation = 0.90f, fade = 0.14f,
                bloom = 0.42f, grain = 0.03f, vignette = 0.16f,
            ),
        ),
        LumaFilterPreset(
            id = "hazy_summer",
            displayName = "Hazy Summer",
            category = FilterCategory.DREAMY,
            defaultIntensity = 0.88f,
            lookProfile = FilterLookProfile(
                exposure = 0.14f, contrast = 0.90f, saturation = 1.08f, fade = 0.16f,
                temperature = 0.30f, highlightTintR = 0.22f, highlightTintG = 0.16f,
                bloom = 0.34f, lightLeak = 0.20f, grain = 0.035f,
            ),
        ),

        // ── E. BLACK & WHITE (6) ───────────────────────────────────────────────
        LumaFilterPreset(
            id = "classic_mono",
            displayName = "Classic Mono",
            category = FilterCategory.BLACK_WHITE,
            defaultIntensity = 1.0f,
            lookProfile = FilterLookProfile(
                contrast = 1.12f, saturation = 0f, monoMix = 1f, curveContrast = 0.16f,
                grain = 0.04f, vignette = 0.14f,
            ),
        ),
        LumaFilterPreset(
            id = "high_contrast_bw",
            displayName = "High Contrast",
            category = FilterCategory.BLACK_WHITE,
            defaultIntensity = 1.0f,
            lookProfile = FilterLookProfile(
                contrast = 1.38f, saturation = 0f, monoMix = 1f, curveContrast = 0.38f,
                sharpness = 0.18f, grain = 0.05f, vignette = 0.24f,
            ),
        ),
        LumaFilterPreset(
            id = "silver_grain",
            displayName = "Silver Grain",
            category = FilterCategory.BLACK_WHITE,
            defaultIntensity = 1.0f,
            lookProfile = FilterLookProfile(
                exposure = 0.04f, contrast = 1.22f, saturation = 0f, monoMix = 1f,
                fade = 0.07f, grain = 0.11f, dust = 0.14f, vignette = 0.22f,
            ),
        ),
        LumaFilterPreset(
            id = "vintage_bw",
            displayName = "Vintage B&W",
            category = FilterCategory.BLACK_WHITE,
            defaultIntensity = 1.0f,
            lookProfile = FilterLookProfile(
                contrast = 1.04f, saturation = 0f, monoMix = 1f, fade = 0.18f,
                temperature = 0.16f, shadowTintR = 0.08f, shadowTintG = 0.06f,
                grain = 0.085f, dust = 0.22f, scratches = 0.14f, vignette = 0.30f,
            ),
        ),
        LumaFilterPreset(
            id = "soft_mono",
            displayName = "Soft Mono",
            category = FilterCategory.BLACK_WHITE,
            defaultIntensity = 1.0f,
            lookProfile = FilterLookProfile(
                exposure = 0.08f, contrast = 0.92f, saturation = 0f, monoMix = 1f,
                fade = 0.16f, bloom = 0.18f, grain = 0.03f,
            ),
        ),
        LumaFilterPreset(
            id = "noir",
            displayName = "Noir",
            category = FilterCategory.BLACK_WHITE,
            defaultIntensity = 1.0f,
            lookProfile = FilterLookProfile(
                exposure = -0.10f, contrast = 1.42f, saturation = 0f, monoMix = 1f,
                shadows = -0.18f, curveContrast = 0.42f, grain = 0.07f, vignette = 0.44f,
            ),
        ),

        // ── F. CREATIVE (7) ────────────────────────────────────────────────────
        LumaFilterPreset(
            id = "cyberpunk",
            displayName = "Cyberpunk",
            category = FilterCategory.CREATIVE,
            defaultIntensity = 0.92f,
            lookProfile = FilterLookProfile(
                exposure = 0.02f, contrast = 1.24f, saturation = 1.40f, tint = 0.32f,
                temperature = -0.26f, shadowTintR = -0.06f, shadowTintG = 0.16f, shadowTintB = 0.28f,
                highlightTintR = 0.30f, highlightTintG = -0.06f, highlightTintB = 0.26f,
                bloom = 0.24f, chromaticAberration = 0.26f, vignette = 0.26f,
            ),
        ),
        LumaFilterPreset(
            id = "neon_night",
            displayName = "Neon Night",
            category = FilterCategory.CREATIVE,
            defaultIntensity = 0.92f,
            lookProfile = FilterLookProfile(
                exposure = -0.04f, contrast = 1.28f, saturation = 1.36f, temperature = -0.22f,
                tint = 0.28f, shadowTintR = 0.04f, shadowTintB = 0.28f,
                highlightTintR = 0.24f, highlightTintG = 0.08f, highlightTintB = 0.22f,
                halation = 0.34f, bloom = 0.28f, grain = 0.05f, vignette = 0.30f,
            ),
        ),
        LumaFilterPreset(
            id = "infrared",
            displayName = "Infrared",
            category = FilterCategory.CREATIVE,
            defaultIntensity = 0.94f,
            lookProfile = FilterLookProfile(
                exposure = 0.08f, contrast = 1.22f, saturation = 1.18f, tint = 0.42f,
                temperature = 0.18f, shadowTintR = 0.26f, shadowTintG = -0.14f, shadowTintB = -0.06f,
                highlightTintR = 0.30f, highlightTintG = 0.18f, highlightTintB = 0.22f,
                bloom = 0.22f, grain = 0.06f, vignette = 0.24f,
            ),
        ),
        LumaFilterPreset(
            id = "chromatic",
            displayName = "Chromatic",
            category = FilterCategory.CREATIVE,
            defaultIntensity = 0.92f,
            lookProfile = FilterLookProfile(
                contrast = 1.14f, saturation = 1.16f, chromaticAberration = 0.65f,
                bloom = 0.14f, vignette = 0.20f,
            ),
        ),
        LumaFilterPreset(
            id = "double_exposure",
            displayName = "Double Exp",
            category = FilterCategory.CREATIVE,
            defaultIntensity = 0.90f,
            lookProfile = FilterLookProfile(
                exposure = 0.12f, contrast = 1.04f, saturation = 0.86f, fade = 0.18f,
                bloom = 0.38f, chromaticAberration = 0.40f, lightLeak = 0.30f, vignette = 0.22f,
            ),
        ),
        LumaFilterPreset(
            id = "light_leak",
            displayName = "Light Leak",
            category = FilterCategory.CREATIVE,
            defaultIntensity = 0.92f,
            lookProfile = FilterLookProfile(
                exposure = 0.04f, contrast = 1.08f, saturation = 1.06f, fade = 0.10f,
                temperature = 0.18f, halation = 0.24f, lightLeak = 0.60f, grain = 0.055f,
                vignette = 0.22f,
            ),
        ),
        LumaFilterPreset(
            id = "experimental",
            displayName = "Experimental",
            category = FilterCategory.CREATIVE,
            defaultIntensity = 0.90f,
            lookProfile = FilterLookProfile(
                exposure = 0.02f, contrast = 1.26f, saturation = 1.32f, temperature = -0.34f,
                tint = 0.38f, shadowTintR = 0.18f, shadowTintG = -0.08f, shadowTintB = 0.22f,
                highlightTintR = -0.08f, highlightTintG = 0.22f, highlightTintB = 0.18f,
                chromaticAberration = 0.48f, lensDistortion = 0.14f, grain = 0.07f,
                scratches = 0.18f, vignette = 0.28f,
            ),
        ),

        // ── G. PRO COLOR FILM LAB SIGNATURES (12 original recipes) ────────────
        LumaFilterPreset(
            id = "lab_amber_transparency",
            displayName = "Amber Slide",
            category = FilterCategory.FILM,
            familyOverride = FilterFamily.SLIDE_TRANSPARENCY,
            descriptionOverride = "Rich archival transparency with dense blacks and amber glow",
            defaultIntensity = 0.90f,
            lookProfile = FilterLookProfile(
                exposure = 0.02f, contrast = 1.16f, vibrance = 0.28f, blacks = -0.22f,
                whites = 0.12f, temperature = 0.18f, grain = 0.032f, grainSize = 0.85f,
                vignette = 0.20f,
                curves = RgbCurves(
                    master = listOf(CurvePoint(0f, 0f), CurvePoint(0.24f, 0.17f), CurvePoint(0.76f, 0.83f), CurvePoint(1f, 0.98f)),
                ),
                hslMixer = HslMixer.NEUTRAL
                    .withShift(HslBand.RED, HslBandShift(hue = -0.10f, saturation = 0.24f, luminance = -0.08f))
                    .withShift(HslBand.BLUE, HslBandShift(saturation = 0.18f, luminance = -0.12f)),
                colorGrading = ThreeWayColorGrading(
                    shadows = ColorGradeWheel(215f, 0.14f, -0.05f),
                    highlights = ColorGradeWheel(38f, 0.20f, 0.04f),
                    balance = 0.10f,
                ),
            ),
        ),
        LumaFilterPreset(
            id = "lab_alpine_slide",
            displayName = "Alpine Slide",
            category = FilterCategory.FILM,
            familyOverride = FilterFamily.SLIDE_TRANSPARENCY,
            descriptionOverride = "Crisp cool blues and deep evergreen foliage for daylight scenes",
            defaultIntensity = 0.88f,
            lookProfile = FilterLookProfile(
                contrast = 1.14f, vibrance = 0.34f, highlights = -0.08f, blacks = -0.18f,
                temperature = -0.08f, grain = 0.028f, grainSize = 0.80f, vignette = 0.16f,
                hslMixer = HslMixer.NEUTRAL
                    .withShift(HslBand.GREEN, HslBandShift(hue = 0.14f, saturation = 0.22f, luminance = -0.10f))
                    .withShift(HslBand.AQUA, HslBandShift(saturation = 0.25f, luminance = -0.06f))
                    .withShift(HslBand.BLUE, HslBandShift(saturation = 0.28f, luminance = -0.14f)),
            ),
        ),
        LumaFilterPreset(
            id = "lab_muted_reportage",
            displayName = "Muted Reportage",
            category = FilterCategory.CINEMATIC,
            familyOverride = FilterFamily.SLIDE_TRANSPARENCY,
            descriptionOverride = "Restrained documentary contrast with slate-teal skies",
            defaultIntensity = 0.90f,
            lookProfile = FilterLookProfile(
                contrast = 1.12f, saturation = 0.82f, shadows = -0.10f, whites = -0.10f,
                blacks = -0.12f, fade = 0.05f, grain = 0.042f, vignette = 0.20f,
                hslMixer = HslMixer.NEUTRAL
                    .withShift(HslBand.GREEN, HslBandShift(hue = -0.12f, saturation = -0.35f, luminance = -0.12f))
                    .withShift(HslBand.BLUE, HslBandShift(hue = -0.16f, saturation = -0.15f, luminance = -0.10f)),
                colorGrading = ThreeWayColorGrading(
                    shadows = ColorGradeWheel(198f, 0.18f, 0f),
                    midtones = ColorGradeWheel(42f, 0.06f, 0f),
                ),
            ),
        ),
        LumaFilterPreset(
            id = "lab_cream_instant",
            displayName = "Cream Instant",
            category = FilterCategory.DREAMY,
            familyOverride = FilterFamily.INSTANT_PRINT,
            descriptionOverride = "Soft instant emulsion with creamy highlights and cool shadows",
            defaultIntensity = 0.90f,
            lookProfile = FilterLookProfile(
                exposure = 0.08f, contrast = 0.96f, vibrance = 0.10f, highlights = -0.16f,
                shadows = 0.18f, blacks = 0.16f, whites = -0.10f, fade = 0.12f,
                bloom = 0.18f, grain = 0.048f, grainSize = 1.25f, grainColor = 0.22f,
                vignette = 0.22f,
                colorGrading = ThreeWayColorGrading(
                    shadows = ColorGradeWheel(210f, 0.22f, 0.04f),
                    highlights = ColorGradeWheel(46f, 0.18f, 0.02f),
                ),
            ),
        ),
        LumaFilterPreset(
            id = "lab_expired_pastel",
            displayName = "Expired Pastel",
            category = FilterCategory.DREAMY,
            familyOverride = FilterFamily.INSTANT_PRINT,
            descriptionOverride = "Aged instant chemistry with gentle magenta-teal colour drift",
            defaultIntensity = 0.88f,
            lookProfile = FilterLookProfile(
                exposure = 0.06f, contrast = 0.92f, saturation = 0.86f, fade = 0.18f,
                blacks = 0.20f, grain = 0.060f, grainSize = 1.35f, grainColor = 0.35f,
                bloom = 0.14f, lightLeak = 0.18f, vignette = 0.24f,
                curves = RgbCurves(
                    red = listOf(CurvePoint(0f, 0.04f), CurvePoint(0.5f, 0.50f), CurvePoint(1f, 0.94f)),
                    blue = listOf(CurvePoint(0f, 0.06f), CurvePoint(0.5f, 0.52f), CurvePoint(1f, 0.92f)),
                ),
            ),
        ),
        LumaFilterPreset(
            id = "lab_medium_natural",
            displayName = "Medium Natural",
            category = FilterCategory.FILM,
            familyOverride = FilterFamily.CAMERA_CHARACTER,
            descriptionOverride = "True-to-life medium-format smoothness with gentle highlight roll-off",
            defaultIntensity = 0.85f,
            lookProfile = FilterLookProfile(
                contrast = 1.04f, vibrance = 0.16f, highlights = -0.18f, shadows = 0.12f,
                whites = -0.06f, grain = 0.018f, grainSize = 0.72f,
                curves = RgbCurves(
                    master = listOf(CurvePoint(0f, 0f), CurvePoint(0.25f, 0.24f), CurvePoint(0.80f, 0.82f), CurvePoint(1f, 0.99f)),
                ),
                hslMixer = HslMixer.NEUTRAL
                    .withShift(HslBand.ORANGE, HslBandShift(hue = 0.05f, saturation = -0.04f, luminance = 0.06f)),
            ),
        ),
        LumaFilterPreset(
            id = "lab_pocket_rangefinder",
            displayName = "Pocket Street",
            category = FilterCategory.RETRO_DIGITAL,
            familyOverride = FilterFamily.CAMERA_CHARACTER,
            descriptionOverride = "Graphic street contrast with quiet colours and crisp blacks",
            defaultIntensity = 0.90f,
            lookProfile = FilterLookProfile(
                contrast = 1.18f, saturation = 0.86f, blacks = -0.24f, whites = 0.10f,
                sharpness = 0.14f, grain = 0.052f, grainSize = 1.1f, vignette = 0.26f,
                colorGrading = ThreeWayColorGrading(
                    shadows = ColorGradeWheel(205f, 0.14f, -0.04f),
                    midtones = ColorGradeWheel(35f, 0.05f, 0f),
                ),
            ),
        ),
        LumaFilterPreset(
            id = "lab_wide_vista",
            displayName = "Wide Vista",
            category = FilterCategory.CINEMATIC,
            familyOverride = FilterFamily.CAMERA_CHARACTER,
            descriptionOverride = "Panoramic warmth tuned for 2.39:1 widescreen storytelling",
            defaultIntensity = 0.90f,
            lookProfile = FilterLookProfile(
                contrast = 1.12f, vibrance = 0.22f, blacks = -0.14f, whites = 0.08f,
                temperature = 0.14f, halation = 0.16f, halationWarmth = 0.72f,
                grain = 0.036f, grainSize = 0.90f, vignette = 0.20f,
                colorGrading = ThreeWayColorGrading(
                    shadows = ColorGradeWheel(200f, 0.16f, 0f),
                    highlights = ColorGradeWheel(38f, 0.22f, 0.04f),
                ),
            ),
        ),
        LumaFilterPreset(
            id = "lab_halogen_night_800",
            displayName = "Halogen 800T",
            category = FilterCategory.CINEMATIC,
            familyOverride = FilterFamily.TUNGSTEN_CINEMA,
            descriptionOverride = "Tungsten night emulsion with cyan shadows and crimson halation",
            defaultIntensity = 0.92f,
            lookProfile = FilterLookProfile(
                contrast = 1.14f, vibrance = 0.24f, temperature = -0.26f, tint = -0.04f,
                blacks = -0.16f, halation = 0.38f, halationWarmth = 0.18f, bloom = 0.18f,
                grain = 0.064f, grainSize = 1.25f, grainColor = 0.28f, vignette = 0.22f,
                colorGrading = ThreeWayColorGrading(
                    shadows = ColorGradeWheel(196f, 0.28f, -0.04f),
                    highlights = ColorGradeWheel(26f, 0.14f, 0.04f),
                ),
            ),
        ),
        LumaFilterPreset(
            id = "lab_daylight_studio_250",
            displayName = "Studio 250D",
            category = FilterCategory.CINEMATIC,
            familyOverride = FilterFamily.TUNGSTEN_CINEMA,
            descriptionOverride = "Clean daylight cinema negative with wide latitude and gentle teal",
            defaultIntensity = 0.88f,
            lookProfile = FilterLookProfile(
                contrast = 1.06f, vibrance = 0.14f, highlights = -0.14f, shadows = 0.16f,
                fade = 0.04f, halation = 0.10f, halationWarmth = 0.60f,
                grain = 0.030f, grainSize = 0.85f,
                colorGrading = ThreeWayColorGrading(
                    shadows = ColorGradeWheel(192f, 0.12f, 0f),
                    highlights = ColorGradeWheel(40f, 0.10f, 0f),
                ),
            ),
        ),
        LumaFilterPreset(
            id = "lab_red_filter_street",
            displayName = "Mono + Red",
            category = FilterCategory.BLACK_WHITE,
            familyOverride = FilterFamily.BLACK_WHITE_LAB,
            descriptionOverride = "Classic red-filter B&W for dramatic skies and bright skin",
            defaultIntensity = 0.94f,
            lookProfile = FilterLookProfile(
                contrast = 1.26f, saturation = 0f, monoMix = 1f, blacks = -0.22f, whites = 0.12f,
                grain = 0.056f, grainSize = 1.15f, vignette = 0.26f,
                curves = RgbCurves(
                    master = listOf(CurvePoint(0f, 0f), CurvePoint(0.22f, 0.14f), CurvePoint(0.74f, 0.84f), CurvePoint(1f, 1f)),
                ),
                hslMixer = HslMixer.NEUTRAL
                    .withShift(HslBand.RED, HslBandShift(luminance = 0.35f))
                    .withShift(HslBand.BLUE, HslBandShift(luminance = -0.45f)),
            ),
        ),
        LumaFilterPreset(
            id = "lab_silver_halide_3200",
            displayName = "Silver 3200",
            category = FilterCategory.BLACK_WHITE,
            familyOverride = FilterFamily.BLACK_WHITE_LAB,
            descriptionOverride = "Fast low-light monochrome with bold organic silver grain",
            defaultIntensity = 0.92f,
            lookProfile = FilterLookProfile(
                contrast = 1.22f, saturation = 0f, monoMix = 1f, blacks = -0.14f, fade = 0.08f,
                grain = 0.115f, grainSize = 1.55f, halation = 0.12f, halationWarmth = 0.55f,
                vignette = 0.28f,
            ),
        ),
    )

    override fun getPresets(): List<FilterPreset> = presets

    override fun getPresetsByCategory(category: FilterCategory): List<FilterPreset> =
        if (category == FilterCategory.ORIGINAL) presets else presets.filter { it.category == category }

    override fun getById(id: String): FilterPreset? =
        presets.firstOrNull { it.id == id }
}
