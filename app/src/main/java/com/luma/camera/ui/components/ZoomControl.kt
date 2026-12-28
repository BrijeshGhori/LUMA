package com.luma.camera.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.luma.camera.ui.theme.LumaAccent
import com.luma.camera.ui.theme.LumaBlack
import com.luma.camera.ui.theme.LumaOutline
import com.luma.camera.ui.theme.LumaWhite
import java.util.Locale
import kotlin.math.abs

@Composable
fun ZoomControl(
    currentZoom: Float,
    quickStops: List<Float>,
    onZoomSelected: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (quickStops.size <= 1) return

    val activeStop = quickStops.minByOrNull { abs(it - currentZoom) } ?: quickStops.first()

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(28.dp))
            .background(LumaBlack.copy(alpha = 0.68f))
            .border(1.dp, LumaOutline, RoundedCornerShape(28.dp))
            .padding(horizontal = 6.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        quickStops.forEach { stop ->
            val isSelected = abs(stop - activeStop) < 0.01f
            val displayValue = if (isSelected) currentZoom else stop
            val label = formatZoomLabel(displayValue, includeSuffix = isSelected)

            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(
                        if (isSelected) LumaWhite.copy(alpha = 0.22f) else LumaWhite.copy(alpha = 0.04f),
                    )
                    .border(
                        width = if (isSelected) 1.dp else 0.dp,
                        color = if (isSelected) LumaAccent.copy(alpha = 0.8f) else LumaWhite.copy(alpha = 0f),
                        shape = CircleShape,
                    )
                    .clickable { onZoomSelected(stop) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isSelected) LumaAccent else LumaWhite.copy(alpha = 0.9f),
                )
            }
        }
    }
}

private fun formatZoomLabel(ratio: Float, includeSuffix: Boolean): String {
    val formatted = if (abs(ratio - ratio.toInt()) < 0.05f) {
        ratio.toInt().toString()
    } else {
        String.format(Locale.US, "%.1f", ratio)
    }
    return if (includeSuffix) "${formatted}x" else formatted
}
