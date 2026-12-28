package com.luma.camera.core.camera

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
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
import android.util.Log
import android.view.Surface
import com.luma.camera.core.graphics.GlShaderPrograms
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Hardware-accelerated GPU cropper that produces a genuinely cropped **2.39:1** MP4
 * (no black bars!) from a standard CameraX `VideoCapture` recording.
 *
 * Why this post-pass instead of modifying CameraX `Recorder`:
 * - Hardware `Camera2` streams and `Recorder` only accept standard 16:9/4:3 qualities.
 * - Running the crop as a fast HW-decode -> 1-tap GLES20 crop -> HW-encode pass keeps
 *   live recording 100% stable, preserves the hardware-direct unfiltered `Original` path,
 *   and copies the original compressed audio track bit-for-bit without re-encoding.
 */
class CinematicVideoCropper(context: Context) {

    private val appContext = context.applicationContext
    private val contentResolver = appContext.contentResolver

    suspend fun cropToCinemaScope(sourceUri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        val tempOutput = File.createTempFile("luma_scope_", ".mp4", appContext.cacheDir)
        try {
            val probe = probeVideoInfo(sourceUri)
                ?: return@withContext Result.failure(IllegalStateException("Unable to read video track."))

            val displayW = if (probe.rotation == 90 || probe.rotation == 270) probe.height else probe.width
            val displayH = if (probe.rotation == 90 || probe.rotation == 270) probe.width else probe.height
            val targetDims = AspectRatioCropMath.computeVideoOutputDimensions(
                displayWidth = displayW,
                displayHeight = displayH,
                targetWidthOverHeight = AspectRatioCropMath.CINEMA_SCOPE_RATIO,
            )

            // If encoder rejects high-res width (e.g. 3840x1606), retry once at half size (still exact 2.39:1).
            val transcodeError = runCatching {
                transcode(
                    sourceUri = sourceUri,
                    outputFile = tempOutput,
                    probe = probe,
                    displayW = displayW,
                    displayH = displayH,
                    outW = targetDims.width,
                    outH = targetDims.height,
                )
            }.exceptionOrNull()

            if (transcodeError != null) {
                Log.w(TAG, "Primary 2.39:1 crop (${targetDims.width}x${targetDims.height}) failed: ${transcodeError.message}; retrying scaled.")
                tempOutput.delete()
                val fallbackW = (targetDims.width / 2).coerceAtLeast(640)
                val fallbackDims = AspectRatioCropMath.computeVideoOutputDimensions(
                    displayWidth = fallbackW,
                    displayHeight = ((fallbackW.toFloat() / displayW) * displayH).toInt().coerceAtLeast(360),
                    targetWidthOverHeight = AspectRatioCropMath.CINEMA_SCOPE_RATIO,
                )
                transcode(
                    sourceUri = sourceUri,
                    outputFile = tempOutput,
                    probe = probe,
                    displayW = displayW,
                    displayH = displayH,
                    outW = fallbackDims.width,
                    outH = fallbackDims.height,
                )
            }

            if (!tempOutput.isFile || tempOutput.length() <= 0L) {
                return@withContext Result.failure(IllegalStateException("Cropped 2.39:1 MP4 was empty."))
            }

            contentResolver.openOutputStream(sourceUri, "wt")?.use { out ->
                tempOutput.inputStream().use { input -> input.copyTo(out) }
            } ?: return@withContext Result.failure(IllegalStateException("Unable to overwrite MediaStore video."))

            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "2.39:1 video crop failed; keeping original 16:9 clip.", e)
            Result.failure(e)
        } finally {
            tempOutput.delete()
        }
    }

    private fun probeVideoInfo(uri: Uri): VideoProbe? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(appContext, uri, null)
            var videoIndex = -1
            var audioIndex = -1
            var videoFormat: MediaFormat? = null
            var audioFormat: MediaFormat? = null

            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") && videoIndex == -1) {
                    videoIndex = i
                    videoFormat = fmt
                } else if (mime.startsWith("audio/") && audioIndex == -1) {
                    audioIndex = i
                    audioFormat = fmt
                }
            }
            val vf = videoFormat ?: return null
            val width = vf.getInteger(MediaFormat.KEY_WIDTH)
            val height = vf.getInteger(MediaFormat.KEY_HEIGHT)
            val rotation = if (vf.containsKey(MediaFormat.KEY_ROTATION)) vf.getInteger(MediaFormat.KEY_ROTATION) else 0
            val fps = if (vf.containsKey(MediaFormat.KEY_FRAME_RATE)) vf.getInteger(MediaFormat.KEY_FRAME_RATE).coerceIn(15, 60) else 30
            val bitRate = if (vf.containsKey(MediaFormat.KEY_BIT_RATE)) vf.getInteger(MediaFormat.KEY_BIT_RATE) else 0

            VideoProbe(
                videoTrackIndex = videoIndex,
                audioTrackIndex = audioIndex,
                videoFormat = vf,
                audioFormat = audioFormat,
                width = width,
                height = height,
                rotation = ((rotation % 360) + 360) % 360,
                frameRate = fps,
                sourceBitRate = bitRate,
            )
        } finally {
            extractor.release()
        }
    }

    private fun transcode(
        sourceUri: Uri,
        outputFile: File,
        probe: VideoProbe,
        displayW: Int,
        displayH: Int,
        outW: Int,
        outH: Int,
    ) {
        val videoExtractor = MediaExtractor()
        val audioExtractor = if (probe.audioTrackIndex >= 0) MediaExtractor() else null
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var eglState: CropEglSurface? = null
        var callbackThread: HandlerThread? = null
        var decoderSurfaceTexture: SurfaceTexture? = null
        var decoderSurface: Surface? = null

        try {
            videoExtractor.setDataSource(appContext, sourceUri, null)
            videoExtractor.selectTrack(probe.videoTrackIndex)

            val scale = AspectRatioCropMath.computeUvCropScale(
                sourceWidth = displayW,
                sourceHeight = displayH,
                targetWidthOverHeight = AspectRatioCropMath.CINEMA_SCOPE_RATIO,
            )
            val targetBitRate = computeTargetBitRate(outW, outH, probe.frameRate, probe.sourceBitRate, displayW, displayH)
            val encFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, outW, outH).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, targetBitRate)
                setInteger(MediaFormat.KEY_FRAME_RATE, probe.frameRate)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }

            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            encoder.configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val encoderInputSurface = encoder.createInputSurface()
            encoder.start()

            eglState = CropEglSurface.create(encoderInputSurface, outW, outH)

            callbackThread = HandlerThread("LUMA-Video-Crop").apply { start() }
            val callbackHandler = Handler(callbackThread.looper)

            val frameLock = ReentrantLock()
            val frameCondition = frameLock.newCondition()
            var frameAvailable = false

            decoderSurfaceTexture = SurfaceTexture(eglState.oesTextureId).apply {
                setOnFrameAvailableListener({
                    frameLock.withLock {
                        frameAvailable = true
                        frameCondition.signalAll()
                    }
                }, callbackHandler)
            }
            decoderSurface = Surface(decoderSurfaceTexture)

            val videoMime = probe.videoFormat.getString(MediaFormat.KEY_MIME)
                ?: throw IllegalStateException("Missing video MIME type.")
            decoder = MediaCodec.createDecoderByType(videoMime)
            decoder.configure(probe.videoFormat, decoderSurface, null, 0)
            decoder.start()

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            // Pixels are rotated upright during the GL crop pass.
            muxer.setOrientationHint(0)

            var muxerVideoTrack = -1
            var muxerAudioTrack = -1
            val encInfo = MediaCodec.BufferInfo()
            val decInfo = MediaCodec.BufferInfo()
            val texMatrix = FloatArray(16)
            var inputDone = false
            var decoderDone = false
            var encoderDone = false
            var audioDone = audioExtractor == null
            val audioBuf = if (audioExtractor != null) ByteBuffer.allocateDirect(AUDIO_BUFFER_BYTES) else null
            val audioInfo = MediaCodec.BufferInfo()
            var audioExtractorPrepared = false

            fun startMuxerIfReady() {
                if (muxerStarted || muxerVideoTrack < 0) return
                val af = probe.audioFormat
                if (af != null && muxerAudioTrack < 0) {
                    muxerAudioTrack = muxer.addTrack(af)
                }
                muxer.start()
                muxerStarted = true
                if (audioExtractor != null && !audioExtractorPrepared) {
                    audioExtractor.setDataSource(appContext, sourceUri, null)
                    audioExtractor.selectTrack(probe.audioTrackIndex)
                    audioExtractorPrepared = true
                }
            }

            fun interleaveAudioUpTo(limitPtsUs: Long) {
                if (audioDone || !muxerStarted || muxerAudioTrack < 0 || audioExtractor == null || audioBuf == null) return
                while (true) {
                    val sampleTime = audioExtractor.sampleTime
                    if (sampleTime < 0L) {
                        audioDone = true
                        return
                    }
                    if (sampleTime > limitPtsUs) return
                    val sampleSize = audioExtractor.readSampleData(audioBuf, 0)
                    if (sampleSize < 0) {
                        audioDone = true
                        return
                    }
                    audioInfo.offset = 0
                    audioInfo.size = sampleSize
                    audioInfo.presentationTimeUs = sampleTime
                    audioInfo.flags = audioExtractor.sampleFlags
                    muxer.writeSampleData(muxerAudioTrack, audioBuf, audioInfo)
                    audioExtractor.advance()
                }
            }

            fun drainEncoder(endOfStream: Boolean) {
                if (endOfStream) encoder.signalEndOfInputStream()
                while (true) {
                    val outIdx = encoder.dequeueOutputBuffer(encInfo, if (endOfStream) 10_000L else 0L)
                    when {
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!endOfStream) return
                        }
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (muxerStarted) throw IllegalStateException("Encoder output format changed twice.")
                            muxerVideoTrack = muxer.addTrack(encoder.outputFormat)
                            startMuxerIfReady()
                        }
                        outIdx >= 0 -> {
                            val data = encoder.getOutputBuffer(outIdx)
                            if (data != null && (encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && encInfo.size > 0) {
                                if (!muxerStarted) throw IllegalStateException("Muxer not started before video frame.")
                                data.position(encInfo.offset)
                                data.limit(encInfo.offset + encInfo.size)
                                muxer.writeSampleData(muxerVideoTrack, data, encInfo)
                                interleaveAudioUpTo(encInfo.presentationTimeUs)
                            }
                            encoder.releaseOutputBuffer(outIdx, false)
                            if ((encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                encoderDone = true
                                return
                            }
                        }
                    }
                }
            }

            while (!encoderDone) {
                if (!inputDone) {
                    val inIdx = decoder.dequeueInputBuffer(TIMEOUT_US)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)!!
                        val sampleSize = videoExtractor.readSampleData(inBuf, 0)
                        if (sampleSize < 0) {
                            decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            val ptsUs = videoExtractor.sampleTime
                            decoder.queueInputBuffer(inIdx, 0, sampleSize, ptsUs, 0)
                            videoExtractor.advance()
                        }
                    }
                }

                if (!decoderDone) {
                    val decIdx = decoder.dequeueOutputBuffer(decInfo, TIMEOUT_US)
                    if (decIdx >= 0) {
                        val doRender = decInfo.size != 0
                        val eos = (decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        decoder.releaseOutputBuffer(decIdx, doRender)
                        if (doRender) {
                            val ready = frameLock.withLock {
                                var waited = true
                                while (!frameAvailable && waited) {
                                    waited = frameCondition.await(2, TimeUnit.SECONDS)
                                }
                                val got = frameAvailable
                                frameAvailable = false
                                got
                            }
                            if (ready) {
                                decoderSurfaceTexture.updateTexImage()
                                decoderSurfaceTexture.getTransformMatrix(texMatrix)
                                eglState.drawCroppedFrame(
                                    texMatrix = texMatrix,
                                    scaleX = scale.scaleX,
                                    scaleY = scale.scaleY,
                                    rotationDegrees = probe.rotation,
                                    ptsNs = decInfo.presentationTimeUs * 1000L,
                                )
                            }
                        }
                        if (eos) {
                            decoderDone = true
                            drainEncoder(endOfStream = true)
                        }
                    }
                }

                drainEncoder(endOfStream = false)
            }

            // Flush any trailing compressed audio packets after video EOS.
            interleaveAudioUpTo(Long.MAX_VALUE)
        } finally {
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor?.release() }
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            runCatching { decoderSurface?.release() }
            runCatching { decoderSurfaceTexture?.release() }
            runCatching { callbackThread?.quitSafely() }
            runCatching { eglState?.release() }
            if (muxer != null) {
                if (muxerStarted) runCatching { muxer.stop() }
                runCatching { muxer.release() }
            }
        }
    }

    private fun computeTargetBitRate(
        outW: Int,
        outH: Int,
        fps: Int,
        sourceBitRate: Int,
        displayW: Int,
        displayH: Int,
    ): Int {
        val areaRatio = (outW.toFloat() * outH) / (displayW.toFloat() * displayH).coerceAtLeast(1f)
        val scaledSource = if (sourceBitRate > 0) (sourceBitRate * areaRatio).toInt() else 0
        val estimated = (outW * outH * fps * 0.14f).toInt()
        return maxOf(scaledSource, estimated, 4_000_000).coerceAtMost(24_000_000)
    }

    private data class VideoProbe(
        val videoTrackIndex: Int,
        val audioTrackIndex: Int,
        val videoFormat: MediaFormat,
        val audioFormat: MediaFormat?,
        val width: Int,
        val height: Int,
        val rotation: Int,
        val frameRate: Int,
        val sourceBitRate: Int,
    )

    private class CropEglSurface private constructor(
        private val display: EGLDisplay,
        private val context: EGLContext,
        private val surface: EGLSurface,
        private val program: Int,
        val oesTextureId: Int,
        private val width: Int,
        private val height: Int,
    ) {
        private val posHandle = GLES20.glGetAttribLocation(program, "aPosition")
        private val texHandle = GLES20.glGetAttribLocation(program, "aTexCoord")
        private val texMatrixHandle = GLES20.glGetUniformLocation(program, "uTexMatrix")
        private val samplerHandle = GLES20.glGetUniformLocation(program, "uTexture")
        private val quadBuffer: FloatBuffer = createFloatBuffer(QUAD_COORDS)
        private val uvBuffer: FloatBuffer = createFloatBuffer(FloatArray(8))

        fun drawCroppedFrame(
            texMatrix: FloatArray,
            scaleX: Float,
            scaleY: Float,
            rotationDegrees: Int,
            ptsNs: Long,
        ) {
            // Map upright display quad UVs -> centered 2.39:1 crop -> inverse MP4 rotation -> raw OES texMatrix.
            val baseU = floatArrayOf(0f, 1f, 0f, 1f)
            val baseV = floatArrayOf(0f, 0f, 1f, 1f)
            val uv = FloatArray(8)
            for (i in 0 until 4) {
                val cu = 0.5f + (baseU[i] - 0.5f) * scaleX
                val cv = 0.5f + (baseV[i] - 0.5f) * scaleY
                val (ru, rv) = when (rotationDegrees) {
                    90 -> (1f - cv) to cu
                    180 -> (1f - cu) to (1f - cv)
                    270 -> cv to (1f - cu)
                    else -> cu to cv
                }
                uv[i * 2] = ru
                uv[i * 2 + 1] = rv
            }
            uvBuffer.position(0)
            uvBuffer.put(uv)
            uvBuffer.position(0)

            GLES20.glViewport(0, 0, width, height)
            GLES20.glUseProgram(program)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
            GLES20.glUniform1i(samplerHandle, 0)
            GLES20.glUniformMatrix4fv(texMatrixHandle, 1, false, texMatrix, 0)

            quadBuffer.position(0)
            GLES20.glEnableVertexAttribArray(posHandle)
            GLES20.glVertexAttribPointer(posHandle, 2, GLES20.GL_FLOAT, false, 0, quadBuffer)

            uvBuffer.position(0)
            GLES20.glEnableVertexAttribArray(texHandle)
            GLES20.glVertexAttribPointer(texHandle, 2, GLES20.GL_FLOAT, false, 0, uvBuffer)

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            GLES20.glDisableVertexAttribArray(posHandle)
            GLES20.glDisableVertexAttribArray(texHandle)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)

            EGLExt.eglPresentationTimeANDROID(display, surface, ptsNs)
            EGL14.eglSwapBuffers(display, surface)
        }

        fun release() {
            GLES20.glDeleteTextures(1, intArrayOf(oesTextureId), 0)
            GLES20.glDeleteProgram(program)
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread()
            EGL14.eglTerminate(display)
        }

        companion object {
            private const val EGL_RECORDABLE_ANDROID = 0x3142
            private val QUAD_COORDS = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)

            fun create(outputSurface: Surface, width: Int, height: Int): CropEglSurface {
                val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
                check(display != EGL14.EGL_NO_DISPLAY) { "Unable to get EGL display." }
                val version = IntArray(2)
                check(EGL14.eglInitialize(display, version, 0, version, 1)) { "Unable to initialize EGL." }

                val attribs = intArrayOf(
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
                check(EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, numConfigs, 0)) {
                    "Unable to choose recordable EGL config."
                }
                val config = configs[0] ?: error("No recordable EGL config found.")
                val ctx = EGL14.eglCreateContext(
                    display,
                    config,
                    EGL14.EGL_NO_CONTEXT,
                    intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE),
                    0,
                )
                check(ctx != EGL14.EGL_NO_CONTEXT) { "Unable to create EGL context." }
                val eglSurf = EGL14.eglCreateWindowSurface(display, config, outputSurface, intArrayOf(EGL14.EGL_NONE), 0)
                check(eglSurf != EGL14.EGL_NO_SURFACE) { "Unable to create encoder EGL surface." }
                check(EGL14.eglMakeCurrent(display, eglSurf, eglSurf, ctx)) { "Unable to make EGL current." }

                val program = GlShaderPrograms.compileProgram(
                    GlShaderPrograms.VERTEX_SHADER,
                    GlShaderPrograms.FRAGMENT_SHADER_OES_PASSTHROUGH,
                )
                val texIds = IntArray(1)
                GLES20.glGenTextures(1, texIds, 0)
                GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texIds[0])
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)

                return CropEglSurface(display, ctx, eglSurf, program, texIds[0], width, height)
            }

            private fun createFloatBuffer(values: FloatArray): FloatBuffer =
                ByteBuffer.allocateDirect(values.size * 4)
                    .order(ByteOrder.nativeOrder())
                    .asFloatBuffer()
                    .apply {
                        put(values)
                        position(0)
                    }
        }
    }

    private companion object {
        const val TAG = "LumaCinemaCropper"
        const val TIMEOUT_US = 10_000L
        const val AUDIO_BUFFER_BYTES = 256 * 1024
    }
}
