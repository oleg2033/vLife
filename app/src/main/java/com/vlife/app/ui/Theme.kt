package com.vlife.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val VLifeDarkColors = darkColorScheme(
    primary = Color(0xFF4C7DFF),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF1E3A8A),
    onPrimaryContainer = Color(0xFFDCE6FF),
    secondary = Color(0xFF7FE3C4),
    onSecondary = Color(0xFF00382F),
    secondaryContainer = Color(0xFF1D4B44),
    onSecondaryContainer = Color(0xFFC7F7EE),
    tertiary = Color(0xFFFFC48A),
    onTertiary = Color(0xFF472A00),
    background = Color(0xFF0B0B0D),
    onBackground = Color(0xFFF1F1F3),
    surface = Color(0xFF121214),
    onSurface = Color(0xFFF1F1F3),
    surfaceVariant = Color(0xFF1C1C20),
    onSurfaceVariant = Color(0xFFA0A0A8),
    outline = Color(0xFF3A3A40),
    outlineVariant = Color(0xFF2A2A2F),
    error = Color(0xFFFF8A80),
    onError = Color(0xFF3B0907),
    errorContainer = Color(0xFF4A1512),
    onErrorContainer = Color(0xFFFFDAD6),
    surfaceContainer = Color(0xFF161618),
    surfaceContainerHigh = Color(0xFF1B1B1F),
    surfaceContainerHighest = Color(0xFF242429),
)

/** Цвета чата, которых нет в стандартной схеме Material. */
object VLifePalette {
    val BubbleUser = Color(0xFF2B2B31)
    val BubbleAi = Color(0xFF1A1A1E)
    val InputField = Color(0xFF1C1C20)
    val SendEnabled = Color(0xFFFFFFFF)
    val SendEnabledIcon = Color(0xFF000000)
    val SendDisabled = Color(0xFF3A3A40)
    val SendDisabledIcon = Color(0xFF8A8A92)
}

@Composable
fun VLifeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = VLifeDarkColors,
        content = content,
    )
}
