package com.luma.camera.core.graphics

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.luma.camera.domain.model.FrameCaptionPosition
import com.luma.camera.domain.model.FrameConfig
import com.luma.camera.domain.model.FrameStyle
import com.luma.camera.domain.model.FrameTexture
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Pure-Kotlin frame layout geometry shared by [FrameRenderer] and JVM unit tests. */
data class FrameMetrics(
    val srcWidth: Int,
    val srcHeight: Int,
    val padLeft: Int,
    val padTop: Int,
    val padRight: Int,
    val padBottom: Int,
    val outWidth: Int,
    val outHeight: Int,
    val innerPadPx: Int,
    val outerBorderPx: Int,
    val innerBorderPx: Int,
)

/**
 * Renders all 43 LUMA Photo Studio frames with procedural textures (paper, linen, grain,
 * organic marble veining, brushed metallic sheen), realistic scanned 35mm & 120 film strips,
 * archival/vintage mats, cinematic scope frames, drop shadows, double/outer borders,
 * rounded photo pockets, and contrast-aware captions across 4 placement anchors.
 */
object FrameRenderer {

    // Cached small deterministic noise tiles so slider drags incur zero GC churn.
    private const val TILE_SIZE = 128
    private val grainBitmapCache: Bitmap by lazy { createNoiseTile(TILE_SIZE, alphaStrength = 52) }
    private val paperBitmapCache: Bitmap by lazy { createPaperTile(TILE_SIZE) }
    private val linenBitmapCache: Bitmap by lazy { createLinenTile(TILE_SIZE) }

    /**
     * Computes exact output dimensions and padding without ever stretching or clipping the source.
     */
    fun computeFrameMetrics(srcW: Int, srcH: Int, config: FrameConfig): FrameMetrics {
        if (!config.isEnabled || srcW <= 0 || srcH <= 0) {
            return FrameMetrics(srcW, srcH, 0, 0, 0, 0, srcW, srcH, 0, 0, 0)
        }
        val isLandscape = srcW >= srcH
        val shortEdge = min(srcW, srcH).toFloat().coerceAtLeast(1f)
        val border = (shortEdge * config.borderFraction.coerceIn(0.01f, 0.30f)).roundToInt().coerceAtLeast(2)
        val innerPad = (shortEdge * config.paddingFraction.coerceIn(0f, 0.16f)).roundToInt()
        val innerBorder = (shortEdge * config.innerBorderFraction.coerceIn(0f, 0.03f)).roundToInt()
        val outerBorder = (shortEdge * config.outerBorderFraction.coerceIn(0f, 0.05f)).roundToInt()
        val captionExtra = if (hasCaption(config)) (border * 0.95f).roundToInt().coerceAtLeast(14) else 0
        val extraTop = if (config.captionPosition == FrameCaptionPosition.TOP_CENTER) captionExtra else 0
        val extraBottom = if (config.captionPosition != FrameCaptionPosition.TOP_CENTER) captionExtra else 0

        val baseL: Int
        val baseT: Int
        val baseR: Int
        val baseB: Int
        when (config.style) {
            FrameStyle.NONE -> return FrameMetrics(srcW, srcH, 0, 0, 0, 0, srcW, srcH, 0, 0, 0)
            // Exact SX-70 / 600 integral film ratio: side/top = 4.5mm, bottom = 23.5mm (5.22x side)
            FrameStyle.POLAROID,
            FrameStyle.ROUNDED_POLAROID,
            FrameStyle.INSTANT_CLASSIC,
            -> {
                baseL = border; baseR = border; baseT = border
                baseB = (border * 5.22f).roundToInt()
            }
            // Exact ISO 1007 35mm film strip: 5.5mm rails along the long axis, 2mm inter-frame gap
            FrameStyle.CONTACT_SHEET,
            FrameStyle.KODAK_PORTRA_400,
            FrameStyle.KODAK_GOLD_200,
            FrameStyle.FUJIFILM_FRAME,
            FrameStyle.NEGATIVE_35MM,
            FrameStyle.VINTAGE_CONTACT_SHEET,
            -> {
                val gap = (border * 0.36f).roundToInt().coerceAtLeast(4)
                baseL = if (isLandscape) gap else border
                baseR = if (isLandscape) gap else border
                baseT = if (isLandscape) border else gap
                baseB = if (isLandscape) border else gap
            }
            // Exact ISO 732 Medium Format 120: 2.75mm rebate on 56mm gate (no sprocket holes)
            FrameStyle.MEDIUM_FORMAT_120 -> {
                val side = (border * 0.65f).roundToInt().coerceAtLeast(6)
                baseL = if (isLandscape) side else border
                baseR = if (isLandscape) side else border
                baseT = if (isLandscape) border else side
                baseB = if (isLandscape) border else side
            }
            // Exact SMPTE aspect-ratio letterboxing when source is taller than target scope
            FrameStyle.CINEMA_16_9 -> {
                val bar = computeLetterboxBar(srcW, srcH, 16f / 9f, (border * 0.8f).roundToInt())
                baseL = 0; baseR = 0; baseT = bar; baseB = bar
            }
            FrameStyle.CINEMA_235 -> {
                val bar = computeLetterboxBar(srcW, srcH, 2.35f, (border * 0.8f).roundToInt())
                baseL = 0; baseR = 0; baseT = bar; baseB = bar
            }
            FrameStyle.CINEMA_MATTE,
            FrameStyle.CINEMA_WIDESCREEN_MATTE,
            FrameStyle.ULTRA_WIDE_239,
            FrameStyle.LETTERBOX,
            -> {
                val target = if (config.style == FrameStyle.CINEMA_WIDESCREEN_MATTE) 1.85f else 2.39f
                val bar = computeLetterboxBar(srcW, srcH, target, (border * 1.4f).roundToInt())
                baseL = (border * 0.18f).roundToInt()
                baseR = (border * 0.18f).roundToInt()
                baseT = bar
                baseB = bar
            }
            FrameStyle.CINEMATIC_BLACK_MATTE -> {
                baseL = (border * 0.25f).roundToInt()
                baseR = (border * 0.25f).roundToInt()
                baseT = (border * 1.9f).roundToInt()
                baseB = (border * 1.9f).roundToInt()
            }
            FrameStyle.MOVIE_POSTER -> {
                baseL = border; baseR = border; baseT = border
                baseB = (border * 3.4f).roundToInt()
            }
            // ISO 1755 2x2" slide mount proportions (slightly heavier bottom/sides around 35x23 aperture)
            FrameStyle.RETRO_SLIDE_MOUNT -> {
                baseL = (border * 1.1f).roundToInt()
                baseR = (border * 1.1f).roundToInt()
                baseT = border
                baseB = (border * 1.35f).roundToInt()
            }
            FrameStyle.DIGITAL_COMPACT_CCD,
            FrameStyle.DIGITAL_RANGEFINDER,
            -> {
                baseL = border; baseR = border
                baseT = (border * 1.05f).roundToInt()
                baseB = (border * 1.75f).roundToInt()
            }
            FrameStyle.CLASSIC_POSTCARD -> {
                baseL = border; baseR = border; baseT = border
                baseB = (border * 2.15f).roundToInt()
            }
            else -> {
                baseL = border; baseR = border; baseT = border; baseB = border
            }
        }

        val padL = baseL + innerPad + outerBorder
        val padR = baseR + innerPad + outerBorder
        val padT = baseT + innerPad + outerBorder + if (config.style in CAPTION_BUILT_IN_BOTTOM) 0 else extraTop
        val padB = baseB + innerPad + outerBorder + if (config.style in CAPTION_BUILT_IN_BOTTOM) 0 else extraBottom

        return FrameMetrics(
            srcWidth = srcW,
            srcHeight = srcH,
            padLeft = padL,
            padTop = padT,
            padRight = padR,
            padBottom = padB,
            outWidth = srcW + padL + padR,
            outHeight = srcH + padT + padB,
            innerPadPx = innerPad,
            outerBorderPx = outerBorder,
            innerBorderPx = innerBorder,
        )
    }

    fun applyFrame(
        source: Bitmap,
        config: FrameConfig,
        captureTimestampMs: Long,
        cameraLabel: String = "",
    ): Bitmap {
        if (!config.isEnabled) return source
        val srcW = source.width
        val srcH = source.height
        val shortEdge = min(srcW, srcH).toFloat().coerceAtLeast(1f)
        val m = computeFrameMetrics(srcW, srcH, config)
        val out = Bitmap.createBitmap(m.outWidth, m.outHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        val primaryColor = applyPaperTone(config.colorArgb.toInt(), config.paperTone)
        val secondaryColor = config.secondaryColorArgb.toInt()
        val bgColor = config.backgroundColorArgb.toInt()
        val isDark = relativeLuminance(primaryColor) < 0.5

        // 1. Canvas backdrop (gradient, marble, matte color, or floating backdrop)
        drawBaseBackground(canvas, m, config, primaryColor, secondaryColor, bgColor, shortEdge)

        // 2. Optional procedural frame texture (paper, linen, brushed metal)
        drawTextureOverlay(canvas, m, config, isDark)

        // 3. Signature film / artistic / cinematic border chrome BEHIND the photo
        val imgRect = RectF(
            m.padLeft.toFloat(),
            m.padTop.toFloat(),
            (m.padLeft + srcW).toFloat(),
            (m.padTop + srcH).toFloat(),
        )
        drawStyleDecorationsBehind(canvas, m, imgRect, config, primaryColor, secondaryColor, isDark, shortEdge, captureTimestampMs, cameraLabel)

        // 4. Optional soft drop shadow behind the photo pocket
        if (config.shadowIntensity > 0.01f) {
            drawDropShadow(canvas, imgRect, config.innerCornerRadiusFraction * shortEdge, config.shadowIntensity, shortEdge)
        }

        // 5. Outer border edge (luxury metallic bezel / gallery frame / double line)
        if (m.outerBorderPx > 0) {
            drawOuterBorder(canvas, m, config, secondaryColor, isDark)
        }

        // 6. Optional inner mat border / neon glow keyline
        if (config.style == FrameStyle.NEON_EDGE) {
            drawNeonGlow(canvas, imgRect, config.innerCornerRadiusFraction * shortEdge, secondaryColor, shortEdge)
        }

        // 7. Draw photograph inside its unstretched rect (respecting optional inner corner radius)
        val innerCornerPx = (shortEdge * config.innerCornerRadiusFraction.coerceIn(0f, 0.14f))
        if (innerCornerPx > 0.5f) {
            val clipPath = Path().apply { addRoundRect(imgRect, innerCornerPx, innerCornerPx, Path.Direction.CW) }
            canvas.save()
            canvas.clipPath(clipPath)
            canvas.drawBitmap(source, m.padLeft.toFloat(), m.padTop.toFloat(), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            canvas.restore()
        } else {
            canvas.drawBitmap(source, m.padLeft.toFloat(), m.padTop.toFloat(), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        }

        // 8. Inner keyline border around photograph
        if (m.innerBorderPx > 0) {
            val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = when (config.style) {
                    FrameStyle.POLAROID, FrameStyle.INSTANT_CLASSIC, FrameStyle.ROUNDED_POLAROID -> Color.argb(60, 0, 0, 0)
                    else -> secondaryColor
                }
                style = Paint.Style.STROKE
                strokeWidth = m.innerBorderPx.toFloat().coerceAtLeast(1f)
            }
            val insetRect = RectF(imgRect).apply { inset(-m.innerBorderPx * 0.5f, -m.innerBorderPx * 0.5f) }
            canvas.drawRoundRect(insetRect, innerCornerPx, innerCornerPx, innerPaint)
        }

        // 9. Signature overlays ON TOP of photo corners (scrapbook tape, vintage album mounts, real 35mm film-gate shadow)
        drawStyleDecorationsAbove(canvas, imgRect, config, secondaryColor, shortEdge)

        // 10. Optional frame border film grain (masked outside the photograph; always subtle on 35mm rebates)
        val effectiveBorderGrain = when {
            config.style in FILM_STRIP_STYLES -> maxOf(config.grainAmount, 0.14f)
            else -> config.grainAmount
        }
        if (effectiveBorderGrain > 0.005f) {
            drawBorderGrain(canvas, m, imgRect, effectiveBorderGrain)
        }

        // 11. Caption / EXIF text (skips styles that already render stock rebate text)
        if (config.style !in FILM_STRIP_STYLES && config.style !in DIGITAL_FRAME_STYLES) {
            drawCaption(canvas, m, imgRect, config, captureTimestampMs, cameraLabel, primaryColor, shortEdge)
        }

        // 12. Subtle recessed inner pocket shadow for instant / slide-mount integral film realism
        if (config.style == FrameStyle.POLAROID || config.style == FrameStyle.ROUNDED_POLAROID || config.style == FrameStyle.INSTANT_CLASSIC) {
            val pocketShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(46, 20, 18, 16)
                style = Paint.Style.STROKE
                strokeWidth = (shortEdge * 0.0045f).coerceAtLeast(1.5f)
            }
            canvas.drawLine(imgRect.left, imgRect.top + 1f, imgRect.right, imgRect.top + 1f, pocketShadow)
            canvas.drawLine(imgRect.left + 1f, imgRect.top, imgRect.left + 1f, imgRect.bottom, pocketShadow)
        }

        // 13. Apply frame intensity (< 1.0 blends softly against the bare framed border tone)
        val framed = if (config.intensity in 0.005f..0.995f) {
            val blended = Bitmap.createBitmap(m.outWidth, m.outHeight, Bitmap.Config.ARGB_8888)
            val bc = Canvas(blended)
            bc.drawColor(bgColor)
            bc.drawBitmap(out, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG).apply { alpha = (config.intensity * 255f).roundToInt().coerceIn(0, 255) })
            bc.drawBitmap(source, m.padLeft.toFloat(), m.padTop.toFloat(), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            out.recycle()
            blended
        } else {
            out
        }

        // 14. Optional framed-print tilt rotation over the backdrop canvas (zero photo distortion)
        return if (abs(config.rotationDegrees) > 0.1f) {
            val deg = config.rotationDegrees.coerceIn(-15f, 15f)
            val extra = (min(framed.width, framed.height) * 0.08f).roundToInt().coerceAtLeast(12)
            val rotW = framed.width + extra * 2
            val rotH = framed.height + extra * 2
            val tilted = Bitmap.createBitmap(rotW, rotH, Bitmap.Config.ARGB_8888)
            val tc = Canvas(tilted)
            tc.drawColor(bgColor)
            tc.save()
            tc.rotate(deg, rotW * 0.5f, rotH * 0.5f)
            tc.drawBitmap(framed, extra.toFloat(), extra.toFloat(), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            tc.restore()
            framed.recycle()
            tilted
        } else {
            framed
        }
    }

    private fun drawBaseBackground(
        canvas: Canvas,
        m: FrameMetrics,
        config: FrameConfig,
        primaryColor: Int,
        secondaryColor: Int,
        bgColor: Int,
        shortEdge: Float,
    ) {
        val w = m.outWidth.toFloat()
        val h = m.outHeight.toFloat()
        when (config.style) {
            FrameStyle.GRADIENT_BORDER -> {
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(0f, 0f, w, h, primaryColor, secondaryColor, Shader.TileMode.CLAMP)
                }
                canvas.drawRect(0f, 0f, w, h, p)
            }
            FrameStyle.FLOATING_PHOTO, FrameStyle.SOFT_SHADOW -> {
                canvas.drawColor(bgColor)
                val matRect = RectF(
                    m.outerBorderPx.toFloat(),
                    m.outerBorderPx.toFloat(),
                    w - m.outerBorderPx,
                    h - m.outerBorderPx,
                )
                if (config.style == FrameStyle.SOFT_SHADOW) {
                    canvas.drawRect(matRect, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = primaryColor })
                }
            }
            else -> canvas.drawColor(primaryColor)
        }

        // Subtle organic marble veins if MARBLE texture is active
        if (config.texture == FrameTexture.MARBLE) {
            drawMarbleVeins(canvas, m.outWidth, m.outHeight, primaryColor, secondaryColor, shortEdge)
        }
        // Subtle aged vignette along borders for vintage/aged styles
        if (config.style == FrameStyle.AGED_PHOTOGRAPH || config.style == FrameStyle.SEPIA_ARCHIVE) {
            val vPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    w * 0.5f, h * 0.5f, maxOf(w, h) * 0.72f,
                    Color.TRANSPARENT, Color.argb(if (config.style == FrameStyle.AGED_PHOTOGRAPH) 90 else 55, 62, 42, 20),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(0f, 0f, w, h, vPaint)
        }
    }

    private fun drawTextureOverlay(canvas: Canvas, m: FrameMetrics, config: FrameConfig, isDark: Boolean) {
        val w = m.outWidth.toFloat()
        val h = m.outHeight.toFloat()
        when (config.texture) {
            FrameTexture.PAPER -> {
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = BitmapShader(paperBitmapCache, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
                    alpha = if (isDark) 40 else 85
                }
                canvas.drawRect(0f, 0f, w, h, p)
            }
            FrameTexture.VINTAGE_LINEN -> {
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = BitmapShader(linenBitmapCache, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
                    alpha = if (isDark) 65 else 95
                }
                canvas.drawRect(0f, 0f, w, h, p)
            }
            FrameTexture.BRUSHED_METAL -> {
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(
                        0f, 0f, w, h * 0.4f,
                        intArrayOf(
                            Color.argb(55, 255, 255, 255),
                            Color.argb(10, 0, 0, 0),
                            Color.argb(65, 255, 255, 255),
                            Color.argb(20, 0, 0, 0),
                        ),
                        floatArrayOf(0f, 0.35f, 0.65f, 1f),
                        Shader.TileMode.CLAMP,
                    )
                }
                canvas.drawRect(0f, 0f, w, h, p)
            }
            FrameTexture.GRAIN -> {
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = BitmapShader(grainBitmapCache, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
                    alpha = 68
                }
                canvas.drawRect(0f, 0f, w, h, p)
            }
            FrameTexture.NONE, FrameTexture.MARBLE -> Unit
        }
    }

    private fun drawStyleDecorationsBehind(
        canvas: Canvas,
        m: FrameMetrics,
        imgRect: RectF,
        config: FrameConfig,
        primaryColor: Int,
        secondaryColor: Int,
        isDark: Boolean,
        shortEdge: Float,
        captureTimestampMs: Long,
        cameraLabel: String,
    ) {
        when (config.style) {
            FrameStyle.CONTACT_SHEET,
            FrameStyle.KODAK_PORTRA_400,
            FrameStyle.KODAK_GOLD_200,
            FrameStyle.FUJIFILM_FRAME,
            FrameStyle.NEGATIVE_35MM,
            FrameStyle.VINTAGE_CONTACT_SHEET,
            -> draw35mmFilmStripChrome(canvas, m, config, primaryColor, secondaryColor, isDark, shortEdge, captureTimestampMs, cameraLabel)

            FrameStyle.MEDIUM_FORMAT_120 -> draw120RebateChrome(canvas, m, secondaryColor, shortEdge, captureTimestampMs)
            FrameStyle.RETRO_SLIDE_MOUNT -> {
                // Subtle embossed recessed bevel around slide window
                val bevel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(55, 0, 0, 0)
                    style = Paint.Style.STROKE
                    strokeWidth = (shortEdge * 0.008f).coerceAtLeast(2f)
                }
                val r = RectF(imgRect).apply { inset(-bevel.strokeWidth, -bevel.strokeWidth) }
                canvas.drawRoundRect(r, shortEdge * 0.02f, shortEdge * 0.02f, bevel)
            }
            FrameStyle.ULTRA_WIDE_239, FrameStyle.CINEMA_WIDESCREEN_MATTE, FrameStyle.CINEMA_235, FrameStyle.CINEMA_16_9 -> {
                val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = secondaryColor
                    alpha = 140
                    textSize = (min(m.padTop, m.padBottom) * 0.20f).coerceIn(8f, shortEdge * 0.025f)
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
                    letterSpacing = 0.22f
                    textAlign = Paint.Align.CENTER
                }
                val tag = when (config.style) {
                    FrameStyle.ULTRA_WIDE_239 -> "2.39 : 1  SCOPE"
                    FrameStyle.CINEMA_235 -> "2.35 : 1  CLASSIC"
                    FrameStyle.CINEMA_16_9 -> "16 : 9"
                    else -> "1.85 : 1  WIDESCREEN"
                }
                if (m.padBottom >= 20) {
                    canvas.drawText(tag, m.outWidth * 0.5f, m.outHeight - m.padBottom * 0.42f, markPaint)
                }
            }
            FrameStyle.DIGITAL_COMPACT_CCD, FrameStyle.DIGITAL_RANGEFINDER -> drawDigitalCompactChrome(canvas, m, secondaryColor, shortEdge, captureTimestampMs, cameraLabel, config)
            FrameStyle.MOVIE_POSTER -> drawMoviePosterBillingBlock(canvas, m, secondaryColor, shortEdge, captureTimestampMs, cameraLabel, config)
            FrameStyle.NEWSPAPER_PRINT -> drawNewspaperHeader(canvas, m, secondaryColor, shortEdge, captureTimestampMs)
            FrameStyle.CLASSIC_POSTCARD -> drawPostcardBackLines(canvas, m, secondaryColor, shortEdge)
            FrameStyle.DOUBLE_LINE, FrameStyle.SEPIA_ARCHIVE -> {
                val gap = (min(m.padLeft, m.padTop) * 0.42f).coerceAtLeast(6f)
                val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = secondaryColor
                    style = Paint.Style.STROKE
                    strokeWidth = (shortEdge * 0.0022f).coerceAtLeast(1f)
                    alpha = 180
                }
                canvas.drawRect(gap, gap, m.outWidth - gap, m.outHeight - gap, linePaint)
            }
            else -> Unit
        }
    }

    private fun drawStyleDecorationsAbove(
        canvas: Canvas,
        imgRect: RectF,
        config: FrameConfig,
        secondaryColor: Int,
        shortEdge: Float,
    ) {
        when (config.style) {
            FrameStyle.SCRAPBOOK -> {
                // Translucent masking tape strips angled across top-left and bottom-right corners
                val tapeLen = shortEdge * 0.16f
                val tapeThick = shortEdge * 0.042f
                val tapePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = secondaryColor
                    alpha = 185
                }
                canvas.save()
                canvas.rotate(-38f, imgRect.left, imgRect.top)
                canvas.drawRect(imgRect.left - tapeLen * 0.48f, imgRect.top - tapeThick * 0.5f, imgRect.left + tapeLen * 0.48f, imgRect.top + tapeThick * 0.5f, tapePaint)
                canvas.restore()

                canvas.save()
                canvas.rotate(-38f, imgRect.right, imgRect.bottom)
                canvas.drawRect(imgRect.right - tapeLen * 0.48f, imgRect.bottom - tapeThick * 0.5f, imgRect.right + tapeLen * 0.48f, imgRect.bottom + tapeThick * 0.5f, tapePaint)
                canvas.restore()
            }
            FrameStyle.VINTAGE_ALBUM -> {
                // Classic diagonal black triangular album photo corners
                val size = shortEdge * 0.075f
                val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = secondaryColor
                    alpha = 235
                }
                fun drawCorner(x: Float, y: Float, dx: Float, dy: Float) {
                    val path = Path().apply {
                        moveTo(x - dx * 0.15f, y - dy * 0.15f)
                        lineTo(x + dx, y - dy * 0.15f)
                        lineTo(x - dx * 0.15f, y + dy)
                        close()
                    }
                    canvas.drawPath(path, cornerPaint)
                }
                drawCorner(imgRect.left, imgRect.top, size, size)
                drawCorner(imgRect.right, imgRect.top, -size, size)
                drawCorner(imgRect.left, imgRect.bottom, size, -size)
                drawCorner(imgRect.right, imgRect.bottom, -size, -size)
            }
            FrameStyle.CONTACT_SHEET,
            FrameStyle.KODAK_PORTRA_400,
            FrameStyle.KODAK_GOLD_200,
            FrameStyle.FUJIFILM_FRAME,
            FrameStyle.NEGATIVE_35MM,
            FrameStyle.VINTAGE_CONTACT_SHEET,
            -> {
                // Real scanned film-gate edge: soft dark feathered exposure boundary (never a harsh white outline)
                val gateSoft = (shortEdge * 0.006f).coerceAtLeast(2f)
                val gatePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    color = Color.argb(120, 6, 4, 2)
                }
                for (step in 1..3) {
                    val inset = gateSoft * (step * 0.42f)
                    gatePaint.strokeWidth = gateSoft * 0.55f
                    gatePaint.alpha = (115 - step * 30).coerceAtLeast(18)
                    val r = RectF(imgRect).apply { inset(inset * 0.3f, inset * 0.3f) }
                    canvas.drawRoundRect(r, shortEdge * 0.0045f, shortEdge * 0.0045f, gatePaint)
                }
                // Warm micro-light edge transition typical of analog gate diffraction
                val outerGate = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    color = Color.argb(36, 220, 150, 88)
                    strokeWidth = (shortEdge * 0.0018f).coerceAtLeast(1f)
                }
                val er = RectF(imgRect).apply { inset(-1.5f, -1.5f) }
                canvas.drawRoundRect(er, shortEdge * 0.005f, shortEdge * 0.005f, outerGate)
            }
            else -> Unit
        }
    }

    /**
     * Photorealistic Noritsu HS-1800 / Fuji Frontier SP-3000 style 35mm full-rebate scan:
     * - Exact ISO 1007 / KS-1870 rail & perforation geometry (8 perfs/frame, 4.75mm pitch)
     * - Celluloid base density gradient (C-41 orange-amber fog on Negative; warm/cool dark base on stocks)
     * - Soft scanner-backlight halation/diffraction roll-off around each sprocket cutout
     * - Subtle DX optical latent-image barcode bars in outer acetate lip
     * - Quiet micro-printed rebate edge codes centered accurately in the 1.52mm inner strip
     * - Whisper-thin roller micro-scratches along the sprocket track (never over the photograph)
     */
    private fun draw35mmFilmStripChrome(
        canvas: Canvas,
        m: FrameMetrics,
        config: FrameConfig,
        baseColor: Int,
        markColorArgb: Int,
        isDark: Boolean,
        shortEdge: Float,
        captureTimestampMs: Long,
        cameraLabel: String,
    ) {
        val outW = m.outWidth.toFloat()
        val outH = m.outHeight.toFloat()
        val isLandscape = m.srcWidth >= m.srcHeight
        val rail = (if (isLandscape) m.padTop else m.padLeft).toFloat().coerceAtLeast(24f)

        // 1. Organic celluloid base density roll-off (slightly denser outer cut, warm fog near gate)
        val outerFog = when (config.style) {
            FrameStyle.NEGATIVE_35MM -> Color.rgb(42, 22, 10)
            FrameStyle.KODAK_PORTRA_400 -> Color.rgb(16, 12, 9)
            FrameStyle.KODAK_GOLD_200 -> Color.rgb(22, 14, 7)
            FrameStyle.FUJIFILM_FRAME -> Color.rgb(9, 17, 14)
            else -> Color.rgb(10, 9, 8)
        }
        val innerFog = when (config.style) {
            FrameStyle.NEGATIVE_35MM -> Color.rgb(86, 44, 20)
            FrameStyle.KODAK_PORTRA_400 -> Color.rgb(28, 21, 15)
            FrameStyle.KODAK_GOLD_200 -> Color.rgb(36, 23, 11)
            FrameStyle.FUJIFILM_FRAME -> Color.rgb(15, 28, 22)
            else -> Color.rgb(20, 18, 16)
        }
        val railGradPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        if (isLandscape) {
            railGradPaint.shader = LinearGradient(0f, 0f, 0f, rail, outerFog, innerFog, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, outW, rail, railGradPaint)
            railGradPaint.shader = LinearGradient(0f, outH - rail, 0f, outH, innerFog, outerFog, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, outH - rail, outW, outH, railGradPaint)
        } else {
            railGradPaint.shader = LinearGradient(0f, 0f, rail, 0f, outerFog, innerFog, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, rail, outH, railGradPaint)
            railGradPaint.shader = LinearGradient(outW - rail, 0f, outW, 0f, innerFog, outerFog, Shader.TileMode.CLAMP)
            canvas.drawRect(outW - rail, 0f, outW, outH, railGradPaint)
        }

        // Subtle mechanical roller micro-scratches strictly along the sprocket band
        val scratchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(22, 235, 220, 195)
            strokeWidth = (shortEdge * 0.0007f).coerceAtLeast(0.7f)
        }
        for (frac in floatArrayOf(0.18f, 0.44f, 0.77f)) {
            val pos = rail * frac
            if (isLandscape) {
                canvas.drawLine(0f, pos, outW, pos, scratchPaint)
                canvas.drawLine(0f, outH - pos, outW, outH - pos, scratchPaint)
            } else {
                canvas.drawLine(pos, 0f, pos, outH, scratchPaint)
                canvas.drawLine(outW - pos, 0f, outW - pos, outH, scratchPaint)
            }
        }

        // 2. Exact ISO 1007 / KS-1870 sprocket perforations (8 per frame length)
        val perfCount = 8
        val stripLen = if (isLandscape) outW else outH
        val pitch = stripLen / perfCount.toFloat()
        val perfLong = pitch * (2.794f / 4.750f)
        val perfShort = (rail * (1.981f / 5.5f)).coerceAtLeast(6f)
        val perfRadius = (perfShort * (0.508f / 1.981f)).coerceAtLeast(1.6f)
        val perfInset = rail * (2.0f / 5.5f) // 0.364 * rail -> ends at 0.724 * rail

        // Soft warm scanner backlight fill + diffraction bleed halo
        val backlightColor = if (isDark) Color.rgb(245, 243, 238) else Color.rgb(16, 15, 14)
        val haloColor = if (config.style == FrameStyle.NEGATIVE_35MM) Color.argb(58, 255, 168, 92) else Color.argb(42, 245, 238, 222)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = backlightColor }
        val innerEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isDark) Color.argb(120, 22, 16, 12) else Color.argb(90, 240, 240, 240)
            style = Paint.Style.STROKE
            strokeWidth = (shortEdge * 0.0028f).coerceAtLeast(1.1f)
        }
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = haloColor
        }

        for (i in 0 until perfCount) {
            val c = (i + 0.5f) * pitch
            if (isLandscape) {
                val r1 = RectF(c - perfLong * 0.5f, perfInset, c + perfLong * 0.5f, perfInset + perfShort)
                val r2 = RectF(c - perfLong * 0.5f, outH - perfInset - perfShort, c + perfLong * 0.5f, outH - perfInset)
                drawScannedPerf(canvas, r1, perfRadius, fill, innerEdge, haloPaint, shortEdge)
                drawScannedPerf(canvas, r2, perfRadius, fill, innerEdge, haloPaint, shortEdge)
            } else {
                val r1 = RectF(perfInset, c - perfLong * 0.5f, perfInset + perfShort, c + perfLong * 0.5f)
                val r2 = RectF(outW - perfInset - perfShort, c - perfLong * 0.5f, outW - perfInset, c + perfLong * 0.5f)
                drawScannedPerf(canvas, r1, perfRadius, fill, innerEdge, haloPaint, shortEdge)
                drawScannedPerf(canvas, r2, perfRadius, fill, innerEdge, haloPaint, shortEdge)
            }
        }

        // 3. DX latent-image optical edge barcode ticks in outer acetate lip
        val dxBarColor = Color.argb(if (config.style == FrameStyle.NEGATIVE_35MM) 130 else 108, Color.red(markColorArgb), Color.green(markColorArgb), Color.blue(markColorArgb))
        val dxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = dxBarColor }
        val dxThickness = (rail * 0.065f).coerceAtLeast(1.5f)
        val dxOffset = rail * 0.14f
        val barPattern = intArrayOf(1, 0, 1, 1, 0, 1, 0, 0, 1, 1, 1, 0, 1, 0, 1, 1, 0, 0, 1, 0, 1, 1, 0, 1)
        val dxStep = stripLen / (barPattern.size * 2.2f)
        for (idx in barPattern.indices) {
            if (barPattern[idx] == 0) continue
            val start = stripLen * 0.18f + idx * dxStep
            val end = start + dxStep * 0.58f
            if (end > stripLen * 0.82f) break
            if (isLandscape) {
                canvas.drawRect(start, outH - dxOffset - dxThickness, end, outH - dxOffset, dxPaint)
            } else {
                canvas.drawRect(outW - dxOffset - dxThickness, start, outW - dxOffset, end, dxPaint)
            }
        }

        // 4. Delicate micro-printed edge markings centered inside the exact 1.52mm inner strip (0.724..1.00 * rail)
        val stockText = when (config.style) {
            FrameStyle.KODAK_PORTRA_400 -> "LUMA CN-400"
            FrameStyle.KODAK_GOLD_200 -> "LUMA GD-200"
            FrameStyle.FUJIFILM_FRAME -> "LUMA SP-400"
            FrameStyle.NEGATIVE_35MM -> "LUMA C41-400"
            FrameStyle.VINTAGE_CONTACT_SHEET -> "LUMA CS-400"
            else -> "LUMA 400"
        }
        val customCap = config.captionText.trim()
        val topLabel = if (customCap.isNotEmpty()) customCap.uppercase(Locale.US) else stockText
        val frameNum = ((captureTimestampMs / 1000L) % 36L + 1L).toInt()
        val nextNum = if (frameNum >= 36) 1 else frameNum + 1
        val dateTag = SimpleDateFormat("yy.MM", Locale.US).format(Date(captureTimestampMs))
        val subLabel = if (config.showExifCaption && cameraLabel.isNotBlank()) cameraLabel.uppercase(Locale.US).take(14) else dateTag

        val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = markColorArgb
            alpha = if (config.style == FrameStyle.NEGATIVE_35MM) 172 else 148
            textSize = (rail * 0.118f).coerceIn(7f, shortEdge * 0.021f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
            letterSpacing = 0.12f
        }
        val textOffsetFromGate = rail * 0.138f // midpoint of inner rebate (0.724..1.00 -> 0.862 * rail)
        if (isLandscape) {
            val topBaseline = rail - textOffsetFromGate + markPaint.textSize * 0.34f
            val botBaseline = outH - rail + textOffsetFromGate + markPaint.textSize * 0.34f

            markPaint.textAlign = Paint.Align.LEFT
            canvas.drawText("$topLabel  5047", pitch * 0.42f, topBaseline, markPaint)
            markPaint.textAlign = Paint.Align.CENTER
            canvas.drawText("▸ $frameNum", outW * 0.50f, topBaseline, markPaint)
            markPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText("$nextNum", outW - pitch * 0.42f, topBaseline, markPaint)

            markPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(subLabel, pitch * 0.42f, botBaseline, markPaint)
            markPaint.textAlign = Paint.Align.CENTER
            canvas.drawText("${frameNum}A", outW * 0.50f, botBaseline, markPaint)
            markPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText("S ▸ ${nextNum}A", outW - pitch * 0.42f, botBaseline, markPaint)
        } else {
            // Vertical 35mm strip: markings run parallel to left/right rails inside the inner rebate
            val leftCenter = rail - textOffsetFromGate
            val rightCenter = outW - rail + textOffsetFromGate
            canvas.save()
            canvas.rotate(-90f, leftCenter, outH * 0.5f)
            markPaint.textAlign = Paint.Align.CENTER
            canvas.drawText("$topLabel  5047      ▸ $frameNum      $nextNum", leftCenter, outH * 0.5f + markPaint.textSize * 0.34f, markPaint)
            canvas.restore()

            canvas.save()
            canvas.rotate(90f, rightCenter, outH * 0.5f)
            markPaint.textAlign = Paint.Align.CENTER
            canvas.drawText("$subLabel      ${frameNum}A      S ▸ ${nextNum}A", rightCenter, outH * 0.5f + markPaint.textSize * 0.34f, markPaint)
            canvas.restore()
        }
    }

    private fun drawScannedPerf(
        canvas: Canvas,
        rect: RectF,
        radius: Float,
        fill: Paint,
        innerEdge: Paint,
        halo: Paint,
        shortEdge: Float,
    ) {
        // Multi-step soft diffraction halo around cutout (real scanner backlight wrap)
        for (s in 3 downTo 1) {
            val spread = (shortEdge * 0.0022f * s).coerceAtLeast(1f)
            val hr = RectF(rect).apply { inset(-spread, -spread) }
            halo.strokeWidth = spread * 1.4f
            halo.alpha = (44 / s).coerceAtLeast(8)
            canvas.drawRoundRect(hr, radius + spread, radius + spread, halo)
        }
        // Main cutout + subtle inner thickness shadow along top/left lip
        canvas.drawRoundRect(rect, radius, radius, fill)
        canvas.drawRoundRect(rect, radius, radius, innerEdge)
        val lipShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(42, 0, 0, 0)
            style = Paint.Style.STROKE
            strokeWidth = (shortEdge * 0.0022f).coerceAtLeast(1f)
        }
        val lr = RectF(rect).apply { inset(1f, 1f) }
        canvas.drawRoundRect(lr, (radius - 1f).coerceAtLeast(0.5f), (radius - 1f).coerceAtLeast(0.5f), lipShadow)
    }

    private fun draw120RebateChrome(canvas: Canvas, m: FrameMetrics, markColor: Int, shortEdge: Float, captureTimestampMs: Long) {
        val isLandscape = m.srcWidth >= m.srcHeight
        val rail = (if (isLandscape) m.padTop else m.padLeft).toFloat()
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = markColor
            alpha = 180
            textSize = (rail * 0.24f).coerceIn(8f, shortEdge * 0.032f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = 0.16f
            textAlign = Paint.Align.CENTER
        }
        val frameNum = ((captureTimestampMs / 1000L) % 12L + 1L).toInt()
        if (isLandscape) {
            canvas.drawText("LUMA 120   ·   6×7", m.outWidth * 0.5f, rail * 0.60f, p)
            canvas.drawText("▸ $frameNum     ▸ ${frameNum}A", m.outWidth * 0.5f, m.outHeight - rail * 0.36f, p)
        } else {
            canvas.save()
            canvas.rotate(-90f, rail * 0.58f, m.outHeight * 0.5f)
            canvas.drawText("LUMA 120   ·   ▸ $frameNum", rail * 0.58f, m.outHeight * 0.5f, p)
            canvas.restore()
            canvas.save()
            canvas.rotate(90f, m.outWidth - rail * 0.58f, m.outHeight * 0.5f)
            canvas.drawText("MEDIUM FORMAT   6×7", m.outWidth - rail * 0.58f, m.outHeight * 0.5f, p)
            canvas.restore()
        }
    }

    private fun drawMoviePosterBillingBlock(
        canvas: Canvas,
        m: FrameMetrics,
        accentColor: Int,
        shortEdge: Float,
        captureTimestampMs: Long,
        cameraLabel: String,
        config: FrameConfig,
    ) {
        val baseY = m.padTop + m.srcHeight + m.padBottom * 0.38f
        val title = config.captionText.trim().ifEmpty { "A LUMA ORIGINAL" }.uppercase(Locale.US)
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
            textSize = (m.padBottom * 0.24f).coerceIn(11f, shortEdge * 0.048f)
            typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
            letterSpacing = 0.26f
        }
        canvas.drawText(title, m.outWidth * 0.5f, baseY, titlePaint)

        val dateStr = SimpleDateFormat("yyyy", Locale.US).format(Date(captureTimestampMs))
        val creditPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
            alpha = 140
            textSize = (m.padBottom * 0.10f).coerceIn(7f, shortEdge * 0.018f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
            letterSpacing = 0.14f
        }
        val cam = cameraLabel.ifBlank { "LUMA OPTICS" }.uppercase(Locale.US)
        canvas.drawText("SHOT ON $cam  ·  $dateStr  ·  35MM EDITION", m.outWidth * 0.5f, baseY + m.padBottom * 0.26f, creditPaint)
    }

    private fun drawNewspaperHeader(canvas: Canvas, m: FrameMetrics, inkColor: Int, shortEdge: Float, captureTimestampMs: Long) {
        val ruleY = m.padTop * 0.72f
        val rulePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkColor
            alpha = 180
            strokeWidth = (shortEdge * 0.002f).coerceAtLeast(1f)
        }
        canvas.drawLine(m.padLeft.toFloat(), ruleY, (m.outWidth - m.padRight).toFloat(), ruleY, rulePaint)
        val dateStr = SimpleDateFormat("EEE, MMM dd, yyyy", Locale.US).format(Date(captureTimestampMs)).uppercase(Locale.US)
        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkColor
            alpha = 200
            textSize = (m.padTop * 0.28f).coerceIn(8f, shortEdge * 0.032f)
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            letterSpacing = 0.14f
        }
        canvas.drawText("THE LUMA CHRONICLE  ·  $dateStr", m.outWidth * 0.5f, ruleY - shortEdge * 0.012f, headerPaint)
    }

    private fun drawPostcardBackLines(canvas: Canvas, m: FrameMetrics, inkColor: Int, shortEdge: Float) {
        val boxW = (m.padBottom * 0.56f).coerceAtLeast(18f)
        val boxH = boxW * 1.18f
        val rightX = m.outWidth - m.padRight.toFloat()
        val topY = m.padTop + m.srcHeight + m.padBottom * 0.22f
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkColor
            alpha = 115
            style = Paint.Style.STROKE
            strokeWidth = (shortEdge * 0.0018f).coerceAtLeast(1f)
        }
        canvas.drawRect(rightX - boxW, topY, rightX, topY + boxH, p)
    }

    private fun drawMarbleVeins(canvas: Canvas, w: Int, h: Int, baseColor: Int, veinColor: Int, shortEdge: Float) {
        val isDark = relativeLuminance(baseColor) < 0.5
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = veinColor
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        val wf = w.toFloat()
        val hf = h.toFloat()
        for (i in 0 until 7) {
            val path = Path()
            val startY = (i / 6f) * hf
            val amp = shortEdge * (0.04f + (i % 3) * 0.025f)
            paint.strokeWidth = (shortEdge * (0.002f + (i % 2) * 0.0025f)).coerceAtLeast(1f)
            paint.alpha = if (isDark) 45 + (i % 3) * 22 else 32 + (i % 3) * 18
            path.moveTo(0f, startY)
            var x = 0f
            val step = (wf / 18f).coerceAtLeast(12f)
            while (x <= wf + step) {
                val t = x / wf
                val y = startY + (t - 0.5f) * hf * 0.35f +
                    sin((t * 6.28 + i * 1.4).toDouble()).toFloat() * amp +
                    cos((t * 14.0 + i * 2.1).toDouble()).toFloat() * amp * 0.35f
                path.lineTo(x, y)
                x += step
            }
            canvas.drawPath(path, paint)
        }
    }

    private fun drawDropShadow(canvas: Canvas, imgRect: RectF, cornerRadius: Float, intensity: Float, shortEdge: Float) {
        val layers = 6
        val spread = shortEdge * 0.028f * intensity.coerceIn(0f, 1f)
        val yOffset = spread * 0.35f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in layers downTo 1) {
            val frac = i / layers.toFloat()
            val r = RectF(
                imgRect.left - spread * frac,
                imgRect.top - spread * frac * 0.6f + yOffset,
                imgRect.right + spread * frac,
                imgRect.bottom + spread * frac + yOffset,
            )
            p.color = Color.argb((intensity * 32f * (1f - frac * 0.65f)).toInt().coerceIn(0, 90), 0, 0, 0)
            canvas.drawRoundRect(r, cornerRadius + spread * frac * 0.4f, cornerRadius + spread * frac * 0.4f, p)
        }
    }

    private fun drawOuterBorder(canvas: Canvas, m: FrameMetrics, config: FrameConfig, secondaryColor: Int, isDark: Boolean) {
        val t = m.outerBorderPx.toFloat()
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = t
            color = when (config.style) {
                FrameStyle.LUXURY_GOLD_EDGE, FrameStyle.SILVER_METALLIC_EDGE -> secondaryColor
                else -> if (isDark) Color.argb(180, 220, 220, 225) else secondaryColor
            }
        }
        canvas.drawRect(t * 0.5f, t * 0.5f, m.outWidth - t * 0.5f, m.outHeight - t * 0.5f, p)
    }

    private fun drawNeonGlow(canvas: Canvas, imgRect: RectF, cornerRadius: Float, neonColor: Int, shortEdge: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = neonColor
        }
        for (i in 4 downTo 1) {
            p.strokeWidth = shortEdge * 0.008f * i
            p.alpha = (110 / (i * i)).coerceIn(14, 120)
            canvas.drawRoundRect(imgRect, cornerRadius, cornerRadius, p)
        }
        p.strokeWidth = (shortEdge * 0.004f).coerceAtLeast(1.5f)
        p.alpha = 255
        canvas.drawRoundRect(imgRect, cornerRadius, cornerRadius, p)
    }

    private fun drawBorderGrain(canvas: Canvas, m: FrameMetrics, imgRect: RectF, amount: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(grainBitmapCache, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            alpha = (amount.coerceIn(0f, 0.45f) * 280f).toInt().coerceIn(0, 140)
        }
        val w = m.outWidth.toFloat()
        val h = m.outHeight.toFloat()
        canvas.drawRect(0f, 0f, w, imgRect.top, p)
        canvas.drawRect(0f, imgRect.bottom, w, h, p)
        canvas.drawRect(0f, imgRect.top, imgRect.left, imgRect.bottom, p)
        canvas.drawRect(imgRect.right, imgRect.top, w, imgRect.bottom, p)
    }

    private fun drawPerf(canvas: Canvas, rect: RectF, radius: Float, fill: Paint, bevel: Paint, rim: Paint) {
        canvas.drawRoundRect(rect, radius, radius, fill)
        canvas.drawRoundRect(rect, radius, radius, bevel)
        val outer = RectF(rect.left - 1f, rect.top - 1f, rect.right + 1f, rect.bottom + 1f)
        canvas.drawRoundRect(outer, radius + 1f, radius + 1f, rim)
    }

    private fun drawCaption(
        canvas: Canvas,
        m: FrameMetrics,
        imgRect: RectF,
        config: FrameConfig,
        captureTimestampMs: Long,
        cameraLabel: String,
        primaryColor: Int,
        shortEdge: Float,
    ) {
        val caption = buildCaption(config, captureTimestampMs, cameraLabel)
        if (caption.isEmpty()) return
        val marginH = maxOf(m.padTop, m.padBottom).toFloat()
        if (marginH < 16f) return

        val isDark = relativeLuminance(primaryColor) < 0.5
        val textColor = if (isDark) 0xD8EDEBE6.toInt() else 0xD8242428.toInt()
        val textSize = (marginH * 0.25f).coerceIn(10f, shortEdge * 0.04f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor
            this.textSize = textSize
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
            letterSpacing = 0.08f
        }
        val (x, y, align) = when (config.captionPosition) {
            FrameCaptionPosition.BOTTOM_CENTER -> Triple(m.outWidth * 0.5f, imgRect.bottom + m.padBottom * 0.56f, Paint.Align.CENTER)
            FrameCaptionPosition.BOTTOM_LEFT -> Triple(imgRect.left, imgRect.bottom + m.padBottom * 0.56f, Paint.Align.LEFT)
            FrameCaptionPosition.BOTTOM_RIGHT -> Triple(imgRect.right, imgRect.bottom + m.padBottom * 0.56f, Paint.Align.RIGHT)
            FrameCaptionPosition.TOP_CENTER -> Triple(m.outWidth * 0.5f, m.padTop * 0.58f, Paint.Align.CENTER)
        }
        paint.textAlign = align
        canvas.drawText(caption, x, y, paint)
    }

    private fun drawDigitalCompactChrome(
        canvas: Canvas,
        m: FrameMetrics,
        accentColor: Int,
        shortEdge: Float,
        captureTimestampMs: Long,
        cameraLabel: String,
        config: FrameConfig,
    ) {
        val dateStr = SimpleDateFormat("yyyy.MM.dd  HH:mm", Locale.US).format(Date(captureTimestampMs))
        val textSize = (m.padBottom * 0.24f).coerceIn(9f, shortEdge * 0.030f)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
            alpha = 205
            this.textSize = textSize
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
            letterSpacing = 0.08f
        }
        val baseY = m.padTop + m.srcHeight + m.padBottom * 0.60f
        val leftLabel = config.captionText.trim().ifEmpty {
            if (cameraLabel.isNotBlank()) cameraLabel.uppercase(Locale.US).take(18) else "LUMA CCD"
        }
        p.textAlign = Paint.Align.LEFT
        canvas.drawText(leftLabel, m.padLeft.toFloat(), baseY, p)
        p.textAlign = Paint.Align.RIGHT
        canvas.drawText(dateStr, (m.outWidth - m.padRight).toFloat(), baseY, p)
    }

    private fun computeLetterboxBar(srcW: Int, srcH: Int, targetAspect: Float, minBar: Int): Int {
        val srcAspect = srcW.toFloat() / srcH.coerceAtLeast(1).toFloat()
        if (srcAspect >= targetAspect) return minBar.coerceAtLeast(0)
        // Compute exact symmetrical matte height needed to frame content at targetAspect without stretching.
        val neededTotalH = srcW / targetAspect
        val diff = ((srcH - neededTotalH) * 0.25f).roundToInt()
        return maxOf(minBar, diff)
    }

    private fun applyPaperTone(argb: Int, tone: Float): Int {
        val t = tone.coerceIn(-1f, 1f)
        if (abs(t) <= 0.01f) return argb
        val r = (Color.red(argb) + (t * 14f).roundToInt()).coerceIn(0, 255)
        val g = (Color.green(argb) + (t * 4f).roundToInt()).coerceIn(0, 255)
        val b = (Color.blue(argb) - (t * 16f).roundToInt()).coerceIn(0, 255)
        return Color.argb(Color.alpha(argb), r, g, b)
    }

    private fun relativeLuminance(color: Int): Double =
        (Color.red(color) * 0.299 + Color.green(color) * 0.587 + Color.blue(color) * 0.114) / 255.0

    private fun hasCaption(config: FrameConfig): Boolean =
        config.captionText.isNotBlank() || config.showExifCaption

    private fun buildCaption(config: FrameConfig, captureTimestampMs: Long, cameraLabel: String): String {
        val custom = config.captionText.trim()
        if (custom.isNotEmpty()) return custom
        if (!config.showExifCaption) return ""
        val dateStr = SimpleDateFormat("MMM dd, yyyy", Locale.US).format(Date(captureTimestampMs)).uppercase(Locale.US)
        val cam = cameraLabel.trim()
        return if (cam.isNotEmpty()) "$cam  ·  $dateStr" else dateStr
    }

    private fun createNoiseTile(size: Int, alphaStrength: Int): Bitmap {
        val pixels = IntArray(size * size)
        var seed = 1337
        for (i in pixels.indices) {
            seed = seed * 1664525 + 1013904223
            val v = (seed ushr 24) and 0xFF
            pixels[i] = Color.argb(alphaStrength, v, v, v)
        }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
    }

    private fun createPaperTile(size: Int): Bitmap {
        val pixels = IntArray(size * size)
        var seed = 4242
        for (y in 0 until size) {
            for (x in 0 until size) {
                seed = seed * 1664525 + 1013904223
                val n = (seed ushr 24) and 0xFF
                val fiber = if ((y + (n % 3)) % 7 == 0) 20 else 0
                val c = (200 + ((n - 128) / 8) - fiber).coerceIn(140, 245)
                pixels[y * size + x] = Color.argb(46, c, (c - 6).coerceAtLeast(120), (c - 14).coerceAtLeast(110))
            }
        }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
    }

    private fun createLinenTile(size: Int): Bitmap {
        val pixels = IntArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                val warp = if (x % 4 == 0) 24 else 0
                val weft = if (y % 4 == 0) 20 else 0
                val a = (abs(warp - weft) + 12).coerceIn(0, 64)
                val v = if (warp > weft) 240 else 30
                pixels[y * size + x] = Color.argb(a, v, v, v)
            }
        }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
    }

    private val FILM_STRIP_STYLES = setOf(
        FrameStyle.CONTACT_SHEET,
        FrameStyle.KODAK_PORTRA_400,
        FrameStyle.KODAK_GOLD_200,
        FrameStyle.FUJIFILM_FRAME,
        FrameStyle.NEGATIVE_35MM,
        FrameStyle.VINTAGE_CONTACT_SHEET,
    )

    private val DIGITAL_FRAME_STYLES = setOf(
        FrameStyle.DIGITAL_COMPACT_CCD,
        FrameStyle.DIGITAL_RANGEFINDER,
    )

    private val CAPTION_BUILT_IN_BOTTOM = setOf(
        FrameStyle.POLAROID,
        FrameStyle.ROUNDED_POLAROID,
        FrameStyle.INSTANT_CLASSIC,
        FrameStyle.MOVIE_POSTER,
        FrameStyle.CLASSIC_POSTCARD,
        FrameStyle.CONTACT_SHEET,
        FrameStyle.KODAK_PORTRA_400,
        FrameStyle.KODAK_GOLD_200,
        FrameStyle.FUJIFILM_FRAME,
        FrameStyle.NEGATIVE_35MM,
        FrameStyle.VINTAGE_CONTACT_SHEET,
        FrameStyle.MEDIUM_FORMAT_120,
        FrameStyle.DIGITAL_COMPACT_CCD,
        FrameStyle.DIGITAL_RANGEFINDER,
    )
}
