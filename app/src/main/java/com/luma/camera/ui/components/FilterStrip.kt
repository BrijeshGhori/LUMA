package com.luma.camera.ui.components

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.luma.camera.core.graphics.FilterThumbnailGenerator
import com.luma.camera.domain.model.FilmLabSearch
import com.luma.camera.domain.model.FilterCategory
import com.luma.camera.domain.model.FilterFamily
import com.luma.camera.domain.model.FilterPreset
import com.luma.camera.domain.model.UserLook
import com.luma.camera.ui.theme.LumaAccent
import com.luma.camera.ui.theme.LumaAccentSoft
import com.luma.camera.ui.theme.LumaBlack
import com.luma.camera.ui.theme.LumaCharcoal
import com.luma.camera.ui.theme.LumaErrorAccent
import com.luma.camera.ui.theme.LumaFavoritePink
import com.luma.camera.ui.theme.LumaGreyPrimary
import com.luma.camera.ui.theme.LumaGreySecondary
import com.luma.camera.ui.theme.LumaOutline
import com.luma.camera.ui.theme.LumaSurface
import com.luma.camera.ui.theme.LumaWhite
import kotlin.math.roundToInt

enum class FilterStripTab(val label: String, val family: FilterFamily? = null) {
    ALL("All"),
    CUSTOM("Custom", FilterFamily.CUSTOM_LUT),
    FAVORITES("Favs"),
    RECENT("Recent"),
    DAYLIGHT("Daylight Neg", FilterFamily.DAYLIGHT_NEGATIVE),
    TUNGSTEN("Tungsten & Cine", FilterFamily.TUNGSTEN_CINEMA),
    SLIDE("Slide", FilterFamily.SLIDE_TRANSPARENCY),
    INSTANT("Instant", FilterFamily.INSTANT_PRINT),
    BW_LAB("B&W Lab", FilterFamily.BLACK_WHITE_LAB),
    COMPACT("Compact & Retro", FilterFamily.COMPACT_NOSTALGIA),
    CAMERA("Camera", FilterFamily.CAMERA_CHARACTER),
    CREATIVE("Creative", FilterFamily.CREATIVE_EXPERIMENTAL),
}

@Composable
fun FilterStrip(
    presets: List<FilterPreset>,
    selectedPresetId: String,
    intensity: Float,
    favoriteIds: Set<String>,
    recentIds: List<String>,
    thumbnailSource: Bitmap?,
    thumbnailGenerator: FilterThumbnailGenerator?,
    onPresetSelected: (FilterPreset) -> Unit,
    onIntensityChanged: (Float) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onImportLut: ((Uri) -> Unit)? = null,
    onDeleteCustomLut: ((FilterPreset) -> Unit)? = null,
    userLookTagsById: Map<String, List<String>> = emptyMap(),
    onSaveLookClick: (() -> Unit)? = null,
    onDeleteUserLook: ((FilterPreset) -> Unit)? = null,
    isVideoMode: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    var activeTab by remember { mutableStateOf(FilterStripTab.ALL) }
    var searchExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var pendingDeletePreset by remember { mutableStateOf<FilterPreset?>(null) }

    val lutPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null && onImportLut != null) {
            onImportLut(uri)
            activeTab = FilterStripTab.CUSTOM
        }
    }

    val displayedPresets = remember(presets, activeTab, favoriteIds, recentIds, searchQuery, userLookTagsById) {
        val tabFamily = activeTab.family
        val byTab = when {
            activeTab == FilterStripTab.ALL -> presets
            activeTab == FilterStripTab.CUSTOM -> presets.filter { it.id == "original" || it.family == FilterFamily.CUSTOM_LUT || it.category == FilterCategory.CUSTOM }
            activeTab == FilterStripTab.FAVORITES -> presets.filter { it.id == "original" || it.id in favoriteIds }
            activeTab == FilterStripTab.RECENT -> {
                val byId = presets.associateBy { it.id }
                val recents = recentIds.mapNotNull { byId[it] }
                val orig = byId["original"]
                if (orig != null) listOf(orig) + recents else recents
            }
            tabFamily != null -> presets.filter { it.id == "original" || it.family == tabFamily }
            else -> presets
        }
        val pool = if (searchQuery.isBlank()) byTab else presets
        pool.filter { FilmLabSearch.matches(it, searchQuery, userLookTagsById) }
    }

    val selectedPreset = remember(presets, selectedPresetId) {
        presets.firstOrNull { it.id == selectedPresetId }
    }
    val showIntensity = selectedPresetId != "original"
    val isFavorite = selectedPresetId in favoriteIds

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(LumaBlack.copy(alpha = 0.84f))
            .padding(top = 8.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Filter header + full-width intensity slider so long names never collapse the slider
        if (showIntensity && selectedPreset != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = selectedPreset.displayName.uppercase(),
                        style = MaterialTheme.typography.labelMedium,
                        color = LumaAccent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (isVideoMode && selectedPreset.compatibility.hasApproximations) {
                        Text(
                            text = "APPROX FX",
                            style = MaterialTheme.typography.labelSmall,
                            color = LumaGreyPrimary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(LumaSurface)
                                .border(1.dp, LumaOutline, RoundedCornerShape(8.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    Text(
                        text = "${(intensity * 100f).roundToInt()}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = LumaWhite,
                    )
                    val isDeletableUserLook = selectedPreset.id.startsWith(UserLook.ID_PREFIX) && onDeleteUserLook != null
                    val isDeletableLut = selectedPreset.category == FilterCategory.CUSTOM &&
                        !selectedPreset.id.startsWith(UserLook.ID_PREFIX) &&
                        onDeleteCustomLut != null
                    if (isDeletableUserLook || isDeletableLut) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(LumaSurface)
                                .clickable { pendingDeletePreset = selectedPreset },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = if (isDeletableUserLook) "Delete custom look" else "Delete custom LUT",
                                tint = LumaErrorAccent,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(LumaSurface)
                            .clickable {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onToggleFavorite(selectedPresetId)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = if (isFavorite) "Remove favorite" else "Favorite filter",
                            tint = if (isFavorite) LumaFavoritePink else LumaGreyPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                if (selectedPreset.description.isNotBlank()) {
                    Text(
                        text = selectedPreset.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = LumaGreySecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Slider(
                    value = intensity,
                    onValueChange = onIntensityChanged,
                    valueRange = 0f..1f,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(30.dp),
                    colors = SliderDefaults.colors(
                        thumbColor = LumaWhite,
                        activeTrackColor = LumaAccent,
                        inactiveTrackColor = LumaWhite.copy(alpha = 0.22f),
                    ),
                )
            }
        }

        // Optional compact search field
        if (searchExpanded) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                singleLine = true,
                placeholder = {
                    Text(
                        text = "Search film looks, families, tags…",
                        style = MaterialTheme.typography.bodySmall,
                        color = LumaGreySecondary,
                    )
                },
                trailingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close search",
                        tint = LumaGreyPrimary,
                        modifier = Modifier
                            .size(16.dp)
                            .clickable {
                                searchQuery = ""
                                searchExpanded = false
                            },
                    )
                },
                textStyle = MaterialTheme.typography.bodySmall.copy(color = LumaWhite),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = LumaAccent,
                    unfocusedBorderColor = LumaOutline,
                    focusedContainerColor = LumaSurface,
                    unfocusedContainerColor = LumaSurface,
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp),
            )
        }

        // Category tabs
        LazyRow(
            contentPadding = PaddingValues(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item(key = "search_toggle") {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(if (searchExpanded) LumaAccentSoft else LumaSurface)
                        .border(1.dp, if (searchExpanded) LumaAccent else LumaOutline, CircleShape)
                        .clickable {
                            searchExpanded = !searchExpanded
                            if (!searchExpanded) searchQuery = ""
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = "Search Film Lab",
                        tint = if (searchExpanded) LumaAccent else LumaGreyPrimary,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
            items(FilterStripTab.entries) { tab ->
                val isSelected = tab == activeTab
                val bgColor by animateColorAsState(
                    targetValue = if (isSelected) LumaAccentSoft else Color.Transparent,
                    label = "filter_tab_bg",
                )
                val textColor by animateColorAsState(
                    targetValue = if (isSelected) LumaAccent else LumaGreySecondary,
                    label = "filter_tab_text",
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(bgColor)
                        .clickable { activeTab = tab }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = textColor,
                    )
                }
            }
            if (onSaveLookClick != null) {
                item(key = "save_look_chip") {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(LumaSurface)
                            .border(1.dp, LumaAccent.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                            .clickable(onClick = onSaveLookClick)
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "Save current look",
                            tint = LumaAccent,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = "LOOK",
                            style = MaterialTheme.typography.labelMedium,
                            color = LumaAccent,
                        )
                    }
                }
            }
            if (onImportLut != null) {
                item {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(LumaSurface)
                            .border(1.dp, LumaAccent.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                            .clickable { lutPickerLauncher.launch(arrayOf("*/*")) }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "Import .cube LUT",
                            tint = LumaAccent,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = "LUT",
                            style = MaterialTheme.typography.labelMedium,
                            color = LumaAccent,
                        )
                    }
                }
            }
        }

        // Actual filtered image thumbnail carousel
        LazyRow(
            contentPadding = PaddingValues(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (activeTab == FilterStripTab.CUSTOM && onImportLut != null) {
                item(key = "import_lut_card") {
                    ImportLutCard(
                        onClick = { lutPickerLauncher.launch(arrayOf("*/*")) },
                    )
                }
            }
            items(displayedPresets, key = { it.id }) { preset ->
                val isSelected = preset.id == selectedPresetId
                FilterThumbnailCard(
                    preset = preset,
                    isSelected = isSelected,
                    isFavorite = preset.id in favoriteIds,
                    thumbnailSource = thumbnailSource,
                    thumbnailGenerator = thumbnailGenerator,
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onPresetSelected(preset)
                    },
                )
            }
        }
    }

    pendingDeletePreset?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeletePreset = null },
            containerColor = LumaCharcoal,
            title = {
                Text(
                    text = "Delete custom LUT?",
                    style = MaterialTheme.typography.titleMedium,
                    color = LumaWhite,
                )
            },
            text = {
                Text(
                    text = "Remove \"${target.displayName}\" from your imported LUTs?",
                    style = MaterialTheme.typography.bodyMedium,
                    color = LumaGreyPrimary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeletePreset = null
                        if (target.id.startsWith(UserLook.ID_PREFIX)) {
                            onDeleteUserLook?.invoke(target)
                        } else {
                            onDeleteCustomLut?.invoke(target)
                        }
                    },
                ) {
                    Text(text = "Delete", color = LumaErrorAccent)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeletePreset = null }) {
                    Text(text = "Cancel", color = LumaWhite)
                }
            },
        )
    }
}

@Composable
private fun ImportLutCard(onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .width(64.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp),
    ) {
        Box(
            modifier = Modifier
                .size(58.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(LumaSurface)
                .border(1.dp, LumaAccent.copy(alpha = 0.6f), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = "Import .cube LUT",
                tint = LumaAccent,
                modifier = Modifier.size(22.dp),
            )
        }
        Text(
            text = "Import",
            style = MaterialTheme.typography.labelMedium,
            color = LumaAccent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun FilterThumbnailCard(
    preset: FilterPreset,
    isSelected: Boolean,
    isFavorite: Boolean,
    thumbnailSource: Bitmap?,
    thumbnailGenerator: FilterThumbnailGenerator?,
    onClick: () -> Unit,
) {
    var renderedBitmap by remember(preset.id, thumbnailSource) {
        mutableStateOf(thumbnailGenerator?.getCached(preset.id))
    }

    LaunchedEffect(preset.id, thumbnailSource) {
        if (thumbnailSource != null && thumbnailGenerator != null && renderedBitmap == null) {
            renderedBitmap = thumbnailGenerator.getOrRenderThumbnail(thumbnailSource, preset)
        }
    }

    val borderColor by animateColorAsState(
        targetValue = if (isSelected) LumaAccent else LumaOutline,
        label = "filter_card_border",
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .width(64.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp),
    ) {
        Box(
            modifier = Modifier
                .size(58.dp)
                .clip(RoundedCornerShape(10.dp))
                .border(
                    width = if (isSelected) 2.dp else 1.dp,
                    color = borderColor,
                    shape = RoundedCornerShape(10.dp),
                ),
        ) {
            val bmp = renderedBitmap
            if (bmp != null && !bmp.isRecycled) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = preset.displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(categoryFallbackBrush(preset.category)),
                )
            }

            if (isFavorite) {
                Icon(
                    imageVector = Icons.Rounded.Favorite,
                    contentDescription = null,
                    tint = LumaFavoritePink,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(11.dp),
                )
            }
        }

        Text(
            text = preset.displayName,
            style = MaterialTheme.typography.labelMedium,
            color = if (isSelected) LumaAccent else LumaWhite.copy(alpha = 0.85f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun categoryFallbackBrush(category: FilterCategory): Brush = when (category) {
    FilterCategory.ORIGINAL -> Brush.linearGradient(listOf(Color(0xFF424249), Color(0xFF1F1F24)))
    FilterCategory.FILM -> Brush.linearGradient(listOf(Color(0xFFDAB084), Color(0xFF745339)))
    FilterCategory.RETRO_DIGITAL -> Brush.linearGradient(listOf(Color(0xFFD7A56B), Color(0xFF6B4138)))
    FilterCategory.CINEMATIC -> Brush.linearGradient(listOf(Color(0xFFD48D5B), Color(0xFF234D63)))
    FilterCategory.DREAMY -> Brush.linearGradient(listOf(Color(0xFFE7B8C8), Color(0xFF8396B8)))
    FilterCategory.BLACK_WHITE -> Brush.linearGradient(listOf(Color(0xFFE4E4E4), Color(0xFF1B1B1E)))
    FilterCategory.CREATIVE -> Brush.linearGradient(listOf(Color(0xFFC47EE8), Color(0xFF3359B8)))
    FilterCategory.CUSTOM -> Brush.linearGradient(listOf(Color(0xFFE2C799), Color(0xFF2B241A)))
}
