package com.luma.camera.data.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.luma.camera.data.datastore.EditingJsonCodec
import com.luma.camera.domain.model.EditProject
import com.luma.camera.domain.model.MediaType

@Entity(tableName = "edit_projects")
data class EditProjectEntity(
    @PrimaryKey
    @ColumnInfo(name = "media_id")
    val mediaId: Long,
    @ColumnInfo(name = "media_type")
    val mediaType: String,
    @ColumnInfo(name = "state_json")
    val stateJson: String,
    @ColumnInfo(name = "baseline_json")
    val baselineJson: String,
    @ColumnInfo(name = "is_draft")
    val isDraft: Boolean,
    @ColumnInfo(name = "active_history_index")
    val activeHistoryIndex: Int,
    @ColumnInfo(name = "history_json")
    val historyJson: String,
    @ColumnInfo(name = "updated_at_ms")
    val updatedAtMs: Long,
)

fun EditProjectEntity.toDomain(): EditProject = EditProject(
    mediaId = mediaId,
    mediaType = runCatching { MediaType.valueOf(mediaType) }.getOrDefault(MediaType.PHOTO),
    stateJson = stateJson,
    baselineJson = baselineJson,
    isDraft = isDraft,
    activeHistoryIndex = activeHistoryIndex,
    history = EditingJsonCodec.decodeHistory(historyJson),
    updatedAtMs = updatedAtMs,
)

fun EditProject.toEntity(): EditProjectEntity = EditProjectEntity(
    mediaId = mediaId,
    mediaType = mediaType.name,
    stateJson = stateJson,
    baselineJson = baselineJson,
    isDraft = isDraft,
    activeHistoryIndex = activeHistoryIndex,
    historyJson = EditingJsonCodec.encodeHistory(history),
    updatedAtMs = updatedAtMs,
)
