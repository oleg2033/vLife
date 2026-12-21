package com.vlife.app.data

const val ROLE_USER = "user"
const val ROLE_ASSISTANT = "assistant"

data class Character(
    val id: Long,
    val name: String,
    val description: String,
    val greeting: String,
    val avatar: String,
    val isBuiltin: Boolean,
)

data class ChatMessage(
    val id: Long,
    val characterId: Long,
    val role: String,
    val content: String,
    val createdAt: Long,
) {
    val isUser: Boolean get() = role == ROLE_USER
}

data class ChatError(
    val message: String,
    val needsApiKey: Boolean = false,
)

/**
 * Системная инструкция для каждого запроса к Гигачат.
 * Описание характера всегда передаётся модели вместе с именем персонажа.
 */
fun Character.systemInstruction(): String =
    "Ты — персонаж по имени «${name.trim()}». ${description.trim()}"
