package com.vlife.app.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vlife.app.data.AiProvider
import com.vlife.app.ui.screens.CharacterEditScreen
import com.vlife.app.ui.screens.CharacterListScreen
import com.vlife.app.ui.screens.ChatScreen
import com.vlife.app.ui.screens.GroupParticipantsScreen
import com.vlife.app.ui.screens.ChatsScreen
import com.vlife.app.ui.screens.LorebookScreen
import com.vlife.app.ui.screens.MemoryScreen
import com.vlife.app.ui.screens.PromptPreviewScreen
import com.vlife.app.ui.screens.SettingsScreen

private const val ROUTE_HOME = "home"
private const val ROUTE_CHATS = "chats"
private const val ROUTE_CHAT = "chat"
private const val ROUTE_EDIT = "edit"
private const val ROUTE_LOREBOOK = "lorebook"
private const val ROUTE_MEMORY = "memory"
private const val ROUTE_PROMPT = "prompt"
private const val ROUTE_SETTINGS = "settings"
private const val ROUTE_PARTICIPANTS = "participants"

@Composable
fun VLifeApp(viewModel: AppViewModel = viewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var route by rememberSaveable { mutableStateOf(ROUTE_HOME) }
    var backRoute by rememberSaveable { mutableStateOf(ROUTE_HOME) }
    var selectedId by rememberSaveable { mutableStateOf(-1L) }

    fun resetToHome() {
        route = ROUTE_HOME
        backRoute = ROUTE_HOME
        selectedId = -1L
    }

    fun goBack() {
        when {
            backRoute == ROUTE_CHAT && selectedId != -1L -> {
                route = ROUTE_CHAT
                backRoute = ROUTE_HOME
            }
            backRoute == ROUTE_CHATS -> {
                route = ROUTE_CHATS
                backRoute = ROUTE_HOME
            }
            backRoute == ROUTE_EDIT && selectedId != -1L -> {
                route = ROUTE_EDIT
                backRoute = ROUTE_CHAT
            }
            else -> resetToHome()
        }
    }

    fun navigate(to: String) {
        backRoute = route
        route = to
    }

    fun openCharacter(characterId: Long) {
        selectedId = characterId
        backRoute = ROUTE_HOME
        route = ROUTE_CHAT
    }

    fun openNewCharacter() {
        selectedId = -1L
        backRoute = ROUTE_HOME
        route = ROUTE_EDIT
    }

    BackHandler(enabled = route != ROUTE_HOME && route != ROUTE_CHATS) {
        goBack()
    }
    BackHandler(enabled = route == ROUTE_CHATS) {
        resetToHome()
    }

    Crossfade(targetState = route, animationSpec = tween(durationMillis = 200), label = "screen") { currentRoute ->
    when (currentRoute) {
        ROUTE_HOME -> CharacterListScreen(
            characters = state.characters,
            loaded = state.loaded,
            keyAlert = state.keyAlert,
            onOpenCharacter = { character -> openCharacter(character.id) },
            onAddCharacter = { openNewCharacter() },
            onEditCharacter = { character ->
                selectedId = character.id
                backRoute = ROUTE_HOME
                route = ROUTE_EDIT
            },
            onOpenSettings = { navigate(ROUTE_SETTINGS) },
            onOpenChats = { navigate(ROUTE_CHATS) },
            onRandomCharacter = {
                viewModel.createRandomCharacter { id ->
                    if (id != null) openCharacter(id)
                }
            },
        )

        ROUTE_CHATS -> ChatsScreen(
            characters = state.characters,
            onOpenCharacter = { character -> openCharacter(character.id) },
            onHome = { resetToHome() },
            onCreate = { openNewCharacter() },
            onOpenSettings = { navigate(ROUTE_SETTINGS) },
        )

        ROUTE_CHAT -> {
            val character = state.characters.firstOrNull { it.id == selectedId }
            if (character == null) {
                LaunchedEffect(state.loaded) {
                    if (state.loaded) resetToHome()
                }
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                LaunchedEffect(character.id) {
                    viewModel.loadMessages(character.id)
                }
                val isActive = state.activeCharacterId == character.id
                val useAlternative = state.provider == AiProvider.ALTERNATIVE
                ChatScreen(
                    character = character,
                    characters = state.characters,
                    messages = if (isActive) state.messages else emptyList(),
                    isLoading = !isActive || state.messagesLoading,
                    isSending = character.id in state.sendingIds,
                    error = state.errors[character.id],
                    streamingText = if (state.streamingCharacterId == character.id) state.streamingText else "",
                    streamingSpeaker = if (state.streamingCharacterId == character.id) state.streamingSpeaker else "",
                    participants = if (isActive) state.participants else emptyList(),
                    variants = if (isActive) state.variants else emptyList(),
                    variantIndex = if (isActive) state.variantIndex else 0,
                    draft = state.drafts[character.id].orEmpty(),
                    pendingImage = state.pendingImages[character.id],
                    scene = character.scene,
                    onSaveScene = { text -> viewModel.saveScene(character.id, text) },
                    onDraftChange = { text -> viewModel.updateDraft(character.id, text) },
                    onPendingImageChange = { path -> viewModel.setPendingImage(character.id, path) },
                    selectedModel = if (useAlternative) state.altModel.takeIf { it.isNotBlank() } else state.selectedModel,
                    availableModels = if (useAlternative) state.altModels else state.availableModels,
                    modelsLoading = if (useAlternative) state.altModelsLoading else state.modelsLoading,
                    modelsError = if (useAlternative) state.altModelsError else state.modelsError,
                    onSend = { text, imagePath -> viewModel.sendMessage(character.id, text, imagePath) },
                    onStop = { viewModel.stopGeneration(character.id) },
                    onContinue = { viewModel.continueReply(character.id) },
                    onRetry = { viewModel.retry(character.id) },
                    onRegenerate = { viewModel.regenerate(character.id) },
                    onNewChat = {
                        viewModel.newChat(character.id) { ok ->
                            Toast.makeText(
                                context,
                                if (ok) "Начат новый чат" else "Подождите, персонаж ещё отвечает",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                    onSelectCharacter = { selected -> openCharacter(selected.id) },
                    onSelectModel = { model ->
                        if (useAlternative) viewModel.saveAltModel(model.orEmpty()) else viewModel.selectModel(model)
                    },
                    onRefreshModels = {
                        if (useAlternative) viewModel.refreshAltModels() else viewModel.refreshModels()
                    },
                    onOpenLorebook = {
                        viewModel.loadLorebook(character.id)
                        navigate(ROUTE_LOREBOOK)
                    },
                    onOpenParticipants = {
                        navigate(ROUTE_PARTICIPANTS)
                    },
                    onOpenMemory = { navigate(ROUTE_MEMORY) },
                    onOpenPrompt = {
                        viewModel.loadPromptPreview(character.id)
                        navigate(ROUTE_PROMPT)
                    },
                    onEdit = {
                        selectedId = character.id
                        navigate(ROUTE_EDIT)
                    },
                    onOpenSettings = { navigate(ROUTE_SETTINGS) },
                    onBack = { resetToHome() },
                    onCreateCharacter = { openNewCharacter() },
                    onDeleteMessage = { messageId, onDeleted -> viewModel.deleteMessage(character.id, messageId, onDeleted) },
                    onRestoreMessage = { message -> viewModel.restoreMessage(character.id, message) },
                    onEditMessage = { messageId, text -> viewModel.editMessage(character.id, messageId, text) },
                    onRewindToMessage = { messageId -> viewModel.rewindToMessage(character.id, messageId) },
                    onNewChatFromMessage = { messageId -> viewModel.newChatFromMessage(character.id, messageId) },
                    onPinMessage = { messageId, pinned -> viewModel.setMessagePinned(character.id, messageId, pinned) },
                    onSelectVariant = { content ->
                        val lastAssistant = state.messages.lastOrNull { !it.isUser }
                        if (lastAssistant != null) viewModel.selectVariant(character.id, lastAssistant.id, content)
                    },
                    onMessageFeedback = { messageId, value -> viewModel.setMessageFeedback(character.id, messageId, value) },
                )
            }
        }

        ROUTE_EDIT -> {
            val editing = if (selectedId == -1L) null else state.characters.firstOrNull { it.id == selectedId }
            if (selectedId != -1L && editing == null) {
                LaunchedEffect(state.loaded) {
                    if (state.loaded) resetToHome()
                }
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                LaunchedEffect(editing?.id) {
                    if (editing != null) viewModel.loadLorebook(editing.id)
                }
                val editLorebook = if (editing != null && state.lorebookCharacterId == editing.id) {
                    state.lorebook
                } else {
                    emptyList()
                }
                CharacterEditScreen(
                    character = editing,
                    lorebookCount = editLorebook.size,
                    lorebookEntries = editLorebook,
                    onBack = { goBack() },
                    onOpenLorebook = if (editing != null) {
                        {
                            viewModel.loadLorebook(editing.id)
                            backRoute = ROUTE_EDIT
                            route = ROUTE_LOREBOOK
                        }
                    } else {
                        null
                    },
                    onSave = { name, slogan, description, greeting, avatar, author, examples, postHistory,
                               userName, userPersona, altGreetings, guestName, guestAliases, guestDescription,
                               importedLorebook, onResult ->
                        viewModel.saveCharacter(
                            id = editing?.id,
                            name = name,
                            slogan = slogan,
                            description = description,
                            greeting = greeting,
                            avatar = avatar,
                            author = author,
                            lorebook = importedLorebook,
                            examples = examples,
                            postHistory = postHistory,
                            userName = userName,
                            userPersona = userPersona,
                            altGreetings = altGreetings,
                            guestName = guestName,
                            guestAliases = guestAliases,
                            guestDescription = guestDescription,
                        ) { success ->
                            onResult(success)
                            if (success) {
                                if (editing != null) {
                                    backRoute = ROUTE_HOME
                                    route = ROUTE_CHAT
                                } else {
                                    backRoute = ROUTE_HOME
                                    route = ROUTE_HOME
                                }
                            }
                        }
                    },
                    onDelete = { onResult ->
                        val id = editing?.id
                        if (id == null) {
                            onResult(false)
                        } else {
                            viewModel.deleteCharacter(id) { success ->
                                onResult(success)
                                if (success) resetToHome()
                            }
                        }
                    },
                )
            }
        }

        ROUTE_LOREBOOK -> {
            val character = state.characters.firstOrNull { it.id == selectedId }
            if (character == null) {
                LaunchedEffect(state.loaded) {
                    if (state.loaded) resetToHome()
                }
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                LaunchedEffect(character.id) {
                    viewModel.loadLorebook(character.id)
                }
                val entries = if (state.lorebookCharacterId == character.id) state.lorebook else emptyList()
                LorebookScreen(
                    character = character,
                    entries = entries,
                    onBack = { goBack() },
                    onSaveEntry = { entryId, draft, onResult ->
                        viewModel.saveLorebookEntry(character.id, entryId, draft) { ok ->
                            onResult(ok)
                        }
                    },
                    onDeleteEntry = { entryId, onResult ->
                        viewModel.deleteLorebookEntry(character.id, entryId) { ok -> onResult(ok) }
                    },
                    onImportEntries = { drafts, onResult ->
                        viewModel.importLorebook(character.id, drafts) { count -> onResult(count) }
                    },
                )
            }
        }

        ROUTE_MEMORY -> {
            val character = state.characters.firstOrNull { it.id == selectedId }
            if (character == null) {
                LaunchedEffect(state.loaded) {
                    if (state.loaded) resetToHome()
                }
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                MemoryScreen(
                    character = character,
                    summaryStep = state.summaryStep,
                    onBack = { goBack() },
                    onSaveMemory = { text, onResult ->
                        viewModel.saveMemory(character.id, text) { ok -> onResult(ok) }
                    },
                    onRefreshSummary = { onResult ->
                        viewModel.summarizeMemoryNow(character.id) { ok, error ->
                            onResult(ok, error)
                        }
                    },
                )
            }
        }

        ROUTE_PROMPT -> {
            val character = state.characters.firstOrNull { it.id == selectedId }
            if (character == null) {
                LaunchedEffect(state.loaded) {
                    if (state.loaded) resetToHome()
                }
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                LaunchedEffect(character.id) {
                    viewModel.loadPromptPreview(character.id)
                }
                val preview = if (state.promptPreviewCharacterId == character.id) state.promptPreview else null
                PromptPreviewScreen(
                    character = character,
                    preview = preview,
                    onBack = { goBack() },
                )
            }
        }

        ROUTE_PARTICIPANTS -> {
            val character = state.characters.firstOrNull { it.id == selectedId }
            if (character == null) {
                LaunchedEffect(state.loaded) { if (state.loaded) resetToHome() }
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else {
                LaunchedEffect(character.id) { viewModel.loadMessages(character.id) }
                GroupParticipantsScreen(
                    character = character,
                    characters = state.characters,
                    participants = if (state.activeCharacterId == character.id) state.participants else emptyList(),
                    participantNotes = if (state.activeCharacterId == character.id) state.participantNotes else emptyMap(),
                    participantsPaused = if (state.activeCharacterId == character.id) state.participantsPaused else emptySet(),
                    onBack = { goBack() },
                    onToggleParticipant = { candidate ->
                        if (state.participants.any { it.id == candidate.id }) {
                            viewModel.removeParticipant(character.id, candidate.id)
                        } else {
                            viewModel.addParticipant(character.id, candidate.id)
                        }
                    },
                    onMove = { id, delta -> viewModel.moveParticipant(character.id, id, delta) },
                    onMoveTo = { id, index -> viewModel.moveParticipantTo(character.id, id, index) },
                    onToggleQueue = { id, inQueue -> viewModel.setParticipantInQueue(character.id, id, inQueue) },
                    onSaveNote = { id, note -> viewModel.saveParticipantNote(character.id, id, note) },
                    onRoundLimitChange = { limit -> viewModel.setGroupRoundLimit(character.id, limit) },
                    onModeChange = { mode -> viewModel.setGroupMode(character.id, mode) },
                )
            }
        }

        ROUTE_SETTINGS -> SettingsScreen(
            hasApiKey = state.hasApiKey,
            provider = state.provider,
            hasAltApiKey = state.hasAltApiKey,
            altBaseUrl = state.altBaseUrl,
            altModel = state.altModel,
            altModels = state.altModels,
            altModelsLoading = state.altModelsLoading,
            altModelsError = state.altModelsError,
            selectedModel = state.selectedModel,
            availableModels = state.availableModels,
            modelsLoading = state.modelsLoading,
            modelsError = state.modelsError,
            maxTokens = state.maxTokens,
            summaryStep = state.summaryStep,
            lastUsage = state.lastUsage,
            onBack = { goBack() },
            onSaveKey = { key, onResult ->
                viewModel.verifyAndSaveApiKey(key) { result -> onResult(result) }
            },
            onClearKey = { viewModel.clearApiKey() },
            onToggleAlternative = { enabled ->
                viewModel.selectProvider(if (enabled) AiProvider.ALTERNATIVE else AiProvider.GIGACHAT)
            },
            onSaveAltKey = { key, onResult ->
                viewModel.verifyAndSaveAltApiKey(key) { result -> onResult(result) }
            },
            onClearAltKey = { viewModel.clearAltApiKey() },
            onSaveAltBaseUrl = { url -> viewModel.saveAltBaseUrl(url) },
            onSaveAltModel = { model -> viewModel.saveAltModel(model) },
            onRefreshAltModels = { viewModel.refreshAltModels() },
            onSelectModel = { model -> viewModel.selectModel(model) },
            onRefreshModels = { viewModel.refreshModels() },
            onMaxTokensChange = { tokens -> viewModel.selectMaxTokens(tokens) },
            onSummaryStepChange = { step -> viewModel.selectSummaryStep(step) },
            onSaveHistory = { callback -> viewModel.saveHistoryToDownloads(callback) },
            onLoadHistory = { callback -> viewModel.loadHistoryFromDownloads(callback) },
        )
    }
    }
}
