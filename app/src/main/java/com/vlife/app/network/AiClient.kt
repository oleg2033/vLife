package com.vlife.app.network

import com.vlife.app.data.ChatMessage
import com.vlife.app.data.ChatResult

/** Ошибка провайдера с понятным пользователю русским текстом. */
open class AiException(
    message: String,
    val needsApiKey: Boolean = false,
    val isNetwork: Boolean = false,
) : Exception(message)

/**
 * Общий интерфейс клиента модели. Память, Lorebook, история и лимиты
 * готовятся в одном месте и передаются любому провайдеру одинаково.
 */
interface AiClient {

    suspend fun sendMessage(
        apiKey: String,
        systemPrompt: String,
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
}
