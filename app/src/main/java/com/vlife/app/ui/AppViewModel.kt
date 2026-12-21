package com.vlife.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vlife.app.data.AppDatabase
import com.vlife.app.data.BUILT_IN_AUTHOR
import com.vlife.app.data.Character
import com.vlife.app.data.ChatError
import com.vlife.app.data.ChatMessage
import com.vlife.app.data.LorebookEntry
import com.vlife.app.data.LorebookEntryDraft
import com.vlife.app.data.ROLE_ASSISTANT
import com.vlife.app.data.ROLE_USER
import com.vlife.app.data.SecureKeyStore
import com.vlife.app.data.systemInstruction
import com.vlife.app.network.GigaChatClient
import com.vlife.app.network.GigaChatException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
)

class AppViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AppDatabase(application)
    private val keyStore = SecureKeyStore(application)
    private val client = GigaChatClient(application)
    private val prefs = application.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)

    private val _uiState = MutableStateFlow(AppUiState())
    val uiState: StateFlow<AppUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val (characters, hasKey) = withContext(Dispatchers.IO) {
                db.getCharacters() to keyStore.hasApiKey()
            }
            val savedModel = prefs.getString(KEY_SELECTED_MODEL, null)
            _uiState.update {
                it.copy(
                    characters = characters,
                    hasApiKey = hasKey,
                    selectedModel = savedModel,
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
            reloadCharacters()
        }
    }

    fun sendMessage(characterId: Long, text: String) {
        val content = text.trim()
        if (content.isEmpty() || characterId in _uiState.value.sendingIds) return

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    sendingIds = it.sendingIds + characterId,
                    errors = it.errors - characterId,
                )
            }

            val insertedId = try {
                withContext(Dispatchers.IO) {
                    db.insertMessage(characterId, ROLE_USER, content)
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
                    db.deleteLastAssistantMessage(characterId)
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
            reloadCharacters()
            onFinished(true)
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
        viewModelScope.launch {
            val success = try {
                withContext(Dispatchers.IO) {
                    if (id == null) {
                        db.insertCustomCharacter(
                            name = name,
                            slogan = slogan,
                            description = description,
                            greeting = greeting,
                            avatar = avatar,
                            author = author.ifBlank { BUILT_IN_AUTHOR },
                            lorebook = lorebook.orEmpty(),
                        )
                        true
                    } else {
                        db.updateCustomCharacter(
                            id = id,
                            name = name,
                            slogan = slogan,
                            description = description,
                            greeting = greeting,
                            avatar = avatar,
                            author = author.ifBlank { BUILT_IN_AUTHOR },
                            lorebook = lorebook,
                        )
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
                withContext(Dispatchers.IO) { db.deleteCustomCharacter(id) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }

            if (deleted) {
                val characters = withContext(Dispatchers.IO) { db.getCharacters() }
                _uiState.update { state ->
                    state.copy(
                        characters = characters,
                        messages = if (state.activeCharacterId == id) emptyList() else state.messages,
                        activeCharacterId = if (state.activeCharacterId == id) null else state.activeCharacterId,
                        sendingIds = state.sendingIds - id,
                        errors = state.errors - id,
                        lorebook = if (state.lorebookCharacterId == id) emptyList() else state.lorebook,
                        lorebookCharacterId = if (state.lorebookCharacterId == id) null else state.lorebookCharacterId,
                    )
                }
            }
            onFinished(deleted)
        }
    }

    fun saveApiKey(rawKey: String, onFinished: (Boolean) -> Unit) {
        val normalized = normalizeApiKey(rawKey)
        viewModelScope.launch {
            val saved = try {
                withContext(Dispatchers.IO) { keyStore.saveApiKey(normalized) }
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }

            if (saved) {
                client.invalidateToken()
                _uiState.update { it.copy(hasApiKey = normalized.isNotBlank()) }
                if (normalized.isNotBlank()) refreshModels()
            }
            onFinished(saved)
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
                val models = client.fetchModels(apiKey)
                _uiState.update {
                    it.copy(
                        availableModels = models,
                        modelsLoading = false,
                        modelsError = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: GigaChatException) {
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
            val apiKey = withContext(Dispatchers.IO) { keyStore.getApiKey() }
            if (apiKey.isBlank()) {
                fail(
                    characterId,
                    ChatError(
                        "Ключ API не указан. Откройте настройки, сохраните ключ и нажмите «Повторить».",
                        needsApiKey = true,
                    ),
                )
                return
            }

            val (character, history, lorebook) = withContext(Dispatchers.IO) {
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

            val reply = client.sendMessage(
                apiKey = apiKey,
                systemPrompt = character.systemInstruction(lorebook, history),
                history = history,
                model = _uiState.value.selectedModel,
            )

            val updatedMessages = withContext(Dispatchers.IO) {
                db.insertMessage(characterId, ROLE_ASSISTANT, reply)
                if (_uiState.value.activeCharacterId == characterId) db.getMessages(characterId) else null
            }

            _uiState.update { state ->
                state.copy(
                    sendingIds = state.sendingIds - characterId,
                    errors = state.errors - characterId,
                    messages = if (updatedMessages != null && state.activeCharacterId == characterId) {
                        updatedMessages
                    } else {
                        state.messages
                    },
                )
            }
            reloadCharacters()
        } catch (e: CancellationException) {
            throw e
        } catch (e: GigaChatException) {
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

    private fun fail(characterId: Long, error: ChatError) {
        _uiState.update {
            it.copy(
                sendingIds = it.sendingIds - characterId,
                errors = it.errors + (characterId to error),
            )
        }
    }

    private suspend fun refreshMessagesIfActive(characterId: Long) {
        if (_uiState.value.activeCharacterId != characterId) return
        val messages = withContext(Dispatchers.IO) { db.getMessages(characterId) }
        _uiState.update { state ->
            if (state.activeCharacterId == characterId) state.copy(messages = messages) else state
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
        client.invalidateToken()
        db.close()
        super.onCleared()
    }

    companion object {
        private const val PREFS_NAME = "vlife_prefs"
        private const val KEY_SELECTED_MODEL = "selected_model"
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
