package com.luma.camera.domain.model

import kotlin.math.abs

enum class LightLeakPreset(val label: String) {
    NONE("None"),
    AMBER_EDGE("Amber"),
    CORAL_BURN("Coral"),
    COOL_BLUE("Cool Blue"),
    RAINBOW_PRISM("Prism"),
    DOUBLE_WARM("Double"),
    SOFT_GOLD("Soft Gold"),
}

enum class LightNodeType(val label: String, val defaultColorArgb: Long, val defaultSize: Float) {
    LENS_FLARE("Flare", 0xFFFFE6B8L, 0.28f),
    ANAMORPHIC_STREAK("Streak", 0xFF66C2FFL, 0.42f),
    STAR_4("Star 4", 0xFFFFF6E0L, 0.22f),
    STAR_6("Star 6", 0xFFFFF0D4L, 0.22f),
    STAR_8("Star 8", 0xFFFFFFFFL, 0.22f),
    STAR_16("Star 16", 0xFFFFFFFFL, 0.24f),
    LIGHT_LEAK("Leak", 0xFFFF7A38L, 0.48f),
    SUN_GLOW("Glow", 0xFFFFC978L, 0.40f),
}

/**
 * Interactive drag-to-place optical light node positioned in normalized `[0, 1]` photo coordinates.
 */
data class LightNode(
    val id: String,
    val type: LightNodeType,
    val x: Float = 0.5f,             // 0..1 left to right
    val y: Float = 0.35f,            // 0..1 top to bottom
    val intensity: Float = 0.72f,    // 0..1
    val size: Float = type.defaultSize, // 0.08..0.90
    val colorArgb: Long = type.defaultColorArgb,
    val angleDegrees: Float = 0f,    // -90..+90
) {
    fun clamped(): LightNode = copy(
        x = x.coerceIn(0f, 1f),
        y = y.coerceIn(0f, 1f),
        intensity = intensity.coerceIn(0f, 1f),
        size = size.coerceIn(0.08f, 0.90f),
        angleDegrees = angleDegrees.coerceIn(-90f, 90f),
    )

    fun approxEquals(other: LightNode, eps: Float = 1e-3f): Boolean =
        id == other.id &&
            type == other.type &&
            abs(x - other.x) <= eps &&
            abs(y - other.y) <= eps &&
            abs(intensity - other.intensity) <= eps &&
            abs(size - other.size) <= eps &&
            colorArgb == other.colorArgb &&
            abs(angleDegrees - other.angleDegrees) <= eps
}

/**
 * Non-destructive Phase 4 Detail & Cinematic Optics state.
 * Executed cleanly after Pro Color grading and before Date Stamp / Frame borders.
 */
data class OpticsState(
    val texture: Float = 0f,               // -1..+1 fine micro-detail
    val clarity: Float = 0f,               // -1..+1 midtone local contrast
    val dehaze: Float = 0f,                // 0..1 thumbnail dark-channel haze removal
    val debanding: Float = 0f,             // 0..1 subtle TPDF dithering for sky gradients
    val diffusion: Float = 0f,             // 0..1 Pro-Mist / Glimmer highlight diffusion
    val anamorphicStreak: Float = 0f,      // 0..1 horizontal cinema flare streaks
    val starStrength: Float = 0f,          // 0..1 highlight diffraction stars
    val starPoints: Int = 4,               // 4, 6, 8, or 16
    val lightLeakPreset: LightLeakPreset = LightLeakPreset.NONE,
    val lightLeakIntensity: Float = 0.65f, // 0..1
    val lightNodes: List<LightNode> = emptyList(),
) {
    val hasLeakPreset: Boolean
        get() = lightLeakPreset != LightLeakPreset.NONE && lightLeakIntensity > 1e-3f

    fun isNeutral(eps: Float = 1e-3f): Boolean =
        abs(texture) <= eps &&
            abs(clarity) <= eps &&
            dehaze <= eps &&
            debanding <= eps &&
            diffusion <= eps &&
            anamorphicStreak <= eps &&
            starStrength <= eps &&
            !hasLeakPreset &&
            lightNodes.isEmpty()

    fun approxEquals(other: OpticsState, eps: Float = 1e-3f): Boolean {
        if (abs(texture - other.texture) > eps ||
            abs(clarity - other.clarity) > eps ||
            abs(dehaze - other.dehaze) > eps ||
            abs(debanding - other.debanding) > eps ||
            abs(diffusion - other.diffusion) > eps ||
            abs(anamorphicStreak - other.anamorphicStreak) > eps ||
            abs(starStrength - other.starStrength) > eps ||
            starPoints != other.starPoints ||
            lightLeakPreset != other.lightLeakPreset ||
            (lightLeakPreset != LightLeakPreset.NONE && abs(lightLeakIntensity - other.lightLeakIntensity) > eps) ||
            lightNodes.size != other.lightNodes.size
        ) {
            return false
        }
        for (i in lightNodes.indices) {
            if (!lightNodes[i].approxEquals(other.lightNodes[i], eps)) return false
        }
        return true
    }

    companion object {
        const val MAX_LIGHT_NODES = 6
        val NEUTRAL = OpticsState()
    }
}
