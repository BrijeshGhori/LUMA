package com.luma.camera.core.graphics

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import com.luma.camera.domain.model.LightLeakPreset
import com.luma.camera.domain.model.LightNode
import com.luma.camera.domain.model.LightNodeType
import com.luma.camera.domain.model.OpticsState
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure-Kotlin & Bitmap multi-pass processor for Phase 4 Detail & Cinematic Optics:
 * - Texture (fine high-frequency detail)
 * - Clarity (wide-radius midtone local contrast)
 * - Dehaze (thumbnail dark-channel veil recovery)
 * - Debanding (subtle deterministic TPDF dithering)
 * - Pro-Mist / Glimmer diffusion glow
 * - Anamorphic horizontal highlight streaks
 * - 4 / 6 / 8-point diffraction star filters
 * - Selectable optical light leak presets
 * - Interactive drag-to-place light nodes (flares, streaks, stars, leaks, glows)
 *
 * Uses downsampled working buffers (`64×64` for dehaze, quarter/eighth-res for specular peaks)
 * so preview & full-res export match identically while staying memory-safe on mid-range phones.
 */
object OpticsProcessor {

    /** Computes deterministic diffraction ray angles in degrees for 4, 6, 8, or 16 star points. */
    fun buildStarAngles(starPoints: Int): FloatArray = when (starPoints) {
        6 -> floatArrayOf(0f, 60f, 120f)
        8 -> floatArrayOf(0f, 45f, 90f, 135f)
        16 -> floatArrayOf(0f, 22.5f, 45f, 67.5f, 90f, 112.5f, 135f, 157.5f)
        else -> floatArrayOf(0f, 90f)
    }

    /**
     * Computes chromatic ghost-orb positions along the optical axis passing from `(nodeX, nodeY)`
     * through image center `(0.5, 0.5)` for realistic multi-element lens flare rendering.
     */
    fun computeFlareGhostPositions(nodeX: Float, nodeY: Float): List<Pair<Float, Float>> {
        val dx = 0.5f - nodeX
        val dy = 0.5f - nodeY
        return listOf(0.55f, 1.05f, 1.55f, 2.05f).map { t ->
            (nodeX + dx * t) to (nodeY + dy * t)
        }
    }

    /**
     * Estimates atmospheric haze veil strength from normalized RGB thumbnail samples
     * using a fast dark-channel percentile heuristic.
     */
    fun estimateDarkChannelVeil(pixels: IntArray): Float {
        if (pixels.isEmpty()) return 0f
        var sumDark = 0f
        var count = 0
        for (p in pixels) {
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            val dark = min(r, min(g, b)) / 255f
            sumDark += dark
            count += 1
        }
        return if (count == 0) 0f else (sumDark / count).coerceIn(0f, 0.65f)
    }

    fun apply(source: Bitmap, optics: OpticsState): Bitmap {
        if (optics.isNeutral()) return source
        val w = source.width
        val h = source.height
        if (w <= 0 || h <= 0) return source

        val needsPixelPass = abs(optics.texture) > 0.005f ||
            abs(optics.clarity) > 0.005f ||
            optics.dehaze > 0.005f ||
            optics.debanding > 0.005f
        val needsOpticalOverlay = optics.diffusion > 0.005f ||
            optics.anamorphicStreak > 0.005f ||
            optics.starStrength > 0.005f ||
            optics.hasLeakPreset ||
            optics.lightNodes.isNotEmpty()

        var out = if (needsPixelPass) {
            applyDetailAndDehazePass(source, optics)
        } else {
            source.copy(Bitmap.Config.ARGB_8888, true)
        }

        if (needsOpticalOverlay) {
            if (!out.isMutable) {
                val mutable = out.copy(Bitmap.Config.ARGB_8888, true)
                if (out !== source && !out.isRecycled) out.recycle()
                out = mutable
            }
            val canvas = Canvas(out)
            if (optics.diffusion > 0.005f) {
                drawProMistDiffusion(canvas, out, optics.diffusion)
            }
            if (optics.anamorphicStreak > 0.005f || optics.starStrength > 0.005f) {
                drawHighlightOptics(canvas, out, optics.anamorphicStreak, optics.starStrength, optics.starPoints)
            }
            if (optics.hasLeakPreset) {
                drawLightLeakPreset(canvas, w.toFloat(), h.toFloat(), optics.lightLeakPreset, optics.lightLeakIntensity)
            }
            for (node in optics.lightNodes) {
                drawLightNode(canvas, w.toFloat(), h.toFloat(), node)
            }
        }
        return out
    }

    private fun applyDetailAndDehazePass(source: Bitmap, optics: OpticsState): Bitmap {
        val w = source.width
        val h = source.height
        val total = w * h
        val srcPixels = IntArray(total)
        val argb = if (source.config == Bitmap.Config.ARGB_8888) source else source.copy(Bitmap.Config.ARGB_8888, false)
        argb.getPixels(srcPixels, 0, w, 0, 0, w, h)
        if (argb !== source && !argb.isRecycled) argb.recycle()

        // Thumbnail dark-channel veil estimate for dehaze (tiny 64×64 sample = negligible cost).
        val hazeVeil = if (optics.dehaze > 0.005f) {
            val thumb = Bitmap.createScaledBitmap(source, 64, 64, true)
            val tp = IntArray(64 * 64)
            thumb.getPixels(tp, 0, 64, 0, 0, 64, 64)
            if (thumb !== source) thumb.recycle()
            estimateDarkChannelVeil(tp) * optics.dehaze * 0.72f
        } else {
            0f
        }
        val dehazeInv = (1f - hazeVeil).coerceAtLeast(0.28f)

        // Downsampled 1/4-res luminance field for wide-radius Clarity (fast & smooth halos-free).
        val needClarity = abs(optics.clarity) > 0.005f
        val qw = max(2, w / 4)
        val qh = max(2, h / 4)
        val clarityLuma = if (needClarity) {
            val small = Bitmap.createScaledBitmap(source, qw, qh, true)
            val sp = IntArray(qw * qh)
            small.getPixels(sp, 0, qw, 0, 0, qw, qh)
            if (small !== source) small.recycle()
            val raw = FloatArray(qw * qh) { i ->
                val p = sp[i]
                (0.2126f * ((p ushr 16) and 0xFF) + 0.7152f * ((p ushr 8) and 0xFF) + 0.0722f * (p and 0xFF)) / 255f
            }
            boxBlurGray(raw, qw, qh, radius = 3)
        } else {
            null
        }

        // Fast 3x3 luminance blur estimate for Texture high-frequency boost.
        val needTexture = abs(optics.texture) > 0.005f
        val deband = optics.debanding.coerceIn(0f, 1f)
        val dstPixels = IntArray(total)

        for (y in 0 until h) {
            val row = y * w
            val qy = ((y * qh) / h).coerceIn(0, qh - 1)
            val qRow = qy * qw
            val yUp = max(0, y - 2) * w
            val yDn = min(h - 1, y + 2) * w

            for (x in 0 until w) {
                val p = srcPixels[row + x]
                val a = (p ushr 24) and 0xFF
                var r = ((p ushr 16) and 0xFF) / 255f
                var g = ((p ushr 8) and 0xFF) / 255f
                var b = (p and 0xFF) / 255f

                // Dehaze
                if (hazeVeil > 0.001f) {
                    r = ((r - hazeVeil) / dehazeInv).coerceIn(0f, 1f)
                    g = ((g - hazeVeil) / dehazeInv).coerceIn(0f, 1f)
                    b = ((b - hazeVeil) / dehazeInv).coerceIn(0f, 1f)
                }

                val lum = 0.2126f * r + 0.7152f * g + 0.0722f * b

                // Texture (fine local high-pass)
                if (needTexture) {
                    val xLt = max(0, x - 2)
                    val xRt = min(w - 1, x + 2)
                    val p1 = srcPixels[yUp + x]
                    val p2 = srcPixels[yDn + x]
                    val p3 = srcPixels[row + xLt]
                    val p4 = srcPixels[row + xRt]
                    val avgL = (
                        lumaOf(p1) + lumaOf(p2) + lumaOf(p3) + lumaOf(p4)
                        ) * 0.25f
                    val detail = (lum - avgL) * optics.texture * 0.95f
                    r += detail; g += detail; b += detail
                }

                // Clarity (midtone-weighted local contrast)
                if (clarityLuma != null) {
                    val qx = ((x * qw) / w).coerceIn(0, qw - 1)
                    val midMask = (1f - abs(lum - 0.5f) * 2f).coerceIn(0f, 1f)
                    val local = (lum - clarityLuma[qRow + qx]) * optics.clarity * 1.15f * midMask
                    r += local; g += local; b += local
                }

                // Debanding (subtle triangular-PDF deterministic dither)
                if (deband > 0.005f) {
                    val n1 = hashUnit(x * 374761393 + y * 668265263)
                    val n2 = hashUnit(x * 1274126177 + y * 2246822519L.toInt())
                    val dither = (n1 - n2) * (deband * 0.014f)
                    r += dither; g += dither; b += dither
                }

                val ir = (r.coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255)
                val ig = (g.coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255)
                val ib = (b.coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255)
                dstPixels[row + x] = (a shl 24) or (ir shl 16) or (ig shl 8) or ib
            }
        }

        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(dstPixels, 0, w, 0, 0, w, h)
        }
    }

    private fun drawProMistDiffusion(canvas: Canvas, source: Bitmap, strength: Float) {
        val w = source.width
        val h = source.height
        val bw = max(16, w / 8)
        val bh = max(16, h / 8)
        val small = Bitmap.createScaledBitmap(source, bw, bh, true)
        val px = IntArray(bw * bh)
        small.getPixels(px, 0, bw, 0, 0, bw, bh)
        for (i in px.indices) {
            val p = px[i]
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            val lum = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
            val mask = ((lum - 0.52f) / 0.48f).coerceIn(0f, 1f)
            val m = mask * mask
            px[i] = Color.argb(
                255,
                (r * m).roundToInt().coerceIn(0, 255),
                (g * m * 0.96f).roundToInt().coerceIn(0, 255),
                (b * m * 0.90f).roundToInt().coerceIn(0, 255),
            )
        }
        val glow = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888).apply { setPixels(px, 0, bw, 0, 0, bw, bh) }
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
            alpha = (strength.coerceIn(0f, 1f) * 145f).roundToInt().coerceIn(0, 165)
        }
        canvas.drawBitmap(glow, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), p)
        glow.recycle()
        if (small !== source) small.recycle()
    }

    private fun drawHighlightOptics(
        canvas: Canvas,
        source: Bitmap,
        anamorphicStrength: Float,
        starStrength: Float,
        starPoints: Int,
    ) {
        val w = source.width.toFloat()
        val h = source.height.toFloat()
        val shortEdge = min(w, h)
        val gw = 48
        val gh = max(12, ((48f * h) / w).roundToInt())
        val small = Bitmap.createScaledBitmap(source, gw, gh, true)
        val px = IntArray(gw * gh)
        small.getPixels(px, 0, gw, 0, 0, gw, gh)
        if (small !== source) small.recycle()

        // Pick top bright highlight peaks (spaced apart so streaks/stars stay refined & clean)
        data class Peak(val nx: Float, val ny: Float, val lum: Float)
        val peaks = mutableListOf<Peak>()
        for (y in 1 until gh - 1) {
            for (x in 1 until gw - 1) {
                val p = px[y * gw + x]
                val lum = lumaOf(p)
                if (lum > 0.88f) {
                    peaks.add(Peak((x + 0.5f) / gw, (y + 0.5f) / gh, lum))
                }
            }
        }
        val selected = mutableListOf<Peak>()
        for (cand in peaks.sortedByDescending { it.lum }) {
            if (selected.size >= 8) break
            if (selected.none { abs(it.nx - cand.nx) < 0.08f && abs(it.ny - cand.ny) < 0.08f }) {
                selected.add(cand)
            }
        }
        if (selected.isEmpty()) return

        val screenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
        }
        for (peak in selected) {
            val cx = peak.nx * w
            val cy = peak.ny * h
            val weight = ((peak.lum - 0.84f) / 0.16f).coerceIn(0.2f, 1f)
            if (anamorphicStrength > 0.005f) {
                val streakHalf = w * (0.18f + 0.28f * anamorphicStrength) * weight
                val streakH = (shortEdge * 0.012f).coerceAtLeast(3f)
                screenPaint.shader = LinearGradient(
                    cx - streakHalf, cy, cx + streakHalf, cy,
                    intArrayOf(Color.TRANSPARENT, Color.argb((anamorphicStrength * weight * 150).toInt(), 92, 184, 255), Color.TRANSPARENT),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawOval(RectF(cx - streakHalf, cy - streakH, cx + streakHalf, cy + streakH), screenPaint)
            }
            if (starStrength > 0.005f) {
                drawStarRays(canvas, cx, cy, shortEdge * 0.14f * starStrength * weight, starPoints, 0f, Color.rgb(255, 246, 226), starStrength * weight)
            }
        }
        screenPaint.shader = null
    }

    private fun drawLightLeakPreset(canvas: Canvas, w: Float, h: Float, preset: LightLeakPreset, intensity: Float) {
        val k = intensity.coerceIn(0f, 1f)
        val screen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
        }
        fun wash(cx: Float, cy: Float, radius: Float, color: Int, alpha: Float) {
            screen.shader = RadialGradient(
                cx * w, cy * h, radius * max(w, h),
                Color.argb((alpha * k * 255f).roundToInt().coerceIn(0, 220), Color.red(color), Color.green(color), Color.blue(color)),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, 0f, w, h, screen)
        }
        when (preset) {
            LightLeakPreset.NONE -> Unit
            LightLeakPreset.AMBER_EDGE -> wash(0.03f, 0.25f, 0.58f, Color.rgb(255, 138, 42), 0.56f)
            LightLeakPreset.CORAL_BURN -> {
                wash(0.96f, 0.18f, 0.52f, Color.rgb(255, 86, 74), 0.52f)
                wash(0.88f, 0.72f, 0.42f, Color.rgb(255, 178, 72), 0.30f)
            }
            LightLeakPreset.COOL_BLUE -> wash(0.08f, 0.80f, 0.56f, Color.rgb(66, 154, 255), 0.45f)
            LightLeakPreset.RAINBOW_PRISM -> {
                wash(0.12f, 0.18f, 0.38f, Color.rgb(255, 92, 160), 0.34f)
                wash(0.28f, 0.28f, 0.36f, Color.rgb(255, 212, 86), 0.28f)
                wash(0.42f, 0.38f, 0.40f, Color.rgb(88, 210, 255), 0.26f)
            }
            LightLeakPreset.DOUBLE_WARM -> {
                wash(0.02f, 0.20f, 0.52f, Color.rgb(255, 118, 36), 0.48f)
                wash(0.98f, 0.82f, 0.50f, Color.rgb(255, 72, 92), 0.42f)
            }
            LightLeakPreset.SOFT_GOLD -> wash(0.50f, 0.05f, 0.65f, Color.rgb(255, 214, 118), 0.46f)
        }
    }

    private fun drawLightNode(canvas: Canvas, w: Float, h: Float, node: LightNode) {
        val cx = node.x * w
        val cy = node.y * h
        val shortEdge = min(w, h)
        val radius = shortEdge * node.size
        val c = node.colorArgb.toInt()
        val k = node.intensity.coerceIn(0f, 1f)
        if (k <= 0.005f) return

        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
        }
        when (node.type) {
            LightNodeType.SUN_GLOW, LightNodeType.LIGHT_LEAK -> {
                p.shader = RadialGradient(
                    cx, cy, radius,
                    intArrayOf(
                        Color.argb((k * 200).toInt(), Color.red(c), Color.green(c), Color.blue(c)),
                        Color.argb((k * 80).toInt(), Color.red(c), Color.green(c), Color.blue(c)),
                        Color.TRANSPARENT,
                    ),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawCircle(cx, cy, radius, p)
            }
            LightNodeType.ANAMORPHIC_STREAK -> {
                canvas.save()
                canvas.rotate(node.angleDegrees, cx, cy)
                val halfLen = max(w, h) * node.size * 0.9f
                val thick = (shortEdge * 0.018f * (0.6f + node.size)).coerceAtLeast(5f)
                p.shader = LinearGradient(
                    cx - halfLen, cy, cx + halfLen, cy,
                    intArrayOf(Color.TRANSPARENT, Color.argb((k * 210).toInt(), Color.red(c), Color.green(c), Color.blue(c)), Color.TRANSPARENT),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawOval(RectF(cx - halfLen, cy - thick, cx + halfLen, cy + thick), p)
                canvas.restore()
            }
            LightNodeType.STAR_4 -> drawStarRays(canvas, cx, cy, radius, 4, node.angleDegrees, c, k)
            LightNodeType.STAR_6 -> drawStarRays(canvas, cx, cy, radius, 6, node.angleDegrees, c, k)
            LightNodeType.STAR_8 -> drawStarRays(canvas, cx, cy, radius, 8, node.angleDegrees, c, k)
            LightNodeType.STAR_16 -> drawStarRays(canvas, cx, cy, radius, 16, node.angleDegrees, c, k)
            LightNodeType.LENS_FLARE -> {
                // Core hot orb
                p.shader = RadialGradient(
                    cx, cy, radius * 0.65f,
                    intArrayOf(Color.argb((k * 235).toInt(), 255, 252, 240), Color.argb((k * 110).toInt(), Color.red(c), Color.green(c), Color.blue(c)), Color.TRANSPARENT),
                    floatArrayOf(0f, 0.35f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawCircle(cx, cy, radius * 0.65f, p)
                drawStarRays(canvas, cx, cy, radius * 0.85f, 6, node.angleDegrees, c, k * 0.7f)
                // Multi-element chromatic ghost orbs along optical axis
                val ghostColors = intArrayOf(
                    Color.rgb(255, 198, 128),
                    Color.rgb(112, 224, 192),
                    Color.rgb(142, 166, 255),
                    Color.rgb(255, 132, 178),
                )
                val ghostSizes = floatArrayOf(0.16f, 0.28f, 0.12f, 0.22f)
                computeFlareGhostPositions(node.x, node.y).forEachIndexed { idx, (gx, gy) ->
                    val gr = radius * ghostSizes[idx]
                    val gc = ghostColors[idx]
                    p.shader = RadialGradient(
                        gx * w, gy * h, gr,
                        Color.argb((k * 85).toInt(), Color.red(gc), Color.green(gc), Color.blue(gc)),
                        Color.TRANSPARENT,
                        Shader.TileMode.CLAMP,
                    )
                    canvas.drawCircle(gx * w, gy * h, gr, p)
                }
            }
        }
    }

    private fun drawStarRays(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        length: Float,
        points: Int,
        angleOffsetDeg: Float,
        color: Int,
        intensity: Float,
    ) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
            strokeCap = Paint.Cap.ROUND
        }
        val thickFactor = if (points >= 12) 0.020f else 0.032f
        val thick = (length * thickFactor).coerceAtLeast(1.5f)
        val rayAlpha = if (points >= 12) 195f else 225f
        for (baseDeg in buildStarAngles(points)) {
            val rad = Math.toRadians((baseDeg + angleOffsetDeg).toDouble())
            val dx = (cos(rad) * length).toFloat()
            val dy = (sin(rad) * length).toFloat()
            p.shader = LinearGradient(
                cx - dx, cy - dy, cx + dx, cy + dy,
                intArrayOf(
                    Color.TRANSPARENT,
                    Color.argb((intensity * rayAlpha).toInt().coerceIn(0, 235), Color.red(color), Color.green(color), Color.blue(color)),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP,
            )
            p.strokeWidth = thick
            canvas.drawLine(cx - dx, cy - dy, cx + dx, cy + dy, p)
        }
    }

    private fun boxBlurGray(input: FloatArray, w: Int, h: Int, radius: Int): FloatArray {
        val temp = FloatArray(input.size)
        val out = FloatArray(input.size)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var sum = 0f; var cnt = 0
                for (dx in -radius..radius) {
                    val nx = (x + dx).coerceIn(0, w - 1)
                    sum += input[row + nx]; cnt++
                }
                temp[row + x] = sum / cnt
            }
        }
        for (y in 0 until h) {
            for (x in 0 until w) {
                var sum = 0f; var cnt = 0
                for (dy in -radius..radius) {
                    val ny = (y + dy).coerceIn(0, h - 1)
                    sum += temp[ny * w + x]; cnt++
                }
                out[y * w + x] = sum / cnt
            }
        }
        return out
    }

    private fun lumaOf(argb: Int): Float =
        (0.2126f * ((argb ushr 16) and 0xFF) + 0.7152f * ((argb ushr 8) and 0xFF) + 0.0722f * (argb and 0xFF)) / 255f

    private fun hashUnit(seed: Int): Float {
        var x = seed
        x = x xor (x ushr 16)
        x *= 0x7FEB352D
        x = x xor (x ushr 15)
        x *= 0x846CA68B.toInt()
        x = x xor (x ushr 16)
        return ((x.toLong() and 0x7FFFFFFFL).toFloat() / 0x80000000L.toFloat())
    }
}
