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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.RestartAlt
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.luma.camera.domain.model.LightLeakPreset
import com.luma.camera.domain.model.LightNode
import com.luma.camera.domain.model.LightNodeType
import com.luma.camera.domain.model.OpticsState
import com.luma.camera.ui.theme.LumaAccent
import com.luma.camera.ui.theme.LumaAccentSoft
import com.luma.camera.ui.theme.LumaBlack
import com.luma.camera.ui.theme.LumaErrorAccent
import com.luma.camera.ui.theme.LumaGreyPrimary
import com.luma.camera.ui.theme.LumaGreySecondary
import com.luma.camera.ui.theme.LumaOutline
import com.luma.camera.ui.theme.LumaSurface
import com.luma.camera.ui.theme.LumaWhite
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot

private enum class OpticsSubTab(val label: String) {
    DETAIL("Detail"),
    CINEMA("Cinema"),
    LIGHTS("Lights"),
}

private enum class DetailTool(val label: String, val min: Float, val max: Float) {
    TEXTURE("Texture", -1f, 1f),
    CLARITY("Clarity", -1f, 1f),
    DEHAZE("Dehaze", 0f, 1f),
    DEBAND("Deband", 0f, 1f),
}

private enum class CinemaTool(val label: String, val min: Float, val max: Float) {
    DIFFUSION("Pro-Mist", 0f, 1f),
    ANAMORPHIC("Anamorphic", 0f, 1f),
    STAR("Star Filter", 0f, 1f),
}

private enum class LightNodeTool(val label: String, val min: Float, val max: Float) {
    INTENSITY("Intensity", 0f, 1f),
    SIZE("Size", 0.08f, 0.90f),
    ANGLE("Angle", -90f, 90f),
}

private val LightNodeColorSwatches = listOf(
    0xFFFFE6B8L, // Warm champagne
    0xFFFFC978L, // Golden amber
    0xFFFF7A38L, // Burnt leak orange
    0xFFFF6E8CL, // Coral pink
    0xFF66C2FFL, // Anamorphic cyan
    0xFF9EB4FFL, // Cool prism blue
    0xFFFFFFFFL, // Pure white
)

@Composable
internal fun OpticsPanel(
    optics: OpticsState,
    selectedNodeId: String?,
    enabled: Boolean,
    onOpticsChanged: (label: String, debounceMs: Long, transform: (OpticsState) -> OpticsState) -> Unit,
    onAddNode: (LightNodeType) -> Unit,
    onSelectNode: (String) -> Unit,
    onUpdateSelectedNode: (label: String, debounceMs: Long, transform: (LightNode) -> LightNode) -> Unit,
    onDeleteNode: (String) -> Unit,
    onResetOptics: () -> Unit,
    onCommitGesture: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var subTab by remember { mutableStateOf(OpticsSubTab.DETAIL) }
    var detailTool by remember { mutableStateOf(DetailTool.TEXTURE) }
    var cinemaTool by remember { mutableStateOf(CinemaTool.DIFFUSION) }
    var nodeTool by remember { mutableStateOf(LightNodeTool.INTENSITY) }

    val selectedNode = optics.lightNodes.firstOrNull { it.id == selectedNodeId }
        ?: optics.lightNodes.firstOrNull()

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Compact sub-tab switcher + Reset
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OpticsSubTab.entries.forEach { tab ->
                    val selected = tab == subTab
                    val hasActive = when (tab) {
                        OpticsSubTab.DETAIL ->
                            abs(optics.texture) > 0.005f ||
                                abs(optics.clarity) > 0.005f ||
                                optics.dehaze > 0.005f ||
                                optics.debanding > 0.005f
                        OpticsSubTab.CINEMA ->
                            optics.diffusion > 0.005f ||
                                optics.anamorphicStreak > 0.005f ||
                                optics.starStrength > 0.005f ||
                                optics.hasLeakPreset
                        OpticsSubTab.LIGHTS -> optics.lightNodes.isNotEmpty()
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) LumaAccentSoft else LumaSurface)
                            .border(
                                width = 1.dp,
                                color = when {
                                    selected -> LumaAccent
                                    hasActive -> LumaAccent.copy(alpha = 0.45f)
                                    else -> LumaOutline
                                },
                                shape = RoundedCornerShape(12.dp),
                            )
                            .clickable(enabled = enabled) { subTab = tab }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        val badge = if (tab == OpticsSubTab.LIGHTS && optics.lightNodes.isNotEmpty()) {
                            " (${optics.lightNodes.size})"
                        } else {
                            ""
                        }
                        Text(
                            text = "${tab.label}$badge",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) LumaAccent else LumaWhite,
                        )
                    }
                }
            }

            if (!optics.isNeutral()) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(LumaSurface)
                        .border(1.dp, LumaOutline, RoundedCornerShape(12.dp))
                        .clickable(enabled = enabled, onClick = onResetOptics)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.RestartAlt,
                        contentDescription = "Reset optics",
                        tint = LumaGreyPrimary,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = "Reset",
                        style = MaterialTheme.typography.labelSmall,
                        color = LumaGreyPrimary,
                    )
                }
            }
        }

        when (subTab) {
            OpticsSubTab.DETAIL -> {
                val value = when (detailTool) {
                    DetailTool.TEXTURE -> optics.texture
                    DetailTool.CLARITY -> optics.clarity
                    DetailTool.DEHAZE -> optics.dehaze
                    DetailTool.DEBAND -> optics.debanding
                }
                val isDefault = abs(value) <= 0.005f
                OpticsSliderRow(
                    label = detailTool.label.uppercase(),
                    valueText = String.format(Locale.US, "%+.2f", if (isDefault) 0f else value),
                    value = value,
                    min = detailTool.min,
                    max = detailTool.max,
                    isDefault = isDefault,
                    enabled = enabled,
                    onReset = {
                        onOpticsChanged(detailTool.label, 0L) { s ->
                            when (detailTool) {
                                DetailTool.TEXTURE -> s.copy(texture = 0f)
                                DetailTool.CLARITY -> s.copy(clarity = 0f)
                                DetailTool.DEHAZE -> s.copy(dehaze = 0f)
                                DetailTool.DEBAND -> s.copy(debanding = 0f)
                            }
                        }
                    },
                    onValueChange = { next ->
                        onOpticsChanged(detailTool.label, 28L) { s ->
                            when (detailTool) {
                                DetailTool.TEXTURE -> s.copy(texture = next)
                                DetailTool.CLARITY -> s.copy(clarity = next)
                                DetailTool.DEHAZE -> s.copy(dehaze = next)
                                DetailTool.DEBAND -> s.copy(debanding = next)
                            }
                        }
                    },
                    onFinished = onCommitGesture,
                )

                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(DetailTool.entries) { tool ->
                        val v = when (tool) {
                            DetailTool.TEXTURE -> optics.texture
                            DetailTool.CLARITY -> optics.clarity
                            DetailTool.DEHAZE -> optics.dehaze
                            DetailTool.DEBAND -> optics.debanding
                        }
                        OpticsChip(
                            label = tool.label,
                            selected = tool == detailTool,
                            modified = abs(v) > 0.005f,
                            enabled = enabled,
                            onClick = { detailTool = tool },
                        )
                    }
                }
            }

            OpticsSubTab.CINEMA -> {
                val value = when (cinemaTool) {
                    CinemaTool.DIFFUSION -> optics.diffusion
                    CinemaTool.ANAMORPHIC -> optics.anamorphicStreak
                    CinemaTool.STAR -> optics.starStrength
                }
                val isDefault = abs(value) <= 0.005f
                OpticsSliderRow(
                    label = cinemaTool.label.uppercase(),
                    valueText = String.format(Locale.US, "%d%%", (value * 100f).toInt()),
                    value = value,
                    min = cinemaTool.min,
                    max = cinemaTool.max,
                    isDefault = isDefault,
                    enabled = enabled,
                    onReset = {
                        onOpticsChanged(cinemaTool.label, 0L) { s ->
                            when (cinemaTool) {
                                CinemaTool.DIFFUSION -> s.copy(diffusion = 0f)
                                CinemaTool.ANAMORPHIC -> s.copy(anamorphicStreak = 0f)
                                CinemaTool.STAR -> s.copy(starStrength = 0f)
                            }
                        }
                    },
                    onValueChange = { next ->
                        onOpticsChanged(cinemaTool.label, 30L) { s ->
                            when (cinemaTool) {
                                CinemaTool.DIFFUSION -> s.copy(diffusion = next)
                                CinemaTool.ANAMORPHIC -> s.copy(anamorphicStreak = next)
                                CinemaTool.STAR -> s.copy(starStrength = next)
                            }
                        }
                    },
                    onFinished = onCommitGesture,
                )

                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items(CinemaTool.entries) { tool ->
                        val v = when (tool) {
                            CinemaTool.DIFFUSION -> optics.diffusion
                            CinemaTool.ANAMORPHIC -> optics.anamorphicStreak
                            CinemaTool.STAR -> optics.starStrength
                        }
                        OpticsChip(
                            label = tool.label,
                            selected = tool == cinemaTool,
                            modified = abs(v) > 0.005f,
                            enabled = enabled,
                            onClick = { cinemaTool = tool },
                        )
                    }

                    if (cinemaTool == CinemaTool.STAR) {
                        items(listOf(4, 6, 8, 16)) { pts ->
                            val selected = optics.starPoints == pts
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (selected) LumaWhite else LumaSurface)
                                    .border(
                                        1.dp,
                                        if (selected) LumaWhite else LumaOutline,
                                        RoundedCornerShape(12.dp),
                                    )
                                    .clickable(enabled = enabled) {
                                        onOpticsChanged("Star $pts-pt", 0L) { it.copy(starPoints = pts) }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    text = "${pts}pt",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) LumaBlack else LumaWhite,
                                )
                            }
                        }
                    }
                }

                // Light leak preset selector strip
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "LIGHT LEAK",
                            style = MaterialTheme.typography.labelSmall,
                            color = LumaGreySecondary,
                        )
                        if (optics.lightLeakPreset != LightLeakPreset.NONE) {
                            Text(
                                text = "${(optics.lightLeakIntensity * 100f).toInt()}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = LumaAccent,
                            )
                        }
                    }

                    if (optics.lightLeakPreset != LightLeakPreset.NONE) {
                        Slider(
                            value = optics.lightLeakIntensity,
                            onValueChange = { next ->
                                onOpticsChanged("Light leak", 28L) { it.copy(lightLeakIntensity = next) }
                            },
                            onValueChangeFinished = onCommitGesture,
                            valueRange = 0f..1f,
                            enabled = enabled,
                            modifier = Modifier.padding(horizontal = 18.dp),
                            colors = SliderDefaults.colors(
                                thumbColor = LumaWhite,
                                activeTrackColor = LumaAccent,
                                inactiveTrackColor = LumaWhite.copy(alpha = 0.22f),
                            ),
                        )
                    }

                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(LightLeakPreset.entries) { preset ->
                            OpticsChip(
                                label = preset.label,
                                selected = preset == optics.lightLeakPreset,
                                modified = preset != LightLeakPreset.NONE && preset == optics.lightLeakPreset,
                                enabled = enabled,
                                onClick = {
                                    onOpticsChanged("Leak: ${preset.label}", 0L) {
                                        it.copy(lightLeakPreset = preset)
                                    }
                                },
                            )
                        }
                    }
                }
            }

            OpticsSubTab.LIGHTS -> {
                val canAdd = optics.lightNodes.size < OpticsState.MAX_LIGHT_NODES
                // Quick-add buttons row
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(LightNodeType.entries) { type ->
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (canAdd) LumaSurface else LumaSurface.copy(alpha = 0.45f))
                                .border(1.dp, LumaOutline, RoundedCornerShape(14.dp))
                                .clickable(enabled = enabled && canAdd) { onAddNode(type) }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                tint = if (canAdd) LumaAccent else LumaGreySecondary,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = type.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (canAdd) LumaWhite else LumaGreySecondary,
                            )
                        }
                    }
                }

                if (optics.lightNodes.isEmpty()) {
                    Text(
                        text = "Add a flare, streak, star, leak, or glow, then drag it on the photo.",
                        style = MaterialTheme.typography.bodySmall,
                        color = LumaGreySecondary,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                    )
                } else {
                    // Existing node chips + delete
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LazyRow(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items(optics.lightNodes.size) { index ->
                                val node = optics.lightNodes[index]
                                val isSel = node.id == selectedNode?.id
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (isSel) LumaAccentSoft else LumaSurface)
                                        .border(
                                            1.dp,
                                            if (isSel) LumaAccent else LumaOutline,
                                            RoundedCornerShape(12.dp),
                                        )
                                        .clickable(enabled = enabled) { onSelectNode(node.id) }
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(Color(node.colorArgb)),
                                    )
                                    Text(
                                        text = "${index + 1}. ${node.type.label}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isSel) LumaAccent else LumaWhite,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }

                        if (selectedNode != null) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(LumaSurface)
                                    .border(1.dp, LumaErrorAccent.copy(alpha = 0.5f), CircleShape)
                                    .clickable(enabled = enabled) { onDeleteNode(selectedNode.id) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "Delete light node",
                                    tint = LumaErrorAccent,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }

                    if (selectedNode != null) {
                        val toolValue = when (nodeTool) {
                            LightNodeTool.INTENSITY -> selectedNode.intensity
                            LightNodeTool.SIZE -> selectedNode.size
                            LightNodeTool.ANGLE -> selectedNode.angleDegrees
                        }
                        val valueText = when (nodeTool) {
                            LightNodeTool.INTENSITY -> "${(toolValue * 100f).toInt()}%"
                            LightNodeTool.SIZE -> "${(toolValue * 100f).toInt()}%"
                            LightNodeTool.ANGLE -> String.format(Locale.US, "%+.0f°", toolValue)
                        }
                        OpticsSliderRow(
                            label = "${selectedNode.type.label} · ${nodeTool.label}".uppercase(),
                            valueText = valueText,
                            value = toolValue,
                            min = nodeTool.min,
                            max = nodeTool.max,
                            isDefault = false,
                            enabled = enabled,
                            onReset = {
                                onUpdateSelectedNode(nodeTool.label, 0L) { n ->
                                    when (nodeTool) {
                                        LightNodeTool.INTENSITY -> n.copy(intensity = 0.72f)
                                        LightNodeTool.SIZE -> n.copy(size = n.type.defaultSize)
                                        LightNodeTool.ANGLE -> n.copy(angleDegrees = 0f)
                                    }
                                }
                            },
                            onValueChange = { next ->
                                onUpdateSelectedNode(nodeTool.label, 28L) { n ->
                                    when (nodeTool) {
                                        LightNodeTool.INTENSITY -> n.copy(intensity = next)
                                        LightNodeTool.SIZE -> n.copy(size = next)
                                        LightNodeTool.ANGLE -> n.copy(angleDegrees = next)
                                    }
                                }
                            },
                            onFinished = onCommitGesture,
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                LightNodeTool.entries.forEach { t ->
                                    OpticsChip(
                                        label = t.label,
                                        selected = t == nodeTool,
                                        modified = false,
                                        enabled = enabled,
                                        onClick = { nodeTool = t },
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(LightNodeColorSwatches) { argb ->
                                    val selectedColor = selectedNode.colorArgb == argb
                                    Box(
                                        modifier = Modifier
                                            .size(22.dp)
                                            .clip(CircleShape)
                                            .background(Color(argb))
                                            .border(
                                                width = if (selectedColor) 2.dp else 1.dp,
                                                color = if (selectedColor) LumaAccent else LumaOutline,
                                                shape = CircleShape,
                                            )
                                            .clickable(enabled = enabled) {
                                                onUpdateSelectedNode("Light color", 0L) {
                                                    it.copy(colorArgb = argb)
                                                }
                                            },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OpticsSliderRow(
    label: String,
    valueText: String,
    value: Float,
    min: Float,
    max: Float,
    isDefault: Boolean,
    enabled: Boolean,
    onReset: () -> Unit,
    onValueChange: (Float) -> Unit,
    onFinished: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = LumaGreyPrimary,
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelSmall,
                color = if (isDefault) LumaWhite else LumaAccent,
                modifier = Modifier.clickable(enabled = enabled, onClick = onReset),
            )
        }
        Slider(
            value = value.coerceIn(min, max),
            onValueChange = onValueChange,
            onValueChangeFinished = onFinished,
            valueRange = min..max,
            enabled = enabled,
            modifier = Modifier.padding(horizontal = 18.dp),
            colors = SliderDefaults.colors(
                thumbColor = LumaWhite,
                activeTrackColor = LumaAccent,
                inactiveTrackColor = LumaWhite.copy(alpha = 0.22f),
            ),
        )
    }
}

@Composable
private fun OpticsChip(
    label: String,
    selected: Boolean,
    modified: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) LumaAccentSoft else LumaSurface)
            .border(
                width = 1.dp,
                color = when {
                    selected -> LumaAccent
                    modified -> LumaAccent.copy(alpha = 0.45f)
                    else -> LumaOutline
                },
                shape = RoundedCornerShape(14.dp),
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) LumaAccent else LumaWhite,
        )
    }
}

/**
 * Interactive drag-to-place reticle overlay for Phase 4 Light Nodes.
 * Uses [rememberUpdatedState] inside [awaitEachGesture] so dragging smoothly updates normalized
 * `[0, 1]` coordinates with zero stale-closure issues and passes 2-finger pinch gestures through.
 */
@Composable
internal fun InteractiveLightNodesOverlay(
    nodes: List<LightNode>,
    selectedNodeId: String?,
    onSelectNode: (String) -> Unit,
    onMoveNode: (id: String, x: Float, y: Float) -> Unit,
    onCommit: () -> Unit,
    onPinchTransform: (zoomDelta: Float, panDelta: Offset) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentNodes by rememberUpdatedState(nodes)
    val currentSelectedId by rememberUpdatedState(selectedNodeId)
    val currentOnSelect by rememberUpdatedState(onSelectNode)
    val currentOnMove by rememberUpdatedState(onMoveNode)
    val currentOnCommit by rememberUpdatedState(onCommit)
    val currentOnPinch by rememberUpdatedState(onPinchTransform)

    val density = LocalDensity.current
    val hitRadiusPx = with(density) { 44.dp.toPx() }
    val selectedRadiusPx = with(density) { 16.dp.toPx() }
    val unselectedRadiusPx = with(density) { 11.dp.toPx() }
    val crossPx = with(density) { 22.dp.toPx() }

    Canvas(
        modifier = modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val w = size.width.toFloat().coerceAtLeast(1f)
                val h = size.height.toFloat().coerceAtLeast(1f)

                var hitNode: LightNode? = null
                var bestDist = hitRadiusPx
                for (node in currentNodes) {
                    val nx = node.x * w
                    val ny = node.y * h
                    val d = hypot(down.position.x - nx, down.position.y - ny)
                    if (d <= bestDist) {
                        bestDist = d
                        hitNode = node
                    }
                }

                var draggingId: String? = null
                if (hitNode != null) {
                    draggingId = hitNode.id
                    currentOnSelect(hitNode.id)
                    down.consume()
                }

                var didMove = false
                var pinched = false
                while (true) {
                    val event = awaitPointerEvent()
                    val pressedChanges = event.changes.filter { it.pressed }
                    if (pressedChanges.isEmpty()) break

                    if (pressedChanges.size >= 2) {
                        pinched = true
                        val zoom = event.calculateZoom()
                        val pan = event.calculatePan()
                        currentOnPinch(zoom, pan)
                        event.changes.forEach { it.consume() }
                    } else if (!pinched && draggingId != null) {
                        val change = pressedChanges.first()
                        val nx = (change.position.x / w).coerceIn(0f, 1f)
                        val ny = (change.position.y / h).coerceIn(0f, 1f)
                        currentOnMove(draggingId, nx, ny)
                        didMove = true
                        change.consume()
                    }
                }

                if (didMove) {
                    currentOnCommit()
                }
            }
        },
    ) {
        val w = size.width
        val h = size.height
        val activeId = currentSelectedId ?: currentNodes.firstOrNull()?.id
        for (node in currentNodes) {
            val cx = node.x * w
            val cy = node.y * h
            val isSel = node.id == activeId
            val radius = if (isSel) selectedRadiusPx else unselectedRadiusPx
            val nodeColor = Color(node.colorArgb)
            val ringColor = if (isSel) LumaAccent else LumaWhite.copy(alpha = 0.78f)

            drawCircle(
                color = LumaBlack.copy(alpha = 0.45f),
                radius = radius,
                center = Offset(cx, cy),
            )
            drawCircle(
                color = nodeColor.copy(alpha = if (isSel) 0.92f else 0.75f),
                radius = radius * 0.35f,
                center = Offset(cx, cy),
            )
            drawCircle(
                color = ringColor,
                radius = radius,
                center = Offset(cx, cy),
                style = Stroke(width = if (isSel) 4f else 2.5f),
            )
            if (isSel) {
                drawLine(ringColor.copy(alpha = 0.75f), Offset(cx - crossPx, cy), Offset(cx - radius, cy), strokeWidth = 2f)
                drawLine(ringColor.copy(alpha = 0.75f), Offset(cx + radius, cy), Offset(cx + crossPx, cy), strokeWidth = 2f)
                drawLine(ringColor.copy(alpha = 0.75f), Offset(cx, cy - crossPx), Offset(cx, cy - radius), strokeWidth = 2f)
                drawLine(ringColor.copy(alpha = 0.75f), Offset(cx, cy + radius), Offset(cx, cy + crossPx), strokeWidth = 2f)
            }
        }
    }
}
