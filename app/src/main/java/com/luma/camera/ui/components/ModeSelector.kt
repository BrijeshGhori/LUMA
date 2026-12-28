package com.luma.camera.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.luma.camera.domain.model.CaptureMode
import com.luma.camera.ui.theme.LumaAccent
import com.luma.camera.ui.theme.LumaGreySecondary
import com.luma.camera.ui.theme.LumaWhite

@Composable
fun ModeSelector(
    selectedMode: CaptureMode,
    enabled: Boolean,
    onModeSelected: (CaptureMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CaptureMode.entries.forEach { mode ->
            val isSelected = mode == selectedMode
            val textColor by animateColorAsState(
                targetValue = when {
                    !enabled && !isSelected -> LumaGreySecondary.copy(alpha = 0.45f)
                    isSelected -> LumaWhite
                    else -> LumaGreySecondary
                },
                label = "mode_label_color",
            )

            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(enabled = enabled && !isSelected) { onModeSelected(mode) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = mode.name,
                    style = MaterialTheme.typography.labelLarge,
                    color = textColor,
                )
                Box(
                    modifier = Modifier
                        .size(4.dp)
                        .clip(CircleShape)
                        .background(if (isSelected) LumaAccent else LumaWhite.copy(alpha = 0f)),
                )
            }
        }
    }
}
