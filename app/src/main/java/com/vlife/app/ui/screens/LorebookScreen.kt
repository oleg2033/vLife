package com.vlife.app.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.vlife.app.R
import com.vlife.app.data.Character
import com.vlife.app.data.CharacterJson
import com.vlife.app.data.DEFAULT_LOREBOOK_ORDER
import com.vlife.app.data.DEFAULT_LOREBOOK_SCAN_DEPTH
import com.vlife.app.data.LorebookEntry
import com.vlife.app.data.LorebookEntryDraft
import com.vlife.app.data.MAX_LOREBOOK_ORDER
import com.vlife.app.data.MAX_LOREBOOK_SCAN_DEPTH
import com.vlife.app.data.MIN_LOREBOOK_ORDER
import com.vlife.app.data.PLACEMENT_SYSTEM
import com.vlife.app.data.PLACEMENT_TAIL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun LorebookScreen(
    character: Character,
    entries: List<LorebookEntry>,
    onBack: () -> Unit,
    onSaveEntry: (entryId: Long?, draft: LorebookEntryDraft, onResult: (Boolean) -> Unit) -> Unit,
    onDeleteEntry: (entryId: Long, onResult: (Boolean) -> Unit) -> Unit,
    onImportEntries: (drafts: List<LorebookEntryDraft>, onResult: (Int) -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var expandedIds by remember { mutableStateOf(setOf<Long>()) }
    var editorEntry by remember { mutableStateOf<LorebookEntry?>(null) }
    var showEditor by rememberSaveable(character.id) { mutableStateOf(false) }
    var editorKey by remember { mutableStateOf(0) }
    var deleteCandidate by remember { mutableStateOf<LorebookEntry?>(null) }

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
            CharacterJson.parseLorebook(raw)
                .onSuccess { drafts ->
                    onImportEntries(drafts) { count ->
                        Toast.makeText(
                            context,
                            if (count > 0) "Добавлено записей: $count" else "Не удалось добавить записи",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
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
        scope.launch {
            val ok = runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(CharacterJson.exportLorebook(entries.map { it.toDraft() }).toByteArray(Charsets.UTF_8))
                    } ?: error("Нет доступа к файлу")
                }
            }.isSuccess
            Toast.makeText(
                context,
                if (ok) "Lorebook сохранён в файл" else "Не удалось сохранить файл",
                Toast.LENGTH_LONG,
            ).show()
        }
    }
    val startExport = {
        if (entries.isEmpty()) {
            Toast.makeText(context, "Нет записей для экспорта", Toast.LENGTH_SHORT).show()
        } else {
            val safeName = character.name.trim()
                .replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_")
                .take(40)
                .ifEmpty { "character" }
            exportLauncher.launch("lorebook-$safeName.json")
        }
    }

    if (showEditor) {
        LorebookEntryDialog(
            initial = editorEntry,
            onDismiss = { showEditor = false },
            onSave = { draft, onResult ->
                onSaveEntry(editorEntry?.id, draft) { ok ->
                    onResult(ok)
                    if (ok) showEditor = false
                }
            },
        )
    }

    deleteCandidate?.let { entry ->
        AlertDialog(
            onDismissRequest = { deleteCandidate = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Удалить запись?") },
            text = { Text("Запись «${entry.title}» будет удалена из Lorebook персонажа.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteCandidate = null
                        onDeleteEntry(entry.id) { ok ->
                            if (!ok) Toast.makeText(context, "Не удалось удалить запись", Toast.LENGTH_SHORT).show()
                        }
                    },
                ) {
                    Text("Удалить", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteCandidate = null }) { Text("Отмена") }
            },
        )
    }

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
            Text(
                text = "Lorebook",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.width(8.dp))
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Text(
                    text = "Бета",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = {
                editorEntry = null
                editorKey++
                showEditor = true
            }) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = "Добавить запись",
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            IconButton(onClick = startExport) {
                Icon(
                    Icons.Default.Share,
                    contentDescription = "Экспорт в JSON",
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            IconButton(onClick = { jsonPicker.launch(arrayOf("*/*")) }) {
                Icon(
                    painter = painterResource(R.drawable.ic_notebook),
                    contentDescription = "Импорт из JSON",
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item(key = "lorebook_cover") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(170.dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color(0xFF2E4A72), Color(0xFF18202E), MaterialTheme.colorScheme.background),
                            )
                        ),
                    contentAlignment = Alignment.BottomStart,
                ) {
                    Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                        Text(
                            text = "${character.name} — Lorebook",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Автор: @${character.author.removePrefix("@")}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            item(key = "lorebook_hint") {
                Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
                    Text(
                        text = "Запись подключается к ответу, когда в последних сообщениях встречается её ключевое слово. " +
                            "Постоянная запись и запись без ключей добавляются всегда. Дополнительные ключи — все сразу.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(
                            onClick = {
                                editorEntry = null
                                editorKey++
                                showEditor = true
                            },
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Запись", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                        Surface(
                            onClick = { jsonPicker.launch(arrayOf("*/*")) },
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_notebook),
                                    contentDescription = null,
                                    modifier = Modifier.size(17.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Импорт JSON", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                        Surface(
                            onClick = startExport,
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Default.Share,
                                    contentDescription = null,
                                    modifier = Modifier.size(17.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Экспорт JSON", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }

            if (entries.isEmpty()) {
                item(key = "lorebook_empty") {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = "Пока нет записей. Добавьте запись вручную или импортируйте JSON-файл с полями comment, key и content.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            } else {
                items(entries, key = { it.id }) { entry ->
                    val expanded = entry.id in expandedIds
                    LorebookEntryCard(
                        entry = entry,
                        expanded = expanded,
                        onToggle = {
                            expandedIds = if (expanded) expandedIds - entry.id else expandedIds + entry.id
                        },
                        onEdit = {
                            editorEntry = entry
                            editorKey++
                            showEditor = true
                        },
                        onDelete = { deleteCandidate = entry },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LorebookEntryCard(
    entry: LorebookEntry,
    expanded: Boolean,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color(0xFF17171B),
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 5.dp),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onToggle, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = if (expanded) "Свернуть" else "Развернуть",
                        modifier = Modifier.size(20.dp),
                    )
                }
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 4.dp),
                )
                IconButton(onClick = onEdit, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.Edit, contentDescription = "Изменить запись", modifier = Modifier.size(17.dp))
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = "Удалить запись",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            if (expanded) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = entry.content,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.92f),
                )
                val flags = buildList {
                    if (entry.constant) add("постоянная")
                    if (entry.placement == PLACEMENT_TAIL) add("в конце запроса")
                    add("порядок ${entry.order}")
                    add("глубина ${entry.scanDepth}")
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = flags.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
                if (entry.keys.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        entry.keys.forEach { key ->
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            ) {
                                Text(
                                    text = key,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                } else if (!entry.constant) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Без ключевых слов — запись всегда в запросе",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (entry.secondaryKeys.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Доп. ключи (все сразу): ${entry.secondaryKeys.joinToString(" · ")}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else if (entry.keys.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = entry.keys.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 40.dp, bottom = 2.dp),
                    maxLines = 1,
                )
            }
        }
    }
}

/** Превращает запись из базы в черновик для экспорта. */
private fun LorebookEntry.toDraft(): LorebookEntryDraft = LorebookEntryDraft(
    title = title,
    keys = keys,
    content = content,
    constant = constant,
    secondaryKeys = secondaryKeys,
    order = order,
    scanDepth = scanDepth,
    placement = placement,
)

/** Разбивает строку ключевых слов через запятую, точку с запятой или перенос строки. */
private fun splitWords(raw: String): List<String> =
    raw.split(',', '\n', ';')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinctBy { it.lowercase() }

@Composable
private fun LorebookEntryDialog(
    initial: LorebookEntry?,
    onDismiss: () -> Unit,
    onSave: (LorebookEntryDraft, onResult: (Boolean) -> Unit) -> Unit,
) {
    var title by remember(initial?.id) { mutableStateOf(initial?.title.orEmpty()) }
    var keysText by remember(initial?.id) { mutableStateOf(initial?.keys?.joinToString(", ").orEmpty()) }
    var secondaryKeysText by remember(initial?.id) { mutableStateOf(initial?.secondaryKeys?.joinToString(", ").orEmpty()) }
    var content by remember(initial?.id) { mutableStateOf(initial?.content.orEmpty()) }
    var constant by remember(initial?.id) { mutableStateOf(initial?.constant ?: false) }
    var tailPlacement by remember(initial?.id) {
        mutableStateOf(initial?.placement == PLACEMENT_TAIL)
    }
    var orderText by remember(initial?.id) {
        mutableStateOf((initial?.order ?: DEFAULT_LOREBOOK_ORDER).toString())
    }
    var depthText by remember(initial?.id) {
        mutableStateOf((initial?.scanDepth ?: DEFAULT_LOREBOOK_SCAN_DEPTH).toString())
    }
    var error by remember(initial?.id) { mutableStateOf<String?>(null) }
    var saving by remember(initial?.id) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                text = if (initial == null) "Новая запись" else "Изменить запись",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(100); error = null },
                    label = { Text("Название") },
                    placeholder = { Text("Страх опеки и надежда") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = keysText,
                    onValueChange = { keysText = it; error = null },
                    label = { Text("Ключевые слова") },
                    placeholder = { Text("опека, усыновление, документы") },
                    supportingText = { Text("Через запятую. Подходит любое из них. Если пусто — запись всегда в запросе.") },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = secondaryKeysText,
                    onValueChange = { secondaryKeysText = it; error = null },
                    label = { Text("Дополнительные ключи (все сразу)") },
                    placeholder = { Text("можно оставить пустым") },
                    supportingText = { Text("Запись сработает, только если встретятся все эти слова.") },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it; error = null },
                    label = { Text("Содержимое") },
                    placeholder = { Text("Что персонаж должен знать по этой теме…") },
                    minLines = 5,
                    maxLines = 10,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Постоянная запись", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Всегда в запросе, без ключевых слов",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = constant, onCheckedChange = { constant = it })
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("В конце запроса", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Перед ответом, а не в системной инструкции",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = tailPlacement, onCheckedChange = { tailPlacement = it })
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = orderText,
                        onValueChange = { orderText = it.filter { ch -> ch.isDigit() || ch == '-' }.take(5) },
                        label = { Text("Порядок") },
                        supportingText = { Text("Больше — важнее") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = depthText,
                        onValueChange = { depthText = it.filter { ch -> ch.isDigit() }.take(2) },
                        label = { Text("Глубина") },
                        supportingText = { Text("Сообщений") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f),
                    )
                }
                if (error != null) {
                    Text(
                        text = error.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val cleanTitle = title.trim().ifEmpty { "Запись" }
                    val cleanContent = content.trim()
                    if (cleanContent.isEmpty()) {
                        error = "Введите содержимое записи."
                        return@TextButton
                    }
                    val keys = splitWords(keysText)
                    val secondaryKeys = splitWords(secondaryKeysText)
                    val draft = LorebookEntryDraft(
                        title = cleanTitle,
                        keys = keys,
                        content = cleanContent,
                        constant = constant,
                        secondaryKeys = secondaryKeys,
                        order = orderText.toIntOrNull()?.coerceIn(MIN_LOREBOOK_ORDER, MAX_LOREBOOK_ORDER)
                            ?: DEFAULT_LOREBOOK_ORDER,
                        scanDepth = depthText.toIntOrNull()?.coerceIn(1, MAX_LOREBOOK_SCAN_DEPTH)
                            ?: DEFAULT_LOREBOOK_SCAN_DEPTH,
                        placement = if (tailPlacement) PLACEMENT_TAIL else PLACEMENT_SYSTEM,
                    )
                    error = null
                    saving = true
                    onSave(draft) { ok ->
                        saving = false
                        if (!ok) error = "Не удалось сохранить запись. Повторите попытку."
                    }
                },
                enabled = !saving,
            ) {
                Text("Сохранить", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving) { Text("Отмена") }
        },
    )
}
