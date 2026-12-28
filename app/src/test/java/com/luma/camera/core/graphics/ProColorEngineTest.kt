package com.luma.camera.core.graphics

import com.luma.camera.domain.model.ColorGradeWheel
import com.luma.camera.domain.model.CurveChannel
import com.luma.camera.domain.model.CurvePoint
import com.luma.camera.domain.model.EditingState
import com.luma.camera.domain.model.FilterFamily
import com.luma.camera.domain.model.FilterLookProfile
import com.luma.camera.domain.model.FilterParameters
import com.luma.camera.domain.model.HslBand
import com.luma.camera.domain.model.HslBandShift
import com.luma.camera.domain.model.HslMixer
import com.luma.camera.domain.model.RgbCurves
import com.luma.camera.domain.model.ThreeWayColorGrading
import com.luma.camera.feature.filters.LumaFilterCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ProColorEngineTest {

    private val catalog = LumaFilterCatalog()

    @Test
    fun identityCurveProducesExactLinearLutAndLookup() {
        val rgba = ProColorMath.buildCurveLutRgba(RgbCurves.IDENTITY, presetIntensity = 1f)
        assertEquals(ProColorMath.CURVE_LUT_SIZE * 4, rgba.size)
        val out = FloatArray(3)
        for (step in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
            ProColorMath.applyCurveLutRgb(rgba, step, step, step, out)
            assertEquals(step, out[0], 0.01f)
            assertEquals(step, out[1], 0.01f)
            assertEquals(step, out[2], 0.01f)
        }
    }

    @Test
    fun monotoneCubicSplinePreservesMonotonicityAndClamps() {
        val sCurve = listOf(
            CurvePoint(0f, 0.04f),
            CurvePoint(0.25f, 0.16f),
            CurvePoint(0.5f, 0.5f),
            CurvePoint(0.75f, 0.84f),
            CurvePoint(1f, 0.96f),
        )
        val samples = ProColorMath.sampleCurveArray(sCurve)
        assertEquals(256, samples.size)
        for (i in 1 until samples.size) {
            assertTrue("Spline non-monotonic at $i: ${samples[i - 1]} > ${samples[i]}", samples[i] >= samples[i - 1] - 1e-4f)
            assertTrue(samples[i] in 0f..1f)
        }
        assertEquals(0.04f, samples.first(), 0.005f)
        assertEquals(0.50f, samples[127], 0.015f)
        assertEquals(0.96f, samples.last(), 0.005f)
    }

    @Test
    fun curveIntensityInterpolatesAndComposesOverrides() {
        val liftCurve = RgbCurves(master = listOf(CurvePoint(0f, 0.20f), CurvePoint(1f, 1f)))
        val half = ProColorMath.buildCurveLutRgba(liftCurve, presetIntensity = 0.5f)
        assertEquals(0.10f, ProColorMath.sampleLut1DChannel(half, 3, 0f), 0.01f)

        val extraRed = RgbCurves(red = listOf(CurvePoint(0f, 0.10f), CurvePoint(1f, 1f)))
        val composed = ProColorMath.buildCurveLutRgba(liftCurve, presetIntensity = 1f, overrideCurves = extraRed)
        val out = FloatArray(3)
        ProColorMath.applyCurveLutRgb(composed, 0f, 0f, 0f, out)
        // Master lifts 0 -> 0.20; Red override then lifts 0.20 -> ~0.28.
        assertTrue("Expected red > green after override: r=${out[0]} g=${out[1]}", out[0] > out[1] + 0.05f)
    }

    @Test
    fun hslMixerNeutralSkipAndSmoothCircularWrap() {
        val out = FloatArray(3)
        ProColorMath.applyHslMixerRgb(0.4f, 0.6f, 0.2f, HslMixer.NEUTRAL, out)
        assertEquals(0.4f, out[0], 1e-5f)
        assertEquals(0.6f, out[1], 1e-5f)
        assertEquals(0.2f, out[2], 1e-5f)

        val mixer = HslMixer.NEUTRAL.withShift(HslBand.RED, HslBandShift(hue = 0.5f, saturation = 0.4f, luminance = 0f))
        assertEquals(24, mixer.toPackedFloatArray().size)
        val shift355 = FloatArray(3)
        val shift5 = FloatArray(3)
        ProColorMath.evaluateHslBandShifts(355f, mixer, shift355)
        ProColorMath.evaluateHslBandShifts(5f, mixer, shift5)
        assertTrue("Red band must wrap smoothly to 355°: ${shift355[0]}", shift355[0] > 10f)
        assertTrue("Red band must affect 5° smoothly (blending slightly with Orange): ${shift5[0]}", shift5[0] > 10f)
        assertTrue("355° and 5° should be smoothly close: ${shift355[0]} vs ${shift5[0]}", abs(shift355[0] - shift5[0]) < 2.5f)
        assertTrue("Red saturation shift must apply near 355°", shift355[1] > 0.3f)

        // Green hue (120°) should be untouched by Red band.
        val shiftGreen = FloatArray(3)
        ProColorMath.evaluateHslBandShifts(120f, mixer, shiftGreen)
        assertEquals(0f, shiftGreen[0], 1e-4f)
        assertEquals(0f, shiftGreen[1], 1e-4f)
    }

    @Test
    fun threeWayColorGradingWheelsBalanceAndBlending() {
        val grading = ThreeWayColorGrading(
            shadows = ColorGradeWheel(hueDegrees = 240f, saturation = 0.5f, luminance = -0.1f), // blue
            highlights = ColorGradeWheel(hueDegrees = 0f, saturation = 0.5f, luminance = 0.1f), // red
            balance = 0f,
            blending = 0.5f,
        )
        val shadowOut = FloatArray(3)
        val highOut = FloatArray(3)
        ProColorMath.applyThreeWayGrading(0.12f, 0.12f, 0.12f, grading, shadowOut)
        ProColorMath.applyThreeWayGrading(0.88f, 0.88f, 0.88f, grading, highOut)
        assertTrue("Shadows should shift cooler/bluer: $shadowOut", shadowOut[2] > shadowOut[0])
        assertTrue("Highlights should shift warmer/redder: $highOut", highOut[0] > highOut[2])

        val scaled = grading.scaleBy(0.5f)
        assertEquals(0.25f, scaled.shadows.saturation, 1e-4f)
        assertEquals(0f, grading.scaleBy(0f).shadows.saturation, 1e-4f)
        assertTrue(grading.scaleBy(0f).isNeutral())
    }

    @Test
    fun whitesBlacksAndVibranceRespectMasksAndSkinProtection() {
        val darkOut = FloatArray(3)
        val brightOut = FloatArray(3)
        ProColorMath.applyWhitesBlacks(0.08f, 0.08f, 0.08f, whites = 0.8f, blacks = 0f, outRgb = darkOut)
        ProColorMath.applyWhitesBlacks(0.90f, 0.90f, 0.90f, whites = 0.8f, blacks = 0f, outRgb = brightOut)
        assertEquals(0.08f, darkOut[0], 1e-4f)
        assertTrue(brightOut[0] > 0.95f)

        // Vibrance boosts muted colors relatively more than saturated colors AND protects skin tones.
        val skinOut = FloatArray(3)
        val coolOut = FloatArray(3)
        ProColorMath.applyVibrance(0.75f, 0.55f, 0.45f, vibrance = 0.6f, outRgb = skinOut)
        ProColorMath.applyVibrance(0.45f, 0.55f, 0.75f, vibrance = 0.6f, outRgb = coolOut)
        val skinDelta = abs(skinOut[0] - 0.75f) + abs(skinOut[2] - 0.45f)
        val coolDelta = abs(coolOut[0] - 0.45f) + abs(coolOut[2] - 0.75f)
        assertTrue("Equal-chroma cool tone should respond stronger than skin tone: cool=$coolDelta skin=$skinDelta", coolDelta > skinDelta)

        val mutedOut = FloatArray(3)
        ProColorMath.applyVibrance(0.48f, 0.50f, 0.58f, vibrance = 0.6f, outRgb = mutedOut)
        val mutedRel = (mutedOut.max() - mutedOut.min()) / 0.10f - 1f
        val coolRel = (coolOut.max() - coolOut.min()) / 0.30f - 1f
        assertTrue("Muted color should receive higher relative boost than saturated color: muted=$mutedRel cool=$coolRel", mutedRel > coolRel)
    }

    @Test
    fun halationWarmthMapsAcrossCrimsonToAmber() {
        val crimson = ProColorMath.halationTintRgb(0f)
        val amber = ProColorMath.halationTintRgb(1f)
        assertEquals(1f, crimson.first, 1e-4f)
        assertEquals(1f, amber.first, 1e-4f)
        assertTrue(amber.second > crimson.second)
        assertTrue(amber.third in 0f..1f)
    }

    @Test
    fun unifiedFilmLabCatalogPreservesAll52OriginalIdsAndPopulates8BuiltInFamilies() {
        val presets = catalog.getPresets()
        assertTrue("Expected at least 64 presets (52 original + 12 Pro Color flagships), got ${presets.size}", presets.size >= 64)
        val ids = presets.map { it.id }
        assertEquals("Preset IDs must be unique", ids.size, ids.toSet().size)

        val requiredOriginalIds = listOf(
            "original",
            "portra_warm", "portra_soft", "gold_200", "fuji_400", "classic_35mm",
            "ektar_vivid", "cine_film", "faded_negative", "soft_analog", "vintage_print",
            "ccd_camera", "y2k_flash", "digicam_2005", "disposable_cam", "vhs_tape",
            "retro_90s", "polaroid", "old_memories", "summer_2000", "digital_nostalgia",
            "teal_orange", "moody_blue", "golden_hour", "midnight", "dark_cinema",
            "warm_shadows", "desaturated_film", "urban_night", "sunset_cinema", "soft_drama",
            "soft_bloom", "pastel_dreams", "cloudy", "lavender", "peach_glow",
            "dreamlight", "soft_focus", "hazy_summer",
            "classic_mono", "high_contrast_bw", "silver_grain", "vintage_bw", "soft_mono", "noir",
            "cyberpunk", "neon_night", "infrared", "chromatic", "double_exposure", "light_leak", "experimental",
        )
        assertEquals(52, requiredOriginalIds.size)
        val idSet = ids.toSet()
        for (req in requiredOriginalIds) {
            assertTrue("Missing original preset '$req'", req in idSet)
        }

        val builtInFamilies = FilterFamily.entries.filter { it != FilterFamily.CUSTOM_LUT }
        for (family in builtInFamilies) {
            val count = presets.count { it.id != "original" && it.family == family }
            assertTrue("Family $family must contain at least one preset", count > 0)
        }

        for (preset in presets) {
            assertTrue("Preset ${preset.id} must have description", preset.description.isNotBlank())
            assertTrue("Preset ${preset.id} must declare live support", preset.compatibility.liveGradeSupported)
        }

        val original = catalog.getById("original")
        assertNotNull(original)
        assertFalse(FilterLookResolver.hasVisualEffect(FilterLookResolver.resolve(original, null)))
        assertNull(FilterLookResolver.buildCurveLutBytes(original, null))
    }

    @Test
    fun filterLookResolverScalesProColorFieldsAndRespectsCurveLutCreation() {
        val proPreset = catalog.getPresets().firstOrNull { !it.lookProfile.curves.isIdentity() }
        assertNotNull("Expected at least one Pro Color preset with RGB curves", proPreset)
        assertNotNull(FilterLookResolver.buildCurveLutBytes(proPreset, FilterParameters(presetId = proPreset!!.id, intensity = 0.8f)))
        assertNull(FilterLookResolver.buildCurveLutBytes(proPreset, FilterParameters(presetId = proPreset.id, intensity = 0f)))

        val atZero = FilterLookResolver.resolve(proPreset, FilterParameters(presetId = proPreset.id, intensity = 0f))
        assertFalse(FilterLookResolver.hasVisualEffect(atZero))

        val overrideParams = FilterParameters(
            presetId = "original",
            intensity = 0f,
            whitesOverride = 0.35f,
            blacksOverride = -0.25f,
            vibranceOverride = 0.4f,
            grainSizeOverride = 0.5f,
            grainColorOverride = 0.6f,
            halationWarmthOverride = 0.2f,
            curvesOverride = RgbCurves().withPoints(CurveChannel.RED, listOf(CurvePoint(0f, 0.1f), CurvePoint(1f, 1f))),
            hslMixerOverride = HslMixer.NEUTRAL.withShift(HslBand.BLUE, HslBandShift(saturation = 0.3f)),
            colorGradingOverride = ThreeWayColorGrading(midtones = ColorGradeWheel(40f, 0.25f, 0f)),
        )
        val resolved = FilterLookResolver.resolve(catalog.getById("original"), overrideParams)
        assertEquals(0.35f, resolved.whites, 1e-4f)
        assertEquals(-0.25f, resolved.blacks, 1e-4f)
        assertEquals(0.4f, resolved.vibrance, 1e-4f)
        assertEquals(1.5f, resolved.grainSize, 1e-4f)
        assertEquals(0.6f, resolved.grainColor, 1e-4f)
        assertEquals(0.7f, resolved.halationWarmth, 1e-4f)
        assertFalse(resolved.curves.isIdentity())
        assertFalse(resolved.hslMixer.isNeutral())
        assertFalse(resolved.colorGrading.isNeutral())
        assertNotNull(FilterLookResolver.buildCurveLutBytes(catalog.getById("original"), overrideParams))
    }

    @Test
    fun editingStateRoundTripsAndDetectsProColorDirtyChanges() {
        val base = EditingState()
        assertFalse(base.hasChangesComparedTo(EditingState()))
        assertFalse(base.hasManualOverrides())

        val edited = base.copy(
            whites = 0.2f,
            blacks = -0.15f,
            vibrance = 0.3f,
            grainSize = 0.4f,
            grainColor = 0.5f,
            halationWarmth = -0.2f,
            curves = RgbCurves().withPoints(CurveChannel.MASTER, listOf(CurvePoint(0f, 0.05f), CurvePoint(1f, 0.98f))),
            hslMixer = HslMixer.NEUTRAL.withShift(HslBand.ORANGE, HslBandShift(luminance = 0.2f)),
            colorGrading = ThreeWayColorGrading(shadows = ColorGradeWheel(210f, 0.3f, 0f)),
        )
        assertTrue(edited.hasChangesComparedTo(base))
        assertTrue(edited.hasManualOverrides())

        val roundTripped = EditingState.fromFilterParameters(edited.toFilterParameters())
        assertFalse(edited.hasChangesComparedTo(roundTripped))

        // Restoring original values clears dirty flag.
        val restored = edited.copy(
            whites = 0f,
            blacks = 0f,
            vibrance = 0f,
            grainSize = 0f,
            grainColor = 0f,
            halationWarmth = 0f,
            curves = RgbCurves.IDENTITY,
            hslMixer = HslMixer.NEUTRAL,
            colorGrading = ThreeWayColorGrading.NEUTRAL,
        )
        assertFalse(restored.hasChangesComparedTo(base))
    }
}
