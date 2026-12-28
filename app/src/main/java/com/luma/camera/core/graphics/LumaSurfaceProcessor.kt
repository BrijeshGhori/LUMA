package com.luma.camera.core.graphics

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Size
import android.view.Surface
import androidx.camera.core.CameraEffect
import androidx.camera.core.SurfaceOutput
import androidx.camera.core.SurfaceRequest
import androidx.core.util.Consumer
import com.luma.camera.domain.model.FilterParameters
import com.luma.camera.domain.model.FilterPreset
import java.util.concurrent.Executor

/**
 * CameraX [SurfaceProcessor] backed by EGL14 + OpenGL ES 2.0 on a dedicated GL thread.
 * Drives live PREVIEW and VIDEO_CAPTURE streams through [FilterEngine] in real time.
 * Still photos are processed with the exact same GLSL shader via [FilterEngine.processBitmap]
 * so full-resolution JPEG capture is preserved without StreamSharing downscaling.
 */
class LumaSurfaceProcessor(
    private val filterEngine: FilterEngine,
    private val onEffectError: (Throwable) -> Unit = {},
) : CameraEffectProcessor, SurfaceTexture.OnFrameAvailableListener {

    override val targetMask: Int = CameraEffect.PREVIEW or CameraEffect.VIDEO_CAPTURE

    private val glThread = HandlerThread("LUMA-GL-Renderer", Process.THREAD_PRIORITY_URGENT_DISPLAY).apply {
        start()
    }
    private val glHandler = Handler(glThread.looper)
    private val glExecutor = Executor { command -> glHandler.post(command) }

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglConfig: EGLConfig? = null
    private var tempSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var currentEglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var isGlInitialized = false
    private var isReleased = false

    private val outputSurfaces = LinkedHashMap<SurfaceOutput, OutputTarget>()
    private val inputTextures = HashMap<SurfaceTexture, Int>()
    private val inputMatrix = FloatArray(16)
    private val outputMatrix = FloatArray(16)

    override fun createCameraEffect(): CameraEffect =
        object : CameraEffect(
            targetMask,
            glExecutor,
            this,
            Consumer { throwable -> onEffectError(throwable) },
        ) {}

    override fun updateFilter(preset: FilterPreset?, parameters: FilterParameters?) {
        filterEngine.setPreset(preset, parameters)
    }

    override fun onInputSurface(request: SurfaceRequest) {
        glExecutor.execute {
            if (isReleased) {
                request.willNotProvideSurface()
                return@execute
            }

            try {
                ensureGlInitialized()
            } catch (e: Exception) {
                onEffectError(e)
                request.willNotProvideSurface()
                return@execute
            }

            val textureId = createOesTexture()
            val surfaceTexture = SurfaceTexture(textureId).apply {
                setDefaultBufferSize(request.resolution.width, request.resolution.height)
                setOnFrameAvailableListener(this@LumaSurfaceProcessor, glHandler)
            }
            inputTextures[surfaceTexture] = textureId
            val surface = Surface(surfaceTexture)
            request.provideSurface(surface, glExecutor) {
                surfaceTexture.setOnFrameAvailableListener(null)
                inputTextures.remove(surfaceTexture)
                surfaceTexture.release()
                surface.release()
                if (isGlInitialized) {
                    GLES20.glDeleteTextures(1, intArrayOf(textureId), 0)
                }
            }
        }
    }

    override fun onOutputSurface(surfaceOutput: SurfaceOutput) {
        glExecutor.execute {
            if (isReleased) {
                surfaceOutput.close()
                return@execute
            }

            try {
                ensureGlInitialized()
            } catch (e: Exception) {
                onEffectError(e)
                surfaceOutput.close()
                return@execute
            }

            val surface = surfaceOutput.getSurface(glExecutor) {
                removeOutputTarget(surfaceOutput)
            }

            val config = eglConfig ?: run {
                surfaceOutput.close()
                return@execute
            }

            val windowAttribs = intArrayOf(EGL14.EGL_NONE)
            val eglSurface = EGL14.eglCreateWindowSurface(
                eglDisplay,
                config,
                surface,
                windowAttribs,
                0,
            )
            if (eglSurface == EGL14.EGL_NO_SURFACE) {
                surfaceOutput.close()
                return@execute
            }
            if ((surfaceOutput.targets and CameraEffect.VIDEO_CAPTURE) != 0) {
                lastVideoTimestampNanos = 0L
            }
            outputSurfaces[surfaceOutput] = OutputTarget(
                eglSurface = eglSurface,
                size = surfaceOutput.size,
            )
        }
    }

    private var previewFrameCounter = 0
    private var lastVideoTimestampNanos = 0L

    override fun onFrameAvailable(surfaceTexture: SurfaceTexture) {
        if (isReleased || !isGlInitialized) return
        val textureId = inputTextures[surfaceTexture] ?: return
        try {
            surfaceTexture.updateTexImage()
            surfaceTexture.getTransformMatrix(inputMatrix)
        } catch (_: Exception) {
            return
        }

        val timestampNanos = surfaceTexture.timestamp
        if (timestampNanos <= 0L || outputSurfaces.isEmpty()) return

        val hasVideoTarget = outputSurfaces.keys.any {
            (it.targets and CameraEffect.VIDEO_CAPTURE) != 0
        }
        val renderStartNs = if (hasVideoTarget) System.nanoTime() else 0L
        previewFrameCounter++

        // Render VIDEO_CAPTURE (including shared PREVIEW|VIDEO_CAPTURE) outputs first.
        val orderedTargets = outputSurfaces.entries
        val acceptVideoFrame = timestampNanos > lastVideoTimestampNanos
        if (acceptVideoFrame) {
            var wroteVideo = false
            for ((surfaceOutput, target) in orderedTargets) {
                if ((surfaceOutput.targets and CameraEffect.VIDEO_CAPTURE) == 0) continue
                renderToTarget(surfaceOutput, target, textureId, timestampNanos, isVideoTarget = true)
                wroteVideo = true
            }
            if (wroteVideo) {
                lastVideoTimestampNanos = timestampNanos
            }
        }

        // Render PREVIEW-only outputs; throttle preview only when encoding is running hot.
        val skipPreview = hasVideoTarget &&
            (System.nanoTime() - renderStartNs) > 18_000_000L &&
            (previewFrameCounter % 2 == 0)

        if (!skipPreview) {
            for ((surfaceOutput, target) in orderedTargets) {
                if ((surfaceOutput.targets and CameraEffect.VIDEO_CAPTURE) != 0) continue
                renderToTarget(surfaceOutput, target, textureId, timestampNanos, isVideoTarget = false)
            }
        }
    }

    private fun renderToTarget(
        surfaceOutput: SurfaceOutput,
        target: OutputTarget,
        textureId: Int,
        timestampNanos: Long,
        isVideoTarget: Boolean,
    ) {
        try {
            if (currentEglSurface != target.eglSurface) {
                if (!EGL14.eglMakeCurrent(
                        eglDisplay,
                        target.eglSurface,
                        target.eglSurface,
                        eglContext,
                    )
                ) {
                    return
                }
                currentEglSurface = target.eglSurface
                EGL14.eglSwapInterval(eglDisplay, 0)
            }

            surfaceOutput.updateTransformMatrix(outputMatrix, inputMatrix)
            if (filterEngine is LumaFilterEngine) {
                filterEngine.renderExternalTextureForTarget(
                    textureId = textureId,
                    transformMatrix = outputMatrix,
                    width = target.size.width,
                    height = target.size.height,
                    timestampNanos = timestampNanos,
                    isVideoTarget = isVideoTarget,
                )
            } else {
                filterEngine.renderExternalTexture(
                    textureId = textureId,
                    transformMatrix = outputMatrix,
                    width = target.size.width,
                    height = target.size.height,
                    timestampNanos = timestampNanos,
                )
            }
            // Always stamp presentation time on any surface carrying VIDEO_CAPTURE (single or shared).
            if (isVideoTarget) {
                EGLExt.eglPresentationTimeANDROID(eglDisplay, target.eglSurface, timestampNanos)
            }
            EGL14.eglSwapBuffers(eglDisplay, target.eglSurface)
        } catch (_: Exception) {
            currentEglSurface = EGL14.EGL_NO_SURFACE
        }
    }

    override fun release() {
        glHandler.post {
            if (isReleased) return@post
            isReleased = true

            val outputs = outputSurfaces.keys.toList()
            outputs.forEach(::removeOutputTarget)

            if (isGlInitialized) {
                filterEngine.release()
                inputTextures.values.forEach { texId ->
                    GLES20.glDeleteTextures(1, intArrayOf(texId), 0)
                }
                inputTextures.clear()
                if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                    EGL14.eglMakeCurrent(
                        eglDisplay,
                        EGL14.EGL_NO_SURFACE,
                        EGL14.EGL_NO_SURFACE,
                        EGL14.EGL_NO_CONTEXT,
                    )
                    if (tempSurface != EGL14.EGL_NO_SURFACE) {
                        EGL14.eglDestroySurface(eglDisplay, tempSurface)
                        tempSurface = EGL14.EGL_NO_SURFACE
                    }
                    if (eglContext != EGL14.EGL_NO_CONTEXT) {
                        EGL14.eglDestroyContext(eglDisplay, eglContext)
                        eglContext = EGL14.EGL_NO_CONTEXT
                    }
                    EGL14.eglReleaseThread()
                    EGL14.eglTerminate(eglDisplay)
                    eglDisplay = EGL14.EGL_NO_DISPLAY
                }
                isGlInitialized = false
            }
            glThread.quitSafely()
        }
    }

    private fun removeOutputTarget(surfaceOutput: SurfaceOutput) {
        val target = outputSurfaces.remove(surfaceOutput)
        surfaceOutput.close()
        if (target != null && eglDisplay != EGL14.EGL_NO_DISPLAY) {
            if (currentEglSurface == target.eglSurface) {
                currentEglSurface = EGL14.EGL_NO_SURFACE
            }
            EGL14.eglDestroySurface(eglDisplay, target.eglSurface)
        }
    }

    private fun ensureGlInitialized() {
        if (isGlInitialized) return

        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(eglDisplay != EGL14.EGL_NO_DISPLAY) { "Unable to acquire EGL14 display." }

        val version = IntArray(2)
        check(EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) {
            "Unable to initialize EGL14."
        }

        val configAttribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        check(EGL14.eglChooseConfig(eglDisplay, configAttribs, 0, configs, 0, 1, numConfigs, 0)) {
            "Unable to choose EGL config."
        }
        val config = configs[0] ?: error("No suitable EGL config found.")
        eglConfig = config

        val contextAttribs = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION, 2,
            EGL14.EGL_NONE,
        )
        eglContext = EGL14.eglCreateContext(eglDisplay, config, EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
        check(eglContext != EGL14.EGL_NO_CONTEXT) { "Unable to create EGL context." }

        val tempAttribs = intArrayOf(
            EGL14.EGL_WIDTH, 1,
            EGL14.EGL_HEIGHT, 1,
            EGL14.EGL_NONE,
        )
        tempSurface = EGL14.eglCreatePbufferSurface(eglDisplay, config, tempAttribs, 0)
        check(tempSurface != EGL14.EGL_NO_SURFACE) { "Unable to create temp EGL surface." }
        check(EGL14.eglMakeCurrent(eglDisplay, tempSurface, tempSurface, eglContext)) {
            "Unable to make EGL context current."
        }

        filterEngine.initialize()
        isGlInitialized = true
    }

    private fun createOesTexture(): Int {
        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        val textureId = textures[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES20.GL_TEXTURE_MIN_FILTER,
            GLES20.GL_LINEAR,
        )
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES20.GL_TEXTURE_MAG_FILTER,
            GLES20.GL_LINEAR,
        )
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES20.GL_TEXTURE_WRAP_S,
            GLES20.GL_CLAMP_TO_EDGE,
        )
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES20.GL_TEXTURE_WRAP_T,
            GLES20.GL_CLAMP_TO_EDGE,
        )
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
        return textureId
    }

    private data class OutputTarget(
        val eglSurface: EGLSurface,
        val size: Size,
    )

    private companion object {
        const val EGL_RECORDABLE_ANDROID = 0x3142
    }
}
