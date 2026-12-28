package com.luma.camera.feature.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.luma.camera.domain.model.DateStampAlignment
import com.luma.camera.domain.model.DateStampAnchor
import com.luma.camera.domain.model.DateStampCategory
import com.luma.camera.domain.model.DateStampConfig
import com.luma.camera.domain.model.DateStampFont
import com.luma.camera.domain.model.DateStampFormat
import com.luma.camera.domain.model.DateStampPreset
import com.luma.camera.domain.model.DateStampSourceMode
import com.luma.camera.domain.model.DateStampWeight
import com.luma.camera.feature.datestamp.DateStampCatalog
import com.luma.camera.ui.theme.LumaAccent
import com.luma.camera.ui.theme.LumaAccentSoft
import com.luma.camera.ui.theme.LumaBlack
import com.luma.camera.ui.theme.LumaCharcoal
import com.luma.camera.ui.theme.LumaGreyPrimary
import com.luma.camera.ui.theme.LumaGreySecondary
import com.luma.camera.ui.theme.LumaOutline
import com.luma.camera.ui.theme.LumaSurface
import com.luma.camera.ui.theme.LumaWhite
import java.util.Locale

private enum class StampStudioTab(val label: String) {
    STYLE("Style"),
    TEXT("Text"),
    POSITION("Position"),
    APPEARANCE("Appearance"),
}

private val StampPaletteColors: List<Long> = listOf(
    0xFFFFA858L, // Classic Quartz Amber
    0xFFFF5E24L, // Analog Burnt Orange
    0xFFFF4D3AL, // Retro Red LCD
    0xFFFFE066L, // Digicam Yellow
    0xFF66FF88L, // Green Digital LCD
    0xFFF5F3EEL, // Warm Film White
    0xFFFFFFFFL, // Pure White
    0xFFC7CCD1L, // Subtle Silver
    0xFF9BE7FFL, // Cool Y2K Cyan
    0xFFD9C2FFL, // Soft Lavender
    0xFF1A1A1AL, // Charcoal Black
    0xFF000000L, // Pure Black
)

private val StampBgPaletteColors: List<Long> = listOf(
    0xFF000000L,
    0xFF1A1C20L,
    0xFF2A180CL,
    0xFF0A140CL,
    0xFFF5F3EEL,
    0xFFFFFFFFL,
)

@Composable
fun DateStampStudioPanel(
    enabled: Boolean,
    config: DateStampConfig,
    savedPresets: List<DateStampPreset>,
    captureTimestampMs: Long,
    isExporting: Boolean,
    onToggleEnabled: () -> Unit,
    onSelectPreset: (DateStampPreset) -> Unit,
    onUpdateConfig: (debounceMs: Long, persistAsDefault: Boolean, transform: (DateStampConfig) -> DateStampConfig) -> Unit,
    onCommitGesture: () -> Unit,
    onResetToPreset: () -> Unit,
    onSavePreset: (String) -> Unit,
    onDeleteSavedPreset: (String) -> Unit,
    onToggleGps: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var activeTab by remember { mutableStateOf(StampStudioTab.STYLE) }
    var selectedCategory by remember { mutableStateOf<DateStampCategory?>(null) }
    var showSaveDialog by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Header row: On/Off toggle + Reset + Save Preset
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (enabled) LumaAccentSoft else LumaSurface)
                        .border(
                            width = 1.dp,
                            color = if (enabled) LumaAccent else LumaOutline,
                            shape = RoundedCornerShape(14.dp),
                        )
                        .clickable(enabled = !isExporting, onClick = onToggleEnabled)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = if (enabled) "STAMP ON" else "STAMP OFF",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (enabled) LumaAccent else LumaGreyPrimary,
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(LumaSurface)
                        .clickable(enabled = enabled && !isExporting, onClick = onResetToPreset)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.RestartAlt,
                        contentDescription = "Reset stamp",
                        tint = if (enabled) LumaWhite else LumaGreySecondary,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = "Reset",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (enabled) LumaWhite else LumaGreySecondary,
                    )
                }

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (enabled) LumaAccentSoft else LumaSurface)
                        .border(
                            width = 1.dp,
                            color = if (enabled) LumaAccent.copy(alpha = 0.5f) else LumaOutline,
                            shape = RoundedCornerShape(12.dp),
                        )
                        .clickable(enabled = enabled && !isExporting) { showSaveDialog = true }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.BookmarkAdd,
                        contentDescription = "Save preset",
                        tint = if (enabled) LumaAccent else LumaGreySecondary,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = "Save",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (enabled) LumaAccent else LumaGreySecondary,
                    )
                }
            }
        }

        // Sub-tabs
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            StampStudioTab.entries.forEach { tab ->
                val selected = tab == activeTab
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) LumaSurface else Color.Transparent)
                        .border(
                            width = 1.dp,
                            color = if (selected) LumaOutline else Color.Transparent,
                            shape = RoundedCornerShape(10.dp),
                        )
                        .clickable { activeTab = tab }
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) LumaAccent else LumaGreySecondary,
                        maxLines = 1,
                    )
                }
            }
        }

        // Sub-tab body
        when (activeTab) {
            StampStudioTab.STYLE -> StampStyleSection(
                config = config,
                savedPresets = savedPresets,
                selectedCategory = selectedCategory,
                captureTimestampMs = captureTimestampMs,
                isExporting = isExporting,
                onSelectCategory = { selectedCategory = it },
                onSelectPreset = onSelectPreset,
                onDeleteSavedPreset = onDeleteSavedPreset,
            )

            StampStudioTab.TEXT -> StampTextSection(
                enabled = enabled && !isExporting,
                config = config,
                onUpdateConfig = onUpdateConfig,
                onToggleGps = onToggleGps,
            )

            StampStudioTab.POSITION -> StampPositionSection(
                enabled = enabled && !isExporting,
                config = config,
                onUpdateConfig = onUpdateConfig,
                onCommitGesture = onCommitGesture,
            )

            StampStudioTab.APPEARANCE -> StampAppearanceSection(
                enabled = enabled && !isExporting,
                config = config,
                onUpdateConfig = onUpdateConfig,
                onCommitGesture = onCommitGesture,
            )
        }
    }

    if (showSaveDialog) {
        SaveStampPresetDialog(
            onDismiss = { showSaveDialog = false },
            onSave = { name ->
                showSaveDialog = false
                onSavePreset(name)
            },
        )
    }
}

@Composable
private fun StampStyleSection(
    config: DateStampConfig,
    savedPresets: List<DateStampPreset>,
    selectedCategory: DateStampCategory?,
    captureTimestampMs: Long,
    isExporting: Boolean,
    onSelectCategory: (DateStampCategory?) -> Unit,
    onSelectPreset: (DateStampPreset) -> Unit,
    onDeleteSavedPreset: (String) -> Unit,
) {
    val builtInCategories = remember {
        DateStampCategory.entries.filter { it != DateStampCategory.CUSTOM }
    }
    val allPresets = remember(savedPresets) {
        savedPresets + DateStampCatalog.presets
    }
    val visiblePresets = remember(allPresets, selectedCategory) {
        when (selectedCategory) {
            null -> allPresets
            DateStampCategory.CUSTOM -> savedPresets
            else -> DateStampCatalog.presets.filter { it.category == selectedCategory }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                StampChip(
                    label = "All",
                    selected = selectedCategory == null,
                    onClick = { onSelectCategory(null) },
                )
            }
            if (savedPresets.isNotEmpty()) {
                item {
                    StampChip(
                        label = "Saved (${savedPresets.size})",
                        selected = selectedCategory == DateStampCategory.CUSTOM,
                        onClick = { onSelectCategory(DateStampCategory.CUSTOM) },
                    )
                }
            }
            items(builtInCategories) { cat ->
                StampChip(
                    label = cat.label,
                    selected = selectedCategory == cat,
                    onClick = { onSelectCategory(cat) },
                )
            }
        }

        LazyRow(
            contentPadding = PaddingValues(vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(visiblePresets, key = { it.id }) { preset ->
                val isSelected = preset.id == config.presetId
                val sample = remember(preset, captureTimestampMs) {
                    preset.config.resolveDisplayText(captureTimestampMs = captureTimestampMs)
                        .lineSequence()
                        .firstOrNull()
                        .orEmpty()
                }
                val bgTint = if (preset.config.backgroundEnabled) {
                    Color(preset.config.backgroundColorArgb.toInt())
                        .copy(alpha = preset.config.backgroundOpacity.coerceIn(0.25f, 0.9f))
                } else {
                    LumaBlack.copy(alpha = 0.72f)
                }

                Box(
                    modifier = Modifier
                        .width(126.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (isSelected) LumaAccentSoft else LumaSurface)
                        .border(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) LumaAccent else LumaOutline,
                            shape = RoundedCornerShape(14.dp),
                        )
                        .clickable(enabled = !isExporting) { onSelectPreset(preset) }
                        .padding(8.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(bgTint)
                                .padding(horizontal = 6.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = sample.take(15),
                                color = Color(preset.config.textColorArgb.toInt()),
                                fontFamily = preset.config.font.toComposeFontFamily(),
                                fontWeight = preset.config.fontWeight.toComposeWeight(),
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = preset.name,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSelected) LumaAccent else LumaWhite,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (preset.isUserSaved) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Delete preset",
                                    tint = LumaGreyPrimary,
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clickable { onDeleteSavedPreset(preset.id) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StampTextSection(
    enabled: Boolean,
    config: DateStampConfig,
    onUpdateConfig: (Long, Boolean, (DateStampConfig) -> DateStampConfig) -> Unit,
    onToggleGps: (Boolean) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 178.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Source mode selector
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DateStampSourceMode.entries.forEach { mode ->
                StampChip(
                    label = mode.label,
                    selected = config.sourceMode == mode,
                    enabled = enabled,
                    onClick = { onUpdateConfig(0L, false) { it.copy(sourceMode = mode) } },
                )
            }
            StampChip(
                label = "UPPER",
                selected = config.uppercaseText,
                enabled = enabled && config.sourceMode != DateStampSourceMode.CUSTOM_TEXT,
                onClick = { onUpdateConfig(0L, false) { it.copy(uppercaseText = !it.uppercaseText) } },
            )
        }

        if (config.sourceMode == DateStampSourceMode.CUSTOM_TEXT) {
            CompactTextField(
                value = config.customText,
                placeholder = "Custom stamp text (e.g. TOKYO '26)",
                enabled = enabled,
                onValueChange = { text -> onUpdateConfig(120L, false) { it.copy(customText = text.take(40)) } },
            )
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(DateStampFormat.entries) { fmt ->
                    StampChip(
                        label = fmt.label,
                        selected = config.format == fmt,
                        enabled = enabled,
                        onClick = { onUpdateConfig(0L, false) { it.copy(format = fmt) } },
                    )
                }
            }
        }

        // Metadata toggles: Camera Name + Opt-in GPS
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StampChip(
                label = if (config.includeCameraName) "Camera: On" else "Camera: Off",
                selected = config.includeCameraName,
                enabled = enabled,
                onClick = { onUpdateConfig(0L, false) { it.copy(includeCameraName = !it.includeCameraName) } },
            )
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (config.includeGps) LumaAccentSoft else LumaSurface)
                    .border(
                        width = 1.dp,
                        color = if (config.includeGps) LumaAccent else LumaOutline,
                        shape = RoundedCornerShape(12.dp),
                    )
                    .clickable(enabled = enabled) { onToggleGps(!config.includeGps) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.LocationOn,
                    contentDescription = null,
                    tint = if (config.includeGps) LumaAccent else LumaGreyPrimary,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = if (config.includeGps) "GPS: On" else "GPS: Off",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (config.includeGps) LumaAccent else LumaWhite,
                )
            }
        }

        if (config.includeCameraName) {
            CompactTextField(
                value = config.cameraNameOverride,
                placeholder = "Optional camera name (default: device model)",
                enabled = enabled,
                onValueChange = { text -> onUpdateConfig(120L, false) { it.copy(cameraNameOverride = text.take(28)) } },
            )
        }

        CompactTextField(
            value = config.locationText,
            placeholder = "Optional location label (e.g. Kyoto, JP)",
            enabled = enabled,
            onValueChange = { text -> onUpdateConfig(120L, false) { it.copy(locationText = text.take(32)) } },
        )
    }
}

@Composable
private fun StampPositionSection(
    enabled: Boolean,
    config: DateStampConfig,
    onUpdateConfig: (Long, Boolean, (DateStampConfig) -> DateStampConfig) -> Unit,
    onCommitGesture: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 178.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 3x3 anchor grid
        Column(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(LumaSurface)
                .border(1.dp, LumaOutline, RoundedCornerShape(12.dp))
                .padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val rows = listOf(
                listOf(DateStampAnchor.TOP_LEFT, DateStampAnchor.TOP_CENTER, DateStampAnchor.TOP_RIGHT),
                listOf(DateStampAnchor.MIDDLE_LEFT, DateStampAnchor.CENTER, DateStampAnchor.MIDDLE_RIGHT),
                listOf(DateStampAnchor.BOTTOM_LEFT, DateStampAnchor.BOTTOM_CENTER, DateStampAnchor.BOTTOM_RIGHT),
            )
            rows.forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    row.forEach { anchor ->
                        val selected = config.anchor == anchor
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (selected) LumaAccentSoft else LumaBlack.copy(alpha = 0.5f))
                                .border(
                                    width = 1.dp,
                                    color = if (selected) LumaAccent else LumaOutline,
                                    shape = RoundedCornerShape(6.dp),
                                )
                                .clickable(enabled = enabled) {
                                    onUpdateConfig(0L, false) {
                                        it.copy(anchor = anchor, offsetXFraction = 0f, offsetYFraction = 0f)
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(if (selected) 7.dp else 4.dp)
                                    .clip(CircleShape)
                                    .background(if (selected) LumaAccent else LumaGreySecondary),
                            )
                        }
                    }
                }
            }
            Text(
                text = "Drag on photo",
                style = MaterialTheme.typography.labelSmall,
                color = LumaGreySecondary,
                fontSize = 9.sp,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            CompactSlider(
                label = "Offset X",
                valueText = String.format(Locale.US, "%+.0f%%", config.offsetXFraction * 100f),
                value = config.offsetXFraction,
                range = -0.8f..0.8f,
                enabled = enabled,
                onChange = { v -> onUpdateConfig(28L, false) { it.copy(offsetXFraction = v) } },
                onFinished = onCommitGesture,
            )
            CompactSlider(
                label = "Offset Y",
                valueText = String.format(Locale.US, "%+.0f%%", config.offsetYFraction * 100f),
                value = config.offsetYFraction,
                range = -0.8f..0.8f,
                enabled = enabled,
                onChange = { v -> onUpdateConfig(28L, false) { it.copy(offsetYFraction = v) } },
                onFinished = onCommitGesture,
            )
            CompactSlider(
                label = "Margin",
                valueText = String.format(Locale.US, "%.1f%%", config.marginFraction * 100f),
                value = config.marginFraction,
                range = 0f..0.14f,
                enabled = enabled,
                onChange = { v -> onUpdateConfig(28L, false) { it.copy(marginFraction = v) } },
                onFinished = onCommitGesture,
            )
            CompactSlider(
                label = "Rotation",
                valueText = String.format(Locale.US, "%+.0f°", config.rotationDegrees),
                value = config.rotationDegrees,
                range = -30f..30f,
                enabled = enabled,
                onChange = { v -> onUpdateConfig(28L, false) { it.copy(rotationDegrees = v) } },
                onFinished = onCommitGesture,
            )
        }
    }
}

@Composable
private fun StampAppearanceSection(
    enabled: Boolean,
    config: DateStampConfig,
    onUpdateConfig: (Long, Boolean, (DateStampConfig) -> DateStampConfig) -> Unit,
    onCommitGesture: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 178.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Font family row
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(DateStampFont.entries) { font ->
                StampChip(
                    label = font.label,
                    selected = config.font == font,
                    enabled = enabled,
                    onClick = { onUpdateConfig(0L, false) { it.copy(font = font) } },
                )
            }
        }

        // Weight + alignment
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DateStampWeight.entries.forEach { weight ->
                StampChip(
                    label = weight.label,
                    selected = config.fontWeight == weight,
                    enabled = enabled,
                    onClick = { onUpdateConfig(0L, false) { it.copy(fontWeight = weight) } },
                )
            }
            DateStampAlignment.entries.forEach { align ->
                StampChip(
                    label = align.label.take(1),
                    selected = config.textAlignment == align,
                    enabled = enabled,
                    onClick = { onUpdateConfig(0L, false) { it.copy(textAlignment = align) } },
                )
            }
        }

        // Text colour swatches
        Text("Text Colour", style = MaterialTheme.typography.labelSmall, color = LumaGreyPrimary)
        SwatchRow(
            colors = StampPaletteColors,
            selectedColor = config.textColorArgb,
            enabled = enabled,
            onSelect = { argb -> onUpdateConfig(0L, false) { it.copy(textColorArgb = argb) } },
        )

        CompactSlider(
            label = "Size",
            valueText = String.format(Locale.US, "%.1f%%", config.fontSizeFraction * 100f),
            value = config.fontSizeFraction,
            range = 0.012f..0.065f,
            enabled = enabled,
            onChange = { v -> onUpdateConfig(28L, false) { it.copy(fontSizeFraction = v) } },
            onFinished = onCommitGesture,
        )
        CompactSlider(
            label = "Opacity",
            valueText = String.format(Locale.US, "%.0f%%", config.opacity * 100f),
            value = config.opacity,
            range = 0.15f..1f,
            enabled = enabled,
            onChange = { v -> onUpdateConfig(28L, false) { it.copy(opacity = v) } },
            onFinished = onCommitGesture,
        )
        CompactSlider(
            label = "Spacing",
            valueText = String.format(Locale.US, "%.2fem", config.letterSpacingEm),
            value = config.letterSpacingEm,
            range = -0.02f..0.30f,
            enabled = enabled,
            onChange = { v -> onUpdateConfig(28L, false) { it.copy(letterSpacingEm = v) } },
            onFinished = onCommitGesture,
        )

        // Effect toggles: Outline / Shadow / Background
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StampChip(
                label = if (config.outlineEnabled) "Outline: On" else "Outline",
                selected = config.outlineEnabled,
                enabled = enabled,
                onClick = { onUpdateConfig(0L, false) { it.copy(outlineEnabled = !it.outlineEnabled) } },
            )
            StampChip(
                label = if (config.shadowEnabled) "Shadow: On" else "Shadow",
                selected = config.shadowEnabled,
                enabled = enabled,
                onClick = { onUpdateConfig(0L, false) { it.copy(shadowEnabled = !it.shadowEnabled) } },
            )
            StampChip(
                label = if (config.backgroundEnabled) "BG: On" else "BG Pill",
                selected = config.backgroundEnabled,
                enabled = enabled,
                onClick = { onUpdateConfig(0L, false) { it.copy(backgroundEnabled = !it.backgroundEnabled) } },
            )
        }

        if (config.outlineEnabled) {
            CompactSlider(
                label = "Outline Width",
                valueText = String.format(Locale.US, "%.0f%%", config.outlineWidthFraction * 100f),
                value = config.outlineWidthFraction,
                range = 0.02f..0.20f,
                enabled = enabled,
                onChange = { v -> onUpdateConfig(28L, false) { it.copy(outlineWidthFraction = v) } },
                onFinished = onCommitGesture,
            )
            SwatchRow(
                colors = StampBgPaletteColors,
                selectedColor = config.outlineColorArgb,
                enabled = enabled,
                onSelect = { argb -> onUpdateConfig(0L, false) { it.copy(outlineColorArgb = argb) } },
            )
        }

        if (config.shadowEnabled) {
            CompactSlider(
                label = "Shadow Glow",
                valueText = String.format(Locale.US, "%.0f%%", config.shadowBlurFraction * 100f),
                value = config.shadowBlurFraction,
                range = 0.05f..0.80f,
                enabled = enabled,
                onChange = { v -> onUpdateConfig(28L, false) { it.copy(shadowBlurFraction = v) } },
                onFinished = onCommitGesture,
            )
            SwatchRow(
                colors = StampPaletteColors,
                selectedColor = config.shadowColorArgb,
                enabled = enabled,
                onSelect = { argb -> onUpdateConfig(0L, false) { it.copy(shadowColorArgb = argb) } },
            )
        }

        if (config.backgroundEnabled) {
            SwatchRow(
                colors = StampBgPaletteColors,
                selectedColor = config.backgroundColorArgb,
                enabled = enabled,
                onSelect = { argb -> onUpdateConfig(0L, false) { it.copy(backgroundColorArgb = argb) } },
            )
            CompactSlider(
                label = "BG Opacity",
                valueText = String.format(Locale.US, "%.0f%%", config.backgroundOpacity * 100f),
                value = config.backgroundOpacity,
                range = 0.1f..1f,
                enabled = enabled,
                onChange = { v -> onUpdateConfig(28L, false) { it.copy(backgroundOpacity = v) } },
                onFinished = onCommitGesture,
            )
            CompactSlider(
                label = "BG Radius",
                valueText = String.format(Locale.US, "%.0f%%", config.backgroundCornerRadiusFraction * 100f),
                value = config.backgroundCornerRadiusFraction,
                range = 0f..0.5f,
                enabled = enabled,
                onChange = { v -> onUpdateConfig(28L, false) { it.copy(backgroundCornerRadiusFraction = v) } },
                onFinished = onCommitGesture,
            )
            CompactSlider(
                label = "BG Padding",
                valueText = String.format(Locale.US, "%.0f%%", config.backgroundPaddingFraction * 100f),
                value = config.backgroundPaddingFraction,
                range = 0.1f..0.9f,
                enabled = enabled,
                onChange = { v -> onUpdateConfig(28L, false) { it.copy(backgroundPaddingFraction = v) } },
                onFinished = onCommitGesture,
            )
        }
    }
}

@Composable
private fun SwatchRow(
    colors: List<Long>,
    selectedColor: Long,
    enabled: Boolean,
    onSelect: (Long) -> Unit,
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(colors) { argb ->
            val selected = argb == selectedColor
            Box(
                modifier = Modifier
                    .size(if (selected) 24.dp else 22.dp)
                    .clip(CircleShape)
                    .background(Color(argb.toInt()))
                    .border(
                        width = if (selected) 2.dp else 1.dp,
                        color = if (selected) LumaAccent else LumaWhite.copy(alpha = 0.35f),
                        shape = CircleShape,
                    )
                    .clickable(enabled = enabled) { onSelect(argb) },
            )
        }
    }
}

@Composable
private fun StampChip(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) LumaAccentSoft else LumaSurface)
            .border(
                width = 1.dp,
                color = if (selected) LumaAccent else LumaOutline,
                shape = RoundedCornerShape(12.dp),
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = when {
                !enabled -> LumaGreySecondary.copy(alpha = 0.5f)
                selected -> LumaAccent
                else -> LumaWhite
            },
            maxLines = 1,
        )
    }
}

@Composable
private fun CompactSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    onChange: (Float) -> Unit,
    onFinished: () -> Unit,
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = LumaGreyPrimary,
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelSmall,
                color = LumaWhite,
            )
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            onValueChangeFinished = onFinished,
            valueRange = range,
            enabled = enabled,
            colors = SliderDefaults.colors(
                thumbColor = LumaWhite,
                activeTrackColor = LumaAccent,
                inactiveTrackColor = LumaWhite.copy(alpha = 0.22f),
            ),
        )
    }
}

@Composable
private fun CompactTextField(
    value: String,
    placeholder: String,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        singleLine = true,
        placeholder = {
            Text(
                text = placeholder,
                style = MaterialTheme.typography.bodySmall,
                color = LumaGreySecondary,
            )
        },
        textStyle = MaterialTheme.typography.bodySmall.copy(color = LumaWhite),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = LumaAccent,
            unfocusedBorderColor = LumaOutline,
            cursorColor = LumaAccent,
            focusedContainerColor = LumaSurface,
            unfocusedContainerColor = LumaSurface,
        ),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun SaveStampPresetDialog(
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(LumaCharcoal)
                .border(1.dp, LumaOutline, RoundedCornerShape(20.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Save Stamp Preset",
                style = MaterialTheme.typography.titleMedium,
                color = LumaWhite,
            )
            CompactTextField(
                value = name,
                placeholder = "Preset name (e.g. Tokyo Night)",
                enabled = true,
                onValueChange = { name = it.take(28) },
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = "Cancel",
                        style = MaterialTheme.typography.labelLarge,
                        color = LumaGreyPrimary,
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(LumaAccent)
                        .clickable { onSave(name) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = "Save",
                        style = MaterialTheme.typography.labelLarge,
                        color = LumaBlack,
                    )
                }
            }
        }
    }
}

private fun DateStampFont.toComposeFontFamily(): FontFamily = when (this) {
    DateStampFont.DIGITAL_MONO,
    DateStampFont.MONOSPACE,
    DateStampFont.TYPEWRITER,
    -> FontFamily.Monospace
    DateStampFont.SERIF -> FontFamily.Serif
    else -> FontFamily.SansSerif
}

private fun DateStampWeight.toComposeWeight(): FontWeight = when (this) {
    DateStampWeight.NORMAL -> FontWeight.Normal
    DateStampWeight.MEDIUM -> FontWeight.Medium
    DateStampWeight.BOLD -> FontWeight.Bold
}
