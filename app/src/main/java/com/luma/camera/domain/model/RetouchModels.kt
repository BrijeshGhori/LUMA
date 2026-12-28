package com.luma.camera.domain.model

import kotlin.math.abs

enum class RetouchTool(val label: String) {
    REMOVE("Remove"),
    BLUR("Blur"),
    PIXELATE("Pixelate"),
}

/**
 * Normalized `[0, 1]` point along a brush stroke in composed (cropped/rotated) image coordinates.
 */
data class RetouchPoint(
    val x: Float,
    val y: Float,
) {
    fun clamped(): RetouchPoint = RetouchPoint(
        x = x.coerceIn(0f, 1f),
        y = y.coerceIn(0f, 1f),
    )

    fun approxEquals(other: RetouchPoint, eps: Float = 1e-3f): Boolean =
        abs(x - other.x) <= eps && abs(y - other.y) <= eps
}

/**
 * Immutable non-destructive brush stroke stored inside [RetouchState].
 */
data class RetouchStroke(
    val id: String,
    val tool: RetouchTool,
    val brushSize: Float = DEFAULT_BRUSH_SIZE, // fraction of min(width, height) in [0.012, 0.14]
    val strength: Float = DEFAULT_STRENGTH,    // [0.10, 1.0]
    val points: List<RetouchPoint>,
) {
    fun clamped(): RetouchStroke = copy(
        brushSize = brushSize.coerceIn(MIN_BRUSH_SIZE, MAX_BRUSH_SIZE),
        strength = strength.coerceIn(MIN_STRENGTH, MAX_STRENGTH),
        points = points.map { it.clamped() },
    )

    fun approxEquals(other: RetouchStroke, eps: Float = 1e-3f): Boolean {
        if (id != other.id ||
            tool != other.tool ||
            abs(brushSize - other.brushSize) > eps ||
            abs(strength - other.strength) > eps ||
            points.size != other.points.size
        ) {
            return false
        }
        for (i in points.indices) {
            if (!points[i].approxEquals(other.points[i], eps)) return false
        }
        return true
    }

    companion object {
        const val MIN_BRUSH_SIZE = 0.012f
        const val MAX_BRUSH_SIZE = 0.14f
        const val DEFAULT_BRUSH_SIZE = 0.048f
        const val MIN_STRENGTH = 0.10f
        const val MAX_STRENGTH = 1.0f
        const val DEFAULT_STRENGTH = 0.85f
        const val MAX_POINTS_PER_STROKE = 120
    }
}

/**
 * Complete non-destructive Phase 5 retouching state.
 * Applied right after geometry/crop and before color grading & film grain so healed regions
 * inherit identical tone, color, grain, and optical effects as the surrounding photograph.
 */
data class RetouchState(
    val strokes: List<RetouchStroke> = emptyList(),
) {
    fun isNeutral(): Boolean = strokes.isEmpty()

    fun approxEquals(other: RetouchState, eps: Float = 1e-3f): Boolean {
        if (strokes.size != other.strokes.size) return false
        for (i in strokes.indices) {
            if (!strokes[i].approxEquals(other.strokes[i], eps)) return false
        }
        return true
    }

    companion object {
        const val MAX_STROKES = 40
        val NEUTRAL = RetouchState()
    }
}
