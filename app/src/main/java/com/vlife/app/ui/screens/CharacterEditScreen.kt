package com.vlife.app.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vlife.app.R
import com.vlife.app.data.AvatarStore
import com.vlife.app.data.BUILT_IN_AUTHOR
import com.vlife.app.data.Character
import com.vlife.app.data.CharacterJson
import com.vlife.app.data.LorebookEntry
import com.vlife.app.data.LorebookEntryDraft
import com.vlife.app.ui.components.CharacterAvatar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val EmojiChoices = listOf(
    "✨", "🧙", "🕵️", "🐱", "🤖", "🦊", "🚀", "📚",
    "🎭", "🧚", "🐉", "🌙", "👦", "👧", "🧑", "🌸",
    "⚽", "🎸", "🐺", "🦋",
)

@Composable
fun CharacterEditScreen(
    character: Character?,
    lorebookCount: Int,
    lorebookEntries: List<LorebookEntry> = emptyList(),
    onBack: () -> Unit,
    onOpenLorebook: (() -> Unit)?,
    onSave: (
        name: String,
        slogan: String,
        description: String,
        greeting: String,
        avatar: String,
        author: String,
        examples: String,
        postHistory: String,
        userName: String,
        userPersona: String,
        altGreetings: List<String>,
        guestName: String,
        guestAliases: List<String>,
        guestDescription: String,
        importedLorebook: List<LorebookEntryDraft>?,
        onResult: (Boolean) -> Unit,
    ) -> Unit,
    onDelete: (onResult: (Boolean) -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var name by rememberSaveable(character?.id) { mutableStateOf(character?.name.orEmpty()) }
    var slogan by rememberSaveable(character?.id) { mutableStateOf(character?.slogan.orEmpty()) }
    var description by rememberSaveable(character?.id) { mutableStateOf(character?.description.orEmpty()) }
    var greeting by rememberSaveable(character?.id) { mutableStateOf(character?.greeting.orEmpty()) }
    var examples by rememberSaveable(character?.id) { mutableStateOf(character?.examples.orEmpty()) }
    var postHistory by rememberSaveable(character?.id) { mutableStateOf(character?.postHistory.orEmpty()) }
    var userName by rememberSaveable(character?.id) { mutableStateOf(character?.userName.orEmpty()) }
    var userPersona by rememberSaveable(character?.id) { mutableStateOf(character?.userPersona.orEmpty()) }
    var altGreetings by remember(character?.id) { mutableStateOf(character?.altGreetings.orEmpty()) }
    var guestName by rememberSaveable(character?.id) { mutableStateOf(character?.guestName.orEmpty()) }
    var guestAliasesText by rememberSaveable(character?.id) {
        mutableStateOf(character?.guestAliases?.joinToString(", ").orEmpty())
    }
    var guestDescription by rememberSaveable(character?.id) { mutableStateOf(character?.guestDescription.orEmpty()) }
    var avatar by rememberSaveable(character?.id) { mutableStateOf(character?.avatar ?: "✨") }
    var author by rememberSaveable(character?.id) {
        mutableStateOf(character?.author?.removePrefix("@") ?: BUILT_IN_AUTHOR)
    }

    var importedLorebook by remember(character?.id) { mutableStateOf<List<LorebookEntryDraft>?>(null) }
    var importedCount by remember(character?.id) { mutableStateOf(0) }
    var showEmojiPicker by rememberSaveable(character?.id) { mutableStateOf(false) }
    var saving by rememberSaveable(character?.id) { mutableStateOf(false) }
    var showDeleteDialog by rememberSaveable(character?.id) { mutableStateOf(false) }
    var formError by rememberSaveable(character?.id) { mutableStateOf<String?>(null) }
    var nameError by rememberSaveable(character?.id) { mutableStateOf(false) }
    var descriptionError by rememberSaveable(character?.id) { mutableStateOf(false) }
    var greetingError by rememberSaveable(character?.id) { mutableStateOf(false) }

    val isEditing = character != null

    val jsonPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val raw = runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                }
            }.getOrDefault("")
            if (raw.isBlank()) {
                Toast.makeText(context, "Не удалось прочитать файл", Toast.LENGTH_LONG).show()
                return@launch
            }
            CharacterJson.parseCharacter(raw)
                .onSuccess { imported ->
                    name = imported.name
                    slogan = imported.slogan
                    description = imported.description
                    greeting = imported.greeting
                    examples = imported.examples
                    postHistory = imported.postHistory
                    userName = imported.userName
                    userPersona = imported.userPersona
                    altGreetings = imported.altGreetings
                    guestName = imported.guestName
                    guestAliasesText = imported.guestAliases.joinToString(", ")
                    guestDescription = imported.guestDescription
                    avatar = imported.avatar
                    author = imported.author.removePrefix("@")
                    importedLorebook = imported.lorebook
                    importedCount = imported.lorebook.size
                    nameError = false
                    descriptionError = false
                    greetingError = false
                    formError = null
                    Toast.makeText(
                        context,
                        if (imported.lorebook.isEmpty()) {
                            "Персонаж загружен из JSON"
                        } else {
                            "Персонаж загружен. Записей Lorebook: ${imported.lorebook.size}"
                        },
                        Toast.LENGTH_LONG,
                    ).show()
                }
                .onFailure { error ->
                    Toast.makeText(
                        context,
                        error.message ?: "Не удалось разобрать JSON-файл",
                        Toast.LENGTH_LONG,
                    ).show()
                }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val current = character ?: return@rememberLauncherForActivityResult
        scope.launch {
            val ok = runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(CharacterJson.exportCharacter(current, lorebookEntries).toByteArray(Charsets.UTF_8))
                    } ?: error("Нет доступа к файлу")
                }
            }.isSuccess
            Toast.makeText(
                context,
                if (ok) "Персонаж сохранён в файл" else "Не удалось сохранить файл",
                Toast.LENGTH_LONG,
            ).show()
        }
    }
    val startExport: () -> Unit = {
        val current = character
        if (current != null) {
            val safeName = current.name.trim()
                .replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_")
                .take(40)
                .ifEmpty { "character" }
            exportLauncher.launch("character-$safeName.json")
        }
    }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val path = withContext(Dispatchers.IO) { AvatarStore.importFromUri(context, uri) }
            if (path != null) {
                avatar = path
                showEmojiPicker = false
            } else {
                Toast.makeText(
                    context,
                    "Не удалось загрузить фото. Попробуйте другое изображение.",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    val submit: () -> Unit = {
        val trimmedName = name.trim()
        val trimmedDescription = description.trim()
        val trimmedGreeting = greeting.trim()
        nameError = trimmedName.isEmpty()
        descriptionError = trimmedDescription.isEmpty()
        greetingError = trimmedGreeting.isEmpty()
        formError = null

        if (!nameError && !descriptionError && !greetingError && !saving) {
            saving = true
            onSave(
                trimmedName,
                slogan.trim(),
                trimmedDescription,
                trimmedGreeting,
                avatar,
                author.trim().trimStart('@').filterNot { it.isWhitespace() },
                examples.trim(),
                postHistory.trim(),
                userName.trim(),
                userPersona.trim(),
                altGreetings,
                guestName.trim(),
                guestAliasesText.split(',', ';', '\n')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinctBy { it.lowercase() },
                guestDescription.trim(),
                importedLorebook,
            ) { ok ->
                saving = false
                if (!ok) {
                    formError = if (isEditing) {
                        "Не удалось сохранить персонажа. Проверьте, что он ваш, и повторите попытку."
                    } else {
                        "Не удалось сохранить персонажа. Повторите попытку."
                    }
                }
            }
        }
    }

    if (showDeleteDialog && character != null) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Удалить персонажа?") },
            text = {
                Text(
                    "Персонаж «${character.name}», его Lorebook и вся история диалога будут удалены с устройства. " +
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

    Column(
        modifier = Modifier
            .fillMaxSize()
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
                text = if (isEditing) "Редактировать" else "Новый персонаж",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (isEditing) {
                IconButton(onClick = startExport) {
                    Icon(
                        Icons.Default.Share,
                        contentDescription = "Экспорт персонажа в JSON",
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            TextButton(onClick = { submit() }, enabled = !saving) {
                if (saving) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Text(
                        text = "Сохранить",
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(8.dp))
            Box(contentAlignment = Alignment.BottomCenter) {
                CharacterAvatar(
                    emoji = avatar,
                    seed = character?.id ?: 1L,
                    size = 112.dp,
                    shape = RoundedCornerShape(26.dp),
                )
                Surface(
                    onClick = { showEmojiPicker = !showEmojiPicker },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.onSurface,
                    contentColor = MaterialTheme.colorScheme.background,
                    modifier = Modifier
                        .padding(bottom = 0.dp)
                        .size(38.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Edit, contentDescription = "Выбрать аватар", modifier = Modifier.size(19.dp))
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    onClick = {
                        photoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_image),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(7.dp))
                        Text("Фото из галереи", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
                    }
                }
                Surface(
                    onClick = { showEmojiPicker = !showEmojiPicker },
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Эмодзи", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
                    }
                }
            }
            if (AvatarStore.isLocalPath(avatar)) {
                TextButton(onClick = { avatar = "✨" }) {
                    Text("Убрать фото", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            if (showEmojiPicker) {
                Spacer(Modifier.height(10.dp))
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(EmojiChoices) { emoji ->
                        EmojiOption(
                            emoji = emoji,
                            selected = emoji == avatar,
                            onClick = {
                                avatar = emoji
                                showEmojiPicker = false
                            },
                        )
                    }
                }
            }

            Spacer(Modifier.height(18.dp))

            LabeledField(
                label = "Имя персонажа",
                value = name,
                onValueChange = {
                    name = it.take(MAX_NAME)
                    if (nameError && it.isNotBlank()) nameError = false
                    formError = null
                },
                maxLength = MAX_NAME,
                placeholder = "Например, Санька",
                singleLine = true,
                isError = nameError,
                errorText = if (nameError) "Введите имя персонажа." else null,
            )

            LabeledField(
                label = "Слоган",
                value = slogan,
                onValueChange = { slogan = it.take(MAX_SLOGAN) },
                maxLength = MAX_SLOGAN,
                placeholder = "Короткое описание в одну строку",
                singleLine = true,
            )

            LabeledField(
                label = "Описание",
                value = description,
                onValueChange = {
                    description = it.take(MAX_DESCRIPTION)
                    if (descriptionError && it.isNotBlank()) descriptionError = false
                    formError = null
                },
                maxLength = MAX_DESCRIPTION,
                placeholder = "Характер, привычки, речь персонажа…",
                minLines = 5,
                isError = descriptionError,
                errorText = if (descriptionError) "Опишите характер персонажа." else null,
            )

            LabeledField(
                label = "Приветствие",
                value = greeting,
                onValueChange = {
                    greeting = it.take(MAX_GREETING)
                    if (greetingError && it.isNotBlank()) greetingError = false
                    formError = null
                },
                maxLength = MAX_GREETING,
                placeholder = "Привет! Познакомимся?",
                minLines = 4,
                isError = greetingError,
                errorText = if (greetingError) "Введите приветственное сообщение." else null,
            )

            LabeledField(
                label = "Примеры диалога",
                value = examples,
                onValueChange = { examples = it.take(MAX_EXAMPLES) },
                maxLength = MAX_EXAMPLES,
                placeholder = "Пользователь: Привет!\nПерсонаж: «Привет!» — улыбнулся он.\n«<START>» — граница другого примера",
                minLines = 4,
            )

            LabeledField(
                label = "Заметка перед ответом",
                value = postHistory,
                onValueChange = { postHistory = it.take(MAX_POST_HISTORY) },
                maxLength = MAX_POST_HISTORY,
                placeholder = "Напоминание персонажу перед каждым ответом: тон, поведение, {{user}}, {{char}}",
                minLines = 3,
            )

            LabeledField(
                label = "Имя пользователя (собеседник)",
                value = userName,
                onValueChange = { userName = it.take(MAX_USER_NAME) },
                maxLength = MAX_USER_NAME,
                placeholder = "Например, Олег (можно оставить пустым)",
                singleLine = true,
            )

            LabeledField(
                label = "Персона пользователя",
                value = userPersona,
                onValueChange = { userPersona = it.take(MAX_USER_PERSONA) },
                maxLength = MAX_USER_PERSONA,
                placeholder = "Кто он, возраст, характер, кем приходится персонажу…",
                minLines = 3,
            )

            LabeledField(
                label = "Гость сцены (имя)",
                value = guestName,
                onValueChange = { guestName = it.take(MAX_GUEST_NAME) },
                maxLength = MAX_GUEST_NAME,
                placeholder = "Например, Артём. Оставьте пустым, если гостя нет",
                singleLine = true,
            )

            LabeledField(
                label = "Гость сцены — другие имена",
                value = guestAliasesText,
                onValueChange = { guestAliasesText = it.take(MAX_GUEST_ALIASES) },
                maxLength = MAX_GUEST_ALIASES,
                placeholder = "Например, Тёма, Артёмыч (через запятую)",
                singleLine = true,
            )

            LabeledField(
                label = "Гость сцены — описание",
                value = guestDescription,
                onValueChange = { guestDescription = it.take(MAX_GUEST_DESCRIPTION) },
                maxLength = MAX_GUEST_DESCRIPTION,
                placeholder = "Характер, роль в сцене, как говорит… Гость отвечает коротко, 1–2 предложения",
                minLines = 3,
            )

            OutlinedTextField(
                value = author,
                onValueChange = { author = it.take(30) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Автор (ник)") },
                placeholder = { Text(BUILT_IN_AUTHOR) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
            )
            Spacer(Modifier.height(10.dp))

            Surface(
                onClick = { jsonPicker.launch(arrayOf("*/*")) },
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_notebook),
                        contentDescription = null,
                        modifier = Modifier.size(19.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Импорт персонажа из JSON", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                }
            }
            if (importedLorebook != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Из JSON загружено записей Lorebook: $importedCount. Они сохранятся вместе с персонажем.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (isEditing && onOpenLorebook != null) {
                Spacer(Modifier.height(10.dp))
                Surface(
                    onClick = onOpenLorebook,
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_notebook),
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "Lorebook",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "$lorebookCount записей",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (formError != null) {
                Spacer(Modifier.height(12.dp))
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

            if (isEditing) {
                Spacer(Modifier.height(14.dp))
                Surface(
                    onClick = { showDeleteDialog = true },
                    shape = RoundedCornerShape(50),
                    color = Color.Transparent,
                    contentColor = MaterialTheme.colorScheme.error,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Удалить персонажа",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(vertical = 13.dp),
                    )
                }
            }

            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun LabeledField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    maxLength: Int,
    placeholder: String,
    singleLine: Boolean = false,
    minLines: Int = 1,
    isError: Boolean = false,
    errorText: String? = null,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
        )
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text(placeholder, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)) },
            singleLine = singleLine,
            minLines = if (singleLine) 1 else minLines,
            maxLines = if (singleLine) 1 else 10,
            isError = isError,
            shape = RoundedCornerShape(16.dp),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp, start = 4.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (errorText != null) {
                Text(
                    text = errorText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            Text(
                text = "${value.length}/$maxLength",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(12.dp))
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
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier
            .size(52.dp)
            .clip(CircleShape),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(text = emoji, fontSize = 23.sp, color = Color.White)
        }
    }
}

private const val MAX_NAME = 40
private const val MAX_SLOGAN = 100
private const val MAX_DESCRIPTION = 8000
private const val MAX_GREETING = 4096
private const val MAX_EXAMPLES = 8000
private const val MAX_POST_HISTORY = 2000
private const val MAX_USER_NAME = 60
private const val MAX_USER_PERSONA = 2000
private const val MAX_GUEST_NAME = 40
private const val MAX_GUEST_ALIASES = 120
private const val MAX_GUEST_DESCRIPTION = 1200
