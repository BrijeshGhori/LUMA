package com.luma.camera.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val LumaDarkColorScheme = darkColorScheme(
    primary = LumaWhite,
    onPrimary = LumaBlack,
    secondary = LumaAccent,
    onSecondary = LumaBlack,
    background = LumaBlack,
    onBackground = LumaWhite,
    surface = LumaCharcoal,
    onSurface = LumaWhite,
    surfaceVariant = LumaSurface,
    onSurfaceVariant = LumaGreyPrimary,
    outline = LumaOutline,
    error = LumaErrorAccent,
    onError = LumaBlack,
)

@Composable
fun LumaTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = LumaDarkColorScheme,
        typography = LumaTypography,
        content = content,
    )
}
