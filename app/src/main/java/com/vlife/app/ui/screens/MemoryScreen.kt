package com.vlife.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vlife.app.data.ACTIVE_HISTORY_MESSAGES
import com.vlife.app.data.Character
import com.vlife.app.data.MEMORY_FACTS_STEP
import com.vlife.app.data.MEMORY_SUMMARY_STEP
import com.vlife.app.ui.components.CharacterAvatar

/**
 * Экран памяти о диалоге: сводка старых событий, которую модель получает
 * вместе с последними сообщениями. Сводку можно править вручную и обновлять по кнопке.
 */
@Composable
fun MemoryScreen(
    character: Character,
    summaryStep: Int = MEMORY_SUMMARY_STEP,
    onBack: () -> Unit,
    onSaveMemory: (String, (Boolean) -> Unit) -> Unit,
    onRefreshSummary: ((Boolean, String?) -> Unit) -> Unit,
) {
    var text by rememberSaveable(character.id, character.memory) { mutableStateOf(character.memory) }
    var saving by rememberSaveable { mutableStateOf(false) }
    var refreshing by rememberSaveable { mutableStateOf(false) }
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    var messageIsError by rememberSaveable { mutableStateOf(false) }

    val busy = saving || refreshing
    val total = character.messageCount
    val covered = character.memoryCovered.coerceAtMost(total)
    val oldCount = (total - ACTIVE_HISTORY_MESSAGES).coerceAtLeast(0)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .imePadding(),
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
            Text(
                text = "Память о диалоге",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CharacterAvatar(emoji = character.avatar, seed = character.id, size = 46.dp)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = character.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Память о прошлых событиях чата",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "В каждый запрос к Гигачат уходят только последние $ACTIVE_HISTORY_MESSAGES " +
                            "сообщений. Всё, что было раньше, персонаж помнит по этой сводке — она " +
                            "добавляется к его инструкции.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = when {
                            total == 0 -> "В чате пока нет сообщений."
                            oldCount == 0 -> "В чате $total сообщений: пока все помещаются в последние " +
                                "$ACTIVE_HISTORY_MESSAGES, сводка не нужна."
                            covered > 0 -> "Сводка учитывает $covered из $oldCount старых сообщений " +
                                "(всего в чате $total)."
                            else -> "Старых сообщений: $oldCount из $total. Сводка пока не составлена."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it
                    message = null
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Сводка") },
                placeholder = {
                    Text(
                        "Например: Санька теперь под опекой Олега. Ездили на озеро. " +
                            "Был разговор про отца.",
                    )
                },
                minLines = 8,
                enabled = !busy,
                shape = RoundedCornerShape(16.dp),
                supportingText = {
                    Text("Можно дописать важные факты своими словами.")
                },
            )

            Button(
                onClick = {
                    if (busy) return@Button
                    saving = true
                    message = null
                    onSaveMemory(text) { ok ->
                        saving = false
                        messageIsError = !ok
                        message = if (ok) {
                            "Память сохранена."
                        } else {
                            "Не удалось сохранить память. Повторите попытку."
                        }
                    }
                },
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(50),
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

            OutlinedButton(
                onClick = {
                    if (busy) return@OutlinedButton
                    refreshing = true
                    message = null
                    onRefreshSummary { ok, error ->
                        refreshing = false
                        messageIsError = !ok
                        message = when {
                            ok -> "Сводка обновлена."
                            error != null -> error
                            else -> "Не удалось обновить сводку. Повторите попытку."
                        }
                    }
                },
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(50),
            ) {
                if (refreshing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text("Обновляю сводку…")
                } else {
                    Text("Обновить сводку")
                }
            }

            if (message != null) {
                Text(
                    text = message.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (messageIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }

            Text(
                text = "Сводка обновляется сама, когда за пределами последних " +
                    "$ACTIVE_HISTORY_MESSAGES сообщений накапливается $summaryStep новых. " +
                    "А раз в $MEMORY_FACTS_STEP новых сообщений модель отдельным коротким запросом " +
                    "выписывает в память новые факты из переписки. " +
                    "Ручные правки при этом сохраняются и учитываются при следующем обновлении.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )

            Spacer(Modifier.height(8.dp))
        }
    }
}
