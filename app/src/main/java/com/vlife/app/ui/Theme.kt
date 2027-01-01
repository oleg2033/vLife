package com.vlife.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val VLifeDarkColors = darkColorScheme(
    primary = Color(0xFF64A9E0),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF2B5278),
    onPrimaryContainer = Color(0xFFDCEBFA),
    secondary = Color(0xFF7FE3C4),
    onSecondary = Color(0xFF00382F),
    secondaryContainer = Color(0xFF1E3C4A),
    onSecondaryContainer = Color(0xFFC7F7EE),
    tertiary = Color(0xFFFFC48A),
    onTertiary = Color(0xFF472A00),
    background = Color(0xFF0E1621),
    onBackground = Color(0xFFE9EDF1),
    surface = Color(0xFF17212B),
    onSurface = Color(0xFFE9EDF1),
    surfaceVariant = Color(0xFF1F2B38),
    onSurfaceVariant = Color(0xFF8A9BAE),
    outline = Color(0xFF3A4A5A),
    outlineVariant = Color(0xFF253241),
    error = Color(0xFFFF8A80),
    onError = Color(0xFF3B0907),
    errorContainer = Color(0xFF4A1512),
    onErrorContainer = Color(0xFFFFDAD6),
    surfaceContainer = Color(0xFF1A2532),
    surfaceContainerHigh = Color(0xFF1E2A38),
    surfaceContainerHighest = Color(0xFF253342),
)

/** Цвета чата, которых нет в стандартной схеме Material. */
object VLifePalette {
    val BubbleUser = Color(0xFF2B5278)
    val BubbleAi = Color(0xFF182533)
    val BubbleGuest = Color(0xFF1C2D2A)
    val InputField = Color(0xFF242F3D)
    val SendEnabled = Color(0xFF64A9E0)
    val SendEnabledIcon = Color(0xFFFFFFFF)
    val SendDisabled = Color(0xFF3A4A5A)
    val SendDisabledIcon = Color(0xFF8A9BAE)
}

@Composable
fun VLifeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = VLifeDarkColors,
        content = content,
    )
}
