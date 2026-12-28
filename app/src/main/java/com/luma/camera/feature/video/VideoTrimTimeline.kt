package com.luma.camera.feature.video

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.luma.camera.ui.theme.LumaAccent
import com.luma.camera.ui.theme.LumaBlack
import com.luma.camera.ui.theme.LumaGreyPrimary
import com.luma.camera.ui.theme.LumaSurface
import com.luma.camera.ui.theme.LumaWhite
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun VideoTrimTimeline(
    thumbnails: List<Bitmap>,
    durationMs: Long,
    trimStartMs: Long,
    trimEndMs: Long,
    currentPositionMs: Long,
    enabled: Boolean,
    onTrimChanged: (Long, Long) -> Unit,
    onTrimFinished: () -> Unit,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val safeDuration = durationMs.coerceAtLeast(1L)
    val startFrac = (trimStartMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
    val endFrac = (trimEndMs.toFloat() / safeDuration.toFloat()).coerceIn(startFrac, 1f)
    val playFrac = (currentPositionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
    val density = LocalDensity.current

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "IN ${formatMs(trimStartMs)}",
                style = MaterialTheme.typography.labelSmall,
                color = LumaGreyPrimary,
            )
            Text(
                text = "CLIP ${formatMs((trimEndMs - trimStartMs).coerceAtLeast(0L))}",
                style = MaterialTheme.typography.labelSmall,
                color = LumaAccent,
            )
            Text(
                text = "OUT ${formatMs(trimEndMs)}",
                style = MaterialTheme.typography.labelSmall,
                color = LumaGreyPrimary,
            )
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(LumaSurface),
        ) {
            val widthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
            val handleWidthDp = 14.dp
            val handleWidthPx = with(density) { handleWidthDp.toPx() }
            val startX = startFrac * widthPx
            val endX = endFrac * widthPx
            val playX = playFrac * widthPx

            // Frame thumbnail strip
            Row(modifier = Modifier.fillMaxSize()) {
                if (thumbnails.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize().background(LumaSurface))
                } else {
                    thumbnails.forEach { bmp ->
                        if (!bmp.isRecycled) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
                        }
                    }
                }
            }

            // Dimmed regions outside selected trim range
            if (startX > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(with(density) { startX.toDp() })
                        .background(LumaBlack.copy(alpha = 0.68f)),
                )
            }
            if (endX < widthPx) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .offset { IntOffset(endX.roundToInt(), 0) }
                        .width(with(density) { (widthPx - endX).toDp() })
                        .background(LumaBlack.copy(alpha = 0.68f)),
                )
            }

            // Active trim border
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .offset { IntOffset(startX.roundToInt(), 0) }
                    .width(with(density) { (endX - startX).coerceAtLeast(4f).toDp() })
                    .border(2.dp, LumaAccent, RoundedCornerShape(6.dp)),
            )

            // Playhead scrubber
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .offset { IntOffset((playX - 1.5f).roundToInt(), 0) }
                    .width(3.dp)
                    .background(LumaWhite)
                    .pointerInput(enabled, safeDuration, widthPx) {
                        if (!enabled) return@pointerInput
                        detectHorizontalDragGestures { change, dragAmount ->
                            change.consume()
                            val deltaMs = (dragAmount / widthPx * safeDuration).toLong()
                            onSeek((currentPositionMs + deltaMs).coerceIn(0L, safeDuration))
                        }
                    },
            )

            // Start drag handle
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .offset { IntOffset((startX - handleWidthPx * 0.2f).roundToInt(), 0) }
                    .width(handleWidthDp)
                    .clip(RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp))
                    .background(LumaAccent)
                    .pointerInput(enabled, safeDuration, widthPx, trimStartMs, trimEndMs) {
                        if (!enabled) return@pointerInput
                        detectHorizontalDragGestures(
                            onDragEnd = onTrimFinished,
                            onDragCancel = onTrimFinished,
                        ) { change, dragAmount ->
                            change.consume()
                            val nextStart = (trimStartMs + (dragAmount / widthPx * safeDuration).toLong())
                            onTrimChanged(nextStart, trimEndMs)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(modifier = Modifier.width(2.dp).height(18.dp).background(LumaBlack))
            }

            // End drag handle
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .offset { IntOffset((endX - handleWidthPx * 0.8f).roundToInt(), 0) }
                    .width(handleWidthDp)
                    .clip(RoundedCornerShape(topEnd = 6.dp, bottomEnd = 6.dp))
                    .background(LumaAccent)
                    .pointerInput(enabled, safeDuration, widthPx, trimStartMs, trimEndMs) {
                        if (!enabled) return@pointerInput
                        detectHorizontalDragGestures(
                            onDragEnd = onTrimFinished,
                            onDragCancel = onTrimFinished,
                        ) { change, dragAmount ->
                            change.consume()
                            val nextEnd = (trimEndMs + (dragAmount / widthPx * safeDuration).toLong())
                            onTrimChanged(trimStartMs, nextEnd)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(modifier = Modifier.width(2.dp).height(18.dp).background(Color.Black))
            }
        }
    }
}

internal fun formatMs(ms: Long): String {
    val safe = ms.coerceAtLeast(0L)
    val totalSec = safe / 1000L
    val tenths = (safe % 1000L) / 100L
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return String.format(Locale.US, "%02d:%02d.%d", min, sec, tenths)
}
