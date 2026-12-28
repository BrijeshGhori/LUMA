package com.luma.camera.feature.video

import com.luma.camera.domain.model.AspectRatioOption
import com.luma.camera.domain.model.EditingState
import com.luma.camera.domain.model.TimerStampConfig
import com.luma.camera.domain.model.TimerStampFormat
import com.luma.camera.domain.model.TimerTimelineMode
import com.luma.camera.domain.model.TimerUpdateInterval
import com.luma.camera.domain.model.VideoEditingState
import com.luma.camera.domain.model.VideoExportQuality
import com.luma.camera.domain.model.VideoOutputSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoEditingModelsTest {

    @Test
    fun timerFormatsRenderAllModesCorrectly() {
        val elapsedMs = 3_723_456L // 01:02:03.456
        assertEquals("62:03", TimerStampConfig.formatTimer(elapsedMs, TimerStampFormat.MM_SS))
        assertEquals("01:02:03", TimerStampConfig.formatTimer(elapsedMs, TimerStampFormat.HH_MM_SS))
        assertEquals("62:03.456", TimerStampConfig.formatTimer(elapsedMs, TimerStampFormat.MM_SS_MS))
        assertEquals("01:02:03.456", TimerStampConfig.formatTimer(elapsedMs, TimerStampFormat.HH_MM_SS_MS))
    }

    @Test
    fun timerTimelineModeRespectsTrimStartAndQuantization() {
        val clipRelative = TimerStampConfig(
            prefix = "REC ",
            format = TimerStampFormat.MM_SS_MS,
            timelineMode = TimerTimelineMode.CLIP_RELATIVE,
            updateInterval = TimerUpdateInterval.EVERY_250MS,
        )
        assertEquals("REC 00:05.250", clipRelative.resolveDisplayText(rawVideoPositionMs = 15_390L, trimStartMs = 10_000L))

        val originalTimeline = clipRelative.copy(timelineMode = TimerTimelineMode.ORIGINAL_TIMELINE)
        assertEquals("REC 00:15.250", originalTimeline.resolveDisplayText(rawVideoPositionMs = 15_390L, trimStartMs = 10_000L))
    }

    @Test
    fun canStreamCopyOnlyForLosslessTrimAndMute() {
        val base = VideoEditingState(sourceDurationMs = 20_000L, trimStartMs = 2_000L, trimEndMs = 15_000L)
        assertTrue(base.canStreamCopy(sourceHasAudio = true))
        assertTrue(base.copy(isMuted = true).canStreamCopy(sourceHasAudio = true))

        assertFalse(base.copy(volume = 0.5f).canStreamCopy(sourceHasAudio = true))
        assertTrue(base.copy(volume = 0.5f).canStreamCopy(sourceHasAudio = false))
        assertFalse(base.copy(filterState = EditingState(exposure = 0.2f)).canStreamCopy(sourceHasAudio = true))
        assertFalse(base.copy(filterState = EditingState(dateStampEnabled = true)).canStreamCopy(sourceHasAudio = true))
        assertFalse(base.copy(timerStampEnabled = true).canStreamCopy(sourceHasAudio = true))
        assertFalse(base.copy(outputAspectRatio = AspectRatioOption.RATIO_2_39_1).canStreamCopy(sourceHasAudio = true))
        assertFalse(base.copy(exportQuality = VideoExportQuality.HD_720P).canStreamCopy(sourceHasAudio = true))
    }

    @Test
    fun dirtyStateDetectsTrimAudioOverlayAndFloatRestore() {
        val base = VideoEditingState(sourceDurationMs = 10_000L, trimStartMs = 0L, trimEndMs = 10_000L)
        assertFalse(base.hasChangesComparedTo(base))
        assertTrue(base.copy(trimStartMs = 1_000L).hasChangesComparedTo(base))
        assertTrue(base.copy(isMuted = true).hasChangesComparedTo(base))
        assertTrue(base.copy(timerStampEnabled = true).hasChangesComparedTo(base))
        assertFalse(base.copy(volume = 1f + 1e-6f).hasChangesComparedTo(base))
    }

    @Test
    fun outputSpecResolvesEvenDimensionsForAllAspectRatios() {
        val cinema = VideoOutputSpec.resolve(1920, 1080, AspectRatioOption.RATIO_2_39_1, VideoExportQuality.SOURCE)
        assertEquals(1920, cinema.width)
        assertEquals(804, cinema.height)
        assertEquals(0, cinema.width % 2)
        assertEquals(0, cinema.height % 2)

        val square = VideoOutputSpec.resolve(1080, 1920, AspectRatioOption.RATIO_1_1, VideoExportQuality.SOURCE)
        assertEquals(1080, square.width)
        assertEquals(1080, square.height)

        val downscaled = VideoOutputSpec.resolve(3840, 2160, null, VideoExportQuality.FHD_1080P)
        assertEquals(1920, downscaled.width)
        assertEquals(1080, downscaled.height)
    }
}
