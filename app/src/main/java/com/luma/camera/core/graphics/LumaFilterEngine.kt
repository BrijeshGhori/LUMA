package com.luma.camera.core.graphics

import android.graphics.Bitmap
import android.opengl.GLES11Ext
import android.opengl.GLES20
import com.luma.camera.domain.model.FilterLookProfile
import com.luma.camera.domain.model.FilterParameters
import com.luma.camera.domain.model.FilterPreset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.pow
import kotlin.math.sqrt

class LumaFilterEngine(
    private val lutLoader: CubeLutLoader? = null,
) : FilterEngine {

    private val _activePreset = MutableStateFlow<FilterPreset?>(null)
    override val activePreset: StateFlow<FilterPreset?> = _activePreset.asStateFlow()

    private val _activeParameters = MutableStateFlow<FilterParameters?>(null)
    override val activeParameters: StateFlow<FilterParameters?> = _activeParameters.asStateFlow()

    @Volatile
    private var currentLook: FilterLookProfile = FilterLookProfile()

    @Volatile
    private var currentIntensity: Float = 0f

    @Volatile
    private var currentLut: CubeLut? = null

    @Volatile
    private var currentLutIntensity: Float = 0f

    @Volatile
    private var targetEffectAspectRatio: Float? = null

    // GL-thread-owned cached textures for live OES LUT, curve LUT, tileable grain, & quarter-res bloom/halation
    private var oesLutTextureId: Int = 0
    private var oesUploadedLut: CubeLut? = null
    private var oesPlaceholderLutTextureId: Int = 0
    private var oesGrainTextureId: Int = 0
    private var oesCurveTextureId: Int = 0
    private var oesUploadedCurveBytes: ByteArray? = null
    @Volatile private var currentCurveBytes: ByteArray? = null

    private var glowExtractProgram: Int = 0
    private var glowExtractPosHandle: Int = -1
    private var glowExtractTexHandle: Int = -1
    private var glowExtractMatrixHandle: Int = -1
    private var glowExtractSamplerHandle: Int = -1

    private var blur1DProgram: Int = 0
    private var blurPosHandle: Int = -1
    private var blurTexHandle: Int = -1
    private var blurMatrixHandle: Int = -1
    private var blurSamplerHandle: Int = -1
    private var blurDirectionHandle: Int = -1

    private var glowFboA: Int = 0
    private var glowTexA: Int = 0
    private var glowFboB: Int = 0
    private var glowTexB: Int = 0
    private var glowWidth: Int = 0
    private var glowHeight: Int = 0
    private var lastGlowTimestampNanos: Long = -1L
    private var lastGlowSrcWidth: Int = 0
    private var lastGlowSrcHeight: Int = 0

    // Precomputed CPU uniforms for the ultra-fast 1-tap real-time OES shader
    @Volatile private var preExposureMult = 1f
    @Volatile private var preBrightnessAdd = 0f
    @Volatile private var preWbR = 0f
    @Volatile private var preWbG = 0f
    @Volatile private var preWbB = 0f
    @Volatile private var preFadeScale = 1f
    @Volatile private var preFadeOffset = 0f
    @Volatile private var preShadows = 0f
    @Volatile private var preHighlights = 0f
    @Volatile private var preShadowTintR = 0f
    @Volatile private var preShadowTintG = 0f
    @Volatile private var preShadowTintB = 0f
    @Volatile private var preHighTintR = 0f
    @Volatile private var preHighTintG = 0f
    @Volatile private var preHighTintB = 0f
    @Volatile private var preHalTintR = 1f
    @Volatile private var preHalTintG = 0.28f
    @Volatile private var preHalTintB = 0.08f
    @Volatile private var preUseGrading = false
    @Volatile private var preGradeSR = 0f
    @Volatile private var preGradeSG = 0f
    @Volatile private var preGradeSB = 0f
    @Volatile private var preGradeMR = 0f
    @Volatile private var preGradeMG = 0f
    @Volatile private var preGradeMB = 0f
    @Volatile private var preGradeHR = 0f
    @Volatile private var preGradeHG = 0f
    @Volatile private var preGradeHB = 0f
    @Volatile private var preGradeLumS = 0f
    @Volatile private var preGradeLumM = 0f
    @Volatile private var preGradeLumH = 0f
    @Volatile private var preUseHsl = false
    @Volatile private var preHslPacked: FloatArray = FloatArray(24)

    private var oesProgram: Int = 0
    private var oesHandles: FastOesHandles? = null
    private var oesPassthroughProgram: Int = 0
    private var passthroughPosHandle: Int = -1
    private var passthroughTexHandle: Int = -1
    private var passthroughMatrixHandle: Int = -1
    private var passthroughSamplerHandle: Int = -1

    // Lazy persistent offscreen GL session for still photos (zero overhead for camera-only engines).
    private val offscreenSession: OffscreenGlSession by lazy { OffscreenGlSession() }
    @Volatile
    private var offscreenSessionCreated = false

    private val vertexBuffer: FloatBuffer = createFloatBuffer(QUAD_COORDS)
    private val texCoordBuffer: FloatBuffer = createFloatBuffer(TEX_COORDS)

    override fun initialize() {
        if (oesProgram == 0) {
            oesProgram = GlShaderPrograms.compileProgram(
                GlShaderPrograms.VERTEX_SHADER,
                GlShaderPrograms.FRAGMENT_SHADER_OES,
            )
            oesHandles = FastOesHandles.resolve(oesProgram)
        }
        if (oesPassthroughProgram == 0) {
            oesPassthroughProgram = GlShaderPrograms.compileProgram(
                GlShaderPrograms.VERTEX_SHADER,
                GlShaderPrograms.FRAGMENT_SHADER_OES_PASSTHROUGH,
            )
            passthroughPosHandle = GLES20.glGetAttribLocation(oesPassthroughProgram, "aPosition")
            passthroughTexHandle = GLES20.glGetAttribLocation(oesPassthroughProgram, "aTexCoord")
            passthroughMatrixHandle = GLES20.glGetUniformLocation(oesPassthroughProgram, "uTexMatrix")
            passthroughSamplerHandle = GLES20.glGetUniformLocation(oesPassthroughProgram, "uTexture")
        }
        if (oesPlaceholderLutTextureId == 0) {
            oesPlaceholderLutTextureId = LutTextureAtlas.createPlaceholderTexture()
        }
        if (oesGrainTextureId == 0) {
            oesGrainTextureId = GrainTextureGenerator.uploadGrainTexture()
        }
        if (glowExtractProgram == 0) {
            glowExtractProgram = GlShaderPrograms.compileProgram(
                GlShaderPrograms.VERTEX_SHADER,
                GlShaderPrograms.FRAGMENT_SHADER_OES_GLOW_EXTRACT,
            )
            glowExtractPosHandle = GLES20.glGetAttribLocation(glowExtractProgram, "aPosition")
            glowExtractTexHandle = GLES20.glGetAttribLocation(glowExtractProgram, "aTexCoord")
            glowExtractMatrixHandle = GLES20.glGetUniformLocation(glowExtractProgram, "uTexMatrix")
            glowExtractSamplerHandle = GLES20.glGetUniformLocation(glowExtractProgram, "uTexture")
        }
        if (blur1DProgram == 0) {
            blur1DProgram = GlShaderPrograms.compileProgram(
                GlShaderPrograms.VERTEX_SHADER,
                GlShaderPrograms.FRAGMENT_SHADER_BLUR_1D,
            )
            blurPosHandle = GLES20.glGetAttribLocation(blur1DProgram, "aPosition")
            blurTexHandle = GLES20.glGetAttribLocation(blur1DProgram, "aTexCoord")
            blurMatrixHandle = GLES20.glGetUniformLocation(blur1DProgram, "uTexMatrix")
            blurSamplerHandle = GLES20.glGetUniformLocation(blur1DProgram, "uTexture")
            blurDirectionHandle = GLES20.glGetUniformLocation(blur1DProgram, "uDirection")
        }
    }

    fun loadLut(assetPath: String?): CubeLut? = lutLoader?.loadFromAssets(assetPath)

    /**
     * When a cropped capture ratio like 2.39:1 is active, tells the live OES shader
     * to compute aspect-aware vignette & light leaks inside the visible cropped frame.
     */
    fun setTargetAspectRatio(widthOverHeight: Float?) {
        targetEffectAspectRatio = widthOverHeight?.takeIf { it > 0f }
    }

    override fun setPreset(preset: FilterPreset?, parameters: FilterParameters?) {
        _activePreset.value = preset
        _activeParameters.value = parameters
        val resolved = FilterLookResolver.resolve(preset, parameters)
        val lut = loadLut(preset?.lutAssetPath)
        val lutIntensity = if (lut != null && preset != null && preset.id != "original") {
            (parameters?.intensity ?: preset.defaultIntensity).coerceIn(0f, 1f)
        } else {
            0f
        }
        currentLut = if (lutIntensity > 0.001f) lut else null
        currentLutIntensity = if (lut != null) lutIntensity else 0f
        currentCurveBytes = FilterLookResolver.buildCurveLutBytes(preset, parameters)

        if (!FilterLookResolver.hasVisualEffect(resolved) && currentLutIntensity <= 0.001f && currentCurveBytes == null) {
            currentLook = FilterLookProfile()
            currentIntensity = 0f
        } else {
            currentLook = resolved
            currentIntensity = 1f
        }
        updatePrecomputedUniforms(currentLook)
    }

    private fun updatePrecomputedUniforms(look: FilterLookProfile) {
        preExposureMult = 2f.pow(look.exposure)
        preBrightnessAdd = look.brightness * 0.35f
        preWbR = look.temperature * 0.095f + look.tint * 0.03f
        preWbG = -look.tint * 0.055f
        preWbB = -look.temperature * 0.095f + look.tint * 0.03f
        preFadeScale = 1f - look.fade
        preFadeOffset = look.fade * 0.90f
        preShadows = look.shadows * 0.24f
        preHighlights = look.highlights * 0.24f
        preShadowTintR = look.shadowTintR * 0.22f
        preShadowTintG = look.shadowTintG * 0.22f
        preShadowTintB = look.shadowTintB * 0.22f
        preHighTintR = look.highlightTintR * 0.22f
        preHighTintG = look.highlightTintG * 0.22f
        preHighTintB = look.highlightTintB * 0.22f
        val halTint = ProColorMath.halationTintRgb(look.halationWarmth)
        preHalTintR = halTint.first
        preHalTintG = halTint.second
        preHalTintB = halTint.third
        val grading = look.colorGrading
        preUseGrading = !grading.isNeutral()
        if (preUseGrading) {
            val gs = grading.shadows.toRgbOffset()
            val gm = grading.midtones.toRgbOffset()
            val gh = grading.highlights.toRgbOffset()
            preGradeSR = gs.first; preGradeSG = gs.second; preGradeSB = gs.third
            preGradeMR = gm.first; preGradeMG = gm.second; preGradeMB = gm.third
            preGradeHR = gh.first; preGradeHG = gh.second; preGradeHB = gh.third
            preGradeLumS = grading.shadows.luminance
            preGradeLumM = grading.midtones.luminance
            preGradeLumH = grading.highlights.luminance
        }
        preUseHsl = !look.hslMixer.isNeutral()
        if (preUseHsl) {
            preHslPacked = look.hslMixer.toPackedFloatArray()
        }
    }

    override fun renderExternalTexture(
        textureId: Int,
        transformMatrix: FloatArray,
        width: Int,
        height: Int,
        timestampNanos: Long,
    ) = renderExternalTextureForTarget(
        textureId = textureId,
        transformMatrix = transformMatrix,
        width = width,
        height = height,
        timestampNanos = timestampNanos,
        isVideoTarget = false,
    )

    fun renderExternalTextureForTarget(
        textureId: Int,
        transformMatrix: FloatArray,
        width: Int,
        height: Int,
        timestampNanos: Long,
        isVideoTarget: Boolean,
    ) {
        if (oesProgram == 0 || oesPassthroughProgram == 0) initialize()

        GLES20.glViewport(0, 0, width, height)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)

        val intensity = currentIntensity
        if (intensity <= 0.001f) {
            GLES20.glUseProgram(oesPassthroughProgram)
            GLES20.glUniform1i(passthroughSamplerHandle, 0)
            GLES20.glUniformMatrix4fv(passthroughMatrixHandle, 1, false, transformMatrix, 0)

            vertexBuffer.position(0)
            GLES20.glEnableVertexAttribArray(passthroughPosHandle)
            GLES20.glVertexAttribPointer(passthroughPosHandle, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)

            texCoordBuffer.position(0)
            GLES20.glEnableVertexAttribArray(passthroughTexHandle)
            GLES20.glVertexAttribPointer(passthroughTexHandle, 2, GLES20.GL_FLOAT, false, 0, texCoordBuffer)

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            GLES20.glDisableVertexAttribArray(passthroughPosHandle)
            GLES20.glDisableVertexAttribArray(passthroughTexHandle)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
            return
        }

        val h = oesHandles ?: return
        val look = currentLook
        val safeW = width.coerceAtLeast(1).toFloat()
        val safeH = height.coerceAtLeast(1).toFloat()
        val cropRatio = targetEffectAspectRatio
        val cropScaleX: Float
        val cropScaleY: Float
        val effectW: Float
        val effectH: Float
        if (cropRatio != null) {
            val crop = com.luma.camera.core.camera.AspectRatioCropMath.computeUvCropScale(
                sourceWidth = width.coerceAtLeast(1),
                sourceHeight = height.coerceAtLeast(1),
                targetWidthOverHeight = cropRatio,
            )
            cropScaleX = crop.scaleX
            cropScaleY = crop.scaleY
            effectW = safeW * cropScaleX
            effectH = safeH * cropScaleY
        } else {
            cropScaleX = 1f
            cropScaleY = 1f
            effectW = safeW
            effectH = safeH
        }
        val aspectNorm = sqrt(0.5f * (effectW * effectW + effectH * effectH))

        // Sync cached GL_TEXTURE_2D LUT strip atlas on unit 1 only when the active CubeLut changes.
        val activeLut = currentLut
        val activeLutIntensity = if (activeLut != null) currentLutIntensity else 0f
        if (activeLut !== oesUploadedLut) {
            LutTextureAtlas.deleteTexture(oesLutTextureId)
            oesLutTextureId = 0
            oesUploadedLut = activeLut
            if (activeLut != null) {
                oesLutTextureId = LutTextureAtlas.uploadAtlas(activeLut)
            }
        }
        val boundLutTex = if (activeLut != null && oesLutTextureId != 0) {
            oesLutTextureId
        } else {
            oesPlaceholderLutTextureId
        }

        // Quarter-res two-pass separable bloom + halation (skipped completely when both are 0).
        val needsGlow = look.bloom > 0.001f || look.halation > 0.001f
        val boundGlowTex = if (needsGlow) {
            renderGlowIfNeeded(
                oesTextureId = textureId,
                transformMatrix = transformMatrix,
                srcWidth = width,
                srcHeight = height,
                timestampNanos = timestampNanos,
            )
        } else {
            oesPlaceholderLutTextureId
        }

        // Sync cached 1D RGB curve LUT on unit 4 only when curve bytes change (zero per-frame allocs).
        val activeCurve = currentCurveBytes
        val boundCurveTex = if (activeCurve != null) {
            if (oesCurveTextureId == 0) {
                oesCurveTextureId = CurveTextureLut.uploadCurveLut(activeCurve)
                oesUploadedCurveBytes = activeCurve
            } else if (oesUploadedCurveBytes !== activeCurve) {
                CurveTextureLut.updateCurveLut(oesCurveTextureId, activeCurve)
                oesUploadedCurveBytes = activeCurve
            }
            if (oesCurveTextureId != 0) oesCurveTextureId else oesPlaceholderLutTextureId
        } else {
            oesPlaceholderLutTextureId
        }
        val useCurveTex = activeCurve != null && boundCurveTex != oesPlaceholderLutTextureId

        // Compute uniform, resolution-independent grain tiling + 24fps film-gate jitter.
        // Attenuate grain slightly during VIDEO_CAPTURE so H.264/HEVC bitrate & latency stay smooth.
        val effectiveGrain = if (isVideoTarget) look.grain * VIDEO_GRAIN_ATTENUATION else look.grain
        val shortEdge = minOf(effectW, effectH).coerceAtLeast(1f)
        val grainTiles = GRAIN_TILES_PER_SHORT_EDGE / look.grainSize.coerceIn(0.5f, 2.5f)
        val grainScaleX = (effectW / shortEdge) * grainTiles
        val grainScaleY = (effectH / shortEdge) * grainTiles
        val gateTick = (timestampNanos / GRAIN_GATE_FRAME_NS).toInt()
        val grainOffsetX = hashUnitFloat(gateTick * 73856093 xor 19349663)
        val grainOffsetY = hashUnitFloat(gateTick * 83492791 xor 2971215073L.toInt())

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, width, height)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE4)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, boundCurveTex)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE3)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, boundGlowTex)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, oesGrainTextureId)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, boundLutTex)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)

        GLES20.glUseProgram(oesProgram)
        GLES20.glUniform1i(h.texture, 0)
        GLES20.glUniform1i(h.lutTexture, 1)
        GLES20.glUniform1i(h.grainTexture, 2)
        GLES20.glUniform1i(h.glowTexture, 3)
        GLES20.glUniform1i(h.curveTexture, 4)
        GLES20.glUniform1f(h.useCurveTexture, if (useCurveTex) 1f else 0f)
        GLES20.glUniform1f(h.bloom, if (boundGlowTex != oesPlaceholderLutTextureId) look.bloom else 0f)
        GLES20.glUniform1f(h.halation, if (boundGlowTex != oesPlaceholderLutTextureId) look.halation else 0f)
        GLES20.glUniform3f(h.halationTint, preHalTintR, preHalTintG, preHalTintB)
        GLES20.glUniform1f(h.whites, look.whites)
        GLES20.glUniform1f(h.blacks, look.blacks)
        GLES20.glUniform1f(h.vibrance, look.vibrance)
        GLES20.glUniform1f(h.grain, effectiveGrain)
        GLES20.glUniform1f(h.grainColor, look.grainColor)
        GLES20.glUniform2f(h.grainScale, grainScaleX, grainScaleY)
        GLES20.glUniform2f(h.grainOffset, grainOffsetX, grainOffsetY)
        GLES20.glUniform1f(h.useGrading, if (preUseGrading) 1f else 0f)
        if (preUseGrading) {
            GLES20.glUniform3f(h.gradeShadowTint, preGradeSR, preGradeSG, preGradeSB)
            GLES20.glUniform3f(h.gradeMidTint, preGradeMR, preGradeMG, preGradeMB)
            GLES20.glUniform3f(h.gradeHighTint, preGradeHR, preGradeHG, preGradeHB)
            GLES20.glUniform3f(h.gradeLum, preGradeLumS, preGradeLumM, preGradeLumH)
            GLES20.glUniform1f(h.gradeBalance, look.colorGrading.balance)
            GLES20.glUniform1f(h.gradeBlending, look.colorGrading.blending)
        }
        GLES20.glUniform1f(h.useHslMixer, if (preUseHsl) 1f else 0f)
        if (preUseHsl) {
            GLES20.glUniform3fv(h.hslShifts, 8, preHslPacked, 0)
        }
        GLES20.glUniform1f(h.lutSize, (activeLut?.size ?: 2).toFloat())
        GLES20.glUniform1f(h.lutIntensity, activeLutIntensity)
        GLES20.glUniform3f(
            h.lutDomainMin,
            activeLut?.domainMin?.get(0) ?: 0f,
            activeLut?.domainMin?.get(1) ?: 0f,
            activeLut?.domainMin?.get(2) ?: 0f,
        )
        GLES20.glUniform3f(
            h.lutDomainMax,
            activeLut?.domainMax?.get(0) ?: 1f,
            activeLut?.domainMax?.get(1) ?: 1f,
            activeLut?.domainMax?.get(2) ?: 1f,
        )
        GLES20.glUniformMatrix4fv(h.texMatrix, 1, false, transformMatrix, 0)
        GLES20.glUniform1f(h.intensity, intensity)
        GLES20.glUniform1f(h.exposureMult, preExposureMult)
        GLES20.glUniform1f(h.brightnessAdd, preBrightnessAdd)
        GLES20.glUniform1f(h.contrast, look.contrast)
        GLES20.glUniform1f(h.curveContrast, look.curveContrast)
        GLES20.glUniform1f(h.saturation, look.saturation)
        GLES20.glUniform1f(h.shadows, preShadows)
        GLES20.glUniform1f(h.highlights, preHighlights)
        GLES20.glUniform1f(h.fadeScale, preFadeScale)
        GLES20.glUniform1f(h.fadeOffset, preFadeOffset)
        GLES20.glUniform3f(h.wbOffset, preWbR, preWbG, preWbB)
        GLES20.glUniform1f(h.monoMix, look.monoMix)
        GLES20.glUniform3f(h.shadowTint, preShadowTintR, preShadowTintG, preShadowTintB)
        GLES20.glUniform3f(h.highlightTint, preHighTintR, preHighTintG, preHighTintB)
        GLES20.glUniform1f(h.vignette, look.vignette)
        GLES20.glUniform1f(h.lightLeak, look.lightLeak)
        GLES20.glUniform2f(h.aspectScale, effectW / aspectNorm, effectH / aspectNorm)
        GLES20.glUniform2f(h.effectCropScale, cropScaleX, cropScaleY)

        vertexBuffer.position(0)
        GLES20.glEnableVertexAttribArray(h.position)
        GLES20.glVertexAttribPointer(h.position, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)

        texCoordBuffer.position(0)
        GLES20.glEnableVertexAttribArray(h.texCoord)
        GLES20.glVertexAttribPointer(h.texCoord, 2, GLES20.GL_FLOAT, false, 0, texCoordBuffer)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(h.position)
        GLES20.glDisableVertexAttribArray(h.texCoord)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE4)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE3)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
    }

    private fun ensureGlowFbos(targetW: Int, targetH: Int): Boolean {
        val bw = (targetW / 4).coerceAtLeast(1)
        val bh = (targetH / 4).coerceAtLeast(1)
        if (glowFboA != 0 && glowFboB != 0 && glowWidth == bw && glowHeight == bh) {
            return true
        }
        releaseGlowFbos()

        val fbos = IntArray(2)
        val texs = IntArray(2)
        GLES20.glGenFramebuffers(2, fbos, 0)
        GLES20.glGenTextures(2, texs, 0)

        for (i in 0..1) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texs[i])
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                GLES20.GL_RGBA,
                bw,
                bh,
                0,
                GLES20.GL_RGBA,
                GLES20.GL_UNSIGNED_BYTE,
                null,
            )
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbos[i])
            GLES20.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER,
                GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D,
                texs[i],
                0,
            )
            if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) {
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
                GLES20.glDeleteFramebuffers(2, fbos, 0)
                GLES20.glDeleteTextures(2, texs, 0)
                return false
            }
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        glowFboA = fbos[0]
        glowTexA = texs[0]
        glowFboB = fbos[1]
        glowTexB = texs[1]
        glowWidth = bw
        glowHeight = bh
        lastGlowTimestampNanos = -1L
        return true
    }

    private fun renderGlowIfNeeded(
        oesTextureId: Int,
        transformMatrix: FloatArray,
        srcWidth: Int,
        srcHeight: Int,
        timestampNanos: Long,
    ): Int {
        if (!ensureGlowFbos(srcWidth, srcHeight)) {
            return oesPlaceholderLutTextureId
        }
        // Reuse blurred glow across VIDEO_CAPTURE and PREVIEW targets for the exact same frame.
        if (timestampNanos > 0L &&
            timestampNanos == lastGlowTimestampNanos &&
            srcWidth == lastGlowSrcWidth &&
            srcHeight == lastGlowSrcHeight
        ) {
            return glowTexA
        }

        // Pass 1: Extract bright bloom (RGB) + halation mask (A) at quarter-res into glowFboA.
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, glowFboA)
        GLES20.glViewport(0, 0, glowWidth, glowHeight)
        GLES20.glUseProgram(glowExtractProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        GLES20.glUniform1i(glowExtractSamplerHandle, 0)
        GLES20.glUniformMatrix4fv(glowExtractMatrixHandle, 1, false, transformMatrix, 0)

        vertexBuffer.position(0)
        GLES20.glEnableVertexAttribArray(glowExtractPosHandle)
        GLES20.glVertexAttribPointer(glowExtractPosHandle, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)
        texCoordBuffer.position(0)
        GLES20.glEnableVertexAttribArray(glowExtractTexHandle)
        GLES20.glVertexAttribPointer(glowExtractTexHandle, 2, GLES20.GL_FLOAT, false, 0, texCoordBuffer)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(glowExtractPosHandle)
        GLES20.glDisableVertexAttribArray(glowExtractTexHandle)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)

        val identity = FLOAT_IDENTITY_4X4
        // Pass 2: Horizontal 5-tap separable Gaussian blur (glowTexA -> glowFboB).
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, glowFboB)
        GLES20.glViewport(0, 0, glowWidth, glowHeight)
        GLES20.glUseProgram(blur1DProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glowTexA)
        GLES20.glUniform1i(blurSamplerHandle, 0)
        GLES20.glUniformMatrix4fv(blurMatrixHandle, 1, false, identity, 0)
        GLES20.glUniform2f(blurDirectionHandle, 1f / glowWidth.toFloat(), 0f)

        vertexBuffer.position(0)
        GLES20.glEnableVertexAttribArray(blurPosHandle)
        GLES20.glVertexAttribPointer(blurPosHandle, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)
        texCoordBuffer.position(0)
        GLES20.glEnableVertexAttribArray(blurTexHandle)
        GLES20.glVertexAttribPointer(blurTexHandle, 2, GLES20.GL_FLOAT, false, 0, texCoordBuffer)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        // Pass 3: Vertical 5-tap separable Gaussian blur (glowTexB -> glowFboA).
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, glowFboA)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glowTexB)
        GLES20.glUniform2f(blurDirectionHandle, 0f, 1f / glowHeight.toFloat())
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(blurPosHandle)
        GLES20.glDisableVertexAttribArray(blurTexHandle)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)

        lastGlowTimestampNanos = timestampNanos
        lastGlowSrcWidth = srcWidth
        lastGlowSrcHeight = srcHeight
        return glowTexA
    }

    private fun releaseGlowFbos() {
        if (glowFboA != 0 || glowFboB != 0) {
            GLES20.glDeleteFramebuffers(2, intArrayOf(glowFboA, glowFboB), 0)
            glowFboA = 0
            glowFboB = 0
        }
        if (glowTexA != 0 || glowTexB != 0) {
            GLES20.glDeleteTextures(2, intArrayOf(glowTexA, glowTexB), 0)
            glowTexA = 0
            glowTexB = 0
        }
        glowWidth = 0
        glowHeight = 0
        lastGlowTimestampNanos = -1L
    }

    override suspend fun processBitmap(
        source: Bitmap,
        preset: FilterPreset,
        parameters: FilterParameters,
    ): Bitmap {
        val lut = loadLut(preset.lutAssetPath)
        val lutIntensity = if (lut != null && preset.id != "original") {
            parameters.intensity.coerceIn(0f, 1f)
        } else {
            0f
        }
        return processBitmapWithLook(
            source = source,
            look = FilterLookResolver.resolve(preset, parameters),
            intensity = 1f,
            lut = lut,
            lutIntensity = lutIntensity,
            curveLutBytes = FilterLookResolver.buildCurveLutBytes(preset, parameters),
        )
    }

    suspend fun processBitmapWithLook(
        source: Bitmap,
        look: FilterLookProfile,
        intensity: Float,
        lut: CubeLut? = null,
        lutIntensity: Float = 0f,
        curveLutBytes: ByteArray? = null,
    ): Bitmap {
        val width = source.width
        val height = source.height
        val hasLut = lut != null && lutIntensity > 0.001f
        if (width <= 0 || height <= 0 || intensity <= 0.001f ||
            (!FilterLookResolver.hasVisualEffect(look) && !hasLut && curveLutBytes == null)
        ) {
            return source
        }
        offscreenSessionCreated = true
        return offscreenSession.renderBitmap(
            source = source,
            look = look,
            intensity = intensity,
            lut = lut,
            lutIntensity = lutIntensity,
            curveLutBytes = curveLutBytes,
        )
    }

    /** Releases offscreen photo-editing GPU buffers on UI closure or Android memory trim callbacks. */
    fun trimOffscreenMemory(aggressive: Boolean) {
        if (offscreenSessionCreated) {
            offscreenSession.requestTrimMemory(aggressive)
        }
    }

    /** Exposes persistent offscreen session diagnostics when initialized (for profiling/logging). */
    fun offscreenStats(): OffscreenGlStats? =
        if (offscreenSessionCreated) offscreenSession.stats() else null

    override fun release() {
        if (offscreenSessionCreated) {
            offscreenSession.release()
        }
        LutTextureAtlas.deleteTexture(oesLutTextureId)
        oesLutTextureId = 0
        oesUploadedLut = null
        CurveTextureLut.deleteTexture(oesCurveTextureId)
        oesCurveTextureId = 0
        oesUploadedCurveBytes = null
        LutTextureAtlas.deleteTexture(oesPlaceholderLutTextureId)
        oesPlaceholderLutTextureId = 0
        GrainTextureGenerator.deleteTexture(oesGrainTextureId)
        oesGrainTextureId = 0
        releaseGlowFbos()
        if (glowExtractProgram != 0) {
            GLES20.glDeleteProgram(glowExtractProgram)
            glowExtractProgram = 0
        }
        if (blur1DProgram != 0) {
            GLES20.glDeleteProgram(blur1DProgram)
            blur1DProgram = 0
        }
        if (oesProgram != 0) {
            GLES20.glDeleteProgram(oesProgram)
            oesProgram = 0
            oesHandles = null
        }
        if (oesPassthroughProgram != 0) {
            GLES20.glDeleteProgram(oesPassthroughProgram)
            oesPassthroughProgram = 0
        }
    }

    private data class FastOesHandles(
        val position: Int,
        val texCoord: Int,
        val texMatrix: Int,
        val texture: Int,
        val intensity: Int,
        val exposureMult: Int,
        val brightnessAdd: Int,
        val contrast: Int,
        val curveContrast: Int,
        val saturation: Int,
        val shadows: Int,
        val highlights: Int,
        val fadeScale: Int,
        val fadeOffset: Int,
        val wbOffset: Int,
        val monoMix: Int,
        val shadowTint: Int,
        val highlightTint: Int,
        val vignette: Int,
        val lightLeak: Int,
        val aspectScale: Int,
        val effectCropScale: Int,
        val lutTexture: Int,
        val lutSize: Int,
        val lutIntensity: Int,
        val lutDomainMin: Int,
        val lutDomainMax: Int,
        val grainTexture: Int,
        val grain: Int,
        val grainColor: Int,
        val grainScale: Int,
        val grainOffset: Int,
        val glowTexture: Int,
        val bloom: Int,
        val halation: Int,
        val halationTint: Int,
        val whites: Int,
        val blacks: Int,
        val vibrance: Int,
        val useGrading: Int,
        val gradeShadowTint: Int,
        val gradeMidTint: Int,
        val gradeHighTint: Int,
        val gradeLum: Int,
        val gradeBalance: Int,
        val gradeBlending: Int,
        val curveTexture: Int,
        val useCurveTexture: Int,
        val useHslMixer: Int,
        val hslShifts: Int,
    ) {
        companion object {
            fun resolve(program: Int): FastOesHandles = FastOesHandles(
                position = GLES20.glGetAttribLocation(program, "aPosition"),
                texCoord = GLES20.glGetAttribLocation(program, "aTexCoord"),
                texMatrix = GLES20.glGetUniformLocation(program, "uTexMatrix"),
                texture = GLES20.glGetUniformLocation(program, "uTexture"),
                intensity = GLES20.glGetUniformLocation(program, "uIntensity"),
                exposureMult = GLES20.glGetUniformLocation(program, "uExposureMult"),
                brightnessAdd = GLES20.glGetUniformLocation(program, "uBrightnessAdd"),
                contrast = GLES20.glGetUniformLocation(program, "uContrast"),
                curveContrast = GLES20.glGetUniformLocation(program, "uCurveContrast"),
                saturation = GLES20.glGetUniformLocation(program, "uSaturation"),
                shadows = GLES20.glGetUniformLocation(program, "uShadows"),
                highlights = GLES20.glGetUniformLocation(program, "uHighlights"),
                fadeScale = GLES20.glGetUniformLocation(program, "uFadeScale"),
                fadeOffset = GLES20.glGetUniformLocation(program, "uFadeOffset"),
                wbOffset = GLES20.glGetUniformLocation(program, "uWbOffset"),
                monoMix = GLES20.glGetUniformLocation(program, "uMonoMix"),
                shadowTint = GLES20.glGetUniformLocation(program, "uShadowTint"),
                highlightTint = GLES20.glGetUniformLocation(program, "uHighlightTint"),
                vignette = GLES20.glGetUniformLocation(program, "uVignette"),
                lightLeak = GLES20.glGetUniformLocation(program, "uLightLeak"),
                aspectScale = GLES20.glGetUniformLocation(program, "uAspectScale"),
                effectCropScale = GLES20.glGetUniformLocation(program, "uEffectCropScale"),
                lutTexture = GLES20.glGetUniformLocation(program, "uLutTexture"),
                lutSize = GLES20.glGetUniformLocation(program, "uLutSize"),
                lutIntensity = GLES20.glGetUniformLocation(program, "uLutIntensity"),
                lutDomainMin = GLES20.glGetUniformLocation(program, "uLutDomainMin"),
                lutDomainMax = GLES20.glGetUniformLocation(program, "uLutDomainMax"),
                grainTexture = GLES20.glGetUniformLocation(program, "uGrainTexture"),
                grain = GLES20.glGetUniformLocation(program, "uGrain"),
                grainColor = GLES20.glGetUniformLocation(program, "uGrainColor"),
                grainScale = GLES20.glGetUniformLocation(program, "uGrainScale"),
                grainOffset = GLES20.glGetUniformLocation(program, "uGrainOffset"),
                glowTexture = GLES20.glGetUniformLocation(program, "uGlowTexture"),
                bloom = GLES20.glGetUniformLocation(program, "uBloom"),
                halation = GLES20.glGetUniformLocation(program, "uHalation"),
                halationTint = GLES20.glGetUniformLocation(program, "uHalationTint"),
                whites = GLES20.glGetUniformLocation(program, "uWhites"),
                blacks = GLES20.glGetUniformLocation(program, "uBlacks"),
                vibrance = GLES20.glGetUniformLocation(program, "uVibrance"),
                useGrading = GLES20.glGetUniformLocation(program, "uUseGrading"),
                gradeShadowTint = GLES20.glGetUniformLocation(program, "uGradeShadowTint"),
                gradeMidTint = GLES20.glGetUniformLocation(program, "uGradeMidTint"),
                gradeHighTint = GLES20.glGetUniformLocation(program, "uGradeHighTint"),
                gradeLum = GLES20.glGetUniformLocation(program, "uGradeLum"),
                gradeBalance = GLES20.glGetUniformLocation(program, "uGradeBalance"),
                gradeBlending = GLES20.glGetUniformLocation(program, "uGradeBlending"),
                curveTexture = GLES20.glGetUniformLocation(program, "uCurveTexture"),
                useCurveTexture = GLES20.glGetUniformLocation(program, "uUseCurveTexture"),
                useHslMixer = GLES20.glGetUniformLocation(program, "uUseHslMixer"),
                hslShifts = GLES20.glGetUniformLocation(program, "uHslShifts"),
            )
        }
    }

    private companion object {
        const val VIDEO_GRAIN_ATTENUATION = 0.45f
        const val GRAIN_TILES_PER_SHORT_EDGE = 3.2f
        const val GRAIN_GATE_FRAME_NS = 41_666_667L // ~24 fps organic film-gate jitter

        val QUAD_COORDS = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
        val TEX_COORDS = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)
        val FLOAT_IDENTITY_4X4 = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )

        fun hashUnitFloat(seed: Int): Float {
            var x = seed
            x = x xor (x ushr 16)
            x *= 0x7FEB352D
            x = x xor (x ushr 15)
            x *= 0x846CA68B.toInt()
            x = x xor (x ushr 16)
            return ((x.toLong() and 0x7FFFFFFFL).toFloat() / 0x80000000L.toFloat())
        }

        fun createFloatBuffer(values: FloatArray): FloatBuffer =
            ByteBuffer.allocateDirect(values.size * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .apply {
                    put(values)
                    position(0)
                }
    }
}
