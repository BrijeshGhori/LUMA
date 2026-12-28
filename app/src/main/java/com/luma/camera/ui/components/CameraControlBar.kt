package com.luma.camera.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.FlashAuto
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.luma.camera.domain.model.CaptureMode
import com.luma.camera.domain.model.FlashMode
import com.luma.camera.ui.theme.LumaAccent
import com.luma.camera.ui.theme.LumaGreySecondary
import com.luma.camera.ui.theme.LumaOutline
import com.luma.camera.ui.theme.LumaSurfaceTranslucent
import com.luma.camera.ui.theme.LumaWhite

@Composable
fun CameraTopControlBar(
    mode: CaptureMode,
    hasFlashUnit: Boolean,
    flashMode: FlashMode,
    isTorchEnabled: Boolean,
    isHdrSupported: Boolean,
    aspectRatioLabel: String,
    canSwitchCamera: Boolean,
    isRecording: Boolean,
    onFlashClick: () -> Unit,
    onAspectRatioClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onSwitchCameraClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val flashIcon = when {
                mode == CaptureMode.VIDEO && isTorchEnabled -> Icons.Rounded.FlashOn
                mode == CaptureMode.VIDEO -> Icons.Rounded.FlashOff
                flashMode == FlashMode.ON -> Icons.Rounded.FlashOn
                flashMode == FlashMode.AUTO -> Icons.Rounded.FlashAuto
                else -> Icons.Rounded.FlashOff
            }
            val flashActive = if (mode == CaptureMode.VIDEO) isTorchEnabled else flashMode != FlashMode.OFF

            TopIconButton(
                icon = flashIcon,
                contentDescription = if (mode == CaptureMode.VIDEO) "Toggle torch" else "Cycle flash",
                isActive = flashActive && hasFlashUnit,
                enabled = hasFlashUnit,
                onClick = onFlashClick,
            )

            // HDR / AUTO real hardware capability pill
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(LumaSurfaceTranslucent)
                    .border(1.dp, LumaOutline, RoundedCornerShape(14.dp))
                    .padding(horizontal = 9.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (isHdrSupported) "HDR" else "AUTO",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isHdrSupported) LumaAccent else LumaWhite.copy(alpha = 0.72f),
                )
            }
        }

        // Aspect ratio chip (4:3 / 16:9 / 1:1 / 2.39:1)
        val isCinemaScope = aspectRatioLabel == "2.39:1"
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(16.dp))
                .background(if (isCinemaScope) LumaAccent.copy(alpha = 0.16f) else LumaSurfaceTranslucent)
                .border(
                    width = 1.dp,
                    color = if (isCinemaScope) LumaAccent else LumaOutline,
                    shape = RoundedCornerShape(16.dp),
                )
                .clickable(enabled = !isRecording, onClick = onAspectRatioClick)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (isCinemaScope) {
                Box(
                    modifier = Modifier
                        .size(width = 12.dp, height = 5.dp)
                        .border(1.dp, LumaAccent, RoundedCornerShape(1.dp)),
                )
            }
            Text(
                text = aspectRatioLabel,
                style = MaterialTheme.typography.labelSmall,
                color = if (isCinemaScope) LumaAccent else LumaWhite,
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TopIconButton(
                icon = Icons.Rounded.Settings,
                contentDescription = "Camera settings",
                isActive = false,
                enabled = !isRecording,
                onClick = onSettingsClick,
            )
            TopIconButton(
                icon = Icons.Rounded.Cameraswitch,
                contentDescription = "Switch camera",
                isActive = false,
                enabled = canSwitchCamera && !isRecording,
                onClick = onSwitchCameraClick,
            )
        }
    }
}

@Composable
fun VideoSettingsBar(
    videoQualityLabel: String,
    canCycleVideoQuality: Boolean,
    videoFpsLabel: String,
    canCycleVideoFps: Boolean,
    recordAudioEnabled: Boolean,
    onVideoQualityClick: () -> Unit,
    onVideoFpsClick: () -> Unit,
    onAudioClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(22.dp))
            .background(LumaSurfaceTranslucent)
            .border(1.dp, LumaOutline, RoundedCornerShape(22.dp))
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VideoPillChip(
            label = videoQualityLabel,
            enabled = canCycleVideoQuality,
            onClick = onVideoQualityClick,
        )
        VideoPillChip(
            label = videoFpsLabel,
            enabled = canCycleVideoFps,
            onClick = onVideoFpsClick,
        )
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(if (recordAudioEnabled) LumaWhite.copy(alpha = 0.14f) else Color.Transparent)
                .clickable(onClick = onAudioClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (recordAudioEnabled) Icons.Rounded.Mic else Icons.Rounded.MicOff,
                contentDescription = if (recordAudioEnabled) "Mute microphone" else "Enable microphone",
                tint = if (recordAudioEnabled) LumaAccent else LumaGreySecondary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun VideoPillChip(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(LumaWhite.copy(alpha = if (enabled) 0.10f else 0.04f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (enabled) LumaWhite else LumaWhite.copy(alpha = 0.5f),
        )
    }
}

@Composable
private fun TopIconButton(
    icon: ImageVector,
    contentDescription: String,
    isActive: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val tint = when {
        !enabled -> LumaGreySecondary.copy(alpha = 0.35f)
        isActive -> LumaAccent
        else -> LumaWhite
    }
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(LumaSurfaceTranslucent)
            .border(
                width = 1.dp,
                color = if (isActive && enabled) LumaAccent.copy(alpha = 0.6f) else Color.Transparent,
                shape = CircleShape,
            )
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
    }
}
