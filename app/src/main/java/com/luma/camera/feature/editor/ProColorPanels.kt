package com.luma.camera.feature.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.luma.camera.core.graphics.ProColorMath
import com.luma.camera.domain.model.ColorGradeWheel
import com.luma.camera.domain.model.CurveChannel
import com.luma.camera.domain.model.CurvePoint
import com.luma.camera.domain.model.HslBand
import com.luma.camera.domain.model.HslBandShift
import com.luma.camera.domain.model.HslMixer
import com.luma.camera.domain.model.RgbCurves
import com.luma.camera.domain.model.ThreeWayColorGrading
import com.luma.camera.ui.theme.LumaAccent
import com.luma.camera.ui.theme.LumaAccentSoft
import com.luma.camera.ui.theme.LumaBlack
import com.luma.camera.ui.theme.LumaGreyPrimary
import com.luma.camera.ui.theme.LumaGreySecondary
import com.luma.camera.ui.theme.LumaOutline
import com.luma.camera.ui.theme.LumaSurface
import com.luma.camera.ui.theme.LumaWhite
import java.util.Locale
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

private enum class GradeZone(val label: String) {
    SHADOWS("Shadows"),
    MIDTONES("Midtones"),
    HIGHLIGHTS("Highlights"),
}

/**
 * Pure Kotlin coordinate and control-point math for [CurveEditorPanel].
 * Keeps Canvas rendering, touch hit-testing, and JVM unit tests 100% consistent.
 */
internal object CurveInteractionHelper {
    const val MAX_POINTS = 7
    const val MIN_POINT_GAP = 0.03f
    const val DRAG_HIT_RADIUS = 0.13f
    const val TAP_ADD_EXCLUSION_RADIUS = 0.07f
    const val DOUBLE_TAP_REMOVE_RADIUS = 0.12f

    /** Maps Canvas pixel coords (top-left origin, Y down) to normalized curve coords (bottom-left origin, Y up). */
    fun canvasToNormalized(xPx: Float, yPx: Float, widthPx: Float, heightPx: Float): CurvePoint {
        val safeW = widthPx.coerceAtLeast(1f)
        val safeH = heightPx.coerceAtLeast(1f)
        return CurvePoint(
            x = (xPx / safeW).coerceIn(0f, 1f),
            y = (1f - yPx / safeH).coerceIn(0f, 1f),
        )
    }

    /** Maps normalized curve coords (bottom-left origin, Y up) to Canvas pixel coords (top-left origin, Y down). */
    fun normalizedToCanvas(point: CurvePoint, widthPx: Float, heightPx: Float): Pair<Float, Float> {
        val p = point.clamped()
        return (p.x * widthPx) to ((1f - p.y) * heightPx)
    }

    /** Returns the index of the closest control point within [maxRadius], or -1 if none qualify. */
    fun findNearestPointIndex(points: List<CurvePoint>, target: CurvePoint, maxRadius: Float): Int {
        var bestIdx = -1
        var bestDist = maxRadius
        for (i in points.indices) {
            val d = hypot(points[i].x - target.x, points[i].y - target.y)
            if (d <= bestDist) {
                bestDist = d
                bestIdx = i
            }
        }
        return bestIdx
    }

    /**
     * Inserts a new interior control point into [points] if under [maxPoints] and not too close
     * in X to any existing point. Returns `(updatedList, insertedIndex)` or `(points, -1)` if skipped.
     */
    fun insertControlPoint(
        points: List<CurvePoint>,
        target: CurvePoint,
        maxPoints: Int = MAX_POINTS,
        minGap: Float = MIN_POINT_GAP,
    ): Pair<List<CurvePoint>, Int> {
        if (points.size >= maxPoints) return points to -1
        val clampedX = target.x.coerceIn(minGap, 1f - minGap)
        val clampedY = target.y.coerceIn(0f, 1f)
        if (points.any { kotlin.math.abs(it.x - clampedX) < minGap }) {
            return points to -1
        }
        val inserted = CurvePoint(clampedX, clampedY)
        val next = (points + inserted).sortedBy { it.x }
        val idx = next.indexOfFirst {
            kotlin.math.abs(it.x - inserted.x) < 1e-5f && kotlin.math.abs(it.y - inserted.y) < 1e-5f
        }
        return next to idx
    }

    /**
     * Moves control point at [index] independently in X and Y while preserving all other points.
     * Endpoints stay anchored at `x = 0f` and `x = 1f` (free vertically for lift/crush/invert).
     * Interior points stay bounded inside `[prev.x + minGap, next.x - minGap]` to prevent duplicate X.
     */
    fun moveControlPoint(
        points: List<CurvePoint>,
        index: Int,
        target: CurvePoint,
        minGap: Float = MIN_POINT_GAP,
    ): List<CurvePoint> {
        if (index !in points.indices) return points
        val ny = target.y.coerceIn(0f, 1f)
        val nx = when {
            points.size < 2 -> target.x.coerceIn(0f, 1f)
            index == 0 -> 0f
            index == points.lastIndex -> 1f
            else -> target.x.coerceIn(points[index - 1].x + minGap, points[index + 1].x - minGap)
        }
        val next = points.toMutableList()
        next[index] = CurvePoint(nx, ny)
        return next
    }

    /** Removes an interior control point, always preserving both endpoints. */
    fun removeControlPoint(points: List<CurvePoint>, index: Int): List<CurvePoint> {
        if (points.size <= 2 || index !in 1 until points.lastIndex) return points
        return points.toMutableList().apply { removeAt(index) }
    }
}

@Composable
fun CurveEditorPanel(
    curves: RgbCurves,
    enabled: Boolean,
    onCurvesChanged: (RgbCurves) -> Unit,
    onGestureFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var activeChannel by remember { mutableStateOf(CurveChannel.MASTER) }
    var activePointIndex by remember { mutableIntStateOf(-1) }
    var activePointReadout by remember { mutableStateOf<CurvePoint?>(null) }

    // Always read the latest Compose state & callbacks inside long-lived pointerInput coroutines.
    val latestCurves = rememberUpdatedState(curves)
    val latestChannel = rememberUpdatedState(activeChannel)
    val latestOnCurvesChanged = rememberUpdatedState(onCurvesChanged)
    val latestOnGestureFinished = rememberUpdatedState(onGestureFinished)

    val channelColor = when (activeChannel) {
        CurveChannel.MASTER -> LumaWhite
        CurveChannel.RED -> Color(0xFFFF6B6B)
        CurveChannel.GREEN -> Color(0xFF51CF66)
        CurveChannel.BLUE -> Color(0xFF4DABF7)
    }
    val points = curves.pointsFor(activeChannel)
    // Use the exact same 256-sample monotone cubic spline resolution as ProColorMath's 256x1 LUT.
    val splineSamples = remember(points) {
        ProColorMath.sampleCurveArray(points, size = ProColorMath.CURVE_LUT_SIZE)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CurveChannel.entries.forEach { ch ->
                    val selected = ch == activeChannel
                    val dotColor = when (ch) {
                        CurveChannel.MASTER -> LumaWhite
                        CurveChannel.RED -> Color(0xFFFF6B6B)
                        CurveChannel.GREEN -> Color(0xFF51CF66)
                        CurveChannel.BLUE -> Color(0xFF4DABF7)
                    }
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) LumaAccentSoft else LumaSurface)
                            .border(1.dp, if (selected) LumaAccent else LumaOutline, RoundedCornerShape(12.dp))
                            .clickable {
                                activeChannel = ch
                                activePointIndex = -1
                                activePointReadout = null
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(dotColor),
                        )
                        Text(
                            text = ch.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) LumaAccent else LumaWhite,
                        )
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                activePointReadout?.let { pt ->
                    Text(
                        text = "${(pt.x * 255f).roundToInt()}→${(pt.y * 255f).roundToInt()}",
                        style = MaterialTheme.typography.labelSmall,
                        color = LumaAccent,
                    )
                }
                Text(
                    text = "RESET",
                    style = MaterialTheme.typography.labelSmall,
                    color = LumaGreyPrimary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = enabled) {
                            activePointIndex = -1
                            activePointReadout = null
                            latestOnCurvesChanged.value(
                                latestCurves.value.withPoints(activeChannel, RgbCurves.IDENTITY_POINTS),
                            )
                            latestOnGestureFinished.value()
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(148.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(LumaBlack.copy(alpha = 0.7f))
                .border(1.dp, LumaOutline, RoundedCornerShape(14.dp)),
        ) {
            Canvas(
                modifier = Modifier
                    .matchParentSize()
                    .padding(10.dp)
                    .pointerInput(enabled) {
                        if (!enabled) return@pointerInput
                        detectTapGestures(
                            onTap = { pos ->
                                val ch = latestChannel.value
                                val curCurves = latestCurves.value
                                val curPts = curCurves.pointsFor(ch)
                                val target = CurveInteractionHelper.canvasToNormalized(
                                    xPx = pos.x,
                                    yPx = pos.y,
                                    widthPx = size.width.toFloat(),
                                    heightPx = size.height.toFloat(),
                                )
                                val nearIdx = CurveInteractionHelper.findNearestPointIndex(
                                    points = curPts,
                                    target = target,
                                    maxRadius = CurveInteractionHelper.TAP_ADD_EXCLUSION_RADIUS,
                                )
                                if (nearIdx >= 0) {
                                    activePointIndex = nearIdx
                                    activePointReadout = curPts[nearIdx]
                                } else {
                                    val (nextPts, insertedIdx) = CurveInteractionHelper.insertControlPoint(curPts, target)
                                    if (insertedIdx >= 0) {
                                        activePointIndex = insertedIdx
                                        activePointReadout = nextPts[insertedIdx]
                                        latestOnCurvesChanged.value(curCurves.withPoints(ch, nextPts))
                                        latestOnGestureFinished.value()
                                    }
                                }
                            },
                            onDoubleTap = { pos ->
                                val ch = latestChannel.value
                                val curCurves = latestCurves.value
                                val curPts = curCurves.pointsFor(ch)
                                val target = CurveInteractionHelper.canvasToNormalized(
                                    xPx = pos.x,
                                    yPx = pos.y,
                                    widthPx = size.width.toFloat(),
                                    heightPx = size.height.toFloat(),
                                )
                                val idx = CurveInteractionHelper.findNearestPointIndex(
                                    points = curPts,
                                    target = target,
                                    maxRadius = CurveInteractionHelper.DOUBLE_TAP_REMOVE_RADIUS,
                                )
                                val nextPts = CurveInteractionHelper.removeControlPoint(curPts, idx)
                                if (nextPts !== curPts) {
                                    activePointIndex = -1
                                    activePointReadout = null
                                    latestOnCurvesChanged.value(curCurves.withPoints(ch, nextPts))
                                    latestOnGestureFinished.value()
                                }
                            },
                        )
                    }
                    .pointerInput(enabled) {
                        if (!enabled) return@pointerInput
                        var dragChannel = latestChannel.value
                        var dragIndex = -1
                        var dragPoints: List<CurvePoint>? = null

                        detectDragGestures(
                            onDragStart = { startPos ->
                                dragChannel = latestChannel.value
                                val curCurves = latestCurves.value
                                val curPts = curCurves.pointsFor(dragChannel)
                                val target = CurveInteractionHelper.canvasToNormalized(
                                    xPx = startPos.x,
                                    yPx = startPos.y,
                                    widthPx = size.width.toFloat(),
                                    heightPx = size.height.toFloat(),
                                )
                                val found = CurveInteractionHelper.findNearestPointIndex(
                                    points = curPts,
                                    target = target,
                                    maxRadius = CurveInteractionHelper.DRAG_HIT_RADIUS,
                                )
                                if (found >= 0) {
                                    dragIndex = found
                                    dragPoints = curPts
                                    activePointIndex = found
                                    activePointReadout = curPts[found]
                                } else {
                                    val (addedPts, insertedIdx) = CurveInteractionHelper.insertControlPoint(curPts, target)
                                    if (insertedIdx >= 0) {
                                        dragIndex = insertedIdx
                                        dragPoints = addedPts
                                        activePointIndex = insertedIdx
                                        activePointReadout = addedPts[insertedIdx]
                                        latestOnCurvesChanged.value(curCurves.withPoints(dragChannel, addedPts))
                                    } else {
                                        dragIndex = -1
                                        dragPoints = null
                                    }
                                }
                            },
                            onDragEnd = {
                                val hadDrag = dragIndex >= 0
                                dragIndex = -1
                                dragPoints = null
                                activePointIndex = -1
                                if (hadDrag) {
                                    latestOnGestureFinished.value()
                                }
                            },
                            onDragCancel = {
                                val hadDrag = dragIndex >= 0
                                dragIndex = -1
                                dragPoints = null
                                activePointIndex = -1
                                if (hadDrag) {
                                    latestOnGestureFinished.value()
                                }
                            },
                            onDrag = { change, _ ->
                                val idx = dragIndex
                                val curPts = dragPoints ?: return@detectDragGestures
                                if (idx !in curPts.indices) return@detectDragGestures
                                change.consume()
                                val target = CurveInteractionHelper.canvasToNormalized(
                                    xPx = change.position.x,
                                    yPx = change.position.y,
                                    widthPx = size.width.toFloat(),
                                    heightPx = size.height.toFloat(),
                                )
                                val updatedPts = CurveInteractionHelper.moveControlPoint(curPts, idx, target)
                                dragPoints = updatedPts
                                activePointReadout = updatedPts[idx]
                                latestOnCurvesChanged.value(
                                    latestCurves.value.withPoints(dragChannel, updatedPts),
                                )
                            },
                        )
                    },
            ) {
                val w = size.width
                val h = size.height
                // Subtle 4x4 grid
                for (i in 1..3) {
                    val f = i / 4f
                    drawLine(LumaOutline.copy(alpha = 0.55f), Offset(w * f, 0f), Offset(w * f, h), 1f)
                    drawLine(LumaOutline.copy(alpha = 0.55f), Offset(0f, h * f), Offset(w, h * f), 1f)
                }
                // Diagonal identity line (bottom-left 0,0 -> top-right 255,255)
                drawLine(
                    color = LumaGreySecondary.copy(alpha = 0.45f),
                    start = Offset(0f, h),
                    end = Offset(w, 0f),
                    strokeWidth = 1.5f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)),
                )
                // Monotone cubic spline curve (exact match to 256x1 LUT)
                val path = Path().apply {
                    for (i in splineSamples.indices) {
                        val nx = i / (splineSamples.size - 1).toFloat()
                        val (cx, cy) = CurveInteractionHelper.normalizedToCanvas(
                            point = CurvePoint(nx, splineSamples[i]),
                            widthPx = w,
                            heightPx = h,
                        )
                        if (i == 0) moveTo(cx, cy) else lineTo(cx, cy)
                    }
                }
                drawPath(path, color = channelColor, style = Stroke(width = 3.5f))
                // Control handles
                points.forEachIndexed { idx, pt ->
                    val (cx, cy) = CurveInteractionHelper.normalizedToCanvas(pt, w, h)
                    drawCircle(color = LumaBlack, radius = 10f, center = Offset(cx, cy))
                    drawCircle(
                        color = if (idx == activePointIndex) LumaAccent else channelColor,
                        radius = 7f,
                        center = Offset(cx, cy),
                        style = Stroke(width = 2.5f),
                    )
                }
            }
            Text(
                text = "Tap to add · Double-tap point to remove",
                style = MaterialTheme.typography.labelSmall,
                color = LumaGreySecondary.copy(alpha = 0.75f),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
fun HslMixerPanel(
    mixer: HslMixer,
    enabled: Boolean,
    onMixerChanged: (HslMixer) -> Unit,
    onGestureFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var activeBand by remember { mutableStateOf(HslBand.ORANGE) }
    val shift = mixer.shiftFor(activeBand)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(HslBand.entries) { band ->
                val selected = band == activeBand
                val modified = !mixer.shiftFor(band).isNeutral()
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (selected) LumaAccentSoft else LumaSurface)
                        .border(
                            width = 1.dp,
                            color = when {
                                selected -> LumaAccent
                                modified -> Color(band.swatchArgb).copy(alpha = 0.75f)
                                else -> LumaOutline
                            },
                            shape = RoundedCornerShape(14.dp),
                        )
                        .clickable { activeBand = band }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(Color(band.swatchArgb)),
                    )
                    Text(
                        text = band.shortLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) LumaAccent else LumaWhite,
                    )
                }
            }
            item {
                Text(
                    text = "RESET",
                    style = MaterialTheme.typography.labelSmall,
                    color = LumaGreyPrimary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = enabled) {
                            onMixerChanged(mixer.withShift(activeBand, HslBandShift.NEUTRAL))
                            onGestureFinished()
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
        }

        Column(
            modifier = Modifier.padding(horizontal = 18.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            LabeledProSlider(
                label = "${activeBand.displayName} Hue",
                value = shift.hue,
                enabled = enabled,
                onValueChange = { onMixerChanged(mixer.withShift(activeBand, shift.copy(hue = it))) },
                onValueChangeFinished = onGestureFinished,
                onReset = {
                    onMixerChanged(mixer.withShift(activeBand, shift.copy(hue = 0f)))
                    onGestureFinished()
                },
            )
            LabeledProSlider(
                label = "Saturation",
                value = shift.saturation,
                enabled = enabled,
                onValueChange = { onMixerChanged(mixer.withShift(activeBand, shift.copy(saturation = it))) },
                onValueChangeFinished = onGestureFinished,
                onReset = {
                    onMixerChanged(mixer.withShift(activeBand, shift.copy(saturation = 0f)))
                    onGestureFinished()
                },
            )
            LabeledProSlider(
                label = "Luminance",
                value = shift.luminance,
                enabled = enabled,
                onValueChange = { onMixerChanged(mixer.withShift(activeBand, shift.copy(luminance = it))) },
                onValueChangeFinished = onGestureFinished,
                onReset = {
                    onMixerChanged(mixer.withShift(activeBand, shift.copy(luminance = 0f)))
                    onGestureFinished()
                },
            )
        }
    }
}

@Composable
fun ColorGradingPanel(
    grading: ThreeWayColorGrading,
    enabled: Boolean,
    onGradingChanged: (ThreeWayColorGrading) -> Unit,
    onGestureFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var activeZone by remember { mutableStateOf(GradeZone.MIDTONES) }
    val wheel = when (activeZone) {
        GradeZone.SHADOWS -> grading.shadows
        GradeZone.MIDTONES -> grading.midtones
        GradeZone.HIGHLIGHTS -> grading.highlights
    }
    fun updateWheel(next: ColorGradeWheel) {
        onGradingChanged(
            when (activeZone) {
                GradeZone.SHADOWS -> grading.copy(shadows = next)
                GradeZone.MIDTONES -> grading.copy(midtones = next)
                GradeZone.HIGHLIGHTS -> grading.copy(highlights = next)
            },
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GradeZone.entries.forEach { zone ->
                    val selected = zone == activeZone
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) LumaAccentSoft else LumaSurface)
                            .border(1.dp, if (selected) LumaAccent else LumaOutline, RoundedCornerShape(12.dp))
                            .clickable { activeZone = zone }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = zone.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) LumaAccent else LumaWhite,
                        )
                    }
                }
            }
            Text(
                text = "RESET",
                style = MaterialTheme.typography.labelSmall,
                color = LumaGreyPrimary,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = enabled) {
                        updateWheel(ColorGradeWheel.NEUTRAL)
                        onGestureFinished()
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Interactive hue/saturation color wheel
            Canvas(
                modifier = Modifier
                    .size(116.dp)
                    .aspectRatio(1f)
                    .pointerInput(activeZone, enabled) {
                        if (!enabled) return@pointerInput
                        fun setFromOffset(pos: Offset) {
                            val r = (minOf(size.width, size.height) / 2f).coerceAtLeast(1f)
                            val dx = pos.x - size.width / 2f
                            val dy = pos.y - size.height / 2f
                            val sat = (hypot(dx, dy) / r).coerceIn(0f, 1f)
                            val hue = ((atan2(dy.toDouble(), dx.toDouble()) * 180.0 / PI).toFloat() + 360f) % 360f
                            updateWheel(wheel.copy(hueDegrees = hue, saturation = sat))
                        }
                        detectTapGestures(
                            onTap = { pos ->
                                setFromOffset(pos)
                                onGestureFinished()
                            },
                            onDoubleTap = {
                                updateWheel(ColorGradeWheel.NEUTRAL)
                                onGestureFinished()
                            },
                        )
                    }
                    .pointerInput(activeZone, enabled) {
                        if (!enabled) return@pointerInput
                        detectDragGestures(
                            onDragEnd = onGestureFinished,
                            onDragCancel = onGestureFinished,
                            onDrag = { change, _ ->
                                change.consume()
                                val r = (minOf(size.width, size.height) / 2f).coerceAtLeast(1f)
                                val dx = change.position.x - size.width / 2f
                                val dy = change.position.y - size.height / 2f
                                val sat = (hypot(dx, dy) / r).coerceIn(0f, 1f)
                                val hue = ((atan2(dy.toDouble(), dx.toDouble()) * 180.0 / PI).toFloat() + 360f) % 360f
                                updateWheel(wheel.copy(hueDegrees = hue, saturation = sat))
                            },
                        )
                    },
            ) {
                val radius = size.minDimension / 2f
                val center = Offset(size.width / 2f, size.height / 2f)
                val spectrum = listOf(
                    Color(0xFFFF4D4D),
                    Color(0xFFFFFF4D),
                    Color(0xFF4DFF4D),
                    Color(0xFF4DFFFF),
                    Color(0xFF4D4DFF),
                    Color(0xFFFF4DFF),
                    Color(0xFFFF4D4D),
                )
                drawCircle(
                    brush = Brush.sweepGradient(spectrum, center = center),
                    radius = radius,
                    center = center,
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFF28282E), Color.Transparent),
                        center = center,
                        radius = radius,
                    ),
                    radius = radius,
                    center = center,
                )
                drawCircle(
                    color = LumaOutline,
                    radius = radius,
                    center = center,
                    style = Stroke(width = 2f),
                )
                val rad = wheel.hueDegrees * (PI / 180.0)
                val handle = Offset(
                    x = center.x + (cos(rad) * wheel.saturation * (radius - 6f)).toFloat(),
                    y = center.y + (sin(rad) * wheel.saturation * (radius - 6f)).toFloat(),
                )
                drawCircle(color = LumaBlack, radius = 9f, center = handle)
                drawCircle(color = LumaWhite, radius = 6f, center = handle, style = Stroke(width = 2.5f))
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                LabeledProSlider(
                    label = "Luminance",
                    value = wheel.luminance,
                    enabled = enabled,
                    onValueChange = { updateWheel(wheel.copy(luminance = it)) },
                    onValueChangeFinished = onGestureFinished,
                    onReset = {
                        updateWheel(wheel.copy(luminance = 0f))
                        onGestureFinished()
                    },
                )
                LabeledProSlider(
                    label = "Balance",
                    value = grading.balance,
                    enabled = enabled,
                    onValueChange = { onGradingChanged(grading.copy(balance = it)) },
                    onValueChangeFinished = onGestureFinished,
                    onReset = {
                        onGradingChanged(grading.copy(balance = 0f))
                        onGestureFinished()
                    },
                )
                LabeledProSlider(
                    label = "Blending",
                    value = grading.blending,
                    range = 0f..1f,
                    defaultValue = 0.5f,
                    enabled = enabled,
                    onValueChange = { onGradingChanged(grading.copy(blending = it)) },
                    onValueChangeFinished = onGestureFinished,
                    onReset = {
                        onGradingChanged(grading.copy(blending = 0.5f))
                        onGestureFinished()
                    },
                )
            }
        }
    }
}

@Composable
private fun LabeledProSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float> = -1f..1f,
    defaultValue: Float = 0f,
    enabled: Boolean,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    onReset: () -> Unit,
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = LumaGreyPrimary,
            )
            Text(
                text = String.format(Locale.US, "%+.2f", value),
                style = MaterialTheme.typography.labelSmall,
                color = if (kotlin.math.abs(value - defaultValue) > 1e-3f) LumaAccent else LumaWhite,
                modifier = Modifier.clickable(enabled = enabled, onClick = onReset),
            )
        }
        Spacer(modifier = Modifier.height(1.dp))
        Slider(
            value = value,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = range,
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp),
            colors = SliderDefaults.colors(
                thumbColor = LumaWhite,
                activeTrackColor = LumaAccent,
                inactiveTrackColor = LumaWhite.copy(alpha = 0.22f),
            ),
        )
    }
}
