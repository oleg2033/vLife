package com.vlife.app.ui.screens

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vlife.app.data.Character
import com.vlife.app.data.GROUP_MODE_ADDRESSED
import com.vlife.app.data.GROUP_MODE_ORDER
import com.vlife.app.ui.components.CharacterAvatar
import kotlin.math.roundToInt

@Composable
fun GroupParticipantsScreen(
    character: Character,
    characters: List<Character>,
    participants: List<Character>,
    participantNotes: Map<Long, String> = emptyMap(),
    participantsPaused: Set<Long> = emptySet(),
    onBack: () -> Unit,
    onToggleParticipant: (Character) -> Unit,
    onMove: (Long, Int) -> Unit,
    onMoveTo: (Long, Int) -> Unit = { _, _ -> },
    onToggleQueue: (Long, Boolean) -> Unit = { _, _ -> },
    onSaveNote: (Long, String) -> Unit = { _, _ -> },
    onRoundLimitChange: (Int) -> Unit = {},
    onModeChange: (String) -> Unit,
) {
    val available = characters.filter { it.id != character.id && participants.none { p -> p.id == it.id } }
    var noteTarget by remember { mutableStateOf<Character?>(null) }
    var noteText by remember { mutableStateOf("") }
    val density = LocalDensity.current
    val rowHeightPx = with(density) { 92.dp.toPx() }
    var draggingId by remember { mutableStateOf<Long?>(null) }
    var dragOffset by remember { mutableStateOf(0f) }
    val currentParticipants by rememberUpdatedState(participants)

    if (noteTarget != null) {
        val target = noteTarget
        AlertDialog(
            onDismissRequest = { noteTarget = null },
            title = { Text("Заметка: ${target?.name.orEmpty()}") },
            text = {
                Column {
                    Text(
                        "Короткая личная заметка. Она уходит только в ответы этого участника.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = noteText,
                        onValueChange = { noteText = it.take(600) },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3,
                        maxLines = 6,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    target?.let { onSaveNote(it.id, noteText) }
                    noteTarget = null
                }) { Text("Сохранить") }
            },
            dismissButton = {
                TextButton(onClick = { noteTarget = null }) { Text("Отмена") }
            },
        )
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Участники чата", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = onBack) { Text("Назад") }
        }
        Spacer(Modifier.height(12.dp))
        Text("Режим ответов", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (character.groupMode == GROUP_MODE_ORDER) {
                Button(onClick = { }) { Text("✓ По очереди") }
            } else {
                OutlinedButton(onClick = { onModeChange(GROUP_MODE_ORDER) }) { Text("По очереди") }
            }
            if (character.groupMode == GROUP_MODE_ADDRESSED) {
                Button(onClick = { }) { Text("✓ По имени") }
            } else {
                OutlinedButton(onClick = { onModeChange(GROUP_MODE_ADDRESSED) }) { Text("По имени") }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text("Ответов за ход", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                val current = character.groupRoundLimit
                val next = when {
                    current <= 0 -> 0
                    current <= 2 -> 0
                    else -> current - 1
                }
                onRoundLimitChange(next)
            }) { Text("−") }
            Text(
                text = if (character.groupRoundLimit <= 0) "Все участники" else "${character.groupRoundLimit} из ${participants.size + 1}",
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedButton(onClick = {
                val current = character.groupRoundLimit
                val max = participants.size + 1
                val next = when {
                    current <= 0 -> 2.coerceAtMost(max.coerceAtLeast(1))
                    else -> (current + 1).coerceAtMost(max.coerceAtLeast(1))
                }
                onRoundLimitChange(next)
            }) { Text("+") }
        }
        Spacer(Modifier.height(8.dp))
        Text("Основной персонаж: ${character.name}", style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(8.dp))
        Text("Участники (в порядке ответа). Тяните за ☰, чтобы переставить.", style = MaterialTheme.typography.titleMedium)
        LazyColumn(modifier = Modifier.weight(1f)) {
            items(participants, key = { it.id }) { participant ->
                val isPaused = participant.id in participantsPaused
                val isDragging = draggingId == participant.id
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .then(
                            if (isDragging) Modifier.padding(top = 6.dp) else Modifier,
                        ),
                    tonalElevation = if (isDragging) 6.dp else 0.dp,
                ) {
                    Column(modifier = Modifier.padding(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "☰",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier
                                    .padding(end = 6.dp)
                                    .pointerInput(participant.id) {
                                        detectDragGestures(
                                            onDragStart = {
                                                draggingId = participant.id
                                                dragOffset = 0f
                                            },
                                            onDragEnd = {
                                                draggingId = null
                                                dragOffset = 0f
                                            },
                                            onDragCancel = {
                                                draggingId = null
                                                dragOffset = 0f
                                            },
                                            onDrag = { change, dragAmount ->
                                                change.consume()
                                                val list = currentParticipants
                                                val index = list.indexOfFirst { it.id == participant.id }
                                                if (index >= 0) {
                                                    dragOffset += dragAmount.y
                                                    var target = index + (dragOffset / rowHeightPx).roundToInt()
                                                    target = target.coerceIn(0, list.lastIndex)
                                                    if (target != index) {
                                                        onMoveTo(participant.id, target)
                                                        dragOffset = 0f
                                                    }
                                                }
                                            },
                                        )
                                    },
                            )
                            CharacterAvatar(emoji = participant.avatar, seed = participant.id, size = 36.dp)
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(participant.name)
                                if (isPaused) {
                                    Text(
                                        "на паузе",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            OutlinedButton(onClick = { onMove(participant.id, -1) }, modifier = Modifier.padding(horizontal = 2.dp)) { Text("↑") }
                            OutlinedButton(onClick = { onMove(participant.id, 1) }, modifier = Modifier.padding(horizontal = 2.dp)) { Text("↓") }
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(top = 4.dp),
                        ) {
                            OutlinedButton(onClick = { onToggleQueue(participant.id, isPaused) }) {
                                Text(if (isPaused) "В очередь" else "Пауза")
                            }
                            OutlinedButton(onClick = {
                                noteText = participantNotes[participant.id].orEmpty()
                                noteTarget = participant
                            }) { Text("Заметка") }
                            OutlinedButton(onClick = { onToggleParticipant(participant) }) { Text("Убрать") }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
            item { Text("Добавить персонажа", style = MaterialTheme.typography.titleMedium) }
            items(available, key = { it.id }) { candidate ->
                Surface(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Row(modifier = Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        CharacterAvatar(emoji = candidate.avatar, seed = candidate.id, size = 36.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(candidate.name, modifier = Modifier.weight(1f))
                        Button(onClick = { onToggleParticipant(candidate) }) { Text("Добавить") }
                    }
                }
            }
        }
    }
}
