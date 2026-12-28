package com.luma.camera.core.storage

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.Matrix
import android.location.Location
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import androidx.camera.core.ImageCapture
import androidx.camera.video.MediaStoreOutputOptions
import androidx.exifinterface.media.ExifInterface
import com.luma.camera.core.camera.AspectRatioCropMath
import com.luma.camera.core.graphics.CompositionRenderer
import com.luma.camera.core.graphics.FilterEngine
import com.luma.camera.core.graphics.ImageProcessingPipeline
import com.luma.camera.core.graphics.UltraHdrExportAction
import com.luma.camera.core.graphics.UltraHdrSupport
import com.luma.camera.core.permissions.LocationCoordinatesProvider
import com.luma.camera.domain.model.AspectRatioOption
import com.luma.camera.domain.model.DateStampConfig
import com.luma.camera.domain.model.EditingState
import com.luma.camera.domain.model.ExportColorSpace
import com.luma.camera.domain.model.ExportFormat
import com.luma.camera.domain.model.ExportOptions
import com.luma.camera.domain.model.FilterParameters
import com.luma.camera.domain.model.FilterPreset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class StoredMediaDescriptor(
    val uri: Uri,
    val displayName: String,
    val mimeType: String,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val sizeBytes: Long,
)

class MediaStoreStorage(context: Context) {
    private val appContext = context.applicationContext
    private val contentResolver: ContentResolver = appContext.contentResolver

    fun createPhotoOutputOptions(
        isFrontCamera: Boolean,
        timestampMs: Long = System.currentTimeMillis(),
        location: Location? = null,
    ): Pair<String, ImageCapture.OutputFileOptions> {
        val displayName = buildPhotoDisplayName(timestampMs)
        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, MIME_JPEG)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    "${Environment.DIRECTORY_PICTURES}/$ALBUM_NAME",
                )
            }
        }

        val collectionUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }

        val metadata = ImageCapture.Metadata().apply {
            isReversedHorizontal = isFrontCamera
            if (location != null) {
                this.location = location
            }
        }

        val outputOptions = ImageCapture.OutputFileOptions.Builder(
            contentResolver,
            collectionUri,
            contentValues,
        )
            .setMetadata(metadata)
            .build()

        return displayName to outputOptions
    }

    fun createVideoOutputOptions(
        timestampMs: Long = System.currentTimeMillis(),
    ): Pair<String, MediaStoreOutputOptions> {
        val displayName = buildVideoDisplayName(timestampMs)
        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, MIME_MP4)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    "${Environment.DIRECTORY_MOVIES}/$ALBUM_NAME",
                )
            }
        }

        val collectionUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }

        val outputOptions = MediaStoreOutputOptions.Builder(
            contentResolver,
            collectionUri,
        )
            .setContentValues(contentValues)
            .build()

        return displayName to outputOptions
    }

    suspend fun inspectPhotoMetadata(
        uri: Uri,
        fallbackDisplayName: String,
    ): StoredMediaDescriptor = withContext(Dispatchers.IO) {
        var displayName = fallbackDisplayName
        var sizeBytes = 0L

        contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                    displayName = cursor.getString(nameIndex)
                }
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                    sizeBytes = cursor.getLong(sizeIndex)
                }
            }
        }

        var width = 0
        var height = 0
        runCatching {
            contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                val rawWidth = exif.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0)
                val rawHeight = exif.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0)
                val orientation = exif.getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
                val rotated = orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
                    orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
                    orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
                    orientation == ExifInterface.ORIENTATION_TRANSVERSE
                width = if (rotated) rawHeight else rawWidth
                height = if (rotated) rawWidth else rawHeight
            }
        }

        StoredMediaDescriptor(
            uri = uri,
            displayName = displayName,
            mimeType = MIME_JPEG,
            width = width,
            height = height,
            durationMs = 0L,
            sizeBytes = sizeBytes,
        )
    }

    suspend fun inspectVideoMetadata(
        uri: Uri,
        fallbackDisplayName: String,
        fallbackDurationMs: Long,
        fallbackSizeBytes: Long,
    ): StoredMediaDescriptor = withContext(Dispatchers.IO) {
        var displayName = fallbackDisplayName
        var sizeBytes = fallbackSizeBytes
        var width = 0
        var height = 0
        var durationMs = fallbackDurationMs

        contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                    displayName = cursor.getString(nameIndex)
                }
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                    sizeBytes = cursor.getLong(sizeIndex)
                }
            }
        }

        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(appContext, uri)
            val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0
            val dur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val rotated = rot == 90 || rot == 270
            width = if (rotated) rawH else rawW
            height = if (rotated) rawW else rawH
            if (dur > 0L) durationMs = dur
        } catch (_: Exception) {
            // Retain fallback values from CameraX.
        } finally {
            runCatching { retriever.release() }
        }

        StoredMediaDescriptor(
            uri = uri,
            displayName = displayName,
            mimeType = MIME_MP4,
            width = width,
            height = height,
            durationMs = durationMs,
            sizeBytes = sizeBytes,
        )
    }

    suspend fun hasUltraHdrGainmap(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        UltraHdrSupport.detectGainmapInUri(contentResolver, uri)
    }

    /**
     * Copies an externally selected photo (e.g., from Android's Photo Picker) raw byte-for-byte
     * into `Pictures/LUMA` so EXIF, GPS, Display P3 ICC profile, and Ultra HDR gain-map bytes
     * are preserved completely intact without requiring broad storage permissions.
     */
    suspend fun importExternalPhoto(
        sourceUri: Uri,
        timestampMs: Long = System.currentTimeMillis(),
    ): Result<StoredMediaDescriptor> = withContext(Dispatchers.IO) {
        var targetUri: Uri? = null
        try {
            val mimeType = contentResolver.getType(sourceUri)
                ?.takeIf { it.startsWith("image/") }
                ?: MIME_JPEG
            val ext = when {
                mimeType.contains("png", ignoreCase = true) -> "png"
                mimeType.contains("webp", ignoreCase = true) -> "webp"
                mimeType.contains("heic", ignoreCase = true) -> "heic"
                mimeType.contains("heif", ignoreCase = true) -> "heif"
                else -> "jpg"
            }
            val displayName = "LUMA_IMP_${formatTimestamp(timestampMs)}.$ext"
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(
                        MediaStore.MediaColumns.RELATIVE_PATH,
                        "${Environment.DIRECTORY_PICTURES}/$ALBUM_NAME",
                    )
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }
            val collectionUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            val inserted = contentResolver.insert(collectionUri, values)
                ?: return@withContext Result.failure(IllegalStateException("Unable to create MediaStore entry."))
            targetUri = inserted

            contentResolver.openInputStream(sourceUri)?.use { input ->
                contentResolver.openOutputStream(inserted, "w")?.use { output ->
                    input.copyTo(output)
                } ?: return@withContext Result.failure(IllegalStateException("Unable to open output stream."))
            } ?: return@withContext Result.failure(IllegalStateException("Unable to read selected photo."))

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val publish = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                contentResolver.update(inserted, publish, null, null)
            }

            val desc = inspectPhotoMetadata(inserted, displayName).copy(mimeType = mimeType)
            Result.success(desc)
        } catch (t: Throwable) {
            targetUri?.let { runCatching { contentResolver.delete(it, null, null) } }
            Result.failure(t)
        }
    }

    suspend fun decodeOrientedBitmap(
        uri: Uri,
        maxDimensionPx: Int = MAX_GPU_PHOTO_DIM,
    ): Bitmap? = withContext(Dispatchers.IO) {
        val orientation = runCatching {
            contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = computeSafeSampleSize(bounds.outWidth, bounds.outHeight, maxDimensionPx)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return@withContext null

        applyExifOrientation(raw, orientation)
    }

    /**
     * Reads the photo's actual EXIF capture timestamp, GPS coordinates, and camera make/model.
     * Used by the editor so Date Stamp Studio reflects the photo's real metadata rather than
     * the device's current location or export timestamp.
     */
    private fun openExifInputStream(uri: Uri) = run {
        val targetUri = if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            LocationCoordinatesProvider.hasMediaLocationPermission(appContext)
        ) {
            runCatching { MediaStore.setRequireOriginal(uri) }.getOrDefault(uri)
        } else {
            uri
        }
        runCatching { contentResolver.openInputStream(targetUri) }.getOrNull()
            ?: if (targetUri != uri) contentResolver.openInputStream(uri) else null
    }

    suspend fun readPhotoExifMetadata(uri: Uri): PhotoExifMetadata = withContext(Dispatchers.IO) {
        runCatching {
            openExifInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                val ts = PhotoExifMetadata.parseExifDateTimeMs(
                    dateTime = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL),
                    offsetTime = exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL),
                    subSecTime = exif.getAttribute(ExifInterface.TAG_SUBSEC_TIME_ORIGINAL),
                ) ?: PhotoExifMetadata.parseExifDateTimeMs(
                    dateTime = exif.getAttribute(ExifInterface.TAG_DATETIME),
                    offsetTime = exif.getAttribute(ExifInterface.TAG_OFFSET_TIME),
                    subSecTime = exif.getAttribute(ExifInterface.TAG_SUBSEC_TIME),
                )

                val latLong = exif.latLong
                val rawLat = exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE)
                Log.d(
                    "LumaGPS",
                    "readPhotoExifMetadata uri=$uri hasMediaLoc=${LocationCoordinatesProvider.hasMediaLocationPermission(appContext)} latLong=${latLong?.joinToString()} rawLat=${rawLat != null}",
                )
                val gps = if (latLong != null && latLong.size == 2) {
                    LocationCoordinatesProvider.formatLatLon(latLong[0], latLong[1])
                } else {
                    null
                }

                val make = exif.getAttribute(ExifInterface.TAG_MAKE).orEmpty()
                val model = exif.getAttribute(ExifInterface.TAG_MODEL).orEmpty()
                val camera = LocationCoordinatesProvider.formatCameraLabel(make, model)
                    .takeIf { it.isNotEmpty() }

                PhotoExifMetadata(
                    captureTimestampMs = ts,
                    gpsCoordinates = gps,
                    cameraLabel = camera,
                )
            } ?: PhotoExifMetadata()
        }.getOrDefault(PhotoExifMetadata())
    }

    /**
     * Resolves optional camera-name and opt-in GPS metadata for Date Stamp rendering.
     *
     * - When [allowDeviceFallback] is `false` (editor preview & export), strictly uses the
     *   photo's own EXIF GPS and camera label so unrelated current device data is never stamped
     *   onto an existing photo.
     * - When [allowDeviceFallback] is `true` (fresh camera capture), falls back to the current
     *   device camera label and last-known GPS (only if [DateStampConfig.includeGps] is enabled
     *   and runtime location permission is granted).
     */
    fun resolveStampMetadata(
        dateStampEnabled: Boolean,
        config: DateStampConfig,
        exifMetadata: PhotoExifMetadata? = null,
        allowDeviceFallback: Boolean = false,
    ): Pair<String, String?> {
        if (!dateStampEnabled) return "" to null
        val cameraName = if (config.includeCameraName) {
            exifMetadata?.cameraLabel?.takeIf { it.isNotBlank() }
                ?: if (allowDeviceFallback) LocationCoordinatesProvider.getDeviceCameraLabel() else ""
        } else {
            ""
        }
        val gpsText = if (config.includeGps) {
            exifMetadata?.gpsCoordinates?.takeIf { it.isNotBlank() }
                ?: if (allowDeviceFallback) LocationCoordinatesProvider.getFormattedCoordinates(appContext) else null
        } else {
            null
        }
        return cameraName to gpsText
    }

    suspend fun applyFilterToSavedPhoto(
        uri: Uri,
        filterEngine: FilterEngine,
        preset: FilterPreset?,
        parameters: FilterParameters,
        timestampMs: Long = System.currentTimeMillis(),
        targetAspectRatio: AspectRatioOption? = null,
        fallbackGpsLocation: Location? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        val editingState = EditingState.fromFilterParameters(parameters)
        val needsCrop = targetAspectRatio == AspectRatioOption.RATIO_2_39_1
        if (!editingState.hasAnyVisualEffect() && !needsCrop) return@withContext true

        val tempFile = File.createTempFile("luma_filter_", ".jpg", appContext.cacheDir)
        try {
            val savedExifTags = readPreservedExifTags(uri)
            val exifMetadata = if (editingState.dateStampEnabled) readPhotoExifMetadata(uri) else null
            val effectiveTimestampMs = exifMetadata?.captureTimestampMs ?: timestampMs
            val decoded = decodeOrientedBitmap(uri, MAX_GPU_PHOTO_DIM) ?: return@withContext false

            // Crop FIRST so LUT, colour grading, vignette, light leaks, grain, and date stamp
            // all operate on the exact final 2.39:1 output composition & dimensions.
            val sourceBitmap = if (needsCrop) {
                val rect = AspectRatioCropMath.computeCenterCropRect(
                    sourceWidth = decoded.width,
                    sourceHeight = decoded.height,
                    targetWidthOverHeight = AspectRatioCropMath.CINEMA_SCOPE_RATIO,
                )
                val cropped = Bitmap.createBitmap(decoded, rect.left, rect.top, rect.width, rect.height)
                if (cropped !== decoded) decoded.recycle()
                cropped
            } else {
                decoded
            }

            val (resolvedCam, resolvedGps) = resolveStampMetadata(
                dateStampEnabled = editingState.dateStampEnabled,
                config = editingState.dateStampConfig,
                exifMetadata = exifMetadata,
                allowDeviceFallback = true,
            )
            val gpsText = resolvedGps ?: if (editingState.dateStampEnabled && editingState.dateStampConfig.includeGps && fallbackGpsLocation != null) {
                LocationCoordinatesProvider.formatLatLon(fallbackGpsLocation.latitude, fallbackGpsLocation.longitude)
            } else {
                null
            }

            val processed = ImageProcessingPipeline.render(
                source = sourceBitmap,
                editingState = editingState,
                preset = preset,
                filterEngine = filterEngine,
                dateStampTimestampMs = effectiveTimestampMs,
                deviceCameraName = resolvedCam,
                gpsCoordsText = gpsText,
            )
            val finalBitmap = processed.bitmap

            FileOutputStream(tempFile).use { out ->
                finalBitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
            }

            if (finalBitmap !== sourceBitmap) finalBitmap.recycle()
            sourceBitmap.recycle()

            // Pixels are already rotated upright; always reset EXIF orientation to NORMAL.
            writeExifTags(tempFile, savedExifTags, fallbackGpsLocation = fallbackGpsLocation)

            contentResolver.openOutputStream(uri, "wt")?.use { out ->
                tempFile.inputStream().use { input -> input.copyTo(out) }
            } ?: return@withContext false

            true
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            false
        } finally {
            tempFile.delete()
        }
    }

    /**
     * Non-destructive export: writes a NEW edited image into MediaStore (Pictures/LUMA)
     * using the exact same [ImageProcessingPipeline] as the editor preview.
     *
     * Never overwrites [sourceUri]. Uses [dateStampTimestampMs] (the photo's original
     * `createdAtMs`) so date stamps match preview identically. Preserves alpha channels
     * by exporting PNG when the decoded source has transparency.
     */
    suspend fun exportEditedPhoto(
        sourceUri: Uri,
        filterEngine: FilterEngine,
        preset: FilterPreset?,
        editingState: EditingState,
        dateStampTimestampMs: Long,
        exportTimestampMs: Long = System.currentTimeMillis(),
        exportOptions: ExportOptions = ExportOptions(),
    ): Result<StoredMediaDescriptor> = withContext(Dispatchers.IO) {
        var targetUri: Uri? = null
        var tempFile: File? = null
        var sourceBitmap: Bitmap? = null
        var finalBitmap: Bitmap? = null
        try {
            currentCoroutineContext().ensureActive()

            val savedExifTags = readPreservedExifTags(sourceUri)
            val needMeta = editingState.dateStampEnabled || editingState.frame.showExifCaption
            val exifMetadata = if (needMeta) readPhotoExifMetadata(sourceUri) else null
            val effectiveTimestampMs = exifMetadata?.captureTimestampMs ?: dateStampTimestampMs
            val decoded = decodeOrientedBitmapForExport(sourceUri)
                ?: return@withContext Result.failure(
                    IllegalStateException("Unable to decode source image for export."),
                )
            sourceBitmap = decoded

            currentCoroutineContext().ensureActive()

            val (cameraName, gpsText) = resolveStampMetadata(
                dateStampEnabled = needMeta,
                config = editingState.dateStampConfig.copy(
                    includeCameraName = editingState.dateStampConfig.includeCameraName || editingState.frame.showExifCaption,
                ),
                exifMetadata = exifMetadata,
                allowDeviceFallback = false,
            )

            val processed = ImageProcessingPipeline.render(
                source = decoded,
                editingState = editingState,
                preset = preset,
                filterEngine = filterEngine,
                dateStampTimestampMs = effectiveTimestampMs,
                deviceCameraName = cameraName,
                gpsCoordsText = gpsText,
            )
            var renderedBitmap = processed.bitmap
            finalBitmap = renderedBitmap

            // Optional resize (preserving aspect ratio).
            if (exportOptions.resize.maxLongEdgePx > 0) {
                val (tw, th) = CompositionRenderer.computeResizedDimensions(
                    renderedBitmap.width,
                    renderedBitmap.height,
                    exportOptions.resize.maxLongEdgePx,
                )
                if (tw != renderedBitmap.width || th != renderedBitmap.height) {
                    val scaled = Bitmap.createScaledBitmap(renderedBitmap, tw, th, true)
                    if (renderedBitmap !== decoded && renderedBitmap !== scaled && !renderedBitmap.isRecycled) {
                        renderedBitmap.recycle()
                    }
                    renderedBitmap = scaled
                    finalBitmap = scaled
                }
            }

            // Optional Display P3 color space conversion/tagging (API 26+).
            if (exportOptions.colorSpace == ExportColorSpace.DISPLAY_P3 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching {
                    val p3 = ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
                    if (renderedBitmap.colorSpace != p3) {
                        val converted = Bitmap.createBitmap(
                            renderedBitmap.width,
                            renderedBitmap.height,
                            Bitmap.Config.ARGB_8888,
                            renderedBitmap.hasAlpha(),
                            p3,
                        )
                        android.graphics.Canvas(converted).drawBitmap(renderedBitmap, 0f, 0f, null)
                        if (renderedBitmap !== decoded && !renderedBitmap.isRecycled) renderedBitmap.recycle()
                        renderedBitmap = converted
                        finalBitmap = converted
                    }
                }
            }

            currentCoroutineContext().ensureActive()

            val preserveAlpha = decoded.hasAlpha() || (editingState.composition.cornerRadiusFraction > 0.001f && !editingState.frame.isEnabled)
            val chosenFormat = if (preserveAlpha && exportOptions.format == ExportFormat.JPEG) {
                ExportFormat.PNG
            } else {
                exportOptions.format
            }
            val mimeType = chosenFormat.mimeType
            val extension = chosenFormat.extension
            val compressFormat = when (chosenFormat) {
                ExportFormat.JPEG -> Bitmap.CompressFormat.JPEG
                ExportFormat.PNG -> Bitmap.CompressFormat.PNG
                ExportFormat.WEBP -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    if (exportOptions.quality >= 100 || preserveAlpha) {
                        Bitmap.CompressFormat.WEBP_LOSSLESS
                    } else {
                        Bitmap.CompressFormat.WEBP_LOSSY
                    }
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
            }
            val quality = if (chosenFormat == ExportFormat.PNG) 100 else exportOptions.quality.coerceIn(60, 100)
            val displayName = "LUMA_EDIT_${formatTimestamp(exportTimestampMs)}.$extension"

            val localTemp = File.createTempFile("luma_export_", ".$extension", appContext.cacheDir)
            tempFile = localTemp
            val outW = renderedBitmap.width
            val outH = renderedBitmap.height

            // Preserve native ISO 21496-1 gain map OR synthesize HDR Lift gain map on Android 14+ JPEG exports.
            when (
                UltraHdrSupport.resolveExportAction(
                    sdkInt = Build.VERSION.SDK_INT,
                    hasSourceGainmap = UltraHdrSupport.hasGainmap(decoded),
                    mode = exportOptions.ultraHdrMode,
                    format = chosenFormat,
                    preserveAlpha = preserveAlpha,
                    hasFrame = editingState.frame.isEnabled,
                )
            ) {
                UltraHdrExportAction.PRESERVE_SOURCE -> UltraHdrSupport.attachTransformedGainmap(
                    sourceBitmap = decoded,
                    renderedBitmap = renderedBitmap,
                    editingState = editingState,
                )
                UltraHdrExportAction.SYNTHESIZE_LIFT -> UltraHdrSupport.synthesizeGainmap(
                    renderedBitmap = renderedBitmap,
                    strength = exportOptions.hdrLiftStrength,
                )
                UltraHdrExportAction.NONE -> Unit
            }

            FileOutputStream(localTemp).use { out ->
                val ok = renderedBitmap.compress(compressFormat, quality, out)
                if (!ok) {
                    throw IllegalStateException("Bitmap compression returned false.")
                }
            }

            // Release bitmaps promptly before MediaStore stream copy.
            if (renderedBitmap !== decoded) {
                renderedBitmap.recycle()
                finalBitmap = null
            }
            decoded.recycle()
            sourceBitmap = null

            if (chosenFormat == ExportFormat.JPEG) {
                // Pixels are already rotated upright; always reset EXIF orientation to NORMAL.
                writeExifTags(localTemp, savedExifTags)
            }

            currentCoroutineContext().ensureActive()

            val contentValues = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(
                        MediaStore.MediaColumns.RELATIVE_PATH,
                        "${Environment.DIRECTORY_PICTURES}/$ALBUM_NAME",
                    )
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }
            val collectionUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }

            val insertedUri = contentResolver.insert(collectionUri, contentValues)
                ?: throw IllegalStateException("Unable to create MediaStore entry for export.")
            targetUri = insertedUri

            contentResolver.openOutputStream(insertedUri)?.use { out ->
                localTemp.inputStream().use { input -> input.copyTo(out) }
            } ?: throw IllegalStateException("Unable to write exported image stream.")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val doneValues = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                contentResolver.update(insertedUri, doneValues, null, null)
            }

            Result.success(
                StoredMediaDescriptor(
                    uri = insertedUri,
                    displayName = displayName,
                    mimeType = mimeType,
                    width = outW,
                    height = outH,
                    durationMs = 0L,
                    sizeBytes = localTemp.length(),
                ),
            )
        } catch (ce: CancellationException) {
            targetUri?.let { uri -> runCatching { contentResolver.delete(uri, null, null) } }
            throw ce
        } catch (oom: OutOfMemoryError) {
            targetUri?.let { uri -> runCatching { contentResolver.delete(uri, null, null) } }
            Result.failure(IllegalStateException("Not enough memory to export at full resolution.", oom))
        } catch (e: Exception) {
            targetUri?.let { uri -> runCatching { contentResolver.delete(uri, null, null) } }
            Result.failure(e)
        } finally {
            val outBmp = finalBitmap
            val srcBmp = sourceBitmap
            if (outBmp != null && outBmp !== srcBmp && !outBmp.isRecycled) {
                outBmp.recycle()
            }
            if (srcBmp != null && !srcBmp.isRecycled) {
                srcBmp.recycle()
            }
            tempFile?.delete()
        }
    }

    private fun decodeOrientedBitmapForExport(uri: Uri): Bitmap? {
        val orientation = runCatching {
            contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        // Preserve original native dimensions whenever the heap can safely hold source + output + GL copy.
        val maxBytesPerBitmap = (Runtime.getRuntime().maxMemory() / 5L).coerceAtLeast(16L * 1024L * 1024L)
        var sample = 1
        while ((bounds.outWidth / sample).toLong() * (bounds.outHeight / sample).toLong() * 4L > maxBytesPerBitmap) {
            sample *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return null

        return applyExifOrientation(raw, orientation)
    }

    /**
     * Ensures [location] is embedded into a newly captured MediaStore JPEG when no filter,
     * crop, or stamp rewrite ran (or if CameraX did not populate EXIF GPS tags).
     */
    suspend fun writeGpsToSavedPhoto(uri: Uri, location: Location): Boolean = withContext(Dispatchers.IO) {
        val tempFile = File.createTempFile("luma_gps_", ".jpg", appContext.cacheDir)
        try {
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { out -> input.copyTo(out) }
            } ?: return@withContext false

            val exif = ExifInterface(tempFile.absolutePath)
            if (exif.latLong == null) {
                exif.setGpsInfo(location)
                exif.saveAttributes()
                Log.d("LumaGPS", "writeGpsToSavedPhoto: wrote setGpsInfo uri=$uri")
                contentResolver.openOutputStream(uri, "wt")?.use { out ->
                    tempFile.inputStream().use { input -> input.copyTo(out) }
                } ?: return@withContext false
            }
            true
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.d("LumaGPS", "writeGpsToSavedPhoto failed: ${e.message}")
            false
        } finally {
            tempFile.delete()
        }
    }

    private fun writeExifTags(
        file: File,
        tags: Map<String, String>,
        fallbackGpsLocation: Location? = null,
    ) {
        runCatching {
            val outExif = ExifInterface(file.absolutePath)
            tags.forEach { (tag, value) ->
                if (tag != ExifInterface.TAG_ORIENTATION) {
                    outExif.setAttribute(tag, value)
                }
            }
            if (outExif.latLong == null && fallbackGpsLocation != null) {
                outExif.setGpsInfo(fallbackGpsLocation)
                Log.d("LumaGPS", "writeExifTags: wrote fallback setGpsInfo")
            }
            outExif.setAttribute(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL.toString(),
            )
            outExif.saveAttributes()
        }
    }

    suspend fun publishEditedVideoFile(
        sourceFile: File,
        exportTimestampMs: Long = System.currentTimeMillis(),
        fallbackDurationMs: Long = 0L,
    ): StoredMediaDescriptor = withContext(Dispatchers.IO) {
        val displayName = "LUMA_VEDIT_${formatTimestamp(exportTimestampMs)}.mp4"
        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, MIME_MP4)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    "${Environment.DIRECTORY_MOVIES}/$ALBUM_NAME",
                )
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
        val collectionUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }
        val insertedUri = contentResolver.insert(collectionUri, contentValues)
            ?: throw IllegalStateException("Unable to create MediaStore entry for edited video.")
        try {
            contentResolver.openOutputStream(insertedUri)?.use { out ->
                sourceFile.inputStream().use { input -> input.copyTo(out) }
            } ?: throw IllegalStateException("Unable to open MediaStore video output stream.")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val doneValues = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                contentResolver.update(insertedUri, doneValues, null, null)
            }
            inspectVideoMetadata(
                uri = insertedUri,
                fallbackDisplayName = displayName,
                fallbackDurationMs = fallbackDurationMs,
                fallbackSizeBytes = sourceFile.length(),
            )
        } catch (e: Exception) {
            runCatching { contentResolver.delete(insertedUri, null, null) }
            throw e
        }
    }

    suspend fun deleteFromMediaStore(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            contentResolver.delete(uri, null, null) > 0
        }.getOrDefault(false)
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return runCatching {
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated !== bitmap) {
                UltraHdrSupport.copyGainmapWithMatrix(bitmap, rotated, matrix)
                bitmap.recycle()
            }
            rotated
        }.getOrDefault(bitmap)
    }

    private fun readPreservedExifTags(uri: Uri): Map<String, String> = runCatching {
        val result = mutableMapOf<String, String>()
        openExifInputStream(uri)?.use { stream ->
            val exif = ExifInterface(stream)
            PRESERVED_EXIF_TAGS.forEach { tag ->
                exif.getAttribute(tag)?.let { value -> result[tag] = value }
            }
        }
        result
    }.getOrDefault(emptyMap())

    private fun computeSafeSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var sample = 1
        var w = width
        var h = height
        while (w > maxDim || h > maxDim) {
            sample *= 2
            w /= 2
            h /= 2
        }
        return sample
    }

    private fun buildPhotoDisplayName(timestampMs: Long): String =
        "LUMA_IMG_${formatTimestamp(timestampMs)}.jpg"

    private fun buildVideoDisplayName(timestampMs: Long): String =
        "LUMA_VID_${formatTimestamp(timestampMs)}.mp4"

    private fun formatTimestamp(timestampMs: Long): String {
        val formatter = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US)
        return formatter.format(Date(timestampMs))
    }

    companion object {
        const val ALBUM_NAME = "LUMA"
        const val MIME_JPEG = "image/jpeg"
        const val MIME_PNG = "image/png"
        const val MIME_MP4 = "video/mp4"
        private const val MAX_GPU_PHOTO_DIM = 4096

        private val PRESERVED_EXIF_TAGS = listOf(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.TAG_DATETIME,
            ExifInterface.TAG_DATETIME_ORIGINAL,
            ExifInterface.TAG_SUBSEC_TIME,
            ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
            ExifInterface.TAG_OFFSET_TIME,
            ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
            ExifInterface.TAG_MAKE,
            ExifInterface.TAG_MODEL,
            ExifInterface.TAG_FOCAL_LENGTH,
            ExifInterface.TAG_EXPOSURE_TIME,
            ExifInterface.TAG_F_NUMBER,
            ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
            ExifInterface.TAG_GPS_LATITUDE,
            ExifInterface.TAG_GPS_LATITUDE_REF,
            ExifInterface.TAG_GPS_LONGITUDE,
            ExifInterface.TAG_GPS_LONGITUDE_REF,
            ExifInterface.TAG_GPS_ALTITUDE,
            ExifInterface.TAG_GPS_ALTITUDE_REF,
            ExifInterface.TAG_GPS_TIMESTAMP,
            ExifInterface.TAG_GPS_DATESTAMP,
        )
    }
}
