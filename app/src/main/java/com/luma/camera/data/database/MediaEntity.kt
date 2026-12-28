package com.luma.camera.data.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.luma.camera.domain.model.LensFacing
import com.luma.camera.domain.model.MediaItem
import com.luma.camera.domain.model.MediaType

@Entity(tableName = "media_items")
data class MediaEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    @ColumnInfo(name = "uri_string")
    val uriString: String,
    @ColumnInfo(name = "display_name")
    val displayName: String,
    @ColumnInfo(name = "mime_type")
    val mimeType: String,
    @ColumnInfo(name = "media_type")
    val mediaType: String,
    @ColumnInfo(name = "width")
    val width: Int,
    @ColumnInfo(name = "height")
    val height: Int,
    @ColumnInfo(name = "duration_ms")
    val durationMs: Long,
    @ColumnInfo(name = "size_bytes")
    val sizeBytes: Long,
    @ColumnInfo(name = "created_at_ms")
    val createdAtMs: Long,
    @ColumnInfo(name = "lens_facing")
    val lensFacing: String,
    @ColumnInfo(name = "applied_filter_preset_id")
    val appliedFilterPresetId: String?,
    @ColumnInfo(name = "is_favorite", defaultValue = "0")
    val isFavorite: Boolean = false,
    @ColumnInfo(name = "last_edited_at_ms")
    val lastEditedAtMs: Long? = null,
    @ColumnInfo(name = "parent_media_id")
    val parentMediaId: Long? = null,
)

fun MediaEntity.toDomain(): MediaItem = MediaItem(
    id = id,
    uriString = uriString,
    displayName = displayName,
    mimeType = mimeType,
    type = runCatching { MediaType.valueOf(mediaType) }.getOrDefault(MediaType.PHOTO),
    width = width,
    height = height,
    durationMs = durationMs,
    sizeBytes = sizeBytes,
    createdAtMs = createdAtMs,
    lensFacing = runCatching { LensFacing.valueOf(lensFacing) }.getOrDefault(LensFacing.BACK),
    appliedFilterPresetId = appliedFilterPresetId,
    isFavorite = isFavorite,
    lastEditedAtMs = lastEditedAtMs,
    parentMediaId = parentMediaId,
)

fun MediaItem.toEntity(): MediaEntity = MediaEntity(
    id = id,
    uriString = uriString,
    displayName = displayName,
    mimeType = mimeType,
    mediaType = type.name,
    width = width,
    height = height,
    durationMs = durationMs,
    sizeBytes = sizeBytes,
    createdAtMs = createdAtMs,
    lensFacing = lensFacing.name,
    appliedFilterPresetId = appliedFilterPresetId,
    isFavorite = isFavorite,
    lastEditedAtMs = lastEditedAtMs,
    parentMediaId = parentMediaId,
)
