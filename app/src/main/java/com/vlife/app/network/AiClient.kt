package com.vlife.app.network

import com.vlife.app.data.ChatMessage
import com.vlife.app.data.ChatResult
import com.vlife.app.data.PromptParts

/** Ошибка провайдера с понятным пользователю русским текстом. */
open class AiException(
    message: String,
    val needsApiKey: Boolean = false,
    val isNetwork: Boolean = false,
) : Exception(message)

/** Пользователь остановил генерацию ответа. */
class GenerationStoppedException : RuntimeException("Генерация остановлена") {
    override fun fillInStackTrace(): Throwable = this
}

/**
 * Общий интерфейс клиента модели. Память, Lorebook, история и лимиты
 * готовятся в одном месте и передаются клиенту Гигачат.
 */
interface AiClient {

    suspend fun sendMessage(
        apiKey: String,
        prompt: PromptParts,
        history: List<ChatMessage>,
        model: String? = null,
        maxTokens: Int = 700,
        baseUrl: String? = null,
    ): ChatResult

    suspend fun summarizeMemory(
        apiKey: String,
        existingMemory: String,
        messages: List<ChatMessage>,
        model: String? = null,
        maxTokens: Int = 600,
        baseUrl: String? = null,
    ): String

    /** Дешёвый отдельный запрос: выписывает новые факты из сообщений в память. */
    suspend fun extractFacts(
        apiKey: String,
        existingMemory: String,
        messages: List<ChatMessage>,
        model: String? = null,
        maxTokens: Int = 250,
        baseUrl: String? = null,
    ): String
}
