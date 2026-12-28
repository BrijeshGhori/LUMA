package com.luma.camera.core.graphics

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import com.luma.camera.domain.model.FilterLookProfile
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class OffscreenGlState {
    COLD,
    READY,
    TRIMMED,
    RELEASED,
}

data class OffscreenGlStats(
    val state: OffscreenGlState,
    val contextCreations: Int,
    val programCompiles: Int,
    val rendersCompleted: Int,
    val fboAllocations: Int,
    val trimCount: Int,
    val releaseCount: Int,
    val contextRecoveries: Int,
    val lastRenderDurationMs: Long,
)

/**
 * Pure-Kotlin lifecycle & instrumentation tracker for [OffscreenGlSession].
 * Kept Android-free so state transitions, reuse counts, trim, release, and recreation
 * are directly testable via JVM unit tests.
 */
internal class OffscreenGlSessionLifecycle {
    var state: OffscreenGlState = OffscreenGlState.COLD
        private set
    var contextCreations: Int = 0
        private set
    var programCompiles: Int = 0
        private set
    var rendersCompleted: Int = 0
        private set
    var fboAllocations: Int = 0
        private set
    var trimCount: Int = 0
        private set
    var releaseCount: Int = 0
        private set
    var contextRecoveries: Int = 0
        private set
    var lastRenderDurationMs: Long = 0L
        private set

    /** Returns true if a new EGL context must be created before rendering. */
    fun prepareForRender(): Boolean {
        val needsNewContext = state != OffscreenGlState.READY && state != OffscreenGlState.TRIMMED
        if (needsNewContext) {
            state = OffscreenGlState.READY
            contextCreations += 1
            programCompiles += 1
        } else if (state == OffscreenGlState.TRIMMED) {
            state = OffscreenGlState.READY
        }
        return needsNewContext
    }

    fun recordFboAllocation() {
        fboAllocations += 1
    }

    fun recordRenderCompleted(durationMs: Long) {
        rendersCompleted += 1
        lastRenderDurationMs = durationMs.coerceAtLeast(0L)
    }

    fun recordContextRecovery() {
        contextRecoveries += 1
        state = OffscreenGlState.COLD
    }

    fun recordTrim(aggressive: Boolean) {
        trimCount += 1
        state = when {
            state == OffscreenGlState.COLD || state == OffscreenGlState.RELEASED -> state
            aggressive -> OffscreenGlState.RELEASED
            else -> OffscreenGlState.TRIMMED
        }
    }

    fun recordRelease() {
        if (state != OffscreenGlState.COLD && state != OffscreenGlState.RELEASED) {
            releaseCount += 1
        }
        state = OffscreenGlState.RELEASED
    }

    fun snapshot(): OffscreenGlStats = OffscreenGlStats(
        state = state,
        contextCreations = contextCreations,
        programCompiles = programCompiles,
        rendersCompleted = rendersCompleted,
        fboAllocations = fboAllocations,
        trimCount = trimCount,
        releaseCount = releaseCount,
        contextRecoveries = contextRecoveries,
        lastRenderDurationMs = lastRenderDurationMs,
    )
}

/**
 * Reusable, thread-safe persistent OpenGL ES 2.0 session for still-image processing
 * (photo editor preview, thumbnails, capture post-grading, and full-res export).
 *
 * Design guarantees:
 * - Single dedicated `HandlerThread` owns the EGL14 context (lazy-started on first use).
 * - All render, trim, and release operations are serialized via a coroutine [Mutex],
 *   preventing concurrent callers from corrupting shared GL state or racing with teardown.
 * - Caches compiled shaders (`FRAGMENT_SHADER_2D`, glow extract, 1D Gaussian blur),
 *   the `256×256` tileable grain texture, placeholder LUT, and active `.cube` LUT atlas.
 * - Renders to reusable FBOs (no per-render pbuffer allocation) and auto-trims large buffers
 *   after high-resolution exports (> 2048 px).
 * - Automatically retries once with a fresh EGL context on context loss before throwing so
 *   [ImageProcessingPipeline] can still fall back cleanly to [CpuFilterFallback].
 */
class OffscreenGlSession {
    private val mutex = Mutex()
    private val lifecycle = OffscreenGlSessionLifecycle()

    // Dedicated GL thread created lazily so camera-only engine instances incur zero overhead.
    private var glThread: HandlerThread? = null
    private var glHandler: Handler? = null

    // EGL / GL state — strictly owned and mutated on [glThread].
    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var placeholderSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var maxTextureSize: Int = 0

    // Cached shader programs & handles
    private var mainProgram: Int = 0
    private var mainHandles: Full2DHandles? = null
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

    // Cached textures
    private var grainTextureId: Int = 0
    private var placeholderLutTextureId: Int = 0
    private var lutTextureId: Int = 0
    private var uploadedLut: CubeLut? = null
    private var curveTextureId: Int = 0
    private var uploadedCurveBytes: ByteArray? = null

    // Reusable working textures / FBOs (dropped on trimMemory(false) and after large exports)
    private var srcTextureId: Int = 0
    private var outFbo: Int = 0
    private var outTextureId: Int = 0
    private var outWidth: Int = 0
    private var outHeight: Int = 0

    private var glowFboA: Int = 0
    private var glowTexA: Int = 0
    private var glowFboB: Int = 0
    private var glowTexB: Int = 0
    private var glowWidth: Int = 0
    private var glowHeight: Int = 0

    private val vertexBuffer: FloatBuffer = createFloatBuffer(QUAD_COORDS)
    private val texCoordBuffer: FloatBuffer = createFloatBuffer(TEX_COORDS)
    private val identityMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }

    fun stats(): OffscreenGlStats = lifecycle.snapshot()

    suspend fun renderBitmap(
        source: Bitmap,
        look: FilterLookProfile,
        intensity: Float,
        lut: CubeLut? = null,
        lutIntensity: Float = 0f,
        timeSeed: Float = DEFAULT_TIME_SEED,
        curveLutBytes: ByteArray? = null,
    ): Bitmap = mutex.withLock {
        val width = source.width
        val height = source.height
        val handler = ensureGlThread()

        try {
            dispatchOnGl(handler) {
                renderOnGlThread(source, width, height, look, intensity, lut, lutIntensity, timeSeed, curveLutBytes)
            }
        } catch (firstError: Throwable) {
            if (firstError is OutOfMemoryError || firstError is IllegalArgumentException) {
                throw firstError
            }
            val msg = firstError.message.orEmpty()
            val recoverable = msg.contains("context", ignoreCase = true) ||
                msg.contains("EGL", ignoreCase = true) ||
                msg.contains("0x300e", ignoreCase = true) // EGL_CONTEXT_LOST
            if (!recoverable) {
                throw firstError
            }
            Log.w(TAG, "EGL failure ($msg); recreating persistent OffscreenGlSession once.")
            lifecycle.recordContextRecovery()
            dispatchOnGl(handler) {
                destroyGlContextInternal()
                renderOnGlThread(source, width, height, look, intensity, lut, lutIntensity, timeSeed, curveLutBytes)
            }
        }
    }

    /**
     * Releases GPU working memory in response to UI closure or Android `onTrimMemory`.
     * - `aggressive = false`: frees FBOs & source/output textures, keeps compiled shaders & grain warm.
     * - `aggressive = true`: destroys the entire EGL context and shuts down the GL thread.
     */
    suspend fun trimMemory(aggressive: Boolean) {
        if (!mutex.tryLock()) return
        try {
            val handler = glHandler ?: run {
                lifecycle.recordTrim(aggressive)
                return
            }
            dispatchOnGl(handler) {
                if (aggressive) {
                    destroyGlContextInternal()
                } else {
                    releaseWorkingBuffersInternal()
                }
            }
            lifecycle.recordTrim(aggressive)
            if (aggressive) {
                quitGlThreadInternal()
            }
            Log.d(TAG, "trimMemory(aggressive=$aggressive) state=${lifecycle.state}")
        } finally {
            mutex.unlock()
        }
    }

    /** Non-suspending best-effort trim for `Application.onTrimMemory` / `ViewModel.onCleared`. */
    fun requestTrimMemory(aggressive: Boolean) {
        if (!mutex.tryLock()) return
        try {
            val handler = glHandler
            if (handler == null) {
                lifecycle.recordTrim(aggressive)
                return
            }
            lifecycle.recordTrim(aggressive)
            handler.post {
                if (aggressive) {
                    destroyGlContextInternal()
                    quitGlThreadInternal()
                } else {
                    releaseWorkingBuffersInternal()
                }
            }
        } finally {
            mutex.unlock()
        }
    }

    /** Permanently releases EGL resources and stops the GL thread (recreated lazily if used again). */
    fun release() {
        val handler = glHandler
        if (handler != null) {
            handler.post {
                destroyGlContextInternal()
                quitGlThreadInternal()
            }
        }
        lifecycle.recordRelease()
    }

    private fun ensureGlThread(): Handler {
        val existingThread = glThread
        val existingHandler = glHandler
        if (existingThread != null && existingThread.isAlive && existingHandler != null) {
            return existingHandler
        }
        val thread = HandlerThread("LUMA-Offscreen-GL").apply { start() }
        val handler = Handler(thread.looper)
        glThread = thread
        glHandler = handler
        return handler
    }

    private fun quitGlThreadInternal() {
        val thread = glThread
        glThread = null
        glHandler = null
        thread?.quitSafely()
    }

    private suspend fun <T> dispatchOnGl(handler: Handler, block: () -> T): T =
        suspendCancellableCoroutine { cont ->
            val posted = handler.post {
                if (!cont.isActive) return@post
                try {
                    cont.resume(block())
                } catch (t: Throwable) {
                    cont.resumeWithException(t)
                }
            }
            if (!posted && cont.isActive) {
                cont.resumeWithException(IllegalStateException("Offscreen GL thread unavailable."))
            }
        }

    private fun renderOnGlThread(
        source: Bitmap,
        width: Int,
        height: Int,
        look: FilterLookProfile,
        intensity: Float,
        lut: CubeLut?,
        lutIntensity: Float,
        timeSeed: Float,
        curveLutBytes: ByteArray?,
    ): Bitmap {
        val startMs = SystemClock.elapsedRealtime()
        val createdContext = ensureGlContextInitialized()

        if (maxTextureSize > 0 && (width > maxTextureSize || height > maxTextureSize)) {
            throw IllegalArgumentException(
                "Image ${width}x${height} exceeds GL_MAX_TEXTURE_SIZE ($maxTextureSize).",
            )
        }

        // Drain stale error flags before executing this render.
        while (GLES20.glGetError() != GLES20.GL_NO_ERROR) { /* drain */ }

        ensureSourceTexture(source)
        checkGlError("uploadSource")

        val hasLut = lut != null && lutIntensity > 0.001f
        val boundLutTex = ensureLutTexture(if (hasLut) lut else null)
        checkGlError("uploadLut")

        val needsGlow = look.bloom > 0.001f || look.halation > 0.001f
        val boundGlowTex = if (needsGlow) {
            renderQuarterResGlow(srcTextureId, width, height)
        } else {
            placeholderLutTextureId
        }
        val useGlowTexture = needsGlow && boundGlowTex != placeholderLutTextureId

        ensureOutputFbo(width, height)
        checkGlError("ensureOutputFbo")

        val h = mainHandles ?: error("2D shader handles not initialized.")
        val safeW = width.coerceAtLeast(1).toFloat()
        val safeH = height.coerceAtLeast(1).toFloat()
        val shortEdge = minOf(safeW, safeH).coerceAtLeast(1f)
        val grainTiles = GRAIN_TILES_PER_SHORT_EDGE / look.grainSize.coerceIn(0.5f, 2.5f)
        val grainScaleX = (safeW / shortEdge) * grainTiles
        val grainScaleY = (safeH / shortEdge) * grainTiles
        val useGrainTexture = grainTextureId != 0
        val useCurve = curveLutBytes != null
        val boundCurveTex = ensureCurveTexture(curveLutBytes)
        val useGrading = !look.colorGrading.isNeutral()
        val useHsl = !look.hslMixer.isNeutral()
        val halTint = ProColorMath.halationTintRgb(look.halationWarmth)

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, outFbo)
        GLES20.glViewport(0, 0, width, height)
        GLES20.glUseProgram(mainProgram)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE4)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, boundCurveTex)
        GLES20.glUniform1i(h.curveTexture, 4)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE3)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, boundGlowTex)
        GLES20.glUniform1i(h.glowTexture, 3)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, if (useGrainTexture) grainTextureId else placeholderLutTextureId)
        GLES20.glUniform1i(h.grainTexture, 2)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, boundLutTex)
        GLES20.glUniform1i(h.lutTexture, 1)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, srcTextureId)
        GLES20.glUniform1i(h.texture, 0)

        GLES20.glUniformMatrix4fv(h.texMatrix, 1, false, identityMatrix, 0)
        GLES20.glUniform1f(h.intensity, intensity)
        GLES20.glUniform1f(h.exposure, look.exposure)
        GLES20.glUniform1f(h.brightness, look.brightness)
        GLES20.glUniform1f(h.contrast, look.contrast)
        GLES20.glUniform1f(h.saturation, look.saturation)
        GLES20.glUniform1f(h.highlights, look.highlights)
        GLES20.glUniform1f(h.shadows, look.shadows)
        GLES20.glUniform1f(h.fade, look.fade)
        GLES20.glUniform1f(h.curveContrast, look.curveContrast)
        GLES20.glUniform1f(h.sharpness, look.sharpness)
        GLES20.glUniform1f(h.temperature, look.temperature)
        GLES20.glUniform1f(h.tint, look.tint)
        GLES20.glUniform1f(h.monoMix, look.monoMix)
        GLES20.glUniform3f(h.shadowTint, look.shadowTintR, look.shadowTintG, look.shadowTintB)
        GLES20.glUniform3f(h.highlightTint, look.highlightTintR, look.highlightTintG, look.highlightTintB)
        GLES20.glUniform1f(h.grain, look.grain)
        GLES20.glUniform1f(h.grainColor, look.grainColor)
        GLES20.glUniform2f(h.grainScale, grainScaleX, grainScaleY)
        GLES20.glUniform1f(h.useGrainTexture, if (useGrainTexture) 1f else 0f)
        GLES20.glUniform1f(h.vignette, look.vignette)
        GLES20.glUniform1f(h.bloom, look.bloom)
        GLES20.glUniform1f(h.halation, look.halation)
        GLES20.glUniform3f(h.halationTint, halTint.first, halTint.second, halTint.third)
        GLES20.glUniform1f(h.whites, look.whites)
        GLES20.glUniform1f(h.blacks, look.blacks)
        GLES20.glUniform1f(h.vibrance, look.vibrance)
        GLES20.glUniform1f(h.useGrading, if (useGrading) 1f else 0f)
        if (useGrading) {
            val gs = look.colorGrading.shadows.toRgbOffset()
            val gm = look.colorGrading.midtones.toRgbOffset()
            val gh = look.colorGrading.highlights.toRgbOffset()
            GLES20.glUniform3f(h.gradeShadowTint, gs.first, gs.second, gs.third)
            GLES20.glUniform3f(h.gradeMidTint, gm.first, gm.second, gm.third)
            GLES20.glUniform3f(h.gradeHighTint, gh.first, gh.second, gh.third)
            GLES20.glUniform3f(
                h.gradeLum,
                look.colorGrading.shadows.luminance,
                look.colorGrading.midtones.luminance,
                look.colorGrading.highlights.luminance,
            )
            GLES20.glUniform1f(h.gradeBalance, look.colorGrading.balance)
            GLES20.glUniform1f(h.gradeBlending, look.colorGrading.blending)
        }
        GLES20.glUniform1f(h.useCurveTexture, if (useCurve) 1f else 0f)
        GLES20.glUniform1f(h.useHslMixer, if (useHsl) 1f else 0f)
        if (useHsl) {
            val packed = look.hslMixer.toPackedFloatArray()
            GLES20.glUniform3fv(h.hslShifts, 8, packed, 0)
        }
        GLES20.glUniform1f(h.useGlowTexture, if (useGlowTexture) 1f else 0f)
        GLES20.glUniform1f(h.chromatic, look.chromaticAberration)
        GLES20.glUniform1f(h.lightLeak, look.lightLeak)
        GLES20.glUniform1f(h.dust, look.dust)
        GLES20.glUniform1f(h.scratches, look.scratches)
        GLES20.glUniform1f(h.lensDistortion, look.lensDistortion)
        GLES20.glUniform1f(h.scanline, look.scanline)
        GLES20.glUniform1f(h.timeSeed, timeSeed)
        GLES20.glUniform2f(h.texelSize, 1f / safeW, 1f / safeH)
        GLES20.glUniform2f(h.imageSize, safeW, safeH)
        GLES20.glUniform1f(h.lutSize, (lut?.size ?: 2).toFloat())
        GLES20.glUniform1f(h.lutIntensity, if (hasLut) lutIntensity else 0f)
        GLES20.glUniform3f(
            h.lutDomainMin,
            lut?.domainMin?.get(0) ?: 0f,
            lut?.domainMin?.get(1) ?: 0f,
            lut?.domainMin?.get(2) ?: 0f,
        )
        GLES20.glUniform3f(
            h.lutDomainMax,
            lut?.domainMax?.get(0) ?: 1f,
            lut?.domainMax?.get(1) ?: 1f,
            lut?.domainMax?.get(2) ?: 1f,
        )

        drawQuad(h.position, h.texCoord)
        checkGlError("drawMain2D")

        val readBuffer = ByteBuffer.allocateDirect(width * height * 4)
            .order(ByteOrder.nativeOrder())
        GLES20.glFinish()
        GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, readBuffer)
        checkGlError("glReadPixels")
        readBuffer.rewind()

        // Unbind working textures cleanly.
        GLES20.glActiveTexture(GLES20.GL_TEXTURE4)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE3)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)

        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        output.copyPixelsFromBuffer(readBuffer)

        // Do not pin huge VRAM buffers after full-resolution exports (> 2048 px).
        if (maxOf(width, height) > LARGE_SURFACE_THRESHOLD_PX) {
            releaseWorkingBuffersInternal()
        }

        val elapsedMs = SystemClock.elapsedRealtime() - startMs
        lifecycle.recordRenderCompleted(elapsedMs)
        Log.d(
            TAG,
            "render ${width}x${height} ${elapsedMs}ms createdCtx=$createdContext glow=$useGlowTexture grain=$useGrainTexture totalRenders=${lifecycle.rendersCompleted}",
        )
        return output
    }

    private fun ensureGlContextInitialized(): Boolean {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY && eglContext != EGL14.EGL_NO_CONTEXT) {
            if (!EGL14.eglMakeCurrent(eglDisplay, placeholderSurface, placeholderSurface, eglContext)) {
                val err = EGL14.eglGetError()
                throw IllegalStateException("EGL context lost (eglMakeCurrent 0x${Integer.toHexString(err)}).")
            }
            lifecycle.prepareForRender()
            return false
        }

        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(display != EGL14.EGL_NO_DISPLAY) { "Unable to acquire EGL display." }
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "Unable to initialize EGL14." }

        val configAttribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        check(EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0)) {
            "Unable to choose EGL pbuffer config."
        }
        val config = configs[0] ?: error("No EGL config found.")
        val context = EGL14.eglCreateContext(
            display,
            config,
            EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE),
            0,
        )
        check(context != EGL14.EGL_NO_CONTEXT) { "Unable to create EGL context." }

        // Tiny 1x1 placeholder surface; all real rendering targets reusable FBO textures.
        val surface = EGL14.eglCreatePbufferSurface(
            display,
            config,
            intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE),
            0,
        )
        check(surface != EGL14.EGL_NO_SURFACE) { "Unable to create 1x1 EGL placeholder surface." }
        check(EGL14.eglMakeCurrent(display, surface, surface, context)) {
            "Unable to make EGL placeholder current."
        }

        eglDisplay = display
        eglContext = context
        placeholderSurface = surface

        val maxTex = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maxTex, 0)
        maxTextureSize = maxTex[0]

        mainProgram = GlShaderPrograms.compileProgram(
            GlShaderPrograms.VERTEX_SHADER,
            GlShaderPrograms.FRAGMENT_SHADER_2D,
        )
        mainHandles = Full2DHandles.resolve(mainProgram)

        glowExtractProgram = GlShaderPrograms.compileProgram(
            GlShaderPrograms.VERTEX_SHADER,
            GlShaderPrograms.FRAGMENT_SHADER_2D_GLOW_EXTRACT,
        )
        glowExtractPosHandle = GLES20.glGetAttribLocation(glowExtractProgram, "aPosition")
        glowExtractTexHandle = GLES20.glGetAttribLocation(glowExtractProgram, "aTexCoord")
        glowExtractMatrixHandle = GLES20.glGetUniformLocation(glowExtractProgram, "uTexMatrix")
        glowExtractSamplerHandle = GLES20.glGetUniformLocation(glowExtractProgram, "uTexture")

        blur1DProgram = GlShaderPrograms.compileProgram(
            GlShaderPrograms.VERTEX_SHADER,
            GlShaderPrograms.FRAGMENT_SHADER_BLUR_1D,
        )
        blurPosHandle = GLES20.glGetAttribLocation(blur1DProgram, "aPosition")
        blurTexHandle = GLES20.glGetAttribLocation(blur1DProgram, "aTexCoord")
        blurMatrixHandle = GLES20.glGetUniformLocation(blur1DProgram, "uTexMatrix")
        blurSamplerHandle = GLES20.glGetUniformLocation(blur1DProgram, "uTexture")
        blurDirectionHandle = GLES20.glGetUniformLocation(blur1DProgram, "uDirection")

        placeholderLutTextureId = LutTextureAtlas.createPlaceholderTexture()
        grainTextureId = GrainTextureGenerator.uploadGrainTexture()

        lifecycle.prepareForRender()
        Log.d(TAG, "Created persistent EGL context (maxTex=$maxTextureSize)")
        return true
    }

    private fun ensureSourceTexture(source: Bitmap) {
        if (srcTextureId == 0) {
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            srcTextureId = ids[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, srcTextureId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        } else {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, srcTextureId)
        }
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, source, 0)
    }

    private fun ensureLutTexture(lut: CubeLut?): Int {
        if (lut !== uploadedLut) {
            LutTextureAtlas.deleteTexture(lutTextureId)
            lutTextureId = 0
            uploadedLut = lut
            if (lut != null) {
                lutTextureId = LutTextureAtlas.uploadAtlas(lut)
            }
        }
        return if (lut != null && lutTextureId != 0) lutTextureId else placeholderLutTextureId
    }

    private fun ensureCurveTexture(curveBytes: ByteArray?): Int {
        if (curveBytes == null) return placeholderLutTextureId
        val prev = uploadedCurveBytes
        if (curveTextureId == 0) {
            curveTextureId = CurveTextureLut.uploadCurveLut(curveBytes)
            uploadedCurveBytes = curveBytes.copyOf()
        } else if (prev == null || !prev.contentEquals(curveBytes)) {
            CurveTextureLut.updateCurveLut(curveTextureId, curveBytes)
            uploadedCurveBytes = curveBytes.copyOf()
        }
        return if (curveTextureId != 0) curveTextureId else placeholderLutTextureId
    }

    private fun ensureOutputFbo(width: Int, height: Int) {
        if (outFbo != 0 && outTextureId != 0 && outWidth == width && outHeight == height) return
        releaseOutputFbo()

        val fbos = IntArray(1)
        val texs = IntArray(1)
        GLES20.glGenFramebuffers(1, fbos, 0)
        GLES20.glGenTextures(1, texs, 0)

        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texs[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            GLES20.GL_RGBA,
            width,
            height,
            0,
            GLES20.GL_RGBA,
            GLES20.GL_UNSIGNED_BYTE,
            null,
        )
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbos[0])
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER,
            GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_2D,
            texs[0],
            0,
        )
        val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
        if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            GLES20.glDeleteFramebuffers(1, fbos, 0)
            GLES20.glDeleteTextures(1, texs, 0)
            throw IllegalStateException("Output FBO incomplete (0x${Integer.toHexString(status)}) for ${width}x${height}.")
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        outFbo = fbos[0]
        outTextureId = texs[0]
        outWidth = width
        outHeight = height
        lifecycle.recordFboAllocation()
    }

    private fun ensureGlowFbos(srcW: Int, srcH: Int): Boolean {
        val bw = (srcW / 4).coerceAtLeast(1)
        val bh = (srcH / 4).coerceAtLeast(1)
        if (glowFboA != 0 && glowFboB != 0 && glowWidth == bw && glowHeight == bh) return true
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
        lifecycle.recordFboAllocation()
        return true
    }

    private fun renderQuarterResGlow(sourceTexId: Int, srcWidth: Int, srcHeight: Int): Int {
        if (glowExtractProgram == 0 || blur1DProgram == 0 || !ensureGlowFbos(srcWidth, srcHeight)) {
            return placeholderLutTextureId
        }

        // Pass 1: Extract bright bloom (RGB) + halation mask (A) at quarter-res.
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, glowFboA)
        GLES20.glViewport(0, 0, glowWidth, glowHeight)
        GLES20.glUseProgram(glowExtractProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, sourceTexId)
        GLES20.glUniform1i(glowExtractSamplerHandle, 0)
        GLES20.glUniformMatrix4fv(glowExtractMatrixHandle, 1, false, identityMatrix, 0)
        drawQuad(glowExtractPosHandle, glowExtractTexHandle)

        // Pass 2: Horizontal separable 5-tap Gaussian blur (glowTexA -> glowFboB).
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, glowFboB)
        GLES20.glViewport(0, 0, glowWidth, glowHeight)
        GLES20.glUseProgram(blur1DProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glowTexA)
        GLES20.glUniform1i(blurSamplerHandle, 0)
        GLES20.glUniformMatrix4fv(blurMatrixHandle, 1, false, identityMatrix, 0)
        GLES20.glUniform2f(blurDirectionHandle, 1f / glowWidth.toFloat(), 0f)
        drawQuad(blurPosHandle, blurTexHandle)

        // Pass 3: Vertical separable 5-tap Gaussian blur (glowTexB -> glowFboA).
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, glowFboA)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glowTexB)
        GLES20.glUniform2f(blurDirectionHandle, 0f, 1f / glowHeight.toFloat())
        drawQuad(blurPosHandle, blurTexHandle)

        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        return glowTexA
    }

    private fun drawQuad(posHandle: Int, texHandle: Int) {
        vertexBuffer.position(0)
        GLES20.glEnableVertexAttribArray(posHandle)
        GLES20.glVertexAttribPointer(posHandle, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)

        texCoordBuffer.position(0)
        GLES20.glEnableVertexAttribArray(texHandle)
        GLES20.glVertexAttribPointer(texHandle, 2, GLES20.GL_FLOAT, false, 0, texCoordBuffer)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(posHandle)
        GLES20.glDisableVertexAttribArray(texHandle)
    }

    private fun releaseOutputFbo() {
        if (outFbo != 0) {
            GLES20.glDeleteFramebuffers(1, intArrayOf(outFbo), 0)
            outFbo = 0
        }
        if (outTextureId != 0) {
            GLES20.glDeleteTextures(1, intArrayOf(outTextureId), 0)
            outTextureId = 0
        }
        outWidth = 0
        outHeight = 0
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
    }

    private fun releaseWorkingBuffersInternal() {
        if (eglDisplay == EGL14.EGL_NO_DISPLAY || eglContext == EGL14.EGL_NO_CONTEXT) return
        if (!EGL14.eglMakeCurrent(eglDisplay, placeholderSurface, placeholderSurface, eglContext)) return
        if (srcTextureId != 0) {
            GLES20.glDeleteTextures(1, intArrayOf(srcTextureId), 0)
            srcTextureId = 0
        }
        releaseOutputFbo()
        releaseGlowFbos()
    }

    private fun destroyGlContextInternal() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY && eglContext != EGL14.EGL_NO_CONTEXT) {
            EGL14.eglMakeCurrent(eglDisplay, placeholderSurface, placeholderSurface, eglContext)
            if (srcTextureId != 0) {
                GLES20.glDeleteTextures(1, intArrayOf(srcTextureId), 0)
                srcTextureId = 0
            }
            releaseOutputFbo()
            releaseGlowFbos()
            LutTextureAtlas.deleteTexture(lutTextureId)
            lutTextureId = 0
            uploadedLut = null
            CurveTextureLut.deleteTexture(curveTextureId)
            curveTextureId = 0
            uploadedCurveBytes = null
            LutTextureAtlas.deleteTexture(placeholderLutTextureId)
            placeholderLutTextureId = 0
            GrainTextureGenerator.deleteTexture(grainTextureId)
            grainTextureId = 0
            if (mainProgram != 0) {
                GLES20.glDeleteProgram(mainProgram)
                mainProgram = 0
                mainHandles = null
            }
            if (glowExtractProgram != 0) {
                GLES20.glDeleteProgram(glowExtractProgram)
                glowExtractProgram = 0
            }
            if (blur1DProgram != 0) {
                GLES20.glDeleteProgram(blur1DProgram)
                blur1DProgram = 0
            }
        }
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (placeholderSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(eglDisplay, placeholderSurface)
                placeholderSurface = EGL14.EGL_NO_SURFACE
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(eglDisplay, eglContext)
                eglContext = EGL14.EGL_NO_CONTEXT
            }
            EGL14.eglReleaseThread()
            EGL14.eglTerminate(eglDisplay)
            eglDisplay = EGL14.EGL_NO_DISPLAY
        }
        maxTextureSize = 0
    }

    private fun checkGlError(stage: String) {
        val error = GLES20.glGetError()
        if (error != GLES20.GL_NO_ERROR) {
            throw IllegalStateException("OpenGL error 0x${Integer.toHexString(error)} at $stage.")
        }
    }

    private data class Full2DHandles(
        val position: Int,
        val texCoord: Int,
        val texMatrix: Int,
        val texture: Int,
        val intensity: Int,
        val exposure: Int,
        val brightness: Int,
        val contrast: Int,
        val saturation: Int,
        val highlights: Int,
        val shadows: Int,
        val fade: Int,
        val curveContrast: Int,
        val sharpness: Int,
        val temperature: Int,
        val tint: Int,
        val monoMix: Int,
        val shadowTint: Int,
        val highlightTint: Int,
        val grain: Int,
        val grainColor: Int,
        val grainTexture: Int,
        val grainScale: Int,
        val useGrainTexture: Int,
        val vignette: Int,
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
        val glowTexture: Int,
        val useGlowTexture: Int,
        val chromatic: Int,
        val lightLeak: Int,
        val dust: Int,
        val scratches: Int,
        val lensDistortion: Int,
        val scanline: Int,
        val timeSeed: Int,
        val texelSize: Int,
        val imageSize: Int,
        val lutTexture: Int,
        val lutSize: Int,
        val lutIntensity: Int,
        val lutDomainMin: Int,
        val lutDomainMax: Int,
    ) {
        companion object {
            fun resolve(program: Int): Full2DHandles = Full2DHandles(
                position = GLES20.glGetAttribLocation(program, "aPosition"),
                texCoord = GLES20.glGetAttribLocation(program, "aTexCoord"),
                texMatrix = GLES20.glGetUniformLocation(program, "uTexMatrix"),
                texture = GLES20.glGetUniformLocation(program, "uTexture"),
                intensity = GLES20.glGetUniformLocation(program, "uIntensity"),
                exposure = GLES20.glGetUniformLocation(program, "uExposure"),
                brightness = GLES20.glGetUniformLocation(program, "uBrightness"),
                contrast = GLES20.glGetUniformLocation(program, "uContrast"),
                saturation = GLES20.glGetUniformLocation(program, "uSaturation"),
                highlights = GLES20.glGetUniformLocation(program, "uHighlights"),
                shadows = GLES20.glGetUniformLocation(program, "uShadows"),
                fade = GLES20.glGetUniformLocation(program, "uFade"),
                curveContrast = GLES20.glGetUniformLocation(program, "uCurveContrast"),
                sharpness = GLES20.glGetUniformLocation(program, "uSharpness"),
                temperature = GLES20.glGetUniformLocation(program, "uTemperature"),
                tint = GLES20.glGetUniformLocation(program, "uTint"),
                monoMix = GLES20.glGetUniformLocation(program, "uMonoMix"),
                shadowTint = GLES20.glGetUniformLocation(program, "uShadowTint"),
                highlightTint = GLES20.glGetUniformLocation(program, "uHighlightTint"),
                grain = GLES20.glGetUniformLocation(program, "uGrain"),
                grainColor = GLES20.glGetUniformLocation(program, "uGrainColor"),
                grainTexture = GLES20.glGetUniformLocation(program, "uGrainTexture"),
                grainScale = GLES20.glGetUniformLocation(program, "uGrainScale"),
                useGrainTexture = GLES20.glGetUniformLocation(program, "uUseGrainTexture"),
                vignette = GLES20.glGetUniformLocation(program, "uVignette"),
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
                glowTexture = GLES20.glGetUniformLocation(program, "uGlowTexture"),
                useGlowTexture = GLES20.glGetUniformLocation(program, "uUseGlowTexture"),
                chromatic = GLES20.glGetUniformLocation(program, "uChromatic"),
                lightLeak = GLES20.glGetUniformLocation(program, "uLightLeak"),
                dust = GLES20.glGetUniformLocation(program, "uDust"),
                scratches = GLES20.glGetUniformLocation(program, "uScratches"),
                lensDistortion = GLES20.glGetUniformLocation(program, "uLensDistortion"),
                scanline = GLES20.glGetUniformLocation(program, "uScanline"),
                timeSeed = GLES20.glGetUniformLocation(program, "uTimeSeed"),
                texelSize = GLES20.glGetUniformLocation(program, "uTexelSize"),
                imageSize = GLES20.glGetUniformLocation(program, "uImageSize"),
                lutTexture = GLES20.glGetUniformLocation(program, "uLutTexture"),
                lutSize = GLES20.glGetUniformLocation(program, "uLutSize"),
                lutIntensity = GLES20.glGetUniformLocation(program, "uLutIntensity"),
                lutDomainMin = GLES20.glGetUniformLocation(program, "uLutDomainMin"),
                lutDomainMax = GLES20.glGetUniformLocation(program, "uLutDomainMax"),
            )
        }
    }

    private companion object {
        const val TAG = "LumaOffscreenGL"
        const val DEFAULT_TIME_SEED = 1.37f
        const val GRAIN_TILES_PER_SHORT_EDGE = 3.2f
        const val LARGE_SURFACE_THRESHOLD_PX = 2048
        val QUAD_COORDS = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
        val TEX_COORDS = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)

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
