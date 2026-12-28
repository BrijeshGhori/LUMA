package com.luma.camera.core.camera

import android.util.Range
import androidx.camera.video.Quality
import com.luma.camera.domain.model.VideoFpsOption
import com.luma.camera.domain.model.VideoQualityOption
import org.junit.Assert.assertEquals
import org.junit.Test

class CameraUseCaseConfigTest {

    @Test
    fun `buildQuickZoomStops includes ultrawide and telephoto only when supported`() {
        assertEquals(listOf(1f), buildQuickZoomStops(1f, 1f))
        assertEquals(listOf(1f, 2f), buildQuickZoomStops(1f, 3f))
        assertEquals(listOf(0.6f, 1f, 2f, 5f), buildQuickZoomStops(0.6f, 8f))
    }

    @Test
    fun `buildSelectableVideoQualities exposes only 4K and 1080p`() {
        assertEquals(
            listOf(VideoQualityOption.UHD_4K, VideoQualityOption.FHD_1080P),
            buildSelectableVideoQualities(listOf(Quality.UHD, Quality.FHD, Quality.HD, Quality.SD)),
        )
        assertEquals(
            listOf(VideoQualityOption.FHD_1080P),
            buildSelectableVideoQualities(listOf(Quality.FHD, Quality.HD)),
        )
    }

    @Test
    fun `resolveActiveQualityLabel falls back cleanly when 4K unavailable`() {
        assertEquals(
            "1080p",
            resolveActiveQualityLabel(VideoQualityOption.UHD_4K, listOf(Quality.FHD, Quality.HD)),
        )
        assertEquals(
            "4K",
            resolveActiveQualityLabel(VideoQualityOption.UHD_4K, listOf(Quality.UHD, Quality.FHD)),
        )
    }

    @Test
    fun `resolveSupportedFpsOptions detects 60fps only when hardware reports it`() {
        assertEquals(
            listOf(VideoFpsOption.FPS_30),
            resolveSupportedFpsOptions(arrayOf(Range(15, 30), Range(30, 30))),
        )
        assertEquals(
            listOf(VideoFpsOption.FPS_30, VideoFpsOption.FPS_60),
            resolveSupportedFpsOptions(arrayOf(Range(30, 30), Range(60, 60))),
        )
    }
}
