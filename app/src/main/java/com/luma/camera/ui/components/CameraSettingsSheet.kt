package com.luma.camera.ui.components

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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luma.camera.domain.model.AspectRatioOption
import com.luma.camera.domain.model.DateStampFont
import com.luma.camera.domain.model.DateStampPreset
import com.luma.camera.domain.model.VideoFpsOption
import com.luma.camera.domain.model.VideoQualityOption
import com.luma.camera.feature.datestamp.DateStampCatalog
import com.luma.camera.ui.theme.LumaAccent
import com.luma.camera.ui.theme.LumaAccentSoft
import com.luma.camera.ui.theme.LumaBlack
import com.luma.camera.ui.theme.LumaCharcoal
import com.luma.camera.ui.theme.LumaGreyPrimary
import com.luma.camera.ui.theme.LumaOutline
import com.luma.camera.ui.theme.LumaOutlineSubtle
import com.luma.camera.ui.theme.LumaSurface
import com.luma.camera.ui.theme.LumaWhite

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CameraSettingsSheet(
    aspectRatio: AspectRatioOption,
    showGrid: Boolean,
    recordAudioEnabled: Boolean,
    dateStampEnabled: Boolean,
    dateStampIncludeGps: Boolean,
    selectedDateStampPresetId: String,
    savedDateStampPresets: List<DateStampPreset>,
    supportedVideoQualities: List<VideoQualityOption>,
    selectedVideoQuality: VideoQualityOption,
    supportedVideoFps: List<VideoFpsOption>,
    selectedVideoFps: VideoFpsOption,
    onSelectAspectRatio: (AspectRatioOption) -> Unit,
    onToggleGrid: () -> Unit,
    onToggleAudio: () -> Unit,
    onToggleDateStamp: () -> Unit,
    onToggleDateStampGps: (Boolean) -> Unit,
    onSelectDateStampPreset: (DateStampPreset) -> Unit,
    onSelectVideoQuality: (VideoQualityOption) -> Unit,
    onSelectVideoFps: (VideoFpsOption) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = LumaCharcoal,
        contentColor = LumaWhite,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = "CAMERA SETTINGS",
                style = MaterialTheme.typography.labelLarge,
                color = LumaWhite,
            )

            // Aspect ratio selector
            SettingChipRow(
                label = "Aspect Ratio",
                options = AspectRatioOption.entries,
                selected = aspectRatio,
                labelProvider = { it.label },
                onSelected = onSelectAspectRatio,
            )

            // Video resolution selector (4K / 1080p)
            if (supportedVideoQualities.isNotEmpty()) {
                SettingChipRow(
                    label = "Video Resolution",
                    options = supportedVideoQualities,
                    selected = selectedVideoQuality,
                    labelProvider = { it.label },
                    onSelected = onSelectVideoQuality,
                )
            }

            // Video FPS selector (30 / 60)
            if (supportedVideoFps.isNotEmpty()) {
                SettingChipRow(
                    label = "Video Frame Rate",
                    options = supportedVideoFps,
                    selected = selectedVideoFps,
                    labelProvider = { it.label },
                    onSelected = onSelectVideoFps,
                )
            }

            HorizontalDivider(color = LumaOutlineSubtle)

            SettingSwitchRow(
                title = "Composition Grid",
                subtitle = "Rule-of-thirds overlay in viewfinder",
                checked = showGrid,
                onCheckedChange = { onToggleGrid() },
            )
            SettingSwitchRow(
                title = "Record Audio",
                subtitle = "Capture microphone audio in video mode",
                checked = recordAudioEnabled,
                onCheckedChange = { onToggleAudio() },
            )
            SettingSwitchRow(
                title = "Analog Date Stamp",
                subtitle = "Stamp captured photos (customize in Editor → Stamp)",
                checked = dateStampEnabled,
                onCheckedChange = { onToggleDateStamp() },
            )

            if (dateStampEnabled) {
                val allPresets = remember(savedDateStampPresets) {
                    savedDateStampPresets + DateStampCatalog.presets
                }
                val previewTime = remember { System.currentTimeMillis() }
                LazyRow(
                    contentPadding = PaddingValues(vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(allPresets, key = { it.id }) { preset ->
                        val isSelected = preset.id == selectedDateStampPresetId
                        val sampleText = remember(preset, previewTime) {
                            preset.config.resolveDisplayText(captureTimestampMs = previewTime).lineSequence().firstOrNull().orEmpty()
                        }
                        val sampleColor = Color(preset.config.textColorArgb.toInt())
                        val fontFamily = when (preset.config.font) {
                            DateStampFont.DIGITAL_MONO,
                            DateStampFont.MONOSPACE,
                            DateStampFont.TYPEWRITER,
                            -> FontFamily.Monospace
                            DateStampFont.SERIF -> FontFamily.Serif
                            else -> FontFamily.SansSerif
                        }
                        Column(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isSelected) LumaAccentSoft else LumaSurface)
                                .border(
                                    width = 1.dp,
                                    color = if (isSelected) LumaAccent else LumaOutline,
                                    shape = RoundedCornerShape(12.dp),
                                )
                                .clickable { onSelectDateStampPreset(preset) }
                                .padding(horizontal = 11.dp, vertical = 7.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = sampleText.take(14),
                                color = sampleColor,
                                fontFamily = fontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.sp,
                                maxLines = 1,
                            )
                            Text(
                                text = if (preset.isUserSaved) "★ ${preset.name}" else preset.name,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSelected) LumaAccent else LumaGreyPrimary,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            SettingSwitchRow(
                title = "Save GPS in Photo EXIF",
                subtitle = "Embed location in new photos (works in Editor → Stamp)",
                checked = dateStampIncludeGps,
                onCheckedChange = onToggleDateStampGps,
            )

            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

@Composable
private fun <T> SettingChipRow(
    label: String,
    options: List<T>,
    selected: T,
    labelProvider: (T) -> String,
    onSelected: (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = LumaGreyPrimary,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { option ->
                val isSelected = option == selected
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (isSelected) LumaAccentSoft else LumaSurface)
                        .border(
                            width = 1.dp,
                            color = if (isSelected) LumaAccent else LumaOutline,
                            shape = RoundedCornerShape(16.dp),
                        )
                        .clickable { onSelected(option) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = labelProvider(option),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isSelected) LumaAccent else LumaWhite,
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) },
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = LumaWhite,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelMedium,
                color = LumaGreyPrimary,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = LumaBlack,
                checkedTrackColor = LumaAccent,
                uncheckedThumbColor = LumaWhite,
                uncheckedTrackColor = LumaSurface,
            ),
        )
    }
}
