package com.luma.camera.domain.model

data class MediaItem(
    val id: Long = 0L,
    val uriString: String,
    val displayName: String,
    val mimeType: String,
    val type: MediaType,
    val width: Int,
    val height: Int,
    val durationMs: Long = 0L,
    val sizeBytes: Long = 0L,
    val createdAtMs: Long,
    val lensFacing: LensFacing,
    val appliedFilterPresetId: String? = null,
    val isFavorite: Boolean = false,
    val lastEditedAtMs: Long? = null,
    val parentMediaId: Long? = null,
)
