package com.luma.camera.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.luma.camera.ui.theme.LumaAccent
import com.luma.camera.ui.theme.LumaGreyPrimary
import com.luma.camera.ui.theme.LumaOutline
import com.luma.camera.ui.theme.LumaSurfaceTranslucent
import com.luma.camera.ui.theme.LumaWhite
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun ExposureSlider(
    exposureIndex: Int,
    minIndex: Int,
    maxIndex: Int,
    stepEv: Float,
    onExposureChanged: (Int) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (maxIndex <= minIndex) return

    val evValue = exposureIndex * stepEv
    val formattedEv = String.format(Locale.US, "%+.1f EV", evValue)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(LumaSurfaceTranslucent)
            .border(1.dp, LumaOutline, RoundedCornerShape(18.dp))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "EXPOSURE",
                style = MaterialTheme.typography.labelMedium,
                color = LumaGreyPrimary,
            )
            Text(
                text = formattedEv,
                style = MaterialTheme.typography.labelSmall,
                color = if (exposureIndex == 0) LumaWhite else LumaAccent,
                modifier = Modifier.clickable(onClick = onReset),
            )
        }
        Slider(
            value = exposureIndex.toFloat(),
            onValueChange = { onExposureChanged(it.roundToInt()) },
            valueRange = minIndex.toFloat()..maxIndex.toFloat(),
            colors = SliderDefaults.colors(
                thumbColor = LumaWhite,
                activeTrackColor = LumaAccent,
                inactiveTrackColor = LumaWhite.copy(alpha = 0.25f),
            ),
        )
    }
}
