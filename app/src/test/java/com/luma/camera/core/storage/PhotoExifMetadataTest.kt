package com.luma.camera.core.storage

import com.luma.camera.core.permissions.LocationCoordinatesProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class PhotoExifMetadataTest {

    @Test
    fun parsesStandardExifDateTimeWithOffsetAndSubSec() {
        val ms = PhotoExifMetadata.parseExifDateTimeMs(
            dateTime = "2026:12:28 18:45:09",
            offsetTime = "+05:30",
            subSecTime = "25",
        )
        val cal = Calendar.getInstance(TimeZone.getTimeZone("GMT+05:30"))
        cal.set(2026, Calendar.DECEMBER, 28, 18, 45, 9)
        cal.set(Calendar.MILLISECOND, 250)
        assertEquals(cal.timeInMillis, ms)
    }

    @Test
    fun parsesExifDateTimeWithZuluOffsetAndDefaultZone() {
        val zuluMs = PhotoExifMetadata.parseExifDateTimeMs(
            dateTime = "2026:07:04 10:20:30",
            offsetTime = "Z",
        )
        val utc = Calendar.getInstance(TimeZone.getTimeZone("GMT"))
        utc.set(2026, Calendar.JULY, 4, 10, 20, 30)
        utc.set(Calendar.MILLISECOND, 0)
        assertEquals(utc.timeInMillis, zuluMs)

        val defaultZone = TimeZone.getTimeZone("GMT-04:00")
        val localMs = PhotoExifMetadata.parseExifDateTimeMs(
            dateTime = "2026:07:04 10:20:30",
            defaultTimeZone = defaultZone,
        )
        val local = Calendar.getInstance(defaultZone)
        local.set(2026, Calendar.JULY, 4, 10, 20, 30)
        local.set(Calendar.MILLISECOND, 0)
        assertEquals(local.timeInMillis, localMs)
    }

    @Test
    fun rejectsEmptyOrZeroExifDateTimes() {
        assertNull(PhotoExifMetadata.parseExifDateTimeMs(null))
        assertNull(PhotoExifMetadata.parseExifDateTimeMs(""))
        assertNull(PhotoExifMetadata.parseExifDateTimeMs("0000:00:00 00:00:00"))
        assertNull(PhotoExifMetadata.parseExifDateTimeMs("invalid"))
        assertNull(PhotoExifMetadata.parseExifDateTimeMs("2026:13:40 99:99:99"))
    }

    @Test
    fun formatsCameraLabelsWithoutDuplicateManufacturer() {
        assertEquals("VIVO V2502", LocationCoordinatesProvider.formatCameraLabel("vivo", "V2502"))
        assertEquals("GOOGLE PIXEL 9", LocationCoordinatesProvider.formatCameraLabel("Google", "Google Pixel 9"))
        assertEquals("RICOH GR III", LocationCoordinatesProvider.formatCameraLabel("", "Ricoh GR III"))
        assertEquals("", LocationCoordinatesProvider.formatCameraLabel("", ""))
    }
}
