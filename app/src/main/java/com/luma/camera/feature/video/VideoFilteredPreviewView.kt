package com.luma.camera.feature.video

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.luma.camera.core.graphics.CubeLutLoader
import com.luma.camera.core.graphics.GlOverlayRenderer
import com.luma.camera.core.graphics.LumaFilterEngine
import com.luma.camera.core.graphics.VideoOverlayRenderer
import com.luma.camera.core.video.VideoProbe
import com.luma.camera.domain.model.FilterParameters
import com.luma.camera.domain.model.FilterPreset
import com.luma.camera.domain.model.VideoEditingState
import com.luma.camera.domain.model.VideoOutputSpec
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Real-time GPU video preview for LUMA Video Studio:
 * `MediaPlayer -> SurfaceTexture -> LumaFilterEngine (OES / .cube LUT / glow / grain) ->
 *  GlOverlayRenderer (Date + Timer stamps) -> TextureView EGL surface`.
 *
 * Uses the exact same shader pipeline and overlay renderer as [com.luma.camera.core.video.VideoStudioExporter].
 */
@Composable
fun VideoFilteredPreviewView(
    uri: Uri,
    displayWidth: Int,
    displayHeight: Int,
    editingState: VideoEditingState,
    activePreset: FilterPreset?,
    recordingTimestampMs: Long,
    cameraLabel: String,
    gpsText: String?,
    isPlaying: Boolean,
    seekRequest: Pair<Long, Long>?,
    lutLoader: CubeLutLoader,
    onPositionChanged: (Long) -> Unit,
    onPrepared: (durationMs: Long) -> Unit,
    onPlaybackEnded: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current.applicationContext
    val stateHolder = remember {
        PreviewRenderState(
            editingState = AtomicReference(editingState),
            preset = AtomicReference(activePreset),
            displayWidth = displayWidth,
            displayHeight = displayHeight,
            recordingTimestampMs = recordingTimestampMs,
            cameraLabel = cameraLabel,
            gpsText = gpsText,
        )
    }
    stateHolder.editingState.set(editingState)
    stateHolder.preset.set(activePreset)
    stateHolder.displayWidth = displayWidth
    stateHolder.displayHeight = displayHeight
    stateHolder.recordingTimestampMs = recordingTimestampMs
    stateHolder.cameraLabel = cameraLabel
    stateHolder.gpsText = gpsText

    val controller = remember(uri) {
        VideoGlPreviewController(
            appContext = context,
            uri = uri,
            lutLoader = lutLoader,
            renderState = stateHolder,
            onPrepared = onPrepared,
            onPlaybackEnded = onPlaybackEnded,
        )
    }

    // Re-render current frame whenever filter, adjustments, stamp, or aspect ratio changes (even while paused).
    LaunchedEffect(editingState, activePreset, recordingTimestampMs, cameraLabel, gpsText) {
        controller.applyVolume(editingState.isMuted, editingState.volume)
        controller.requestRender()
    }

    LaunchedEffect(isPlaying) {
        controller.setPlaying(isPlaying)
    }

    LaunchedEffect(seekRequest) {
        seekRequest?.let { (_, posMs) -> controller.seekTo(posMs) }
    }

    // Poll position smoothly while playing and loop inside the selected trim range.
    LaunchedEffect(isPlaying, editingState.trimStartMs, editingState.effectiveTrimEndMs) {
        while (isPlaying) {
            val pos = controller.currentPositionMs()
            val end = editingState.effectiveTrimEndMs
            if (end > editingState.trimStartMs && pos >= end) {
                controller.seekTo(editingState.trimStartMs)
                onPositionChanged(editingState.trimStartMs)
            } else {
                onPositionChanged(pos)
            }
            // Also refresh overlay timer when playing.
            if (editingState.timerStampEnabled) {
                controller.requestRender()
            }
            delay(50L)
        }
    }

    DisposableEffect(controller) {
        onDispose { controller.release() }
    }

    AndroidView(
        factory = { ctx ->
            TextureView(ctx).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                        controller.attachOutputSurface(surface, width, height)
                    }

                    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                        controller.updateViewport(width, height)
                    }

                    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                        controller.detachOutputSurface()
                        return true
                    }

                    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                }
            }
        },
        modifier = modifier,
    )
}

private class PreviewRenderState(
    val editingState: AtomicReference<VideoEditingState>,
    val preset: AtomicReference<FilterPreset?>,
    @Volatile var displayWidth: Int,
    @Volatile var displayHeight: Int,
    @Volatile var recordingTimestampMs: Long,
    @Volatile var cameraLabel: String,
    @Volatile var gpsText: String?,
)

private class VideoGlPreviewController(
    private val appContext: Context,
    private val uri: Uri,
    private val lutLoader: CubeLutLoader,
    private val renderState: PreviewRenderState,
    private val onPrepared: (Long) -> Unit,
    private val onPlaybackEnded: () -> Unit,
) {
    private val glThread = HandlerThread("LUMA-VideoPreview-GL").apply { start() }
    private val glHandler = Handler(glThread.looper)

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var viewWidth = 1
    private var viewHeight = 1

    private var oesTextureId = 0
    private var decoderSurfaceTexture: SurfaceTexture? = null
    private var decoderSurface: Surface? = null
    private var mediaPlayer: MediaPlayer? = null
    private var filterEngine: LumaFilterEngine? = null
    private var overlayRenderer: GlOverlayRenderer? = null
    private var overlayBitmap: Bitmap? = null
    private var lastOverlayKey = ""
    private var lastPresetApplied: FilterPreset? = null
    private var lastParamsApplied: FilterParameters? = null

    private val texMatrix = FloatArray(16)
    private val uvOutMatrix = FloatArray(16)
    private val uvScratch = FloatArray(16)
    private val hasNewFrame = AtomicBoolean(false)
    private val isPrepared = AtomicBoolean(false)
    private val isReleased = AtomicBoolean(false)
    @Volatile private var desiredPlaying = false
    @Volatile private var lastKnownPosMs = 0L

    fun attachOutputSurface(outputSurface: SurfaceTexture, width: Int, height: Int) {
        viewWidth = width.coerceAtLeast(1)
        viewHeight = height.coerceAtLeast(1)
        glHandler.post {
            if (isReleased.get()) return@post
            setupEglAndPlayer(outputSurface)
        }
    }

    fun updateViewport(width: Int, height: Int) {
        viewWidth = width.coerceAtLeast(1)
        viewHeight = height.coerceAtLeast(1)
        requestRender()
    }

    fun detachOutputSurface() {
        glHandler.post { releaseInternal() }
    }

    fun setPlaying(playing: Boolean) {
        desiredPlaying = playing
        val mp = mediaPlayer ?: return
        if (!isPrepared.get()) return
        runCatching {
            if (playing) {
                val st = renderState.editingState.get()
                if (mp.currentPosition >= st.effectiveTrimEndMs - 50L && st.effectiveTrimEndMs > st.trimStartMs) {
                    mp.seekTo(st.trimStartMs.toInt())
                }
                mp.start()
            } else if (mp.isPlaying) {
                mp.pause()
            }
        }
    }

    fun seekTo(positionMs: Long) {
        lastKnownPosMs = positionMs.coerceAtLeast(0L)
        val mp = mediaPlayer ?: return
        if (!isPrepared.get()) return
        runCatching {
            mp.seekTo(lastKnownPosMs.toInt())
            requestRender()
        }
    }

    fun applyVolume(muted: Boolean, volume: Float) {
        val mp = mediaPlayer ?: return
        if (!isPrepared.get()) return
        val v = if (muted) 0f else volume.coerceIn(0f, 1f)
        runCatching { mp.setVolume(v, v) }
    }

    fun currentPositionMs(): Long {
        val mp = mediaPlayer ?: return lastKnownPosMs
        if (!isPrepared.get()) return lastKnownPosMs
        return runCatching { mp.currentPosition.toLong() }.getOrDefault(lastKnownPosMs).also {
            lastKnownPosMs = it
        }
    }

    fun requestRender() {
        if (isReleased.get()) return
        glHandler.post { renderFrame() }
    }

    fun release() {
        if (!isReleased.compareAndSet(false, true)) return
        glHandler.post {
            releaseInternal()
            glThread.quitSafely()
        }
    }

    private fun setupEglAndPlayer(outputSurface: SurfaceTexture) {
        runCatching {
            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val version = IntArray(2)
            EGL14.eglInitialize(eglDisplay, version, 0, version, 1)
            val attribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            EGL14.eglChooseConfig(eglDisplay, attribs, 0, configs, 0, 1, numConfigs, 0)
            val config = configs[0] ?: return
            eglContext = EGL14.eglCreateContext(
                eglDisplay,
                config,
                EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE),
                0,
            )
            eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, config, outputSurface, intArrayOf(EGL14.EGL_NONE), 0)
            EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)

            val texIds = IntArray(1)
            GLES20.glGenTextures(1, texIds, 0)
            oesTextureId = texIds[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)

            filterEngine = LumaFilterEngine(lutLoader = lutLoader).apply { initialize() }
            overlayRenderer = GlOverlayRenderer().apply { initialize() }

            decoderSurfaceTexture = SurfaceTexture(oesTextureId).apply {
                setOnFrameAvailableListener({
                    hasNewFrame.set(true)
                    requestRender()
                }, glHandler)
            }
            decoderSurface = Surface(decoderSurfaceTexture)

            mediaPlayer = MediaPlayer().apply {
                setDataSource(appContext, uri)
                setSurface(decoderSurface)
                isLooping = false
                setOnPreparedListener { mp ->
                    isPrepared.set(true)
                    val st = renderState.editingState.get()
                    val v = if (st.isMuted) 0f else st.volume.coerceIn(0f, 1f)
                    mp.setVolume(v, v)
                    onPrepared(mp.duration.toLong().coerceAtLeast(0L))
                    // Seek to trim start so the initial frame displays cleanly.
                    mp.seekTo(st.trimStartMs.toInt())
                    if (desiredPlaying) mp.start()
                    requestRender()
                }
                setOnSeekCompleteListener { requestRender() }
                setOnCompletionListener { onPlaybackEnded() }
                prepareAsync()
            }
        }
    }

    private fun renderFrame() {
        if (eglDisplay == EGL14.EGL_NO_DISPLAY || eglSurface == EGL14.EGL_NO_SURFACE) return
        val dst = decoderSurfaceTexture ?: return
        val engine = filterEngine ?: return

        EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
        if (hasNewFrame.getAndSet(false)) {
            runCatching {
                dst.updateTexImage()
                dst.getTransformMatrix(texMatrix)
            }
        }

        val st = renderState.editingState.get()
        val preset = renderState.preset.get()
        val params = st.filterState.toFilterParameters()
        if (preset !== lastPresetApplied || params != lastParamsApplied) {
            engine.setPreset(preset, params)
            lastPresetApplied = preset
            lastParamsApplied = params
        }

        val posMs = currentPositionMs()
        val cropSpec = VideoOutputSpec.resolve(
            displayWidth = renderState.displayWidth,
            displayHeight = renderState.displayHeight,
            targetAspectRatio = st.outputAspectRatio,
            exportQuality = st.exportQuality,
        )
        VideoProbe.buildOesUvTransform(
            texMatrix = texMatrix,
            rotationDegrees = 0,
            cropScaleX = cropSpec.cropScaleX,
            cropScaleY = cropSpec.cropScaleY,
            outMatrix = uvOutMatrix,
            scratchMatrix = uvScratch,
        )
        engine.renderExternalTextureForTarget(
            textureId = oesTextureId,
            transformMatrix = uvOutMatrix,
            width = viewWidth,
            height = viewHeight,
            timestampNanos = posMs * 1_000_000L,
            isVideoTarget = true,
        )

        val ovRenderer = overlayRenderer
        if (st.hasOverlayEffect() && ovRenderer != null) {
            val existing = overlayBitmap
            if (existing == null || existing.width != viewWidth || existing.height != viewHeight) {
                existing?.recycle()
                overlayBitmap = Bitmap.createBitmap(viewWidth, viewHeight, Bitmap.Config.ARGB_8888)
                lastOverlayKey = ""
            }
            val bmp = overlayBitmap
            if (bmp != null) {
                val dateText = if (st.filterState.dateStampEnabled) {
                    st.filterState.dateStampConfig.resolveDisplayText(
                        captureTimestampMs = renderState.recordingTimestampMs,
                        deviceCameraName = renderState.cameraLabel,
                        gpsCoordsText = renderState.gpsText,
                    )
                } else {
                    ""
                }
                val timerText = if (st.timerStampEnabled) {
                    st.timerStampConfig.resolveDisplayText(
                        rawVideoPositionMs = posMs,
                        trimStartMs = st.trimStartMs,
                    )
                } else {
                    ""
                }
                val key = VideoOverlayRenderer.buildOverlayKey(
                    dateStampEnabled = st.filterState.dateStampEnabled,
                    dateText = dateText,
                    dateConfig = st.filterState.dateStampConfig,
                    timerStampEnabled = st.timerStampEnabled,
                    timerText = timerText,
                    timerConfig = st.timerStampConfig,
                )
                if (key != lastOverlayKey) {
                    VideoOverlayRenderer.renderInto(
                        bitmap = bmp,
                        dateStampEnabled = st.filterState.dateStampEnabled,
                        dateText = dateText,
                        dateConfig = st.filterState.dateStampConfig,
                        timerStampEnabled = st.timerStampEnabled,
                        timerText = timerText,
                        timerConfig = st.timerStampConfig,
                    )
                    ovRenderer.uploadOverlay(bmp)
                    lastOverlayKey = key
                }
                ovRenderer.drawOverlay(viewWidth, viewHeight)
            }
        } else {
            ovRenderer?.clearOverlay()
            lastOverlayKey = ""
        }

        EGL14.eglSwapBuffers(eglDisplay, eglSurface)
    }

    private fun releaseInternal() {
        runCatching {
            mediaPlayer?.stop()
        }
        runCatching { mediaPlayer?.release() }
        mediaPlayer = null
        runCatching { decoderSurface?.release() }
        decoderSurface = null
        runCatching { decoderSurfaceTexture?.release() }
        decoderSurfaceTexture = null
        runCatching { overlayRenderer?.release() }
        overlayRenderer = null
        runCatching { filterEngine?.release() }
        filterEngine = null
        overlayBitmap?.recycle()
        overlayBitmap = null
        if (oesTextureId != 0) {
            GLES20.glDeleteTextures(1, intArrayOf(oesTextureId), 0)
            oesTextureId = 0
        }
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface)
            if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
            EGL14.eglReleaseThread()
            EGL14.eglTerminate(eglDisplay)
            eglDisplay = EGL14.EGL_NO_DISPLAY
            eglSurface = EGL14.EGL_NO_SURFACE
            eglContext = EGL14.EGL_NO_CONTEXT
        }
    }
}
