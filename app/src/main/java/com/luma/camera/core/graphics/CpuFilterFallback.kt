package com.luma.camera.core.graphics

import android.graphics.Bitmap
import com.luma.camera.domain.model.FilterLookProfile
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Deterministic CPU fallback matching [GlShaderPrograms.FRAGMENT_SHADER_2D] effect order
 * and canonical resolution-independent coordinates.
 *
 * Invoked only when EGL14/OpenGL ES processing is unavailable or an image exceeds
 * the device's `GL_MAX_TEXTURE_SIZE`, so effects are never silently dropped on export.
 */
object CpuFilterFallback {

    private const val TIME_SEED = 1.37f
    private const val REF_SHORT_DIM = 1080f
    private const val GRAIN_TILES_PER_SHORT_EDGE = 3.2f

    // Lazily cached 256x256 tileable monochrome grain bytes matching GPU GrainTextureGenerator.
    private val sharedGrainBytes: ByteArray by lazy {
        GrainTextureGenerator.generateLuminanceBytes(GrainTextureGenerator.TEXTURE_SIZE)
    }

    fun process(
        source: Bitmap,
        look: FilterLookProfile,
        intensity: Float = 1f,
        lut: CubeLut? = null,
        lutIntensity: Float = 0f,
        curveLutBytes: ByteArray? = null,
    ): Bitmap {
        val w = source.width
        val h = source.height
        val hasLut = lut != null && lutIntensity > 0.001f
        if (w <= 0 || h <= 0 || intensity <= 0.001f ||
            (!FilterLookResolver.hasVisualEffect(look) && !hasLut && curveLutBytes == null)
        ) {
            return source
        }

        val argbSource = if (source.config == Bitmap.Config.ARGB_8888) {
            source
        } else {
            source.copy(Bitmap.Config.ARGB_8888, false)
        }
        val totalPixels = w * h
        val srcPixels = IntArray(totalPixels)
        val dstPixels = IntArray(totalPixels)
        argbSource.getPixels(srcPixels, 0, w, 0, 0, w, h)
        if (argbSource !== source) argbSource.recycle()

        val shortDim = max(1f, min(w.toFloat(), h.toFloat()))
        val grainTiles = GRAIN_TILES_PER_SHORT_EDGE / look.grainSize.coerceIn(0.5f, 2.5f)
        val grainScaleX = (w / shortDim) * grainTiles
        val grainScaleY = (h / shortDim) * grainTiles
        val grainTable = if (look.grain > 0.001f) sharedGrainBytes else null
        val halTint = ProColorMath.halationTintRgb(look.halationWarmth)
        val useWhitesBlacks = abs(look.whites) > 0.001f || abs(look.blacks) > 0.001f
        val useVibrance = abs(look.vibrance) > 0.001f
        val useGrading = !look.colorGrading.isNeutral()
        val useHsl = !look.hslMixer.isNeutral()
        val tmpRgb = FloatArray(3)
        val refAspectX = w / shortDim
        val refAspectY = h / shortDim
        val refTexelX = shortDim / (w * REF_SHORT_DIM)
        val refTexelY = shortDim / (h * REF_SHORT_DIM)
        val needsBlur = look.bloom > 0.001f || look.halation > 0.001f || look.sharpness > 0.001f
        val blurOffX = refTexelX * (2.5f + look.bloom * 4.5f)
        val blurOffY = refTexelY * (2.5f + look.bloom * 4.5f)
        val hasDistortion = abs(look.lensDistortion) > 0.001f
        val hasChromatic = look.chromaticAberration > 0.001f
        val exposureMult = 2f.pow(look.exposure)
        val fadeScale = 1f - look.fade
        val fadeOffset = look.fade * 0.90f
        val invW = 1f / w.toFloat()
        val invH = 1f / h.toFloat()
        val tapRgb = FloatArray(3)
        val lutOutRgb = FloatArray(3)

        for (y in 0 until h) {
            // Match GL screen coordinate convention (vScreenCoord.y=0 at top for Bitmap identity texMatrix).
            val v = (y + 0.5f) * invH
            val refY = v * refAspectY * REF_SHORT_DIM
            val rowOffset = y * w

            for (x in 0 until w) {
                val u = (x + 0.5f) * invW
                val refX = u * refAspectX * REF_SHORT_DIM

                val baseU: Float
                val baseV: Float
                val basePixel: Int
                if (hasDistortion) {
                    val cx = u - 0.5f
                    val cy = v - 0.5f
                    val r2 = cx * cx + cy * cy
                    val k = 1f + look.lensDistortion * r2 * 2.4f
                    baseU = (cx * k + 0.5f).coerceIn(0f, 1f)
                    baseV = (cy * k + 0.5f).coerceIn(0f, 1f)
                    basePixel = sampleBilinearArgb(srcPixels, w, h, baseU, baseV)
                } else {
                    baseU = u
                    baseV = v
                    // Fast path: pixel center matches GL_LINEAR tap exactly with zero interpolation overhead.
                    basePixel = srcPixels[rowOffset + x]
                }
                val baseA = (basePixel ushr 24) and 0xFF
                val origR = ((basePixel ushr 16) and 0xFF) / 255f
                val origG = ((basePixel ushr 8) and 0xFF) / 255f
                val origB = (basePixel and 0xFF) / 255f

                var sR = origR
                var sG = origG
                var sB = origB
                if (hasChromatic) {
                    val dirX = (u - 0.5f) * look.chromaticAberration * 0.011f
                    val dirY = (v - 0.5f) * look.chromaticAberration * 0.011f
                    sR = sampleBilinearChannel(srcPixels, w, h, (baseU + dirX).coerceIn(0f, 1f), (baseV + dirY).coerceIn(0f, 1f), shift = 16)
                    sB = sampleBilinearChannel(srcPixels, w, h, (baseU - dirX).coerceIn(0f, 1f), (baseV - dirY).coerceIn(0f, 1f), shift = 0)
                }

                var blurR = sR
                var blurG = sG
                var blurB = sB
                if (needsBlur) {
                    var sumR = 0f
                    var sumG = 0f
                    var sumB = 0f
                    val uPlus = (baseU + blurOffX).coerceIn(0f, 1f)
                    val uMinus = (baseU - blurOffX).coerceIn(0f, 1f)
                    val vPlus = (baseV + blurOffY).coerceIn(0f, 1f)
                    val vMinus = (baseV - blurOffY).coerceIn(0f, 1f)

                    sampleBilinearRgb(srcPixels, w, h, uPlus, vPlus, tapRgb)
                    sumR += tapRgb[0]; sumG += tapRgb[1]; sumB += tapRgb[2]
                    sampleBilinearRgb(srcPixels, w, h, uMinus, vPlus, tapRgb)
                    sumR += tapRgb[0]; sumG += tapRgb[1]; sumB += tapRgb[2]
                    sampleBilinearRgb(srcPixels, w, h, uPlus, vMinus, tapRgb)
                    sumR += tapRgb[0]; sumG += tapRgb[1]; sumB += tapRgb[2]
                    sampleBilinearRgb(srcPixels, w, h, uMinus, vMinus, tapRgb)
                    sumR += tapRgb[0]; sumG += tapRgb[1]; sumB += tapRgb[2]

                    blurR = sumR * 0.25f
                    blurG = sumG * 0.25f
                    blurB = sumB * 0.25f
                }

                var cR = sR
                var cG = sG
                var cB = sB

                if (look.sharpness > 0.001f) {
                    val sharpR = cR + (cR - blurR) * 1.4f
                    val sharpG = cG + (cG - blurG) * 1.4f
                    val sharpB = cB + (cB - blurB) * 1.4f
                    cR = mix(cR, sharpR, look.sharpness)
                    cG = mix(cG, sharpG, look.sharpness)
                    cB = mix(cB, sharpB, look.sharpness)
                }
                if (look.bloom > 0.001f || look.halation > 0.001f) {
                    var linR = max(0f, cR); linR *= linR
                    var linG = max(0f, cG); linG *= linG
                    var linB = max(0f, cB); linB *= linB
                    val bR = max(0f, blurR); val bG = max(0f, blurG); val bB = max(0f, blurB)
                    val bLum = luma(blurR.coerceIn(0f, 1f), blurG.coerceIn(0f, 1f), blurB.coerceIn(0f, 1f))
                    if (look.bloom > 0.001f) {
                        val mult = smoothstep(0.32f, 0.95f, bLum) * look.bloom * 0.65f
                        linR += (bR * bR) * mult
                        linG += (bG * bG) * mult
                        linB += (bB * bB) * mult
                    }
                    if (look.halation > 0.001f) {
                        val hMult = smoothstep(0.62f, 0.98f, bLum) * look.halation * 0.55f
                        linR += halTint.first * hMult
                        linG += halTint.second * hMult
                        linB += halTint.third * hMult
                    }
                    cR = sqrt(max(0f, linR))
                    cG = sqrt(max(0f, linG))
                    cB = sqrt(max(0f, linB))
                }

                cR = cR * exposureMult + look.brightness * 0.35f
                cG = cG * exposureMult + look.brightness * 0.35f
                cB = cB * exposureMult + look.brightness * 0.35f

                val lumBase = luma(cR.coerceIn(0f, 1f), cG.coerceIn(0f, 1f), cB.coerceIn(0f, 1f))
                val shadowMask = 1f - smoothstep(0f, 0.55f, lumBase)
                val highMask = smoothstep(0.45f, 1f, lumBase)
                val shShift = look.shadows * 0.24f * shadowMask + look.highlights * 0.24f * highMask
                cR += shShift
                cG += shShift
                cB += shShift

                if (useWhitesBlacks) {
                    ProColorMath.applyWhitesBlacks(cR, cG, cB, look.whites, look.blacks, tmpRgb)
                    cR = tmpRgb[0]; cG = tmpRgb[1]; cB = tmpRgb[2]
                }

                cR += look.temperature * 0.095f + look.tint * 0.03f
                cG -= look.tint * 0.055f
                cB -= look.temperature * 0.095f - look.tint * 0.03f

                cR = (cR - 0.5f) * look.contrast + 0.5f
                cG = (cG - 0.5f) * look.contrast + 0.5f
                cB = (cB - 0.5f) * look.contrast + 0.5f

                if (look.curveContrast > 0.001f) {
                    val cr = cR.coerceIn(0f, 1f)
                    val cg = cG.coerceIn(0f, 1f)
                    val cb = cB.coerceIn(0f, 1f)
                    cR = mix(cR, cr * cr * (3f - 2f * cr), look.curveContrast)
                    cG = mix(cG, cg * cg * (3f - 2f * cg), look.curveContrast)
                    cB = mix(cB, cb * cb * (3f - 2f * cb), look.curveContrast)
                }

                if (curveLutBytes != null) {
                    ProColorMath.applyCurveLutRgb(curveLutBytes, cR, cG, cB, tmpRgb)
                    cR = tmpRgb[0]; cG = tmpRgb[1]; cB = tmpRgb[2]
                }

                val lum = luma(cR.coerceIn(0f, 1f), cG.coerceIn(0f, 1f), cB.coerceIn(0f, 1f))
                val sWeight = 1f - smoothstep(0f, 0.55f, lum)
                val hWeight = smoothstep(0.45f, 1f, lum)
                cR += (look.shadowTintR * sWeight + look.highlightTintR * hWeight) * 0.22f
                cG += (look.shadowTintG * sWeight + look.highlightTintG * hWeight) * 0.22f
                cB += (look.shadowTintB * sWeight + look.highlightTintB * hWeight) * 0.22f

                if (useGrading) {
                    ProColorMath.applyThreeWayGrading(cR, cG, cB, look.colorGrading, tmpRgb)
                    cR = tmpRgb[0]; cG = tmpRgb[1]; cB = tmpRgb[2]
                }

                cR = cR * fadeScale + fadeOffset
                cG = cG * fadeScale + fadeOffset
                cB = cB * fadeScale + fadeOffset

                val gradedLum = luma(cR.coerceIn(0f, 1f), cG.coerceIn(0f, 1f), cB.coerceIn(0f, 1f))
                cR = mix(gradedLum, cR, look.saturation)
                cG = mix(gradedLum, cG, look.saturation)
                cB = mix(gradedLum, cB, look.saturation)

                if (useVibrance) {
                    ProColorMath.applyVibrance(cR, cG, cB, look.vibrance, tmpRgb)
                    cR = tmpRgb[0]; cG = tmpRgb[1]; cB = tmpRgb[2]
                }
                if (useHsl) {
                    ProColorMath.applyHslMixerRgb(cR, cG, cB, look.hslMixer, tmpRgb)
                    cR = tmpRgb[0]; cG = tmpRgb[1]; cB = tmpRgb[2]
                }

                if (look.monoMix > 0.001f) {
                    val mono = (gradedLum - 0.5f) * 1.06f + 0.5f
                    cR = mix(cR, mono, look.monoMix)
                    cG = mix(cG, mono, look.monoMix)
                    cB = mix(cB, mono, look.monoMix)
                }
                if (hasLut && lut != null) {
                    lut.sampleTrilinear(cR, cG, cB, lutOutRgb)
                    cR = mix(cR.coerceIn(0f, 1f), lutOutRgb[0], lutIntensity)
                    cG = mix(cG.coerceIn(0f, 1f), lutOutRgb[1], lutIntensity)
                    cB = mix(cB.coerceIn(0f, 1f), lutOutRgb[2], lutIntensity)
                }

                if (look.lightLeak > 0.001f) {
                    val edgeLeft = exp(-dist(u, v, 0.04f, 0.22f) * 2.5f)
                    val edgeRight = exp(-dist(u, v, 0.96f, 0.78f) * 3.0f)
                    val lScale = look.lightLeak * 0.55f
                    cR += (1.0f * edgeLeft + 0.95f * edgeRight * 0.65f) * lScale
                    cG += (0.42f * edgeLeft + 0.24f * edgeRight * 0.65f) * lScale
                    cB += (0.14f * edgeLeft + 0.36f * edgeRight * 0.65f) * lScale
                }
                if (look.scanline > 0.001f) {
                    val band = sin(refY * 1.57f) * 0.5f + 0.5f
                    val mult = 1f - band * look.scanline * 0.14f
                    cR *= mult
                    cG *= mult
                    cB *= mult
                }
                if (look.vignette > 0.001f) {
                    val dx = u - 0.5f
                    val dy = v - 0.5f
                    val vig = smoothstep(0.32f, 0.90f, sqrt(dx * dx + dy * dy) * 1.25f)
                    val mult = 1f - vig * look.vignette
                    cR *= mult
                    cG *= mult
                    cB *= mult
                }
                if (look.grain > 0.001f) {
                    val midWeight = 0.45f + 0.55f * (1f - abs(gradedLum - 0.5f) * 2f)
                    val gScale = look.grain * 0.75f * midWeight
                    if (grainTable != null) {
                        val gu = u * grainScaleX
                        val gv = v * grainScaleY
                        val noise = (sampleGrainRepeat(grainTable, GrainTextureGenerator.TEXTURE_SIZE, gu, gv) - 0.5f) * 2f
                        if (look.grainColor > 0.001f) {
                            val nR = (sampleGrainRepeat(grainTable, GrainTextureGenerator.TEXTURE_SIZE, gu + 0.37f, gv + 0.17f) - 0.5f) * 2f
                            val nB = (sampleGrainRepeat(grainTable, GrainTextureGenerator.TEXTURE_SIZE, gu + 0.71f, gv + 0.53f) - 0.5f) * 2f
                            val ck = look.grainColor * 0.65f
                            cR += mix(noise, nR, ck) * gScale
                            cG += noise * gScale
                            cB += mix(noise, nB, ck) * gScale
                        } else {
                            val delta = noise * gScale
                            cR += delta; cG += delta; cB += delta
                        }
                    } else {
                        val noise = (finePixelHash(floor(refX * 1.333f), floor(refY * 1.333f), TIME_SEED) - 0.5f) * 2f
                        val delta = noise * gScale
                        cR += delta; cG += delta; cB += delta
                    }
                }
                if (look.dust > 0.001f) {
                    val gx = refX * 0.18f
                    val gy = refY * 0.18f
                    val cxId = floor(gx)
                    val cyId = floor(gy)
                    val spawn = finePixelHash(cxId, cyId, TIME_SEED + 3.1f)
                    if (spawn > 0.986f) {
                        val uCell = gx - cxId
                        val vCell = gy - cyId
                        val centerX = 0.25f + 0.5f * finePixelHash(cxId + 11.7f, cyId + 11.7f, TIME_SEED + 1.3f)
                        val centerY = 0.25f + 0.5f * finePixelHash(cxId + 23.3f, cyId + 23.3f, TIME_SEED + 5.7f)
                        val radius = mix(0.09f, 0.24f, finePixelHash(cxId + 7.1f, cyId + 7.1f, TIME_SEED + 9.2f))
                        val speck = 1f - smoothstep(radius * 0.25f, radius, dist(uCell, vCell, centerX, centerY))
                        val amt = speck * look.dust * 0.58f
                        if (amt > 0f) {
                            cR = mix(cR, 0.93f, amt)
                            cG = mix(cG, 0.90f, amt)
                            cB = mix(cB, 0.84f, amt)
                        }
                    }
                }
                if (look.scratches > 0.001f) {
                    val drift = sin(refY * 0.011f + TIME_SEED * 2.1f) * 1.6f
                    val colId = floor((refX + drift) * 0.55f)
                    val colActive = if (finePixelHash(colId, 7f, TIME_SEED) >= 0.992f) 1f else 0f
                    if (colActive > 0f) {
                        val segMask = smoothstep(0.38f, 0.86f, finePixelHash(colId, floor(refY * 0.007f), TIME_SEED + 4.4f))
                        val fadeBand = 0.5f + 0.5f * sin(refY * 0.023f + colId * 3.1f)
                        val add = segMask * fadeBand * look.scratches * 0.24f
                        cR += add
                        cG += add
                        cB += add
                    }
                }

                val outR = (mix(origR, cR.coerceIn(0f, 1f), intensity) * 255f + 0.5f).toInt().coerceIn(0, 255)
                val outG = (mix(origG, cG.coerceIn(0f, 1f), intensity) * 255f + 0.5f).toInt().coerceIn(0, 255)
                val outB = (mix(origB, cB.coerceIn(0f, 1f), intensity) * 255f + 0.5f).toInt().coerceIn(0, 255)
                dstPixels[rowOffset + x] = (baseA shl 24) or (outR shl 16) or (outG shl 8) or outB
            }
        }

        val output = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        output.setPixels(dstPixels, 0, w, 0, 0, w, h)
        return output
    }

    /**
     * Bilinear texture sampling matching OpenGL ES `GL_LINEAR` + `GL_REPEAT` for the
     * shared `256×256` tileable grain texture.
     */
    internal fun sampleGrainRepeat(table: ByteArray, size: Int, u: Float, v: Float): Float {
        val wu = u - floor(u)
        val wv = v - floor(v)
        val fx = wu * size - 0.5f
        val fy = wv * size - 0.5f
        val x0f = floor(fx)
        val y0f = floor(fy)
        val tx = fx - x0f
        val ty = fy - y0f
        val x0 = ((x0f.toInt() % size) + size) % size
        val y0 = ((y0f.toInt() % size) + size) % size
        val x1 = (x0 + 1) % size
        val y1 = (y0 + 1) % size

        val p00 = (table[y0 * size + x0].toInt() and 0xFF) / 255f
        val p10 = (table[y0 * size + x1].toInt() and 0xFF) / 255f
        val p01 = (table[y1 * size + x0].toInt() and 0xFF) / 255f
        val p11 = (table[y1 * size + x1].toInt() and 0xFF) / 255f

        val top = p00 + (p10 - p00) * tx
        val bottom = p01 + (p11 - p01) * tx
        return top + (bottom - top) * ty
    }

    /**
     * Bilinear texture sampling matching OpenGL ES `GL_LINEAR` + `GL_CLAMP_TO_EDGE`
     * with texel centers at `(i + 0.5) / size`.
     */
    internal fun sampleBilinearArgb(pixels: IntArray, w: Int, h: Int, u: Float, v: Float): Int {
        val fx = u * w - 0.5f
        val fy = v * h - 0.5f
        val ix0 = floor(fx).toInt()
        val iy0 = floor(fy).toInt()
        val tx = fx - ix0
        val ty = fy - iy0

        val x0 = ix0.coerceIn(0, w - 1)
        val x1 = (ix0 + 1).coerceIn(0, w - 1)
        val y0 = iy0.coerceIn(0, h - 1)
        val y1 = (iy0 + 1).coerceIn(0, h - 1)

        val row0 = y0 * w
        val row1 = y1 * w
        val p00 = pixels[row0 + x0]
        val p10 = pixels[row0 + x1]
        val p01 = pixels[row1 + x0]
        val p11 = pixels[row1 + x1]

        val a = bilerpByte(p00, p10, p01, p11, 24, tx, ty)
        val r = bilerpByte(p00, p10, p01, p11, 16, tx, ty)
        val g = bilerpByte(p00, p10, p01, p11, 8, tx, ty)
        val b = bilerpByte(p00, p10, p01, p11, 0, tx, ty)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    /**
     * Single-channel bilinear sample returning a normalized `[0, 1]` float,
     * avoiding wasted work on unused channels during chromatic aberration shifts.
     */
    internal fun sampleBilinearChannel(
        pixels: IntArray,
        w: Int,
        h: Int,
        u: Float,
        v: Float,
        shift: Int,
    ): Float {
        val fx = u * w - 0.5f
        val fy = v * h - 0.5f
        val ix0 = floor(fx).toInt()
        val iy0 = floor(fy).toInt()
        val tx = fx - ix0
        val ty = fy - iy0

        val x0 = ix0.coerceIn(0, w - 1)
        val x1 = (ix0 + 1).coerceIn(0, w - 1)
        val y0 = iy0.coerceIn(0, h - 1)
        val y1 = (iy0 + 1).coerceIn(0, h - 1)

        val row0 = y0 * w
        val row1 = y1 * w
        val c00 = (pixels[row0 + x0] ushr shift) and 0xFF
        val c10 = (pixels[row0 + x1] ushr shift) and 0xFF
        val c01 = (pixels[row1 + x0] ushr shift) and 0xFF
        val c11 = (pixels[row1 + x1] ushr shift) and 0xFF

        val top = c00 + (c10 - c00) * tx
        val bottom = c01 + (c11 - c01) * tx
        return (top + (bottom - top) * ty) / 255f
    }

    /**
     * Writes bilinear-filtered normalized RGB `[0, 1]` values into [outRgb]
     * without allocating or quantizing intermediate taps to 8-bit.
     */
    internal fun sampleBilinearRgb(
        pixels: IntArray,
        w: Int,
        h: Int,
        u: Float,
        v: Float,
        outRgb: FloatArray,
    ) {
        val fx = u * w - 0.5f
        val fy = v * h - 0.5f
        val ix0 = floor(fx).toInt()
        val iy0 = floor(fy).toInt()
        val tx = fx - ix0
        val ty = fy - iy0

        val x0 = ix0.coerceIn(0, w - 1)
        val x1 = (ix0 + 1).coerceIn(0, w - 1)
        val y0 = iy0.coerceIn(0, h - 1)
        val y1 = (iy0 + 1).coerceIn(0, h - 1)

        val row0 = y0 * w
        val row1 = y1 * w
        val p00 = pixels[row0 + x0]
        val p10 = pixels[row0 + x1]
        val p01 = pixels[row1 + x0]
        val p11 = pixels[row1 + x1]

        outRgb[0] = bilerpFloat(p00, p10, p01, p11, 16, tx, ty)
        outRgb[1] = bilerpFloat(p00, p10, p01, p11, 8, tx, ty)
        outRgb[2] = bilerpFloat(p00, p10, p01, p11, 0, tx, ty)
    }

    private fun bilerpByte(
        p00: Int,
        p10: Int,
        p01: Int,
        p11: Int,
        shift: Int,
        tx: Float,
        ty: Float,
    ): Int {
        val c00 = (p00 ushr shift) and 0xFF
        val c10 = (p10 ushr shift) and 0xFF
        val c01 = (p01 ushr shift) and 0xFF
        val c11 = (p11 ushr shift) and 0xFF
        val top = c00 + (c10 - c00) * tx
        val bottom = c01 + (c11 - c01) * tx
        return (top + (bottom - top) * ty + 0.5f).toInt().coerceIn(0, 255)
    }

    private fun bilerpFloat(
        p00: Int,
        p10: Int,
        p01: Int,
        p11: Int,
        shift: Int,
        tx: Float,
        ty: Float,
    ): Float {
        val c00 = (p00 ushr shift) and 0xFF
        val c10 = (p10 ushr shift) and 0xFF
        val c01 = (p01 ushr shift) and 0xFF
        val c11 = (p11 ushr shift) and 0xFF
        val top = c00 + (c10 - c00) * tx
        val bottom = c01 + (c11 - c01) * tx
        return (top + (bottom - top) * ty) / 255f
    }

    private fun luma(r: Float, g: Float, b: Float): Float =
        r * 0.2126f + g * 0.7152f + b * 0.0722f

    private fun mix(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun dist(x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val dx = x1 - x2
        val dy = y1 - y2
        return sqrt(dx * dx + dy * dy)
    }

    private fun fract(x: Float): Float = x - floor(x)

    private fun finePixelHash(fx: Float, fy: Float, seed: Float): Float {
        val s = seed * 17f
        var p3x = fract((fx + s) * 0.1031f)
        var p3y = fract((fy + s) * 0.1031f)
        var p3z = fract((fx + s) * 0.1031f)
        val dot = p3x * (p3y + 33.33f) + p3y * (p3z + 33.33f) + p3z * (p3x + 33.33f)
        p3x += dot
        p3y += dot
        p3z += dot
        return fract((p3x + p3y) * p3z)
    }
}
