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

        ImportedCharacter(
            name = name,
            slogan = slogan,
            description = description,
            greeting = greeting,
            avatar = avatar,
            author = author,
            lorebook = lorebook,
        )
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
        val keys = parseKeys(obj)
        if (content.isEmpty() && keys.isEmpty()) return null
        val title = firstString(obj, listOf("comment", "title", "name")).trim().ifEmpty { fallbackTitle }
        if (content.isEmpty()) return null
        return LorebookEntryDraft(title = title, keys = keys, content = content)
    }

    private fun parseKeys(obj: JSONObject): List<String> {
        val result = ArrayList<String>()
        listOf("key", "keys", "keywords", "triggers", "trigger").forEach { field ->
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
