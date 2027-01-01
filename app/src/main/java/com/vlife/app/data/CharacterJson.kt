package com.vlife.app.data

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Разбор JSON-файлов персонажа и Lorebook.
 * Формат нестрогий: поддерживаются разные имена полей, которые встречаются
 * в выгрузках Character.AI и похожих приложениях.
 */
object CharacterJson {

    private val NAME_FIELDS = listOf("name", "char_name", "character_name")
    private val SLOGAN_FIELDS = listOf("slogan", "tagline", "short_description", "title", "subtitle")
    private val DESCRIPTION_FIELDS = listOf("description", "char_persona", "persona", "definition", "prompt")
    private val GREETING_FIELDS = listOf("greeting", "first_message", "first_mes", "char_greeting", "greeting_message")
    private val AVATAR_FIELDS = listOf("avatar", "emoji", "avatar_emoji", "icon")
    private val AUTHOR_FIELDS = listOf("author", "creator", "creator_name", "owner")
    private val LOREBOOK_FIELDS = listOf("lorebook", "lore_book", "lore", "book", "world_book", "character_book")
    private val EXAMPLE_FIELDS = listOf("mes_example", "examples", "example_dialogs", "example_messages")
    private val POST_HISTORY_FIELDS = listOf("post_history_instructions", "post_history", "post_instructions")
    private val PERSONALITY_FIELDS = listOf("personality")

    fun parseCharacter(raw: String): Result<ImportedCharacter> = runCatching {
        val root = parseRoot(raw)
        val obj = when (root) {
            is JSONObject -> unwrapCharacter(root)
            else -> throw IllegalArgumentException("Ожидался JSON-объект с данными персонажа.")
        }

        val name = firstString(obj, NAME_FIELDS).trim()
        if (name.isEmpty()) {
            throw IllegalArgumentException("В JSON не найдено имя персонажа (поле name).")
        }

        var description = firstString(obj, DESCRIPTION_FIELDS).trim()
        val personality = firstString(obj, PERSONALITY_FIELDS).trim()
        if (personality.isNotEmpty() && !description.contains(personality)) {
            description = listOf(description, "Характер: $personality").filter { it.isNotBlank() }.joinToString("\n\n")
        }
        val scenario = obj.optString("scenario").trim()
        if (scenario.isNotEmpty() && !description.contains(scenario)) {
            description = listOf(description, "Сцена: $scenario").filter { it.isNotBlank() }.joinToString("\n\n")
        }
        val slogan = firstString(obj, SLOGAN_FIELDS).trim()
        if (description.isEmpty()) description = slogan
        val greeting = firstString(obj, GREETING_FIELDS).trim().ifEmpty {
            "Привет! Меня зовут $name."
        }
        val avatar = firstString(obj, AVATAR_FIELDS).trim().ifEmpty { "✨" }.let { normalizeEmoji(it) }
        val author = normalizeAuthor(firstString(obj, AUTHOR_FIELDS))

        val lorebook = LOREBOOK_FIELDS
            .firstNotNullOfOrNull { key -> obj.opt(key)?.takeIf { it != JSONObject.NULL } }
            ?.let { parseEntries(it) }
            .orEmpty()
        val examples = firstString(obj, EXAMPLE_FIELDS).trim()
        val postHistory = firstString(obj, POST_HISTORY_FIELDS).trim()
        val altGreetings = when (val value = obj.opt("alternate_greetings")) {
            is JSONArray -> parseStringArray(value)
            is String -> value.lines().map { it.trim() }.filter { it.isNotEmpty() }
            else -> emptyList()
        }
        val vlife = obj.optJSONObject("extensions")?.optJSONObject("vlife")
        val userName = firstString(obj, listOf("user_name", "userName"))
            .ifEmpty { vlife?.optString("user_name").orEmpty() }
            .trim()
        val userPersona = firstString(obj, listOf("user_persona", "userPersona"))
            .ifEmpty { vlife?.optString("user_persona").orEmpty() }
            .trim()
        val guestName = firstString(obj, listOf("guest_name", "guestName"))
            .ifEmpty { vlife?.optString("guest_name").orEmpty() }
            .trim()
        val guestDescription = firstString(obj, listOf("guest_description", "guestDescription"))
            .ifEmpty { vlife?.optString("guest_description").orEmpty() }
            .trim()
        val guestAliases = (parseStringArray(obj.optJSONArray("guest_aliases")) +
            (vlife?.optJSONArray("guest_aliases")?.let { parseStringArray(it) } ?: emptyList()))
            .distinctBy { it.lowercase() }

        ImportedCharacter(
            name = name,
            slogan = slogan,
            description = description,
            greeting = greeting,
            avatar = avatar,
            author = author,
            lorebook = lorebook,
            examples = examples,
            postHistory = postHistory,
            userName = userName,
            userPersona = userPersona,
            altGreetings = altGreetings,
            guestName = guestName,
            guestAliases = guestAliases,
            guestDescription = guestDescription,
        )
    }

    /**
     * Сохраняет карточку персонажа в формате Character Card V2: её можно
     * импортировать обратно в vLife или открыть в других приложениях.
     * Lorebook уходит в поле character_book.
     */
    fun exportCharacter(character: Character, lorebook: List<LorebookEntry>): String {
        val data = JSONObject()
        data.put("name", character.name)
        data.put("description", character.description)
        data.put("personality", "")
        data.put("scenario", character.scene)
        data.put("first_mes", character.greeting)
        data.put("mes_example", character.examples)
        data.put("creator_notes", character.slogan)
        data.put("system_prompt", "")
        data.put("post_history_instructions", character.postHistory)
        data.put("alternate_greetings", JSONArray(character.altGreetings))
        data.put("tags", JSONArray())
        data.put("creator", character.author)
        data.put("character_version", "1.0")
        data.put("avatar", if (AvatarStore.isLocalPath(character.avatar)) "✨" else character.avatar)

        val book = JSONObject()
        val entries = JSONArray()
        lorebook.forEach { entry ->
            entries.put(
                JSONObject()
                    .put("comment", entry.title)
                    .put("key", JSONArray(entry.keys))
                    .put("secondary_keys", JSONArray(entry.secondaryKeys))
                    .put("content", entry.content)
                    .put("constant", entry.constant)
                    .put("order", entry.order)
                    .put("scan_depth", entry.scanDepth)
                    .put("placement", entry.placement),
            )
        }
        book.put("entries", entries)
        data.put("character_book", book)

        val vlife = JSONObject()
        vlife.put("version", 1)
        vlife.put("user_name", character.userName)
        vlife.put("user_persona", character.userPersona)
        vlife.put("guest_name", character.guestName)
        vlife.put("guest_aliases", JSONArray(character.guestAliases))
        vlife.put("guest_description", character.guestDescription)
        data.put("extensions", JSONObject().put("vlife", vlife))

        val root = JSONObject()
        root.put("spec", "chara_card_v2")
        root.put("spec_version", "2.0")
        root.put("data", data)
        return root.toString(2)
    }

    /**
     * Сохраняет записи Lorebook в JSON. Формат совпадает с тем, что понимает [parseLorebook],
     * поэтому файл можно загрузить обратно в vLife.
     */
    fun exportLorebook(entries: List<LorebookEntryDraft>): String {
        val root = JSONObject()
        root.put("format", "vlife-lorebook")
        root.put("version", 1)
        root.put("exportedAt", System.currentTimeMillis())
        val array = JSONArray()
        entries.forEach { entry ->
            val obj = JSONObject()
            obj.put("comment", entry.title)
            obj.put("key", JSONArray(entry.keys))
            obj.put("secondary_keys", JSONArray(entry.secondaryKeys))
            obj.put("content", entry.content)
            obj.put("constant", entry.constant)
            obj.put("order", entry.order)
            obj.put("scan_depth", entry.scanDepth)
            obj.put("placement", entry.placement)
            array.put(obj)
        }
        root.put("entries", array)
        return root.toString(2)
    }

    fun parseLorebook(raw: String): Result<List<LorebookEntryDraft>> = runCatching {
        val root = parseRoot(raw)
        val entries = when (root) {
            is JSONArray -> parseEntries(root)
            is JSONObject -> {
                val nested = listOf("entries", "lorebook", "lore_book", "lore", "book", "items")
                    .firstNotNullOfOrNull { key -> root.opt(key)?.takeIf { it != JSONObject.NULL } }
                if (nested != null) parseEntries(nested) else parseEntries(root)
            }
            else -> throw IllegalArgumentException("Ожидался JSON-массив или JSON-объект с записями Lorebook.")
        }
        if (entries.isEmpty()) {
            throw IllegalArgumentException("В JSON не найдено ни одной записи Lorebook.")
        }
        entries
    }

    private fun unwrapCharacter(root: JSONObject): JSONObject {
        listOf("character", "data", "char").forEach { key ->
            val nested = root.optJSONObject(key)
            if (nested != null && (nested.has("name") || nested.has("description") || nested.has("greeting"))) {
                return nested
            }
        }
        return root
    }

    private fun parseRoot(raw: String): Any {
        val text = raw.trim().removePrefix("\uFEFF").trim()
        if (text.isEmpty()) throw IllegalArgumentException("Файл пустой.")
        val cleaned = stripCodeFence(text)
        try {
            return if (cleaned.startsWith("[")) JSONArray(cleaned) else JSONObject(cleaned)
        } catch (_: JSONException) {
            val startObject = cleaned.indexOf('{')
            val startArray = cleaned.indexOf('[')
            val start = listOf(startObject, startArray).filter { it >= 0 }.minOrNull()
                ?: throw IllegalArgumentException("Файл не похож на JSON.")
            val end = maxOf(cleaned.lastIndexOf('}'), cleaned.lastIndexOf(']'))
            if (end <= start) throw IllegalArgumentException("Файл не похож на JSON.")
            val sliced = cleaned.substring(start, end + 1)
            return try {
                if (sliced.startsWith("[")) JSONArray(sliced) else JSONObject(sliced)
            } catch (_: JSONException) {
                throw IllegalArgumentException("Не удалось разобрать JSON. Проверьте файл.")
            }
        }
    }

    private fun stripCodeFence(text: String): String {
        if (!text.startsWith("```")) return text
        val lines = text.lines().toMutableList()
        if (lines.isNotEmpty() && lines.first().startsWith("```")) lines.removeAt(0)
        if (lines.isNotEmpty() && lines.last().trim().startsWith("```")) lines.removeAt(lines.lastIndex)
        return lines.joinToString("\n").trim()
    }

    private fun parseEntries(node: Any): List<LorebookEntryDraft> {
        val drafts = ArrayList<LorebookEntryDraft>()
        when (node) {
            is JSONArray -> {
                for (index in 0 until node.length()) {
                    val item = node.opt(index)
                    if (item is JSONObject) {
                        entryFromObject(item, fallbackTitle = "Запись ${index + 1}")?.let { drafts.add(it) }
                    }
                }
            }
            is JSONObject -> {
                val nested = listOf("entries", "items", "list")
                    .firstNotNullOfOrNull { key -> node.optJSONArray(key) }
                if (nested != null) {
                    return parseEntries(nested)
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val value = node.opt(key)
                    if (value is JSONObject) {
                        val draft = entryFromObject(value, fallbackTitle = key)
                        if (draft != null) drafts.add(draft)
                    }
                }
            }
            else -> Unit
        }
        return drafts
    }

    private fun entryFromObject(obj: JSONObject, fallbackTitle: String): LorebookEntryDraft? {
        val content = firstString(obj, listOf("content", "text", "value", "entry", "description", "body")).trim()
        val keys = parseKeys(obj, listOf("key", "keys", "keywords", "triggers", "trigger"))
        if (content.isEmpty()) return null
        if (obj.has("enabled") && !obj.optBoolean("enabled", true)) return null
        val title = firstString(obj, listOf("comment", "title", "name")).trim().ifEmpty { fallbackTitle }
        val secondaryKeys = parseKeys(obj, listOf("secondary_keys", "secondaryKeys"))
        val extensions = obj.optJSONObject("extensions")
        val placementValue = obj.opt("placement") as? String
        val positionValue = obj.opt("position").takeIf { it is Number }?.toString()
            ?: extensions?.opt("position")?.takeIf { it is Number }?.toString()
        val placement = when {
            placementValue == PLACEMENT_TAIL -> PLACEMENT_TAIL
            positionValue != null && positionValue.toIntOrNull()?.let { it == 4 || it == 5 } == true -> PLACEMENT_TAIL
            else -> PLACEMENT_SYSTEM
        }
        val order = obj.optInt("order", obj.optInt("insertion_order", DEFAULT_LOREBOOK_ORDER))
            .coerceIn(MIN_LOREBOOK_ORDER, MAX_LOREBOOK_ORDER)
        val scanDepth = obj.optInt("scan_depth", extensions?.optInt("scan_depth", DEFAULT_LOREBOOK_SCAN_DEPTH) ?: DEFAULT_LOREBOOK_SCAN_DEPTH)
            .coerceIn(1, MAX_LOREBOOK_SCAN_DEPTH)
        return LorebookEntryDraft(
            title = title,
            keys = keys,
            content = content,
            constant = obj.optBoolean("constant", false),
            secondaryKeys = secondaryKeys,
            order = order,
            scanDepth = scanDepth,
            placement = placement,
        )
    }

    private fun parseKeys(obj: JSONObject, fields: List<String>): List<String> {
        val result = ArrayList<String>()
        fields.forEach { field ->
            val value = obj.opt(field) ?: return@forEach
            when (value) {
                is JSONArray -> {
                    for (index in 0 until value.length()) {
                        val item = value.optString(index).trim()
                        if (item.isNotEmpty()) result.add(item)
                    }
                }
                is String -> {
                    value.split(',', '\n', ';').forEach { part ->
                        val item = part.trim()
                        if (item.isNotEmpty()) result.add(item)
                    }
                }
            }
        }
        return result.distinctBy { it.lowercase() }
    }

    private fun parseStringArray(array: JSONArray): List<String> {
        val result = ArrayList<String>()
        for (i in 0 until array.length()) {
            val item = array.optString(i).trim()
            if (item.isNotEmpty()) result.add(item)
        }
        return result
    }

    private fun firstString(obj: JSONObject, fields: List<String>): String {
        fields.forEach { field ->
            val value = obj.opt(field)
            if (value is String && value.isNotBlank()) return value
        }
        return ""
    }

    private fun normalizeAuthor(raw: String): String {
        val cleaned = raw.trim().trimStart('@').filterNot { it.isWhitespace() }
        return if (cleaned.isEmpty()) BUILT_IN_AUTHOR else "@" + cleaned.take(24)
    }

    private fun normalizeEmoji(raw: String): String {
        val first = raw.trim().trimStart('@')
        if (first.isEmpty()) return "✨"
        // Если в поле avatar лежит ссылка или имя файла, заменяем на нейтральный значок.
        if (first.startsWith("http", ignoreCase = true) || first.contains('/') || first.length > 8) {
            return "✨"
        }
        return first
    }
}
