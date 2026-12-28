package com.luma.camera.core.video

import android.content.Context
import android.graphics.Bitmap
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
import com.luma.camera.core.graphics.CubeLutLoader
import com.luma.camera.core.graphics.GlOverlayRenderer
import com.luma.camera.core.graphics.LumaFilterEngine
import com.luma.camera.core.graphics.VideoOverlayRenderer
import com.luma.camera.core.storage.MediaStoreStorage
import com.luma.camera.core.storage.StoredMediaDescriptor
import com.luma.camera.domain.model.FilterParameters
import com.luma.camera.domain.model.FilterPreset
import com.luma.camera.domain.model.VideoEditingState
import com.luma.camera.domain.model.VideoOutputSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.roundToInt

/**
 * Offline Video Studio export pipeline:
 * - Fast lossless **stream copy** when only trim / mute is applied.
 * - Incremental **HW decode -> LumaFilterEngine (OES shader / .cube LUT / glow / grain) ->
 *   GlOverlayRenderer (cached Date + Timer stamps) -> HW H.264 encode -> MediaMuxer** pass
 *   when filters, adjustments, overlays, aspect crop, resize, or audio volume scaling are active.
 * - Audio track is either omitted (mute), stream-copied bit-for-bit (`volume ≈ 1.0`), or
 *   PCM gain-scaled & re-encoded to AAC (`volume != 1.0`).
 */
class VideoStudioExporter(
    context: Context,
    private val mediaStoreStorage: MediaStoreStorage,
    private val lutLoader: CubeLutLoader,
) {
    private val appContext = context.applicationContext

    suspend fun exportVideo(
        sourceUri: Uri,
        editingState: VideoEditingState,
        preset: FilterPreset?,
        recordingTimestampMs: Long,
        cameraLabel: String,
        gpsText: String?,
        exportTimestampMs: Long = System.currentTimeMillis(),
        onProgress: (Float) -> Unit,
    ): Result<StoredMediaDescriptor> = withContext(Dispatchers.IO) {
        val tempOutput = File.createTempFile("luma_vedit_", ".mp4", appContext.cacheDir)
        try {
            currentCoroutineContext().ensureActive()
            val probe = VideoProbe.probe(appContext, sourceUri)
                ?: return@withContext Result.failure(IllegalStateException("Unable to read source video tracks."))

            val trimStartMs = editingState.trimStartMs.coerceIn(0L, probe.durationMs)
            val trimEndMs = editingState.effectiveTrimEndMs.coerceIn(trimStartMs + 100L, maxOf(probe.durationMs, trimStartMs + 100L))
            val outSpec = VideoOutputSpec.resolve(
                displayWidth = probe.displayWidth,
                displayHeight = probe.displayHeight,
                targetAspectRatio = editingState.outputAspectRatio,
                exportQuality = editingState.exportQuality,
            )

            val usedStreamCopy = editingState.canStreamCopy(probe.hasAudio)
            if (usedStreamCopy) {
                Log.i(TAG, "Exporting via lossless stream copy: ${trimStartMs}..${trimEndMs}ms muted=${editingState.isMuted}")
                streamCopyTrim(
                    sourceUri = sourceUri,
                    outputFile = tempOutput,
                    probe = probe,
                    trimStartUs = trimStartMs * 1000L,
                    trimEndUs = trimEndMs * 1000L,
                    includeAudio = probe.hasAudio && !editingState.isMuted,
                    onProgress = onProgress,
                )
            } else {
                Log.i(TAG, "Exporting via GL transcode: ${outSpec.width}x${outSpec.height} ${trimStartMs}..${trimEndMs}ms vol=${editingState.volume} muted=${editingState.isMuted}")
                transcodeWithEffects(
                    sourceUri = sourceUri,
                    outputFile = tempOutput,
                    probe = probe,
                    outSpec = outSpec,
                    editingState = editingState,
                    preset = preset,
                    trimStartMs = trimStartMs,
                    trimEndMs = trimEndMs,
                    recordingTimestampMs = recordingTimestampMs,
                    cameraLabel = cameraLabel,
                    gpsText = gpsText,
                    onProgress = onProgress,
                )
            }

            currentCoroutineContext().ensureActive()
            if (!tempOutput.isFile || tempOutput.length() <= 0L) {
                return@withContext Result.failure(IllegalStateException("Exported video file was empty."))
            }

            val descriptor = mediaStoreStorage.publishEditedVideoFile(
                sourceFile = tempOutput,
                exportTimestampMs = exportTimestampMs,
                fallbackDurationMs = (trimEndMs - trimStartMs).coerceAtLeast(0L),
            )
            onProgress(1f)
            Result.success(descriptor)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.e(TAG, "Video export failed", e)
            Result.failure(e)
        } finally {
            tempOutput.delete()
        }
    }

    private suspend fun streamCopyTrim(
        sourceUri: Uri,
        outputFile: File,
        probe: VideoProbeInfo,
        trimStartUs: Long,
        trimEndUs: Long,
        includeAudio: Boolean,
        onProgress: (Float) -> Unit,
    ) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        try {
            extractor.setDataSource(appContext, sourceUri, null)
            extractor.selectTrack(probe.videoTrackIndex)
            if (includeAudio && probe.audioTrackIndex >= 0) {
                extractor.selectTrack(probe.audioTrackIndex)
            }
            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer.setOrientationHint(probe.rotationDegrees)

            val trackMap = mutableMapOf<Int, Int>()
            trackMap[probe.videoTrackIndex] = muxer.addTrack(probe.videoFormat)
            if (includeAudio && probe.audioFormat != null && probe.audioTrackIndex >= 0) {
                trackMap[probe.audioTrackIndex] = muxer.addTrack(probe.audioFormat)
            }
            muxer.start()
            muxerStarted = true

            if (trimStartUs > 0L) {
                extractor.seekTo(trimStartUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }

            val buffer = ByteBuffer.allocateDirect(COPY_BUFFER_BYTES)
            val info = MediaCodec.BufferInfo()
            val spanUs = (trimEndUs - trimStartUs).coerceAtLeast(1L)
            var basePtsUs = -1L

            while (true) {
                currentCoroutineContext().ensureActive()
                val trackIndex = extractor.sampleTrackIndex
                if (trackIndex < 0) break
                val sampleTimeUs = extractor.sampleTime
                if (sampleTimeUs < 0L || sampleTimeUs > trimEndUs) break

                val destTrack = trackMap[trackIndex]
                if (destTrack == null) {
                    extractor.advance()
                    continue
                }
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break

                if (basePtsUs < 0L) basePtsUs = sampleTimeUs
                info.offset = 0
                info.size = size
                info.presentationTimeUs = (sampleTimeUs - basePtsUs).coerceAtLeast(0L)
                info.flags = extractor.sampleFlags
                muxer.writeSampleData(destTrack, buffer, info)
                if (trackIndex == probe.videoTrackIndex) {
                    onProgress(((sampleTimeUs - trimStartUs).toFloat() / spanUs.toFloat()).coerceIn(0f, 0.99f))
                }
                extractor.advance()
            }
        } finally {
            runCatching { extractor.release() }
            if (muxer != null) {
                if (muxerStarted) runCatching { muxer.stop() }
                runCatching { muxer.release() }
            }
        }
    }

    private suspend fun transcodeWithEffects(
        sourceUri: Uri,
        outputFile: File,
        probe: VideoProbeInfo,
        outSpec: VideoOutputSpec,
        editingState: VideoEditingState,
        preset: FilterPreset?,
        trimStartMs: Long,
        trimEndMs: Long,
        recordingTimestampMs: Long,
        cameraLabel: String,
        gpsText: String?,
        onProgress: (Float) -> Unit,
    ) {
        val trimStartUs = trimStartMs * 1000L
        val trimEndUs = trimEndMs * 1000L
        val spanUs = (trimEndUs - trimStartUs).coerceAtLeast(1L)

        // Pre-prepare audio gain temp track if volume != 1.0 so muxing stays perfectly synchronized.
        val needsGainReencode = editingState.requiresAudioReencode(probe.hasAudio)
        val wantsAudio = probe.hasAudio && !editingState.isMuted
        val scaledAudioFile = if (wantsAudio && needsGainReencode) {
            runCatching {
                reencodeAudioWithGain(
                    sourceUri = sourceUri,
                    probe = probe,
                    trimStartUs = trimStartUs,
                    trimEndUs = trimEndUs,
                    gain = editingState.volume.coerceIn(0f, 1.5f),
                )
            }.onFailure {
                Log.w(TAG, "AAC gain re-encode failed; falling back to original audio copy.", it)
            }.getOrNull()
        } else {
            null
        }

        val videoExtractor = MediaExtractor()
        val audioExtractor = if (wantsAudio) MediaExtractor() else null
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var eglState: ExportEglSurface? = null
        var filterEngine: LumaFilterEngine? = null
        var overlayRenderer: GlOverlayRenderer? = null
        var overlayBitmap: Bitmap? = null
        var callbackThread: HandlerThread? = null
        var decoderSurfaceTexture: SurfaceTexture? = null
        var decoderSurface: Surface? = null

        try {
            videoExtractor.setDataSource(appContext, sourceUri, null)
            videoExtractor.selectTrack(probe.videoTrackIndex)
            if (trimStartUs > 0L) {
                videoExtractor.seekTo(trimStartUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }

            val bitRate = computeTargetBitRate(
                outW = outSpec.width,
                outH = outSpec.height,
                fps = probe.frameRate,
                sourceBitRate = probe.sourceBitRate,
                displayW = probe.displayWidth,
                displayH = probe.displayHeight,
            )
            val encFormat = MediaFormat.createVideoFormat(
                MediaFormat.MIMETYPE_VIDEO_AVC,
                outSpec.width,
                outSpec.height,
            ).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
                setInteger(MediaFormat.KEY_FRAME_RATE, probe.frameRate)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }

            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            encoder.configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val encoderInputSurface = encoder.createInputSurface()
            encoder.start()

            eglState = ExportEglSurface.create(encoderInputSurface)

            // Reuse LUMA's exact LumaFilterEngine (OES shader + .cube LUT + glow + grain)
            filterEngine = LumaFilterEngine(lutLoader = lutLoader).apply {
                initialize()
                setTargetAspectRatio(null)
                setPreset(preset, editingState.filterState.toFilterParameters())
            }

            val hasOverlays = editingState.hasOverlayEffect()
            if (hasOverlays) {
                overlayRenderer = GlOverlayRenderer().apply { initialize() }
                overlayBitmap = Bitmap.createBitmap(outSpec.width, outSpec.height, Bitmap.Config.ARGB_8888)
            }

            callbackThread = HandlerThread("LUMA-Video-Export").apply { start() }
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
            // Output pixels are rotated upright during the GL pass.
            muxer.setOrientationHint(0)

            var muxerVideoTrack = -1
            var muxerAudioTrack = -1
            var audioTrackFormat: MediaFormat? = null
            var audioSourceIsPreTrimmed = false
            var audioSrcTrackIndex = probe.audioTrackIndex
            var audioBuffer = if (wantsAudio) ByteBuffer.allocateDirect(AUDIO_BUFFER_BYTES) else null
            val audioInfo = MediaCodec.BufferInfo()
            var audioPrepared = false
            var audioDone = !wantsAudio

            if (wantsAudio) {
                if (scaledAudioFile != null && scaledAudioFile.isFile && scaledAudioFile.length() > 0L) {
                    audioExtractor?.setDataSource(scaledAudioFile.absolutePath)
                    val idx = findTrackIndex(audioExtractor!!, "audio/")
                    if (idx >= 0) {
                        audioSrcTrackIndex = idx
                        audioTrackFormat = audioExtractor.getTrackFormat(idx)
                        audioSourceIsPreTrimmed = true
                    }
                }
                if (audioTrackFormat == null && probe.audioFormat != null) {
                    audioExtractor?.setDataSource(appContext, sourceUri, null)
                    audioSrcTrackIndex = probe.audioTrackIndex
                    audioTrackFormat = probe.audioFormat
                    audioSourceIsPreTrimmed = false
                }
            }

            fun startMuxerIfReady() {
                if (muxerStarted || muxerVideoTrack < 0) return
                val af = audioTrackFormat
                if (wantsAudio && af != null && muxerAudioTrack < 0) {
                    muxerAudioTrack = muxer.addTrack(af)
                }
                muxer.start()
                muxerStarted = true
                if (wantsAudio && audioExtractor != null && !audioPrepared && audioSrcTrackIndex >= 0) {
                    audioExtractor.selectTrack(audioSrcTrackIndex)
                    if (!audioSourceIsPreTrimmed && trimStartUs > 0L) {
                        audioExtractor.seekTo(trimStartUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    }
                    audioPrepared = true
                }
            }

            fun interleaveAudioUpTo(outVideoPtsUs: Long) {
                if (audioDone || !muxerStarted || muxerAudioTrack < 0 || audioExtractor == null || audioBuffer == null) return
                while (true) {
                    val sampleTimeUs = audioExtractor.sampleTime
                    if (sampleTimeUs < 0L) {
                        audioDone = true
                        return
                    }
                    val mappedPtsUs = if (audioSourceIsPreTrimmed) sampleTimeUs else (sampleTimeUs - trimStartUs)
                    if (!audioSourceIsPreTrimmed && sampleTimeUs < trimStartUs) {
                        audioExtractor.advance()
                        continue
                    }
                    if (!audioSourceIsPreTrimmed && sampleTimeUs > trimEndUs) {
                        audioDone = true
                        return
                    }
                    if (mappedPtsUs > outVideoPtsUs) return
                    val size = audioExtractor.readSampleData(audioBuffer, 0)
                    if (size < 0) {
                        audioDone = true
                        return
                    }
                    audioInfo.offset = 0
                    audioInfo.size = size
                    audioInfo.presentationTimeUs = mappedPtsUs.coerceAtLeast(0L)
                    audioInfo.flags = audioExtractor.sampleFlags
                    muxer.writeSampleData(muxerAudioTrack, audioBuffer, audioInfo)
                    audioExtractor.advance()
                }
            }

            val encInfo = MediaCodec.BufferInfo()
            val decInfo = MediaCodec.BufferInfo()
            val texMatrix = FloatArray(16)
            val uvOutMatrix = FloatArray(16)
            val uvScratch = FloatArray(16)
            var inputDone = false
            var decoderDone = false
            var encoderDone = false
            var lastOverlayKey = ""
            val dateText = if (editingState.filterState.dateStampEnabled) {
                editingState.filterState.dateStampConfig.resolveDisplayText(
                    captureTimestampMs = recordingTimestampMs,
                    deviceCameraName = cameraLabel,
                    gpsCoordsText = gpsText,
                )
            } else {
                ""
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
                currentCoroutineContext().ensureActive()

                if (!inputDone) {
                    val inIdx = decoder.dequeueInputBuffer(TIMEOUT_US)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)!!
                        val sampleSize = videoExtractor.readSampleData(inBuf, 0)
                        val ptsUs = videoExtractor.sampleTime
                        if (sampleSize < 0 || ptsUs > trimEndUs) {
                            decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(inIdx, 0, sampleSize, ptsUs, 0)
                            videoExtractor.advance()
                        }
                    }
                }

                if (!decoderDone) {
                    val decIdx = decoder.dequeueOutputBuffer(decInfo, TIMEOUT_US)
                    if (decIdx >= 0) {
                        val ptsUs = decInfo.presentationTimeUs
                        val eos = (decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        val inTrimRange = decInfo.size != 0 && ptsUs >= trimStartUs && ptsUs <= trimEndUs
                        decoder.releaseOutputBuffer(decIdx, inTrimRange)
                        if (inTrimRange) {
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
                                VideoProbe.buildOesUvTransform(
                                    texMatrix = texMatrix,
                                    rotationDegrees = probe.rotationDegrees,
                                    cropScaleX = outSpec.cropScaleX,
                                    cropScaleY = outSpec.cropScaleY,
                                    outMatrix = uvOutMatrix,
                                    scratchMatrix = uvScratch,
                                )
                                val outPtsUs = (ptsUs - trimStartUs).coerceAtLeast(0L)
                                filterEngine.renderExternalTextureForTarget(
                                    textureId = eglState.oesTextureId,
                                    transformMatrix = uvOutMatrix,
                                    width = outSpec.width,
                                    height = outSpec.height,
                                    timestampNanos = outPtsUs * 1000L,
                                    isVideoTarget = true,
                                )

                                if (hasOverlays && overlayRenderer != null && overlayBitmap != null) {
                                    val timerText = if (editingState.timerStampEnabled) {
                                        editingState.timerStampConfig.resolveDisplayText(
                                            rawVideoPositionMs = ptsUs / 1000L,
                                            trimStartMs = trimStartMs,
                                        )
                                    } else {
                                        ""
                                    }
                                    val key = VideoOverlayRenderer.buildOverlayKey(
                                        dateStampEnabled = editingState.filterState.dateStampEnabled,
                                        dateText = dateText,
                                        dateConfig = editingState.filterState.dateStampConfig,
                                        timerStampEnabled = editingState.timerStampEnabled,
                                        timerText = timerText,
                                        timerConfig = editingState.timerStampConfig,
                                    )
                                    if (key != lastOverlayKey) {
                                        VideoOverlayRenderer.renderInto(
                                            bitmap = overlayBitmap,
                                            dateStampEnabled = editingState.filterState.dateStampEnabled,
                                            dateText = dateText,
                                            dateConfig = editingState.filterState.dateStampConfig,
                                            timerStampEnabled = editingState.timerStampEnabled,
                                            timerText = timerText,
                                            timerConfig = editingState.timerStampConfig,
                                        )
                                        overlayRenderer.uploadOverlay(overlayBitmap)
                                        lastOverlayKey = key
                                    }
                                    overlayRenderer.drawOverlay(outSpec.width, outSpec.height)
                                }

                                eglState.swapWithTimestamp(outPtsUs * 1000L)
                                onProgress(((ptsUs - trimStartUs).toFloat() / spanUs.toFloat()).coerceIn(0f, 0.98f))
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
            runCatching { overlayRenderer?.release() }
            runCatching { filterEngine?.release() }
            runCatching { overlayBitmap?.recycle() }
            runCatching { eglState?.release() }
            if (muxer != null) {
                if (muxerStarted) runCatching { muxer.stop() }
                runCatching { muxer.release() }
            }
            scaledAudioFile?.delete()
        }
    }

    /**
     * Decodes trimmed source audio -> applies linear gain with clamping -> encodes AAC-LC to a temp MP4
     * so volume adjustments stay crisp and in sync without touching video frame timing.
     */
    private suspend fun reencodeAudioWithGain(
        sourceUri: Uri,
        probe: VideoProbeInfo,
        trimStartUs: Long,
        trimEndUs: Long,
        gain: Float,
    ): File {
        val outFile = File.createTempFile("luma_audio_", ".mp4", appContext.cacheDir)
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        try {
            extractor.setDataSource(appContext, sourceUri, null)
            extractor.selectTrack(probe.audioTrackIndex)
            if (trimStartUs > 0L) {
                extractor.seekTo(trimStartUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }
            val srcFmt = probe.audioFormat ?: error("Missing audio format")
            val srcMime = srcFmt.getString(MediaFormat.KEY_MIME) ?: error("Missing audio MIME")
            val sampleRate = if (srcFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) srcFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44_100
            val channels = if (srcFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) srcFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
            val bitRate = if (srcFmt.containsKey(MediaFormat.KEY_BIT_RATE)) srcFmt.getInteger(MediaFormat.KEY_BIT_RATE).coerceIn(64_000, 192_000) else 128_000

            decoder = MediaCodec.createDecoderByType(srcMime)
            decoder.configure(srcFmt, null, null, 0)
            decoder.start()

            val encFmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
            }
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            encoder.configure(encFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()

            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var muxerTrack = -1
            val decInfo = MediaCodec.BufferInfo()
            val encInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var decoderDone = false
            var encoderDone = false

            while (!encoderDone) {
                currentCoroutineContext().ensureActive()
                if (!inputDone) {
                    val inIdx = decoder.dequeueInputBuffer(TIMEOUT_US)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)!!
                        val size = extractor.readSampleData(inBuf, 0)
                        val ptsUs = extractor.sampleTime
                        if (size < 0 || ptsUs > trimEndUs) {
                            decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(inIdx, 0, size, ptsUs, 0)
                            extractor.advance()
                        }
                    }
                }

                if (!decoderDone) {
                    val decIdx = decoder.dequeueOutputBuffer(decInfo, TIMEOUT_US)
                    if (decIdx >= 0) {
                        val eos = (decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        val decBuf = decoder.getOutputBuffer(decIdx)
                        val inRange = decBuf != null && decInfo.size > 0 && decInfo.presentationTimeUs >= trimStartUs && decInfo.presentationTimeUs <= trimEndUs
                        if (inRange && decBuf != null) {
                            val encInIdx = encoder.dequeueInputBuffer(TIMEOUT_US)
                            if (encInIdx >= 0) {
                                val encInBuf = encoder.getInputBuffer(encInIdx)!!
                                encInBuf.clear()
                                encInBuf.order(ByteOrder.LITTLE_ENDIAN)
                                decBuf.order(ByteOrder.LITTLE_ENDIAN)
                                decBuf.position(decInfo.offset)
                                decBuf.limit(decInfo.offset + decInfo.size)
                                val sampleCount = decInfo.size / 2
                                var bytesWritten = 0
                                for (i in 0 until sampleCount) {
                                    if (encInBuf.remaining() < 2) break
                                    val s = decBuf.short.toFloat() * gain
                                    val clamped = s.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                                    encInBuf.putShort(clamped)
                                    bytesWritten += 2
                                }
                                val outPtsUs = (decInfo.presentationTimeUs - trimStartUs).coerceAtLeast(0L)
                                encoder.queueInputBuffer(encInIdx, 0, bytesWritten, outPtsUs, 0)
                            }
                        }
                        decoder.releaseOutputBuffer(decIdx, false)
                        if (eos) {
                            decoderDone = true
                            val encInIdx = encoder.dequeueInputBuffer(TIMEOUT_US)
                            if (encInIdx >= 0) {
                                encoder.queueInputBuffer(encInIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            }
                        }
                    }
                }

                val encIdx = encoder.dequeueOutputBuffer(encInfo, TIMEOUT_US)
                when {
                    encIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (!muxerStarted) {
                            muxerTrack = muxer.addTrack(encoder.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                    }
                    encIdx >= 0 -> {
                        val outBuf = encoder.getOutputBuffer(encIdx)
                        if (outBuf != null && (encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && encInfo.size > 0 && muxerStarted) {
                            outBuf.position(encInfo.offset)
                            outBuf.limit(encInfo.offset + encInfo.size)
                            muxer.writeSampleData(muxerTrack, outBuf, encInfo)
                        }
                        encoder.releaseOutputBuffer(encIdx, false)
                        if ((encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            encoderDone = true
                        }
                    }
                }
            }
            return outFile
        } finally {
            runCatching { extractor.release() }
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            if (muxer != null) {
                if (muxerStarted) runCatching { muxer.stop() }
                runCatching { muxer.release() }
            }
        }
    }

    private fun findTrackIndex(extractor: MediaExtractor, prefix: String): Int {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith(prefix)) return i
        }
        return -1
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

    private class ExportEglSurface private constructor(
        private val display: EGLDisplay,
        private val context: EGLContext,
        private val surface: EGLSurface,
        val oesTextureId: Int,
    ) {
        fun swapWithTimestamp(ptsNs: Long) {
            EGLExt.eglPresentationTimeANDROID(display, surface, ptsNs)
            EGL14.eglSwapBuffers(display, surface)
        }

        fun release() {
            GLES20.glDeleteTextures(1, intArrayOf(oesTextureId), 0)
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread()
            EGL14.eglTerminate(display)
        }

        companion object {
            private const val EGL_RECORDABLE_ANDROID = 0x3142

            fun create(outputSurface: Surface): ExportEglSurface {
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

                val texIds = IntArray(1)
                GLES20.glGenTextures(1, texIds, 0)
                GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texIds[0])
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)

                return ExportEglSurface(display, ctx, eglSurf, texIds[0])
            }
        }
    }

    private companion object {
        const val TAG = "LumaVideoExporter"
        const val TIMEOUT_US = 10_000L
        const val COPY_BUFFER_BYTES = 512 * 1024
        const val AUDIO_BUFFER_BYTES = 256 * 1024
    }
}
