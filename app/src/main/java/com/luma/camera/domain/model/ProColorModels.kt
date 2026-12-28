package com.luma.camera.domain.model

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The 9 original LUMA Film Lab families shared identically across
 * Live Camera, Photo Studio, and Video Studio.
 */
enum class FilterFamily(val displayName: String) {
    DAYLIGHT_NEGATIVE("Daylight Neg"),
    TUNGSTEN_CINEMA("Tungsten & Cine"),
    SLIDE_TRANSPARENCY("Slide"),
    INSTANT_PRINT("Instant"),
    BLACK_WHITE_LAB("B&W Lab"),
    COMPACT_NOSTALGIA("Compact & Retro"),
    CAMERA_CHARACTER("Camera"),
    CREATIVE_EXPERIMENTAL("Creative"),
    CUSTOM_LUT("Custom LUTs"),
}

/**
 * Declares how faithfully a film recipe renders on live OES camera/video targets
 * versus full multi-tap still-image preview/export.
 */
data class FilmCompatibility(
    val liveGradeSupported: Boolean = true,
    val approximatedInLive: List<String> = emptyList(),
    val notes: String = "",
) {
    val hasApproximations: Boolean
        get() = approximatedInLive.isNotEmpty()
}

enum class CurveChannel(val label: String) {
    MASTER("RGB"),
    RED("R"),
    GREEN("G"),
    BLUE("B"),
}

data class CurvePoint(
    val x: Float,
    val y: Float,
) {
    fun clamped(): CurvePoint = CurvePoint(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
}

/**
 * Non-destructive RGB tone curves (Master + R/G/B channels).
 * Evaluated on CPU via monotone cubic Hermite spline into a 1 KB `256×1` RGBA8888 texture.
 */
data class RgbCurves(
    val master: List<CurvePoint> = IDENTITY_POINTS,
    val red: List<CurvePoint> = IDENTITY_POINTS,
    val green: List<CurvePoint> = IDENTITY_POINTS,
    val blue: List<CurvePoint> = IDENTITY_POINTS,
) {
    fun pointsFor(channel: CurveChannel): List<CurvePoint> = when (channel) {
        CurveChannel.MASTER -> master
        CurveChannel.RED -> red
        CurveChannel.GREEN -> green
        CurveChannel.BLUE -> blue
    }

    fun withPoints(channel: CurveChannel, points: List<CurvePoint>): RgbCurves {
        val sorted = points.map { it.clamped() }.sortedBy { it.x }.ifEmpty { IDENTITY_POINTS }
        return when (channel) {
            CurveChannel.MASTER -> copy(master = sorted)
            CurveChannel.RED -> copy(red = sorted)
            CurveChannel.GREEN -> copy(green = sorted)
            CurveChannel.BLUE -> copy(blue = sorted)
        }
    }

    fun isIdentity(eps: Float = EPS): Boolean =
        channelIsIdentity(master, eps) &&
            channelIsIdentity(red, eps) &&
            channelIsIdentity(green, eps) &&
            channelIsIdentity(blue, eps)

    fun hasChangesComparedTo(other: RgbCurves, eps: Float = EPS): Boolean =
        !pointsApproxEqual(master, other.master, eps) ||
            !pointsApproxEqual(red, other.red, eps) ||
            !pointsApproxEqual(green, other.green, eps) ||
            !pointsApproxEqual(blue, other.blue, eps)

    companion object {
        const val EPS = 1e-4f
        val IDENTITY_POINTS: List<CurvePoint> = listOf(CurvePoint(0f, 0f), CurvePoint(1f, 1f))
        val IDENTITY: RgbCurves = RgbCurves()

        private fun channelIsIdentity(points: List<CurvePoint>, eps: Float): Boolean {
            if (points.isEmpty()) return true
            return points.all { abs(it.x - it.y) <= eps }
        }

        private fun pointsApproxEqual(a: List<CurvePoint>, b: List<CurvePoint>, eps: Float): Boolean {
            if (a.size != b.size) return false
            for (i in a.indices) {
                if (abs(a[i].x - b[i].x) > eps || abs(a[i].y - b[i].y) > eps) return false
            }
            return true
        }
    }
}

enum class HslBand(
    val shortLabel: String,
    val displayName: String,
    val centerHueDeg: Float,
    val swatchArgb: Long,
) {
    RED("R", "Red", 0f, 0xFFE5484DL),
    ORANGE("O", "Orange", 30f, 0xFFF78331L),
    YELLOW("Y", "Yellow", 60f, 0xFFF2C94CL),
    GREEN("G", "Green", 120f, 0xFF46A758L),
    AQUA("A", "Aqua", 180f, 0xFF36B3C8L),
    BLUE("B", "Blue", 220f, 0xFF3E7BF6L),
    PURPLE("P", "Purple", 270f, 0xFF8E5CD9L),
    MAGENTA("M", "Magenta", 320f, 0xFFE04F9EL),
}

/** Per-band offsets in `[-1, +1]`. */
data class HslBandShift(
    val hue: Float = 0f,
    val saturation: Float = 0f,
    val luminance: Float = 0f,
) {
    fun isNeutral(eps: Float = EPS): Boolean =
        abs(hue) <= eps && abs(saturation) <= eps && abs(luminance) <= eps

    fun approxEquals(other: HslBandShift, eps: Float = EPS): Boolean =
        abs(hue - other.hue) <= eps &&
            abs(saturation - other.saturation) <= eps &&
            abs(luminance - other.luminance) <= eps

    fun clamped(): HslBandShift = HslBandShift(
        hue = hue.coerceIn(-1f, 1f),
        saturation = saturation.coerceIn(-1f, 1f),
        luminance = luminance.coerceIn(-1f, 1f),
    )

    companion object {
        const val EPS = 1e-4f
        val NEUTRAL = HslBandShift()
    }
}

data class HslMixer(
    val bands: List<HslBandShift> = List(8) { HslBandShift.NEUTRAL },
) {
    init {
        require(bands.size == 8) { "HslMixer must contain exactly 8 bands." }
    }

    fun shiftFor(band: HslBand): HslBandShift = bands[band.ordinal]

    fun withShift(band: HslBand, shift: HslBandShift): HslMixer {
        val copy = bands.toMutableList()
        copy[band.ordinal] = shift.clamped()
        return HslMixer(copy)
    }

    fun isNeutral(eps: Float = HslBandShift.EPS): Boolean = bands.all { it.isNeutral(eps) }

    fun scaleBy(factor: Float): HslMixer {
        val k = factor.coerceIn(0f, 1f)
        if (k <= 0.0001f) return NEUTRAL
        if (k >= 0.9999f) return this
        return HslMixer(
            bands.map { b -> HslBandShift(b.hue * k, b.saturation * k, b.luminance * k) },
        )
    }

    fun combineWith(override: HslMixer): HslMixer = HslMixer(
        List(8) { i ->
            HslBandShift(
                hue = (bands[i].hue + override.bands[i].hue).coerceIn(-1f, 1f),
                saturation = (bands[i].saturation + override.bands[i].saturation).coerceIn(-1f, 1f),
                luminance = (bands[i].luminance + override.bands[i].luminance).coerceIn(-1f, 1f),
            )
        },
    )

    fun hasChangesComparedTo(other: HslMixer, eps: Float = HslBandShift.EPS): Boolean {
        for (i in 0 until 8) {
            if (!bands[i].approxEquals(other.bands[i], eps)) return true
        }
        return false
    }

    /** Packs 8 bands as 24 floats `[hue, sat, lum]` matching shader `uniform vec3 uHslShifts[8]`. */
    fun toPackedFloatArray(): FloatArray {
        val out = FloatArray(24)
        for (i in 0 until 8) {
            out[i * 3] = bands[i].hue
            out[i * 3 + 1] = bands[i].saturation
            out[i * 3 + 2] = bands[i].luminance
        }
        return out
    }

    companion object {
        val NEUTRAL = HslMixer()
    }
}

/**
 * Single wheel in 3-way colour grading.
 * - `hueDegrees`: `0..360`
 * - `saturation`: `0..1`
 * - `luminance`: `-1..1`
 */
data class ColorGradeWheel(
    val hueDegrees: Float = 0f,
    val saturation: Float = 0f,
    val luminance: Float = 0f,
) {
    fun isNeutral(eps: Float = EPS): Boolean =
        saturation <= eps && abs(luminance) <= eps

    /** Returns normalized zero-mean RGB tint vector representing this wheel's chromatic shift. */
    fun toRgbOffset(): Triple<Float, Float, Float> {
        val sat = saturation.coerceIn(0f, 1f)
        if (sat <= 0.0001f) return Triple(0f, 0f, 0f)
        val rad = ((hueDegrees % 360f) + 360f) % 360f * (PI / 180.0)
        // Perceptually balanced unit-circle chromaticity mapping matching RGB primaries at 0/120/240°.
        val r = (cos(rad)).toFloat()
        val g = (cos(rad - 2.0 * PI / 3.0)).toFloat()
        val b = (cos(rad - 4.0 * PI / 3.0)).toFloat()
        val maxAbs = maxOf(abs(r), abs(g), abs(b)).coerceAtLeast(1e-4f)
        return Triple(r / maxAbs * sat, g / maxAbs * sat, b / maxAbs * sat)
    }

    fun approxEquals(other: ColorGradeWheel, eps: Float = EPS): Boolean =
        abs(saturation - other.saturation) <= eps &&
            abs(luminance - other.luminance) <= eps &&
            (saturation <= eps || abs(shortestHueDiffDeg(hueDegrees, other.hueDegrees)) <= 0.25f)

    companion object {
        const val EPS = 1e-4f
        val NEUTRAL = ColorGradeWheel()

        private fun shortestHueDiffDeg(a: Float, b: Float): Float {
            val d = ((a - b) % 360f + 540f) % 360f - 180f
            return d
        }
    }
}

data class ThreeWayColorGrading(
    val shadows: ColorGradeWheel = ColorGradeWheel.NEUTRAL,
    val midtones: ColorGradeWheel = ColorGradeWheel.NEUTRAL,
    val highlights: ColorGradeWheel = ColorGradeWheel.NEUTRAL,
    val balance: Float = 0f,     // -1 (toward shadows) .. +1 (toward highlights)
    val blending: Float = 0.5f,  // 0 (hard zones) .. 1 (smooth overlap)
) {
    fun isNeutral(eps: Float = ColorGradeWheel.EPS): Boolean =
        shadows.isNeutral(eps) &&
            midtones.isNeutral(eps) &&
            highlights.isNeutral(eps)

    fun scaleBy(factor: Float): ThreeWayColorGrading {
        val k = factor.coerceIn(0f, 1f)
        if (k <= 0.0001f) return NEUTRAL
        if (k >= 0.9999f) return this
        return ThreeWayColorGrading(
            shadows = shadows.copy(saturation = shadows.saturation * k, luminance = shadows.luminance * k),
            midtones = midtones.copy(saturation = midtones.saturation * k, luminance = midtones.luminance * k),
            highlights = highlights.copy(saturation = highlights.saturation * k, luminance = highlights.luminance * k),
            balance = balance,
            blending = blending,
        )
    }

    fun combineWith(override: ThreeWayColorGrading): ThreeWayColorGrading {
        if (override.isNeutral() && abs(override.balance) <= 1e-4f && abs(override.blending - 0.5f) <= 1e-4f) {
            return this
        }
        if (isNeutral()) return override
        return ThreeWayColorGrading(
            shadows = blendWheels(shadows, override.shadows),
            midtones = blendWheels(midtones, override.midtones),
            highlights = blendWheels(highlights, override.highlights),
            balance = (balance + override.balance).coerceIn(-1f, 1f),
            blending = if (abs(override.blending - 0.5f) > 1e-4f) override.blending.coerceIn(0f, 1f) else blending,
        )
    }

    fun hasChangesComparedTo(other: ThreeWayColorGrading, eps: Float = ColorGradeWheel.EPS): Boolean =
        !shadows.approxEquals(other.shadows, eps) ||
            !midtones.approxEquals(other.midtones, eps) ||
            !highlights.approxEquals(other.highlights, eps) ||
            abs(balance - other.balance) > eps ||
            abs(blending - other.blending) > eps

    companion object {
        val NEUTRAL = ThreeWayColorGrading()

        private fun blendWheels(base: ColorGradeWheel, over: ColorGradeWheel): ColorGradeWheel {
            if (over.isNeutral()) return base
            if (base.isNeutral()) return over
            val (br, bg, bb) = base.toRgbOffset()
            val (or, og, ob) = over.toRgbOffset()
            val r = br + or
            val g = bg + og
            val b = bb + ob
            val mag = maxOf(abs(r), abs(g), abs(b)).coerceIn(0f, 1f)
            val hue = ((kotlin.math.atan2(
                ((g - b) * 0.8660254f).toDouble(),
                (r - 0.5f * (g + b)).toDouble(),
            ) * 180.0 / PI).toFloat() + 360f) % 360f
            return ColorGradeWheel(
                hueDegrees = hue,
                saturation = mag,
                luminance = (base.luminance + over.luminance).coerceIn(-1f, 1f),
            )
        }
    }
}
