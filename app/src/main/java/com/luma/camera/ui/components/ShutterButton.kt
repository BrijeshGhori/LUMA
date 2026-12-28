package com.luma.camera.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.luma.camera.domain.model.CaptureMode
import com.luma.camera.ui.theme.LumaAccent
import com.luma.camera.ui.theme.LumaRecordRed
import com.luma.camera.ui.theme.LumaWhite

@Composable
fun ShutterButton(
    mode: CaptureMode,
    isRecording: Boolean,
    isBusy: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val outerScale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.91f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "shutter_scale",
    )

    val innerSize by animateDpAsState(
        targetValue = when {
            mode == CaptureMode.VIDEO && isRecording -> 28.dp
            isBusy -> 52.dp
            else -> 62.dp
        },
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "shutter_inner_size",
    )

    val innerCorner by animateDpAsState(
        targetValue = if (mode == CaptureMode.VIDEO && isRecording) 8.dp else 32.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "shutter_inner_corner",
    )

    val innerColor by animateColorAsState(
        targetValue = when {
            !enabled -> LumaWhite.copy(alpha = 0.28f)
            mode == CaptureMode.VIDEO -> LumaRecordRed
            else -> LumaWhite
        },
        label = "shutter_inner_color",
    )

    val ringColor by animateColorAsState(
        targetValue = when {
            !enabled -> LumaWhite.copy(alpha = 0.30f)
            isRecording -> LumaRecordRed.copy(alpha = 0.72f)
            isPressed -> LumaAccent
            else -> LumaWhite
        },
        label = "shutter_ring_color",
    )

    val description = when {
        mode == CaptureMode.PHOTO -> "Capture photo"
        isRecording -> "Stop video recording"
        else -> "Start video recording"
    }

    Box(
        modifier = modifier
            .size(80.dp)
            .scale(outerScale)
            .clip(CircleShape)
            .border(BorderStroke(3.dp, ringColor), CircleShape)
            .semantics { contentDescription = description }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled && !isBusy,
                role = Role.Button,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onClick()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(innerSize)
                .clip(RoundedCornerShape(innerCorner))
                .background(innerColor),
        )
    }
}
