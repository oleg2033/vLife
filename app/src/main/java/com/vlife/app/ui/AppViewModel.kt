package com.vlife.app.ui

import android.app.Application
import android.util.Base64
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vlife.app.data.ACTIVE_HISTORY_MESSAGES
import com.vlife.app.data.AppDatabase
import com.vlife.app.data.AvatarStore
import com.vlife.app.data.BUILT_IN_AUTHOR
import com.vlife.app.data.Character
import com.vlife.app.data.ChatError
import com.vlife.app.data.ChatImageStore
import com.vlife.app.data.ChatMessage
import com.vlife.app.data.HistoryBackup
import com.vlife.app.data.LorebookEntry
import com.vlife.app.data.LorebookEntryDraft
import com.vlife.app.data.MEMORY_SUMMARY_STEP
import com.vlife.app.data.ROLE_ASSISTANT
import com.vlife.app.data.ROLE_USER
import com.vlife.app.data.RandomCharacterGenerator
import com.vlife.app.data.SecureKeyStore
import com.vlife.app.data.TokenUsage
import com.vlife.app.data.systemInstruction
import com.vlife.app.network.AiException
import com.vlife.app.network.GigaChatClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
    val loaded: Boolean = false,
    val availableModels: List<String> = emptyList(),
    val selectedModel: String? = null,
    val modelsLoading: Boolean = false,
    val modelsError: String? = null,
    val lorebook: List<LorebookEntry> = emptyList(),
    val lorebookCharacterId: Long? = null,
    val maxTokens: Int = GigaChatClient.DEFAULT_MAX_TOKENS,
    val lastUsage: TokenUsage? = null,
    /** Персонаж, чей ответ сейчас печатается потоком. */
    val streamingCharacterId: Long? = null,
    val streamingText: String = "",
    /** Черновики и прикреплённые картинки, сохранённые по персонажам. */
    val drafts: Map<Long, String> = emptyMap(),
    val pendingImages: Map<Long, String> = emptyMap(),
    /** Варианты последнего ответа персонажа. */
    val variantGroupId: Long = -1L,
    val variants: List<String> = emptyList(),
    val variantIndex: Int = 0,
)

class AppViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AppDatabase(application)
    private val keyStore = SecureKeyStore(application)
    private val gigaChatClient = GigaChatClient(application)
    private val prefs = application.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)

    private val _uiState = MutableStateFlow(AppUiState())
    val uiState: StateFlow<AppUiState> = _uiState.asStateFlow()

    /** Не даёт двум автосохранениям одновременно писать один и тот же файл. */
    private val backupMutex = Mutex()

    init {
        viewModelScope.launch {
            val (characters, hasKey) = withContext(Dispatchers.IO) {
                // Чистим файлы изображений, оставшиеся без сообщений после прошлых запусков.
                ChatImageStore.deleteOrphans(application, db.getAllImagePaths())
                db.getCharacters() to keyStore.hasApiKey()
            }
            val savedModel = prefs.getString(KEY_SELECTED_MODEL, null)
            val savedMaxTokens = prefs.getInt(KEY_MAX_TOKENS, GigaChatClient.DEFAULT_MAX_TOKENS)
                .coerceIn(GigaChatClient.MIN_MAX_TOKENS, GigaChatClient.MAX_MAX_TOKENS)
            _uiState.update {
                it.copy(
                    characters = characters,
                    hasApiKey = hasKey,
                    selectedModel = savedModel,
                    maxTokens = savedMaxTokens,
                    lastUsage = readLastUsage(),
                    loaded = true,
                )
            }
            if (hasKey) refreshModels()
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
            _uiState.update { state ->
                if (state.activeCharacterId != characterId) return@update state
                val canApply = characterId !in state.sendingIds || loaded.size >= state.messages.size
                state.copy(
                    messages = if (canApply) loaded else state.messages,
                    messagesLoading = false,
                )
            }
            refreshVariants(characterId)
            reloadCharacters()
        }
    }

    /** Сохраняет черновик сообщения для персонажа. */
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

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    sendingIds = it.sendingIds + characterId,
                    errors = it.errors - characterId,
                )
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

    fun retry(characterId: Long) {
        if (characterId in _uiState.value.sendingIds) return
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
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    sendingIds = it.sendingIds + characterId,
                    errors = it.errors - characterId,
                )
            }
            try {
                val messages = withContext(Dispatchers.IO) {
                    val existing = db.getMessages(characterId)
                    val last = existing.lastOrNull()
                    if (last != null && !last.isUser) {
                        val prevUser = existing.lastOrNull { it.isUser && it.id < last.id }
                        db.addVariant(characterId, prevUser?.id ?: -1L, last.content)
                        db.deleteLastAssistantMessage(characterId)
                    }
                    db.getMessages(characterId)
                }
                _uiState.update { state ->
                    if (state.activeCharacterId == characterId) state.copy(messages = messages) else state
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                fail(characterId, ChatError("Не удалось обновить ответ. Повторите попытку."))
                return@launch
            }
            requestReply(characterId)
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
                    val summary = gigaChatClient.summarizeMemory(
                        apiKey = config.apiKey,
                        existingMemory = character.memory,
                        messages = chunk,
                        model = config.model,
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
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AiException) {
                _uiState.update {
                    it.copy(
                        modelsLoading = false,
                        modelsError = e.message ?: "Не удалось загрузить список моделей.",
                    )
                }
            } catch (_: Exception) {
                _uiState.update {
                    it.copy(
                        modelsLoading = false,
                        modelsError = "Не удалось загрузить список моделей. Повторите попытку.",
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
        title: String,
        keys: List<String>,
        content: String,
        onFinished: (Boolean) -> Unit,
    ) {
        viewModelScope.launch {
            val success = try {
                withContext(Dispatchers.IO) {
                    if (entryId == null) {
                        db.insertLorebookEntry(characterId, title, keys, content)
                    } else {
                        db.updateLorebookEntry(entryId, title, keys, content)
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
                        db.insertLorebookEntry(characterId, draft.title, draft.keys, draft.content)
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

    private suspend fun requestReply(characterId: Long) {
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

            // Изображения из активной истории загружаются в хранилище Гигачат один раз.
            val history = withContext(Dispatchers.IO) {
                val recentStart = (loadedHistory.size - ACTIVE_HISTORY_MESSAGES).coerceAtLeast(0)
                loadedHistory.mapIndexed { index, message ->
                    if (index >= recentStart && message.imagePath.isNotBlank() && message.imageFileId.isBlank()) {
                        val fileId = gigaChatClient.uploadImage(config.apiKey, message.imagePath)
                        db.updateMessageImageFileId(message.id, fileId)
                        message.copy(imageFileId = fileId)
                    } else {
                        message
                    }
                }
            }

            _uiState.update { state ->
                state.copy(streamingCharacterId = characterId, streamingText = "")
            }
            val streamed = StringBuilder()
            val result = gigaChatClient.sendMessageStream(
                apiKey = config.apiKey,
                systemPrompt = character.systemInstruction(lorebook, history),
                history = history,
                model = config.model,
                maxTokens = _uiState.value.maxTokens,
            ) { chunk ->
                streamed.append(chunk)
                val text = streamed.toString()
                _uiState.update { state ->
                    if (state.streamingCharacterId == characterId) state.copy(streamingText = text) else state
                }
            }
            recordUsage(result.usage)
            val reply = result.content

            val updatedMessages = withContext(Dispatchers.IO) {
                db.insertMessage(characterId, ROLE_ASSISTANT, reply)
                if (_uiState.value.activeCharacterId == characterId) db.getMessages(characterId) else null
            }

            _uiState.update { state ->
                val wasStreaming = state.streamingCharacterId == characterId
                state.copy(
                    sendingIds = state.sendingIds - characterId,
                    errors = state.errors - characterId,
                    streamingCharacterId = if (wasStreaming) null else state.streamingCharacterId,
                    streamingText = if (wasStreaming) "" else state.streamingText,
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
            autoBackupIfAllowed()
        } catch (e: CancellationException) {
            throw e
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
            _uiState.update { state ->
                if (characterId in state.sendingIds) {
                    state.copy(sendingIds = state.sendingIds - characterId)
                } else {
                    state
                }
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
                if (oldCount - current.memoryCovered < MEMORY_SUMMARY_STEP) return@withContext false
                val chunk = messages.subList(current.memoryCovered, oldCount)
                val summary = gigaChatClient.summarizeMemory(
                    apiKey = config.apiKey,
                    existingMemory = current.memory,
                    messages = chunk,
                    model = config.model,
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

    private data class ApiConfig(
        val apiKey: String,
        val model: String?,
        val error: ChatError? = null,
    )

    /**
     * Берёт ключ и модель Гигачат. Если ключ не сохранён,
     * возвращает понятную ошибку с кнопкой перехода в настройки.
     */
    private suspend fun resolveConfig(): ApiConfig {
        val state = _uiState.value
        val key = withContext(Dispatchers.IO) { keyStore.getApiKey() }
        return if (key.isBlank()) {
            ApiConfig(
                apiKey = "",
                model = state.selectedModel,
                error = ChatError(
                    "Ключ API Гигачат не указан. Откройте настройки, сохраните ключ и нажмите «Повторить».",
                    needsApiKey = true,
                ),
            )
        } else {
            ApiConfig(key, state.selectedModel)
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
        if (character.greeting.isNotBlank()) {
            db.insertMessage(characterId, ROLE_ASSISTANT, character.greeting)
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
        private const val KEY_MAX_TOKENS = "max_tokens"
        private const val KEY_LAST_PROMPT_TOKENS = "last_prompt_tokens"
        private const val KEY_LAST_COMPLETION_TOKENS = "last_completion_tokens"
        private const val KEY_LAST_TOTAL_TOKENS = "last_total_tokens"
        private const val GENERIC_ERROR = "Не удалось получить ответ. Повторите попытку."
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
