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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.Flip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.luma.camera.domain.model.CompositionState
import com.luma.camera.domain.model.CropAspectPreset
import com.luma.camera.domain.model.CropRect
import com.luma.camera.domain.model.ExportColorSpace
import com.luma.camera.domain.model.ExportFormat
import com.luma.camera.domain.model.ExportOptions
import com.luma.camera.domain.model.ExportResizeOption
import com.luma.camera.domain.model.UltraHdrExportMode
import com.luma.camera.domain.model.FrameCaptionPosition
import com.luma.camera.domain.model.FrameCategory
import com.luma.camera.domain.model.FrameConfig
import com.luma.camera.domain.model.FrameStyle
import com.luma.camera.domain.model.FrameTexture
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
import kotlin.math.abs
import kotlin.math.hypot

private enum class CropSliderTool(val label: String, val min: Float, val max: Float, val default: Float = 0f) {
    STRAIGHTEN("Straighten", -15f, 15f),
    PERSPECTIVE_Y("Vertical", -1f, 1f),
    PERSPECTIVE_X("Horizontal", -1f, 1f),
    CORNERS("Corners", 0f, 0.22f),
}

private val FrameSwatches = listOf(
    0xFFF8F7F4L,
    0xFFEFE6D6L,
    0xFF0C0C0EL,
    0xFF202226L,
    0xFF5A3E36L,
    0xFF1F2D36L,
)

@Composable
internal fun CropPanel(
    composition: CompositionState,
    enabled: Boolean,
    onSelectAspect: (CropAspectPreset) -> Unit,
    onRotate90: () -> Unit,
    onFlipHorizontal: () -> Unit,
    onFlipVertical: () -> Unit,
    onStraightenChanged: (Float) -> Unit,
    onPerspectiveXChanged: (Float) -> Unit,
    onPerspectiveYChanged: (Float) -> Unit,
    onCornerRadiusChanged: (Float) -> Unit,
    onReset: () -> Unit,
    onCommitGesture: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var activeTool by remember { mutableStateOf(CropSliderTool.STRAIGHTEN) }
    val currentVal = when (activeTool) {
        CropSliderTool.STRAIGHTEN -> composition.straightenDegrees
        CropSliderTool.PERSPECTIVE_Y -> composition.perspectiveY
        CropSliderTool.PERSPECTIVE_X -> composition.perspectiveX
        CropSliderTool.CORNERS -> composition.cornerRadiusFraction
    }
    val valueText = when (activeTool) {
        CropSliderTool.STRAIGHTEN -> String.format(Locale.US, "%+.1f°", currentVal)
        CropSliderTool.CORNERS -> String.format(Locale.US, "%d%%", (currentVal * 100f).toInt())
        else -> String.format(Locale.US, "%+.2f", currentVal)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(activeTool.label.uppercase(), style = MaterialTheme.typography.labelSmall, color = LumaGreyPrimary)
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelSmall,
                color = if (abs(currentVal - activeTool.default) > 1e-3f) LumaAccent else LumaWhite,
                modifier = Modifier.clickable(enabled = enabled) {
                    when (activeTool) {
                        CropSliderTool.STRAIGHTEN -> onStraightenChanged(0f)
                        CropSliderTool.PERSPECTIVE_Y -> onPerspectiveYChanged(0f)
                        CropSliderTool.PERSPECTIVE_X -> onPerspectiveXChanged(0f)
                        CropSliderTool.CORNERS -> onCornerRadiusChanged(0f)
                    }
                    onCommitGesture()
                },
            )
        }
        Slider(
            value = currentVal,
            onValueChange = { v ->
                when (activeTool) {
                    CropSliderTool.STRAIGHTEN -> {
                        val snapped = if (abs(v) < 0.25f) 0f else v
                        onStraightenChanged(snapped)
                    }
                    CropSliderTool.PERSPECTIVE_Y -> onPerspectiveYChanged(if (abs(v) < 0.02f) 0f else v)
                    CropSliderTool.PERSPECTIVE_X -> onPerspectiveXChanged(if (abs(v) < 0.02f) 0f else v)
                    CropSliderTool.CORNERS -> onCornerRadiusChanged(v)
                }
            },
            onValueChangeFinished = onCommitGesture,
            valueRange = activeTool.min..activeTool.max,
            enabled = enabled,
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .height(26.dp),
            colors = SliderDefaults.colors(
                thumbColor = LumaWhite,
                activeTrackColor = LumaAccent,
                inactiveTrackColor = LumaWhite.copy(alpha = 0.22f),
            ),
        )

        // Geometry tool tabs + quick rotate/flip actions
        LazyRow(
            contentPadding = PaddingValues(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(CropSliderTool.entries) { tool ->
                CompactPill(
                    label = tool.label,
                    selected = tool == activeTool,
                    onClick = { activeTool = tool },
                )
            }
            item {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(LumaSurface)
                        .border(1.dp, LumaOutline, RoundedCornerShape(12.dp))
                        .clickable(enabled = enabled, onClick = onRotate90)
                        .padding(horizontal = 9.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.RotateRight, contentDescription = "Rotate 90", tint = LumaWhite, modifier = Modifier.size(14.dp))
                    Text("90°", style = MaterialTheme.typography.labelSmall, color = LumaWhite)
                }
            }
            item {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (composition.flipHorizontal) LumaAccentSoft else LumaSurface)
                        .border(1.dp, if (composition.flipHorizontal) LumaAccent else LumaOutline, RoundedCornerShape(12.dp))
                        .clickable(enabled = enabled, onClick = onFlipHorizontal)
                        .padding(horizontal = 9.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(Icons.Rounded.Flip, contentDescription = "Flip Horizontal", tint = if (composition.flipHorizontal) LumaAccent else LumaWhite, modifier = Modifier.size(14.dp))
                    Text("Flip H", style = MaterialTheme.typography.labelSmall, color = if (composition.flipHorizontal) LumaAccent else LumaWhite)
                }
            }
            item {
                CompactPill(
                    label = "Flip V",
                    selected = composition.flipVertical,
                    onClick = onFlipVertical,
                )
            }
            item {
                Text(
                    text = "RESET",
                    style = MaterialTheme.typography.labelSmall,
                    color = LumaGreyPrimary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = enabled, onClick = onReset)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
        }

        // Aspect ratio presets
        LazyRow(
            contentPadding = PaddingValues(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(CropAspectPreset.entries) { preset ->
                CompactPill(
                    label = preset.label,
                    selected = preset == composition.aspectPreset,
                    onClick = { if (enabled) onSelectAspect(preset) },
                )
            }
        }
    }
}

/**
 * Interactive corner-handle crop overlay shown directly over the preview inside the `CROP` tab.
 * Works cleanly for `FREE` drag resizing of all 4 corners while enforcing `CropRect.MIN_SIZE`.
 */
@Composable
internal fun InteractiveCropOverlay(
    crop: CropRect,
    onCropChanged: (CropRect) -> Unit,
    onCommit: () -> Unit,
    onPinchTransform: (zoomDelta: Float, panDelta: Offset) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    val latestCrop = rememberUpdatedState(crop)
    val latestOnChanged = rememberUpdatedState(onCropChanged)
    val latestOnCommit = rememberUpdatedState(onCommit)
    val latestOnPinch = rememberUpdatedState(onPinchTransform)
    var activeCorner by remember { mutableIntStateOf(-1) } // 0=TL, 1=TR, 2=BR, 3=BL, 4=MOVE

    Canvas(
        modifier = modifier.pointerInput(Unit) {
            awaitEachGesture {
                val firstDown = awaitFirstDown(requireUnconsumed = false)
                val w = size.width.toFloat().coerceAtLeast(1f)
                val h = size.height.toFloat().coerceAtLeast(1f)
                val nx0 = (firstDown.position.x / w).coerceIn(0f, 1f)
                val ny0 = (firstDown.position.y / h).coerceIn(0f, 1f)
                var dragCrop = latestCrop.value
                val corners = listOf(
                    dragCrop.left to dragCrop.top,
                    dragCrop.right to dragCrop.top,
                    dragCrop.right to dragCrop.bottom,
                    dragCrop.left to dragCrop.bottom,
                )
                val hitIdx = corners.indexOfFirst { (cx, cy) -> hypot(nx0 - cx, ny0 - cy) < 0.14f }
                val mode = when {
                    hitIdx >= 0 -> hitIdx
                    nx0 in dragCrop.left..dragCrop.right && ny0 in dragCrop.top..dragCrop.bottom -> 4
                    else -> -1
                }
                activeCorner = mode
                var prevPos = firstDown.position
                var wasPinching = false

                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break

                        // Two or more fingers always perform pinch-zoom + pan without altering crop handles.
                        if (pressed.size >= 2) {
                            wasPinching = true
                            activeCorner = -1
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            if (abs(zoomChange - 1f) > 0.001f || panChange != Offset.Zero) {
                                latestOnPinch.value(zoomChange, panChange)
                            }
                            pressed.forEach { it.consume() }
                            continue
                        }

                        if (wasPinching) {
                            // Ignore trailing single finger lift right after a pinch.
                            prevPos = pressed.first().position
                            continue
                        }

                        val change = pressed.first()
                        val drag = change.position - prevPos
                        prevPos = change.position
                        if (mode < 0 || drag == Offset.Zero) continue

                        change.consume()
                        val dx = drag.x / w
                        val dy = drag.y / h
                        val c = dragCrop
                        val next = when (mode) {
                            0 -> c.copy(
                                left = (c.left + dx).coerceIn(0f, c.right - CropRect.MIN_SIZE),
                                top = (c.top + dy).coerceIn(0f, c.bottom - CropRect.MIN_SIZE),
                            )
                            1 -> c.copy(
                                right = (c.right + dx).coerceIn(c.left + CropRect.MIN_SIZE, 1f),
                                top = (c.top + dy).coerceIn(0f, c.bottom - CropRect.MIN_SIZE),
                            )
                            2 -> c.copy(
                                right = (c.right + dx).coerceIn(c.left + CropRect.MIN_SIZE, 1f),
                                bottom = (c.bottom + dy).coerceIn(c.top + CropRect.MIN_SIZE, 1f),
                            )
                            3 -> c.copy(
                                left = (c.left + dx).coerceIn(0f, c.right - CropRect.MIN_SIZE),
                                bottom = (c.bottom + dy).coerceIn(c.top + CropRect.MIN_SIZE, 1f),
                            )
                            4 -> {
                                val cw = c.widthFraction
                                val ch = c.heightFraction
                                val nl = (c.left + dx).coerceIn(0f, 1f - cw)
                                val nt = (c.top + dy).coerceIn(0f, 1f - ch)
                                CropRect(nl, nt, nl + cw, nt + ch)
                            }
                            else -> c
                        }.clamped()
                        dragCrop = next
                        latestOnChanged.value(next)
                    }
                } finally {
                    val hadCropEdit = !wasPinching && mode >= 0
                    activeCorner = -1
                    if (hadCropEdit) latestOnCommit.value()
                }
            }
        },
    ) {
        val w = size.width
        val h = size.height
        val l = crop.left * w
        val t = crop.top * h
        val r = crop.right * w
        val b = crop.bottom * h
        val scrim = Color.Black.copy(alpha = 0.56f)

        // Outer crop scrims
        drawRect(scrim, Offset.Zero, Size(w, t))
        drawRect(scrim, Offset(0f, b), Size(w, h - b))
        drawRect(scrim, Offset(0f, t), Size(l, b - t))
        drawRect(scrim, Offset(r, t), Size(w - r, b - t))

        // Border & rule-of-thirds grid
        drawRect(LumaWhite, Offset(l, t), Size(r - l, b - t), style = Stroke(width = 2.5f))
        for (i in 1..2) {
            val gx = l + (r - l) * (i / 3f)
            val gy = t + (b - t) * (i / 3f)
            drawLine(LumaWhite.copy(alpha = 0.35f), Offset(gx, t), Offset(gx, b), 1f)
            drawLine(LumaWhite.copy(alpha = 0.35f), Offset(l, gy), Offset(r, gy), 1f)
        }
        // Accent corner handles
        listOf(Offset(l, t), Offset(r, t), Offset(r, b), Offset(l, b)).forEach { pt ->
            drawCircle(LumaBlack, radius = 10f, center = pt)
            drawCircle(LumaAccent, radius = 6.5f, center = pt)
        }
    }
}

private enum class FrameSubTab(val label: String) {
    STYLE("Style"),
    COLOR("Color"),
    DETAIL("Detail"),
    CAPTION("Caption"),
}

private val AccentSwatches = listOf(
    0xFFD4AF37L,
    0xFFC8CDD4L,
    0xFFE6A84AL,
    0xFF5DC482L,
    0xFF00F0FFL,
    0xFFFF5E8EL,
    0xFF5D3FD3L,
    0xFF202022L,
)

private val BackdropSwatches = listOf(
    0xFF0E0E10L,
    0xFF1B1C20L,
    0xFFEAE7E0L,
    0xFFF4F1EAL,
    0xFF201A16L,
    0xFF101820L,
)

@Composable
internal fun FramePanel(
    frame: FrameConfig,
    enabled: Boolean,
    onFrameChanged: (FrameConfig) -> Unit,
    onCommitGesture: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var activeCategory by remember { mutableStateOf(FrameCategory.ALL) }
    var activeSubTab by remember { mutableStateOf(FrameSubTab.STYLE) }

    val displayedStyles = remember(activeCategory) {
        if (activeCategory == FrameCategory.ALL) {
            FrameStyle.entries
        } else {
            listOf(FrameStyle.NONE) + FrameStyle.entries.filter { it.category == activeCategory && it != FrameStyle.NONE }
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Category filter row
        LazyRow(
            contentPadding = PaddingValues(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(FrameCategory.entries) { cat ->
                CompactPill(
                    label = cat.label,
                    selected = cat == activeCategory,
                    onClick = { activeCategory = cat },
                )
            }
        }

        // Visual frame thumbnail carousel (live miniature previews for all 43 styles)
        LazyRow(
            contentPadding = PaddingValues(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(displayedStyles, key = { it.name }) { style ->
                val isSelected = style == frame.style
                FrameStyleCard(
                    style = style,
                    isSelected = isSelected,
                    onClick = {
                        if (!enabled) return@FrameStyleCard
                        val next = style.toDefaultConfig().copy(
                            showExifCaption = frame.showExifCaption,
                            captionText = frame.captionText,
                            captionPosition = frame.captionPosition,
                        )
                        onFrameChanged(next)
                        onCommitGesture()
                    },
                )
            }
        }

        if (frame.isEnabled) {
            // Selected frame metadata row: format ratio + authenticity badge (FORMAT / INSPIRED / LUMA)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${frame.style.label.uppercase()}  ·  ${frame.style.aspectLabel}",
                    style = MaterialTheme.typography.labelSmall,
                    color = LumaAccent,
                )
                Text(
                    text = frame.style.authenticity.badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = LumaGreyPrimary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(LumaSurface)
                        .border(1.dp, LumaOutline, RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }

            // Compact customization sub-tab switcher
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FrameSubTab.entries.forEach { tab ->
                    CompactPill(
                        label = tab.label,
                        selected = tab == activeSubTab,
                        onClick = { activeSubTab = tab },
                    )
                }
            }

            when (activeSubTab) {
                FrameSubTab.STYLE -> {
                    Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        FrameMiniSlider("Intensity", frame.intensity, 0f..1f, "${(frame.intensity * 100).toInt()}%", enabled, { onFrameChanged(frame.copy(intensity = it)) }, onCommitGesture)
                        FrameMiniSlider("Thickness", frame.borderFraction, 0.015f..0.28f, "${(frame.borderFraction * 100).toInt()}%", enabled, { onFrameChanged(frame.copy(borderFraction = it)) }, onCommitGesture)
                        FrameMiniSlider("Paper Tone", frame.paperTone, -1f..1f, if (frame.paperTone > 0.05f) "Warm" else if (frame.paperTone < -0.05f) "Cool" else "Neutral", enabled, { onFrameChanged(frame.copy(paperTone = if (abs(it) < 0.04f) 0f else it)) }, onCommitGesture)
                        FrameMiniSlider("Tilt", frame.rotationDegrees, -15f..15f, String.format(Locale.US, "%+.1f°", frame.rotationDegrees), enabled, { onFrameChanged(frame.copy(rotationDegrees = if (abs(it) < 0.3f) 0f else it)) }, onCommitGesture)
                    }
                }
                FrameSubTab.COLOR -> {
                    Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SwatchRow("Frame", FrameSwatches, frame.colorArgb, enabled) {
                            onFrameChanged(frame.copy(colorArgb = it)); onCommitGesture()
                        }
                        SwatchRow("Accent / Edge", AccentSwatches, frame.secondaryColorArgb, enabled) {
                            onFrameChanged(frame.copy(secondaryColorArgb = it)); onCommitGesture()
                        }
                        SwatchRow("Backdrop", BackdropSwatches, frame.backgroundColorArgb, enabled) {
                            onFrameChanged(frame.copy(backgroundColorArgb = it)); onCommitGesture()
                        }
                    }
                }
                FrameSubTab.DETAIL -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items(FrameTexture.entries) { tex ->
                                CompactPill(
                                    label = tex.label,
                                    selected = tex == frame.texture,
                                    onClick = {
                                        if (!enabled) return@CompactPill
                                        onFrameChanged(frame.copy(texture = tex))
                                        onCommitGesture()
                                    },
                                )
                            }
                        }
                        Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            FrameMiniSlider("Padding", frame.paddingFraction, 0f..0.14f, "${(frame.paddingFraction * 100).toInt()}%", enabled, { onFrameChanged(frame.copy(paddingFraction = it)) }, onCommitGesture)
                            FrameMiniSlider("Corners", frame.innerCornerRadiusFraction, 0f..0.12f, "${(frame.innerCornerRadiusFraction * 100).toInt()}%", enabled, { onFrameChanged(frame.copy(innerCornerRadiusFraction = it)) }, onCommitGesture)
                            FrameMiniSlider("Shadow", frame.shadowIntensity, 0f..1f, "${(frame.shadowIntensity * 100).toInt()}%", enabled, { onFrameChanged(frame.copy(shadowIntensity = it)) }, onCommitGesture)
                            FrameMiniSlider("Inner Border", frame.innerBorderFraction, 0f..0.025f, "${(frame.innerBorderFraction * 1000).toInt()}‰", enabled, { onFrameChanged(frame.copy(innerBorderFraction = it)) }, onCommitGesture)
                            FrameMiniSlider("Outer Border", frame.outerBorderFraction, 0f..0.04f, "${(frame.outerBorderFraction * 1000).toInt()}‰", enabled, { onFrameChanged(frame.copy(outerBorderFraction = it)) }, onCommitGesture)
                            FrameMiniSlider("Frame Grain", frame.grainAmount, 0f..0.40f, "${(frame.grainAmount * 100).toInt()}%", enabled, { onFrameChanged(frame.copy(grainAmount = it)) }, onCommitGesture)
                        }
                    }
                }
                FrameSubTab.CAPTION -> {
                    Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            item {
                                CompactPill(
                                    label = if (frame.showExifCaption) "EXIF Date: ON" else "EXIF Date",
                                    selected = frame.showExifCaption,
                                    onClick = {
                                        if (!enabled) return@CompactPill
                                        onFrameChanged(frame.copy(showExifCaption = !frame.showExifCaption))
                                        onCommitGesture()
                                    },
                                )
                            }
                            items(FrameCaptionPosition.entries) { pos ->
                                CompactPill(
                                    label = pos.label,
                                    selected = pos == frame.captionPosition,
                                    onClick = {
                                        if (!enabled) return@CompactPill
                                        onFrameChanged(frame.copy(captionPosition = pos))
                                        onCommitGesture()
                                    },
                                )
                            }
                        }
                        OutlinedTextField(
                            value = frame.captionText,
                            onValueChange = { onFrameChanged(frame.copy(captionText = it.take(40))) },
                            singleLine = true,
                            placeholder = {
                                Text(
                                    text = "Custom caption (blank = EXIF date)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = LumaGreySecondary,
                                )
                            },
                            textStyle = MaterialTheme.typography.bodySmall.copy(color = LumaWhite),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = LumaAccent,
                                unfocusedBorderColor = LumaOutline,
                                focusedContainerColor = LumaSurface,
                                unfocusedContainerColor = LumaSurface,
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FrameStyleCard(
    style: FrameStyle,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier
            .width(62.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp),
    ) {
        Box(
            modifier = Modifier
                .size(54.dp)
                .clip(RoundedCornerShape(9.dp))
                .border(
                    width = if (isSelected) 2.dp else 1.dp,
                    color = if (isSelected) LumaAccent else LumaOutline,
                    shape = RoundedCornerShape(9.dp),
                ),
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val w = size.width
                val h = size.height
                if (style == FrameStyle.NONE) {
                    drawRect(brush = Brush.linearGradient(listOf(Color(0xFF3E424A), Color(0xFF1E2026))))
                    drawLine(Color(0x88FFFFFF), Offset(w * 0.28f, h * 0.72f), Offset(w * 0.72f, h * 0.28f), strokeWidth = 2f)
                } else {
                    val primary = Color(style.defaultColorArgb)
                    val secondary = Color(style.defaultSecondaryArgb)
                    if (style == FrameStyle.GRADIENT_BORDER) {
                        drawRect(brush = Brush.linearGradient(listOf(primary, secondary)))
                    } else {
                        drawRect(primary)
                    }
                    val pad = (w * style.defaultBorder.coerceIn(0.03f, 0.20f) * 1.35f)
                    val padBot = when (style) {
                        FrameStyle.POLAROID, FrameStyle.ROUNDED_POLAROID, FrameStyle.INSTANT_CLASSIC, FrameStyle.MOVIE_POSTER -> pad * 2.1f
                        FrameStyle.CINEMA_MATTE, FrameStyle.ULTRA_WIDE_239, FrameStyle.LETTERBOX, FrameStyle.CINEMATIC_BLACK_MATTE, FrameStyle.CINEMA_WIDESCREEN_MATTE -> pad * 1.6f
                        else -> pad
                    }.coerceAtMost(h * 0.36f)
                    val padTop = when (style) {
                        FrameStyle.CINEMA_MATTE, FrameStyle.ULTRA_WIDE_239, FrameStyle.LETTERBOX, FrameStyle.CINEMATIC_BLACK_MATTE, FrameStyle.CINEMA_WIDESCREEN_MATTE -> pad * 1.6f
                        else -> pad
                    }.coerceAtMost(h * 0.32f)

                    // Mini sprocket dots for film strips
                    if (style == FrameStyle.CONTACT_SHEET || style == FrameStyle.KODAK_PORTRA_400 ||
                        style == FrameStyle.KODAK_GOLD_200 || style == FrameStyle.FUJIFILM_FRAME ||
                        style == FrameStyle.NEGATIVE_35MM || style == FrameStyle.VINTAGE_CONTACT_SHEET
                    ) {
                        val perfColor = Color(0xEEF2F0EC)
                        for (i in 0 until 5) {
                            val px = (i + 0.5f) * (w / 5f) - 2.5f
                            drawRect(perfColor, Offset(px, 2.5f), Size(5f, 3f))
                            drawRect(perfColor, Offset(px, h - 5.5f), Size(5f, 3f))
                        }
                    }

                    // Inner accent keyline / neon border
                    val photoTL = Offset(pad, padTop)
                    val photoSize = Size((w - pad * 2f).coerceAtLeast(8f), (h - padTop - padBot).coerceAtLeast(8f))
                    if (style == FrameStyle.NEON_EDGE || style == FrameStyle.LUXURY_GOLD_EDGE || style == FrameStyle.SILVER_METALLIC_EDGE || style == FrameStyle.DOUBLE_LINE) {
                        drawRect(secondary, Offset(photoTL.x - 1.5f, photoTL.y - 1.5f), Size(photoSize.width + 3f, photoSize.height + 3f), style = Stroke(width = 1.6f))
                    }
                    // Miniature scenic photo swatch inside frame
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(Color(0xFF4B6B82), Color(0xFFD99B6C)),
                            start = photoTL,
                            end = Offset(photoTL.x + photoSize.width, photoTL.y + photoSize.height),
                        ),
                        topLeft = photoTL,
                        size = photoSize,
                    )
                }
            }
        }
        Text(
            text = style.label,
            style = MaterialTheme.typography.labelSmall,
            color = if (isSelected) LumaAccent else LumaWhite.copy(alpha = 0.85f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (style != FrameStyle.NONE) {
            Text(
                text = style.aspectLabel,
                style = MaterialTheme.typography.labelSmall,
                color = LumaGreySecondary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun FrameMiniSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    formatted: String,
    enabled: Boolean,
    onValueChange: (Float) -> Unit,
    onFinished: () -> Unit,
) {
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = LumaGreyPrimary)
            Text(formatted, style = MaterialTheme.typography.labelSmall, color = LumaAccent)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            onValueChangeFinished = onFinished,
            valueRange = range,
            enabled = enabled,
            modifier = Modifier.height(22.dp),
            colors = SliderDefaults.colors(
                thumbColor = LumaWhite,
                activeTrackColor = LumaAccent,
                inactiveTrackColor = LumaWhite.copy(alpha = 0.22f),
            ),
        )
    }
}

@Composable
private fun SwatchRow(
    label: String,
    swatches: List<Long>,
    selectedArgb: Long,
    enabled: Boolean,
    onSelect: (Long) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = LumaGreyPrimary)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(swatches) { argb ->
                val selected = argb == selectedArgb
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(Color(argb))
                        .border(if (selected) 2.dp else 1.dp, if (selected) LumaAccent else LumaOutline, CircleShape)
                        .clickable(enabled = enabled) { onSelect(argb) },
                )
            }
        }
    }
}

@Composable
internal fun ExportStudioDialog(
    options: ExportOptions,
    hasAlphaCorners: Boolean,
    sourceHasGainmap: Boolean = false,
    hasFrame: Boolean = false,
    ultraHdrPlatformSupported: Boolean = false,
    onOptionsChanged: (ExportOptions) -> Unit,
    onConfirmExport: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(LumaCharcoal)
                .border(1.dp, LumaOutline, RoundedCornerShape(22.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Export Studio", style = MaterialTheme.typography.titleMedium, color = LumaWhite)

            Text("FORMAT", style = MaterialTheme.typography.labelSmall, color = LumaGreyPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ExportFormat.entries.forEach { fmt ->
                    CompactPill(
                        label = fmt.label,
                        selected = fmt == options.format,
                        onClick = { onOptionsChanged(options.copy(format = fmt)) },
                    )
                }
            }
            if (hasAlphaCorners && options.format == ExportFormat.JPEG) {
                Text(
                    text = "Rounded corners use transparency — exporting as PNG automatically.",
                    style = MaterialTheme.typography.labelSmall,
                    color = LumaAccent,
                )
            }

            if (options.format != ExportFormat.PNG) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("QUALITY", style = MaterialTheme.typography.labelSmall, color = LumaGreyPrimary)
                    Text("${options.quality}%", style = MaterialTheme.typography.labelSmall, color = LumaAccent)
                }
                Slider(
                    value = options.quality.toFloat(),
                    onValueChange = { onOptionsChanged(options.copy(quality = it.toInt().coerceIn(60, 100))) },
                    valueRange = 60f..100f,
                    modifier = Modifier.height(24.dp),
                    colors = SliderDefaults.colors(
                        thumbColor = LumaWhite,
                        activeTrackColor = LumaAccent,
                        inactiveTrackColor = LumaWhite.copy(alpha = 0.22f),
                    ),
                )
            }

            Text("SIZE", style = MaterialTheme.typography.labelSmall, color = LumaGreyPrimary)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(ExportResizeOption.entries) { size ->
                    CompactPill(
                        label = size.label,
                        selected = size == options.resize,
                        onClick = { onOptionsChanged(options.copy(resize = size)) },
                    )
                }
            }

            Text("COLOR SPACE", style = MaterialTheme.typography.labelSmall, color = LumaGreyPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ExportColorSpace.entries.forEach { cs ->
                    CompactPill(
                        label = cs.label,
                        selected = cs == options.colorSpace,
                        onClick = { onOptionsChanged(options.copy(colorSpace = cs)) },
                    )
                }
            }

            Text("ULTRA HDR", style = MaterialTheme.typography.labelSmall, color = LumaGreyPrimary)
            val hdrAllowed = ultraHdrPlatformSupported &&
                options.format == ExportFormat.JPEG &&
                !hasAlphaCorners &&
                !hasFrame
            if (hdrAllowed) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CompactPill(
                        label = if (sourceHasGainmap) "Keep HDR" else "Auto (SDR)",
                        selected = options.ultraHdrMode == UltraHdrExportMode.AUTO,
                        onClick = { onOptionsChanged(options.copy(ultraHdrMode = UltraHdrExportMode.AUTO)) },
                    )
                    CompactPill(
                        label = "HDR Lift",
                        selected = options.ultraHdrMode == UltraHdrExportMode.HDR_LIFT,
                        onClick = { onOptionsChanged(options.copy(ultraHdrMode = UltraHdrExportMode.HDR_LIFT)) },
                    )
                    CompactPill(
                        label = "SDR Only",
                        selected = options.ultraHdrMode == UltraHdrExportMode.SDR_ONLY,
                        onClick = { onOptionsChanged(options.copy(ultraHdrMode = UltraHdrExportMode.SDR_ONLY)) },
                    )
                }
                if (options.ultraHdrMode == UltraHdrExportMode.HDR_LIFT) {
                    val ev = kotlin.math.ln((1f + options.hdrLiftStrength * 3f).toDouble()) / kotlin.math.ln(2.0)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("LIFT STRENGTH", style = MaterialTheme.typography.labelSmall, color = LumaGreyPrimary)
                        Text(
                            text = String.format(Locale.US, "%d%% · +%.1f EV", (options.hdrLiftStrength * 100f).toInt(), ev),
                            style = MaterialTheme.typography.labelSmall,
                            color = LumaAccent,
                        )
                    }
                    Slider(
                        value = options.hdrLiftStrength.coerceIn(0.15f, 1f),
                        onValueChange = { onOptionsChanged(options.copy(hdrLiftStrength = it.coerceIn(0.15f, 1f))) },
                        valueRange = 0.15f..1f,
                        modifier = Modifier.height(24.dp),
                        colors = SliderDefaults.colors(
                            thumbColor = LumaWhite,
                            activeTrackColor = LumaAccent,
                            inactiveTrackColor = LumaWhite.copy(alpha = 0.22f),
                        ),
                    )
                    Text(
                        text = "Generates a smooth highlight gain map for HDR displays.",
                        style = MaterialTheme.typography.labelSmall,
                        color = LumaGreySecondary,
                    )
                } else if (options.ultraHdrMode == UltraHdrExportMode.AUTO && !sourceHasGainmap) {
                    Text(
                        text = "Source is SDR — choose HDR Lift to synthesize an Ultra HDR gain map.",
                        style = MaterialTheme.typography.labelSmall,
                        color = LumaGreySecondary,
                    )
                }
            } else {
                val reason = when {
                    !ultraHdrPlatformSupported -> "Requires Android 14+"
                    options.format != ExportFormat.JPEG -> "Ultra HDR gain maps export as JPEG only"
                    hasAlphaCorners -> "Disabled with rounded-corner transparency"
                    hasFrame -> "Disabled while a film frame border is applied"
                    else -> "SDR output"
                }
                Text(
                    text = reason,
                    style = MaterialTheme.typography.labelSmall,
                    color = LumaGreySecondary,
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "CANCEL",
                    style = MaterialTheme.typography.labelLarge,
                    color = LumaGreyPrimary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(LumaAccent)
                        .clickable(onClick = onConfirmExport)
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                ) {
                    Text("EXPORT", style = MaterialTheme.typography.labelLarge, color = LumaBlack)
                }
            }
        }
    }
}

@Composable
private fun CompactPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) LumaAccentSoft else LumaSurface)
            .border(1.dp, if (selected) LumaAccent else LumaOutline, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) LumaAccent else LumaWhite,
        )
    }
}
