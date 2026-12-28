package com.vlife.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vlife.app.data.Character
import com.vlife.app.data.PromptPreview
import com.vlife.app.data.ROLE_USER

@Composable
fun PromptPreviewScreen(
    character: Character,
    preview: PromptPreview?,
    onBack: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
            }
            Column {
                Text(
                    text = "Что уходит модели",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = character.name,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (preview == null) {
            Text(
                text = "Готовим запрос…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(18.dp),
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(key = "prompt_hint") {
                    Text(
                        text = "Так выглядит запрос к модели прямо сейчас: системная инструкция, примеры диалога, " +
                            "последние сообщения истории и конец запроса. История уходит не длиннее 20 сообщений " +
                            "и 12 000 знаков. Записи Lorebook показаны с причиной, по которой они активны.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                item(key = "lorebook_active") {
                    PromptSection(
                        title = "Lorebook сейчас (${preview.lorebook.size})",
                    ) {
                        if (preview.lorebook.isEmpty()) {
                            PromptBlock("Ни одна запись не активна.")
                        } else {
                            preview.lorebook.forEach { active ->
                                PromptBlock(
                                    "${active.entry.title} — ${active.reason}" +
                                        if (active.entry.placement == com.vlife.app.data.PLACEMENT_TAIL) " · в конце запроса" else "",
                                )
                            }
                        }
                    }
                }

                item(key = "system") {
                    PromptSection(title = "Системная инструкция") {
                        PromptBlock(preview.system)
                    }
                }

                if (preview.examples.isNotEmpty()) {
                    item(key = "examples") {
                        PromptSection(title = "Примеры диалога (${preview.examples.size})") {
                            preview.examples.forEach { message ->
                                PromptBlock(
                                    "${roleLabel(message.role)}: ${message.content}",
                                )
                            }
                        }
                    }
                }

                item(key = "history") {
                    PromptSection(title = "История (${preview.history.size})") {
                        if (preview.history.isEmpty()) {
                            PromptBlock("История пока пустая.")
                        } else {
                            preview.history.forEach { message ->
                                PromptBlock("${roleLabel(message.role)}: ${message.content}")
                            }
                        }
                    }
                }

                if (preview.tail.isNotBlank()) {
                    item(key = "tail") {
                        PromptSection(title = "В конце запроса") {
                            PromptBlock(preview.tail)
                        }
                    }
                }
            }
        }
    }
}

private fun roleLabel(role: String): String = if (role == ROLE_USER) "Пользователь" else "Персонаж"

@Composable
private fun PromptSection(
    title: String,
    content: @Composable () -> Unit,
) {
    Column {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(6.dp))
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                content()
            }
        }
    }
}

@Composable
private fun PromptBlock(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.92f),
    )
}
