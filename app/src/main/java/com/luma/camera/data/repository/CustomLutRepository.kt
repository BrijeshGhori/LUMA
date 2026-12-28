package com.luma.camera.data.repository

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.luma.camera.core.graphics.CubeLut
import com.luma.camera.core.graphics.CubeLutLoader
import com.luma.camera.domain.model.FilterCategory
import com.luma.camera.domain.model.FilterLookProfile
import com.luma.camera.domain.model.FilterPreset
import com.luma.camera.feature.filters.LumaFilterPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.util.UUID

data class CustomLutRecord(
    val id: String,
    val displayName: String,
    val filePath: String,
    val size: Int,
    val importedAtMs: Long,
) {
    fun toFilterPreset(): FilterPreset = LumaFilterPreset(
        id = id,
        displayName = displayName,
        category = FilterCategory.CUSTOM,
        defaultIntensity = DEFAULT_CUSTOM_LUT_INTENSITY,
        lutAssetPath = "${CubeLutLoader.FILE_URI_PREFIX}$filePath",
        lookProfile = FilterLookProfile(),
        familyOverride = com.luma.camera.domain.model.FilterFamily.CUSTOM_LUT,
        descriptionOverride = "User-imported ${size}³ .cube 3D LUT",
    )

    companion object {
        const val DEFAULT_CUSTOM_LUT_INTENSITY = 0.85f
    }
}

/**
 * Manages user-imported `.cube` 3D LUTs in app-private storage (`filesDir/luts/`).
 * Uses Android's Storage Access Framework (`OpenDocument`) URIs—zero broad storage permissions.
 */
class CustomLutRepository(
    context: Context,
    private val lutLoader: CubeLutLoader,
) {
    private val appContext = context.applicationContext
    private val contentResolver = appContext.contentResolver
    private val lutsDir = File(appContext.filesDir, LUTS_DIR_NAME).apply { mkdirs() }
    private val manifestFile = File(lutsDir, MANIFEST_FILE_NAME)

    private val _customLuts = MutableStateFlow<List<CustomLutRecord>>(loadManifestSync())
    val customLuts: StateFlow<List<CustomLutRecord>> = _customLuts.asStateFlow()

    suspend fun importLut(uri: Uri): Result<Pair<CustomLutRecord, FilterPreset>> =
        withContext(Dispatchers.IO) {
            var tempFile: File? = null
            try {
                val rawFileName = queryDisplayName(uri)
                if (rawFileName != null && !rawFileName.lowercase().endsWith(".cube")) {
                    return@withContext Result.failure(
                        IllegalArgumentException("Please select a .cube 3D LUT file."),
                    )
                }

                lutsDir.mkdirs()
                val localTemp = File.createTempFile("lut_import_", ".cube", lutsDir)
                tempFile = localTemp

                var totalBytes = 0L
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(localTemp).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            totalBytes += read
                            if (totalBytes > MAX_LUT_FILE_BYTES) {
                                throw IllegalArgumentException("LUT file is too large (max 16 MB).")
                            }
                            output.write(buffer, 0, read)
                        }
                    }
                } ?: return@withContext Result.failure(
                    IllegalStateException("Unable to open the selected LUT file."),
                )

                if (totalBytes <= 0L) {
                    return@withContext Result.failure(
                        IllegalArgumentException("The selected LUT file is empty."),
                    )
                }

                // Validate strictly before persisting.
                val parsed = localTemp.inputStream().use { stream ->
                    BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
                        CubeLut.parse(reader)
                    }
                }

                val nowMs = System.currentTimeMillis()
                val shortUuid = UUID.randomUUID().toString().take(8)
                val id = "custom_lut_${nowMs}_$shortUuid"
                val destFile = File(lutsDir, "$id.cube")
                if (!localTemp.renameTo(destFile)) {
                    localTemp.copyTo(destFile, overwrite = true)
                    localTemp.delete()
                }
                tempFile = null

                val displayName = resolveDisplayName(rawFileName, parsed.title)
                val record = CustomLutRecord(
                    id = id,
                    displayName = displayName,
                    filePath = destFile.absolutePath,
                    size = parsed.size,
                    importedAtMs = nowMs,
                )

                val updated = listOf(record) + _customLuts.value
                saveManifestSync(updated)
                _customLuts.value = updated

                Result.success(record to record.toFilterPreset())
            } catch (e: Exception) {
                Result.failure(e)
            } finally {
                tempFile?.delete()
            }
        }

    suspend fun deleteLut(presetId: String): Boolean = withContext(Dispatchers.IO) {
        val current = _customLuts.value
        val target = current.firstOrNull { it.id == presetId } ?: return@withContext false
        val assetPath = "${CubeLutLoader.FILE_URI_PREFIX}${target.filePath}"
        lutLoader.evict(assetPath)
        runCatching { File(target.filePath).delete() }

        val updated = current.filterNot { it.id == presetId }
        saveManifestSync(updated)
        _customLuts.value = updated
        true
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && !cursor.isNull(idx)) cursor.getString(idx) else null
            } else {
                null
            }
        }
    }.getOrNull()

    private fun loadManifestSync(): List<CustomLutRecord> = runCatching {
        if (!manifestFile.isFile) return emptyList()
        val array = JSONArray(manifestFile.readText(Charsets.UTF_8))
        buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val filePath = obj.optString("filePath")
                if (filePath.isBlank() || !File(filePath).isFile) continue
                add(
                    CustomLutRecord(
                        id = obj.optString("id"),
                        displayName = obj.optString("displayName", "Custom LUT"),
                        filePath = filePath,
                        size = obj.optInt("size", 17),
                        importedAtMs = obj.optLong("importedAtMs", 0L),
                    ),
                )
            }
        }
    }.getOrDefault(emptyList())

    private fun saveManifestSync(records: List<CustomLutRecord>) {
        val array = JSONArray()
        records.forEach { record ->
            array.put(
                JSONObject().apply {
                    put("id", record.id)
                    put("displayName", record.displayName)
                    put("filePath", record.filePath)
                    put("size", record.size)
                    put("importedAtMs", record.importedAtMs)
                },
            )
        }
        val tmp = File(lutsDir, "$MANIFEST_FILE_NAME.tmp")
        tmp.writeText(array.toString(), Charsets.UTF_8)
        if (!tmp.renameTo(manifestFile)) {
            tmp.copyTo(manifestFile, overwrite = true)
            tmp.delete()
        }
    }

    companion object {
        private const val LUTS_DIR_NAME = "luts"
        private const val MANIFEST_FILE_NAME = "manifest.json"
        private const val MAX_LUT_FILE_BYTES = 16L * 1024L * 1024L
        private const val MAX_DISPLAY_NAME_LEN = 22

        internal fun resolveDisplayName(fileName: String?, lutTitle: String?): String {
            val fromFile = fileName
                ?.substringBeforeLast('.')
                ?.replace('_', ' ')
                ?.replace('-', ' ')
                ?.replace(Regex("\\s+"), " ")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            val raw = fromFile
                ?: lutTitle?.trim()?.takeIf { it.isNotEmpty() }
                ?: "Custom LUT"
            return if (raw.length > MAX_DISPLAY_NAME_LEN) {
                raw.take(MAX_DISPLAY_NAME_LEN).trimEnd()
            } else {
                raw
            }
        }
    }
}
