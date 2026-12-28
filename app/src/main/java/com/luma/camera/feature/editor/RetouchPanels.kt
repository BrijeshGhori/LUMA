package com.luma.camera.feature.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoFixNormal
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.luma.camera.core.graphics.RetouchProcessor
import com.luma.camera.domain.model.RetouchPoint
import com.luma.camera.domain.model.RetouchState
import com.luma.camera.domain.model.RetouchStroke
import com.luma.camera.domain.model.RetouchTool
import com.luma.camera.ui.theme.LumaAccent
import com.luma.camera.ui.theme.LumaAccentSoft
import com.luma.camera.ui.theme.LumaErrorAccent
import com.luma.camera.ui.theme.LumaGreyPrimary
import com.luma.camera.ui.theme.LumaGreySecondary
import com.luma.camera.ui.theme.LumaOutline
import com.luma.camera.ui.theme.LumaSurface
import com.luma.camera.ui.theme.LumaWhite
import java.util.Locale
import kotlin.math.min

private enum class RetouchSliderMode {
    SIZE,
    STRENGTH,
}

@Composable
internal fun RetouchPanel(
    retouch: RetouchState,
    activeTool: RetouchTool,
    eraserActive: Boolean,
    brushSize: Float,
    strength: Float,
    enabled: Boolean,
    onSelectTool: (RetouchTool) -> Unit,
    onToggleEraser: (Boolean) -> Unit,
    onBrushSizeChanged: (Float) -> Unit,
    onStrengthChanged: (Float) -> Unit,
    onUndoLastStroke: () -> Unit,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var sliderMode by remember { mutableStateOf(RetouchSliderMode.SIZE) }

    val strengthLabel = when (activeTool) {
        RetouchTool.REMOVE -> "Texture Blend"
        RetouchTool.BLUR -> "Blur Amount"
        RetouchTool.PIXELATE -> "Block Size"
    }

    val sliderValue = if (sliderMode == RetouchSliderMode.SIZE) brushSize else strength
    val sliderRange = if (sliderMode == RetouchSliderMode.SIZE) {
        RetouchStroke.MIN_BRUSH_SIZE..RetouchStroke.MAX_BRUSH_SIZE
    } else {
        RetouchStroke.MIN_STRENGTH..RetouchStroke.MAX_STRENGTH
    }
    val sliderValueText = if (sliderMode == RetouchSliderMode.SIZE) {
        String.format(Locale.US, "%d%%", ((brushSize / RetouchStroke.MAX_BRUSH_SIZE) * 100f).toInt().coerceIn(8, 100))
    } else {
        String.format(Locale.US, "%d%%", (strength * 100f).toInt())
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Header row: Size / Strength toggle + live stroke count
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RetouchSmallPill(
                    label = "Size",
                    selected = sliderMode == RetouchSliderMode.SIZE,
                    enabled = enabled && !eraserActive,
                    onClick = { sliderMode = RetouchSliderMode.SIZE },
                )
                RetouchSmallPill(
                    label = strengthLabel,
                    selected = sliderMode == RetouchSliderMode.STRENGTH,
                    enabled = enabled && !eraserActive,
                    onClick = { sliderMode = RetouchSliderMode.STRENGTH },
                )
            }
            Text(
                text = if (eraserActive) "TAP/DRAG TO ERASE" else sliderValueText,
                style = MaterialTheme.typography.labelSmall,
                color = if (eraserActive) LumaErrorAccent else LumaAccent,
            )
        }

        if (!eraserActive) {
            Slider(
                value = sliderValue.coerceIn(sliderRange.start, sliderRange.endInclusive),
                onValueChange = { next ->
                    if (sliderMode == RetouchSliderMode.SIZE) {
                        onBrushSizeChanged(next)
                    } else {
                        onStrengthChanged(next)
                    }
                },
                valueRange = sliderRange,
                enabled = enabled,
                modifier = Modifier.padding(horizontal = 18.dp),
                colors = SliderDefaults.colors(
                    thumbColor = LumaWhite,
                    activeTrackColor = LumaAccent,
                    inactiveTrackColor = LumaWhite.copy(alpha = 0.22f),
                ),
            )
        } else {
            Text(
                text = "Drag over any retouched area to remove that stroke.",
                style = MaterialTheme.typography.bodySmall,
                color = LumaGreySecondary,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
            )
        }

        // Tools + Eraser + Undo/Clear strip
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(RetouchTool.entries) { tool ->
                val icon = when (tool) {
                    RetouchTool.REMOVE -> Icons.Rounded.AutoFixNormal
                    RetouchTool.BLUR -> Icons.Rounded.BlurOn
                    RetouchTool.PIXELATE -> Icons.Rounded.GridOn
                }
                val isSel = !eraserActive && activeTool == tool
                RetouchToolChip(
                    label = tool.label,
                    icon = icon,
                    selected = isSel,
                    tint = if (isSel) LumaAccent else LumaWhite,
                    enabled = enabled,
                    onClick = {
                        onToggleEraser(false)
                        onSelectTool(tool)
                    },
                )
            }

            item {
                RetouchToolChip(
                    label = "Eraser",
                    icon = Icons.Rounded.CleaningServices,
                    selected = eraserActive,
                    tint = if (eraserActive) LumaErrorAccent else LumaWhite,
                    borderOverride = if (eraserActive) LumaErrorAccent else null,
                    enabled = enabled && retouch.strokes.isNotEmpty(),
                    onClick = { onToggleEraser(!eraserActive) },
                )
            }

            item {
                RetouchToolChip(
                    label = "Undo",
                    icon = Icons.AutoMirrored.Rounded.Undo,
                    selected = false,
                    tint = if (retouch.strokes.isNotEmpty()) LumaWhite else LumaGreySecondary,
                    enabled = enabled && retouch.strokes.isNotEmpty(),
                    onClick = onUndoLastStroke,
                )
            }

            if (retouch.strokes.isNotEmpty()) {
                item {
                    RetouchToolChip(
                        label = "Clear (${retouch.strokes.size})",
                        icon = Icons.Rounded.DeleteSweep,
                        selected = false,
                        tint = LumaErrorAccent,
                        enabled = enabled,
                        onClick = onClearAll,
                    )
                }
            }
        }
    }
}

@Composable
private fun RetouchSmallPill(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) LumaAccentSoft else LumaSurface)
            .border(1.dp, if (selected) LumaAccent else LumaOutline, RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) LumaAccent else LumaGreyPrimary,
        )
    }
}

@Composable
private fun RetouchToolChip(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    tint: Color,
    enabled: Boolean,
    borderOverride: Color? = null,
    onClick: () -> Unit,
) {
    val alpha = if (enabled) 1f else 0.42f
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) LumaAccentSoft else LumaSurface)
            .border(
                width = 1.dp,
                color = borderOverride ?: if (selected) LumaAccent else LumaOutline,
                shape = RoundedCornerShape(14.dp),
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint.copy(alpha = alpha),
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = tint.copy(alpha = alpha),
        )
    }
}

/**
 * Interactive 60fps brush painting & eraser overlay for Phase 5 Retouching.
 * - 1-finger drag paints a live translucent preview path (committed only on lift) OR erases strokes.
 * - 2-finger pinch cancels any accidental partial stroke and forwards zoom/pan to the preview.
 */
@Composable
internal fun InteractiveRetouchOverlay(
    strokes: List<RetouchStroke>,
    activeTool: RetouchTool,
    eraserActive: Boolean,
    brushSize: Float,
    strength: Float,
    enabled: Boolean,
    onCommitStroke: (RetouchStroke) -> Unit,
    onEraseAt: (nx: Float, ny: Float) -> Unit,
    onPinchTransform: (zoomDelta: Float, panDelta: Offset) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentStrokes by rememberUpdatedState(strokes)
    val currentTool by rememberUpdatedState(activeTool)
    val currentEraser by rememberUpdatedState(eraserActive)
    val currentSize by rememberUpdatedState(brushSize)
    val currentStrength by rememberUpdatedState(strength)
    val currentEnabled by rememberUpdatedState(enabled)
    val currentOnCommit by rememberUpdatedState(onCommitStroke)
    val currentOnErase by rememberUpdatedState(onEraseAt)
    val currentOnPinch by rememberUpdatedState(onPinchTransform)

    var livePoints by remember { mutableStateOf<List<RetouchPoint>>(emptyList()) }
    var cursorPos by remember { mutableStateOf<Offset?>(null) }

    Canvas(
        modifier = modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (!currentEnabled) return@awaitEachGesture

                val w = size.width.toFloat().coerceAtLeast(1f)
                val h = size.height.toFloat().coerceAtLeast(1f)
                val startPt = RetouchPoint((down.position.x / w).coerceIn(0f, 1f), (down.position.y / h).coerceIn(0f, 1f))
                val rawPath = ArrayList<RetouchPoint>()
                var pinched = false

                cursorPos = down.position
                if (currentEraser) {
                    currentOnErase(startPt.x, startPt.y)
                } else {
                    rawPath.add(startPt)
                    livePoints = listOf(startPt)
                }
                down.consume()

                while (true) {
                    val event = awaitPointerEvent()
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.isEmpty()) break

                    if (pressed.size >= 2) {
                        pinched = true
                        livePoints = emptyList()
                        cursorPos = null
                        currentOnPinch(event.calculateZoom(), event.calculatePan())
                        event.changes.forEach { it.consume() }
                    } else if (!pinched) {
                        val c = pressed.first()
                        cursorPos = c.position
                        val nx = (c.position.x / w).coerceIn(0f, 1f)
                        val ny = (c.position.y / h).coerceIn(0f, 1f)
                        if (currentEraser) {
                            currentOnErase(nx, ny)
                        } else {
                            val pt = RetouchPoint(nx, ny)
                            rawPath.add(pt)
                            livePoints = rawPath.toList()
                        }
                        c.consume()
                    }
                }

                cursorPos = null
                if (!pinched && !currentEraser && rawPath.isNotEmpty()) {
                    val simplified = RetouchProcessor.simplifyStroke(rawPath)
                    if (simplified.isNotEmpty() && currentStrokes.size < RetouchState.MAX_STROKES) {
                        currentOnCommit(
                            RetouchStroke(
                                id = "rs_${System.currentTimeMillis()}_${currentStrokes.size}",
                                tool = currentTool,
                                brushSize = currentSize,
                                strength = currentStrength,
                                points = simplified,
                            ).clamped(),
                        )
                    }
                }
                livePoints = emptyList()
            }
        },
    ) {
        val w = size.width
        val h = size.height
        val shortEdge = min(w, h)

        // Subtle outline markers when eraser is active so user can see what will be erased.
        if (currentEraser) {
            for (s in currentStrokes) {
                if (s.points.isEmpty()) continue
                val strokePx = s.brushSize * shortEdge * 2f
                val path = Path().apply {
                    moveTo(s.points.first().x * w, s.points.first().y * h)
                    for (i in 1 until s.points.size) {
                        lineTo(s.points[i].x * w, s.points[i].y * h)
                    }
                }
                if (s.points.size == 1) {
                    drawCircle(
                        color = LumaErrorAccent.copy(alpha = 0.25f),
                        radius = strokePx * 0.5f,
                        center = Offset(s.points[0].x * w, s.points[0].y * h),
                    )
                } else {
                    drawPath(
                        path = path,
                        color = LumaErrorAccent.copy(alpha = 0.25f),
                        style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
            }
        }

        // Active live brush preview stroke
        if (livePoints.isNotEmpty()) {
            val previewColor = when (currentTool) {
                RetouchTool.REMOVE -> Color(0xFFFF6D5A).copy(alpha = 0.52f)
                RetouchTool.BLUR -> Color(0xFFB8E1FF).copy(alpha = 0.48f)
                RetouchTool.PIXELATE -> LumaAccent.copy(alpha = 0.48f)
            }
            val radiusPx = currentSize * shortEdge
            if (livePoints.size == 1) {
                drawCircle(
                    color = previewColor,
                    radius = radiusPx,
                    center = Offset(livePoints[0].x * w, livePoints[0].y * h),
                )
            } else {
                val path = Path().apply {
                    moveTo(livePoints.first().x * w, livePoints.first().y * h)
                    for (i in 1 until livePoints.size) {
                        lineTo(livePoints[i].x * w, livePoints[i].y * h)
                    }
                }
                drawPath(
                    path = path,
                    color = previewColor,
                    style = Stroke(width = radiusPx * 2f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
        }

        // Brush cursor ring while dragging
        cursorPos?.let { pos ->
            val r = if (currentEraser) shortEdge * 0.045f else currentSize * shortEdge
            drawCircle(
                color = if (currentEraser) LumaErrorAccent else LumaWhite,
                radius = r,
                center = pos,
                style = Stroke(width = 3f),
            )
        }
    }
}
