package com.vlife.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vlife.app.data.Character
import com.vlife.app.data.GROUP_MODE_ADDRESSED
import com.vlife.app.data.GROUP_MODE_ORDER
import com.vlife.app.ui.components.CharacterAvatar

@Composable
fun GroupParticipantsScreen(
    character: Character,
    characters: List<Character>,
    participants: List<Character>,
    onBack: () -> Unit,
    onToggleParticipant: (Character) -> Unit,
    onMove: (Long, Int) -> Unit,
    onModeChange: (String) -> Unit,
) {
    val available = characters.filter { it.id != character.id && participants.none { p -> p.id == it.id } }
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
                Button(onClick = { }) { Text("По очереди") }
            } else {
                OutlinedButton(onClick = { onModeChange(GROUP_MODE_ORDER) }) { Text("По очереди") }
            }
            if (character.groupMode == GROUP_MODE_ADDRESSED) {
                Button(onClick = { }) { Text("По имени") }
            } else {
                OutlinedButton(onClick = { onModeChange(GROUP_MODE_ADDRESSED) }) { Text("По имени") }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text("Основной персонаж: ${character.name}", style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(8.dp))
        Text("Участники (в порядке ответа)", style = MaterialTheme.typography.titleMedium)
        LazyColumn(modifier = Modifier.weight(1f)) {
            items(participants, key = { it.id }) { participant ->
                Surface(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Row(modifier = Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        CharacterAvatar(emoji = participant.avatar, seed = participant.id, size = 36.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(participant.name, modifier = Modifier.weight(1f))
                        OutlinedButton(onClick = { onMove(participant.id, -1) }, modifier = Modifier.padding(horizontal = 2.dp)) { Text("↑") }
                        OutlinedButton(onClick = { onMove(participant.id, 1) }, modifier = Modifier.padding(horizontal = 2.dp)) { Text("↓") }
                        OutlinedButton(onClick = { onToggleParticipant(participant) }) { Text("Убрать") }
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
```<|end|><|start|>startup<|channel|>analysis<|message|>Now VLifeApp wiring. Add import, route, ChatScreen new params, participants screen route. Let's edit.<|end|><|start|>start to=str_replace<|channel|>analysis <|constrain|>xml<|message|><rfl:parameter name="path">
app/src/main/java/com/vlife/app/ui/VLifeApp.kt