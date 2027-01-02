package com.vlife.app.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File

/** Сообщение в резервной копии истории. */
data class BackupMessage(
    val role: String,
    val content: String,
    val createdAt: Long,
    val pinned: Boolean,
    /** Ссылка (путь) к файлу изображения на устройстве. Сам файл в копию не входит. */
    val imagePath: String = "",
    /** Имя говорящего в групповом чате (нужно, если карточки уже нет). */
    val speakerName: String = "",
)

/** Персонаж со всей перепиской и Lorebook в резервной копии истории. */
data class BackupCharacter(
    val name: String,
    val slogan: String,
    val description: String,
    val greeting: String,
    val avatar: String,
    val author: String,
    val memory: String,
    val memoryCovered: Int,
    val scene: String,
    val lorebook: List<LorebookEntryDraft>,
    val messages: List<BackupMessage>,
    val examples: String = "",
    val postHistory: String = "",
    val userName: String = "",
    val userPersona: String = "",
    val altGreetings: List<String> = emptyList(),
    /** Сколько сообщений уже учтено при автосборе фактов. */
    val factsCovered: Int = 0,
    /** Гость сцены: имя, другие имена и описание. */
    val guestName: String = "",
    val guestAliases: List<String> = emptyList(),
    val guestDescription: String = "",
    /** Режим группового чата: по очереди или по имени. */
    val groupMode: String = GROUP_MODE_ORDER,
    /**
     * Имена участников группового чата (кроме основного персонажа).
     * null — в старой копии поля нет; тогда текущих участников не меняем.
     */
    val participants: List<String>? = null,
    /** Лимит ответов за ход (0 — все). */
    val groupRoundLimit: Int = 0,
    /** Личные заметки участников: имя карточки → текст заметки. */
    val participantNotes: Map<String, String> = emptyMap(),
    /** Имена участников, которые стоят на паузе вне очереди. */
    val participantsPaused: List<String> = emptyList(),
)

data class ImportSummary(
    val added: Int,
    val updated: Int,
)

/**
 * Сохраняет и загружает историю всех чатов в файл
 * /storage/emulated/0/Download/vLife/vlife-history.json.
 * Формат — читаемый JSON: персонажи, их сообщения, память и Lorebook.
 * Изображения не копируются в файл: для сообщений сохраняется только
 * ссылка (путь) на файл изображения на устройстве. Аватары-фото в файл не входят.
 */
object HistoryBackup {

    const val FORMAT = "vlife-history"
    const val VERSION = 1
    const val FILE_NAME = "vlife-history.json"

    fun backupDir(): File =
        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "vLife")

    fun backupFile(): File = File(backupDir(), FILE_NAME)

    /** Есть ли у приложения доступ к папке загрузок. */
    fun hasAccess(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED
        }

    /** Сохраняет всю историю в Download/vLife/vlife-history.json. */
    fun save(context: Context, db: AppDatabase): Result<File> = runCatching {
        if (!hasAccess(context)) {
            throw IllegalStateException("Нет доступа к папке Download. Разрешите доступ к памяти.")
        }
        val dir = backupDir()
        if (!dir.exists() && !dir.mkdirs()) {
            throw IllegalStateException("Не удалось создать папку ${dir.absolutePath}.")
        }
        val root = buildJson(db)
        val file = backupFile()
        val temp = File(dir, "$FILE_NAME.tmp")
        temp.writeText(root.toString(2), Charsets.UTF_8)
        // Никаких данных сверх JSON: размер файла зависит только от длины текста.
        if (file.exists() && !file.delete()) {
            temp.delete()
            throw IllegalStateException("Не удалось перезаписать файл истории.")
        }
        if (!temp.renameTo(file)) {
            temp.copyTo(file, overwrite = true)
            temp.delete()
        }
        file
    }

    /** Читает Download/vLife/vlife-history.json и добавляет историю в базу. */
    fun load(context: Context, db: AppDatabase): Result<ImportSummary> = runCatching {
        if (!hasAccess(context)) {
            throw IllegalStateException("Нет доступа к папке Download. Разрешите доступ к памяти.")
        }
        val file = backupFile()
        if (!file.exists()) {
            throw IllegalStateException(
                "Файл истории не найден: ${file.absolutePath}. Сначала сохраните историю.",
            )
        }
        val characters = parse(file.readText(Charsets.UTF_8))
        if (characters.isEmpty()) {
            throw IllegalStateException("В файле истории нет персонажей.")
        }
        var added = 0
        var updated = 0
        val imported = ArrayList<BackupCharacter>()
        characters.forEach { character ->
            when (db.importCharacterBackup(character)) {
                0 -> {
                    added++
                    imported.add(character)
                }
                1 -> {
                    updated++
                    imported.add(character)
                }
            }
        }
        // Участников связываем вторым проходом: карточка участника может
        // идти в файле после чата, к которому её добавляли.
        imported.forEach { character ->
            val chatId = db.findCharacterId(character.name, character.author) ?: return@forEach
            db.updateGroupRoundLimit(chatId, character.groupRoundLimit)
            val names = character.participants ?: return@forEach
            db.replaceParticipantsByName(chatId, names)
            db.getParticipants(chatId).forEach { row ->
                val participantName = db.getCharacter(row.characterId)?.name
                if (participantName != null) {
                    val note = character.participantNotes[participantName]
                    if (!note.isNullOrBlank()) db.updateParticipantNote(chatId, row.characterId, note)
                    if (participantName in character.participantsPaused) {
                        db.setParticipantInQueue(chatId, row.characterId, false)
                    }
                }
            }
        }
        if (added == 0 && updated == 0) {
            throw IllegalStateException("Не удалось загрузить историю из файла.")
        }
        ImportSummary(added = added, updated = updated)
    }

    private fun buildJson(db: AppDatabase): JSONObject {
        val root = JSONObject()
        root.put("format", FORMAT)
        root.put("version", VERSION)
        root.put("exportedAt", System.currentTimeMillis())
        val charactersArray = JSONArray()
        db.getCharacters().forEach { character ->
            val characterObj = JSONObject()
            characterObj.put("name", character.name)
            characterObj.put("slogan", character.slogan)
            characterObj.put("description", character.description)
            characterObj.put("greeting", character.greeting)
            characterObj.put("avatar", if (AvatarStore.isLocalPath(character.avatar)) "✨" else character.avatar)
            characterObj.put("author", character.author)
            characterObj.put("memory", character.memory)
            characterObj.put("memoryCovered", character.memoryCovered)
            characterObj.put("factsCovered", character.factsCovered)
            characterObj.put("scene", character.scene)
            characterObj.put("examples", character.examples)
            characterObj.put("postHistory", character.postHistory)
            characterObj.put("userName", character.userName)
            characterObj.put("userPersona", character.userPersona)
            characterObj.put("altGreetings", JSONArray(character.altGreetings))
            characterObj.put("guestName", character.guestName)
            characterObj.put("guestAliases", JSONArray(character.guestAliases))
            characterObj.put("guestDescription", character.guestDescription)
            characterObj.put("groupMode", character.groupMode)
            characterObj.put("groupRoundLimit", character.groupRoundLimit)
            val participantRows = db.getParticipants(character.id)
            val participantCards = participantRows.mapNotNull { row ->
                db.getCharacter(row.characterId)?.let { card -> row to card }
            }
            characterObj.put("participants", JSONArray(participantCards.map { it.second.name }))
            val notesObj = JSONObject()
            participantCards.forEach { (row, card) ->
                if (row.note.isNotBlank()) notesObj.put(card.name, row.note)
            }
            characterObj.put("participantNotes", notesObj)
            characterObj.put(
                "participantsPaused",
                JSONArray(participantCards.filter { !it.first.inQueue }.map { it.second.name }),
            )

            val lorebookArray = JSONArray()
            db.getLorebook(character.id).forEach { entry ->
                val entryObj = JSONObject()
                entryObj.put("title", entry.title)
                entryObj.put("keys", JSONArray(entry.keys))
                entryObj.put("content", entry.content)
                entryObj.put("constant", entry.constant)
                entryObj.put("secondaryKeys", JSONArray(entry.secondaryKeys))
                entryObj.put("order", entry.order)
                entryObj.put("scanDepth", entry.scanDepth)
                entryObj.put("placement", entry.placement)
                lorebookArray.put(entryObj)
            }
            characterObj.put("lorebook", lorebookArray)

            val messagesArray = JSONArray()
            db.getMessages(character.id).forEach { message ->
                val messageObj = JSONObject()
                messageObj.put("role", message.role)
                messageObj.put("content", message.content)
                messageObj.put("createdAt", message.createdAt)
                messageObj.put("pinned", message.pinned)
                messageObj.put("imagePath", message.imagePath)
                val speakerName = message.speakerName.trim().ifBlank {
                    if (message.speakerId != 0L && message.speakerId != character.id) {
                        db.getCharacter(message.speakerId)?.name.orEmpty()
                    } else {
                        ""
                    }
                }
                messageObj.put("speakerName", speakerName)
                messagesArray.put(messageObj)
            }
            characterObj.put("messages", messagesArray)
            charactersArray.put(characterObj)
        }
        root.put("characters", charactersArray)
        return root
    }

    private fun parse(raw: String): List<BackupCharacter> {
        val text = raw.trim().removePrefix("\uFEFF")
        if (text.isEmpty()) throw IllegalStateException("Файл истории пустой.")
        val root = try {
            if (text.startsWith("[")) JSONArray(text) else JSONObject(text)
        } catch (_: JSONException) {
            throw IllegalStateException("Не удалось разобрать файл истории. Проверьте, что это JSON.")
        }
        val charactersArray: JSONArray = when (root) {
            is JSONArray -> root
            is JSONObject -> {
                val format = root.optString("format")
                if (format.isNotEmpty() && format != FORMAT) {
                    throw IllegalStateException("Этот файл не похож на историю vLife.")
                }
                root.optJSONArray("characters")
                    ?: throw IllegalStateException("В файле истории нет списка персонажей.")
            }
            else -> throw IllegalStateException("Файл истории повреждён.")
        }
        val result = ArrayList<BackupCharacter>()
        for (index in 0 until charactersArray.length()) {
            val obj = charactersArray.optJSONObject(index) ?: continue
            val name = obj.optString("name").trim()
            if (name.isEmpty()) continue
            val lorebook = ArrayList<LorebookEntryDraft>()
            obj.optJSONArray("lorebook")?.let { array ->
                for (i in 0 until array.length()) {
                    val entry = array.optJSONObject(i) ?: continue
                    val content = entry.optString("content").trim()
                    if (content.isEmpty()) continue
                    val keys = ArrayList<String>()
                    entry.optJSONArray("keys")?.let { keysArray ->
                        for (k in 0 until keysArray.length()) {
                            val key = keysArray.optString(k).trim()
                            if (key.isNotEmpty()) keys.add(key)
                        }
                    }
                    val secondaryKeys = ArrayList<String>()
                    entry.optJSONArray("secondaryKeys")?.let { keysArray ->
                        for (k in 0 until keysArray.length()) {
                            val key = keysArray.optString(k).trim()
                            if (key.isNotEmpty()) secondaryKeys.add(key)
                        }
                    }
                    lorebook.add(
                        LorebookEntryDraft(
                            title = entry.optString("title").trim().ifEmpty { "Запись ${i + 1}" },
                            keys = keys,
                            content = content,
                            constant = entry.optBoolean("constant", false),
                            secondaryKeys = secondaryKeys,
                            order = entry.optInt("order", DEFAULT_LOREBOOK_ORDER)
                                .coerceIn(MIN_LOREBOOK_ORDER, MAX_LOREBOOK_ORDER),
                            scanDepth = entry.optInt("scanDepth", DEFAULT_LOREBOOK_SCAN_DEPTH)
                                .coerceIn(1, MAX_LOREBOOK_SCAN_DEPTH),
                            placement = entry.optString("placement").takeIf { it == PLACEMENT_TAIL }
                                ?: PLACEMENT_SYSTEM,
                        ),
                    )
                }
            }
            val messages = ArrayList<BackupMessage>()
            obj.optJSONArray("messages")?.let { array ->
                for (i in 0 until array.length()) {
                    val message = array.optJSONObject(i) ?: continue
                    messages.add(
                        BackupMessage(
                            role = message.optString("role"),
                            content = message.optString("content"),
                            createdAt = message.optLong("createdAt", 0L)
                                .takeIf { it > 0L } ?: System.currentTimeMillis(),
                            pinned = message.optBoolean("pinned", false),
                            imagePath = message.optString("imagePath"),
                            speakerName = message.optString("speakerName"),
                        ),
                    )
                }
            }
            result.add(
                BackupCharacter(
                    name = name,
                    slogan = obj.optString("slogan"),
                    description = obj.optString("description"),
                    greeting = obj.optString("greeting"),
                    avatar = obj.optString("avatar").ifBlank { "✨" },
                    author = obj.optString("author").ifBlank { BUILT_IN_AUTHOR },
                    memory = obj.optString("memory"),
                    memoryCovered = obj.optInt("memoryCovered", 0),
                    scene = obj.optString("scene"),
                    lorebook = lorebook,
                    messages = messages,
                    examples = obj.optString("examples"),
                    postHistory = obj.optString("postHistory"),
                    userName = obj.optString("userName"),
                    userPersona = obj.optString("userPersona"),
                    altGreetings = parseStringArray(obj.optJSONArray("altGreetings")),
                    factsCovered = obj.optInt("factsCovered", 0),
                    guestName = obj.optString("guestName"),
                    guestAliases = parseStringArray(obj.optJSONArray("guestAliases")),
                    guestDescription = obj.optString("guestDescription"),
                    groupMode = obj.optString("groupMode").takeIf { it == GROUP_MODE_ADDRESSED }
                        ?: GROUP_MODE_ORDER,
                    participants = if (obj.has("participants")) {
                        parseStringArray(obj.optJSONArray("participants"))
                    } else {
                        null
                    },
                    groupRoundLimit = obj.optInt("groupRoundLimit", 0).coerceIn(0, 12),
                    participantNotes = parseParticipantNotes(obj.optJSONObject("participantNotes")),
                    participantsPaused = parseStringArray(obj.optJSONArray("participantsPaused")),
                ),
            )
        }
        return result
    }

    private fun parseStringArray(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        val result = ArrayList<String>()
        for (i in 0 until array.length()) {
            val item = array.optString(i).trim()
            if (item.isNotEmpty()) result.add(item)
        }
        return result
    }

    private fun parseParticipantNotes(obj: JSONObject?): Map<String, String> {
        if (obj == null) return emptyMap()
        val result = LinkedHashMap<String, String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val name = keys.next().trim()
            val note = obj.optString(name).trim()
            if (name.isNotEmpty() && note.isNotEmpty()) result[name] = note
        }
        return result
    }
}
