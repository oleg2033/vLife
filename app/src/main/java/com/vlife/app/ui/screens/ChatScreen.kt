package com.vlife.app.ui.screens

import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.vlife.app.R
import com.vlife.app.data.AI_BADGE
import com.vlife.app.data.Character
import com.vlife.app.data.ChatError
import com.vlife.app.data.ChatImageStore
import com.vlife.app.data.ChatMessage
import com.vlife.app.data.messagesCountText
import com.vlife.app.ui.VLifePalette
import com.vlife.app.ui.components.CharacterAvatar
import com.vlife.app.ui.components.ChatsDrawerContent
import com.vlife.app.ui.components.ModelPickerDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun ChatScreen(
    character: Character,
    characters: List<Character>,
    messages: List<ChatMessage>,
    isLoading: Boolean,
    isSending: Boolean,
    error: ChatError?,
    selectedModel: String?,
    availableModels: List<String>,
    modelsLoading: Boolean,
    modelsError: String?,
    onSend: (String, String?) -> Unit,
    onRetry: () -> Unit,
    onRegenerate: () -> Unit,
    onNewChat: () -> Unit,
    onSelectCharacter: (Character) -> Unit,
    onSelectModel: (String?) -> Unit,
    onRefreshModels: () -> Unit,
    onOpenLorebook: () -> Unit,
    onOpenMemory: () -> Unit,
    onEdit: () -> Unit,
    onOpenSettings: () -> Unit,
    onBack: () -> Unit,
    onCreateCharacter: () -> Unit,
    onDeleteMessage: (Long) -> Unit,
    onEditMessage: (Long, String) -> Unit,
    onRewindToMessage: (Long) -> Unit,
    onNewChatFromMessage: (Long) -> Unit,
    onPinMessage: (Long, Boolean) -> Unit,
    onMessageFeedback: (Long, Int) -> Unit,
) {
    var draft by rememberSaveable(character.id) { mutableStateOf("") }
    var pendingImage by rememberSaveable(character.id) { mutableStateOf<String?>(null) }
    var menuMessageId by rememberSaveable(character.id) { mutableStateOf<Long?>(null) }
    var editingMessageId by rememberSaveable(character.id) { mutableStateOf<Long?>(null) }
    val clipboard = LocalClipboardManager.current
    val menuMessage = messages.firstOrNull { it.id == menuMessageId }
    val editingMessage = messages.firstOrNull { it.id == editingMessageId }
    var panelOpen by rememberSaveable(character.id) { mutableStateOf(false) }
    var showModelPicker by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val path = withContext(Dispatchers.IO) { ChatImageStore.importFromUri(context, uri) }
                if (path != null) {
                    pendingImage = path
                } else {
                    Toast.makeText(context, "Не удалось открыть изображение", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val spoken = result.data
            ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()
            .orEmpty()
            .trim()
        if (spoken.isNotEmpty()) {
            draft = if (draft.isBlank()) spoken else draft.trimEnd() + " " + spoken
        }
    }
    val startVoice = {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Скажите сообщение")
        }
        try {
            voiceLauncher.launch(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "Голосовой ввод не поддерживается на устройстве", Toast.LENGTH_SHORT).show()
        }
    }

    val extraItems = (if (isSending) 1 else 0) + (if (error != null) 1 else 0)
    val totalItems = messages.size + extraItems

    // Прокручиваем вниз, только если пользователь и так внизу или только что написал сообщение.
    val isNearBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()
            info.totalItemsCount == 0 || (last != null && last.index >= info.totalItemsCount - 2)
        }
    }

    LaunchedEffect(messages.size, isSending, error?.message) {
        if (totalItems > 0 && (isNearBottom || messages.lastOrNull()?.isUser == true)) {
            listState.animateScrollToItem(totalItems - 1)
        }
    }

    BackHandler(enabled = panelOpen) { panelOpen = false }
    BackHandler(enabled = !panelOpen && drawerState.isOpen) {
        scope.launch { drawerState.close() }
    }

    val sendDraft = {
        val text = draft.trim()
        val image = pendingImage
        if ((text.isNotEmpty() || image != null) && !isSending) {
            onSend(text, image)
            draft = ""
            pendingImage = null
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

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = drawerState.isOpen,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = MaterialTheme.colorScheme.surface,
                modifier = Modifier.width(310.dp),
            ) {
                ChatsDrawerContent(
                    characters = characters,
                    activeCharacterId = character.id,
                    selectedModel = selectedModel,
                    onSelectCharacter = { selected ->
                        scope.launch { drawerState.close() }
                        if (selected.id != character.id) onSelectCharacter(selected)
                    },
                    onCreate = {
                        scope.launch { drawerState.close() }
                        onCreateCharacter()
                    },
                    onHome = {
                        scope.launch { drawerState.close() }
                        onBack()
                    },
                    onOpenSettings = {
                        scope.launch { drawerState.close() }
                        onOpenSettings()
                    },
                    onOpenModelPicker = {
                        scope.launch { drawerState.close() }
                        onRefreshModels()
                        showModelPicker = true
                    },
                )
            }
        },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .imePadding(),
            ) {
                ChatTopBar(
                    character = character,
                    onMenu = { scope.launch { drawerState.open() } },
                    onOpenPanel = { panelOpen = true },
                )

                val pinnedMessages = messages.filter { it.pinned }
                if (pinnedMessages.isNotEmpty()) {
                    val pinnedMessage = pinnedMessages.last()
                    PinnedMessageBanner(
                        message = pinnedMessage,
                        totalPinned = pinnedMessages.size,
                        onOpen = {
                            val index = messages.indexOfFirst { it.id == pinnedMessage.id }
                            if (index >= 0) scope.launch { listState.animateScrollToItem(index) }
                        },
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    if (isLoading && messages.isEmpty()) {
                        CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                    } else {
                        val lastAssistantId = messages.lastOrNull { !it.isUser }?.id
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            items(messages, key = { it.id }) { message ->
                                if (message.isUser) {
                                    UserMessage(
                                        message = message,
                                        onMenu = { menuMessageId = message.id },
                                    )
                                } else {
                                    CharacterMessage(
                                        message = message,
                                        character = character,
                                        showActions = message.id == lastAssistantId && !isSending && message.id == messages.lastOrNull()?.id,
                                        feedback = message.feedback,
                                        onMenu = { menuMessageId = message.id },
                                        onFeedback = { value ->
                                            val next = if (message.feedback == value) 0 else value
                                            onMessageFeedback(message.id, next)
                                        },
                                        onRegenerate = onRegenerate,
                                    )
                                }
                            }
                            if (isSending) {
                                item(key = "typing_indicator") {
                                    TypingIndicator(character)
                                }
                            }
                            if (error != null) {
                                item(key = "chat_error") {
                                    ChatErrorCard(
                                        error = error,
                                        onRetry = onRetry,
                                        onOpenSettings = onOpenSettings,
                                    )
                                }
                            }
                            item(key = "bottom_space") { Spacer(Modifier.height(4.dp)) }
                        }
                    }
                }

                ChatInputBar(
                    draft = draft,
                    onDraftChange = { draft = it },
                    pendingImage = pendingImage,
                    onPickImage = {
                        imagePicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                    onRemoveImage = {
                        ChatImageStore.delete(pendingImage)
                        pendingImage = null
                    },
                    isSending = isSending,
                    onSend = sendDraft,
                    onVoice = startVoice,
                    modifier = Modifier.navigationBarsPadding(),
                )
            }

            // Боковая панель персонажа справа.
            if (panelOpen) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.55f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { panelOpen = false },
                )
            }
            AnimatedVisibility(
                visible = panelOpen,
                enter = slideInHorizontally { it },
                exit = slideOutHorizontally { it },
                modifier = Modifier.align(Alignment.CenterEnd),
            ) {
                CharacterPanel(
                    character = character,
                    selectedModel = selectedModel,
                    onNewChat = {
                        panelOpen = false
                        onNewChat()
                    },
                    onHistory = {
                        panelOpen = false
                        scope.launch { drawerState.open() }
                    },
                    onLorebook = {
                        panelOpen = false
                        onOpenLorebook()
                    },
                    onMemory = {
                        panelOpen = false
                        onOpenMemory()
                    },
                    onCustomize = {
                        panelOpen = false
                        onEdit()
                    },
                    onOpenModel = {
                        onRefreshModels()
                        showModelPicker = true
                    },
                    onClose = { panelOpen = false },
                )
            }
        }
    }

    if (menuMessage != null) {
        MessageContextMenu(
            message = menuMessage,
            hasMessagesAfter = messages.any { it.id > menuMessage.id },
            onDismiss = { menuMessageId = null },
            onCopy = {
                clipboard.setText(AnnotatedString(menuMessage.content))
                Toast.makeText(context, "Сообщение скопировано", Toast.LENGTH_SHORT).show()
                menuMessageId = null
            },
            onDelete = {
                menuMessageId = null
                onDeleteMessage(menuMessage.id)
            },
            onNewChatFrom = {
                menuMessageId = null
                onNewChatFromMessage(menuMessage.id)
            },
            onRewind = {
                menuMessageId = null
                onRewindToMessage(menuMessage.id)
            },
            onEdit = {
                menuMessageId = null
                editingMessageId = menuMessage.id
            },
            onTogglePin = {
                menuMessageId = null
                onPinMessage(menuMessage.id, !menuMessage.pinned)
            },
        )
    }

    if (editingMessage != null) {
        EditMessageDialog(
            message = editingMessage,
            onDismiss = { editingMessageId = null },
            onSave = { text ->
                editingMessageId = null
                onEditMessage(editingMessage.id, text)
            },
        )
    }
}

@Composable
private fun ChatTopBar(
    character: Character,
    onMenu: () -> Unit,
    onOpenPanel: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 6.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onMenu) {
                Icon(Icons.Default.Menu, contentDescription = "Меню", tint = MaterialTheme.colorScheme.onSurface)
            }
            CharacterAvatar(emoji = character.avatar, seed = character.id, size = 40.dp)
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = character.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "Автор: @${character.author.removePrefix("@")}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onOpenPanel) {
                Icon(
                    painter = painterResource(R.drawable.ic_more_horiz),
                    contentDescription = "О персонаже",
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UserMessage(message: ChatMessage, onMenu: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(end = 2.dp, bottom = 1.dp),
        ) {
            if (message.pinned) {
                Icon(
                    painter = painterResource(R.drawable.ic_pin),
                    contentDescription = "Закреплено",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(13.dp),
                )
                Spacer(Modifier.width(4.dp))
            }
            Text(
                text = "Вы",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            IconButton(onClick = onMenu, modifier = Modifier.size(30.dp)) {
                Icon(
                    painter = painterResource(R.drawable.ic_more_horiz),
                    contentDescription = "Действия с сообщением",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Surface(
            color = VLifePalette.BubbleUser,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp),
            modifier = Modifier
                .widthIn(max = 300.dp)
                .combinedClickable(onClick = {}, onLongClick = onMenu),
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                if (message.imagePath.isNotBlank()) {
                    val file = java.io.File(message.imagePath)
                    if (file.exists()) {
                        AsyncImage(
                            model = file,
                            contentDescription = "Изображение",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .width(220.dp)
                                .heightIn(max = 280.dp)
                                .clip(RoundedCornerShape(14.dp)),
                        )
                        if (message.content.isNotBlank()) {
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                }
                if (message.content.isNotBlank()) {
                    Text(
                        text = message.content,
                        style = MaterialTheme.typography.bodyMedium,
                        lineHeight = 21.sp,
                        modifier = Modifier.padding(horizontal = 2.dp, vertical = 1.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CharacterMessage(
    message: ChatMessage,
    character: Character,
    showActions: Boolean,
    feedback: Int?,
    onMenu: () -> Unit,
    onFeedback: (Int) -> Unit,
    onRegenerate: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = character.name,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    shape = RoundedCornerShape(50),
                ) {
                    Text(
                        text = AI_BADGE,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                if (message.pinned) {
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        painter = painterResource(R.drawable.ic_pin),
                        contentDescription = "Закреплено",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
            IconButton(onClick = onMenu, modifier = Modifier.size(30.dp)) {
                Icon(
                    painter = painterResource(R.drawable.ic_more_horiz),
                    contentDescription = "Действия с сообщением",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        val rendered = remember(message.content) { italicNarration(message.content) }
        Surface(
            color = VLifePalette.BubbleAi,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = {}, onLongClick = onMenu),
        ) {
            Text(
                text = rendered,
                style = MaterialTheme.typography.bodyMedium,
                lineHeight = 22.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            )
        }
        if (showActions) {
            Row(
                modifier = Modifier.padding(top = 6.dp, start = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onRegenerate, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.Default.Refresh,
                        contentDescription = "Написать другой вариант",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(onClick = { onFeedback(1) }, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.Default.ThumbUp,
                        contentDescription = "Нравится",
                        tint = if (feedback == 1) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(19.dp),
                    )
                }
                IconButton(onClick = { onFeedback(-1) }, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.Default.ThumbUp,
                        contentDescription = "Не нравится",
                        tint = if (feedback == -1) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .size(19.dp)
                            .rotate(180f),
                    )
                }
            }
        }
    }
}

/**
 * Оформляет ответ персонажа как в Character.AI: речь в кавычках — прямым текстом,
 * описание действий и мыслей вне кавычек — курсивом.
 */
fun italicNarration(text: String): AnnotatedString {
    val hasQuotes = text.any { it == '"' || it == '«' || it == '“' || it == '*' }
    if (!hasQuotes) return AnnotatedString(text)
    return buildItalicNarration(text)
}

private fun buildItalicNarration(text: String): AnnotatedString = buildAnnotatedString {
    val italic = SpanStyle(fontStyle = FontStyle.Italic)
    var inQuote = false
    var quoteClose = '"'
    var inAsterisk = false
    val buffer = StringBuilder()
    var bufferItalic = false

    fun flush() {
        if (buffer.isEmpty()) return
        val part = buffer.toString()
        buffer.setLength(0)
        if (bufferItalic) {
            withStyle(italic) { append(part) }
        } else {
            append(part)
        }
    }

    for (ch in text) {
        val outsideQuote = !inQuote && !inAsterisk
        if (outsideQuote != bufferItalic) {
            flush()
            bufferItalic = outsideQuote
        }
        when {
            !inAsterisk && !inQuote && (ch == '"' || ch == '«' || ch == '“') -> {
                inQuote = true
                quoteClose = when (ch) {
                    '«' -> '»'
                    '“' -> '”'
                    else -> '"'
                }
                buffer.append(ch)
            }
            inQuote && ch == quoteClose -> {
                inQuote = false
                buffer.append(ch)
            }
            !inQuote && ch == '*' -> {
                inAsterisk = !inAsterisk
            }
            else -> buffer.append(ch)
        }
    }
    flush()
}

@Composable
private fun TypingIndicator(character: Character) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(bottom = 6.dp),
        ) {
            Text(
                text = character.name,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.width(8.dp))
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                shape = RoundedCornerShape(50),
            ) {
                Text(
                    text = AI_BADGE,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
        }
        Surface(
            color = VLifePalette.BubbleAi,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "Печатает…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ChatErrorCard(
    error: ChatError,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(start = 14.dp, end = 8.dp, top = 14.dp, bottom = 6.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = error.message,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 6.dp),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                if (error.needsApiKey) {
                    TextButton(onClick = onOpenSettings) {
                        Text("Настройки", color = MaterialTheme.colorScheme.onErrorContainer)
                    }
                }
                TextButton(onClick = onRetry) {
                    Text(
                        text = "Повторить",
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MessageContextMenu(
    message: ChatMessage,
    hasMessagesAfter: Boolean,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
    onNewChatFrom: () -> Unit,
    onRewind: () -> Unit,
    onEdit: () -> Unit,
    onTogglePin: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = VLifePalette.BubbleAi,
        contentColor = MaterialTheme.colorScheme.onSurface,
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp, bottom = 18.dp),
        ) {
            if (message.content.isNotBlank()) {
                MessageMenuRow("Копировать", R.drawable.ic_copy, onCopy)
            }
            MessageMenuRow("Удалить сообщение", R.drawable.ic_delete, onDelete)
            MessageMenuRow("Новый чат отсюда", R.drawable.ic_new_chat, onNewChatFrom)
            if (hasMessagesAfter) {
                MessageMenuRow("Перемотать сюда", R.drawable.ic_rewind, onRewind)
            }
            MessageMenuRow("Редактировать сообщение", R.drawable.ic_edit, onEdit)
            MessageMenuRow(
                text = if (message.pinned) "Открепить сообщение" else "Закрепить сообщение",
                icon = R.drawable.ic_pin,
                onClick = onTogglePin,
            )
        }
    }
}

@Composable
private fun MessageMenuRow(text: String, icon: Int, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 22.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(12.dp))
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(21.dp),
        )
    }
}

@Composable
private fun PinnedMessageBanner(
    message: ChatMessage,
    totalPinned: Int,
    onOpen: () -> Unit,
) {
    Surface(
        onClick = onOpen,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_pin),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(9.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Закреплённое сообщение",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = message.content.ifBlank { "Изображение" }.replace('\n', ' '),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (totalPinned > 1) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "ещё ${totalPinned - 1}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun EditMessageDialog(
    message: ChatMessage,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var text by remember(message.id) { mutableStateOf(message.content) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text("Редактировать сообщение") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3,
                maxLines = 8,
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(text) },
                enabled = text.isNotBlank(),
            ) {
                Text("Сохранить")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Отмена") }
        },
    )
}

@Composable
private fun ChatInputBar(
    draft: String,
    onDraftChange: (String) -> Unit,
    pendingImage: String?,
    onPickImage: () -> Unit,
    onRemoveImage: () -> Unit,
    isSending: Boolean,
    onSend: () -> Unit,
    onVoice: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val canSend = (draft.isNotBlank() || pendingImage != null) && !isSending
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background),
    ) {
        if (pendingImage != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 8.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val file = File(pendingImage)
                if (file.exists()) {
                    AsyncImage(
                        model = file,
                        contentDescription = "Прикреплённое изображение",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(64.dp)
                            .clip(RoundedCornerShape(12.dp)),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "Изображение прикреплено",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onRemoveImage) {
                    Text("Убрать")
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Поле растёт вместе с текстом (до 8 строк), размер шрифта всегда один и тот же.
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = VLifePalette.InputField,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 54.dp, max = 220.dp),
            ) {
                Row(
                    modifier = Modifier.padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(bottom = 4.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (draft.isEmpty()) {
                            Text(
                                text = "Сообщение…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        BasicTextField(
                            value = draft,
                            onValueChange = onDraftChange,
                            singleLine = false,
                            maxLines = 8,
                            textStyle = TextStyle(
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 16.sp,
                                lineHeight = 22.sp,
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Surface(
                        onClick = onSend,
                        enabled = canSend,
                        shape = CircleShape,
                        color = if (canSend) VLifePalette.SendEnabled else VLifePalette.SendDisabled,
                        contentColor = if (canSend) VLifePalette.SendEnabledIcon else VLifePalette.SendDisabledIcon,
                        modifier = Modifier.size(42.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.AutoMirrored.Filled.Send,
                                contentDescription = "Отправить",
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            CircleActionButton(contentDescription = "Картинка", onClick = onPickImage) {
                Icon(
                    painter = painterResource(R.drawable.ic_image),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(Modifier.width(6.dp))
            CircleActionButton(contentDescription = "Голос", onClick = onVoice) {
                Icon(
                    painter = painterResource(R.drawable.ic_mic),
                    contentDescription = null,
                    modifier = Modifier.size(21.dp),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        Text(
            text = "Это ИИ, а не реальный человек. Воспринимайте всё, что он говорит, как вымысел.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 6.dp)
                .alpha(0.85f),
        )
    }
}

@Composable
private fun CircleActionButton(
    contentDescription: String,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = VLifePalette.InputField,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.size(46.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            content()
        }
    }
}

@Composable
private fun CharacterPanel(
    character: Character,
    selectedModel: String?,
    onNewChat: () -> Unit,
    onHistory: () -> Unit,
    onLorebook: () -> Unit,
    onMemory: () -> Unit,
    onCustomize: () -> Unit,
    onOpenModel: () -> Unit,
    onClose: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(topStart = 26.dp, bottomStart = 26.dp),
        modifier = Modifier
            .fillMaxHeight()
            .width(305.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp),
        ) {
            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                CharacterAvatar(emoji = character.avatar, seed = character.id, size = 68.dp)
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = character.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "Автор: @${character.author.removePrefix("@")}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "${messagesCountText(character.messageCount)} в чате",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onClose) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = "Закрыть",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (character.slogan.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = character.slogan,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
                )
            }
            if (character.description.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = character.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.height(14.dp))
            Surface(
                onClick = onNewChat,
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Новый чат", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                }
            }

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            PanelRow(icon = R.drawable.ic_chat, title = "История", value = null, onClick = onHistory)
            PanelRow(icon = R.drawable.ic_notebook, title = "Lorebook", value = null, onClick = onLorebook)
            PanelRow(
                icon = R.drawable.ic_memory,
                title = "Память",
                value = if (character.memory.isNotBlank()) "заполнена" else null,
                onClick = onMemory,
            )
            PanelRow(icon = R.drawable.ic_tune, title = "Модель", value = modelLabel(selectedModel), onClick = onOpenModel)
            if (!character.isBuiltin) {
                PanelRow(icon = R.drawable.ic_edit, title = "Настроить", value = null, onClick = onCustomize)
            }
        }
    }
}

private fun modelLabel(selectedModel: String?): String = selectedModel ?: "Авто"

@Composable
private fun PanelRow(
    icon: Int,
    title: String,
    value: String?,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(21.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        if (value != null) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}
