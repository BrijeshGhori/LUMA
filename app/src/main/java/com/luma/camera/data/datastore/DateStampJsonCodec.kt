package com.luma.camera.data.datastore

import com.luma.camera.domain.model.DateStampAlignment
import com.luma.camera.domain.model.DateStampAnchor
import com.luma.camera.domain.model.DateStampCategory
import com.luma.camera.domain.model.DateStampConfig
import com.luma.camera.domain.model.DateStampFont
import com.luma.camera.domain.model.DateStampFormat
import com.luma.camera.domain.model.DateStampPreset
import com.luma.camera.domain.model.DateStampSourceMode
import com.luma.camera.domain.model.DateStampWeight
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lightweight JSON serializer for [DateStampConfig] and user-saved [DateStampPreset] lists
 * using Android's built-in `org.json` (zero extra dependencies).
 */
object DateStampJsonCodec {

    fun encodeConfig(c: DateStampConfig): String = configToJson(c).toString()

    fun decodeConfig(json: String?): DateStampConfig {
        if (json.isNullOrBlank()) return DateStampConfig()
        return runCatching { jsonToConfig(JSONObject(json)) }.getOrDefault(DateStampConfig())
    }

    fun encodePresets(presets: List<DateStampPreset>): String {
        val array = JSONArray()
        presets.forEach { preset ->
            array.put(
                JSONObject().apply {
                    put("id", preset.id)
                    put("name", preset.name)
                    put("category", preset.category.name)
                    put("config", configToJson(preset.config))
                },
            )
        }
        return array.toString()
    }

    fun decodePresets(json: String?): List<DateStampPreset> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(json)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id")
                    val name = obj.optString("name")
                    val configObj = obj.optJSONObject("config") ?: continue
                    if (id.isBlank() || name.isBlank()) continue
                    add(
                        DateStampPreset(
                            id = id,
                            name = name,
                            category = DateStampCategory.CUSTOM,
                            config = jsonToConfig(configObj),
                            isUserSaved = true,
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun configToJson(c: DateStampConfig): JSONObject = JSONObject().apply {
        put("presetId", c.presetId)
        put("sourceMode", c.sourceMode.name)
        put("format", c.format.name)
        put("customText", c.customText)
        put("uppercaseText", c.uppercaseText)
        put("includeCameraName", c.includeCameraName)
        put("cameraNameOverride", c.cameraNameOverride)
        put("includeGps", c.includeGps)
        put("locationText", c.locationText)
        put("font", c.font.name)
        put("fontWeight", c.fontWeight.name)
        put("letterSpacingEm", c.letterSpacingEm.toDouble())
        put("textAlignment", c.textAlignment.name)
        put("textColorArgb", c.textColorArgb)
        put("fontSizeFraction", c.fontSizeFraction.toDouble())
        put("opacity", c.opacity.toDouble())
        put("rotationDegrees", c.rotationDegrees.toDouble())
        put("outlineEnabled", c.outlineEnabled)
        put("outlineColorArgb", c.outlineColorArgb)
        put("outlineWidthFraction", c.outlineWidthFraction.toDouble())
        put("shadowEnabled", c.shadowEnabled)
        put("shadowColorArgb", c.shadowColorArgb)
        put("shadowBlurFraction", c.shadowBlurFraction.toDouble())
        put("backgroundEnabled", c.backgroundEnabled)
        put("backgroundColorArgb", c.backgroundColorArgb)
        put("backgroundOpacity", c.backgroundOpacity.toDouble())
        put("backgroundCornerRadiusFraction", c.backgroundCornerRadiusFraction.toDouble())
        put("backgroundPaddingFraction", c.backgroundPaddingFraction.toDouble())
        put("anchor", c.anchor.name)
        put("offsetXFraction", c.offsetXFraction.toDouble())
        put("offsetYFraction", c.offsetYFraction.toDouble())
        put("marginFraction", c.marginFraction.toDouble())
    }

    private fun jsonToConfig(o: JSONObject): DateStampConfig {
        val d = DateStampConfig()
        return DateStampConfig(
            presetId = o.optString("presetId", d.presetId),
            sourceMode = o.optEnum("sourceMode", d.sourceMode),
            format = o.optEnum("format", d.format),
            customText = o.optString("customText", d.customText),
            uppercaseText = o.optBoolean("uppercaseText", d.uppercaseText),
            includeCameraName = o.optBoolean("includeCameraName", d.includeCameraName),
            cameraNameOverride = o.optString("cameraNameOverride", d.cameraNameOverride),
            includeGps = o.optBoolean("includeGps", false),
            locationText = o.optString("locationText", d.locationText),
            font = o.optEnum("font", d.font),
            fontWeight = o.optEnum("fontWeight", d.fontWeight),
            letterSpacingEm = o.optDouble("letterSpacingEm", d.letterSpacingEm.toDouble()).toFloat(),
            textAlignment = o.optEnum("textAlignment", d.textAlignment),
            textColorArgb = o.optLong("textColorArgb", d.textColorArgb),
            fontSizeFraction = o.optDouble("fontSizeFraction", d.fontSizeFraction.toDouble()).toFloat(),
            opacity = o.optDouble("opacity", d.opacity.toDouble()).toFloat(),
            rotationDegrees = o.optDouble("rotationDegrees", d.rotationDegrees.toDouble()).toFloat(),
            outlineEnabled = o.optBoolean("outlineEnabled", d.outlineEnabled),
            outlineColorArgb = o.optLong("outlineColorArgb", d.outlineColorArgb),
            outlineWidthFraction = o.optDouble("outlineWidthFraction", d.outlineWidthFraction.toDouble()).toFloat(),
            shadowEnabled = o.optBoolean("shadowEnabled", d.shadowEnabled),
            shadowColorArgb = o.optLong("shadowColorArgb", d.shadowColorArgb),
            shadowBlurFraction = o.optDouble("shadowBlurFraction", d.shadowBlurFraction.toDouble()).toFloat(),
            backgroundEnabled = o.optBoolean("backgroundEnabled", d.backgroundEnabled),
            backgroundColorArgb = o.optLong("backgroundColorArgb", d.backgroundColorArgb),
            backgroundOpacity = o.optDouble("backgroundOpacity", d.backgroundOpacity.toDouble()).toFloat(),
            backgroundCornerRadiusFraction = o.optDouble("backgroundCornerRadiusFraction", d.backgroundCornerRadiusFraction.toDouble()).toFloat(),
            backgroundPaddingFraction = o.optDouble("backgroundPaddingFraction", d.backgroundPaddingFraction.toDouble()).toFloat(),
            anchor = o.optEnum("anchor", d.anchor),
            offsetXFraction = o.optDouble("offsetXFraction", d.offsetXFraction.toDouble()).toFloat(),
            offsetYFraction = o.optDouble("offsetYFraction", d.offsetYFraction.toDouble()).toFloat(),
            marginFraction = o.optDouble("marginFraction", d.marginFraction.toDouble()).toFloat(),
        )
    }

    private inline fun <reified T : Enum<T>> JSONObject.optEnum(key: String, fallback: T): T {
        val raw = optString(key)
        if (raw.isBlank()) return fallback
        return runCatching { enumValueOf<T>(raw) }.getOrDefault(fallback)
    }
}
