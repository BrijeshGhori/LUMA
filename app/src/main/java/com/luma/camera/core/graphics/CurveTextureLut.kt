package com.luma.camera.core.graphics

import android.opengl.GLES20
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * OpenGL ES 2.0 helper uploading `256×1` RGBA8888 1D RGB curve LUTs (1 KB VRAM).
 * Uses `GL_TEXTURE_2D` with `GL_LINEAR` + `GL_CLAMP_TO_EDGE` for universal compatibility.
 */
object CurveTextureLut {

    fun uploadCurveLut(rgbaBytes: ByteArray): Int {
        val buffer = ByteBuffer.allocateDirect(rgbaBytes.size)
            .order(ByteOrder.nativeOrder())
            .apply {
                put(rgbaBytes)
                position(0)
            }
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val texId = ids[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            GLES20.GL_RGBA,
            ProColorMath.CURVE_LUT_SIZE,
            1,
            0,
            GLES20.GL_RGBA,
            GLES20.GL_UNSIGNED_BYTE,
            buffer,
        )
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        return texId
    }

    fun updateCurveLut(textureId: Int, rgbaBytes: ByteArray) {
        if (textureId == 0) return
        val buffer = ByteBuffer.allocateDirect(rgbaBytes.size)
            .order(ByteOrder.nativeOrder())
            .apply {
                put(rgbaBytes)
                position(0)
            }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLES20.glTexSubImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            0,
            0,
            ProColorMath.CURVE_LUT_SIZE,
            1,
            GLES20.GL_RGBA,
            GLES20.GL_UNSIGNED_BYTE,
            buffer,
        )
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }

    fun deleteTexture(textureId: Int) {
        if (textureId != 0) {
            GLES20.glDeleteTextures(1, intArrayOf(textureId), 0)
        }
    }
}
