package com.vlife.app.data

const val ROLE_USER = "user"
const val ROLE_ASSISTANT = "assistant"
const val BUILT_IN_AUTHOR = "vLife"
const val AI_BADGE = "vLife"

/** Провайдер ответов: GigaChat или альтернативный OpenAI-совместимый API. */
enum class AiProvider(val id: String, val title: String) {
    GIGACHAT("gigachat", "GigaChat"),
    ALTERNATIVE("alternative", "Альтернативный"),
    ;

    companion object {
        fun fromId(id: String?): AiProvider = entries.firstOrNull { it.id == id } ?: GIGACHAT
    }
}

/** Правильное склонение: «1 сообщение», «2 сообщения», «5 сообщений». */
fun messagesCountText(count: Int): String {
    val mod100 = count % 100
    val mod10 = count % 10
    val word = when {
        mod100 in 11..14 -> "сообщений"
        mod10 == 1 -> "сообщение"
        mod10 in 2..4 -> "сообщения"
        else -> "сообщений"
    }
    return "$count $word"
}

/** Сколько последних сообщений диалога уходит в запрос к Гигачат. */
const val ACTIVE_HISTORY_MESSAGES = 20

/** После скольких новых старых сообщений сводка обновляется сама. */
const val MEMORY_SUMMARY_STEP = 30

/** Ограничение длины сводки (знаков), которая подмешивается в системный промпт. */
const val MAX_MEMORY_CHARS = 1800

/** Расход токенов, который провайдер возвращает вместе с ответом. */
data class TokenUsage(
    val promptTokens: Int,
    val completionTokens: Int,
    val totalTokens: Int,
)

data class ChatResult(
    val content: String,
    val usage: TokenUsage?,
)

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
    val memory: String = "",
    val memoryCovered: Int = 0,
    /** Начальная сцена чата: место, положение персонажей, время действия. */
    val scene: String = "",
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
    /** Путь к локальному файлу изображения, прикреплённого к сообщению. */
    val imagePath: String = "",
    /** Идентификатор изображения в хранилище файлов Гигачат. */
    val imageFileId: String = "",
    /** Сообщение закреплено пользователем. */
    val pinned: Boolean = false,
    /** Оценка ответа: 1 — нравится, -1 — не нравится, 0 — без оценки. */
    val feedback: Int = 0,
) {
    val isUser: Boolean get() = role == ROLE_USER
}

data class ChatError(
    val message: String,
    val needsApiKey: Boolean = false,
)

/**
 * Системная инструкция для каждого запроса к Гигачат.
 * В неё входят компактное описание персонажа, память о старых событиях
 * диалога и только активные записи Lorebook: запись подключается, если
 * её ключевое слово встретилось в последних сообщениях переписки.
 * Суммарный объём активных записей ограничен.
 */
fun Character.systemInstruction(
    lorebook: List<LorebookEntry> = emptyList(),
    history: List<ChatMessage> = emptyList(),
): String {
    val builder = StringBuilder()
    builder.append("Ты — персонаж по имени «${name.trim()}».")
    val compact = compactDescription(description)
    if (compact.isNotBlank()) {
        builder.append(" $compact")
    }
    if (slogan.isNotBlank()) {
        builder.append(" Кратко о персонаже: ${slogan.trim()}.")
    }
    builder.append(" Пиши на русском языке, оставайся в образе и не упоминай, что ты ИИ или языковая модель.")
    builder.append(" Речь персонажа бери в кавычки, а описание действий и мыслей пиши без кавычек.")

    val sceneText = scene.trim()
    if (sceneText.isNotBlank()) {
        builder.append("\n\nНачальная сцена: где происходит действие, как расположены персонажи и какое сейчас время. ")
        builder.append("Учитывай её и не противоречь ей:\n")
        builder.append(sceneText.take(MAX_SCENE_CHARS))
    }

    val memoryText = memory.trim()
    if (memoryText.isNotBlank()) {
        builder.append("\n\nПамять о прошлых событиях этого диалога (учитывай её, но не пересказывай без повода):\n")
        builder.append(memoryText.take(MAX_MEMORY_CHARS))
    }

    val active = activeLorebookEntries(lorebook, history)
    if (active.isNotEmpty()) {
        builder.append("\n\nСведения о персонаже и мире (используй, когда это уместно):")
        active.forEach { entry ->
            builder.append("\n— ${entry.title.trim().ifBlank { "Запись" }}: ${entry.content.trim()}")
        }
    }
    return builder.toString()
}

/**
 * Оставляет в описании персонажа только компактную часть: если описание
 * очень длинное, оно обрезается по границе предложения.
 */
fun compactDescription(raw: String): String {
    val text = raw.trim().replace(Regex("\\s+"), " ")
    if (text.length <= MAX_DESCRIPTION_CHARS) return text
    val cut = text.take(MAX_DESCRIPTION_CHARS)
    val lastSentence = cut.lastIndexOfAny(charArrayOf('.', '!', '?'))
    val base = if (lastSentence >= MAX_DESCRIPTION_CHARS / 2) cut.substring(0, lastSentence + 1) else cut
    return base.trimEnd() + "…"
}

/**
 * Возвращает активные записи Lorebook в порядке важности.
 * Запись активна, если её ключ встретился в последних сообщениях (или у неё нет ключей —
 * тогда она подключается всегда и идёт в конце). Чем больше точных совпадений и чем
 * длиннее совпавший ключ, тем выше приоритет. Суммарная длина ограничена.
 */
fun activeLorebookEntries(
    lorebook: List<LorebookEntry>,
    history: List<ChatMessage>,
): List<LorebookEntry> {
    if (lorebook.isEmpty()) return emptyList()
    val recent = history.takeLast(LOREBOOK_CONTEXT_MESSAGES)
    val haystack = recent.joinToString("\n") { it.content }.lowercase()
    val lastUser = history.lastOrNull { it.isUser }?.content?.lowercase().orEmpty()

    val scored = lorebook.mapNotNull { entry ->
        val keys = entry.keys.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
        if (keys.isEmpty()) {
            entry to 0
        } else {
            val matched = keys.filter { haystack.contains(it) }
            if (matched.isEmpty()) return@mapNotNull null
            val inLastUser = matched.count { lastUser.contains(it) }
            val precision = matched.maxOf { it.length }.coerceAtMost(40)
            entry to (100 + matched.size * 20 + inLastUser * 30 + precision)
        }
    }.sortedByDescending { it.second }

    val result = ArrayList<LorebookEntry>()
    var budget = MAX_LOREBOOK_CHARS
    for ((entry, _) in scored) {
        val content = entry.content.trim()
        if (content.isEmpty()) continue
        if (content.length <= budget) {
            result.add(entry)
            budget -= content.length
        } else if (budget >= MIN_LOREBOOK_ENTRY_CHARS) {
            result.add(entry.copy(content = content.take(budget).trimEnd() + "…"))
            break
        } else {
            break
        }
    }
    return result
}

/** Системная инструкция для обновления сводки (памяти) диалога. */
fun memorySummarySystemPrompt(): String =
    "Ты ведёшь краткую память о диалоге пользователя с персонажем. " +
        "Сохраняй важные факты: имена, родство и отношения, опеку, договорённости, поездки, " +
        "события, чувства и обещания. Пиши на русском языке, коротко, списком или короткими фразами. " +
        "Не придумывай того, чего не было, и не пересказывай приветствия и мелочи. " +
        "Верни только обновлённую память, без пояснений."

/** Текст запроса для обновления сводки с учётом старой памяти и новых старых сообщений. */
fun memorySummaryUserPrompt(memory: String, messages: List<ChatMessage>): String {
    val builder = StringBuilder()
    if (memory.isNotBlank()) {
        builder.append("Текущая память:\n").append(memory.trim()).append("\n\n")
    }
    builder.append("Новые сообщения диалога:\n")
    messages.forEach { message ->
        val speaker = if (message.isUser) "Пользователь" else "Персонаж"
        builder.append(speaker).append(": ").append(message.content.trim()).append("\n")
    }
    builder.append("\nОбнови память с учётом новых сообщений. Длина — не больше ")
        .append(MAX_MEMORY_CHARS).append(" знаков.")
    return builder.toString()
}

private const val LOREBOOK_CONTEXT_MESSAGES = 4
private const val MAX_LOREBOOK_CHARS = 6000
private const val MIN_LOREBOOK_ENTRY_CHARS = 200
private const val MAX_DESCRIPTION_CHARS = 1200
private const val MAX_SCENE_CHARS = 2000
