package com.vlife.app.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.vlife.app.data.AiProvider
import com.vlife.app.data.HistoryBackup
import com.vlife.app.data.TokenUsage
import com.vlife.app.ui.KeyCheckResult
import com.vlife.app.ui.components.ModelPickerDialog
import kotlin.math.roundToInt

private const val GIGACHAT_CABINET_URL = "https://developers.sber.ru/docs/ru/gigachat/quickstart/ind-create-project"

/** Шаблоны Base URL основных OpenAI-совместимых провайдеров. */
private data class BaseUrlTemplate(val label: String, val url: String)

private val BASE_URL_TEMPLATES = listOf(
    BaseUrlTemplate("OpenAI", "https://api.openai.com/v1"),
    BaseUrlTemplate("OpenRouter", "https://openrouter.ai/api/v1"),
    BaseUrlTemplate("Mistral", "https://api.mistral.ai/v1"),
    BaseUrlTemplate("DeepSeek", "https://api.deepseek.com/v1"),
    BaseUrlTemplate("Groq", "https://api.groq.com/openai/v1"),
    BaseUrlTemplate("Ollama (локально)", "http://localhost:11434/v1"),
)

/** Состояние проверки ключа API в поле настроек. */
private enum class KeyStatus { IDLE, CHECKING, VALID, INVALID, NO_CONNECTION }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    hasApiKey: Boolean,
    provider: AiProvider,
    hasAltApiKey: Boolean,
    altBaseUrl: String,
    altModel: String,
    altModels: List<String>,
    altModelsLoading: Boolean,
    altModelsError: String?,
    selectedModel: String?,
    availableModels: List<String>,
    modelsLoading: Boolean,
    modelsError: String?,
    maxTokens: Int,
    summaryStep: Int,
    lastUsage: TokenUsage?,
    onBack: () -> Unit,
    onSaveKey: (String, (KeyCheckResult) -> Unit) -> Unit,
    onClearKey: () -> Unit,
    onToggleAlternative: (Boolean) -> Unit,
    onSaveAltKey: (String, (KeyCheckResult) -> Unit) -> Unit,
    onClearAltKey: () -> Unit,
    onSaveAltBaseUrl: (String) -> Unit,
    onSaveAltModel: (String) -> Unit,
    onRefreshAltModels: () -> Unit,
    onSelectModel: (String?) -> Unit,
    onRefreshModels: () -> Unit,
    onMaxTokensChange: (Int) -> Unit,
    onSummaryStepChange: (Int) -> Unit,
    onSaveHistory: ((Boolean, String) -> Unit) -> Unit,
    onLoadHistory: ((Boolean, String) -> Unit) -> Unit,
) {
    var key by rememberSaveable { mutableStateOf("") }
    var visible by rememberSaveable { mutableStateOf(false) }
    var keyStatus by rememberSaveable { mutableStateOf(KeyStatus.IDLE) }
    var keyMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var showModelPicker by rememberSaveable { mutableStateOf(false) }
    var altKey by rememberSaveable { mutableStateOf("") }
    var altVisible by rememberSaveable { mutableStateOf(false) }
    var altKeyStatus by rememberSaveable { mutableStateOf(KeyStatus.IDLE) }
    var altKeyMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var altBaseUrlDraft by remember(altBaseUrl) { mutableStateOf(altBaseUrl) }
    var altModelDraft by remember(altModel) { mutableStateOf(altModel) }
    var showAltModelPicker by rememberSaveable { mutableStateOf(false) }
    var showClearAltKeyConfirm by remember { mutableStateOf(false) }
    var maxTokensDraft by remember(maxTokens) { mutableFloatStateOf(maxTokens.toFloat()) }
    var summaryStepDraft by remember(summaryStep) { mutableFloatStateOf(summaryStep.toFloat()) }
    var historyBusy by remember { mutableStateOf(false) }
    var showLoadConfirm by remember { mutableStateOf(false) }
    var showClearKeyConfirm by remember { mutableStateOf(false) }
    var pendingStorageAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    val uriHandler = LocalUriHandler.current
    val focusManager = LocalFocusManager.current
    val context = LocalContext.current

    val storagePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val action = pendingStorageAction
        pendingStorageAction = null
        if (granted && action != null) {
            action()
        } else if (!granted) {
            Toast.makeText(
                context,
                "Без доступа к памяти историю не сохранить и не загрузить.",
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    val runWithHistoryAccess: (() -> Unit) -> Unit = { action ->
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }
        if (granted) {
            action()
        } else {
            pendingStorageAction = action
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:${context.packageName}"),
                        ),
                    )
                } catch (_: Exception) {
                    context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                }
                Toast.makeText(
                    context,
                    "Разрешите vLife доступ ко всем файлам, затем вернитесь в приложение.",
                    Toast.LENGTH_LONG,
                ).show()
            } else {
                storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && pendingStorageAction != null) {
                val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Environment.isExternalStorageManager()
                } else {
                    context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                        PackageManager.PERMISSION_GRANTED
                }
                if (granted) {
                    val action = pendingStorageAction
                    pendingStorageAction = null
                    action?.invoke()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val doSaveHistory: () -> Unit = {
        if (!historyBusy) {
            historyBusy = true
            onSaveHistory { _, message ->
                historyBusy = false
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
        }
    }

    val doLoadHistory: () -> Unit = {
        if (!historyBusy) {
            historyBusy = true
            onLoadHistory { _, message ->
                historyBusy = false
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
        }
    }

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

    val submitAltKey: () -> Unit = {
        if (altKeyStatus != KeyStatus.CHECKING) {
            focusManager.clearFocus()
            altKeyStatus = KeyStatus.CHECKING
            altKeyMessage = null
            onSaveAltKey(altKey) { result ->
                when (result) {
                    is KeyCheckResult.Valid -> {
                        altKey = ""
                        altVisible = false
                        altKeyStatus = KeyStatus.VALID
                        altKeyMessage = null
                    }
                    is KeyCheckResult.Invalid -> {
                        altKeyStatus = KeyStatus.INVALID
                        altKeyMessage = result.message
                    }
                    is KeyCheckResult.NetworkError -> {
                        altKeyStatus = KeyStatus.NO_CONNECTION
                        altKeyMessage = result.message
                    }
                }
            }
        }
    }

    if (showLoadConfirm) {
        AlertDialog(
            onDismissRequest = { showLoadConfirm = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Загрузить историю?") },
            text = {
                Text(
                    "История из файла ${HistoryBackup.backupFile().absolutePath} будет добавлена. " +
                        "Персонажи с тем же именем и автором заменят текущие чаты и память.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showLoadConfirm = false
                        runWithHistoryAccess(doLoadHistory)
                    },
                ) {
                    Text("Загрузить")
                }
            },
            dismissButton = {
                TextButton(onClick = { showLoadConfirm = false }) { Text("Отмена") }
            },
        )
    }

    if (showClearKeyConfirm) {
        AlertDialog(
            onDismissRequest = { showClearKeyConfirm = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Удалить ключ API?") },
            text = { Text("Ключ будет удалён с устройства. История чатов и персонажи останутся.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearKeyConfirm = false
                        onClearKey()
                        keyStatus = KeyStatus.IDLE
                        keyMessage = null
                        Toast.makeText(context, "Ключ API удалён", Toast.LENGTH_SHORT).show()
                    },
                ) {
                    Text("Удалить")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearKeyConfirm = false }) { Text("Отмена") }
            },
        )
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

    if (showAltModelPicker) {
        ModelPickerDialog(
            availableModels = altModels,
            selectedModel = altModel,
            loading = altModelsLoading,
            error = altModelsError,
            allowAuto = false,
            onSelect = { model ->
                if (model != null) {
                    altModelDraft = model
                    onSaveAltModel(model)
                }
                showAltModelPicker = false
            },
            onRefresh = onRefreshAltModels,
            onDismiss = { showAltModelPicker = false },
        )
    }

    if (showClearAltKeyConfirm) {
        AlertDialog(
            onDismissRequest = { showClearAltKeyConfirm = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Удалить ключ альтернативного провайдера?") },
            text = { Text("Ключ будет удалён с устройства. Адрес и модель останутся.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearAltKeyConfirm = false
                        onClearAltKey()
                        altKeyStatus = KeyStatus.IDLE
                        altKeyMessage = null
                        Toast.makeText(context, "Ключ альтернативного провайдера удалён", Toast.LENGTH_SHORT).show()
                    },
                ) {
                    Text("Удалить")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearAltKeyConfirm = false }) { Text("Отмена") }
            },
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

            if (hasApiKey) {
                OutlinedButton(
                    onClick = { showClearKeyConfirm = true },
                    enabled = keyStatus != KeyStatus.CHECKING,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(50),
                ) {
                    Text("Удалить ключ")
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
                text = "Альтернативная модель (API)",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp),
            )

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Использовать альтернативную модель",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = if (provider == AiProvider.ALTERNATIVE) {
                                    "Сейчас все чаты отвечают через альтернативный API"
                                } else {
                                    "Сейчас все чаты отвечают через GigaChat"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (provider == AiProvider.ALTERNATIVE) {
                                    MaterialTheme.colorScheme.secondary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Switch(
                            checked = provider == AiProvider.ALTERNATIVE,
                            onCheckedChange = { checked ->
                                onToggleAlternative(checked)
                                if (checked && altBaseUrl.isNotBlank() && altModels.isEmpty()) {
                                    onRefreshAltModels()
                                }
                            },
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "OpenAI-совместимый сервер: OpenAI, OpenRouter, Mistral, DeepSeek, Groq, Ollama и другие. " +
                            "Переключатель действует на все чаты; выбрать провайдера можно только здесь, в настройках. " +
                            "Ниже заполните Base URL, ключ и модель — вручную или по шаблону.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            OutlinedTextField(
                value = altBaseUrlDraft,
                onValueChange = {
                    altBaseUrlDraft = it
                    onSaveAltBaseUrl(it)
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Base URL") },
                placeholder = { Text("https://api.openai.com/v1") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Next,
                ),
                supportingText = {
                    Text("Приложение обращается к <Base URL>/chat/completions и <Base URL>/models.")
                },
                shape = RoundedCornerShape(16.dp),
            )

            Text(
                text = "Шаблоны Base URL — нажмите, чтобы подставить адрес:",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                BASE_URL_TEMPLATES.forEach { template ->
                    TextButton(
                        onClick = {
                            altBaseUrlDraft = template.url
                            onSaveAltBaseUrl(template.url)
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(template.label)
                    }
                }
            }
            Text(
                text = "Локальный сервер Ollama на телефоне: впишите адрес компьютера в сети, например http://192.168.1.10:11434/v1.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .background(
                            color = if (hasAltApiKey) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outline,
                            shape = CircleShape,
                        )
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (hasAltApiKey) {
                        "Ключ альтернативного провайдера сохранён на устройстве"
                    } else {
                        "Ключ альтернативного провайдера пока не сохранён"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (hasAltApiKey) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            OutlinedTextField(
                value = altKey,
                onValueChange = {
                    altKey = it
                    if (altKeyStatus != KeyStatus.IDLE) {
                        altKeyStatus = KeyStatus.IDLE
                        altKeyMessage = null
                    }
                },
                enabled = altKeyStatus != KeyStatus.CHECKING,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Ключ API провайдера") },
                placeholder = {
                    Text(
                        if (hasAltApiKey) {
                            "Ключ сохранён. Введите новый, чтобы заменить"
                        } else {
                            "Вставьте ключ API (для Ollama можно оставить пустым)"
                        }
                    )
                },
                singleLine = true,
                isError = altKeyStatus == KeyStatus.INVALID || altKeyStatus == KeyStatus.NO_CONNECTION,
                visualTransformation = if (altVisible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { submitAltKey() }),
                trailingIcon = {
                    TextButton(onClick = { altVisible = !altVisible }) {
                        Text(if (altVisible) "Скрыть" else "Показать")
                    }
                },
                supportingText = {
                    val status = altKeyStatus
                    val text = when (status) {
                        KeyStatus.CHECKING -> "Проверяем…"
                        KeyStatus.VALID -> "Проверка прошла, ключ и адрес сохранены."
                        KeyStatus.INVALID, KeyStatus.NO_CONNECTION -> altKeyMessage ?: "Ключ не подошёл."
                        KeyStatus.IDLE -> altKeyMessage ?: when {
                            hasAltApiKey -> "Хранится в зашифрованном виде. Введите новый ключ, только чтобы заменить старый."
                            else -> "Ключ проверяется запросом <Base URL>/models до сохранения и хранится в зашифрованном виде."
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
                onClick = { submitAltKey() },
                enabled = altKeyStatus != KeyStatus.CHECKING,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(50),
            ) {
                if (altKeyStatus == KeyStatus.CHECKING) {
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

            if (hasAltApiKey) {
                OutlinedButton(
                    onClick = { showClearAltKeyConfirm = true },
                    enabled = altKeyStatus != KeyStatus.CHECKING,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(50),
                ) {
                    Text("Удалить ключ провайдера")
                }
            }

            Text(
                text = "Модель альтернативного провайдера",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp),
            )
            OutlinedTextField(
                value = altModelDraft,
                onValueChange = {
                    altModelDraft = it
                    onSaveAltModel(it)
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Модель") },
                placeholder = { Text("Например: gpt-4o-mini, mistral-small-latest, llama3.1") },
                singleLine = true,
                supportingText = {
                    Text("Введите имя модели вручную или загрузите список с сервера.")
                },
                shape = RoundedCornerShape(16.dp),
            )
            OutlinedButton(
                onClick = {
                    onRefreshAltModels()
                    showAltModelPicker = true
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(50),
            ) {
                Text("Загрузить список моделей")
            }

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
                text = "Память диалога",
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
                            text = "Шаг автосводки",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${summaryStepDraft.roundToInt()}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Slider(
                        value = summaryStepDraft,
                        onValueChange = { value ->
                            summaryStepDraft = ((value / 10f).roundToInt() * 10).toFloat()
                                .coerceIn(10f, 60f)
                        },
                        onValueChangeFinished = { onSummaryStepChange(summaryStepDraft.roundToInt()) },
                        valueRange = 10f..60f,
                        steps = 4,
                    )
                    Text(
                        text = "Через сколько новых старых сообщений обновлять сводку памяти. Меньше — точнее память, больше — реже запросы.",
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

            Spacer(Modifier.height(4.dp))
            Text(
                text = "История чатов",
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
                        text = "Сохранение на телефон",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Вся история чатов, персонажи, память и Lorebook сохраняются в файл " +
                            "${HistoryBackup.backupFile().absolutePath}. " +
                            "После переустановки загрузите её оттуда. Фото не копируются в файл: " +
                            "для сообщений сохраняется только ссылка на файл изображения на устройстве. " +
                            "Аватары-фото в файл не входят. Файл не зашифрован — храните его в надёжном месте.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { runWithHistoryAccess(doSaveHistory) },
                            enabled = !historyBusy,
                            shape = RoundedCornerShape(50),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(if (historyBusy) "Подождите…" else "Сохранить")
                        }
                        OutlinedButton(
                            onClick = { runWithHistoryAccess { showLoadConfirm = true } },
                            enabled = !historyBusy,
                            shape = RoundedCornerShape(50),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Загрузить")
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
        }
    }
}
