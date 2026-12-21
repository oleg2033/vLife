package com.vlife.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val VLifeDarkColors = darkColorScheme(
    primary = Color(0xFFB9A6FF),
    onPrimary = Color(0xFF24134D),
    primaryContainer = Color(0xFF5B3FD1),
    onPrimaryContainer = Color(0xFFFFFFFF),
    secondary = Color(0xFF7DE2D1),
    onSecondary = Color(0xFF00382F),
    secondaryContainer = Color(0xFF1D4B44),
    onSecondaryContainer = Color(0xFFC7F7EE),
    tertiary = Color(0xFFFFC48A),
    onTertiary = Color(0xFF472A00),
    background = Color(0xFF0E1016),
    onBackground = Color(0xFFE8E8F0),
    surface = Color(0xFF12151D),
    onSurface = Color(0xFFE8E8F0),
    surfaceVariant = Color(0xFF222637),
    onSurfaceVariant = Color(0xFFB8BCCF),
    outline = Color(0xFF5A607A),
    outlineVariant = Color(0xFF363B50),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF5C1A1A),
    onErrorContainer = Color(0xFFFFDAD6),
    surfaceContainer = Color(0xFF171A24),
    surfaceContainerHigh = Color(0xFF1D212D),
    surfaceContainerHighest = Color(0xFF252A39),
)

@Composable
fun VLifeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = VLifeDarkColors,
        content = content,
    )
}
