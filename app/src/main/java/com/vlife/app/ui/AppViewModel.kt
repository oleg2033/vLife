package com.vlife.app.ui

import android.app.Application
import android.util.Base64
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vlife.app.data.ACTIVE_HISTORY_MESSAGES
import com.vlife.app.data.AiProvider
import com.vlife.app.data.AppDatabase
import com.vlife.app.data.AvatarStore
import com.vlife.app.data.BUILT_IN_AUTHOR
import com.vlife.app.data.CONTINUE_NOTE
import com.vlife.app.data.Character
import com.vlife.app.data.ChatError
import com.vlife.app.data.GuestCommand
import com.vlife.app.data.GROUP_MODE_ADDRESSED
import com.vlife.app.data.GROUP_MODE_ORDER
import com.vlife.app.data.ReplySegment
import com.vlife.app.data.SceneSpeaker
import com.vlife.app.data.appendFactsToMemory
import com.vlife.app.data.cleanGuestReply
import com.vlife.app.data.compactDescription
import com.vlife.app.data.findGuestCharacter
import com.vlife.app.data.guestPrompt
import com.vlife.app.data.groupPrompt
import com.vlife.app.data.groupResponders
import com.vlife.app.data.groupRespondersOrHost
import com.vlife.app.data.historyForGroup
import com.vlife.app.data.isPassTurnReply
import com.vlife.app.data.historyForGuest
import com.vlife.app.data.nameAddressed
import com.vlife.app.data.participantSpeaker
import com.vlife.app.data.parseGuestCommand
import com.vlife.app.data.replySpeaker
import com.vlife.app.data.splitGuestReply
import com.vlife.app.data.ChatImageStore
import com.vlife.app.data.ChatMessage
import com.vlife.app.data.ChatResult
import com.vlife.app.data.HistoryBackup
import com.vlife.app.data.LorebookEntry
import com.vlife.app.data.LorebookEntryDraft
import com.vlife.app.data.MEMORY_FACTS_STEP
import com.vlife.app.data.MEMORY_SUMMARY_STEP
import com.vlife.app.data.PromptPreview
import com.vlife.app.data.ROLE_ASSISTANT
import com.vlife.app.data.ROLE_USER
import com.vlife.app.data.RandomCharacterGenerator
import com.vlife.app.data.SecureKeyStore
import com.vlife.app.data.TokenUsage
import com.vlife.app.data.buildPrompt
import com.vlife.app.data.buildPromptPreview
import com.vlife.app.data.parseExtractedFacts
import com.vlife.app.data.systemInstruction
import com.vlife.app.network.AiClient
import com.vlife.app.network.AiException
import com.vlife.app.network.GigaChatClient
import com.vlife.app.network.GenerationStoppedException
import com.vlife.app.network.GigaChatException
import com.vlife.app.network.OpenAiCompatibleClient
import com.vlife.app.network.drawCommandMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Результат проверки ключа API перед сохранением. */
sealed class KeyCheckResult {
    data object Valid : KeyCheckResult()
    data class Invalid(val message: String) : KeyCheckResult()
    data class NetworkError(val message: String) : KeyCheckResult()
}

data class AppUiState(
    val characters: List<Character> = emptyList(),
    val messages: List<ChatMessage> = emptyList(),
    val activeCharacterId: Long? = null,
    val messagesLoading: Boolean = false,
    val sendingIds: Set<Long> = emptySet(),
    val errors: Map<Long, ChatError> = emptyMap(),
    val hasApiKey: Boolean = false,
    /** Активный провайдер ответов; переключается только в настройках. */
    val provider: AiProvider = AiProvider.GIGACHAT,
    val hasAltApiKey: Boolean = false,
    val altBaseUrl: String = "",
    val altModel: String = "",
    val altModels: List<String> = emptyList(),
    val altModelsLoading: Boolean = false,
    val altModelsError: String? = null,
    val loaded: Boolean = false,
    val availableModels: List<String> = emptyList(),
    val selectedModel: String? = null,
    val modelsLoading: Boolean = false,
    val modelsError: String? = null,
    val lorebook: List<LorebookEntry> = emptyList(),
    val lorebookCharacterId: Long? = null,
    val maxTokens: Int = GigaChatClient.DEFAULT_MAX_TOKENS,
    /** Шаг автосводки памяти: сколько новых старых сообщений накапливается до обновления. */
    val summaryStep: Int = MEMORY_SUMMARY_STEP,
    val lastUsage: TokenUsage? = null,
    /** Персонаж, чей ответ сейчас печатается потоком. */
    val streamingCharacterId: Long? = null,
    val streamingText: String = "",
    val streamingSpeaker: String = "",
    val participants: List<Character> = emptyList(),
    /** Личные заметки участников текущего чата (id карточки → заметка). */
    val participantNotes: Map<Long, String> = emptyMap(),
    /** Участники текущего чата, которые стоят на паузе вне очереди. */
    val participantsPaused: Set<Long> = emptySet(),
    /** Черновики и прикреплённые картинки, сохранённые по персонажам. */
    val drafts: Map<Long, String> = emptyMap(),
    val pendingImages: Map<Long, String> = emptyMap(),
    /** Варианты последнего ответа персонажа. */
    val variantGroupId: Long = -1L,
    val variants: List<String> = emptyList(),
    val variantIndex: Int = 0,
    /** Предупреждение о ключе или настройках модели на главном экране. */
    val keyAlert: String? = null,
    /** Снимок запроса для экрана «Что уходит модели». */
    val promptPreview: PromptPreview? = null,
    val promptPreviewCharacterId: Long? = null,
)

class AppViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AppDatabase(application)
    private val keyStore = SecureKeyStore(application)
    private val gigaChatClient = GigaChatClient(application)
    private val openAiClient = OpenAiCompatibleClient()
    private val prefs = application.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)

    private val _uiState = MutableStateFlow(AppUiState())
    val uiState: StateFlow<AppUiState> = _uiState.asStateFlow()

    /** Не даёт двум автосохранениям одновременно писать один и тот же файл. */
    private val backupMutex = Mutex()

    /** Выполняет правки участников по одной, чтобы быстрые нажатия не терялись. */
    private val participantEditMutex = Mutex()

    /** Активные задачи ответа: нужны, чтобы «Стоп» сразу отменял запрос. */
    private val activeReplyJobs = java.util.concurrent.ConcurrentHashMap<Long, Job>()

    /** Персонажи, для которых пользователь нажал «Остановить ответ». */
    private val stopRequested: MutableSet<Long> =
        java.util.concurrent.ConcurrentHashMap.newKeySet()

    init {
        viewModelScope.launch {
            val (characters, hasKey, hasAltKey) = withContext(Dispatchers.IO) {
                // Чистим файлы изображений, оставшиеся без сообщений после прошлых запусков.
                ChatImageStore.deleteOrphans(application, db.getAllImagePaths())
                Triple(db.getCharacters(), keyStore.hasApiKey(), keyStore.hasAltApiKey())
            }
            val savedModel = prefs.getString(KEY_SELECTED_MODEL, null)
            val savedMaxTokens = prefs.getInt(KEY_MAX_TOKENS, GigaChatClient.DEFAULT_MAX_TOKENS)
                .coerceIn(GigaChatClient.MIN_MAX_TOKENS, GigaChatClient.MAX_MAX_TOKENS)
            val savedSummaryStep = prefs.getInt(KEY_SUMMARY_STEP, MEMORY_SUMMARY_STEP)
                .coerceIn(MIN_SUMMARY_STEP, MAX_SUMMARY_STEP)
            val provider = AiProvider.fromId(prefs.getString(KEY_PROVIDER, null))
            val altBaseUrl = prefs.getString(KEY_ALT_BASE_URL, "").orEmpty()
            _uiState.update {
                it.copy(
                    characters = characters,
                    hasApiKey = hasKey,
                    provider = provider,
                    hasAltApiKey = hasAltKey,
                    altBaseUrl = altBaseUrl,
                    altModel = prefs.getString(KEY_ALT_MODEL, "").orEmpty(),
                    selectedModel = savedModel,
                    maxTokens = savedMaxTokens,
                    summaryStep = savedSummaryStep,
                    lastUsage = readLastUsage(),
                    loaded = true,
                )
            }
            if (provider == AiProvider.ALTERNATIVE) {
                if (altBaseUrl.isBlank()) {
                    _uiState.update { it.copy(keyAlert = KEY_ALERT_ALT_SETUP) }
                } else {
                    refreshAltModels()
                }
            } else if (hasKey) {
                refreshModels()
            } else {
                _uiState.update { it.copy(keyAlert = KEY_ALERT_NO_GIGA) }
            }
        }
    }

    fun loadMessages(characterId: Long) {
        val sameCharacter = _uiState.value.activeCharacterId == characterId
        _uiState.update {
            it.copy(
                activeCharacterId = characterId,
                messages = if (sameCharacter) it.messages else emptyList(),
                messagesLoading = true,
            )
        }
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) { ensureGreeting(characterId) }
            val participantState = withContext(Dispatchers.IO) { loadParticipantState(characterId) }
            _uiState.update { state ->
                if (state.activeCharacterId != characterId) return@update state
                val canApply = characterId !in state.sendingIds || loaded.size >= state.messages.size
                state.copy(
                    messages = if (canApply) loaded else state.messages,
                    messagesLoading = false,
                    participants = participantState.characters,
                    participantNotes = participantState.notes,
                    participantsPaused = participantState.paused,
                )
            }
            refreshVariants(characterId)
            reloadCharacters()
        }
    }

    /** Сохраняет черновик сообщения для персонажа. */

    private data class ParticipantState(
        val characters: List<Character>,
        val notes: Map<Long, String>,
        val paused: Set<Long>,
    )

    private fun loadParticipantState(chatId: Long): ParticipantState {
        val rows = db.getParticipants(chatId)
        val characters = rows
            .mapNotNull { participant -> db.getCharacter(participant.characterId) }
            .filter { it.id != chatId }
        return ParticipantState(
            characters = characters,
            notes = rows.associate { it.characterId to it.note },
            paused = rows.filter { !it.inQueue }.map { it.characterId }.toSet(),
        )
    }

    private fun updateParticipantsState(chatId: Long, state: ParticipantState?) {
        if (state == null) return
        _uiState.update { ui ->
            if (ui.activeCharacterId == chatId) {
                ui.copy(
                    participants = state.characters,
                    participantNotes = state.notes,
                    participantsPaused = state.paused,
                )
            } else {
                ui
            }
        }
    }

    fun addParticipant(chatId: Long, characterId: Long) {
        viewModelScope.launch {
            val updated = participantEditMutex.withLock {
                try {
                    withContext(Dispatchers.IO) {
                        val current = db.getParticipantCharacters(chatId).map { it.id }
                        if (characterId in current || characterId == chatId) return@withContext null
                        val next = current + characterId
                        if (!db.replaceParticipants(chatId, next)) return@withContext null
                        loadParticipantState(chatId)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
            updateParticipantsState(chatId, updated)
            if (updated != null) {
                reloadCharacters()
                autoBackupIfAllowed()
            }
        }
    }

    fun removeParticipant(chatId: Long, characterId: Long) {
        viewModelScope.launch {
            val updated = participantEditMutex.withLock {
                try {
                    withContext(Dispatchers.IO) {
                        val current = db.getParticipantCharacters(chatId).map { it.id }
                        val next = current - characterId
                        if (next == current) return@withContext null
                        if (!db.replaceParticipants(chatId, next)) return@withContext null
                        loadParticipantState(chatId)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
            updateParticipantsState(chatId, updated)
            if (updated != null) {
                reloadCharacters()
                autoBackupIfAllowed()
            }
        }
    }

    fun moveParticipant(chatId: Long, characterId: Long, delta: Int) {
        viewModelScope.launch {
            val updated = participantEditMutex.withLock {
                try {
                    withContext(Dispatchers.IO) {
                        val current = db.getParticipantCharacters(chatId).map { it.id }
                        val index = current.indexOf(characterId)
                        if (index < 0) return@withContext null
                        val target = (index + delta).coerceIn(0, current.lastIndex)
                        if (target == index) return@withContext null
                        val next = current.toMutableList().apply { add(target, removeAt(index)) }
                        if (!db.replaceParticipants(chatId, next)) return@withContext null
                        loadParticipantState(chatId)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
            updateParticipantsState(chatId, updated)
            if (updated != null) {
                reloadCharacters()
                autoBackupIfAllowed()
            }
        }
    }

    /** Переставляет участника на новую позицию (для перетаскивания). */
    fun moveParticipantTo(chatId: Long, characterId: Long, targetIndex: Int) {
        viewModelScope.launch {
            val updated = participantEditMutex.withLock {
                try {
                    withContext(Dispatchers.IO) {
                        val current = db.getParticipantCharacters(chatId).map { it.id }
                        val index = current.indexOf(characterId)
                        if (index < 0) return@withContext null
                        val target = targetIndex.coerceIn(0, current.lastIndex)
                        if (target == index) return@withContext null
                        val next = current.toMutableList().apply { add(target, removeAt(index)) }
                        if (!db.replaceParticipants(chatId, next)) return@withContext null
                        loadParticipantState(chatId)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
            updateParticipantsState(chatId, updated)
            if (updated != null) {
                reloadCharacters()
                autoBackupIfAllowed()
            }
        }
    }

    /** Ставит участника в очередь или на паузу (пауза не удаляет его из чата). */
    fun setParticipantInQueue(chatId: Long, characterId: Long, inQueue: Boolean) {
        viewModelScope.launch {
            val updated = participantEditMutex.withLock {
                try {
                    withContext(Dispatchers.IO) {
                        if (!db.setParticipantInQueue(chatId, characterId, inQueue)) return@withContext null
                        loadParticipantState(chatId)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
            updateParticipantsState(chatId, updated)
            if (updated != null) autoBackupIfAllowed()
        }
    }

    /** Сохраняет личную заметку участника для его ответов. */
    fun saveParticipantNote(chatId: Long, characterId: Long, note: String) {
        viewModelScope.launch {
            val updated = participantEditMutex.withLock {
                try {
                    withContext(Dispatchers.IO) {
                        if (!db.updateParticipantNote(chatId, characterId, note)) return@withContext null
                        loadParticipantState(chatId)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
            updateParticipantsState(chatId, updated)
            if (updated != null) autoBackupIfAllowed()
        }
    }

    fun setGroupMode(chatId: Long, mode: String) {
        viewModelScope.launch {
            val saved = participantEditMutex.withLock {
                try {
                    withContext(Dispatchers.IO) { db.updateGroupMode(chatId, mode) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    false
                }
            }
            if (saved) reloadCharacters()
        }
    }

    /** Сколько участников отвечают за один ход; 0 — все. */
    fun setGroupRoundLimit(chatId: Long, limit: Int) {
        viewModelScope.launch {
            val saved = participantEditMutex.withLock {
                try {
                    withContext(Dispatchers.IO) { db.updateGroupRoundLimit(chatId, limit) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    false
                }
            }
            if (saved) {
                reloadCharacters()
                autoBackupIfAllowed()
            }
        }
    }
    fun updateDraft(characterId: Long, text: String) {
        _uiState.update { state ->
            if (text.isEmpty()) {
                state.copy(drafts = state.drafts - characterId)
            } else {
                state.copy(drafts = state.drafts + (characterId to text))
            }
        }
    }

    /** Сохраняет или убирает прикреплённое изображение для персонажа. */
    fun setPendingImage(characterId: Long, path: String?) {
        _uiState.update { state ->
            if (path.isNullOrBlank()) {
                state.copy(pendingImages = state.pendingImages - characterId)
            } else {
                state.copy(pendingImages = state.pendingImages + (characterId to path))
            }
        }
    }

    fun sendMessage(characterId: Long, text: String, imagePath: String? = null) {
        val content = text.trim()
        val image = imagePath?.trim().orEmpty()
        if ((content.isEmpty() && image.isEmpty()) || characterId in _uiState.value.sendingIds) return
        stopRequested.remove(characterId)

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    sendingIds = it.sendingIds + characterId,
                    errors = it.errors - characterId,
                )
            }

            val guestCommand = if (image.isEmpty()) parseGuestCommand(content) else null
            if (guestCommand != null) {
                if (handleGuestCommand(characterId, content, guestCommand)) {
                    requestReply(characterId)
                }
                return@launch
            }

            val insertedId = try {
                withContext(Dispatchers.IO) {
                    db.insertMessage(characterId, ROLE_USER, content, imagePath = image)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }

            if (insertedId == null) {
                fail(characterId, ChatError("Не удалось сохранить сообщение на устройстве. Повторите попытку."))
                return@launch
            }

            refreshMessagesIfActive(characterId)
            reloadCharacters()
            requestReply(characterId)
        }
    }

    /**
     * Выполняет OOC-команду гостя: подключает существующего персонажа
     * или убирает гостя из сцены. В чат добавляется короткое подтверждение.
     * Возвращает true, если теперь нужно сразу запросить ответ модели за гостя.
     */
    private suspend fun handleGuestCommand(characterId: Long, text: String, command: GuestCommand): Boolean {
        val pendingReply = command is GuestCommand.Connect && command.replyNow
        var done = false
        var notice: String? = null
        var finished = true
        try {
            withContext(Dispatchers.IO) {
                db.insertMessage(characterId, ROLE_USER, text)
                val current = db.getCharacter(characterId)
                if (current == null) {
                    notice = "Персонаж не найден."
                } else when (command) {
                    is GuestCommand.Connect -> {
                        val guest = findGuestCharacter(db.getCharacters(), command.name, excludeId = characterId)
                        if (guest == null) {
                            notice = "Персонаж «${command.name.trim()}» не найден. Проверьте имя на главном экране."
                        } else {
                            val description = listOf(guest.slogan.trim(), compactDescription(guest.description))
                                .filter { it.isNotBlank() }
                                .joinToString(" ")
                            val saved = db.updateGuest(
                                characterId = characterId,
                                guestName = guest.name,
                                guestAliases = command.aliases,
                                guestDescription = description,
                            )
                            if (saved) {
                                done = true
                                if (!pendingReply) {
                                    notice = "Гость ${guest.name} подключён к сцене. Теперь он может отвечать в чате."
                                }
                            } else {
                                notice = "Не удалось подключить гостя. Повторите попытку."
                            }
                        }
                    }
                    GuestCommand.Disconnect -> {
                        val oldName = current.guestName.trim()
                        val saved = db.updateGuest(
                            characterId = characterId,
                            guestName = "",
                            guestAliases = emptyList(),
                            guestDescription = "",
                        )
                        done = saved
                        notice = when {
                            !saved -> "Не удалось отключить гостя. Повторите попытку."
                            oldName.isNotEmpty() -> "Гость $oldName отключён от сцены."
                            else -> "В сцене нет гостя."
                        }
                    }
                }
                val textNotice = notice
                if (textNotice != null) {
                    db.insertMessage(characterId, ROLE_ASSISTANT, textNotice)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            finished = false
            done = false
            notice = null
        }
        if (!finished) {
            _uiState.update { state -> state.copy(sendingIds = state.sendingIds - characterId) }
            fail(characterId, ChatError("Не удалось выполнить команду. Повторите попытку."))
            return false
        }
        if (pendingReply && done) {
            // sendingIds остаётся: requestReply сам снимет флаг по завершении ответа.
            refreshMessagesIfActive(characterId)
            reloadCharacters()
            return true
        }
        _uiState.update { state ->
            state.copy(
                sendingIds = state.sendingIds - characterId,
                errors = if (notice == null) state.errors else state.errors - characterId,
            )
        }
        refreshMessagesIfActive(characterId)
        reloadCharacters()
        autoBackupIfAllowed()
        return false
    }

    fun retry(characterId: Long) {
        if (characterId in _uiState.value.sendingIds) return
        stopRequested.remove(characterId)
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    sendingIds = it.sendingIds + characterId,
                    errors = it.errors - characterId,
                )
            }
            requestReply(characterId)
        }
    }

    /**
     * Удаляет последний ответ персонажа и просит модель написать новый вариант.
     */
    fun regenerate(characterId: Long) {
        if (characterId in _uiState.value.sendingIds) return
        stopRequested.remove(characterId)
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    sendingIds = it.sendingIds + characterId,
                    errors = it.errors - characterId,
                )
            }
            var regenerateSpeakerId: Long? = null
            try {
                val result = withContext(Dispatchers.IO) {
                    val existing = db.getMessages(characterId)
                    val last = existing.lastOrNull()
                    var speakerId: Long? = null
                    if (last != null && !last.isUser) {
                        val prevUser = existing.lastOrNull { it.isUser && it.id < last.id }
                        db.addVariant(characterId, prevUser?.id ?: -1L, last.content)
                        val participants = db.getParticipantCharacters(characterId, queuedOnly = true)
                        if (participants.isNotEmpty()) {
                            val deleted = db.deleteLastAssistantMessageInfo(characterId)
                            val stored = deleted?.speakerId?.takeIf { it != 0L }
                            val fromPrefix = participantSpeaker(participants, deleted?.content.orEmpty())?.id
                            speakerId = stored ?: fromPrefix
                        } else {
                            db.deleteLastAssistantMessage(characterId)
                        }
                    }
                    speakerId to db.getMessages(characterId)
                }
                regenerateSpeakerId = result.first
                val messages = result.second
                _uiState.update { state ->
                    if (state.activeCharacterId == characterId) state.copy(messages = messages) else state
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                fail(characterId, ChatError("Не удалось обновить ответ. Повторите попытку."))
                return@launch
            }
            requestReply(characterId, regenerateSpeakerId = regenerateSpeakerId)
        }
    }

    /** Останавливает печатающийся ответ сразу: запрос к модели отменяется. */
    fun stopGeneration(characterId: Long) {
        if (characterId in _uiState.value.sendingIds) {
            stopRequested.add(characterId)
            activeReplyJobs[characterId]?.cancel()
        }
    }

    /** Просит модель продолжить последний ответ персонажа с места остановки. */
    fun continueReply(characterId: Long) {
        if (characterId in _uiState.value.sendingIds) return
        stopRequested.remove(characterId)
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    sendingIds = it.sendingIds + characterId,
                    errors = it.errors - characterId,
                )
            }
            requestReply(characterId, continueMode = true)
        }
    }

    /**
     * Начинает новый чат с персонажем: очищает переписку и оставляет приветствие.
     */
    fun newChat(characterId: Long, onFinished: (Boolean) -> Unit = {}) {
        if (characterId in _uiState.value.sendingIds) {
            onFinished(false)
            return
        }
        viewModelScope.launch {
            val messages = try {
                withContext(Dispatchers.IO) {
                    db.clearChat(characterId)
                    db.getMessages(characterId)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                onFinished(false)
                return@launch
            }
            _uiState.update { state ->
                if (state.activeCharacterId == characterId) {
                    state.copy(
                        messages = messages,
                        errors = state.errors - characterId,
                    )
                } else {
                    state
                }
            }
            refreshVariants(characterId)
            reloadCharacters()
            onFinished(true)
        }
    }

    /**
     * Удаляет сообщение из чата. Файл изображения пока не удаляется:
     * пользователь может отменить удаление. Лишние файлы чистятся при запуске.
     */
    fun deleteMessage(characterId: Long, messageId: Long, onDeleted: (ChatMessage?) -> Unit = {}) {
        if (characterId in _uiState.value.sendingIds) {
            onDeleted(null)
            return
        }
        viewModelScope.launch {
            var deleted: ChatMessage? = null
            try {
                deleted = withContext(Dispatchers.IO) {
                    val message = db.getMessage(messageId)
                    if (message != null && message.characterId == characterId && db.deleteMessage(messageId)) {
                        message
                    } else {
                        null
                    }
                }
                if (deleted != null) refreshChatAfterEdit(characterId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                fail(characterId, ChatError("Не удалось удалить сообщение. Повторите попытку."))
            }
            onDeleted(deleted)
        }
    }

    /** Возвращает удалённое сообщение на место (отмена удаления). */
    fun restoreMessage(characterId: Long, message: ChatMessage) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (db.getCharacter(characterId) != null) db.restoreMessage(message)
                }
                refreshChatAfterEdit(characterId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                fail(characterId, ChatError("Не удалось восстановить сообщение. Повторите попытку."))
            }
        }
    }

    /** Переключает последний ответ персонажа на другой сохранённый вариант. */
    fun selectVariant(characterId: Long, messageId: Long, content: String) {
        if (characterId in _uiState.value.sendingIds) return
        viewModelScope.launch {
            try {
                val state = _uiState.value
                withContext(Dispatchers.IO) {
                    val message = db.getMessage(messageId)
                    if (message != null && message.characterId == characterId) {
                        state.variants.forEach { db.addVariant(characterId, state.variantGroupId, it) }
                        db.updateMessageContent(messageId, content)
                    }
                }
                refreshChatAfterEdit(characterId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                fail(characterId, ChatError("Не удалось сменить вариант ответа. Повторите попытку."))
            }
        }
    }

    /** Меняет текст сообщения. */
    fun editMessage(characterId: Long, messageId: Long, newContent: String) {
        val content = newContent.trim()
        if (content.isEmpty() || characterId in _uiState.value.sendingIds) return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val message = db.getMessage(messageId)
                    if (message != null && message.characterId == characterId) {
                        db.updateMessageContent(messageId, content)
                    }
                }
                refreshChatAfterEdit(characterId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                fail(characterId, ChatError("Не удалось изменить сообщение. Повторите попытку."))
            }
        }
    }

    /** Удаляет все ответы после выбранного сообщения (перемотка назад). */
    fun rewindToMessage(characterId: Long, messageId: Long) {
        if (characterId in _uiState.value.sendingIds) return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { db.deleteMessagesAfter(characterId, messageId) }
                refreshChatAfterEdit(characterId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                fail(characterId, ChatError("Не удалось перемотать чат. Повторите попытку."))
            }
        }
    }

    /** Начинает новый чат с выбранного сообщения: более ранние сообщения удаляются. */
    fun newChatFromMessage(characterId: Long, messageId: Long) {
        if (characterId in _uiState.value.sendingIds) return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { db.startNewChatFrom(characterId, messageId) }
                refreshChatAfterEdit(characterId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                fail(characterId, ChatError("Не удалось начать новый чат. Повторите попытку."))
            }
        }
    }

    /** Сохраняет оценку ответа: 1 — нравится, -1 — не нравится, 0 — сброс. */
    fun setMessageFeedback(characterId: Long, messageId: Long, value: Int) {
        val feedback = value.coerceIn(-1, 1)
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val message = db.getMessage(messageId)
                    if (message != null && message.characterId == characterId) {
                        db.updateMessageFeedback(messageId, feedback)
                    }
                }
                refreshMessagesIfActive(characterId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Оценка не критична: тихо игнорируем ошибку.
            }
        }
    }

    /** Сохраняет начальную сцену чата: место, положение персонажей, время действия. */
    fun saveScene(characterId: Long, scene: String) {
        viewModelScope.launch {
            val updated = try {
                withContext(Dispatchers.IO) { db.updateScene(characterId, scene) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (updated) {
                reloadCharacters()
                autoBackupIfAllowed()
            }
        }
    }

    /** Удаляет ключ API с устройства. */
    fun clearApiKey() {
        viewModelScope.launch {
            val cleared = try {
                withContext(Dispatchers.IO) {
                    keyStore.clearApiKey()
                    gigaChatClient.invalidateToken()
                }
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (cleared) {
                _uiState.update {
                    it.copy(
                        hasApiKey = false,
                        availableModels = emptyList(),
                        modelsError = null,
                        keyAlert = if (it.provider == AiProvider.GIGACHAT) KEY_ALERT_NO_GIGA else it.keyAlert,
                    )
                }
            }
        }
    }

    /** Закрепляет или открепляет сообщение. */
    fun setMessagePinned(characterId: Long, messageId: Long, pinned: Boolean) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val message = db.getMessage(messageId)
                    if (message != null && message.characterId == characterId) {
                        db.setMessagePinned(messageId, pinned)
                    }
                }
                refreshChatAfterEdit(characterId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Тихо игнорируем: закрепление не критично.
            }
        }
    }

    /** Сохраняет историю всех чатов в Download/vLife/vlife-history.json. */
    fun saveHistoryToDownloads(onFinished: (Boolean, String) -> Unit) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                HistoryBackup.save(getApplication(), db)
            }
            result.fold(
                onSuccess = { file ->
                    onFinished(true, "История сохранена: ${file.absolutePath}")
                },
                onFailure = { error ->
                    onFinished(false, error.message ?: "Не удалось сохранить историю.")
                },
            )
        }
    }

    /** Загружает историю из Download/vLife/vlife-history.json. */
    fun loadHistoryFromDownloads(onFinished: (Boolean, String) -> Unit) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                HistoryBackup.load(getApplication(), db)
            }
            result.fold(
                onSuccess = { summary ->
                    reloadCharacters()
                    val activeId = _uiState.value.activeCharacterId
                    if (activeId != null) {
                        val messages = withContext(Dispatchers.IO) { db.getMessages(activeId) }
                        _uiState.update { state ->
                            if (state.activeCharacterId == activeId) {
                                state.copy(messages = messages, errors = state.errors - activeId)
                            } else {
                                state
                            }
                        }
                    }
                    refreshVariants(activeId ?: -1L)
                    onFinished(
                        true,
                        "История загружена: добавлено ${summary.added}, обновлено ${summary.updated}.",
                    )
                },
                onFailure = { error ->
                    onFinished(false, error.message ?: "Не удалось загрузить историю.")
                },
            )
        }
    }

    fun saveCharacter(
        id: Long?,
        name: String,
        slogan: String,
        description: String,
        greeting: String,
        avatar: String,
        author: String,
        lorebook: List<LorebookEntryDraft>? = null,
        examples: String = "",
        postHistory: String = "",
        userName: String = "",
        userPersona: String = "",
        altGreetings: List<String>? = null,
        guestName: String = "",
        guestAliases: List<String> = emptyList(),
        guestDescription: String = "",
        onFinished: (Boolean) -> Unit,
    ) {
        val appContext = getApplication<Application>()
        viewModelScope.launch {
            val success = try {
                withContext(Dispatchers.IO) {
                    val isPhoto = AvatarStore.isLocalPath(avatar)
                    if (id == null) {
                        val newId = db.insertCustomCharacter(
                            name = name,
                            slogan = slogan,
                            description = description,
                            greeting = greeting,
                            avatar = if (isPhoto) "" else avatar,
                            author = author.ifBlank { BUILT_IN_AUTHOR },
                            lorebook = lorebook.orEmpty(),
                            examples = examples,
                            postHistory = postHistory,
                            userName = userName,
                            userPersona = userPersona,
                            altGreetings = altGreetings.orEmpty(),
                            guestName = guestName,
                            guestAliases = guestAliases,
                            guestDescription = guestDescription,
                        )
                        if (isPhoto) {
                            val finalPath = AvatarStore.finalize(appContext, avatar, newId)
                            db.updateAvatar(newId, finalPath ?: "✨")
                        }
                        true
                    } else {
                        val oldAvatar = db.getCharacter(id)?.avatar
                        val finalAvatar = if (isPhoto) {
                            AvatarStore.finalize(appContext, avatar, id) ?: "✨"
                        } else {
                            avatar
                        }
                        val updated = db.updateCustomCharacter(
                            id = id,
                            name = name,
                            slogan = slogan,
                            description = description,
                            greeting = greeting,
                            avatar = finalAvatar,
                            author = author.ifBlank { BUILT_IN_AUTHOR },
                            lorebook = lorebook,
                            examples = examples,
                            postHistory = postHistory,
                            userName = userName,
                            userPersona = userPersona,
                            altGreetings = altGreetings,
                            guestName = guestName,
                            guestAliases = guestAliases,
                            guestDescription = guestDescription,
                        )
                        if (updated && AvatarStore.isLocalPath(oldAvatar.orEmpty())) {
                            val oldFile = AvatarStore.fileFromPath(oldAvatar.orEmpty())
                            val newFile = if (AvatarStore.isLocalPath(finalAvatar)) {
                                AvatarStore.fileFromPath(finalAvatar)
                            } else {
                                null
                            }
                            if (newFile == null || oldFile.absolutePath != newFile.absolutePath) {
                                AvatarStore.delete(oldAvatar)
                            }
                        }
                        updated
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }

            if (success) {
                reloadCharacters()
                if (id != null && lorebook != null) loadLorebook(id)
            }
            onFinished(success)
        }
    }

    fun deleteCharacter(id: Long, onFinished: (Boolean) -> Unit) {
        viewModelScope.launch {
            val deleted = try {
                withContext(Dispatchers.IO) {
                    val avatar = db.getCharacter(id)?.avatar
                    val ok = db.deleteCustomCharacter(id)
                    if (ok && AvatarStore.isLocalPath(avatar.orEmpty())) {
                        AvatarStore.delete(avatar)
                    }
                    ok
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }

            if (deleted) {
                val characters = withContext(Dispatchers.IO) {
                    ChatImageStore.deleteOrphans(getApplication(), db.getAllImagePaths())
                    db.getCharacters()
                }
                _uiState.update { state ->
                    val wasActive = state.activeCharacterId == id
                    state.copy(
                        characters = characters,
                        messages = if (wasActive) emptyList() else state.messages,
                        activeCharacterId = if (wasActive) null else state.activeCharacterId,
                        sendingIds = state.sendingIds - id,
                        errors = state.errors - id,
                        lorebook = if (state.lorebookCharacterId == id) emptyList() else state.lorebook,
                        lorebookCharacterId = if (state.lorebookCharacterId == id) null else state.lorebookCharacterId,
                        drafts = state.drafts - id,
                        pendingImages = state.pendingImages - id,
                        streamingCharacterId = if (state.streamingCharacterId == id) null else state.streamingCharacterId,
                        streamingText = if (state.streamingCharacterId == id) "" else state.streamingText,
                        streamingSpeaker = if (state.streamingCharacterId == id) "" else state.streamingSpeaker,
                        participants = if (wasActive) emptyList() else state.participants.filter { it.id != id },
                        variants = if (wasActive) emptyList() else state.variants,
                        variantIndex = if (wasActive) 0 else state.variantIndex,
                    )
                }
            }
            onFinished(deleted)
        }
    }

    /**
     * Проверяет ключ Гигачат до сохранения: формат, затем запрос токена в OAuth.
     * Ключ сохраняется в шифрованном хранилище только после успешной проверки.
     */
    fun verifyAndSaveApiKey(rawKey: String, onFinished: (KeyCheckResult) -> Unit) {
        val normalized = normalizeApiKey(rawKey)
        viewModelScope.launch {
            val formatError = validateGigaChatKeyFormat(normalized)
            if (formatError != null) {
                onFinished(KeyCheckResult.Invalid("Ключ не подошёл. $formatError"))
                return@launch
            }
            try {
                withContext(Dispatchers.IO) { gigaChatClient.verifyKey(normalized) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AiException) {
                val result = if (e.isNetwork) {
                    KeyCheckResult.NetworkError("Нет связи. Проверьте интернет и повторите.")
                } else {
                    KeyCheckResult.Invalid("Ключ не подошёл. ${e.message ?: "Проверьте ключ в настройках."}")
                }
                onFinished(result)
                return@launch
            } catch (_: Exception) {
                onFinished(KeyCheckResult.NetworkError("Нет связи. Проверьте интернет и повторите."))
                return@launch
            }
            val saved = try {
                withContext(Dispatchers.IO) { keyStore.saveApiKey(normalized) }
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (!saved) {
                onFinished(KeyCheckResult.Invalid("Ключ верный, но сохранить его не удалось. Повторите попытку."))
                return@launch
            }
            _uiState.update { it.copy(hasApiKey = true) }
            refreshModels()
            onFinished(KeyCheckResult.Valid)
        }
    }

    /**
     * Проверяет и сохраняет ключ альтернативного провайдера.
     * Ключ может быть пустым для локального сервера вроде Ollama.
     */
    fun verifyAndSaveAltApiKey(rawKey: String, onFinished: (KeyCheckResult) -> Unit) {
        val normalized = rawKey.trim()
        val baseUrl = _uiState.value.altBaseUrl.trim()
        viewModelScope.launch {
            if (normalized.isNotEmpty()) {
                val formatError = validateAltKeyFormat(normalized)
                if (formatError != null) {
                    onFinished(KeyCheckResult.Invalid("Ключ не подошёл. $formatError"))
                    return@launch
                }
            }
            val baseError = when {
                baseUrl.isBlank() -> "Сначала укажите Base URL альтернативного провайдера."
                !baseUrl.startsWith("http://", ignoreCase = true) &&
                    !baseUrl.startsWith("https://", ignoreCase = true) ->
                    "Неверный Base URL. Адрес должен начинаться с http:// или https://."
                else -> null
            }
            if (baseError != null) {
                onFinished(KeyCheckResult.Invalid("Ключ не подошёл. $baseError"))
                return@launch
            }
            val models = try {
                withContext(Dispatchers.IO) { openAiClient.verifyKey(normalized, baseUrl) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AiException) {
                val result = if (e.isNetwork) {
                    KeyCheckResult.NetworkError("Нет связи. Проверьте интернет и Base URL в настройках.")
                } else {
                    KeyCheckResult.Invalid("Ключ не подошёл. ${e.message ?: "Проверьте ключ и Base URL в настройках."}")
                }
                onFinished(result)
                return@launch
            } catch (_: Exception) {
                onFinished(KeyCheckResult.NetworkError("Нет связи. Проверьте интернет и Base URL в настройках."))
                return@launch
            }
            val saved = try {
                withContext(Dispatchers.IO) { keyStore.saveAltApiKey(normalized) }
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (!saved) {
                onFinished(KeyCheckResult.Invalid("Ключ верный, но сохранить его не удалось. Повторите попытку."))
                return@launch
            }
            _uiState.update { state ->
                state.copy(
                    hasAltApiKey = normalized.isNotEmpty(),
                    altModels = if (models.isNotEmpty()) models else state.altModels,
                    altModelsError = null,
                )
            }
            onFinished(KeyCheckResult.Valid)
        }
    }

    /** Удаляет ключ альтернативного провайдера с устройства. */
    fun clearAltApiKey() {
        viewModelScope.launch {
            val cleared = try {
                withContext(Dispatchers.IO) { keyStore.clearAltApiKey() }
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (cleared) {
                _uiState.update { it.copy(hasAltApiKey = false, altModels = emptyList(), altModelsError = null) }
            }
        }
    }

    /** Локальная проверка формата ключа альтернативного провайдера. */
    private fun validateAltKeyFormat(key: String): String? {
        if (key.length < 8) return "Ключ слишком короткий. Скопируйте ключ целиком."
        if (key.any { it.code !in 33..126 }) {
            return "Ключ содержит недопустимые символы. Скопируйте его ещё раз."
        }
        return null
    }

    /** Сохраняет Base URL альтернативного провайдера. */
    fun saveAltBaseUrl(value: String) {
        val normalized = value.trim()
        prefs.edit().putString(KEY_ALT_BASE_URL, normalized).apply()
        _uiState.update { state ->
            val changed = state.altBaseUrl != normalized
            state.copy(
                altBaseUrl = normalized,
                altModels = if (changed) emptyList() else state.altModels,
                altModelsError = if (changed) null else state.altModelsError,
            )
        }
    }

    /** Сохраняет введённое имя модели альтернативного провайдера. */
    fun saveAltModel(value: String) {
        val normalized = value.trim()
        prefs.edit().putString(KEY_ALT_MODEL, normalized).apply()
        _uiState.update { it.copy(altModel = normalized) }
    }

    /** Строго переключает провайдера для всех чатов (только из настроек). */
    fun selectProvider(provider: AiProvider) {
        prefs.edit().putString(KEY_PROVIDER, provider.id).apply()
        _uiState.update { it.copy(provider = provider) }
        val state = _uiState.value
        when (provider) {
            AiProvider.GIGACHAT -> when {
                !state.hasApiKey -> _uiState.update { it.copy(keyAlert = KEY_ALERT_NO_GIGA) }
                state.availableModels.isEmpty() -> refreshModels()
                else -> _uiState.update { it.copy(keyAlert = null) }
            }
            AiProvider.ALTERNATIVE -> when {
                state.altBaseUrl.isBlank() -> _uiState.update { it.copy(keyAlert = KEY_ALERT_ALT_SETUP) }
                state.altModels.isEmpty() -> refreshAltModels()
                else -> _uiState.update { it.copy(keyAlert = null) }
            }
        }
    }

    /** Сообщение для баннера на главном экране по ошибке подключения к модели. */
    private fun keyAlertFor(error: AiException): String = when {
        error.isNetwork -> KEY_ALERT_NETWORK
        error.needsApiKey -> KEY_ALERT_BAD_KEY
        else -> error.message ?: KEY_ALERT_GENERIC
    }

    /** Готовит снимок запроса к модели для экрана «Что уходит модели». */
    fun loadPromptPreview(characterId: Long) {
        viewModelScope.launch {
            val preview = withContext(Dispatchers.IO) {
                val character = db.getCharacter(characterId) ?: return@withContext null
                val history = db.getMessages(characterId)
                val lorebook = db.getLorebook(characterId)
                character.buildPromptPreview(lorebook, history)
            }
            _uiState.update { it.copy(promptPreview = preview, promptPreviewCharacterId = characterId) }
        }
    }

    /** Загружает список моделей альтернативного провайдера из <Base URL>/models. */
    fun refreshAltModels() {
        if (_uiState.value.altModelsLoading) return
        viewModelScope.launch {
            val baseUrl = _uiState.value.altBaseUrl.trim()
            if (baseUrl.isBlank()) {
                _uiState.update {
                    it.copy(
                        altModelsLoading = false,
                        altModelsError = "Сначала укажите Base URL альтернативного провайдера.",
                        keyAlert = if (it.provider == AiProvider.ALTERNATIVE) KEY_ALERT_ALT_SETUP else it.keyAlert,
                    )
                }
                return@launch
            }
            val apiKey = withContext(Dispatchers.IO) { keyStore.getAltApiKey() }
            _uiState.update { it.copy(altModelsLoading = true, altModelsError = null) }
            try {
                val models = openAiClient.fetchModels(apiKey, baseUrl)
                _uiState.update {
                    it.copy(
                        altModels = models,
                        altModelsLoading = false,
                        altModelsError = null,
                        keyAlert = if (it.provider == AiProvider.ALTERNATIVE) null else it.keyAlert,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AiException) {
                val alert = keyAlertFor(e)
                _uiState.update {
                    it.copy(
                        altModelsLoading = false,
                        altModelsError = e.message ?: "Не удалось загрузить список моделей.",
                        keyAlert = if (it.provider == AiProvider.ALTERNATIVE) alert else it.keyAlert,
                    )
                }
            } catch (_: Exception) {
                _uiState.update {
                    it.copy(
                        altModelsLoading = false,
                        altModelsError = "Не удалось загрузить список моделей. Повторите попытку.",
                        keyAlert = if (it.provider == AiProvider.ALTERNATIVE) KEY_ALERT_GENERIC else it.keyAlert,
                    )
                }
            }
        }
    }

    /** Локальная проверка формата ключа Гигачат: строка Base64 без пробелов. */
    private fun validateGigaChatKeyFormat(key: String): String? {
        if (key.isEmpty()) return "Введите ключ API."
        if (key.length < 16) return "Ключ слишком короткий. Скопируйте ключ целиком."
        val padded = key + "=".repeat((4 - key.length % 4) % 4)
        val decoded = try {
            Base64.decode(padded, Base64.DEFAULT)
        } catch (_: IllegalArgumentException) {
            return "Неверный формат ключа. Ключ Гигачат должен быть строкой Base64 без пробелов и лишних символов."
        }
        if (decoded.size < 8) return "Ключ слишком короткий. Скопируйте ключ целиком."
        return null
    }

    /**
     * Создаёт случайного персонажа из мира живого (от микроба до дракона),
     * сохраняет его в базу и возвращает идентификатор.
     */
    fun createRandomCharacter(onFinished: (Long?) -> Unit) {
        viewModelScope.launch {
            val newId = try {
                withContext(Dispatchers.IO) {
                    val random = RandomCharacterGenerator.generate()
                    db.insertCustomCharacter(
                        name = random.name,
                        slogan = random.slogan,
                        description = random.description,
                        greeting = random.greeting,
                        avatar = random.avatar,
                        author = BUILT_IN_AUTHOR,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (newId != null) reloadCharacters()
            onFinished(newId)
        }
    }

    fun selectModel(model: String?) {
        val normalized = model?.trim()?.takeIf { it.isNotEmpty() }
        if (normalized == null) {
            prefs.edit().remove(KEY_SELECTED_MODEL).apply()
        } else {
            prefs.edit().putString(KEY_SELECTED_MODEL, normalized).apply()
        }
        _uiState.update { it.copy(selectedModel = normalized) }
    }

    /**
     * Меняет ограничение длины ответа (max_tokens) и сохраняет его в настройках.
     */
    fun selectMaxTokens(tokens: Int) {
        val clamped = tokens.coerceIn(GigaChatClient.MIN_MAX_TOKENS, GigaChatClient.MAX_MAX_TOKENS)
        prefs.edit().putInt(KEY_MAX_TOKENS, clamped).apply()
        _uiState.update { it.copy(maxTokens = clamped) }
    }

    /** Меняет шаг автосводки памяти (сколько новых старых сообщений копить до обновления). */
    fun selectSummaryStep(step: Int) {
        val clamped = step.coerceIn(MIN_SUMMARY_STEP, MAX_SUMMARY_STEP)
        prefs.edit().putInt(KEY_SUMMARY_STEP, clamped).apply()
        _uiState.update { it.copy(summaryStep = clamped) }
    }

    /**
     * Сохраняет вручную отредактированную память (сводку) диалога.
     */
    fun saveMemory(characterId: Long, summary: String, onFinished: (Boolean) -> Unit) {
        viewModelScope.launch {
            val success = try {
                withContext(Dispatchers.IO) { db.updateMemory(characterId, summary.trim()) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (success) reloadCharacters()
            onFinished(success)
        }
    }

    /**
     * Просит модель обновить сводку по старым сообщениям. onFinished получает
     * успех и текст ошибки (или null).
     */
    fun summarizeMemoryNow(characterId: Long, onFinished: (Boolean, String?) -> Unit) {
        viewModelScope.launch {
            var error: String? = null
            val success = try {
                withContext(Dispatchers.IO) {
                    val config = resolveConfig()
                    if (config.error != null) {
                        error = config.error.message
                        return@withContext false
                    }
                    val character = db.getCharacter(characterId)
                    if (character == null) {
                        error = "Персонаж не найден."
                        return@withContext false
                    }
                    val messages = db.getMessages(characterId)
                    val oldCount = messages.size - ACTIVE_HISTORY_MESSAGES
                    if (oldCount <= 0) {
                        error = "В чате пока мало сообщений: в каждый запрос уходят последние " +
                            "$ACTIVE_HISTORY_MESSAGES, а суммировать ещё нечего."
                        return@withContext false
                    }
                    val from = if (oldCount > character.memoryCovered) character.memoryCovered else 0
                    val chunk = messages.subList(from, oldCount)
                    val summary = clientFor(config.provider).summarizeMemory(
                        apiKey = config.apiKey,
                        existingMemory = character.memory,
                        messages = chunk,
                        model = config.model,
                        baseUrl = config.baseUrl,
                    )
                    db.updateMemory(characterId, summary.trim(), covered = oldCount)
                    true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AiException) {
                error = e.message ?: "Не удалось обновить сводку. Повторите попытку."
                false
            } catch (_: Exception) {
                error = "Не удалось обновить сводку. Повторите попытку."
                false
            }
            if (success) reloadCharacters()
            onFinished(success, error)
        }
    }

    /**
     * Загружает список доступных моделей Гигачат для меню выбора модели.
     */
    fun refreshModels() {
        if (_uiState.value.modelsLoading) return
        viewModelScope.launch {
            val apiKey = withContext(Dispatchers.IO) { keyStore.getApiKey() }
            if (apiKey.isBlank()) {
                _uiState.update {
                    it.copy(
                        modelsLoading = false,
                        modelsError = "Сначала сохраните ключ API в настройках.",
                        keyAlert = if (it.provider == AiProvider.GIGACHAT) KEY_ALERT_NO_GIGA else it.keyAlert,
                    )
                }
                return@launch
            }
            _uiState.update { it.copy(modelsLoading = true, modelsError = null) }
            try {
                val models = gigaChatClient.fetchModels(apiKey)
                _uiState.update {
                    it.copy(
                        availableModels = models,
                        modelsLoading = false,
                        modelsError = null,
                        keyAlert = if (it.provider == AiProvider.GIGACHAT) null else it.keyAlert,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AiException) {
                val alert = keyAlertFor(e)
                _uiState.update {
                    it.copy(
                        modelsLoading = false,
                        modelsError = e.message ?: "Не удалось загрузить список моделей.",
                        keyAlert = if (it.provider == AiProvider.GIGACHAT) alert else it.keyAlert,
                    )
                }
            } catch (_: Exception) {
                _uiState.update {
                    it.copy(
                        modelsLoading = false,
                        modelsError = "Не удалось загрузить список моделей. Повторите попытку.",
                        keyAlert = if (it.provider == AiProvider.GIGACHAT) KEY_ALERT_GENERIC else it.keyAlert,
                    )
                }
            }
        }
    }

    fun loadLorebook(characterId: Long) {
        _uiState.update { state ->
            state.copy(
                lorebookCharacterId = characterId,
                lorebook = if (state.lorebookCharacterId == characterId) state.lorebook else emptyList(),
            )
        }
        viewModelScope.launch {
            val entries = withContext(Dispatchers.IO) { db.getLorebook(characterId) }
            _uiState.update { state ->
                if (state.lorebookCharacterId == characterId) state.copy(lorebook = entries) else state
            }
        }
    }

    fun saveLorebookEntry(
        characterId: Long,
        entryId: Long?,
        draft: LorebookEntryDraft,
        onFinished: (Boolean) -> Unit,
    ) {
        viewModelScope.launch {
            val success = try {
                withContext(Dispatchers.IO) {
                    if (entryId == null) {
                        db.insertLorebookEntry(characterId, draft)
                    } else {
                        db.updateLorebookEntry(entryId, draft)
                    }
                    true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (success) refreshLorebook(characterId)
            onFinished(success)
        }
    }

    fun deleteLorebookEntry(characterId: Long, entryId: Long, onFinished: (Boolean) -> Unit) {
        viewModelScope.launch {
            val success = try {
                withContext(Dispatchers.IO) { db.deleteLorebookEntry(entryId) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (success) refreshLorebook(characterId)
            onFinished(success)
        }
    }

    /**
     * Добавляет записи Lorebook из JSON-файла к уже существующим.
     * Возвращает число добавленных записей или -1 при ошибке.
     */
    fun importLorebook(
        characterId: Long,
        drafts: List<LorebookEntryDraft>,
        onFinished: (Int) -> Unit,
    ) {
        viewModelScope.launch {
            val count = try {
                withContext(Dispatchers.IO) {
                    drafts.forEach { draft ->
                        db.insertLorebookEntry(characterId, draft)
                    }
                    drafts.size
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                -1
            }
            if (count > 0) refreshLorebook(characterId)
            onFinished(count)
        }
    }

    private suspend fun refreshLorebook(characterId: Long) {
        val entries = withContext(Dispatchers.IO) { db.getLorebook(characterId) }
        _uiState.update { state ->
            if (state.lorebookCharacterId == characterId) state.copy(lorebook = entries) else state
        }
    }

    private suspend fun requestReply(
        characterId: Long,
        continueMode: Boolean = false,
        regenerateSpeakerId: Long? = null,
    ) {
        val streamed = StringBuilder()
        var stopped = false
        val replyJob = currentCoroutineContext()[Job]
        if (replyJob != null) activeReplyJobs[characterId] = replyJob
        try {
            val config = resolveConfig()
            if (config.error != null) {
                fail(characterId, config.error)
                return
            }

            val (character, loadedHistory, lorebook) = withContext(Dispatchers.IO) {
                val loadedCharacter = db.getCharacter(characterId)
                Triple(
                    loadedCharacter,
                    if (loadedCharacter != null) db.getMessages(characterId) else emptyList(),
                    if (loadedCharacter != null) db.getLorebook(characterId) else emptyList(),
                )
            }
            if (character == null) {
                fail(characterId, ChatError("Персонаж не найден. Вернитесь к списку персонажей."))
                return
            }

            // Рисование по команде ((OOC: Make photo)) или ((OOC: Make pic)).
            val drawMode = drawCommandMode(loadedHistory.lastOrNull { it.isUser }?.content.orEmpty())
            val participants = withContext(Dispatchers.IO) {
                db.getParticipantCharacters(characterId, queuedOnly = true)
            }
            // Групповой чат: несколько участников отвечают отдельными запросами.
            if (drawMode == null && participants.isNotEmpty()) {
                _uiState.update { state ->
                    state.copy(streamingCharacterId = characterId, streamingText = "")
                }
                requestGroupReply(character, participants, lorebook, config, continueMode, regenerateSpeakerId)
                val updatedMessages = withContext(Dispatchers.IO) {
                    if (_uiState.value.activeCharacterId == characterId) db.getMessages(characterId) else null
                }
                val updatedParticipants = withContext(Dispatchers.IO) {
                    if (_uiState.value.activeCharacterId == characterId) db.getParticipantCharacters(characterId) else null
                }
                _uiState.update { state ->
                    val wasStreaming = state.streamingCharacterId == characterId
                    state.copy(
                        sendingIds = state.sendingIds - characterId,
                        errors = state.errors - characterId,
                        streamingCharacterId = if (wasStreaming) null else state.streamingCharacterId,
                        streamingText = if (wasStreaming) "" else state.streamingText,
                        streamingSpeaker = if (wasStreaming) "" else state.streamingSpeaker,
                        participants = if (updatedParticipants != null && state.activeCharacterId == characterId) {
                            updatedParticipants
                        } else {
                            state.participants
                        },
                        messages = if (updatedMessages != null && state.activeCharacterId == characterId) {
                            updatedMessages
                        } else {
                            state.messages
                        },
                    )
                }
                refreshVariants(characterId)
                reloadCharacters()
                maybeAutoSummarize(characterId, config)
                maybeExtractFacts(characterId, config)
                autoBackupIfAllowed()
                return
            }
            val reply: String
            val replyImagePath: String
            // Нужно ли после основного персонажа запросить отдельную реплику гостя.
            var guestFollowUp = false
            // Нужно ли после ответа гостя дать короткий ответ основному персонажу.
            var hostFollowUp = false
            if (drawMode != null) {
                _uiState.update { state ->
                    state.copy(streamingCharacterId = characterId, streamingText = "Рисую…")
                }
                val drawn = withContext(Dispatchers.IO) {
                    val gigaKey = keyStore.getApiKey().trim()
                    if (gigaKey.isEmpty()) {
                        throw GigaChatException(
                            "Рисование работает через GigaChat. Откройте настройки и сохраните ключ API Гигачат.",
                            needsApiKey = true,
                        )
                    }
                    val isPhoto = drawMode == "photo"
                    val contextPrompt = character.systemInstruction(lorebook, loadedHistory)
                    // Модель сама составляет задание для генератора изображений.
                    val task = gigaChatClient.composeImagePrompt(
                        apiKey = gigaKey,
                        characterContext = contextPrompt,
                        history = loadedHistory,
                        isPhoto = isPhoto,
                    )
                    val generated = gigaChatClient.generateImage(
                        apiKey = gigaKey,
                        characterStylePrompt = contextPrompt,
                        imageTask = task,
                        isPhoto = isPhoto,
                    )
                    val path = ChatImageStore.saveBytes(getApplication(), generated.bytes)
                        ?: throw GigaChatException("Не удалось сохранить изображение на устройстве. Повторите попытку.")
                    val caption = generated.caption.ifBlank {
                        if (isPhoto) "Вот, держи фото." else "Вот, держи рисунок."
                    }
                    Pair(caption, path)
                }
                if (characterId in stopRequested) throw GenerationStoppedException()
                reply = drawn.first
                replyImagePath = drawn.second
            } else {
                // Изображения из активной истории загружаются в хранилище Гигачат один раз.
                val history = if (config.provider == AiProvider.GIGACHAT) {
                    withContext(Dispatchers.IO) { uploadHistoryImages(config.apiKey, loadedHistory) }
                } else {
                    loadedHistory
                }
                _uiState.update { state ->
                    state.copy(streamingCharacterId = characterId, streamingText = "")
                }
                val onChunk: (String) -> Unit = { chunk ->
                    if (characterId in stopRequested) throw GenerationStoppedException()
                    streamed.append(chunk)
                    val text = streamed.toString()
                    _uiState.update { state ->
                        if (state.streamingCharacterId == characterId) state.copy(streamingText = text) else state
                    }
                }
                // Кто отвечает: основной персонаж, гость или оба (как в групповом чате).
                val speaker = replySpeaker(character, loadedHistory)
                val guestName = character.guestName.trim()
                val guestOnlyTurn = !continueMode && guestName.isNotEmpty() && speaker == SceneSpeaker.GUEST
                guestFollowUp = !continueMode && guestName.isNotEmpty() && speaker == SceneSpeaker.BOTH
                if (guestOnlyTurn) {
                    // Гость отвечает своим отдельным запросом со своей карточкой.
                    val guestReply = generateGuestReply(character, history, lorebook, config, onChunk)
                    recordUsage(guestReply.usage)
                    reply = "$guestName: ${guestReply.content}"
                    replyImagePath = ""
                    // После гостя коротко отвечает основной персонаж.
                    hostFollowUp = true
                } else {
                    val basePrompt = character.buildPrompt(lorebook, history)
                    val prompt = if (continueMode) {
                        basePrompt.copy(
                            tail = listOf(basePrompt.tail.trim(), CONTINUE_NOTE)
                                .filter { it.isNotBlank() }
                                .joinToString("\n\n"),
                        )
                    } else {
                        basePrompt
                    }
                    val result = if (config.provider == AiProvider.ALTERNATIVE) {
                        openAiClient.sendMessageStream(
                            apiKey = config.apiKey,
                            prompt = prompt,
                            history = history,
                            model = config.model,
                            maxTokens = _uiState.value.maxTokens,
                            baseUrl = config.baseUrl,
                            onChunk = onChunk,
                        )
                    } else {
                        gigaChatClient.sendMessageStream(
                            apiKey = config.apiKey,
                            prompt = prompt,
                            history = history,
                            model = config.model,
                            maxTokens = _uiState.value.maxTokens,
                            onChunk = onChunk,
                        )
                    }
                    recordUsage(result.usage)
                    reply = result.content
                    replyImagePath = ""
                }
            }

            withContext(Dispatchers.IO) {
                if (continueMode) {
                    // Продолжение дописывается в конец последнего ответа персонажа.
                    val last = db.getMessages(characterId).lastOrNull()
                    if (last != null && !last.isUser) {
                        val joined = last.content.trimEnd() + "\n" + reply.trimStart()
                        db.updateMessageContent(last.id, joined.trim())
                    } else {
                        db.insertMessage(characterId, ROLE_ASSISTANT, reply)
                    }
                } else {
                    var segments = splitGuestReply(reply, character)
                    // Если пользователь обращается к гостю, а модель забыла пометку имени,
                    // весь ответ считаем репликой гостя.
                    if (
                        segments.none { it.isGuest } &&
                        character.guestName.isNotBlank() &&
                        replySpeaker(character, loadedHistory) == SceneSpeaker.GUEST
                    ) {
                        segments = listOf(ReplySegment(true, "${character.guestName.trim()}: ${reply.trim()}"))
                    }
                    // Основной персонаж уже написал за гостя: отдельный запрос не нужен.
                    if (segments.any { it.isGuest }) guestFollowUp = false
                    // Основной персонаж уже ответил в этом ходе: отдельный ответ не нужен.
                    if (segments.any { !it.isGuest }) hostFollowUp = false
                    if (segments.isEmpty()) {
                        db.insertMessage(characterId, ROLE_ASSISTANT, reply, imagePath = replyImagePath)
                    } else {
                        segments.forEachIndexed { index, segment ->
                            db.insertMessage(
                                characterId,
                                ROLE_ASSISTANT,
                                segment.content,
                                imagePath = if (index == 0) replyImagePath else "",
                            )
                        }
                    }
                }
            }
            if (guestFollowUp) {
                // Гость отвечает вторым отдельным запросом со своей карточкой.
                val hostHistory = withContext(Dispatchers.IO) { db.getMessages(characterId) }
                val guestStreamed = StringBuilder()
                val guestPrefix = "${character.guestName.trim()}: "
                val guestChunk: (String) -> Unit = { chunk ->
                    if (characterId in stopRequested) throw GenerationStoppedException()
                    guestStreamed.append(chunk)
                    val text = guestPrefix + guestStreamed
                    _uiState.update { state ->
                        if (state.streamingCharacterId == characterId) state.copy(streamingText = text) else state
                    }
                }
                val guestReply = try {
                    generateGuestReply(character, hostHistory, lorebook, config, guestChunk)
                } catch (e: GenerationStoppedException) {
                    throw e
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Основной ответ уже сохранён: если гость не ответил, ошибку не показываем.
                    null
                }
                if (guestReply != null) {
                    recordUsage(guestReply.usage)
                    withContext(Dispatchers.IO) {
                        db.insertMessage(characterId, ROLE_ASSISTANT, guestPrefix + guestReply.content)
                    }
                }
            }
            if (hostFollowUp) {
                // Основной персонаж коротко отвечает на реплику гостя.
                val hostHistory = withContext(Dispatchers.IO) { db.getMessages(characterId) }
                val mainName = character.name.trim().ifBlank { "Персонаж" }
                val speakerName = character.guestName.trim()
                val requestHistory = hostHistory + ChatMessage(
                    id = -1,
                    characterId = characterId,
                    role = ROLE_USER,
                    content = "($speakerName только что ответил. Теперь ответь за $mainName одной короткой репликой — как ты реагируешь на его слова.)",
                    createdAt = 0,
                )
                val hostStreamed = StringBuilder()
                val hostChunk: (String) -> Unit = { chunk ->
                    if (characterId in stopRequested) throw GenerationStoppedException()
                    hostStreamed.append(chunk)
                    val text = hostStreamed.toString()
                    _uiState.update { state ->
                        if (state.streamingCharacterId == characterId) state.copy(streamingText = text) else state
                    }
                }
                try {
                    val hostPrompt = character.buildPrompt(
                        lorebook,
                        requestHistory,
                        speakerOverride = SceneSpeaker.MAIN,
                    )
                    val hostResult = if (config.provider == AiProvider.ALTERNATIVE) {
                        openAiClient.sendMessageStream(
                            apiKey = config.apiKey,
                            prompt = hostPrompt,
                            history = requestHistory,
                            model = config.model,
                            maxTokens = _uiState.value.maxTokens,
                            baseUrl = config.baseUrl,
                            onChunk = hostChunk,
                        )
                    } else {
                        gigaChatClient.sendMessageStream(
                            apiKey = config.apiKey,
                            prompt = hostPrompt,
                            history = requestHistory,
                            model = config.model,
                            maxTokens = _uiState.value.maxTokens,
                            onChunk = hostChunk,
                        )
                    }
                    recordUsage(hostResult.usage)
                    if (hostResult.content.isNotBlank()) {
                        withContext(Dispatchers.IO) {
                            splitGuestReply(hostResult.content, character)
                                .ifEmpty { listOf(ReplySegment(false, hostResult.content.trim())) }
                                .forEach { segment ->
                                    db.insertMessage(characterId, ROLE_ASSISTANT, segment.content)
                                }
                        }
                    }
                } catch (e: GenerationStoppedException) {
                    throw e
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Гость уже ответил: если основной персонаж не ответил, ошибку не показываем.
                }
            }
            val updatedMessages = withContext(Dispatchers.IO) {
                if (_uiState.value.activeCharacterId == characterId) db.getMessages(characterId) else null
            }

            _uiState.update { state ->
                val wasStreaming = state.streamingCharacterId == characterId
                state.copy(
                    sendingIds = state.sendingIds - characterId,
                    errors = state.errors - characterId,
                    streamingCharacterId = if (wasStreaming) null else state.streamingCharacterId,
                    streamingText = if (wasStreaming) "" else state.streamingText,
                    streamingSpeaker = if (wasStreaming) "" else state.streamingSpeaker,
                    messages = if (updatedMessages != null && state.activeCharacterId == characterId) {
                        updatedMessages
                    } else {
                        state.messages
                    },
                )
            }
            refreshVariants(characterId)
            reloadCharacters()
            // Если старых сообщений накопилось много, обновляем память в фоне.
            maybeAutoSummarize(characterId, config)
            // Раз в несколько сообщений выписываем новые факты в память.
            maybeExtractFacts(characterId, config)
            autoBackupIfAllowed()
        } catch (_: GenerationStoppedException) {
            stopped = true
        } catch (e: CancellationException) {
            if (characterId !in stopRequested) throw e
            stopped = true
        } catch (e: AiException) {
            fail(
                characterId,
                ChatError(
                    message = e.message ?: GENERIC_ERROR,
                    needsApiKey = e.needsApiKey,
                ),
            )
        } catch (_: Exception) {
            fail(characterId, ChatError(GENERIC_ERROR))
        } finally {
            stopRequested.remove(characterId)
            if (replyJob != null) activeReplyJobs.remove(characterId, replyJob)
            _uiState.update { state ->
                if (characterId in state.sendingIds) {
                    state.copy(sendingIds = state.sendingIds - characterId)
                } else {
                    state
                }
            }
        }
        if (stopped) {
            finishStoppedReply(characterId, streamed.toString().trim())
        }
    }

    /**
     * Групповой ответ: каждый участник отвечает своим отдельным запросом
     * со своей карточкой; общие сцена, память, лорбук и история.
     */
    private suspend fun requestGroupReply(
        host: Character,
        participants: List<Character>,
        lorebook: List<LorebookEntry>,
        config: ApiConfig,
        continueMode: Boolean,
        regenerateSpeakerId: Long? = null,
    ) {
        val chatId = host.id
        val extra = participants.filter { it.id != host.id }
        val initialHistory = withContext(Dispatchers.IO) { db.getMessages(chatId) }
        if (continueMode) {
            val fresh = withContext(Dispatchers.IO) {
                db.getParticipantCharacters(chatId, queuedOnly = true)
            }.filter { it.id != host.id }
            val last = initialHistory.lastOrNull()
            val speaker = if (last != null && !last.isUser) {
                participantSpeaker(fresh, last.content) ?: host
            } else {
                host
            }
            _uiState.update { state -> state.copy(streamingSpeaker = speaker.name, streamingText = "") }
            generateGroupSpeakerReply(
                chatId = chatId,
                speaker = speaker,
                host = host,
                participants = fresh,
                lorebook = lorebook,
                config = config,
                history = initialHistory,
                continueNote = true,
            )
            return
        }
        // Перегенерация в группе: новый ответ пишет только тот, чей ответ убрали.
        val responders = if (regenerateSpeakerId != null) {
            val fresh = withContext(Dispatchers.IO) {
                db.getParticipantCharacters(chatId, queuedOnly = true)
            }.filter { it.id != host.id }
            if (regenerateSpeakerId == host.id) {
                listOf(host)
            } else {
                listOfNotNull(fresh.firstOrNull { it.id == regenerateSpeakerId }) + listOf(host)
            }.take(1)
        } else {
            val all = groupRespondersOrHost(host, extra, initialHistory)
            // Лимит хода: сколько участников (включая основного) отвечают за раз.
            val limit = host.groupRoundLimit
            if (limit > 0) all.take(limit) else all
        }
        var spoke = false
        for (speaker in responders) {
            if (chatId in stopRequested) throw GenerationStoppedException()
            // Участников могли добавить, убрать или поставить на паузу, пока печатался ответ.
            val fresh = withContext(Dispatchers.IO) {
                db.getParticipantCharacters(chatId, queuedOnly = true)
            }.filter { it.id != host.id }
            val activeSpeaker = if (speaker.id == host.id) {
                host
            } else {
                fresh.firstOrNull { it.id == speaker.id } ?: continue
            }
            val history = withContext(Dispatchers.IO) { db.getMessages(chatId) }
            _uiState.update { state ->
                if (state.streamingCharacterId == chatId) {
                    state.copy(streamingSpeaker = activeSpeaker.name, streamingText = "")
                } else {
                    state
                }
            }
            generateGroupSpeakerReply(
                chatId = chatId,
                speaker = activeSpeaker,
                host = host,
                participants = fresh,
                lorebook = lorebook,
                config = config,
                history = history,
                continueNote = false,
            )
            spoke = true
        }
        // Все названные участники ушли из группы, пока шёл ответ: отвечает основной персонаж.
        if (!spoke && regenerateSpeakerId == null && chatId !in stopRequested) {
            val history = withContext(Dispatchers.IO) { db.getMessages(chatId) }
            _uiState.update { state ->
                if (state.streamingCharacterId == chatId) {
                    state.copy(streamingSpeaker = host.name, streamingText = "")
                } else {
                    state
                }
            }
            generateGroupSpeakerReply(
                chatId = chatId,
                speaker = host,
                host = host,
                participants = emptyList(),
                lorebook = lorebook,
                config = config,
                history = history,
                continueNote = false,
            )
        }
    }

    /**
     * Один ответ участника группового чата: отдельный запрос со своей карточкой.
     */
    private suspend fun generateGroupSpeakerReply(
        chatId: Long,
        speaker: Character,
        host: Character,
        participants: List<Character>,
        lorebook: List<LorebookEntry>,
        config: ApiConfig,
        history: List<ChatMessage>,
        continueNote: Boolean,
    ) {
        val extra = participants
        val labeled = historyForGroup(history, host, extra)
        val prepared = if (!continueNote && labeled.lastOrNull()?.isUser == false) {
            val prevName = participantSpeaker(extra, labeled.lastOrNull()?.content.orEmpty())?.name
                ?: host.name.trim().ifBlank { "Персонаж" }
            val speakerName = speaker.name.trim().ifBlank { "Персонаж" }
            labeled + ChatMessage(
                id = -1,
                characterId = chatId,
                role = ROLE_USER,
                content = "($prevName только что ответил. Теперь ответь за $speakerName одной короткой репликой — как ты реагируешь на его слова.)",
                createdAt = 0,
            )
        } else {
            labeled
        }
        val historyForModel = if (config.provider == AiProvider.GIGACHAT) {
            withContext(Dispatchers.IO) { uploadHistoryImages(config.apiKey, prepared) }
        } else {
            prepared
        }
        val speakerNote = withContext(Dispatchers.IO) { db.getParticipantNote(chatId, speaker.id) }
        var prompt = groupPrompt(
            speaker = speaker,
            host = host,
            participants = extra,
            lorebook = lorebook,
            history = prepared,
            speakerNote = speakerNote,
            allowPassTurn = !continueNote && extra.isNotEmpty(),
        )
        if (continueNote) {
            prompt = prompt.copy(
                tail = listOf(prompt.tail.trim(), CONTINUE_NOTE).filter { it.isNotBlank() }.joinToString("\n\n"),
            )
        }
        val streamed = StringBuilder()
        val onChunk: (String) -> Unit = { chunk ->
            if (chatId in stopRequested) throw GenerationStoppedException()
            streamed.append(chunk)
            val text = streamed.toString()
            _uiState.update { state ->
                if (state.streamingCharacterId == chatId && state.streamingSpeaker == speaker.name) {
                    state.copy(streamingText = text)
                } else {
                    state
                }
            }
        }
        fun save(partial: String) {
            val raw = partial.trim()
            if (raw.isEmpty()) return
            // Участник пропустил ход: реплика не сохраняется, очередь идёт дальше.
            if (!continueNote && isPassTurnReply(raw)) return
            val cleaned = cleanGuestReply(raw, speaker.name.trim()).ifBlank { raw }
            val isHost = speaker.id == host.id
            if (continueNote) {
                val last = db.getMessages(chatId).lastOrNull()
                if (last != null && !last.isUser) {
                    db.updateMessageContent(last.id, (last.content.trimEnd() + "\n" + cleaned).trim())
                    return
                }
            }
            db.insertMessage(
                chatId,
                ROLE_ASSISTANT,
                if (isHost) cleaned else "${speaker.name.trim()}: $cleaned",
                speakerId = speaker.id,
                speakerName = speaker.name.trim(),
            )
        }
        try {
            val result = if (config.provider == AiProvider.ALTERNATIVE) {
                openAiClient.sendMessageStream(
                    apiKey = config.apiKey,
                    prompt = prompt,
                    history = historyForModel,
                    model = config.model,
                    maxTokens = _uiState.value.maxTokens,
                    baseUrl = config.baseUrl,
                    onChunk = onChunk,
                )
            } else {
                gigaChatClient.sendMessageStream(
                    apiKey = config.apiKey,
                    prompt = prompt,
                    history = historyForModel,
                    model = config.model,
                    maxTokens = _uiState.value.maxTokens,
                    onChunk = onChunk,
                )
            }
            recordUsage(result.usage)
            if (continueNote || !isPassTurnReply(result.content)) {
                withContext(Dispatchers.IO) { save(result.content) }
            }
        } catch (e: GenerationStoppedException) {
            withContext(NonCancellable) { withContext(Dispatchers.IO) { save(streamed.toString()) } }
            throw e
        } catch (e: CancellationException) {
            if (chatId in stopRequested) {
                withContext(NonCancellable) { withContext(Dispatchers.IO) { save(streamed.toString()) } }
            }
            throw e
        }
    }

    /**
     * Отдельный запрос к модели за гостя сцены, как в групповом чате Character AI:
     * у гостя своя карточка, свой системный запрос и общая история переписки.
     */
    private suspend fun generateGuestReply(
        host: Character,
        history: List<ChatMessage>,
        lorebook: List<LorebookEntry>,
        config: ApiConfig,
        onChunk: (String) -> Unit,
    ): ChatResult {
        val guestName = host.guestName.trim()
        val cards = withContext(Dispatchers.IO) { db.getCharacters() }
        val queries = (listOf(guestName) + host.guestAliases)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        val card = queries.firstNotNullOfOrNull { query ->
            findGuestCharacter(cards, query, excludeId = host.id)
        }
        // Если карточка гостя удалена или переименована, берём краткое описание из сцены.
        val guest = card ?: Character(
            id = 0,
            name = guestName,
            slogan = "",
            description = host.guestDescription.trim(),
            greeting = "",
            avatar = "",
            author = BUILT_IN_AUTHOR,
            isBuiltin = false,
        )
        // Помечаем реплики основного персонажа его именем, чтобы модель не путала голоса.
        val labeledHistory = historyForGuest(history, host)
        val preparedHistory = if (labeledHistory.lastOrNull()?.isUser == false) {
            val mainName = host.name.trim().ifBlank { "Персонаж" }
            val speakerName = guestName.ifBlank { guest.name.trim() }
            labeledHistory + ChatMessage(
                id = -1,
                characterId = host.id,
                role = ROLE_USER,
                content = "($mainName только что ответил. Теперь ответь за $speakerName одной короткой репликой.)",
                createdAt = 0,
            )
        } else {
            labeledHistory
        }
        val historyForModel = if (config.provider == AiProvider.GIGACHAT) {
            withContext(Dispatchers.IO) { uploadHistoryImages(config.apiKey, preparedHistory) }
        } else {
            preparedHistory
        }
        val prompt = guestPrompt(guest, host, lorebook, preparedHistory)
        val result = if (config.provider == AiProvider.ALTERNATIVE) {
            openAiClient.sendMessageStream(
                apiKey = config.apiKey,
                prompt = prompt,
                history = historyForModel,
                model = config.model,
                maxTokens = _uiState.value.maxTokens,
                baseUrl = config.baseUrl,
                onChunk = onChunk,
            )
        } else {
            gigaChatClient.sendMessageStream(
                apiKey = config.apiKey,
                prompt = prompt,
                history = historyForModel,
                model = config.model,
                maxTokens = _uiState.value.maxTokens,
                onChunk = onChunk,
            )
        }
        val aliases = (host.guestAliases + guest.name).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val cleaned = cleanGuestReply(result.content, guestName, aliases)
        return ChatResult(if (cleaned.isEmpty()) result.content else cleaned, result.usage)
    }

    /** Завершает остановленный ответ: сохраняет напечатанную часть в чат. */
    private suspend fun finishStoppedReply(characterId: Long, partial: String) {
        withContext(NonCancellable) {
            val updatedMessages = withContext(Dispatchers.IO) {
                if (partial.isNotBlank()) {
                    db.insertMessage(characterId, ROLE_ASSISTANT, partial)
                }
                if (_uiState.value.activeCharacterId == characterId) db.getMessages(characterId) else null
            }
            _uiState.update { state ->
                val wasStreaming = state.streamingCharacterId == characterId
                state.copy(
                    sendingIds = state.sendingIds - characterId,
                    errors = state.errors - characterId,
                    streamingCharacterId = if (wasStreaming) null else state.streamingCharacterId,
                    streamingText = if (wasStreaming) "" else state.streamingText,
                    streamingSpeaker = if (wasStreaming) "" else state.streamingSpeaker,
                    messages = if (updatedMessages != null && state.activeCharacterId == characterId) {
                        updatedMessages
                    } else {
                        state.messages
                    },
                )
            }
            refreshVariants(characterId)
            reloadCharacters()
            autoBackupIfAllowed()
        }
    }

    /** Загружает картинки из активной истории в хранилище Гигачат (один раз на файл). */
    private suspend fun uploadHistoryImages(apiKey: String, loadedHistory: List<ChatMessage>): List<ChatMessage> {
        val recentStart = (loadedHistory.size - ACTIVE_HISTORY_MESSAGES).coerceAtLeast(0)
        return loadedHistory.mapIndexed { index, message ->
            if (index >= recentStart && message.imagePath.isNotBlank() && message.imageFileId.isBlank()) {
                val fileId = gigaChatClient.uploadImage(apiKey, message.imagePath)
                db.updateMessageImageFileId(message.id, fileId)
                message.copy(imageFileId = fileId)
            } else {
                message
            }
        }
    }

    private fun recordUsage(usage: TokenUsage?) {
        if (usage == null) return
        prefs.edit()
            .putInt(KEY_LAST_PROMPT_TOKENS, usage.promptTokens)
            .putInt(KEY_LAST_COMPLETION_TOKENS, usage.completionTokens)
            .putInt(KEY_LAST_TOTAL_TOKENS, usage.totalTokens)
            .apply()
        _uiState.update { it.copy(lastUsage = usage) }
    }

    private fun readLastUsage(): TokenUsage? {
        val total = prefs.getInt(KEY_LAST_TOTAL_TOKENS, -1)
        if (total < 0) return null
        return TokenUsage(
            promptTokens = prefs.getInt(KEY_LAST_PROMPT_TOKENS, 0),
            completionTokens = prefs.getInt(KEY_LAST_COMPLETION_TOKENS, 0),
            totalTokens = total,
        )
    }

    /**
     * Обновляет сводку, когда за пределами активного окна накопилось
     * MEMORY_SUMMARY_STEP новых сообщений. Ошибки здесь не показываются:
     * сводка попробует обновиться при следующем ответе или вручную.
     */
    private suspend fun maybeAutoSummarize(characterId: Long, config: ApiConfig) {
        try {
            val updated = withContext(Dispatchers.IO) {
                val current = db.getCharacter(characterId) ?: return@withContext false
                val messages = db.getMessages(characterId)
                val oldCount = messages.size - ACTIVE_HISTORY_MESSAGES
                val step = _uiState.value.summaryStep
                if (oldCount - current.memoryCovered < step) return@withContext false
                val chunk = messages.subList(current.memoryCovered, oldCount)
                val summary = clientFor(config.provider).summarizeMemory(
                    apiKey = config.apiKey,
                    existingMemory = current.memory,
                    messages = chunk,
                    model = config.model,
                    baseUrl = config.baseUrl,
                )
                db.updateMemory(characterId, summary.trim(), covered = oldCount)
                true
            }
            if (updated) reloadCharacters()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Тихая ошибка: повторим позже.
        }
    }

    /**
     * Раз в MEMORY_FACTS_STEP новых сообщений выписывает факты из переписки
     * отдельным коротким запросом и дописывает их в память. Ошибки здесь
     * не показываются: попробуем при следующем ответе.
     */
    private suspend fun maybeExtractFacts(characterId: Long, config: ApiConfig) {
        try {
            val updated = withContext(Dispatchers.IO) {
                val current = db.getCharacter(characterId) ?: return@withContext false
                val messages = db.getMessages(characterId)
                val covered = current.factsCovered.coerceAtLeast(0).coerceAtMost(messages.size)
                if (messages.size - covered < MEMORY_FACTS_STEP) return@withContext false
                val chunk = messages.subList(covered, messages.size)
                val raw = clientFor(config.provider).extractFacts(
                    apiKey = config.apiKey,
                    existingMemory = current.memory,
                    messages = chunk,
                    model = config.model,
                    baseUrl = config.baseUrl,
                )
                val facts = parseExtractedFacts(raw, current.memory)
                val memory = appendFactsToMemory(current.memory, facts)
                db.updateMemory(characterId, memory, factsCovered = messages.size)
                true
            }
            if (updated) reloadCharacters()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Тихая ошибка: попробуем позже.
        }
    }

    private fun clientFor(provider: AiProvider): AiClient =
        if (provider == AiProvider.ALTERNATIVE) openAiClient else gigaChatClient

    private data class ApiConfig(
        val provider: AiProvider,
        val apiKey: String,
        val model: String?,
        val baseUrl: String? = null,
        val error: ChatError? = null,
    )

    /**
     * Берёт ключ, модель и адрес активного провайдера. Если данных не хватает,
     * возвращает понятную ошибку с кнопкой перехода в настройки.
     */
    private suspend fun resolveConfig(): ApiConfig {
        val state = _uiState.value
        return when (state.provider) {
            AiProvider.GIGACHAT -> {
                val key = withContext(Dispatchers.IO) { keyStore.getApiKey() }
                if (key.isBlank()) {
                    ApiConfig(
                        provider = AiProvider.GIGACHAT,
                        apiKey = "",
                        model = state.selectedModel,
                        error = ChatError(
                            "Ключ API Гигачат не указан. Откройте настройки, сохраните ключ и нажмите «Повторить».",
                            needsApiKey = true,
                        ),
                    )
                } else {
                    ApiConfig(AiProvider.GIGACHAT, key, state.selectedModel)
                }
            }
            AiProvider.ALTERNATIVE -> {
                val key = withContext(Dispatchers.IO) { keyStore.getAltApiKey() }
                val baseUrl = state.altBaseUrl.trim()
                val model = state.altModel.trim()
                val error = when {
                    baseUrl.isBlank() -> ChatError(
                        "Не указан Base URL альтернативного провайдера. Откройте настройки и заполните поле «Base URL».",
                        needsApiKey = true,
                    )
                    !baseUrl.startsWith("http://", ignoreCase = true) &&
                        !baseUrl.startsWith("https://", ignoreCase = true) -> ChatError(
                        "Неверный Base URL. Адрес должен начинаться с http:// или https://. Проверьте настройки.",
                        needsApiKey = true,
                    )
                    model.isBlank() -> ChatError(
                        "Не указана модель альтернативного провайдера. Откройте настройки и введите модель.",
                        needsApiKey = true,
                    )
                    else -> null
                }
                ApiConfig(AiProvider.ALTERNATIVE, key, model, baseUrl, error)
            }
        }
    }

    private fun fail(characterId: Long, error: ChatError) {
        _uiState.update { state ->
            val wasStreaming = state.streamingCharacterId == characterId
            state.copy(
                sendingIds = state.sendingIds - characterId,
                errors = state.errors + (characterId to error),
                streamingCharacterId = if (wasStreaming) null else state.streamingCharacterId,
                streamingText = if (wasStreaming) "" else state.streamingText,
                streamingSpeaker = if (wasStreaming) "" else state.streamingSpeaker,
            )
        }
    }

    /**
     * Обновляет список вариантов последнего ответа персонажа:
     * сохранённые варианты плюс текущий текст сообщения.
     */
    private suspend fun refreshVariants(characterId: Long) {
        try {
            val loaded = withContext(Dispatchers.IO) {
                val messages = db.getMessages(characterId)
                val last = messages.lastOrNull()
                if (last == null || last.isUser) {
                    return@withContext null
                }
                val groupId = messages.lastOrNull { it.isUser && it.id < last.id }?.id ?: -1L
                val stored = db.getVariants(characterId, groupId)
                val list = if (last.content in stored) stored else stored + last.content
                Triple(groupId, list, list.indexOf(last.content).coerceAtLeast(0))
            }
            _uiState.update { state ->
                if (state.activeCharacterId != characterId) return@update state
                if (loaded == null) {
                    state.copy(variantGroupId = -1L, variants = emptyList(), variantIndex = 0)
                } else {
                    state.copy(
                        variantGroupId = loaded.first,
                        variants = loaded.second,
                        variantIndex = loaded.third,
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Варианты не критичны.
        }
    }

    private suspend fun refreshMessagesIfActive(characterId: Long) {
        if (_uiState.value.activeCharacterId != characterId) return
        val messages = withContext(Dispatchers.IO) { db.getMessages(characterId) }
        _uiState.update { state ->
            if (state.activeCharacterId == characterId) state.copy(messages = messages) else state
        }
    }

    /** Обновляет экран чата после правки сообщений и сохраняет резервную копию. */
    private suspend fun refreshChatAfterEdit(characterId: Long) {
        val messages = withContext(Dispatchers.IO) { db.getMessages(characterId) }
        _uiState.update { state ->
            if (state.activeCharacterId == characterId) {
                state.copy(messages = messages, errors = state.errors - characterId)
            } else {
                state.copy(errors = state.errors - characterId)
            }
        }
        refreshVariants(characterId)
        reloadCharacters()
        autoBackupIfAllowed()
    }

    /**
     * Тихо сохраняет историю в Download/vLife, если доступ к папке уже выдан.
     * Ошибки не показываются: пользователь может сохранить историю вручную.
     */
    private suspend fun autoBackupIfAllowed() {
        try {
            backupMutex.withLock {
                withContext(Dispatchers.IO) {
                    val app = getApplication<Application>()
                    if (HistoryBackup.hasAccess(app)) {
                        HistoryBackup.save(app, db)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Тихая ошибка фонового сохранения.
        }
    }

    private suspend fun reloadCharacters() {
        val characters = withContext(Dispatchers.IO) { db.getCharacters() }
        _uiState.update { it.copy(characters = characters) }
    }

    private fun ensureGreeting(characterId: Long): List<ChatMessage> {
        val existing = db.getMessages(characterId)
        if (existing.isNotEmpty()) return existing

        val character = db.getCharacter(characterId) ?: return emptyList()
        val greetings = (listOf(character.greeting) + character.altGreetings)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val chosenGreeting = if (greetings.isEmpty()) "" else greetings.random()
        if (chosenGreeting.isNotEmpty()) {
            db.insertMessage(characterId, ROLE_ASSISTANT, chosenGreeting)
        }
        return db.getMessages(characterId)
    }

    override fun onCleared() {
        gigaChatClient.invalidateToken()
        db.close()
        super.onCleared()
    }

    companion object {
        private const val PREFS_NAME = "vlife_prefs"
        private const val KEY_SELECTED_MODEL = "selected_model"
        private const val KEY_PROVIDER = "provider"
        private const val KEY_ALT_BASE_URL = "alt_base_url"
        private const val KEY_ALT_MODEL = "alt_model"
        private const val KEY_MAX_TOKENS = "max_tokens"
        private const val KEY_SUMMARY_STEP = "summary_step"
        const val MIN_SUMMARY_STEP = 10
        const val MAX_SUMMARY_STEP = 60
        private const val KEY_LAST_PROMPT_TOKENS = "last_prompt_tokens"
        private const val KEY_LAST_COMPLETION_TOKENS = "last_completion_tokens"
        private const val KEY_LAST_TOTAL_TOKENS = "last_total_tokens"
        private const val GENERIC_ERROR = "Не удалось получить ответ. Повторите попытку."
        private const val KEY_ALERT_NO_GIGA = "Ключ API не указан. Нажмите, чтобы открыть настройки."
        private const val KEY_ALERT_BAD_KEY = "Ключ API не подошёл или истёк. Нажмите, чтобы открыть настройки."
        private const val KEY_ALERT_NETWORK = "Нет связи с моделью. Проверьте интернет."
        private const val KEY_ALERT_ALT_SETUP = "Альтернативная модель настроена не полностью. Нажмите, чтобы открыть настройки."
        private const val KEY_ALERT_GENERIC = "Не удалось подключиться к модели. Нажмите, чтобы открыть настройки."
    }
}

/**
 * Убирает пробелы и случайно скопированный префикс схемы авторизации.
 * Ключ Гигачат — это строка Base64, пробелы внутри неё недопустимы.
 */
fun normalizeApiKey(raw: String): String {
    var key = raw.trim()
    if (key.startsWith("Basic ", ignoreCase = true)) {
        key = key.substring(6)
    } else if (key.startsWith("Bearer ", ignoreCase = true)) {
        key = key.substring(7)
    }
    return key.filterNot { it.isWhitespace() }
}
