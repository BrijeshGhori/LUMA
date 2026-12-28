package com.luma.camera.core.storage

import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Actual capture metadata extracted from a photo's EXIF headers.
 * Used by the photo editor preview and export so stamps reflect the photo's real
 * capture timestamp, GPS coordinates, and camera model instead of current device state.
 */
data class PhotoExifMetadata(
    val captureTimestampMs: Long? = null,
    val gpsCoordinates: String? = null,
    val cameraLabel: String? = null,
) {
    companion object {
        /**
         * Parses an EXIF datetime string (e.g. `"2026:12:28 18:45:09"`) with optional
         * timezone offset (e.g. `"+05:30"` or `"Z"`) and sub-second digits (e.g. `"123"`).
         */
        fun parseExifDateTimeMs(
            dateTime: String?,
            offsetTime: String? = null,
            subSecTime: String? = null,
            defaultTimeZone: TimeZone = TimeZone.getDefault(),
        ): Long? {
            val raw = dateTime?.trim().orEmpty()
            if (raw.length < 19 || raw.startsWith("0000:00:00")) return null

            val formatter = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).apply {
                isLenient = false
                timeZone = parseExifTimeZone(offsetTime) ?: defaultTimeZone
            }
            val baseMs = runCatching { formatter.parse(raw.substring(0, 19))?.time }.getOrNull()
                ?: return null

            val subDigits = subSecTime?.trim()?.filter { it.isDigit() }.orEmpty()
            val millis = if (subDigits.isNotEmpty()) {
                subDigits.padEnd(3, '0').substring(0, 3).toLongOrNull() ?: 0L
            } else {
                0L
            }
            return baseMs + millis
        }

        private fun parseExifTimeZone(offsetTime: String?): TimeZone? {
            val raw = offsetTime?.trim().orEmpty()
            if (raw.isEmpty()) return null
            if (raw.equals("Z", ignoreCase = true)) return TimeZone.getTimeZone("GMT")
            val match = Regex("^([+-])(\\d{2}):?(\\d{2})$").matchEntire(raw) ?: return null
            val sign = match.groupValues[1]
            val hours = match.groupValues[2].toIntOrNull() ?: return null
            val mins = match.groupValues[3].toIntOrNull() ?: return null
            if (hours > 18 || mins > 59) return null
            return TimeZone.getTimeZone(String.format(Locale.US, "GMT%s%02d:%02d", sign, hours, mins))
        }
    }
}
