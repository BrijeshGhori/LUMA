package com.luma.camera.feature.datestamp

import com.luma.camera.core.permissions.LocationCoordinatesProvider
import com.luma.camera.domain.model.DateStampAnchor
import com.luma.camera.domain.model.DateStampCategory
import com.luma.camera.domain.model.DateStampConfig
import com.luma.camera.domain.model.DateStampFormat
import com.luma.camera.domain.model.DateStampSourceMode
import com.luma.camera.domain.model.EditingState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class DateStampModelsTest {

    private fun sampleTimestampMs(): Long {
        val cal = Calendar.getInstance(TimeZone.getDefault())
        cal.set(2026, Calendar.DECEMBER, 28, 18, 45, 9)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    @Test
    fun catalogHasAtLeastTwentyUniquePresetsAcrossAllBuiltInCategories() {
        val presets = DateStampCatalog.presets
        assertTrue("Expected >= 20 presets, got ${presets.size}", presets.size >= 20)

        val ids = presets.map { it.id }
        assertEquals("Preset IDs must be unique", ids.size, ids.toSet().size)

        val requiredCategories = DateStampCategory.entries.filter { it != DateStampCategory.CUSTOM }.toSet()
        val presentCategories = presets.map { it.category }.toSet()
        assertEquals(requiredCategories, presentCategories)
    }

    @Test
    fun everyPresetMatchesItsOwnIdAndSafeDefaults() {
        for (preset in DateStampCatalog.presets) {
            assertEquals("presetId mismatch for ${preset.id}", preset.id, preset.config.presetId)
            assertFalse("GPS must default to false for ${preset.id}", preset.config.includeGps)
            assertTrue(preset.config.opacity in 0.1f..1f)
            assertTrue(preset.config.fontSizeFraction in 0.01f..0.1f)
            assertTrue(preset.config.marginFraction in 0f..0.2f)
        }
    }

    @Test
    fun dateStampFormatsRenderCaptureTimestampCorrectly() {
        val ts = sampleTimestampMs()
        assertEquals(
            "28/12/2026",
            DateStampConfig(format = DateStampFormat.DD_MM_YYYY).resolveDisplayText(captureTimestampMs = ts),
        )
        assertEquals(
            "12/28/2026",
            DateStampConfig(format = DateStampFormat.MM_DD_YYYY).resolveDisplayText(captureTimestampMs = ts),
        )
        assertEquals(
            "2026/12/28",
            DateStampConfig(format = DateStampFormat.YYYY_MM_DD).resolveDisplayText(captureTimestampMs = ts),
        )
        assertEquals(
            "28-12-2026",
            DateStampConfig(format = DateStampFormat.DD_DASH_MM_YYYY).resolveDisplayText(captureTimestampMs = ts),
        )
        assertEquals(
            "2026-12-28",
            DateStampConfig(format = DateStampFormat.YYYY_DASH_MM_DD).resolveDisplayText(captureTimestampMs = ts),
        )
        assertEquals(
            "28 DEC 2026",
            DateStampConfig(format = DateStampFormat.DD_MMM_YYYY, uppercaseText = true)
                .resolveDisplayText(captureTimestampMs = ts),
        )
        assertEquals(
            "DEC 28, 2026",
            DateStampConfig(format = DateStampFormat.MMM_DD_COMMA_YYYY, uppercaseText = true)
                .resolveDisplayText(captureTimestampMs = ts),
        )
        assertEquals(
            "28.12.26",
            DateStampConfig(format = DateStampFormat.DD_DOT_MM_YY).resolveDisplayText(captureTimestampMs = ts),
        )
        assertEquals(
            "18:45",
            DateStampConfig(format = DateStampFormat.HH_MM).resolveDisplayText(captureTimestampMs = ts),
        )
        assertEquals(
            "18:45:09",
            DateStampConfig(format = DateStampFormat.HH_MM_SS).resolveDisplayText(captureTimestampMs = ts),
        )
        assertEquals(
            "06:45 PM",
            DateStampConfig(format = DateStampFormat.TIME_12H, uppercaseText = true)
                .resolveDisplayText(captureTimestampMs = ts),
        )
        assertEquals(
            "28/12/2026 18:45",
            DateStampConfig(format = DateStampFormat.DATE_TIME_24H).resolveDisplayText(captureTimestampMs = ts),
        )
    }

    @Test
    fun customTextModeWorksAndNowModeIsRemoved() {
        val captureTs = sampleTimestampMs()
        assertEquals(
            listOf(DateStampSourceMode.CAPTURE_DATE, DateStampSourceMode.CUSTOM_TEXT),
            DateStampSourceMode.entries,
        )

        val custom = DateStampConfig(
            sourceMode = DateStampSourceMode.CUSTOM_TEXT,
            customText = "Kyoto Trip '26",
            uppercaseText = true,
        )
        assertEquals("Kyoto Trip '26", custom.resolveDisplayText(captureTs))
    }

    @Test
    fun metadataRespectsGpsOptInAndCameraName() {
        val ts = sampleTimestampMs()
        val gpsOff = DateStampConfig(
            format = DateStampFormat.DD_MM_YYYY,
            includeGps = false,
            includeCameraName = true,
        ).resolveDisplayText(
            captureTimestampMs = ts,
            deviceCameraName = "LUMA TEST CAM",
            gpsCoordsText = "35.6762°N 139.6503°E",
        )
        assertEquals("28/12/2026\nLUMA TEST CAM", gpsOff)

        val gpsOn = DateStampConfig(
            format = DateStampFormat.DD_MM_YYYY,
            includeGps = true,
            includeCameraName = true,
        ).resolveDisplayText(
            captureTimestampMs = ts,
            deviceCameraName = "LUMA TEST CAM",
            gpsCoordsText = "35.6762°N 139.6503°E",
        )
        assertEquals("28/12/2026\nLUMA TEST CAM · 35.6762°N 139.6503°E", gpsOn)
    }

    @Test
    fun approxEqualsAndEditingStateDirtyDetectionTrackDateStampChanges() {
        val base = EditingState(dateStampEnabled = true)
        val tweaked = base.copy(
            dateStampConfig = base.dateStampConfig.copy(
                anchor = DateStampAnchor.TOP_LEFT,
                offsetXFraction = 0.12f,
            ),
        )
        assertTrue(tweaked.hasChangesComparedTo(base))

        val restored = tweaked.copy(
            dateStampConfig = tweaked.dateStampConfig.copy(
                anchor = base.dateStampConfig.anchor,
                offsetXFraction = base.dateStampConfig.offsetXFraction + 1e-6f,
            ),
        )
        assertFalse(restored.hasChangesComparedTo(base))
    }

    @Test
    fun editingStateRoundTripsDateStampConfigThroughFilterParameters() {
        val customConfig = DateStampCatalog.presets[5].config.copy(
            customText = "Summer Film",
            includeCameraName = true,
            rotationDegrees = -4.5f,
        )
        val original = EditingState(
            presetId = "original",
            dateStampEnabled = true,
            dateStampConfig = customConfig,
        )
        val roundTripped = EditingState.fromFilterParameters(original.toFilterParameters())
        assertTrue(roundTripped.dateStampEnabled)
        assertTrue(roundTripped.dateStampConfig.approxEquals(customConfig))
    }

    @Test
    fun coordinateFormatterFormatsAllHemispheres() {
        assertEquals("35.6762°N 139.6503°E", LocationCoordinatesProvider.formatLatLon(35.6762, 139.6503))
        assertEquals("33.8688°S 151.2093°E", LocationCoordinatesProvider.formatLatLon(-33.8688, 151.2093))
        assertEquals("40.7128°N 74.0060°W", LocationCoordinatesProvider.formatLatLon(40.7128, -74.0060))
        assertEquals("22.9068°S 43.1729°W", LocationCoordinatesProvider.formatLatLon(-22.9068, -43.1729))
    }
}
