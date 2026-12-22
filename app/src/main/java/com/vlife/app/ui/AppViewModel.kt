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
import com.vlife.app.data.Character
import com.vlife.app.data.ChatError
import com.vlife.app.data.ChatMessage
import com.vlife.app.data.LorebookEntry
import com.vlife.app.data.LorebookEntryDraft
import com.vlife.app.data.MEMORY_SUMMARY_STEP
import com.vlife.app.data.ROLE_ASSISTANT
import com.vlife.app.data.ROLE_USER
import com.vlife.app.data.SecureKeyStore
import com.vlife.app.data.TokenUsage
import com.vlife.app.data.systemInstruction
import com.vlife.app.network.AiClient
import com.vlife.app.network.AiException
import com.vlife.app.network.GigaChatClient
import com.vlife.app.network.OpenAiCompatibleClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
    val lastUsage: TokenUsage? = null,
)

class AppViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AppDatabase(application)
    private val keyStore = SecureKeyStore(application)
    private val gigaChatClient = GigaChatClient(application)
    private val openAiClient = OpenAiCompatibleClient()
    private val prefs = application.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)

    private val _uiState = MutableStateFlow(AppUiState())
    val uiState: StateFlow<AppUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val (characters, hasKey, hasAltKey) = withContext(Dispatchers.IO) {
                Triple(db.getCharacters(), keyStore.hasApiKey(), keyStore.hasAltApiKey())
            }
            val savedModel = prefs.getString(KEY_SELECTED_MODEL, null)
            val savedMaxTokens = prefs.getInt(KEY_MAX_TOKENS, GigaChatClient.DEFAULT_MAX_TOKENS)
                .coerceIn(GigaChatClient.MIN_MAX_TOKENS, GigaChatClient.MAX_MAX_TOKENS)
            _uiState.update {
                it.copy(
                    characters = characters,
                    hasApiKey = hasKey,
                    provider = AiProvider.fromId(prefs.getString(KEY_PROVIDER, null)),
                    hasAltApiKey = hasAltKey,
                    altBaseUrl = prefs.getString(KEY_ALT_BASE_URL, "").orEmpty(),
                    altModel = prefs.getString(KEY_ALT_MODEL, "").orEmpty(),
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
     * Проверяет ключ альтернативного провайдера до сохранения: формат, затем
     * GET <Base URL>/models. Ключ сохраняется только после успешной проверки.
     */
    fun verifyAndSaveAltApiKey(rawKey: String, onFinished: (KeyCheckResult) -> Unit) {
        val normalized = normalizeApiKey(rawKey)
        val baseUrl = _uiState.value.altBaseUrl.trim()
        viewModelScope.launch {
            val formatError = validateAltKeyFormat(normalized)
            if (formatError != null) {
                onFinished(KeyCheckResult.Invalid("Ключ не подошёл. $formatError"))
                return@launch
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
                val result = when {
                    e.isNetwork -> KeyCheckResult.NetworkError(
                        "Нет связи. Проверьте интернет и Base URL в настройках.",
                    )
                    e.needsApiKey -> KeyCheckResult.Invalid(
                        "Ключ не подошёл. Проверьте ключ альтернативного провайдера в настройках.",
                    )
                    else -> KeyCheckResult.Invalid(
                        "Ключ не подошёл. ${e.message ?: "Проверьте ключ и Base URL в настройках."}",
                    )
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
                    hasAltApiKey = true,
                    altModels = if (models.isNotEmpty()) models else state.altModels,
                    altModelsError = null,
                )
            }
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

    /** Локальная проверка формата ключа альтернативного провайдера. */
    private fun validateAltKeyFormat(key: String): String? {
        if (key.isEmpty()) return "Введите ключ API."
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

    /** Сохраняет свободно введённое имя модели альтернативного провайдера. */
    fun saveAltModel(value: String) {
        val normalized = value.trim()
        prefs.edit().putString(KEY_ALT_MODEL, normalized).apply()
        _uiState.update { it.copy(altModel = normalized) }
    }

    /** Выбирает провайдера для чата: GigaChat или альтернативный. */
    fun selectProvider(provider: AiProvider) {
        prefs.edit().putString(KEY_PROVIDER, provider.id).apply()
        _uiState.update { it.copy(provider = provider) }
        if (provider == AiProvider.GIGACHAT && _uiState.value.hasApiKey && _uiState.value.availableModels.isEmpty()) {
            refreshModels()
        }
        if (provider == AiProvider.ALTERNATIVE && _uiState.value.altModels.isEmpty() &&
            _uiState.value.altBaseUrl.isNotBlank()
        ) {
            refreshAltModels()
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
                    val config = resolveProviderConfig()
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

    /**
     * Загружает список доступных моделей альтернативного провайдера
     * из GET <Base URL>/models для меню выбора модели.
     */
    fun refreshAltModels() {
        if (_uiState.value.altModelsLoading) return
        viewModelScope.launch {
            val baseUrl = _uiState.value.altBaseUrl.trim()
            if (baseUrl.isBlank()) {
                _uiState.update {
                    it.copy(
                        altModelsLoading = false,
                        altModelsError = "Сначала укажите Base URL альтернативного провайдера в настройках.",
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
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AiException) {
                _uiState.update {
                    it.copy(
                        altModelsLoading = false,
                        altModelsError = e.message ?: "Не удалось загрузить список моделей.",
                    )
                }
            } catch (_: Exception) {
                _uiState.update {
                    it.copy(
                        altModelsLoading = false,
                        altModelsError = "Не удалось загрузить список моделей. Повторите попытку.",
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
            val config = resolveProviderConfig()
            if (config.error != null) {
                fail(characterId, config.error)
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

            val result = clientFor(config.provider).sendMessage(
                apiKey = config.apiKey,
                systemPrompt = character.systemInstruction(lorebook, history),
                history = history,
                model = config.model,
                maxTokens = _uiState.value.maxTokens,
                baseUrl = config.baseUrl,
            )
            recordUsage(result.usage)
            val reply = result.content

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
            // Если старых сообщений накопилось много, обновляем память в фоне.
            maybeAutoSummarize(characterId, config)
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
    private suspend fun maybeAutoSummarize(characterId: Long, config: ProviderConfig) {
        try {
            val updated = withContext(Dispatchers.IO) {
                val current = db.getCharacter(characterId) ?: return@withContext false
                val messages = db.getMessages(characterId)
                val oldCount = messages.size - ACTIVE_HISTORY_MESSAGES
                if (oldCount - current.memoryCovered < MEMORY_SUMMARY_STEP) return@withContext false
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

    private fun clientFor(provider: AiProvider): AiClient =
        if (provider == AiProvider.ALTERNATIVE) openAiClient else gigaChatClient

    private data class ProviderConfig(
        val provider: AiProvider,
        val apiKey: String,
        val model: String?,
        val baseUrl: String?,
        val error: ChatError? = null,
    )

    /**
     * Берёт ключ, модель и адрес выбранного провайдера. Если данных не хватает,
     * возвращает понятную ошибку с кнопкой перехода в настройки.
     */
    private suspend fun resolveProviderConfig(): ProviderConfig {
        val state = _uiState.value
        return when (state.provider) {
            AiProvider.GIGACHAT -> {
                val key = withContext(Dispatchers.IO) { keyStore.getApiKey() }
                if (key.isBlank()) {
                    ProviderConfig(
                        provider = AiProvider.GIGACHAT,
                        apiKey = "",
                        model = state.selectedModel,
                        baseUrl = null,
                        error = ChatError(
                            "Ключ API Гигачат не указан. Откройте настройки, сохраните ключ и нажмите «Повторить».",
                            needsApiKey = true,
                        ),
                    )
                } else {
                    ProviderConfig(AiProvider.GIGACHAT, key, state.selectedModel, null)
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
                ProviderConfig(AiProvider.ALTERNATIVE, key, model, baseUrl, error)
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
