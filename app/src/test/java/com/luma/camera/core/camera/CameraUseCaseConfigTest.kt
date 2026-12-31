package com.luma.camera.core.camera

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
            buildSelectableVideoQualitiesFromOptions(setOf(VideoQualityOption.UHD_4K, VideoQualityOption.FHD_1080P)),
        )
        assertEquals(
            listOf(VideoQualityOption.FHD_1080P),
            buildSelectableVideoQualitiesFromOptions(setOf(VideoQualityOption.FHD_1080P)),
        )
        assertEquals(
            listOf(VideoQualityOption.FHD_1080P),
            buildSelectableVideoQualitiesFromOptions(emptySet()),
        )
    }

    @Test
    fun `resolveActiveQualityLabel falls back cleanly when 4K unavailable`() {
        assertEquals(
            "1080p",
            resolveActiveQualityLabelFromOptions(VideoQualityOption.UHD_4K, setOf(VideoQualityOption.FHD_1080P), hasHdFallback = true),
        )
        assertEquals(
            "4K",
            resolveActiveQualityLabelFromOptions(VideoQualityOption.UHD_4K, setOf(VideoQualityOption.UHD_4K, VideoQualityOption.FHD_1080P)),
        )
        assertEquals(
            "720p",
            resolveActiveQualityLabelFromOptions(VideoQualityOption.UHD_4K, emptySet(), hasHdFallback = true),
        )
    }

    @Test
    fun `resolveSupportedFpsOptions detects 60fps only when hardware reports it`() {
        assertEquals(
            listOf(VideoFpsOption.FPS_30),
            resolveSupportedFpsOptionsFromBounds(listOf(30, 30)),
        )
        assertEquals(
            listOf(VideoFpsOption.FPS_30, VideoFpsOption.FPS_60),
            resolveSupportedFpsOptionsFromBounds(listOf(30, 60)),
        )
    }
}
