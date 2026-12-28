package com.luma.camera.core.graphics

import com.luma.camera.domain.model.CurvePoint
import com.luma.camera.domain.model.HslBand
import com.luma.camera.domain.model.HslMixer
import com.luma.camera.domain.model.RgbCurves
import com.luma.camera.domain.model.ThreeWayColorGrading
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure Kotlin Pro Color Engine math shared identically by:
 * - GPU 1D Curve LUT generation (`CurveTextureLut` -> `FRAGMENT_SHADER_OES` & `FRAGMENT_SHADER_2D`)
 * - CPU fallback (`CpuFilterFallback`)
 * - JVM unit tests
 */
object ProColorMath {

    const val CURVE_LUT_SIZE = 256
    private const val CURVE_SCALE = 0.22f

    /**
     * Generates a `256×1` RGBA8888 curve LUT byte array (`1,024` bytes):
     * - `R`: red channel curve blended by [intensity]
     * - `G`: green channel curve blended by [intensity]
     * - `B`: blue channel curve blended by [intensity]
     * - `A`: master RGB curve blended by [intensity]
     *
     * When [presetCurves] and [overrideCurves] are both set, composes preset (scaled by [intensity])
     * followed by full-weight [overrideCurves].
     */
    fun buildCurveLutRgba(
        presetCurves: RgbCurves,
        presetIntensity: Float,
        overrideCurves: RgbCurves = RgbCurves.IDENTITY,
    ): ByteArray {
        val k = presetIntensity.coerceIn(0f, 1f)
        val hasPreset = k > 0.001f && !presetCurves.isIdentity()
        val hasOverride = !overrideCurves.isIdentity()

        val pM = if (hasPreset) sampleCurveArray(presetCurves.master) else null
        val pR = if (hasPreset) sampleCurveArray(presetCurves.red) else null
        val pG = if (hasPreset) sampleCurveArray(presetCurves.green) else null
        val pB = if (hasPreset) sampleCurveArray(presetCurves.blue) else null

        val oM = if (hasOverride) sampleCurveArray(overrideCurves.master) else null
        val oR = if (hasOverride) sampleCurveArray(overrideCurves.red) else null
        val oG = if (hasOverride) sampleCurveArray(overrideCurves.green) else null
        val oB = if (hasOverride) sampleCurveArray(overrideCurves.blue) else null

        fun evalComposed(i: Int, p: FloatArray?, o: FloatArray?): Int {
            val x = i / (CURVE_LUT_SIZE - 1).toFloat()
            val afterPreset = if (p != null) x + (p[i] - x) * k else x
            val finalVal = if (o != null) {
                sampleFloatArrayLinear(o, afterPreset)
            } else {
                afterPreset
            }
            return (finalVal.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        }

        val out = ByteArray(CURVE_LUT_SIZE * 4)
        for (i in 0 until CURVE_LUT_SIZE) {
            out[i * 4] = evalComposed(i, pR, oR).toByte()
            out[i * 4 + 1] = evalComposed(i, pG, oG).toByte()
            out[i * 4 + 2] = evalComposed(i, pB, oB).toByte()
            out[i * 4 + 3] = evalComposed(i, pM, oM).toByte()
        }
        return out
    }

    /** Evaluates a single channel's Fritsch–Carlson monotone cubic Hermite spline into 256 samples. */
    fun sampleCurveArray(rawPoints: List<CurvePoint>, size: Int = CURVE_LUT_SIZE): FloatArray {
        val pts = normalizePoints(rawPoints)
        val n = pts.size
        val out = FloatArray(size)
        if (n < 2) {
            for (i in 0 until size) out[i] = i / (size - 1).toFloat()
            return out
        }

        val d = FloatArray(n - 1)
        val h = FloatArray(n - 1)
        for (i in 0 until n - 1) {
            h[i] = (pts[i + 1].x - pts[i].x).coerceAtLeast(1e-5f)
            d[i] = (pts[i + 1].y - pts[i].y) / h[i]
        }

        val m = FloatArray(n)
        m[0] = d[0]
        m[n - 1] = d[n - 2]
        for (i in 1 until n - 1) {
            if (d[i - 1] * d[i] <= 0f) {
                m[i] = 0f
            } else {
                m[i] = 0.5f * (d[i - 1] + d[i])
            }
        }

        // Fritsch–Carlson monotonicity constraint (prevents ringing/overshoot).
        for (i in 0 until n - 1) {
            if (abs(d[i]) < 1e-6f) {
                m[i] = 0f
                m[i + 1] = 0f
            } else {
                val a = m[i] / d[i]
                val b = m[i + 1] / d[i]
                val s = a * a + b * b
                if (s > 9f) {
                    val tau = 3f / kotlin.math.sqrt(s)
                    m[i] = tau * a * d[i]
                    m[i + 1] = tau * b * d[i]
                }
            }
        }

        var seg = 0
        for (i in 0 until size) {
            val x = i / (size - 1).toFloat()
            while (seg < n - 2 && x > pts[seg + 1].x) seg += 1
            if (x <= pts[0].x) {
                out[i] = pts[0].y.coerceIn(0f, 1f)
            } else if (x >= pts[n - 1].x) {
                out[i] = pts[n - 1].y.coerceIn(0f, 1f)
            } else {
                val t = ((x - pts[seg].x) / h[seg]).coerceIn(0f, 1f)
                val t2 = t * t
                val t3 = t2 * t
                val h00 = 2f * t3 - 3f * t2 + 1f
                val h10 = t3 - 2f * t2 + t
                val h01 = -2f * t3 + 3f * t2
                val h11 = t3 - t2
                val y = h00 * pts[seg].y + h10 * h[seg] * m[seg] + h01 * pts[seg + 1].y + h11 * h[seg] * m[seg + 1]
                out[i] = y.coerceIn(0f, 1f)
            }
        }
        return out
    }

    /** Exact GL_LINEAR lookup helper matching `texture2D(uCurveTexture, vec2(x, 0.5))`. */
    fun sampleLut1DChannel(rgba: ByteArray, channelIndex: Int, x: Float): Float {
        val xc = x.coerceIn(0f, 1f) * (CURVE_LUT_SIZE - 1)
        val i0 = xc.toInt().coerceIn(0, CURVE_LUT_SIZE - 1)
        val i1 = (i0 + 1).coerceIn(0, CURVE_LUT_SIZE - 1)
        val f = xc - i0
        val v0 = (rgba[i0 * 4 + channelIndex].toInt() and 0xFF) / 255f
        val v1 = (rgba[i1 * 4 + channelIndex].toInt() and 0xFF) / 255f
        return v0 + (v1 - v0) * f
    }

    /** Applies Master (alpha channel) then R, G, B curves identically to GLSL shaders. */
    fun applyCurveLutRgb(rgba: ByteArray, r: Float, g: Float, b: Float, outRgb: FloatArray) {
        val mr = sampleLut1DChannel(rgba, 3, r)
        val mg = sampleLut1DChannel(rgba, 3, g)
        val mb = sampleLut1DChannel(rgba, 3, b)
        outRgb[0] = sampleLut1DChannel(rgba, 0, mr)
        outRgb[1] = sampleLut1DChannel(rgba, 1, mg)
        outRgb[2] = sampleLut1DChannel(rgba, 2, mb)
    }

    /** Applies Whites & Blacks smooth endpoint shaping identically to GLSL shaders. */
    fun applyWhitesBlacks(r: Float, g: Float, b: Float, whites: Float, blacks: Float, outRgb: FloatArray) {
        val lum = (0.2126f * r.coerceIn(0f, 1f) + 0.7152f * g.coerceIn(0f, 1f) + 0.0722f * b.coerceIn(0f, 1f))
        val whiteMask = smoothstep(0.55f, 1.0f, lum)
        val blackMask = 1f - smoothstep(0.0f, 0.35f, lum)
        val delta = whites * 0.28f * whiteMask + blacks * 0.28f * blackMask
        outRgb[0] = r + delta
        outRgb[1] = g + delta
        outRgb[2] = b + delta
    }

    /** Applies chroma-weighted Vibrance with gentle skin-tone protection matching GLSL. */
    fun applyVibrance(r: Float, g: Float, b: Float, vibrance: Float, outRgb: FloatArray) {
        if (abs(vibrance) <= 0.001f) {
            outRgb[0] = r; outRgb[1] = g; outRgb[2] = b; return
        }
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val chroma = (maxC - minC).coerceIn(0f, 1f)
        val skinProtect = if (r > g && g > b) 0.65f else 1.0f
        val amount = vibrance * (1f - chroma) * skinProtect
        val lum = 0.2126f * r.coerceIn(0f, 1f) + 0.7152f * g.coerceIn(0f, 1f) + 0.0722f * b.coerceIn(0f, 1f)
        val satMult = (1f + amount).coerceAtLeast(0f)
        outRgb[0] = lum + (r - lum) * satMult
        outRgb[1] = lum + (g - lum) * satMult
        outRgb[2] = lum + (b - lum) * satMult
    }

    /** Smoothly computes blended `[hueDeltaDeg, satShift, lumShift]` for a given hue in `[0, 360)`. */
    fun evaluateHslBandShifts(hueDeg: Float, mixer: HslMixer, outShift: FloatArray) {
        val centers = HslBand.entries.map { it.centerHueDeg }
        var sumH = 0f
        var sumS = 0f
        var sumL = 0f
        var sumW = 0f
        for (i in 0 until 8) {
            val d = abs(((hueDeg - centers[i]) % 360f + 540f) % 360f - 180f)
            val width = if (i == 0 || i == 1 || i == 2) 34f else 52f
            val w = (1f - d / width).coerceAtLeast(0f)
            val smoothW = w * w * (3f - 2f * w)
            if (smoothW > 0f) {
                val b = mixer.bands[i]
                sumH += b.hue * smoothW
                sumS += b.saturation * smoothW
                sumL += b.luminance * smoothW
                sumW += smoothW
            }
        }
        val norm = max(sumW, 1f)
        outShift[0] = (sumH / norm) * 28f // degrees
        outShift[1] = sumS / norm
        outShift[2] = sumL / norm
    }

    /** Applies 8-band HSL mixer identically to GLSL shaders. */
    fun applyHslMixerRgb(r: Float, g: Float, b: Float, mixer: HslMixer, outRgb: FloatArray) {
        if (mixer.isNeutral()) {
            outRgb[0] = r; outRgb[1] = g; outRgb[2] = b; return
        }
        val rc = r.coerceIn(0f, 1f)
        val gc = g.coerceIn(0f, 1f)
        val bc = b.coerceIn(0f, 1f)
        val maxC = max(rc, max(gc, bc))
        val minC = min(rc, min(gc, bc))
        val delta = maxC - minC
        val lum = 0.5f * (maxC + minC)
        if (delta < 1e-4f) {
            outRgb[0] = r; outRgb[1] = g; outRgb[2] = b; return
        }
        val sat = delta / max(1e-4f, 1f - abs(2f * lum - 1f))
        val hueDeg = when (maxC) {
            rc -> ((gc - bc) / delta + (if (gc < bc) 6f else 0f)) * 60f
            gc -> ((bc - rc) / delta + 2f) * 60f
            else -> ((rc - gc) / delta + 4f) * 60f
        }
        val shifts = FloatArray(3)
        evaluateHslBandShifts(hueDeg, mixer, shifts)
        val satMask = smoothstep(0.03f, 0.18f, sat)
        val newHue = ((hueDeg + shifts[0] * satMask) % 360f + 360f) % 360f
        val newSat = (sat * (1f + shifts[1] * 0.85f * satMask)).coerceIn(0f, 1f)
        val newLum = (lum + shifts[2] * 0.25f * satMask).coerceIn(0f, 1f)
        hslToRgb(newHue, newSat, newLum, outRgb)
    }

    /** Applies 3-way colour grading wheels identically to GLSL shaders. */
    fun applyThreeWayGrading(
        r: Float,
        g: Float,
        b: Float,
        grading: ThreeWayColorGrading,
        outRgb: FloatArray,
    ) {
        if (grading.isNeutral()) {
            outRgb[0] = r; outRgb[1] = g; outRgb[2] = b; return
        }
        val lum = (0.2126f * r.coerceIn(0f, 1f) + 0.7152f * g.coerceIn(0f, 1f) + 0.0722f * b.coerceIn(0f, 1f))
        val pivot = (0.5f - grading.balance * 0.25f).coerceIn(0.2f, 0.8f)
        val spread = 0.18f + grading.blending.coerceIn(0f, 1f) * 0.34f
        val sWeight = 1f - smoothstep((pivot - spread).coerceIn(0f, 1f), pivot, lum)
        val hWeight = smoothstep(pivot, (pivot + spread).coerceIn(0f, 1f), lum)
        val mWeight = (1f - sWeight - hWeight).coerceAtLeast(0f)

        val (sr, sg, sb) = grading.shadows.toRgbOffset()
        val (mr, mg, mb) = grading.midtones.toRgbOffset()
        val (hr, hg, hb) = grading.highlights.toRgbOffset()
        val lumShift = (grading.shadows.luminance * sWeight +
            grading.midtones.luminance * mWeight +
            grading.highlights.luminance * hWeight) * 0.18f

        outRgb[0] = r + (sr * sWeight + mr * mWeight + hr * hWeight) * CURVE_SCALE + lumShift
        outRgb[1] = g + (sg * sWeight + mg * mWeight + hg * hWeight) * CURVE_SCALE + lumShift
        outRgb[2] = b + (sb * sWeight + mb * mWeight + hb * hWeight) * CURVE_SCALE + lumShift
    }

    /** Maps `halationWarmth` in `[0, 1]` to a deep-crimson -> red-orange -> amber RGB tint. */
    fun halationTintRgb(warmth: Float): Triple<Float, Float, Float> {
        val w = warmth.coerceIn(0f, 1f)
        return Triple(1.0f, 0.08f + w * 0.40f, 0.02f + w * 0.12f)
    }

    private fun normalizePoints(rawPoints: List<CurvePoint>): List<CurvePoint> {
        if (rawPoints.isEmpty()) return RgbCurves.IDENTITY_POINTS
        val cleaned = rawPoints.map { it.clamped() }
            .sortedBy { it.x }
            .fold(mutableListOf<CurvePoint>()) { acc, pt ->
                if (acc.isNotEmpty() && abs(acc.last().x - pt.x) < 1e-4f) {
                    acc[acc.lastIndex] = pt
                } else {
                    acc.add(pt)
                }
                acc
            }
        if (cleaned.first().x > 0f) cleaned.add(0, CurvePoint(0f, cleaned.first().y))
        if (cleaned.last().x < 1f) cleaned.add(CurvePoint(1f, cleaned.last().y))
        return cleaned
    }

    private fun sampleFloatArrayLinear(arr: FloatArray, x: Float): Float {
        val xc = x.coerceIn(0f, 1f) * (arr.size - 1)
        val i0 = xc.toInt().coerceIn(0, arr.size - 1)
        val i1 = (i0 + 1).coerceIn(0, arr.size - 1)
        return arr[i0] + (arr[i1] - arr[i0]) * (xc - i0)
    }

    private fun hslToRgb(hueDeg: Float, sat: Float, lum: Float, outRgb: FloatArray) {
        val c = (1f - abs(2f * lum - 1f)) * sat
        val hPrime = hueDeg / 60f
        val x = c * (1f - abs((hPrime % 2f) - 1f))
        val (r1, g1, b1) = when {
            hPrime < 1f -> Triple(c, x, 0f)
            hPrime < 2f -> Triple(x, c, 0f)
            hPrime < 3f -> Triple(0f, c, x)
            hPrime < 4f -> Triple(0f, x, c)
            hPrime < 5f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val m = lum - 0.5f * c
        outRgb[0] = r1 + m
        outRgb[1] = g1 + m
        outRgb[2] = b1 + m
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0).coerceAtLeast(1e-5f)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
