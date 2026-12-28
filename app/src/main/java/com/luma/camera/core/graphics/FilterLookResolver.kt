package com.luma.camera.core.graphics

import com.luma.camera.domain.model.EditingState
import com.luma.camera.domain.model.FilterLookProfile
import com.luma.camera.domain.model.FilterParameters
import com.luma.camera.domain.model.FilterPreset
import com.luma.camera.domain.model.RgbCurves
import kotlin.math.abs

/**
 * Pure Kotlin look-resolution math shared identically across:
 * - Live camera OES shader
 * - Photo editor preview
 * - Full-resolution photo export (GPU and CPU fallback)
 * - Unit tests
 *
 * Preset look parameters are scaled toward neutral by `presetIntensity`, while
 * explicit user overrides are applied at full weight (1.0) so adjusting sliders
 * always produces the exact intended effect even when a preset is at 0% or Original.
 */
object FilterLookResolver {

    private const val EPS = 1e-4f

    fun resolve(
        preset: FilterPreset?,
        parameters: FilterParameters?,
    ): FilterLookProfile {
        val base = preset?.lookProfile ?: FilterLookProfile()
        val presetIntensity = if (preset == null || preset.id == EditingState.ORIGINAL_PRESET_ID) {
            0f
        } else {
            (parameters?.intensity ?: preset.defaultIntensity).coerceIn(0f, 1f)
        }
        val scaledBase = scalePresetLook(base, presetIntensity)
        if (parameters == null) return scaledBase
        return applyOverrides(scaledBase, parameters)
    }

    fun resolve(
        preset: FilterPreset?,
        editingState: EditingState,
    ): FilterLookProfile = resolve(preset, editingState.toFilterParameters())

    fun hasVisualEffect(look: FilterLookProfile, eps: Float = EPS): Boolean =
        abs(look.exposure) > eps ||
            abs(look.brightness) > eps ||
            abs(look.contrast - 1f) > eps ||
            abs(look.saturation - 1f) > eps ||
            abs(look.vibrance) > eps ||
            abs(look.highlights) > eps ||
            abs(look.shadows) > eps ||
            abs(look.whites) > eps ||
            abs(look.blacks) > eps ||
            abs(look.fade) > eps ||
            abs(look.curveContrast) > eps ||
            abs(look.sharpness) > eps ||
            abs(look.temperature) > eps ||
            abs(look.tint) > eps ||
            abs(look.monoMix) > eps ||
            abs(look.shadowTintR) > eps ||
            abs(look.shadowTintG) > eps ||
            abs(look.shadowTintB) > eps ||
            abs(look.highlightTintR) > eps ||
            abs(look.highlightTintG) > eps ||
            abs(look.highlightTintB) > eps ||
            abs(look.grain) > eps ||
            abs(look.vignette) > eps ||
            abs(look.bloom) > eps ||
            abs(look.halation) > eps ||
            abs(look.chromaticAberration) > eps ||
            abs(look.lightLeak) > eps ||
            abs(look.dust) > eps ||
            abs(look.scratches) > eps ||
            abs(look.lensDistortion) > eps ||
            abs(look.scanline) > eps ||
            !look.curves.isIdentity(eps) ||
            !look.hslMixer.isNeutral(eps) ||
            !look.colorGrading.isNeutral(eps)

    /** Builds the composed `256×1` RGBA8888 curve LUT bytes when preset or override curves are active. */
    fun buildCurveLutBytes(preset: FilterPreset?, parameters: FilterParameters?): ByteArray? {
        val baseCurves = preset?.lookProfile?.curves ?: RgbCurves.IDENTITY
        val presetIntensity = if (preset == null || preset.id == EditingState.ORIGINAL_PRESET_ID) {
            0f
        } else {
            (parameters?.intensity ?: preset.defaultIntensity).coerceIn(0f, 1f)
        }
        val overrideCurves = parameters?.curvesOverride ?: RgbCurves.IDENTITY
        val hasPreset = presetIntensity > 0.001f && !baseCurves.isIdentity()
        val hasOverride = !overrideCurves.isIdentity()
        if (!hasPreset && !hasOverride) return null
        return ProColorMath.buildCurveLutRgba(baseCurves, presetIntensity, overrideCurves)
    }

    private fun scalePresetLook(base: FilterLookProfile, intensity: Float): FilterLookProfile {
        val k = intensity.coerceIn(0f, 1f)
        if (k <= 0.0001f) return FilterLookProfile()
        if (k >= 0.9999f) return base
        return FilterLookProfile(
            exposure = base.exposure * k,
            brightness = base.brightness * k,
            contrast = 1f + (base.contrast - 1f) * k,
            saturation = 1f + (base.saturation - 1f) * k,
            vibrance = base.vibrance * k,
            highlights = base.highlights * k,
            shadows = base.shadows * k,
            whites = base.whites * k,
            blacks = base.blacks * k,
            fade = base.fade * k,
            curveContrast = base.curveContrast * k,
            sharpness = base.sharpness * k,
            temperature = base.temperature * k,
            tint = base.tint * k,
            monoMix = base.monoMix * k,
            shadowTintR = base.shadowTintR * k,
            shadowTintG = base.shadowTintG * k,
            shadowTintB = base.shadowTintB * k,
            highlightTintR = base.highlightTintR * k,
            highlightTintG = base.highlightTintG * k,
            highlightTintB = base.highlightTintB * k,
            grain = base.grain * k,
            grainSize = base.grainSize,
            grainColor = base.grainColor * k,
            vignette = base.vignette * k,
            bloom = base.bloom * k,
            halation = base.halation * k,
            halationWarmth = base.halationWarmth,
            chromaticAberration = base.chromaticAberration * k,
            lightLeak = base.lightLeak * k,
            dust = base.dust * k,
            scratches = base.scratches * k,
            lensDistortion = base.lensDistortion * k,
            scanline = base.scanline * k,
            curves = base.curves,
            hslMixer = base.hslMixer.scaleBy(k),
            colorGrading = base.colorGrading.scaleBy(k),
        )
    }

    private fun applyOverrides(base: FilterLookProfile, p: FilterParameters): FilterLookProfile =
        base.copy(
            exposure = (base.exposure + p.exposureOverride).coerceIn(-1.5f, 1.5f),
            brightness = (base.brightness + p.brightnessOverride).coerceIn(-0.6f, 0.6f),
            contrast = (base.contrast + p.contrastOverride).coerceIn(0.4f, 1.8f),
            saturation = (base.saturation + p.saturationOverride).coerceIn(0f, 2.0f),
            vibrance = (base.vibrance + p.vibranceOverride).coerceIn(-1f, 1f),
            highlights = (base.highlights + p.highlightsOverride).coerceIn(-1f, 1f),
            shadows = (base.shadows + p.shadowsOverride).coerceIn(-1f, 1f),
            whites = (base.whites + p.whitesOverride).coerceIn(-1f, 1f),
            blacks = (base.blacks + p.blacksOverride).coerceIn(-1f, 1f),
            fade = (base.fade + p.fadeOverride).coerceIn(0f, 0.45f),
            sharpness = (base.sharpness + p.sharpnessOverride).coerceIn(0f, 1f),
            temperature = (base.temperature + p.temperatureShift).coerceIn(-1f, 1f),
            tint = (base.tint + p.tintShift).coerceIn(-1f, 1f),
            grain = (base.grain + p.grainAmount).coerceIn(0f, 0.25f),
            grainSize = (base.grainSize + p.grainSizeOverride).coerceIn(0.5f, 2.5f),
            grainColor = (base.grainColor + p.grainColorOverride).coerceIn(0f, 1f),
            vignette = (base.vignette + p.vignetteAmount).coerceIn(0f, 0.75f),
            bloom = (base.bloom + p.bloomAmount).coerceIn(0f, 0.8f),
            halation = (base.halation + p.halationAmount).coerceIn(0f, 0.7f),
            halationWarmth = (base.halationWarmth + p.halationWarmthOverride).coerceIn(0f, 1f),
            chromaticAberration = (base.chromaticAberration + p.chromaticAberrationAmount).coerceIn(0f, 1f),
            lightLeak = (base.lightLeak + p.lightLeakAmount).coerceIn(0f, 0.85f),
            dust = (base.dust + p.dustAmount).coerceIn(0f, 0.85f),
            scratches = (base.scratches + p.scratchesAmount).coerceIn(0f, 0.65f),
            lensDistortion = (base.lensDistortion + p.lensDistortionAmount).coerceIn(-0.3f, 0.3f),
            curves = if (!p.curvesOverride.isIdentity()) p.curvesOverride else base.curves,
            hslMixer = base.hslMixer.combineWith(p.hslMixerOverride),
            colorGrading = base.colorGrading.combineWith(p.colorGradingOverride),
        )
}
