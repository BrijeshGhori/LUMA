package com.luma.camera.domain.model

import kotlin.math.abs

/**
 * Single authoritative, immutable editing configuration consumed by both the
 * live photo editor preview and full-resolution export pipeline.
 *
 * Every field maps 1:1 to a real, implemented control in the LUMA editor UI
 * and a real shader/renderer operation — no unimplemented placeholder fields.
 */
data class EditingState(
    val presetId: String = ORIGINAL_PRESET_ID,
    val intensity: Float = 0f,
    val exposure: Float = 0f,
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val whites: Float = 0f,
    val blacks: Float = 0f,
    val fade: Float = 0f,
    val saturation: Float = 0f,
    val vibrance: Float = 0f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val sharpness: Float = 0f,
    val grain: Float = 0f,
    val grainSize: Float = 0f,
    val grainColor: Float = 0f,
    val vignette: Float = 0f,
    val bloom: Float = 0f,
    val halation: Float = 0f,
    val halationWarmth: Float = 0f,
    val chromaticAberration: Float = 0f,
    val lightLeak: Float = 0f,
    val dust: Float = 0f,
    val scratches: Float = 0f,
    val lensDistortion: Float = 0f,
    val curves: RgbCurves = RgbCurves.IDENTITY,
    val hslMixer: HslMixer = HslMixer.NEUTRAL,
    val colorGrading: ThreeWayColorGrading = ThreeWayColorGrading.NEUTRAL,
    val optics: OpticsState = OpticsState.NEUTRAL,
    val retouch: RetouchState = RetouchState.NEUTRAL,
    val composition: CompositionState = CompositionState.NEUTRAL,
    val frame: FrameConfig = FrameConfig.NONE,
    val dateStampEnabled: Boolean = false,
    val dateStampConfig: DateStampConfig = DateStampConfig(),
) {
    /** Converts to [FilterParameters] for filter engine & camera strip interoperability. */
    fun toFilterParameters(): FilterParameters = FilterParameters(
        presetId = presetId,
        intensity = if (presetId == ORIGINAL_PRESET_ID) 0f else intensity.coerceIn(0f, 1f),
        exposureOverride = exposure,
        brightnessOverride = brightness,
        contrastOverride = contrast,
        highlightsOverride = highlights,
        shadowsOverride = shadows,
        whitesOverride = whites,
        blacksOverride = blacks,
        fadeOverride = fade,
        saturationOverride = saturation,
        vibranceOverride = vibrance,
        temperatureShift = temperature,
        tintShift = tint,
        sharpnessOverride = sharpness,
        grainAmount = grain,
        grainSizeOverride = grainSize,
        grainColorOverride = grainColor,
        vignetteAmount = vignette,
        bloomAmount = bloom,
        halationAmount = halation,
        halationWarmthOverride = halationWarmth,
        chromaticAberrationAmount = chromaticAberration,
        lightLeakAmount = lightLeak,
        dustAmount = dust,
        scratchesAmount = scratches,
        lensDistortionAmount = lensDistortion,
        curvesOverride = curves,
        hslMixerOverride = hslMixer,
        colorGradingOverride = colorGrading,
        dateStampEnabled = dateStampEnabled,
        dateStampConfig = dateStampConfig,
    )

    /**
     * Returns true if this state differs meaningfully from [baseline],
     * accounting for floating-point tolerance on numeric sliders.
     */
    fun hasChangesComparedTo(
        baseline: EditingState,
        epsilon: Float = DEFAULT_FLOAT_EPSILON,
    ): Boolean {
        if (presetId != baseline.presetId) return true
        if (dateStampEnabled != baseline.dateStampEnabled) return true
        if (!dateStampConfig.approxEquals(baseline.dateStampConfig, epsilon)) return true
        // When both states use Original, preset intensity has no visual meaning.
        if (presetId != ORIGINAL_PRESET_ID && !approxEqual(intensity, baseline.intensity, epsilon)) {
            return true
        }
        return !approxEqual(exposure, baseline.exposure, epsilon) ||
            !approxEqual(brightness, baseline.brightness, epsilon) ||
            !approxEqual(contrast, baseline.contrast, epsilon) ||
            !approxEqual(highlights, baseline.highlights, epsilon) ||
            !approxEqual(shadows, baseline.shadows, epsilon) ||
            !approxEqual(whites, baseline.whites, epsilon) ||
            !approxEqual(blacks, baseline.blacks, epsilon) ||
            !approxEqual(fade, baseline.fade, epsilon) ||
            !approxEqual(saturation, baseline.saturation, epsilon) ||
            !approxEqual(vibrance, baseline.vibrance, epsilon) ||
            !approxEqual(temperature, baseline.temperature, epsilon) ||
            !approxEqual(tint, baseline.tint, epsilon) ||
            !approxEqual(sharpness, baseline.sharpness, epsilon) ||
            !approxEqual(grain, baseline.grain, epsilon) ||
            !approxEqual(grainSize, baseline.grainSize, epsilon) ||
            !approxEqual(grainColor, baseline.grainColor, epsilon) ||
            !approxEqual(vignette, baseline.vignette, epsilon) ||
            !approxEqual(bloom, baseline.bloom, epsilon) ||
            !approxEqual(halation, baseline.halation, epsilon) ||
            !approxEqual(halationWarmth, baseline.halationWarmth, epsilon) ||
            !approxEqual(chromaticAberration, baseline.chromaticAberration, epsilon) ||
            !approxEqual(lightLeak, baseline.lightLeak, epsilon) ||
            !approxEqual(dust, baseline.dust, epsilon) ||
            !approxEqual(scratches, baseline.scratches, epsilon) ||
            !approxEqual(lensDistortion, baseline.lensDistortion, epsilon) ||
            curves.hasChangesComparedTo(baseline.curves, epsilon) ||
            hslMixer.hasChangesComparedTo(baseline.hslMixer, epsilon) ||
            colorGrading.hasChangesComparedTo(baseline.colorGrading, epsilon) ||
            !optics.approxEquals(baseline.optics, epsilon) ||
            !retouch.approxEquals(baseline.retouch, epsilon) ||
            !composition.approxEquals(baseline.composition, epsilon) ||
            !frame.approxEquals(baseline.frame, epsilon)
    }

    /** Returns true when at least one manual override is non-zero (ignoring preset choice). */
    fun hasManualOverrides(epsilon: Float = DEFAULT_FLOAT_EPSILON): Boolean =
        abs(exposure) > epsilon ||
            abs(brightness) > epsilon ||
            abs(contrast) > epsilon ||
            abs(highlights) > epsilon ||
            abs(shadows) > epsilon ||
            abs(whites) > epsilon ||
            abs(blacks) > epsilon ||
            abs(fade) > epsilon ||
            abs(saturation) > epsilon ||
            abs(vibrance) > epsilon ||
            abs(temperature) > epsilon ||
            abs(tint) > epsilon ||
            abs(sharpness) > epsilon ||
            abs(grain) > epsilon ||
            abs(grainSize) > epsilon ||
            abs(grainColor) > epsilon ||
            abs(vignette) > epsilon ||
            abs(bloom) > epsilon ||
            abs(halation) > epsilon ||
            abs(halationWarmth) > epsilon ||
            abs(chromaticAberration) > epsilon ||
            abs(lightLeak) > epsilon ||
            abs(dust) > epsilon ||
            abs(scratches) > epsilon ||
            abs(lensDistortion) > epsilon ||
            !curves.isIdentity(epsilon) ||
            !hslMixer.isNeutral(epsilon) ||
            !colorGrading.isNeutral(epsilon) ||
            !optics.isNeutral(epsilon) ||
            !retouch.isNeutral() ||
            !composition.isNeutral(epsilon) ||
            frame.isEnabled

    /** Returns true if applying this state would visually modify an image. */
    fun hasAnyVisualEffect(epsilon: Float = DEFAULT_FLOAT_EPSILON): Boolean =
        dateStampEnabled ||
            (presetId != ORIGINAL_PRESET_ID && intensity > epsilon) ||
            hasManualOverrides(epsilon)

    companion object {
        const val ORIGINAL_PRESET_ID = "original"
        const val DEFAULT_FLOAT_EPSILON = 1e-4f

        fun fromFilterParameters(params: FilterParameters): EditingState = EditingState(
            presetId = params.presetId,
            intensity = if (params.presetId == ORIGINAL_PRESET_ID) 0f else params.intensity.coerceIn(0f, 1f),
            exposure = params.exposureOverride,
            brightness = params.brightnessOverride,
            contrast = params.contrastOverride,
            highlights = params.highlightsOverride,
            shadows = params.shadowsOverride,
            whites = params.whitesOverride,
            blacks = params.blacksOverride,
            fade = params.fadeOverride,
            saturation = params.saturationOverride,
            vibrance = params.vibranceOverride,
            temperature = params.temperatureShift,
            tint = params.tintShift,
            sharpness = params.sharpnessOverride,
            grain = params.grainAmount,
            grainSize = params.grainSizeOverride,
            grainColor = params.grainColorOverride,
            vignette = params.vignetteAmount,
            bloom = params.bloomAmount,
            halation = params.halationAmount,
            halationWarmth = params.halationWarmthOverride,
            chromaticAberration = params.chromaticAberrationAmount,
            lightLeak = params.lightLeakAmount,
            dust = params.dustAmount,
            scratches = params.scratchesAmount,
            lensDistortion = params.lensDistortionAmount,
            curves = params.curvesOverride,
            hslMixer = params.hslMixerOverride,
            colorGrading = params.colorGradingOverride,
            dateStampEnabled = params.dateStampEnabled,
            dateStampConfig = params.dateStampConfig,
        )

        fun approxEqual(a: Float, b: Float, epsilon: Float = DEFAULT_FLOAT_EPSILON): Boolean =
            abs(a - b) <= epsilon
    }
}
