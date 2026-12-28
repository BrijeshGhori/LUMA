package com.luma.camera.data.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.luma.camera.data.datastore.EditingJsonCodec
import com.luma.camera.domain.model.FilterFamily
import com.luma.camera.domain.model.UserLook

@Entity(tableName = "user_looks")
data class UserLookEntity(
    @PrimaryKey
    val id: String,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "family")
    val family: String,
    @ColumnInfo(name = "description")
    val description: String,
    @ColumnInfo(name = "tags_json")
    val tagsJson: String,
    @ColumnInfo(name = "base_preset_id")
    val basePresetId: String,
    @ColumnInfo(name = "look_json")
    val lookJson: String,
    @ColumnInfo(name = "default_intensity")
    val defaultIntensity: Float,
    @ColumnInfo(name = "created_at_ms")
    val createdAtMs: Long,
)

fun UserLookEntity.toDomain(): UserLook = UserLook(
    id = id,
    name = name,
    family = runCatching { FilterFamily.valueOf(family) }.getOrDefault(FilterFamily.DAYLIGHT_NEGATIVE),
    description = description,
    tags = EditingJsonCodec.decodeTags(tagsJson),
    basePresetId = basePresetId,
    lookProfile = EditingJsonCodec.decodeLookProfile(lookJson),
    defaultIntensity = defaultIntensity,
    createdAtMs = createdAtMs,
)

fun UserLook.toEntity(): UserLookEntity = UserLookEntity(
    id = id,
    name = name,
    family = family.name,
    description = description,
    tagsJson = EditingJsonCodec.encodeTags(tags),
    basePresetId = basePresetId,
    lookJson = EditingJsonCodec.encodeLookProfile(lookProfile),
    defaultIntensity = defaultIntensity,
    createdAtMs = createdAtMs,
)
