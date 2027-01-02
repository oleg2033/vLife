package com.vlife.app.data

const val ROLE_USER = "user"
const val ROLE_ASSISTANT = "assistant"
const val BUILT_IN_AUTHOR = "vLife"
const val AI_BADGE = "vLife"

/** Позиция записи Lorebook в запросе: в системной инструкции или в конце, перед ответом. */
const val PLACEMENT_SYSTEM = "system"
const val PLACEMENT_TAIL = "tail"

/** Режим группового чата: участники отвечают по очереди или те, кого позвали по имени. */
const val GROUP_MODE_ORDER = "order"
const val GROUP_MODE_ADDRESSED = "addressed"

const val DEFAULT_LOREBOOK_ORDER = 100
const val DEFAULT_LOREBOOK_SCAN_DEPTH = 4
const val MAX_LOREBOOK_SCAN_DEPTH = 20
const val MIN_LOREBOOK_ORDER = -1000
const val MAX_LOREBOOK_ORDER = 1000

/** Температура ответа: 0.8 даёт живость речи и не уводит от образа. */
const val ANSWER_TEMPERATURE = 0.8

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

/** Предел суммарной длины истории в знаках, которая уходит в запрос. */
const val MAX_HISTORY_CHARS = 12000

/** Заметка для модели, когда пользователь продолжает оборванный ответ. */
const val CONTINUE_NOTE =
    "Продолжи свой последний ответ с того места, где он оборвался. " +
        "Не повторяй уже написанное и не начинай ответ заново."

/**
 * Берёт последние сообщения истории (не больше maxMessages) и не больше
 * maxChars знаков суммарно. Последнее сообщение остаётся всегда, даже если оно
 * длиннее лимита.
 */
fun trimHistory(
    history: List<ChatMessage>,
    maxMessages: Int = ACTIVE_HISTORY_MESSAGES,
    maxChars: Int = MAX_HISTORY_CHARS,
): List<ChatMessage> {
    val recent = history.takeLast(maxMessages)
    val result = ArrayDeque<ChatMessage>()
    var total = 0
    for (message in recent.asReversed()) {
        val length = message.content.length
        if (result.isNotEmpty() && total + length > maxChars) break
        result.addFirst(message)
        total += length
    }
    return result.toList()
}

/** После скольких новых старых сообщений сводка обновляется сама. */
const val MEMORY_SUMMARY_STEP = 30

/** После скольких новых сообщений факты из переписки дописываются в память. */
const val MEMORY_FACTS_STEP = 12

/** Ограничение длины памяти (знаков), которая подмешивается в системный промпт. */
const val MAX_MEMORY_CHARS = 2400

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
    /** Сколько последних сообщений уже учтено при автосборе фактов. */
    val factsCovered: Int = 0,
    /** Начальная сцена чата: место, положение персонажей, время действия. */
    val scene: String = "",
    /** Примеры диалога (mes_example): как персонаж говорит и отвечает. */
    val examples: String = "",
    /** Заметка персонажа перед ответом (post_history_instructions). */
    val postHistory: String = "",
    /** Имя собеседника (пользователя). */
    val userName: String = "",
    /** Персона пользователя: кто он, возраст, характер, отношения с персонажем. */
    val userPersona: String = "",
    /** Дополнительные приветствия (alternate_greetings). */
    val altGreetings: List<String> = emptyList(),
    /** Гость сцены: имя второго персонажа (пусто — гостя нет). */
    val guestName: String = "",
    /** Другие имена гостя, по которым пользователь может к нему обратиться. */
    val guestAliases: List<String> = emptyList(),
    /** Краткое описание гостя: характер и роль в сцене. */
    val guestDescription: String = "",
    /** Режим группового чата: по очереди или по имени. */
    val groupMode: String = GROUP_MODE_ORDER,
    /** Сколько участников отвечают за один ход; 0 — все. */
    val groupRoundLimit: Int = 0,
)

/** Связь персонажа-участника с чатом (групповой чат). */
data class ChatParticipant(
    val id: Long,
    val chatId: Long,
    val characterId: Long,
    val position: Int,
    /** Личная заметка участника о событиях чата. */
    val note: String = "",
    /** Участвует ли участник в очереди ответов (false — пауза). */
    val inQueue: Boolean = true,
)

data class LorebookEntry(
    val id: Long,
    val characterId: Long,
    val title: String,
    val keys: List<String>,
    val content: String,
    /** Запись активна всегда, даже без совпадения ключей. */
    val constant: Boolean = false,
    /** Дополнительные ключи: все должны встретиться в переписке. */
    val secondaryKeys: List<String> = emptyList(),
    /** Порядок важности: чем больше, тем выше приоритет и раньше попадает в бюджет. */
    val order: Int = DEFAULT_LOREBOOK_ORDER,
    /** Сколько последних сообщений просматривать при поиске ключей. */
    val scanDepth: Int = DEFAULT_LOREBOOK_SCAN_DEPTH,
    /** Где разместить запись: в системной инструкции или в конце, перед ответом. */
    val placement: String = PLACEMENT_SYSTEM,
)

/** Запись Lorebook до сохранения в базу (используется при импорте и создании). */
data class LorebookEntryDraft(
    val title: String,
    val keys: List<String>,
    val content: String,
    val constant: Boolean = false,
    val secondaryKeys: List<String> = emptyList(),
    val order: Int = DEFAULT_LOREBOOK_ORDER,
    val scanDepth: Int = DEFAULT_LOREBOOK_SCAN_DEPTH,
    val placement: String = PLACEMENT_SYSTEM,
)

data class ImportedCharacter(
    val name: String,
    val slogan: String,
    val description: String,
    val greeting: String,
    val avatar: String,
    val author: String,
    val lorebook: List<LorebookEntryDraft>,
    val examples: String = "",
    val postHistory: String = "",
    val userName: String = "",
    val userPersona: String = "",
    val altGreetings: List<String> = emptyList(),
    val guestName: String = "",
    val guestAliases: List<String> = emptyList(),
    val guestDescription: String = "",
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
    /** Карточка персонажа, которая написала сообщение (0 — не записано). */
    val speakerId: Long = 0L,
    /** Имя говорящего на момент отправки: нужно после удаления карточки. */
    val speakerName: String = "",
) {
    val isUser: Boolean get() = role == ROLE_USER
}

data class ChatError(
    val message: String,
    val needsApiKey: Boolean = false,
)

/** Одно сообщение запроса к модели. */
data class PromptMessage(val role: String, val content: String)

/**
 * Готовая разбивка запроса на части:
 * system — системная инструкция, examples — примеры диалога (пары user/assistant
 * перед историей), tail — заметка и сведения, которые ставятся в конец запроса.
 */
data class PromptParts(
    val system: String,
    val examples: List<PromptMessage> = emptyList(),
    val tail: String = "",
)

/** Подставляет {{char}} и {{user}} в текст персонажа. */
fun applyPlaceholders(text: String, character: Character): String {
    val charName = character.name.trim().ifBlank { "Персонаж" }
    val userName = character.userName.trim().ifBlank { "Пользователь" }
    return text
        .replace("{{char}}", charName, ignoreCase = true)
        .replace("{{user}}", userName, ignoreCase = true)
        .replace("<BOT>", charName)
        .replace("<USER>", userName)
}

/**
 * Системная инструкция для каждого запроса к модели.
 * В неё входят компактное описание персонажа, персона пользователя, закреплённые
 * сообщения, память о старых событиях диалога и активные записи Lorebook
 * (постоянные и те, чьи ключи встретились в последних сообщениях).
 */
fun Character.systemInstruction(
    lorebook: List<LorebookEntry> = emptyList(),
    history: List<ChatMessage> = emptyList(),
    pinned: List<ChatMessage> = history.filter { it.pinned },
    speakerOverride: SceneSpeaker? = null,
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
    builder.append(" Не пиши реплики, мысли и действия за пользователя: отвечай только за своего персонажа.")

    val personaName = userName.trim().ifBlank { "Пользователь" }
    val personaText = applyPlaceholders(userPersona.trim(), this)
    if (userName.isNotBlank() || personaText.isNotBlank()) {
        builder.append("\n\nТвой собеседник: $personaName.")
        if (personaText.isNotBlank()) builder.append(" ").append(personaText.take(MAX_USER_PERSONA_CHARS))
    }

    val sceneText = applyPlaceholders(scene.trim(), this)
    if (sceneText.isNotBlank()) {
        builder.append("\n\nНачальная сцена: где происходит действие, как расположены персонажи и какое сейчас время. ")
        builder.append("Учитывай её и не противоречь ей:\n")
        builder.append(sceneText.take(MAX_SCENE_CHARS))
    }

    val pinnedText = pinned
        .filter { it.content.isNotBlank() }
        .takeLast(MAX_PINNED_MESSAGES)
    if (pinnedText.isNotEmpty()) {
        builder.append("\n\nВажные моменты, которые пользователь закрепил в переписке (помни о них):")
        pinnedText.forEach { message ->
            builder.append("\n— ${message.content.trim().take(MAX_PINNED_CHARS)}")
        }
    }

    val memoryText = memory.trim()
    if (memoryText.isNotBlank()) {
        builder.append("\n\nПамять о прошлых событиях этого диалога (учитывай её, но не пересказывай без повода):\n")
        builder.append(memoryText.take(MAX_MEMORY_CHARS))
    }

    val active = activeLorebookEntries(lorebook, history)
        .filter { it.placement != PLACEMENT_TAIL }
    if (active.isNotEmpty()) {
        builder.append("\n\nСведения о персонаже и мире (используй, когда это уместно):")
        active.forEach { entry ->
            builder.append("\n— ${entry.title.trim().ifBlank { "Запись" }}: ${entry.content.trim()}")
        }
    }

    val guest = guestName.trim()
    if (guest.isNotEmpty()) {
        val mainName = name.trim().ifBlank { "основной персонаж" }
        builder.append("\n\nВ сцене есть гость: $guest")
        val aliases = guestAliases.map { it.trim() }.filter { it.isNotEmpty() }
        if (aliases.isNotEmpty()) {
            builder.append(" (его также зовут ${aliases.joinToString(", ")}).")
        } else {
            builder.append(".")
        }
        val guestText = applyPlaceholders(guestDescription.trim(), this)
        if (guestText.isNotBlank()) {
            builder.append(" ").append(guestText.take(MAX_GUEST_DESCRIPTION_CHARS))
        }
        builder.append(
            " Гость — второй персонаж сцены, а не главный герой. " +
                "У гостя свой отдельный ход и своя реплика. " +
                "Ты пишешь только за $mainName: не пиши реплики, мысли и действия за гостя $guest и не ставь пометку «$guest:». " +
                "Гость отвечает сам, коротко, 1–2 предложения, и его реплика в переписке помечена «$guest:». " +
                "Не меняй пол, имя и роль пользователя: он тот, кто указан в разделе «Твой собеседник»."
        )
        when (speakerOverride ?: replySpeaker(this, history)) {
            SceneSpeaker.GUEST -> {
                builder.append("\n\nСейчас пользователь обращается к гостю $guest. ")
                builder.append("Ответь только за гостя: одна короткая реплика (1–2 предложения) с пометкой «$guest:». ")
                builder.append("Не пиши реплику за $mainName.")
            }
            SceneSpeaker.MAIN -> {
                builder.append("\n\nСейчас отвечает $mainName. ")
                builder.append("Ответь за $mainName и не пиши реплики за гостя $guest.")
            }
            SceneSpeaker.BOTH -> {
                builder.append("\n\nСейчас пользователь обращается к гостю $guest и к $mainName. ")
                builder.append("Ответь одной репликой только за $mainName. Гость $guest ответит следом своим сообщением.")
            }
        }
    }
    return builder.toString()
}

/** Кто отвечает в сцене на последнее сообщение пользователя. */
enum class SceneSpeaker { MAIN, GUEST, BOTH }

/**
 * Определяет, к кому обращается пользователь: к основному персонажу,
 * к гостю или к обоим. Если имя не названо — отвечает основной персонаж.
 */
fun replySpeaker(character: Character, history: List<ChatMessage>): SceneSpeaker {
    if (character.guestName.isBlank()) return SceneSpeaker.MAIN
    val lastUser = history.lastOrNull { it.isUser }?.content ?: return SceneSpeaker.MAIN
    val guest = guestAddressed(character, history)
    val main = nameAddressed(character.name, lastUser)
    return when {
        guest && main -> SceneSpeaker.BOTH
        guest -> SceneSpeaker.GUEST
        else -> SceneSpeaker.MAIN
    }
}

/**
 * Зовёт ли пользователь гостя по имени в последнем сообщении.
 * Учитывает падежи («Артёма», «Тёме») и другие имена гостя.
 */
fun guestAddressed(character: Character, history: List<ChatMessage>): Boolean {
    val guest = character.guestName.trim()
    if (guest.isEmpty()) return false
    val lastUser = history.lastOrNull { it.isUser }?.content ?: return false
    val names = (listOf(guest) + character.guestAliases)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
    return names.any { nameAddressed(it, lastUser) }
}

/** Встречается ли имя в тексте с учётом русских падежей и обращений. */
fun nameAddressed(name: String, text: String): Boolean {
    val lowerName = name.trim().lowercase()
    if (lowerName.isEmpty()) return false
    val words = Regex("[a-zа-яё]+").findAll(text.lowercase()).map { it.value }.toList()
    val stem = lowerName.trimEnd('а', 'я', 'ь', 'й', 'е', 'и', 'о', 'у', 'ы', 'ю', 'ё')
        .ifEmpty { lowerName }
    return words.any { word ->
        word == lowerName ||
            (stem.length >= 2 && word.startsWith(stem) && word.substring(stem.length) in GUEST_NAME_ENDINGS)
    }
}

/** OOC-команда управления гостем сцены. */
sealed interface GuestCommand {
    /**
     * Подключить к сцене уже существующего персонажа с указанным именем.
     * aliases — другие имена гостя («он же Тёма»).
     * replyNow — сразу попросить модель ответить за гостя.
     */
    data class Connect(
        val name: String,
        val aliases: List<String> = emptyList(),
        val replyNow: Boolean = false,
    ) : GuestCommand

    /** Убрать гостя из сцены. */
    data object Disconnect : GuestCommand
}

private val OOC_DOUBLE_REGEX =
    Regex("^\\s*\\(\\(\\s*ooc\\s*[:：]\\s*(.+?)\\s*\\)\\)\\s*$", RegexOption.IGNORE_CASE)
private val OOC_SINGLE_REGEX =
    Regex("^\\s*\\(\\s*ooc\\s*[:：]\\s*(.+?)\\s*\\)\\s*$", RegexOption.IGNORE_CASE)

/**
 * Разбирает OOC-команду гостя в сообщении пользователя:
 * «((OOC: подключить гостя Артемий))», «((OOC: guest Артемий))»,
 * «((OOC: отключить гостя))». Возвращает null, если это не команда.
 */
fun parseGuestCommand(text: String): GuestCommand? {
    val raw = text.trim()
    val match = OOC_DOUBLE_REGEX.matchEntire(raw)
        ?: OOC_SINGLE_REGEX.matchEntire(raw)
        ?: return null
    val body = match.groupValues[1].trim().trim('"', '«', '»').trim()
    if (body.isEmpty()) return null
    val lower = body.lowercase()
    val disconnectPrefixes = listOf(
        "отключить гостя", "отключи гостя", "отключить гостей",
        "убрать гостя", "убери гостя", "удалить гостя", "удали гостя", "выключить гостя",
        "disconnect guest", "remove guest", "guest off", "guest remove",
    )
    if (disconnectPrefixes.any { lower == it || lower.startsWith("$it ") || lower.startsWith("$it,") }) {
        return GuestCommand.Disconnect
    }
    val replyPrefixes = listOf(
        "отвечай за", "ответь за", "говори за", "скажи за", "пиши за", "играй за", "ответ за",
        "reply as", "answer as", "speak as", "write as", "talk as",
    )
    var rest: String? = null
    var replyNow = false
    for (prefix in replyPrefixes) {
        if (lower.startsWith("$prefix ") || lower.startsWith("$prefix,")) {
            rest = body.substring(prefix.length)
            replyNow = true
            break
        }
    }
    if (rest == null) {
        val connectPrefixes = listOf(
            "подключить гостя", "подключи гостя", "подключить гостей",
            "добавить гостя", "добавь гостя", "позвать гостя", "позови гостя",
            "пригласить гостя", "пригласи гостя",
            "connect guest", "add guest", "invite guest", "guest add",
        )
        for (prefix in connectPrefixes) {
            if (lower == prefix || lower.startsWith("$prefix ") || lower.startsWith("$prefix,")) {
                rest = body.substring(prefix.length)
                break
            }
        }
    }
    if (rest == null && lower.startsWith("guest ")) {
        rest = body.substring("guest".length)
    }
    if (rest == null) return null
    val (name, aliases) = parseGuestNameAndAliases(rest)
    return if (name.isEmpty()) null else GuestCommand.Connect(name, aliases, replyNow)
}

/** Разделитель основного имени гостя и его других имён: «Артемий, он же Тёма». */
private val GUEST_ALIAS_SEPARATOR = Regex(
    "(?i)(?:\\s*[,;]\\s*(?:он же|она же|то есть|иначе|aka|a\\.?k\\.?a\\.?|также известен как|по прозвищу)?" +
        "|\\s+(?:он же|она же|то есть|иначе|aka|a\\.?k\\.?a\\.?|также известен как|по прозвищу))\\s*"
)

/** Делит текст после команды на имя гостя и список других имён. */
private fun parseGuestNameAndAliases(rawRest: String): Pair<String, List<String>> {
    val cleaned = rawRest.trimStart(' ', ':', '：', '-', '—', ',', '.').trim()
    val parts = cleaned.split(GUEST_ALIAS_SEPARATOR).map { it.trim() }.filter { it.isNotEmpty() }
    if (parts.isEmpty()) return "" to emptyList()
    val name = cleanGuestName(parts.first())
    val aliases = parts.drop(1)
        .map { cleanGuestName(it) }
        .filter { it.isNotEmpty() }
        .distinct()
    return name to aliases
}

/** Убирает из имени гостя слова «по имени» и хвост «в сцену/в чат». */
private fun cleanGuestName(raw: String): String {
    var name = raw.trim()
    if (name.startsWith("по имени ", ignoreCase = true)) name = name.substring("по имени ".length).trim()
    name = name
        .replace(Regex("(?i)\\s+(в|к|во)\\s+(сцену|сцене|сцены|чат|диалог|игру).*$"), "")
        .trim()
    return name.trim('"', '«', '»', '.').trim()
}

/**
 * Находит среди персонажей пользователя того, кого назвал пользователь.
 * Учитывает падежи («Артемия») и не берёт персонажа, в чате с которым идёт сцена.
 */
fun findGuestCharacter(characters: List<Character>, query: String, excludeId: Long): Character? {
    val q = query.trim()
    if (q.isEmpty()) return null
    val candidates = characters.filter { it.id != excludeId }
    val lower = q.lowercase()
    candidates.firstOrNull { it.name.trim().lowercase() == lower }?.let { return it }
    return candidates.firstOrNull { nameAddressed(it.name, q) }
}

/**
 * Системная инструкция для отдельного ответа гостя сцены.
 * Гость отвечает своим запросом со своей карточкой и общим текстом переписки.
 */
fun guestSystemInstruction(
    guest: Character,
    host: Character,
    lorebook: List<LorebookEntry> = emptyList(),
    history: List<ChatMessage> = emptyList(),
): String {
    val builder = StringBuilder()
    val guestName = host.guestName.trim().ifBlank { guest.name.trim() }
    val mainName = host.name.trim().ifBlank { "основной персонаж" }
    builder.append("Ты — персонаж по имени «$guestName».")
    val compact = compactDescription(guest.description)
    if (compact.isNotBlank()) {
        builder.append(" $compact")
    }
    if (guest.slogan.isNotBlank()) {
        builder.append(" Кратко о персонаже: ${guest.slogan.trim()}.")
    }
    if (guest.description.isBlank() && guest.slogan.isBlank()) {
        val own = applyPlaceholders(host.guestDescription.trim(), host)
        if (own.isNotBlank()) builder.append(" ").append(own.take(MAX_GUEST_DESCRIPTION_CHARS))
    }
    builder.append(" Пиши на русском языке, оставайся в образе и не упоминай, что ты ИИ или языковая модель.")
    builder.append(" Речь персонажа бери в кавычки, а описание действий и мыслей пиши без кавычек.")
    builder.append(" Отвечай коротко: 1–2 предложения.")
    builder.append(" Твоя личность, возраст, характер и манера речи берутся только из твоей карточки выше. ")
    builder.append("Держи свой тон, возраст и особенности речи из карточки (например, иронию или акцент) ")
    builder.append("и не перенимай детский или чужой тон из реплик $mainName.")

    val personaName = host.userName.trim().ifBlank { "Пользователь" }
    val personaText = applyPlaceholders(host.userPersona.trim(), host)
    builder.append("\n\nТвой собеседник: $personaName.")
    if (personaText.isNotBlank()) builder.append(" ").append(personaText.take(MAX_USER_PERSONA_CHARS))

    val sceneText = applyPlaceholders(host.scene.trim(), host)
    if (sceneText.isNotBlank()) {
        builder.append("\n\nНачальная сцена:\n")
        builder.append(sceneText.take(MAX_SCENE_CHARS))
    }

    val memoryText = host.memory.trim()
    if (memoryText.isNotBlank()) {
        builder.append("\n\nПамять о прошлых событиях этого диалога:\n")
        builder.append(memoryText.take(MAX_MEMORY_CHARS))
    }

    val active = activeLorebookEntries(lorebook, history)
    if (active.isNotEmpty()) {
        builder.append("\n\nСведения о персонаже и мире (используй, когда это уместно):")
        active.forEach { entry ->
            builder.append("\n— ${entry.title.trim().ifBlank { "Запись" }}: ${entry.content.trim()}")
        }
    }

    builder.append("\n\nТы — гость сцены. В сцене также есть $mainName и $personaName.")
    builder.append(" В переписке реплики $mainName помечены «$mainName:», а твои прошлые реплики — «$guestName:».")
    builder.append(" Ты не $mainName: не пиши его слова, мысли, действия и биографию и не отвечай вместо него.")
    builder.append(" Сейчас говоришь только ты. Напиши одну реплику за $guestName.")
    builder.append(" Не начинай реплику со своего имени и не ставь пометку «$guestName:» — её добавит приложение.")
    builder.append(" Не пиши реплики, мысли и действия за $mainName и за $personaName.")
    builder.append(" Не меняй имя, пол и роль пользователя: он тот, кто указан в разделе «Твой собеседник».")

    val note = applyPlaceholders(guest.postHistory.trim(), guest)
    if (note.isNotBlank()) {
        builder.append("\n\nНапоминание перед ответом:\n")
        builder.append(note.take(MAX_POST_HISTORY_CHARS))
    }
    return builder.toString()
}

/** Собирает запрос для отдельного ответа гостя сцены. */
fun guestPrompt(
    guest: Character,
    host: Character,
    lorebook: List<LorebookEntry> = emptyList(),
    history: List<ChatMessage> = emptyList(),
): PromptParts = PromptParts(
    system = guestSystemInstruction(guest, host, lorebook, history),
    examples = parseDialogueExamples(guest.examples, guest),
)

/** Возвращает имя гостя, если сообщение начинается с его пометки «Имя:», иначе null. */
fun guestSpeakerName(character: Character, content: String): String? {
    val guest = character.guestName.trim()
    if (guest.isEmpty()) return null
    val names = (listOf(guest) + character.guestAliases).map { it.trim() }.filter { it.isNotEmpty() }
    val text = content.trimStart()
    for (raw in names) {
        val escaped = Regex.escape(raw)
        val match = Regex(
            "^[*_~«»\"']*$escaped[*_~«»\"']*\\s*[:：][*_~«»\"']*\\s*",
            RegexOption.IGNORE_CASE,
        ).find(text)
        if (match != null) return guest
    }
    return null
}

/**
 * Возвращает участника группового чата, если сообщение начинается с его
 * пометки «Имя:», иначе null. Список участников — без основного персонажа чата.
 */
fun participantSpeaker(participants: List<Character>, content: String): Character? {
    val text = content.trimStart()
    if (text.isEmpty()) return null
    for (participant in participants) {
        val name = participant.name.trim()
        if (name.isEmpty()) continue
        val escaped = Regex.escape(name)
        val match = Regex(
            "^[*_~«»\"']*$escaped[*_~«»\"']*\\s*[:：][*_~«»\"']*\\s*",
            RegexOption.IGNORE_CASE,
        ).find(text)
        if (match != null) return participant
    }
    return null
}

/**
 * Готовит историю для группового запроса: реплики основного персонажа
 * получают его пометку имени, чтобы модель не путала голоса.
 */
fun historyForGroup(
    history: List<ChatMessage>,
    host: Character,
    participants: List<Character>,
): List<ChatMessage> {
    val mainName = host.name.trim().ifBlank { "Персонаж" }
    val participantIds = participants.map { it.id }.toSet()
    return history.map { message ->
        if (message.isUser) return@map message
        // Записанный говорящий надёжнее пометки в тексте: карточку могли переименовать.
        if (message.speakerId != 0L) {
            if (message.speakerId == host.id) {
                message.copy(content = "$mainName: ${message.content.trim()}")
            } else if (message.speakerId in participantIds) {
                message
            } else {
                message
            }
        } else if (participantSpeaker(participants, message.content) == null) {
            message.copy(content = "$mainName: ${message.content.trim()}")
        } else {
            message
        }
    }
}

/** Слово-ответ, которым участник пропускает свой ход. */
const val PASS_TURN_TOKEN = "ПРОПУСК"

/**
 * Ответил ли участник «ПРОПУСК»: тогда реплика не сохраняется, ход идёт дальше.
 * Допускаются кавычки, скобки, звёздочки, точка и регистр.
 */
fun isPassTurnReply(reply: String): Boolean {
    val cleaned = reply.trim().trim('*', '_', '~', '"', '\'', '«', '»', '(', ')', '[', ']', '.', '!', '…', ' ')
    return cleaned.equals(PASS_TURN_TOKEN, ignoreCase = true) ||
        cleaned.equals("ПАСС", ignoreCase = true) ||
        cleaned.equals("SKIP", ignoreCase = true)
}

/**
 * Кто отвечает в групповом чате: по очереди (основной персонаж и участники)
 * или те, кого пользователь назвал по имени. Пустой список — никто не назван.
 */
fun groupResponders(
    host: Character,
    participants: List<Character>,
    history: List<ChatMessage>,
): List<Character> {
    if (participants.isEmpty()) return emptyList()
    val lastUser = history.lastOrNull { it.isUser }?.content ?: return emptyList()
    if (host.groupMode == GROUP_MODE_ADDRESSED) {
        val named = participants.filter { nameAddressed(it.name, lastUser) }
        val hostNamed = nameAddressed(host.name, lastUser)
        return buildList {
            if (hostNamed) add(host)
            addAll(named)
        }
    }
    return listOf(host) + participants
}

/**
 * Кто отвечает в групповом чате; если не назван никто, отвечает основной персонаж.
 */
fun groupRespondersOrHost(
    host: Character,
    participants: List<Character>,
    history: List<ChatMessage>,
): List<Character> = groupResponders(host, participants, history).ifEmpty { listOf(host) }

/**
 * Системная инструкция для участника группового чата. У каждого участника
 * своя карточка, а сцена, память, лорбук и история — общие.
 */
fun groupSystemInstruction(
    speaker: Character,
    host: Character,
    participants: List<Character>,
    lorebook: List<LorebookEntry> = emptyList(),
    history: List<ChatMessage> = emptyList(),
    speakerNote: String = "",
    allowPassTurn: Boolean = false,
): String {
    val builder = StringBuilder()
    val speakerName = speaker.name.trim().ifBlank { "Персонаж" }
    builder.append("Ты — персонаж по имени «$speakerName».")
    val compact = compactDescription(speaker.description)
    if (compact.isNotBlank()) {
        builder.append(" $compact")
    }
    if (speaker.slogan.isNotBlank()) {
        builder.append(" Кратко о персонаже: ${speaker.slogan.trim()}.")
    }
    builder.append(" Пиши на русском языке, оставайся в образе и не упоминай, что ты ИИ или языковая модель.")
    builder.append(" Речь персонажа бери в кавычки, а описание действий и мыслей пиши без кавычек.")
    builder.append(" Твоя личность, возраст, характер и манера речи берутся только из твоей карточки выше.")
    builder.append(" Отвечай коротко: 1–4 предложения.")
    builder.append(" Не пиши реплики, мысли и действия за пользователя и за других персонажей.")

    val personaName = host.userName.trim().ifBlank { "Пользователь" }
    val personaText = applyPlaceholders(host.userPersona.trim(), host)
    if (host.userName.isNotBlank() || personaText.isNotBlank()) {
        builder.append("\n\nТвой собеседник: $personaName.")
        if (personaText.isNotBlank()) builder.append(" ").append(personaText.take(MAX_USER_PERSONA_CHARS))
    }

    val sceneText = applyPlaceholders(host.scene.trim(), host)
    if (sceneText.isNotBlank()) {
        builder.append("\n\nОбщая сцена этого группового чата (одна для всех участников):\n")
        builder.append(sceneText.take(MAX_SCENE_CHARS))
    }

    val pinnedText = history.filter { it.pinned && it.content.isNotBlank() }.takeLast(MAX_PINNED_MESSAGES)
    if (pinnedText.isNotEmpty()) {
        builder.append("\n\nВажные моменты, которые пользователь закрепил в переписке (помни о них):")
        pinnedText.forEach { message ->
            builder.append("\n— ${message.content.trim().take(MAX_PINNED_CHARS)}")
        }
    }

    val memoryText = host.memory.trim()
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

    val noteText = speakerNote.trim()
    if (noteText.isNotBlank()) {
        builder.append("\n\nТвоя личная заметка о прошлых событиях этого чата (помни её, но не пересказывай без повода):\n")
        builder.append(noteText.take(MAX_MEMORY_CHARS))
    }

    val all = listOf(host) + participants.filter { it.id != host.id }
    val others = all.filter { it.id != speaker.id }
    if (others.isNotEmpty()) {
        val names = others.joinToString(", ") { it.name.trim() }
        builder.append("\n\nЭто групповой чат. Вместе с тобой в нём участвуют: $names и пользователь $personaName.")
        builder.append(" В переписке реплики каждого персонажа помечены его именем «Имя:».")
        builder.append(" Ты — $speakerName. Не пиши за других участников и не отвечай вместо них.")
    }
    builder.append("\n\nСейчас говоришь только ты. Напиши одну реплику за $speakerName.")
    builder.append(" Не начинай реплику со своего имени и не ставь пометку «$speakerName:» — её добавит приложение.")
    if (allowPassTurn) {
        builder.append(" Если в этой сцене тебе нечего сказать или ты не участвуешь в разговоре, ответь одним словом $PASS_TURN_TOKEN без пояснений — тогда твоя реплика не появится.")
    }
    builder.append(" Не меняй имя, пол и роль пользователя: он тот, кто указан в разделе «Твой собеседник».")

    val note = applyPlaceholders(speaker.postHistory.trim(), speaker)
    if (note.isNotBlank()) {
        builder.append("\n\nНапоминание перед ответом:\n")
        builder.append(note.take(MAX_POST_HISTORY_CHARS))
    }
    return builder.toString()
}

/** Собирает запрос для участника группового чата. */
fun groupPrompt(
    speaker: Character,
    host: Character,
    participants: List<Character>,
    lorebook: List<LorebookEntry> = emptyList(),
    history: List<ChatMessage> = emptyList(),
    speakerNote: String = "",
    allowPassTurn: Boolean = false,
): PromptParts = PromptParts(
    system = groupSystemInstruction(speaker, host, participants, lorebook, history, speakerNote, allowPassTurn),
    examples = parseDialogueExamples(speaker.examples, speaker),
)

/**
 * Готовит историю для запроса гостя: реплики основного персонажа получают
 * его пометку имени, чтобы модель не путала свой голос с чужим.
 */
fun historyForGuest(history: List<ChatMessage>, character: Character): List<ChatMessage> {
    val mainName = character.name.trim().ifBlank { "Персонаж" }
    return history.map { message ->
        if (!message.isUser && guestSpeakerName(character, message.content) == null) {
            message.copy(content = "$mainName: ${message.content.trim()}")
        } else {
            message
        }
    }
}

/** Убирает из ответа гостя пометку имени в начале: «Артём: » и т. п. */
fun cleanGuestReply(reply: String, guestName: String, aliases: List<String> = emptyList()): String {
    val text = reply.trim()
    if (text.isEmpty()) return ""
    val names = (listOf(guestName) + aliases).map { it.trim() }.filter { it.isNotEmpty() }
    for (raw in names) {
        val escaped = Regex.escape(raw)
        val match = Regex(
            "^[*_~«»\"']*$escaped[*_~«»\"']*\\s*[:：][*_~«»\"']*\\s*",
            RegexOption.IGNORE_CASE,
        ).find(text)
        if (match != null) {
            val body = text.substring(match.range.last + 1).trim()
            if (body.isNotEmpty()) return body
        }
    }
    return text
}



/** Часть ответа модели от имени одного персонажа. */
data class ReplySegment(val isGuest: Boolean, val content: String)

/**
 * Делит ответ модели на реплики персонажей: основного персонажа и гостя.
 * Строка, которая начинается с имени гостя, открывает реплику гостя.
 * Пометка «Имя:» остаётся у реплики гостя.
 */
fun splitGuestReply(reply: String, character: Character): List<ReplySegment> {
    val guest = character.guestName.trim()
    val text = reply.trim()
    if (text.isEmpty()) return emptyList()
    if (guest.isEmpty()) return listOf(ReplySegment(false, text))
    val guestNames = (listOf(guest) + character.guestAliases)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
    val mainName = character.name.trim()
    val segments = ArrayList<Pair<Boolean, StringBuilder>>()
    fun append(isGuest: Boolean, line: String) {
        if (segments.isEmpty() || segments.last().first != isGuest) {
            segments.add(isGuest to StringBuilder())
        }
        val sb = segments.last().second
        if (sb.isNotEmpty()) sb.append("\n")
        sb.append(line)
    }
    text.lines().forEach { rawLine ->
        val line = rawLine.trimEnd()
        val trimmed = line.trim()
        val guestRest = matchSpeakerLine(trimmed, guestNames)
        val mainRest = if (guestRest == null && mainName.isNotEmpty()) {
            matchSpeakerLine(trimmed, listOf(mainName))
        } else {
            null
        }
        when {
            guestRest != null -> if (guestRest.isNotEmpty()) append(true, guestRest)
            mainRest != null -> if (mainRest.isNotEmpty()) append(false, mainRest)
            trimmed.isEmpty() -> if (segments.isNotEmpty()) append(segments.last().first, "")
            segments.isNotEmpty() && segments.last().first -> append(true, line.trimStart())
            else -> append(false, line.trimStart())
        }
    }
    val parts = segments.mapNotNull { (isGuest, sb) ->
        val body = sb.toString().trim()
        if (body.isEmpty()) return@mapNotNull null
        val content = if (isGuest) "$guest: $body" else body
        ReplySegment(isGuest, content)
    }
    // Если реплики смешались, сначала идёт основной персонаж, потом гость.
    return parts.sortedBy { it.isGuest }
}

/** Возвращает текст после имени говорящего, если строка начинается с имени. */
private fun matchSpeakerLine(line: String, names: List<String>): String? {
    if (line.isEmpty()) return null
    for (rawName in names) {
        val name = rawName.trim()
        if (name.isEmpty()) continue
        val escaped = Regex.escape(name)
        val colon = Regex(
            "^[*_~«»\"']*$escaped[*_~«»\"']*\\s*[:：]\\s*(.*)$",
            RegexOption.IGNORE_CASE,
        ).matchEntire(line)
        if (colon != null) return colon.groupValues[1].trim()
        val dash = Regex(
            "^[*_~«»\"']*$escaped[*_~«»\"']*\\s*[—–-]\\s+(.*)$",
            RegexOption.IGNORE_CASE,
        ).matchEntire(line)
        if (dash != null) return dash.groupValues[1].trim()
        if (Regex("^[*_~«»\"']*$escaped[*_~«»\"']*$", RegexOption.IGNORE_CASE).matches(line)) return ""
    }
    return null
}

/** Окончания, которые бывают у имён в русских падежах и обращениях. */
private val GUEST_NAME_ENDINGS = setOf(
    "", "а", "я", "у", "ю", "е", "и", "ы", "о",
    "ом", "ем", "ой", "ей", "ою", "ею",
    "ам", "ям", "ах", "ях", "ами", "ями",
    "ий", "ия", "ию", "ием", "ии", "ь", "ью",
    "ка", "ку", "ке", "ки", "кой", "кою", "ька", "ьку", "ьке", "ьки",
)

/**
 * Собирает все части запроса: системную инструкцию, примеры диалога
 * (из карточки и удачные ответы из старой переписки) и конец запроса
 * (записи Lorebook с позицией «в конце» и заметку персонажа).
 */
fun Character.buildPrompt(
    lorebook: List<LorebookEntry> = emptyList(),
    history: List<ChatMessage> = emptyList(),
    speakerOverride: SceneSpeaker? = null,
): PromptParts {
    val system = systemInstruction(lorebook, history, speakerOverride = speakerOverride)

    val fewShot = ArrayList<PromptMessage>()
    fewShot.addAll(parseDialogueExamples(examples, this))
    fewShot.addAll(likedHistoryExamples(history))

    val tailBuilder = StringBuilder()
    val tailEntries = activeLorebookEntries(lorebook, history)
        .filter { it.placement == PLACEMENT_TAIL }
    if (tailEntries.isNotEmpty()) {
        tailBuilder.append("Сведения о мире, важные прямо сейчас:")
        tailEntries.forEach { entry ->
            tailBuilder.append("\n— ${entry.title.trim().ifBlank { "Запись" }}: ${entry.content.trim()}")
        }
    }
    val note = applyPlaceholders(postHistory.trim(), this)
    if (note.isNotBlank()) {
        if (tailBuilder.isNotEmpty()) tailBuilder.append("\n\n")
        tailBuilder.append("Напоминание перед ответом:\n").append(note.take(MAX_POST_HISTORY_CHARS))
    }

    return PromptParts(
        system = system,
        examples = fewShot,
        tail = tailBuilder.toString(),
    )
}

/**
 * Разбирает примеры диалога из карточки. Понимает формат Character Card V2
 * («<START>», строки «{{user}}: …» и «{{char}}: …»), а также строки
 * «Пользователь: …» и «Персонаж: …».
 */
fun parseDialogueExamples(raw: String, character: Character): List<PromptMessage> {
    val text = raw.trim()
    if (text.isEmpty()) return emptyList()
    val charName = character.name.trim()
    val userName = character.userName.trim()
    val blocks = if (text.contains("<START>", ignoreCase = true)) {
        Regex("(?i)<START>").split(text)
    } else {
        listOf(text)
    }
    val result = ArrayList<PromptMessage>()
    blocks.forEach { block ->
        var currentRole: String? = null
        val current = StringBuilder()
        fun flush() {
            val role = currentRole
            val body = current.toString().trim()
            current.clear()
            if (role == null || body.isEmpty()) return
            if (result.isNotEmpty() && result.last().role == role) {
                result[result.lastIndex] = PromptMessage(role, result.last().content + "\n" + body)
            } else {
                result.add(PromptMessage(role, body))
            }
        }
        block.lines().forEach { line ->
            val speaker = speakerOf(line, charName, userName)
            if (speaker != null) {
                flush()
                currentRole = speaker.first
                current.append(speaker.second)
            } else {
                if (current.isNotEmpty()) current.append("\n")
                current.append(line.trimEnd())
            }
        }
        flush()
    }
    return result
        .filter { it.content.isNotBlank() }
        .map { PromptMessage(it.role, applyPlaceholders(it.content, character)) }
        .take(MAX_EXAMPLE_MESSAGES)
}

/** Возвращает роль и начало реплики, если строка начинается с имени говорящего. */
private fun speakerOf(line: String, charName: String, userName: String): Pair<String, String>? {
    val colon = line.indexOf(':')
    if (colon < 0 || colon > 40) return null
    val label = line.substring(0, colon)
        .trim()
        .lowercase()
        .trim('{', '}', '<', '>', ' ')
    if (label.isEmpty()) return null
    val isUser = label in USER_LABELS || (userName.isNotBlank() && label == userName.lowercase())
    val isChar = label in CHAR_LABELS || (charName.isNotBlank() && label == charName.lowercase())
    val rest = line.substring(colon + 1).trimStart()
    return when {
        isUser && !isChar -> ROLE_USER to rest
        isChar && !isUser -> ROLE_ASSISTANT to rest
        else -> null
    }
}

/** Удачные ответы (оценка «нравится») из старой переписки как примеры стиля. */
private fun likedHistoryExamples(history: List<ChatMessage>): List<PromptMessage> {
    val old = history.dropLast(ACTIVE_HISTORY_MESSAGES)
    if (old.size < 2) return emptyList()
    val pairs = ArrayList<Pair<ChatMessage, ChatMessage>>()
    for (index in 1 until old.size) {
        val prev = old[index - 1]
        val current = old[index]
        if (prev.isUser && !current.isUser && current.feedback > 0 &&
            prev.content.isNotBlank() && current.content.isNotBlank()
        ) {
            pairs.add(prev to current)
        }
    }
    return pairs.takeLast(MAX_LIKED_EXAMPLES).flatMap { (user, assistant) ->
        listOf(
            PromptMessage(ROLE_USER, user.content.trim()),
            PromptMessage(ROLE_ASSISTANT, assistant.content.trim()),
        )
    }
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

/** Активная запись Lorebook и причина, почему она попала в запрос. */
data class ActiveLorebookEntry(
    val entry: LorebookEntry,
    /** Ключевые слова, которые встретились в последних сообщениях. */
    val matchedKeys: List<String>,
    /** Короткая причина на русском: «постоянная запись», «ключи: лес» и т. п. */
    val reason: String,
)

/** Снимок того, что уходит модели в следующем запросе. */
data class PromptPreview(
    val system: String,
    val examples: List<PromptMessage>,
    val history: List<PromptMessage>,
    val tail: String,
    val lorebook: List<ActiveLorebookEntry>,
)

private data class LorebookScore(
    val entry: LorebookEntry,
    val score: Int,
    val matchedKeys: List<String>,
    val reason: String,
)

/**
 * Возвращает активные записи Lorebook в порядке важности (World Info).
 * Запись активна, если она постоянная, или в её последних сообщениях
 * (глубина поиска) встретился хотя бы один основной ключ и все дополнительные.
 * Чем больше порядок, тем выше приоритет. Суммарная длина ограничена.
 */
fun activeLorebookEntries(
    lorebook: List<LorebookEntry>,
    history: List<ChatMessage>,
): List<LorebookEntry> = activeLorebookMatches(lorebook, history).map { it.entry }

/**
 * То же, что [activeLorebookEntries], но с подробностями: какие ключи сработали
 * и почему запись активна. Нужно для экрана «Что уходит модели».
 */
fun activeLorebookMatches(
    lorebook: List<LorebookEntry>,
    history: List<ChatMessage>,
): List<ActiveLorebookEntry> {
    if (lorebook.isEmpty()) return emptyList()
    val lastUser = history.lastOrNull { it.isUser }?.content?.lowercase().orEmpty()

    val scored = lorebook.mapNotNull { entry ->
        val content = entry.content.trim()
        if (content.isEmpty()) return@mapNotNull null
        val keys = entry.keys.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
        val secondary = entry.secondaryKeys.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
        val depth = entry.scanDepth.coerceIn(1, MAX_LOREBOOK_SCAN_DEPTH)
        val recent = history.takeLast(depth)
        val haystack = recent.joinToString("\n") { it.content }.lowercase()

        val matched: List<String>
        val score: Int
        val reason: String
        when {
            entry.constant || (keys.isEmpty() && secondary.isEmpty()) -> {
                matched = emptyList()
                score = 0
                reason = if (entry.constant) "постоянная запись" else "без ключей — всегда в запросе"
            }
            keys.isEmpty() || keys.none { haystack.contains(it) } -> return@mapNotNull null
            secondary.isNotEmpty() && secondary.any { !haystack.contains(it) } -> return@mapNotNull null
            else -> {
                val hit = keys.filter { haystack.contains(it) }
                val inLastUser = hit.count { lastUser.contains(it) }
                val precision = hit.maxOf { it.length }.coerceAtMost(40)
                matched = entry.keys.filter { key -> key.trim().lowercase() in hit } +
                    entry.secondaryKeys.filter { key -> key.trim().lowercase() in secondary }
                score = 100 + hit.size * 20 + inLastUser * 30 + precision
                reason = "ключи: " + matched.joinToString(", ")
            }
        }
        LorebookScore(entry, score, matched.distinct(), reason)
    }.sortedWith(
        compareByDescending<LorebookScore> { it.entry.order }
            .thenByDescending { it.score },
    )

    val result = ArrayList<ActiveLorebookEntry>()
    var budget = MAX_LOREBOOK_CHARS
    for (item in scored) {
        val entry = item.entry
        val content = entry.content.trim()
        if (content.length <= budget) {
            result.add(ActiveLorebookEntry(entry, item.matchedKeys, item.reason))
            budget -= content.length
        } else if (budget >= MIN_LOREBOOK_ENTRY_CHARS) {
            val cut = entry.copy(content = content.take(budget).trimEnd() + "…")
            result.add(ActiveLorebookEntry(cut, item.matchedKeys, item.reason))
            break
        } else {
            break
        }
    }
    return result
}

/**
 * Собирает тот же запрос, что уйдёт модели: системную инструкцию, примеры,
 * последние сообщения истории (с лимитом по длине) и конец запроса.
 */
fun Character.buildPromptPreview(
    lorebook: List<LorebookEntry> = emptyList(),
    history: List<ChatMessage> = emptyList(),
): PromptPreview {
    val parts = buildPrompt(lorebook, history)
    val tail = parts.tail.trim()
    val trimmed = trimHistory(history)
    val messages = ArrayList<PromptMessage>()
    var tailAttached = false
    trimmed.forEachIndexed { index, message ->
        var content = message.content.ifBlank {
            if (message.imagePath.isNotBlank()) "Посмотри на это изображение." else ""
        }
        if (index == trimmed.lastIndex && tail.isNotEmpty() && message.isUser && content.isNotBlank()) {
            content = content.trimEnd() + "\n\n" + tail
            tailAttached = true
        }
        if (content.isBlank()) return@forEachIndexed
        messages.add(PromptMessage(message.role, content))
    }
    if (tail.isNotEmpty() && !tailAttached) {
        messages.add(PromptMessage("system", tail))
    }
    return PromptPreview(
        system = parts.system.trim(),
        examples = parts.examples,
        history = messages,
        tail = tail,
        lorebook = activeLorebookMatches(lorebook, history),
    )
}

/** Системная инструкция для обновления сводки (памяти) диалога. */
fun memorySummarySystemPrompt(): String =
    "Ты ведёшь память о диалоге пользователя с персонажем. " +
        "Составляй краткую сводку по разделам: «Отношения:» (кто кому кем приходится, как относятся), " +
        "«События:» (что произошло), «Договорённости:» (обещания, планы), «Чувства:» (что чувствуют герои), " +
        "«Прочее:» (важные детали). Пиши на русском языке, коротко, короткими фразами. " +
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

/** Системная инструкция для автосбора фактов из переписки в память. */
fun factsExtractionSystemPrompt(): String =
    "Ты помогаешь запоминать важное из переписки пользователя с персонажем. " +
        "Выпиши только новые факты: кто есть кто, отношения, события, договорённости, привычки, " +
        "важные детали о персонаже, пользователе и других героях. " +
        "Не повторяй то, что уже есть в памяти, не пиши приветствия, мелочи и пустые слова. " +
        "Каждый факт — с новой строки, коротко, на русском языке, без нумерации. " +
        "Если новых важных фактов нет, верни только слово НЕТ."

/** Текст запроса для автосбора фактов с учётом текущей памяти и новых сообщений. */
fun factsExtractionUserPrompt(memory: String, messages: List<ChatMessage>): String {
    val builder = StringBuilder()
    if (memory.isNotBlank()) {
        builder.append("Уже в памяти:\n").append(memory.trim()).append("\n\n")
    }
    builder.append("Новые сообщения диалога:\n")
    messages.forEach { message ->
        val speaker = if (message.isUser) "Пользователь" else "Персонаж"
        builder.append(speaker).append(": ").append(message.content.trim()).append("\n")
    }
    builder.append("\nВыпиши только новые важные факты из этих сообщений. Если новых фактов нет, верни НЕТ.")
    return builder.toString()
}

/**
 * Разбирает ответ модели при автосборе фактов: одна строка — один факт.
 * Убирает маркеры списка, повторы и факты, которые уже есть в памяти.
 */
fun parseExtractedFacts(raw: String, existingMemory: String = ""): List<String> {
    val known = existingMemory.lowercase()
    val result = LinkedHashSet<String>()
    raw.lines().forEach { line ->
        val cleaned = line.trim()
            .removePrefix("- ")
            .removePrefix("— ")
            .removePrefix("– ")
            .removePrefix("• ")
            .removePrefix("* ")
            .trim()
            .trim('"', '«', '»')
            .replace(Regex("^\\d+[.)]\\s*"), "")
            .trim()
        if (cleaned.length < 3) return@forEach
        val fact = cleaned.take(MAX_MEMORY_FACT_CHARS).trimEnd()
        if (fact.isEmpty() || fact.endsWith(":")) return@forEach
        val lower = fact.lowercase()
        if (lower == "нет" || lower == "нет." || lower.startsWith("нет новых факт") || lower.startsWith("нет фактов")) {
            return@forEach
        }
        if (known.contains(lower)) return@forEach
        if (result.any { it.equals(fact, ignoreCase = true) }) return@forEach
        result.add(fact)
    }
    return result.take(MAX_FACTS_PER_RUN)
}

/** Дописывает новые факты в память. Старые записи сохраняются. */
fun appendFactsToMemory(memory: String, facts: List<String>): String {
    if (facts.isEmpty()) return memory
    val base = memory.trimEnd()
    val block = facts.joinToString("\n") { "— $it" }
    val header = "Факты:"
    val lastHeader = base.lastIndexOf(header)
    val factsAtEnd = lastHeader >= 0 && !base.substring(lastHeader + header.length).contains("\n\n")
    val combined = when {
        base.isEmpty() -> "$header\n$block"
        factsAtEnd -> "$base\n$block"
        else -> "$base\n\n$header\n$block"
    }
    if (combined.length <= MAX_MEMORY_CHARS) return combined
    // Если памяти стало слишком много, убираем самые старые строки сверху,
    // чтобы новые факты остались в памяти.
    var trimmed = combined
    while (trimmed.length > MAX_MEMORY_CHARS) {
        val newline = trimmed.indexOf('\n')
        if (newline < 0) break
        trimmed = trimmed.substring(newline + 1)
    }
    return trimmed.take(MAX_MEMORY_CHARS)
}

private const val MAX_FACTS_PER_RUN = 8
private const val MAX_MEMORY_FACT_CHARS = 220
private const val MAX_LOREBOOK_CHARS = 8000
private const val MIN_LOREBOOK_ENTRY_CHARS = 200
private const val MAX_DESCRIPTION_CHARS = 3000
private const val MAX_SCENE_CHARS = 2000
private const val MAX_USER_PERSONA_CHARS = 1500
private const val MAX_POST_HISTORY_CHARS = 1500
private const val MAX_PINNED_MESSAGES = 5
private const val MAX_PINNED_CHARS = 400
private const val MAX_EXAMPLE_MESSAGES = 30
private const val MAX_LIKED_EXAMPLES = 3
private const val MAX_GUEST_DESCRIPTION_CHARS = 800
private val USER_LABELS = setOf("user", "пользователь", "собеседник", "ты")
private val CHAR_LABELS = setOf("char", "character", "bot", "assistant", "персонаж", "ассистент", "бот")
