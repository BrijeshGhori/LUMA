package com.luma.camera.core.video

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.opengl.Matrix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class VideoProbeInfo(
    val videoTrackIndex: Int,
    val audioTrackIndex: Int,
    val videoFormat: MediaFormat,
    val audioFormat: MediaFormat?,
    val width: Int,
    val height: Int,
    val rotationDegrees: Int,
    val durationMs: Long,
    val frameRate: Int,
    val sourceBitRate: Int,
) {
    val hasAudio: Boolean get() = audioTrackIndex >= 0 && audioFormat != null

    val displayWidth: Int
        get() = if (rotationDegrees == 90 || rotationDegrees == 270) height else width

    val displayHeight: Int
        get() = if (rotationDegrees == 90 || rotationDegrees == 270) width else height
}

object VideoProbe {

    fun probe(context: Context, uri: Uri): VideoProbeInfo? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(context.applicationContext, uri, null)
            var videoIndex = -1
            var audioIndex = -1
            var videoFormat: MediaFormat? = null
            var audioFormat: MediaFormat? = null
            var durationUs = 0L

            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") && videoIndex == -1) {
                    videoIndex = i
                    videoFormat = fmt
                    if (fmt.containsKey(MediaFormat.KEY_DURATION)) {
                        durationUs = maxOf(durationUs, fmt.getLong(MediaFormat.KEY_DURATION))
                    }
                } else if (mime.startsWith("audio/") && audioIndex == -1) {
                    audioIndex = i
                    audioFormat = fmt
                }
            }
            val vf = videoFormat ?: return null
            val width = vf.getInteger(MediaFormat.KEY_WIDTH)
            val height = vf.getInteger(MediaFormat.KEY_HEIGHT)
            val rotation = if (vf.containsKey(MediaFormat.KEY_ROTATION)) {
                ((vf.getInteger(MediaFormat.KEY_ROTATION) % 360) + 360) % 360
            } else {
                0
            }
            val fps = if (vf.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                vf.getInteger(MediaFormat.KEY_FRAME_RATE).coerceIn(15, 60)
            } else {
                30
            }
            val bitRate = if (vf.containsKey(MediaFormat.KEY_BIT_RATE)) {
                vf.getInteger(MediaFormat.KEY_BIT_RATE)
            } else {
                0
            }

            VideoProbeInfo(
                videoTrackIndex = videoIndex,
                audioTrackIndex = audioIndex,
                videoFormat = vf,
                audioFormat = audioFormat,
                width = width,
                height = height,
                rotationDegrees = rotation,
                durationMs = (durationUs / 1000L).coerceAtLeast(0L),
                frameRate = fps,
                sourceBitRate = bitRate,
            )
        } catch (_: Exception) {
            null
        } finally {
            runCatching { extractor.release() }
        }
    }

    /**
     * Generates lightweight thumbnail frames for the Video Studio trim timeline.
     * Decodes only [count] downscaled frames incrementally so memory stays tiny even for long clips.
     */
    suspend fun generateThumbnails(
        context: Context,
        uri: Uri,
        durationMs: Long,
        count: Int = 10,
        targetHeightPx: Int = 112,
    ): List<Bitmap> = withContext(Dispatchers.IO) {
        if (durationMs <= 0L || count <= 0) return@withContext emptyList()
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context.applicationContext, uri)
            val result = mutableListOf<Bitmap>()
            val safeCount = count.coerceIn(1, 16)
            for (i in 0 until safeCount) {
                val fraction = if (safeCount == 1) 0f else i.toFloat() / (safeCount - 1).toFloat()
                val timeUs = (durationMs * 1000L * fraction).toLong().coerceAtLeast(0L)
                val frame = runCatching {
                    retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }.getOrNull() ?: continue
                val scale = targetHeightPx.toFloat() / frame.height.coerceAtLeast(1).toFloat()
                val scaledW = (frame.width * scale).toInt().coerceAtLeast(48)
                val thumb = Bitmap.createScaledBitmap(frame, scaledW, targetHeightPx, true)
                if (thumb !== frame) frame.recycle()
                result.add(thumb)
            }
            result
        } catch (_: Exception) {
            emptyList()
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * Builds `texMatrix * R(+rotationDegrees) * S(cropScaleX, cropScaleY)` centered at `(0.5, 0.5)`
     * so `LumaFilterEngine` renders upright, center-cropped frames using the exact same OES shader
     * for both live preview and offline export.
     */
    fun buildOesUvTransform(
        texMatrix: FloatArray,
        rotationDegrees: Int,
        cropScaleX: Float,
        cropScaleY: Float,
        outMatrix: FloatArray,
        scratchMatrix: FloatArray,
    ) {
        Matrix.setIdentityM(scratchMatrix, 0)
        Matrix.translateM(scratchMatrix, 0, 0.5f, 0.5f, 0f)
        if (rotationDegrees != 0) {
            Matrix.rotateM(scratchMatrix, 0, rotationDegrees.toFloat(), 0f, 0f, 1f)
        }
        Matrix.scaleM(scratchMatrix, 0, cropScaleX, cropScaleY, 1f)
        Matrix.translateM(scratchMatrix, 0, -0.5f, -0.5f, 0f)
        Matrix.multiplyMM(outMatrix, 0, texMatrix, 0, scratchMatrix, 0)
    }
}
