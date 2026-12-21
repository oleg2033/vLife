package com.vlife.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val AvatarPalettes = listOf(
    listOf(Color(0xFF5B3FD1), Color(0xFFB06BF5)),
    listOf(Color(0xFF1E7F9C), Color(0xFF3FC1C9)),
    listOf(Color(0xFFB05A2A), Color(0xFFF2A65A)),
    listOf(Color(0xFF2E7D5B), Color(0xFF73D8A2)),
    listOf(Color(0xFF8A3D66), Color(0xFFE07AA5)),
    listOf(Color(0xFF3A5CC4), Color(0xFF7FA8FF)),
)

/**
 * Аватар персонажа: эмодзи на цветном круге с градиентом.
 */
@Composable
fun CharacterAvatar(
    emoji: String,
    seed: Long,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val palette = AvatarPalettes[((seed % AvatarPalettes.size).toInt() + AvatarPalettes.size) % AvatarPalettes.size]
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(Brush.linearGradient(palette)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = emoji.ifBlank { "✨" },
            fontSize = (size.value * 0.46f).sp,
            maxLines = 1,
            color = Color.White,
        )
    }
}
