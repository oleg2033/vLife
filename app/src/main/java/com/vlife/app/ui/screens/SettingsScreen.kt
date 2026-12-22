package com.vlife.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vlife.app.data.TokenUsage
import com.vlife.app.ui.KeyCheckResult
import com.vlife.app.ui.components.ModelPickerDialog
import kotlin.math.roundToInt

private const val GIGACHAT_CABINET_URL = "https://developers.sber.ru/docs/ru/gigachat/quickstart/ind-create-project"

/** Состояние проверки ключа API в поле настроек. */
private enum class KeyStatus { IDLE, CHECKING, VALID, INVALID, NO_CONNECTION }

@Composable
fun SettingsScreen(
    hasApiKey: Boolean,
    selectedModel: String?,
    availableModels: List<String>,
    modelsLoading: Boolean,
    modelsError: String?,
    maxTokens: Int,
    lastUsage: TokenUsage?,
    onBack: () -> Unit,
    onSaveKey: (String, (KeyCheckResult) -> Unit) -> Unit,
    onSelectModel: (String?) -> Unit,
    onRefreshModels: () -> Unit,
    onMaxTokensChange: (Int) -> Unit,
) {
    var key by rememberSaveable { mutableStateOf("") }
    var visible by rememberSaveable { mutableStateOf(false) }
    var keyStatus by rememberSaveable { mutableStateOf(KeyStatus.IDLE) }
    var keyMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var showModelPicker by rememberSaveable { mutableStateOf(false) }
    var maxTokensDraft by remember(maxTokens) { mutableFloatStateOf(maxTokens.toFloat()) }

    val uriHandler = LocalUriHandler.current
    val focusManager = LocalFocusManager.current

    val submit: () -> Unit = {
        when {
            keyStatus == KeyStatus.CHECKING -> Unit
            key.isBlank() -> {
                keyStatus = KeyStatus.INVALID
                keyMessage = if (hasApiKey) {
                    "Введите новый ключ, чтобы заменить сохранённый."
                } else {
                    "Введите ключ API."
                }
            }
            else -> {
                focusManager.clearFocus()
                keyStatus = KeyStatus.CHECKING
                keyMessage = null
                onSaveKey(key) { result ->
                    when (result) {
                        is KeyCheckResult.Valid -> {
                            key = ""
                            visible = false
                            keyStatus = KeyStatus.VALID
                            keyMessage = null
                        }
                        is KeyCheckResult.Invalid -> {
                            keyStatus = KeyStatus.INVALID
                            keyMessage = result.message
                        }
                        is KeyCheckResult.NetworkError -> {
                            keyStatus = KeyStatus.NO_CONNECTION
                            keyMessage = result.message
                        }
                    }
                }
            }
        }
    }

    if (showModelPicker) {
        ModelPickerDialog(
            availableModels = availableModels,
            selectedModel = selectedModel,
            loading = modelsLoading,
            error = modelsError,
            onSelect = { model ->
                onSelectModel(model)
                showModelPicker = false
            },
            onRefresh = onRefreshModels,
            onDismiss = { showModelPicker = false },
        )
    }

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
                text = "Настройки",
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
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "Ключ API Гигачат",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Создайте проект GigaChat API в личном кабинете и скопируйте ключ авторизации. " +
                            "Приложение само получит по нему токен доступа и будет отправлять сообщения персонажам.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    TextButton(
                        onClick = {
                            runCatching { uriHandler.openUri(GIGACHAT_CABINET_URL) }
                        },
                        contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp),
                    ) {
                        Text("Как получить ключ")
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .background(
                            color = if (hasApiKey) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outline,
                            shape = CircleShape,
                        )
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (hasApiKey) "Ключ сохранён на устройстве" else "Ключ пока не сохранён",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (hasApiKey) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            OutlinedTextField(
                value = key,
                onValueChange = {
                    key = it
                    if (keyStatus != KeyStatus.IDLE) {
                        keyStatus = KeyStatus.IDLE
                        keyMessage = null
                    }
                },
                enabled = keyStatus != KeyStatus.CHECKING,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Ключ API") },
                placeholder = {
                    Text(
                        if (hasApiKey) {
                            "Ключ сохранён. Введите новый, чтобы заменить"
                        } else {
                            "Вставьте ключ авторизации"
                        }
                    )
                },
                singleLine = true,
                isError = keyStatus == KeyStatus.INVALID || keyStatus == KeyStatus.NO_CONNECTION,
                visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                trailingIcon = {
                    TextButton(onClick = { visible = !visible }) {
                        Text(if (visible) "Скрыть" else "Показать")
                    }
                },
                supportingText = {
                    val status = keyStatus
                    val text = when (status) {
                        KeyStatus.CHECKING -> "Проверяем…"
                        KeyStatus.VALID -> "Ключ действителен."
                        KeyStatus.INVALID, KeyStatus.NO_CONNECTION -> keyMessage ?: "Ключ не подошёл."
                        KeyStatus.IDLE -> keyMessage ?: when {
                            hasApiKey -> "Хранится в зашифрованном виде. Введите новый ключ, только чтобы заменить старый."
                            else -> "Ключ проверяется до сохранения и хранится в зашифрованном виде."
                        }
                    }
                    val color = when (status) {
                        KeyStatus.VALID -> MaterialTheme.colorScheme.secondary
                        KeyStatus.INVALID, KeyStatus.NO_CONNECTION -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Text(text = text, color = color)
                },
                shape = RoundedCornerShape(16.dp),
            )

            Button(
                onClick = { submit() },
                enabled = keyStatus != KeyStatus.CHECKING,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(50),
            ) {
                if (keyStatus == KeyStatus.CHECKING) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = LocalContentColor.current,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Проверяем…",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                } else {
                    Text(
                        text = "Проверить и сохранить",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Text(
                text = "Ключ передаётся только на сервер авторизации Гигачат. В коде приложения и в репозитории его нет.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )

            Spacer(Modifier.height(4.dp))
            Text(
                text = "Модель ответов Гигачат",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp),
            )
            Surface(
                onClick = {
                    onRefreshModels()
                    showModelPicker = true
                },
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Модель Гигачат",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = selectedModel ?: "Авто — GigaChat-2-Lite, если доступна",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(4.dp))
            Text(
                text = "Длина ответа",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp),
            )
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Максимум токенов в ответе",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${maxTokensDraft.roundToInt()}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Slider(
                        value = maxTokensDraft,
                        onValueChange = { value ->
                            maxTokensDraft = ((value / 100f).roundToInt() * 100).toFloat()
                                .coerceIn(200f, 1500f)
                        },
                        onValueChangeFinished = { onMaxTokensChange(maxTokensDraft.roundToInt()) },
                        valueRange = 200f..1500f,
                        steps = 12,
                    )
                    Text(
                        text = "Меньше — короче ответы и меньше расход токенов. Обычно хватает 500–800.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(4.dp))
            Text(
                text = "Расход токенов",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp),
            )
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Последний ответ",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (lastUsage == null) {
                            "Данных пока нет. Расход появится после первого ответа персонажа."
                        } else {
                            "Вход: ${lastUsage.promptTokens} · Ответ: ${lastUsage.completionTokens} \u00b7 Всего: ${lastUsage.totalTokens} токенов"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Гигачат возвращает число токенов вместе с каждым ответом. Оно также пишется в лог приложения.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
        }
    }
}
