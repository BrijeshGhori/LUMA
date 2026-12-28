package com.luma.camera.data.datastore

import com.luma.camera.domain.model.AspectRatioOption
import com.luma.camera.domain.model.ColorGradeWheel
import com.luma.camera.domain.model.CompositionState
import com.luma.camera.domain.model.CropAspectPreset
import com.luma.camera.domain.model.CropRect
import com.luma.camera.domain.model.CurvePoint
import com.luma.camera.domain.model.DateStampAlignment
import com.luma.camera.domain.model.DateStampAnchor
import com.luma.camera.domain.model.DateStampConfig
import com.luma.camera.domain.model.DateStampFont
import com.luma.camera.domain.model.DateStampWeight
import com.luma.camera.domain.model.EditProject
import com.luma.camera.domain.model.EditingState
import com.luma.camera.domain.model.FilterFamily
import com.luma.camera.domain.model.FilterLookProfile
import com.luma.camera.domain.model.FrameCaptionPosition
import com.luma.camera.domain.model.FrameConfig
import com.luma.camera.domain.model.FrameStyle
import com.luma.camera.domain.model.FrameTexture
import com.luma.camera.domain.model.HistoryEntry
import com.luma.camera.domain.model.HslBandShift
import com.luma.camera.domain.model.HslMixer
import com.luma.camera.domain.model.LightLeakPreset
import com.luma.camera.domain.model.LightNode
import com.luma.camera.domain.model.LightNodeType
import com.luma.camera.domain.model.LumaBackupBundle
import com.luma.camera.domain.model.MediaType
import com.luma.camera.domain.model.OpticsState
import com.luma.camera.domain.model.RetouchPoint
import com.luma.camera.domain.model.RetouchState
import com.luma.camera.domain.model.RetouchStroke
import com.luma.camera.domain.model.RetouchTool
import com.luma.camera.domain.model.RgbCurves
import com.luma.camera.domain.model.ThreeWayColorGrading
import com.luma.camera.domain.model.TimerStampConfig
import com.luma.camera.domain.model.TimerStampFormat
import com.luma.camera.domain.model.TimerTimelineMode
import com.luma.camera.domain.model.TimerUpdateInterval
import com.luma.camera.domain.model.UserLook
import com.luma.camera.domain.model.VideoEditingState
import com.luma.camera.domain.model.VideoExportQuality
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lossless JSON codec built on Android's `org.json` (zero extra dependencies) for:
 * - [EditingState] (all Phase 1 Pro Color controls + Date Stamp config)
 * - [VideoEditingState] (nested filter state, trim, audio, timer stamp, output spec)
 * - [FilterLookProfile] & [UserLook]
 * - Named [HistoryEntry] lists
 * - Versioned [LumaBackupBundle] export/restore
 */
object EditingJsonCodec {

    fun encodeEditingState(s: EditingState): String = editingStateToJson(s).toString()

    fun decodeEditingState(json: String?): EditingState {
        if (json.isNullOrBlank()) return EditingState()
        return runCatching { jsonToEditingState(JSONObject(json)) }.getOrDefault(EditingState())
    }

    fun encodeVideoEditingState(s: VideoEditingState): String = JSONObject().apply {
        put("filterState", editingStateToJson(s.filterState))
        put("sourceDurationMs", s.sourceDurationMs)
        put("trimStartMs", s.trimStartMs)
        put("trimEndMs", s.trimEndMs)
        put("isMuted", s.isMuted)
        put("volume", s.volume.toDouble())
        put("timerStampEnabled", s.timerStampEnabled)
        put("timerStampConfig", timerConfigToJson(s.timerStampConfig))
        if (s.outputAspectRatio != null) put("outputAspectRatio", s.outputAspectRatio.name)
        put("exportQuality", s.exportQuality.name)
    }.toString()

    fun decodeVideoEditingState(json: String?): VideoEditingState {
        if (json.isNullOrBlank()) return VideoEditingState()
        return runCatching {
            val o = JSONObject(json)
            val filterState = o.optJSONObject("filterState")?.let { jsonToEditingState(it) } ?: EditingState()
            val arRaw = o.optString("outputAspectRatio").takeIf { it.isNotBlank() }
            val ar = arRaw?.let { runCatching { AspectRatioOption.valueOf(it) }.getOrNull() }
            VideoEditingState(
                filterState = filterState,
                sourceDurationMs = o.optLong("sourceDurationMs", 0L),
                trimStartMs = o.optLong("trimStartMs", 0L),
                trimEndMs = o.optLong("trimEndMs", 0L),
                isMuted = o.optBoolean("isMuted", false),
                volume = o.optDouble("volume", 1.0).toFloat(),
                timerStampEnabled = o.optBoolean("timerStampEnabled", false),
                timerStampConfig = o.optJSONObject("timerStampConfig")?.let { jsonToTimerConfig(it) } ?: TimerStampConfig(),
                outputAspectRatio = ar,
                exportQuality = o.optEnum("exportQuality", VideoExportQuality.SOURCE),
            )
        }.getOrDefault(VideoEditingState())
    }

    fun encodeLookProfile(p: FilterLookProfile): String = lookProfileToJson(p).toString()

    fun decodeLookProfile(json: String?): FilterLookProfile {
        if (json.isNullOrBlank()) return FilterLookProfile()
        return runCatching { jsonToLookProfile(JSONObject(json)) }.getOrDefault(FilterLookProfile())
    }

    fun encodeHistory(entries: List<HistoryEntry>): String {
        val array = JSONArray()
        entries.forEach { e ->
            array.put(
                JSONObject().apply {
                    put("id", e.id)
                    put("label", e.label)
                    put("timestampMs", e.timestampMs)
                    put("snapshotJson", e.snapshotJson)
                },
            )
        }
        return array.toString()
    }

    fun decodeHistory(json: String?): List<HistoryEntry> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(json)
            buildList {
                for (i in 0 until array.length()) {
                    val o = array.optJSONObject(i) ?: continue
                    val id = o.optString("id")
                    val label = o.optString("label")
                    val snap = o.optString("snapshotJson")
                    if (id.isNotBlank() && snap.isNotBlank()) {
                        add(
                            HistoryEntry(
                                id = id,
                                label = label.ifBlank { "Edit" },
                                timestampMs = o.optLong("timestampMs", 0L),
                                snapshotJson = snap,
                            ),
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun encodeTags(tags: List<String>): String {
        val array = JSONArray()
        tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct().forEach { array.put(it) }
        return array.toString()
    }

    fun decodeTags(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(json)
            buildList {
                for (i in 0 until array.length()) {
                    val tag = array.optString(i).trim()
                    if (tag.isNotEmpty()) add(tag)
                }
            }
        }.getOrDefault(emptyList())
    }

    fun encodeBackupBundle(bundle: LumaBackupBundle): String {
        val looksArr = JSONArray()
        bundle.userLooks.forEach { l ->
            looksArr.put(
                JSONObject().apply {
                    put("id", l.id)
                    put("name", l.name)
                    put("family", l.family.name)
                    put("description", l.description)
                    put("tags", JSONArray(l.tags))
                    put("basePresetId", l.basePresetId)
                    put("lookProfile", lookProfileToJson(l.lookProfile))
                    put("defaultIntensity", l.defaultIntensity.toDouble())
                    put("createdAtMs", l.createdAtMs)
                },
            )
        }
        val projectsArr = JSONArray()
        bundle.editProjects.forEach { p ->
            projectsArr.put(
                JSONObject().apply {
                    put("mediaId", p.mediaId)
                    put("mediaType", p.mediaType.name)
                    put("stateJson", p.stateJson)
                    put("baselineJson", p.baselineJson)
                    put("isDraft", p.isDraft)
                    put("activeHistoryIndex", p.activeHistoryIndex)
                    put("historyJson", encodeHistory(p.history))
                    put("updatedAtMs", p.updatedAtMs)
                },
            )
        }
        return JSONObject().apply {
            put("app", "LUMA")
            put("schemaVersion", bundle.schemaVersion)
            put("exportedAtMs", bundle.exportedAtMs)
            put("userLooks", looksArr)
            put("editProjects", projectsArr)
        }.toString(2)
    }

    fun decodeBackupBundle(rawJson: String?): Result<LumaBackupBundle> {
        if (rawJson.isNullOrBlank()) {
            return Result.failure(IllegalArgumentException("Backup file is empty."))
        }
        return runCatching {
            val root = JSONObject(rawJson)
            if (root.optString("app") != "LUMA") {
                throw IllegalArgumentException("Not a valid LUMA backup file.")
            }
            val schemaVersion = root.optInt("schemaVersion", 0)
            if (schemaVersion <= 0 || schemaVersion > LumaBackupBundle.CURRENT_SCHEMA_VERSION) {
                throw IllegalArgumentException("Unsupported backup version: $schemaVersion")
            }
            val looks = mutableListOf<UserLook>()
            val looksArr = root.optJSONArray("userLooks") ?: JSONArray()
            for (i in 0 until looksArr.length()) {
                val o = looksArr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                val name = o.optString("name")
                val lookObj = o.optJSONObject("lookProfile") ?: continue
                if (id.isBlank() || name.isBlank()) continue
                val tagsArr = o.optJSONArray("tags") ?: JSONArray()
                val tags = buildList {
                    for (t in 0 until tagsArr.length()) {
                        val v = tagsArr.optString(t).trim()
                        if (v.isNotEmpty()) add(v)
                    }
                }
                looks.add(
                    UserLook(
                        id = id,
                        name = name,
                        family = o.optEnum("family", FilterFamily.DAYLIGHT_NEGATIVE),
                        description = o.optString("description", ""),
                        tags = tags,
                        basePresetId = o.optString("basePresetId", EditingState.ORIGINAL_PRESET_ID),
                        lookProfile = jsonToLookProfile(lookObj),
                        defaultIntensity = o.optDouble("defaultIntensity", 1.0).toFloat(),
                        createdAtMs = o.optLong("createdAtMs", System.currentTimeMillis()),
                    ),
                )
            }
            val projects = mutableListOf<EditProject>()
            val projArr = root.optJSONArray("editProjects") ?: JSONArray()
            for (i in 0 until projArr.length()) {
                val o = projArr.optJSONObject(i) ?: continue
                val mediaId = o.optLong("mediaId", -1L)
                val stateJson = o.optString("stateJson")
                if (mediaId <= 0L || stateJson.isBlank()) continue
                projects.add(
                    EditProject(
                        mediaId = mediaId,
                        mediaType = o.optEnum("mediaType", MediaType.PHOTO),
                        stateJson = stateJson,
                        baselineJson = o.optString("baselineJson", stateJson),
                        isDraft = o.optBoolean("isDraft", false),
                        activeHistoryIndex = o.optInt("activeHistoryIndex", 0),
                        history = decodeHistory(o.optString("historyJson")),
                        updatedAtMs = o.optLong("updatedAtMs", System.currentTimeMillis()),
                    ),
                )
            }
            LumaBackupBundle(
                schemaVersion = schemaVersion,
                exportedAtMs = root.optLong("exportedAtMs", System.currentTimeMillis()),
                userLooks = looks,
                editProjects = projects,
            )
        }
    }

    private fun editingStateToJson(s: EditingState): JSONObject = JSONObject().apply {
        put("presetId", s.presetId)
        put("intensity", s.intensity.toDouble())
        put("exposure", s.exposure.toDouble())
        put("brightness", s.brightness.toDouble())
        put("contrast", s.contrast.toDouble())
        put("highlights", s.highlights.toDouble())
        put("shadows", s.shadows.toDouble())
        put("whites", s.whites.toDouble())
        put("blacks", s.blacks.toDouble())
        put("fade", s.fade.toDouble())
        put("saturation", s.saturation.toDouble())
        put("vibrance", s.vibrance.toDouble())
        put("temperature", s.temperature.toDouble())
        put("tint", s.tint.toDouble())
        put("sharpness", s.sharpness.toDouble())
        put("grain", s.grain.toDouble())
        put("grainSize", s.grainSize.toDouble())
        put("grainColor", s.grainColor.toDouble())
        put("vignette", s.vignette.toDouble())
        put("bloom", s.bloom.toDouble())
        put("halation", s.halation.toDouble())
        put("halationWarmth", s.halationWarmth.toDouble())
        put("chromaticAberration", s.chromaticAberration.toDouble())
        put("lightLeak", s.lightLeak.toDouble())
        put("dust", s.dust.toDouble())
        put("scratches", s.scratches.toDouble())
        put("lensDistortion", s.lensDistortion.toDouble())
        put("curves", curvesToJson(s.curves))
        put("hslMixer", hslToJson(s.hslMixer))
        put("colorGrading", gradingToJson(s.colorGrading))
        put("optics", opticsToJson(s.optics))
        put("retouch", retouchToJson(s.retouch))
        put("composition", compositionToJson(s.composition))
        put("frame", frameToJson(s.frame))
        put("dateStampEnabled", s.dateStampEnabled)
        put("dateStampConfig", DateStampJsonCodec.encodeConfig(s.dateStampConfig))
    }

    private fun jsonToEditingState(o: JSONObject): EditingState {
        val d = EditingState()
        return EditingState(
            presetId = o.optString("presetId", d.presetId),
            intensity = o.optDouble("intensity", d.intensity.toDouble()).toFloat(),
            exposure = o.optDouble("exposure", 0.0).toFloat(),
            brightness = o.optDouble("brightness", 0.0).toFloat(),
            contrast = o.optDouble("contrast", 0.0).toFloat(),
            highlights = o.optDouble("highlights", 0.0).toFloat(),
            shadows = o.optDouble("shadows", 0.0).toFloat(),
            whites = o.optDouble("whites", 0.0).toFloat(),
            blacks = o.optDouble("blacks", 0.0).toFloat(),
            fade = o.optDouble("fade", 0.0).toFloat(),
            saturation = o.optDouble("saturation", 0.0).toFloat(),
            vibrance = o.optDouble("vibrance", 0.0).toFloat(),
            temperature = o.optDouble("temperature", 0.0).toFloat(),
            tint = o.optDouble("tint", 0.0).toFloat(),
            sharpness = o.optDouble("sharpness", 0.0).toFloat(),
            grain = o.optDouble("grain", 0.0).toFloat(),
            grainSize = o.optDouble("grainSize", 0.0).toFloat(),
            grainColor = o.optDouble("grainColor", 0.0).toFloat(),
            vignette = o.optDouble("vignette", 0.0).toFloat(),
            bloom = o.optDouble("bloom", 0.0).toFloat(),
            halation = o.optDouble("halation", 0.0).toFloat(),
            halationWarmth = o.optDouble("halationWarmth", 0.0).toFloat(),
            chromaticAberration = o.optDouble("chromaticAberration", 0.0).toFloat(),
            lightLeak = o.optDouble("lightLeak", 0.0).toFloat(),
            dust = o.optDouble("dust", 0.0).toFloat(),
            scratches = o.optDouble("scratches", 0.0).toFloat(),
            lensDistortion = o.optDouble("lensDistortion", 0.0).toFloat(),
            curves = o.optJSONObject("curves")?.let { jsonToCurves(it) } ?: RgbCurves.IDENTITY,
            hslMixer = o.optJSONArray("hslMixer")?.let { jsonToHsl(it) } ?: HslMixer.NEUTRAL,
            colorGrading = o.optJSONObject("colorGrading")?.let { jsonToGrading(it) } ?: ThreeWayColorGrading.NEUTRAL,
            optics = o.optJSONObject("optics")?.let { jsonToOptics(it) } ?: OpticsState.NEUTRAL,
            retouch = o.optJSONObject("retouch")?.let { jsonToRetouch(it) } ?: RetouchState.NEUTRAL,
            composition = o.optJSONObject("composition")?.let { jsonToComposition(it) } ?: CompositionState.NEUTRAL,
            frame = o.optJSONObject("frame")?.let { jsonToFrame(it) } ?: FrameConfig.NONE,
            dateStampEnabled = o.optBoolean("dateStampEnabled", false),
            dateStampConfig = DateStampJsonCodec.decodeConfig(o.optString("dateStampConfig")),
        )
    }

    private fun lookProfileToJson(p: FilterLookProfile): JSONObject = JSONObject().apply {
        put("exposure", p.exposure.toDouble())
        put("brightness", p.brightness.toDouble())
        put("contrast", p.contrast.toDouble())
        put("saturation", p.saturation.toDouble())
        put("vibrance", p.vibrance.toDouble())
        put("highlights", p.highlights.toDouble())
        put("shadows", p.shadows.toDouble())
        put("whites", p.whites.toDouble())
        put("blacks", p.blacks.toDouble())
        put("fade", p.fade.toDouble())
        put("curveContrast", p.curveContrast.toDouble())
        put("sharpness", p.sharpness.toDouble())
        put("temperature", p.temperature.toDouble())
        put("tint", p.tint.toDouble())
        put("monoMix", p.monoMix.toDouble())
        put("shadowTintR", p.shadowTintR.toDouble())
        put("shadowTintG", p.shadowTintG.toDouble())
        put("shadowTintB", p.shadowTintB.toDouble())
        put("highlightTintR", p.highlightTintR.toDouble())
        put("highlightTintG", p.highlightTintG.toDouble())
        put("highlightTintB", p.highlightTintB.toDouble())
        put("grain", p.grain.toDouble())
        put("grainSize", p.grainSize.toDouble())
        put("grainColor", p.grainColor.toDouble())
        put("vignette", p.vignette.toDouble())
        put("bloom", p.bloom.toDouble())
        put("halation", p.halation.toDouble())
        put("halationWarmth", p.halationWarmth.toDouble())
        put("chromaticAberration", p.chromaticAberration.toDouble())
        put("lightLeak", p.lightLeak.toDouble())
        put("dust", p.dust.toDouble())
        put("scratches", p.scratches.toDouble())
        put("lensDistortion", p.lensDistortion.toDouble())
        put("scanline", p.scanline.toDouble())
        put("curves", curvesToJson(p.curves))
        put("hslMixer", hslToJson(p.hslMixer))
        put("colorGrading", gradingToJson(p.colorGrading))
    }

    private fun jsonToLookProfile(o: JSONObject): FilterLookProfile = FilterLookProfile(
        exposure = o.optDouble("exposure", 0.0).toFloat(),
        brightness = o.optDouble("brightness", 0.0).toFloat(),
        contrast = o.optDouble("contrast", 1.0).toFloat(),
        saturation = o.optDouble("saturation", 1.0).toFloat(),
        vibrance = o.optDouble("vibrance", 0.0).toFloat(),
        highlights = o.optDouble("highlights", 0.0).toFloat(),
        shadows = o.optDouble("shadows", 0.0).toFloat(),
        whites = o.optDouble("whites", 0.0).toFloat(),
        blacks = o.optDouble("blacks", 0.0).toFloat(),
        fade = o.optDouble("fade", 0.0).toFloat(),
        curveContrast = o.optDouble("curveContrast", 0.0).toFloat(),
        sharpness = o.optDouble("sharpness", 0.0).toFloat(),
        temperature = o.optDouble("temperature", 0.0).toFloat(),
        tint = o.optDouble("tint", 0.0).toFloat(),
        monoMix = o.optDouble("monoMix", 0.0).toFloat(),
        shadowTintR = o.optDouble("shadowTintR", 0.0).toFloat(),
        shadowTintG = o.optDouble("shadowTintG", 0.0).toFloat(),
        shadowTintB = o.optDouble("shadowTintB", 0.0).toFloat(),
        highlightTintR = o.optDouble("highlightTintR", 0.0).toFloat(),
        highlightTintG = o.optDouble("highlightTintG", 0.0).toFloat(),
        highlightTintB = o.optDouble("highlightTintB", 0.0).toFloat(),
        grain = o.optDouble("grain", 0.0).toFloat(),
        grainSize = o.optDouble("grainSize", 1.0).toFloat(),
        grainColor = o.optDouble("grainColor", 0.0).toFloat(),
        vignette = o.optDouble("vignette", 0.0).toFloat(),
        bloom = o.optDouble("bloom", 0.0).toFloat(),
        halation = o.optDouble("halation", 0.0).toFloat(),
        halationWarmth = o.optDouble("halationWarmth", 0.5).toFloat(),
        chromaticAberration = o.optDouble("chromaticAberration", 0.0).toFloat(),
        lightLeak = o.optDouble("lightLeak", 0.0).toFloat(),
        dust = o.optDouble("dust", 0.0).toFloat(),
        scratches = o.optDouble("scratches", 0.0).toFloat(),
        lensDistortion = o.optDouble("lensDistortion", 0.0).toFloat(),
        scanline = o.optDouble("scanline", 0.0).toFloat(),
        curves = o.optJSONObject("curves")?.let { jsonToCurves(it) } ?: RgbCurves.IDENTITY,
        hslMixer = o.optJSONArray("hslMixer")?.let { jsonToHsl(it) } ?: HslMixer.NEUTRAL,
        colorGrading = o.optJSONObject("colorGrading")?.let { jsonToGrading(it) } ?: ThreeWayColorGrading.NEUTRAL,
    )

    private fun curvesToJson(c: RgbCurves): JSONObject = JSONObject().apply {
        put("master", pointsToJson(c.master))
        put("red", pointsToJson(c.red))
        put("green", pointsToJson(c.green))
        put("blue", pointsToJson(c.blue))
    }

    private fun jsonToCurves(o: JSONObject): RgbCurves = RgbCurves(
        master = jsonToPoints(o.optJSONArray("master")),
        red = jsonToPoints(o.optJSONArray("red")),
        green = jsonToPoints(o.optJSONArray("green")),
        blue = jsonToPoints(o.optJSONArray("blue")),
    )

    private fun pointsToJson(points: List<CurvePoint>): JSONArray = JSONArray().apply {
        points.forEach { pt ->
            put(
                JSONObject().apply {
                    put("x", pt.x.toDouble())
                    put("y", pt.y.toDouble())
                },
            )
        }
    }

    private fun jsonToPoints(arr: JSONArray?): List<CurvePoint> {
        if (arr == null || arr.length() < 2) return RgbCurves.IDENTITY_POINTS
        return buildList {
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                add(CurvePoint(p.optDouble("x", 0.0).toFloat(), p.optDouble("y", 0.0).toFloat()).clamped())
            }
        }.sortedBy { it.x }.ifEmpty { RgbCurves.IDENTITY_POINTS }
    }

    private fun hslToJson(m: HslMixer): JSONArray = JSONArray().apply {
        m.bands.forEach { b ->
            put(
                JSONObject().apply {
                    put("h", b.hue.toDouble())
                    put("s", b.saturation.toDouble())
                    put("l", b.luminance.toDouble())
                },
            )
        }
    }

    private fun jsonToHsl(arr: JSONArray?): HslMixer {
        if (arr == null || arr.length() != 8) return HslMixer.NEUTRAL
        val list = buildList {
            for (i in 0 until 8) {
                val b = arr.optJSONObject(i)
                if (b == null) {
                    add(HslBandShift.NEUTRAL)
                } else {
                    add(
                        HslBandShift(
                            hue = b.optDouble("h", 0.0).toFloat(),
                            saturation = b.optDouble("s", 0.0).toFloat(),
                            luminance = b.optDouble("l", 0.0).toFloat(),
                        ).clamped(),
                    )
                }
            }
        }
        return HslMixer(list)
    }

    private fun gradingToJson(g: ThreeWayColorGrading): JSONObject = JSONObject().apply {
        put("shadows", wheelToJson(g.shadows))
        put("midtones", wheelToJson(g.midtones))
        put("highlights", wheelToJson(g.highlights))
        put("balance", g.balance.toDouble())
        put("blending", g.blending.toDouble())
    }

    private fun jsonToGrading(o: JSONObject): ThreeWayColorGrading = ThreeWayColorGrading(
        shadows = o.optJSONObject("shadows")?.let { jsonToWheel(it) } ?: ColorGradeWheel.NEUTRAL,
        midtones = o.optJSONObject("midtones")?.let { jsonToWheel(it) } ?: ColorGradeWheel.NEUTRAL,
        highlights = o.optJSONObject("highlights")?.let { jsonToWheel(it) } ?: ColorGradeWheel.NEUTRAL,
        balance = o.optDouble("balance", 0.0).toFloat(),
        blending = o.optDouble("blending", 0.5).toFloat(),
    )

    private fun wheelToJson(w: ColorGradeWheel): JSONObject = JSONObject().apply {
        put("h", w.hueDegrees.toDouble())
        put("s", w.saturation.toDouble())
        put("l", w.luminance.toDouble())
    }

    private fun jsonToWheel(o: JSONObject): ColorGradeWheel = ColorGradeWheel(
        hueDegrees = o.optDouble("h", 0.0).toFloat(),
        saturation = o.optDouble("s", 0.0).toFloat(),
        luminance = o.optDouble("l", 0.0).toFloat(),
    )

    private fun opticsToJson(o: OpticsState): JSONObject = JSONObject().apply {
        put("texture", o.texture.toDouble())
        put("clarity", o.clarity.toDouble())
        put("dehaze", o.dehaze.toDouble())
        put("debanding", o.debanding.toDouble())
        put("diffusion", o.diffusion.toDouble())
        put("anamorphicStreak", o.anamorphicStreak.toDouble())
        put("starStrength", o.starStrength.toDouble())
        put("starPoints", o.starPoints)
        put("lightLeakPreset", o.lightLeakPreset.name)
        put("lightLeakIntensity", o.lightLeakIntensity.toDouble())
        val nodesArr = JSONArray()
        o.lightNodes.forEach { n ->
            nodesArr.put(
                JSONObject().apply {
                    put("id", n.id)
                    put("type", n.type.name)
                    put("x", n.x.toDouble())
                    put("y", n.y.toDouble())
                    put("intensity", n.intensity.toDouble())
                    put("size", n.size.toDouble())
                    put("colorArgb", n.colorArgb)
                    put("angleDegrees", n.angleDegrees.toDouble())
                },
            )
        }
        put("lightNodes", nodesArr)
    }

    private fun jsonToOptics(o: JSONObject): OpticsState {
        val nodesArr = o.optJSONArray("lightNodes") ?: JSONArray()
        val nodes = buildList {
            for (i in 0 until nodesArr.length()) {
                val n = nodesArr.optJSONObject(i) ?: continue
                val id = n.optString("id")
                if (id.isBlank()) continue
                val type = n.optEnum("type", LightNodeType.LENS_FLARE)
                add(
                    LightNode(
                        id = id,
                        type = type,
                        x = n.optDouble("x", 0.5).toFloat(),
                        y = n.optDouble("y", 0.35).toFloat(),
                        intensity = n.optDouble("intensity", 0.72).toFloat(),
                        size = n.optDouble("size", type.defaultSize.toDouble()).toFloat(),
                        colorArgb = n.optLong("colorArgb", type.defaultColorArgb),
                        angleDegrees = n.optDouble("angleDegrees", 0.0).toFloat(),
                    ).clamped(),
                )
            }
        }.take(OpticsState.MAX_LIGHT_NODES)
        return OpticsState(
            texture = o.optDouble("texture", 0.0).toFloat(),
            clarity = o.optDouble("clarity", 0.0).toFloat(),
            dehaze = o.optDouble("dehaze", 0.0).toFloat(),
            debanding = o.optDouble("debanding", 0.0).toFloat(),
            diffusion = o.optDouble("diffusion", 0.0).toFloat(),
            anamorphicStreak = o.optDouble("anamorphicStreak", 0.0).toFloat(),
            starStrength = o.optDouble("starStrength", 0.0).toFloat(),
            starPoints = o.optInt("starPoints", 4).let { if (it == 6 || it == 8 || it == 16) it else 4 },
            lightLeakPreset = o.optEnum("lightLeakPreset", LightLeakPreset.NONE),
            lightLeakIntensity = o.optDouble("lightLeakIntensity", 0.65).toFloat(),
            lightNodes = nodes,
        )
    }

    private fun retouchToJson(r: RetouchState): JSONObject = JSONObject().apply {
        val strokesArr = JSONArray()
        r.strokes.forEach { s ->
            val ptsArr = JSONArray()
            s.points.forEach { p ->
                ptsArr.put(
                    JSONObject().apply {
                        put("x", p.x.toDouble())
                        put("y", p.y.toDouble())
                    },
                )
            }
            strokesArr.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("tool", s.tool.name)
                    put("brushSize", s.brushSize.toDouble())
                    put("strength", s.strength.toDouble())
                    put("points", ptsArr)
                },
            )
        }
        put("strokes", strokesArr)
    }

    private fun jsonToRetouch(o: JSONObject): RetouchState {
        val arr = o.optJSONArray("strokes") ?: return RetouchState.NEUTRAL
        val strokes = buildList {
            for (i in 0 until arr.length()) {
                val s = arr.optJSONObject(i) ?: continue
                val id = s.optString("id")
                if (id.isBlank()) continue
                val ptsArr = s.optJSONArray("points") ?: continue
                val pts = buildList {
                    for (j in 0 until ptsArr.length()) {
                        val p = ptsArr.optJSONObject(j) ?: continue
                        add(
                            RetouchPoint(
                                x = p.optDouble("x", 0.5).toFloat(),
                                y = p.optDouble("y", 0.5).toFloat(),
                            ).clamped(),
                        )
                    }
                }.take(RetouchStroke.MAX_POINTS_PER_STROKE)
                if (pts.isEmpty()) continue
                add(
                    RetouchStroke(
                        id = id,
                        tool = s.optEnum("tool", RetouchTool.REMOVE),
                        brushSize = s.optDouble("brushSize", RetouchStroke.DEFAULT_BRUSH_SIZE.toDouble()).toFloat(),
                        strength = s.optDouble("strength", RetouchStroke.DEFAULT_STRENGTH.toDouble()).toFloat(),
                        points = pts,
                    ).clamped(),
                )
            }
        }.take(RetouchState.MAX_STROKES)
        return RetouchState(strokes = strokes)
    }

    private fun compositionToJson(c: CompositionState): JSONObject = JSONObject().apply {
        put("left", c.crop.left.toDouble())
        put("top", c.crop.top.toDouble())
        put("right", c.crop.right.toDouble())
        put("bottom", c.crop.bottom.toDouble())
        put("aspectPreset", c.aspectPreset.name)
        put("rotationQuarterTurns", c.normalizedQuarterTurns)
        put("straightenDegrees", c.straightenDegrees.toDouble())
        put("flipHorizontal", c.flipHorizontal)
        put("flipVertical", c.flipVertical)
        put("perspectiveX", c.perspectiveX.toDouble())
        put("perspectiveY", c.perspectiveY.toDouble())
        put("cornerRadiusFraction", c.cornerRadiusFraction.toDouble())
    }

    private fun jsonToComposition(o: JSONObject): CompositionState = CompositionState(
        crop = CropRect(
            left = o.optDouble("left", 0.0).toFloat(),
            top = o.optDouble("top", 0.0).toFloat(),
            right = o.optDouble("right", 1.0).toFloat(),
            bottom = o.optDouble("bottom", 1.0).toFloat(),
        ).clamped(),
        aspectPreset = o.optEnum("aspectPreset", CropAspectPreset.ORIGINAL),
        rotationQuarterTurns = o.optInt("rotationQuarterTurns", 0),
        straightenDegrees = o.optDouble("straightenDegrees", 0.0).toFloat(),
        flipHorizontal = o.optBoolean("flipHorizontal", false),
        flipVertical = o.optBoolean("flipVertical", false),
        perspectiveX = o.optDouble("perspectiveX", 0.0).toFloat(),
        perspectiveY = o.optDouble("perspectiveY", 0.0).toFloat(),
        cornerRadiusFraction = o.optDouble("cornerRadiusFraction", 0.0).toFloat(),
    )

    private fun frameToJson(f: FrameConfig): JSONObject = JSONObject().apply {
        put("style", f.style.name)
        put("borderFraction", f.borderFraction.toDouble())
        put("paddingFraction", f.paddingFraction.toDouble())
        put("innerBorderFraction", f.innerBorderFraction.toDouble())
        put("outerBorderFraction", f.outerBorderFraction.toDouble())
        put("colorArgb", f.colorArgb)
        put("secondaryColorArgb", f.secondaryColorArgb)
        put("backgroundColorArgb", f.backgroundColorArgb)
        put("innerCornerRadiusFraction", f.innerCornerRadiusFraction.toDouble())
        put("texture", f.texture.name)
        put("shadowIntensity", f.shadowIntensity.toDouble())
        put("grainAmount", f.grainAmount.toDouble())
        put("paperTone", f.paperTone.toDouble())
        put("intensity", f.intensity.toDouble())
        put("rotationDegrees", f.rotationDegrees.toDouble())
        put("showExifCaption", f.showExifCaption)
        put("captionText", f.captionText)
        put("captionPosition", f.captionPosition.name)
    }

    private fun jsonToFrame(o: JSONObject): FrameConfig {
        val style = o.optEnum("style", FrameStyle.NONE)
        val defaults = style.toDefaultConfig()
        return FrameConfig(
            style = style,
            borderFraction = o.optDouble("borderFraction", defaults.borderFraction.toDouble()).toFloat(),
            paddingFraction = o.optDouble("paddingFraction", defaults.paddingFraction.toDouble()).toFloat(),
            innerBorderFraction = o.optDouble("innerBorderFraction", defaults.innerBorderFraction.toDouble()).toFloat(),
            outerBorderFraction = o.optDouble("outerBorderFraction", defaults.outerBorderFraction.toDouble()).toFloat(),
            colorArgb = o.optLong("colorArgb", defaults.colorArgb),
            secondaryColorArgb = o.optLong("secondaryColorArgb", defaults.secondaryColorArgb),
            backgroundColorArgb = o.optLong("backgroundColorArgb", defaults.backgroundColorArgb),
            innerCornerRadiusFraction = o.optDouble("innerCornerRadiusFraction", defaults.innerCornerRadiusFraction.toDouble()).toFloat(),
            texture = o.optEnum("texture", defaults.texture),
            shadowIntensity = o.optDouble("shadowIntensity", defaults.shadowIntensity.toDouble()).toFloat(),
            grainAmount = o.optDouble("grainAmount", defaults.grainAmount.toDouble()).toFloat(),
            paperTone = o.optDouble("paperTone", 0.0).toFloat(),
            intensity = o.optDouble("intensity", 1.0).toFloat(),
            rotationDegrees = o.optDouble("rotationDegrees", 0.0).toFloat(),
            showExifCaption = o.optBoolean("showExifCaption", false),
            captionText = o.optString("captionText", ""),
            captionPosition = o.optEnum("captionPosition", FrameCaptionPosition.BOTTOM_CENTER),
        )
    }

    private fun timerConfigToJson(c: TimerStampConfig): JSONObject = JSONObject().apply {
        put("presetId", c.presetId)
        put("format", c.format.name)
        put("timelineMode", c.timelineMode.name)
        put("updateInterval", c.updateInterval.name)
        put("prefix", c.prefix)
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

    private fun jsonToTimerConfig(o: JSONObject): TimerStampConfig {
        val d = TimerStampConfig()
        return TimerStampConfig(
            presetId = o.optString("presetId", d.presetId),
            format = o.optEnum("format", d.format),
            timelineMode = o.optEnum("timelineMode", d.timelineMode),
            updateInterval = o.optEnum("updateInterval", d.updateInterval),
            prefix = o.optString("prefix", d.prefix),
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
