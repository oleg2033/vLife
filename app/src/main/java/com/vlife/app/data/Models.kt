package com.vlife.app.data

const val ROLE_USER = "user"
const val ROLE_ASSISTANT = "assistant"
const val BUILT_IN_AUTHOR = "vLife"
const val AI_BADGE = "vLife"

data class Character(
    val id: Long,
    val name: String,
    val slogan: String,
    val description: String,
    val greeting: String,
    val avatar: String,
    val author: String,
    val isBuiltin: Boolean,
    val lastMessageAt: Long = 0L,
    val messageCount: Int = 0,
)

data class LorebookEntry(
    val id: Long,
    val characterId: Long,
    val title: String,
    val keys: List<String>,
    val content: String,
)

/** Запись Lorebook до сохранения в базу (используется при импорте и создании). */
data class LorebookEntryDraft(
    val title: String,
    val keys: List<String>,
    val content: String,
)

data class ImportedCharacter(
    val name: String,
    val slogan: String,
    val description: String,
    val greeting: String,
    val avatar: String,
    val author: String,
    val lorebook: List<LorebookEntryDraft>,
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
 * В неё входят описание персонажа и активные записи Lorebook: запись
 * подключается, если в недавней переписке встретилось её ключевое слово.
 * Запись без ключей подключается всегда.
 */
fun Character.systemInstruction(
    lorebook: List<LorebookEntry> = emptyList(),
    history: List<ChatMessage> = emptyList(),
): String {
    val builder = StringBuilder()
    builder.append("Ты — персонаж по имени «${name.trim()}». ${description.trim()}")
    if (slogan.isNotBlank()) {
        builder.append(" Кратко о персонаже: ${slogan.trim()}.")
    }
    builder.append(" Пиши на русском языке, оставайся в образе и не упоминай, что ты ИИ или языковая модель.")
    builder.append(" Речь персонажа бери в кавычки, а описание действий и мыслей пиши без кавычек.")

    val active = activeLorebookEntries(lorebook, history)
    if (active.isNotEmpty()) {
        builder.append("\n\nСведения о персонаже и мире (используй, когда это уместно):")
        active.forEach { entry ->
            builder.append("\n— ${entry.title.trim().ifBlank { "Запись" }}: ${entry.content.trim()}")
        }
    }
    return builder.toString()
}

fun activeLorebookEntries(
    lorebook: List<LorebookEntry>,
    history: List<ChatMessage>,
): List<LorebookEntry> {
    if (lorebook.isEmpty()) return emptyList()
    val haystack = history.takeLast(LOREBOOK_CONTEXT_MESSAGES)
        .joinToString("\n") { it.content }
        .lowercase()
    return lorebook.filter { entry ->
        val keys = entry.keys.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        keys.isEmpty() || keys.any { haystack.contains(it) }
    }
}

private const val LOREBOOK_CONTEXT_MESSAGES = 8
