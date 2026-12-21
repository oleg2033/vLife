package com.vlife.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vlife.app.data.AppDatabase
import com.vlife.app.data.ChatError
import com.vlife.app.data.ChatMessage
import com.vlife.app.data.Character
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
)

class AppViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AppDatabase(application)
    private val keyStore = SecureKeyStore(application)
    private val client = GigaChatClient(application)

    private val _uiState = MutableStateFlow(AppUiState())
    val uiState: StateFlow<AppUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val (characters, hasKey) = withContext(Dispatchers.IO) {
                db.getCharacters() to keyStore.hasApiKey()
            }
            _uiState.update { it.copy(characters = characters, hasApiKey = hasKey, loaded = true) }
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

    fun saveCharacter(
        id: Long?,
        name: String,
        description: String,
        greeting: String,
        avatar: String,
        onFinished: (Boolean) -> Unit,
    ) {
        viewModelScope.launch {
            val success = try {
                withContext(Dispatchers.IO) {
                    if (id == null) {
                        db.insertCustomCharacter(name, description, greeting, avatar)
                        true
                    } else {
                        db.updateCustomCharacter(id, name, description, greeting, avatar)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }

            if (success) {
                val characters = withContext(Dispatchers.IO) { db.getCharacters() }
                _uiState.update { it.copy(characters = characters) }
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
            }
            onFinished(saved)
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

            val (character, history) = withContext(Dispatchers.IO) {
                val loadedCharacter = db.getCharacter(characterId)
                loadedCharacter to if (loadedCharacter != null) db.getMessages(characterId) else emptyList()
            }
            if (character == null) {
                fail(characterId, ChatError("Персонаж не найден. Вернитесь к списку персонажей."))
                return
            }

            val reply = client.sendMessage(
                apiKey = apiKey,
                systemPrompt = character.systemInstruction(),
                history = history,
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

    private fun ensureGreeting(characterId: Long): List<ChatMessage> {
        val existing = db.getMessages(characterId)
        if (existing.isNotEmpty()) return existing

        val character = db.getCharacter(characterId) ?: return emptyList()
        db.insertMessage(characterId, ROLE_ASSISTANT, character.greeting)
        return db.getMessages(characterId)
    }

    override fun onCleared() {
        client.invalidateToken()
        db.close()
        super.onCleared()
    }

    companion object {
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
