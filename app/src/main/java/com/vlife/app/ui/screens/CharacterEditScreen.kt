package com.vlife.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vlife.app.data.Character
import com.vlife.app.ui.components.CharacterAvatar

private val EmojiChoices = listOf("✨", "🧙", "🕵️", "🐱", "🤖", "🦊", "🚀", "📚", "🎭", "🧚", "🐉", "🌙")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CharacterEditScreen(
    character: Character?,
    onBack: () -> Unit,
    onSave: (name: String, description: String, greeting: String, avatar: String, onResult: (Boolean) -> Unit) -> Unit,
    onDelete: (onResult: (Boolean) -> Unit) -> Unit,
) {
    var name by rememberSaveable(character?.id) { mutableStateOf(character?.name.orEmpty()) }
    var description by rememberSaveable(character?.id) { mutableStateOf(character?.description.orEmpty()) }
    var greeting by rememberSaveable(character?.id) { mutableStateOf(character?.greeting.orEmpty()) }
    var avatar by rememberSaveable(character?.id) { mutableStateOf(character?.avatar ?: "✨") }

    var nameError by rememberSaveable(character?.id) { mutableStateOf(false) }
    var descriptionError by rememberSaveable(character?.id) { mutableStateOf(false) }
    var greetingError by rememberSaveable(character?.id) { mutableStateOf(false) }
    var formError by rememberSaveable(character?.id) { mutableStateOf<String?>(null) }
    var saving by rememberSaveable(character?.id) { mutableStateOf(false) }
    var showDeleteDialog by rememberSaveable(character?.id) { mutableStateOf(false) }

    val isEditing = character != null

    if (showDeleteDialog && character != null) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Удалить персонажа?") },
            text = {
                Text(
                    "Персонаж «${character.name}» и вся история диалога с ним будут удалены с устройства. " +
                        "Восстановить их не получится."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        onDelete { deleted ->
                            if (!deleted) {
                                formError = "Не удалось удалить персонажа. Повторите попытку."
                            }
                        }
                    },
                ) {
                    Text("Удалить", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text("Отмена")
                }
            },
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Назад",
                        )
                    }
                },
                title = {
                    Text(
                        text = if (isEditing) "Изменить персонажа" else "Новый персонаж",
                        maxLines = 1,
                    )
                },
                actions = {
                    if (character != null) {
                        IconButton(onClick = { showDeleteDialog = true }) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Удалить персонажа",
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CharacterAvatar(
                    emoji = avatar,
                    seed = character?.id ?: 0L,
                    size = 64.dp,
                )
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(
                        text = "Аватар",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "Выберите эмодзи для персонажа",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(EmojiChoices) { emoji ->
                    EmojiOption(
                        emoji = emoji,
                        selected = emoji == avatar,
                        onClick = { avatar = emoji },
                    )
                }
            }

            OutlinedTextField(
                value = name,
                onValueChange = {
                    name = it.take(40)
                    if (nameError && it.isNotBlank()) nameError = false
                    formError = null
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Имя") },
                placeholder = { Text("Например, Шерлок") },
                singleLine = true,
                isError = nameError,
                supportingText = if (nameError) {
                    { Text("Введите имя персонажа.") }
                } else {
                    null
                },
                shape = RoundedCornerShape(18.dp),
            )

            OutlinedTextField(
                value = description,
                onValueChange = {
                    description = it
                    if (descriptionError && it.isNotBlank()) descriptionError = false
                    formError = null
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Описание характера") },
                placeholder = { Text("Например: Ты — внимательный сыщик, говоришь кратко и любишь загадки…") },
                minLines = 4,
                maxLines = 8,
                isError = descriptionError,
                supportingText = {
                    Text(
                        if (descriptionError) {
                            "Опишите характер персонажа."
                        } else {
                            "Передаётся Гигачат как системная инструкция в каждом запросе."
                        }
                    )
                },
                shape = RoundedCornerShape(18.dp),
            )

            OutlinedTextField(
                value = greeting,
                onValueChange = {
                    greeting = it
                    if (greetingError && it.isNotBlank()) greetingError = false
                    formError = null
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Приветственное сообщение") },
                placeholder = { Text("Здравствуйте! Чем могу помочь?") },
                minLines = 3,
                maxLines = 6,
                isError = greetingError,
                supportingText = {
                    Text(
                        if (greetingError) {
                            "Введите приветственное сообщение."
                        } else {
                            "Появится в чате при создании персонажа."
                        }
                    )
                },
                shape = RoundedCornerShape(18.dp),
            )

            if (formError != null) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = formError.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }

            Button(
                onClick = {
                    val trimmedName = name.trim()
                    val trimmedDescription = description.trim()
                    val trimmedGreeting = greeting.trim()

                    nameError = trimmedName.isEmpty()
                    descriptionError = trimmedDescription.isEmpty()
                    greetingError = trimmedGreeting.isEmpty()
                    formError = null

                    if (!nameError && !descriptionError && !greetingError && !saving) {
                        saving = true
                        onSave(trimmedName, trimmedDescription, trimmedGreeting, avatar) { ok ->
                            saving = false
                            if (!ok) {
                                formError = "Не удалось сохранить персонажа. Повторите попытку."
                            }
                        }
                    }
                },
                enabled = !saving,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                shape = RoundedCornerShape(18.dp),
            ) {
                if (saving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                } else {
                    Text(
                        text = "Сохранить",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun EmojiOption(
    emoji: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier.size(54.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = emoji,
                fontSize = 24.sp,
                color = Color.White,
            )
        }
    }
}
