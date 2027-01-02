package com.vlife.app.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray

/**
 * Локальное хранилище персонажей, истории диалогов и записей Lorebook.
 * Всё хранится в SQLite на устройстве и переживает перезапуск приложения.
 */
class AppDatabase(context: Context) : SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE characters (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                slogan TEXT NOT NULL DEFAULT '',
                description TEXT NOT NULL,
                greeting TEXT NOT NULL,
                avatar TEXT NOT NULL,
                author TEXT NOT NULL DEFAULT '',
                is_builtin INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                memory TEXT NOT NULL DEFAULT '',
                memory_covered INTEGER NOT NULL DEFAULT 0,
                facts_covered INTEGER NOT NULL DEFAULT 0,
                scene TEXT NOT NULL DEFAULT '',
                examples TEXT NOT NULL DEFAULT '',
                post_history TEXT NOT NULL DEFAULT '',
                user_name TEXT NOT NULL DEFAULT '',
                user_persona TEXT NOT NULL DEFAULT '',
                alt_greetings TEXT NOT NULL DEFAULT '[]',
                guest_name TEXT NOT NULL DEFAULT '',
                guest_aliases TEXT NOT NULL DEFAULT '[]',
                guest_description TEXT NOT NULL DEFAULT '',
                group_mode TEXT NOT NULL DEFAULT 'order',
                group_round_limit INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE messages (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                character_id INTEGER NOT NULL,
                role TEXT NOT NULL,
                content TEXT NOT NULL,
                image_path TEXT NOT NULL DEFAULT '',
                image_file_id TEXT NOT NULL DEFAULT '',
                pinned INTEGER NOT NULL DEFAULT 0,
                feedback INTEGER NOT NULL DEFAULT 0,
                speaker_id INTEGER NOT NULL DEFAULT 0,
                speaker_name TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL,
                FOREIGN KEY(character_id) REFERENCES characters(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_messages_character ON messages(character_id, id)")
        createLorebookTable(db)
        createVariantsTable(db)
        createParticipantsTable(db)
    }

    /** Таблица участников группового чата: ссылки на карточки персонажей по порядку. */
    private fun createParticipantsTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS chat_participants (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                chat_id INTEGER NOT NULL,
                character_id INTEGER NOT NULL,
                position INTEGER NOT NULL DEFAULT 0,
                note TEXT NOT NULL DEFAULT '',
                in_queue INTEGER NOT NULL DEFAULT 1,
                created_at INTEGER NOT NULL,
                UNIQUE(chat_id, character_id),
                FOREIGN KEY(chat_id) REFERENCES characters(id) ON DELETE CASCADE,
                FOREIGN KEY(character_id) REFERENCES characters(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_participants_chat ON chat_participants(chat_id, position)")
    }

    /** Таблица вариантов ответа персонажа при перегенерации. */
    private fun createVariantsTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS message_variants (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                character_id INTEGER NOT NULL,
                group_id INTEGER NOT NULL,
                content TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_variants_group ON message_variants(character_id, group_id)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE characters ADD COLUMN slogan TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE characters ADD COLUMN author TEXT NOT NULL DEFAULT ''")
            createLorebookTable(db)
            db.execSQL("UPDATE characters SET author = ? WHERE author = ''", arrayOf(BUILT_IN_AUTHOR))
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE characters ADD COLUMN memory TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE characters ADD COLUMN memory_covered INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE messages ADD COLUMN image_path TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE messages ADD COLUMN image_file_id TEXT NOT NULL DEFAULT ''")
            // Готовые карточки (Алиса, Капитан Звёздный, Кот Барсик) больше не нужны:
            // вместо них персонажей создаёт кнопка «Случайный персонаж».
            db.delete("lorebook_entries", "character_id IN (SELECT id FROM characters WHERE is_builtin = 1)", null)
            db.delete("messages", "character_id IN (SELECT id FROM characters WHERE is_builtin = 1)", null)
            db.delete("characters", "is_builtin = 1", null)
        }
        if (oldVersion < 5) {
            ensureMessageImageColumns(db)
        }
        if (oldVersion < 6) {
            ensureMessagePinnedColumn(db)
        }
        if (oldVersion < 7) {
            ensureMessageFeedbackColumn(db)
        }
        if (oldVersion < 8) {
            createVariantsTable(db)
        }
        if (oldVersion < 9) {
            ensureCharacterSceneColumn(db)
        }
        if (oldVersion < 10) {
            addColumnIfMissing(db, "characters", "examples", "TEXT NOT NULL DEFAULT ''")
            addColumnIfMissing(db, "characters", "post_history", "TEXT NOT NULL DEFAULT ''")
            addColumnIfMissing(db, "characters", "user_name", "TEXT NOT NULL DEFAULT ''")
            addColumnIfMissing(db, "characters", "user_persona", "TEXT NOT NULL DEFAULT ''")
            addColumnIfMissing(db, "characters", "alt_greetings", "TEXT NOT NULL DEFAULT '[]'")
            addColumnIfMissing(db, "lorebook_entries", "constant", "INTEGER NOT NULL DEFAULT 0")
            addColumnIfMissing(db, "lorebook_entries", "secondary_keys", "TEXT NOT NULL DEFAULT '[]'")
            addColumnIfMissing(db, "lorebook_entries", "order_index", "INTEGER NOT NULL DEFAULT $DEFAULT_LOREBOOK_ORDER")
            addColumnIfMissing(db, "lorebook_entries", "scan_depth", "INTEGER NOT NULL DEFAULT $DEFAULT_LOREBOOK_SCAN_DEPTH")
            addColumnIfMissing(db, "lorebook_entries", "placement", "TEXT NOT NULL DEFAULT '$PLACEMENT_SYSTEM'")
        }
        if (oldVersion < 11) {
            addColumnIfMissing(db, "characters", "facts_covered", "INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 12) {
            addColumnIfMissing(db, "characters", "guest_name", "TEXT NOT NULL DEFAULT ''")
            addColumnIfMissing(db, "characters", "guest_aliases", "TEXT NOT NULL DEFAULT '[]'")
            addColumnIfMissing(db, "characters", "guest_description", "TEXT NOT NULL DEFAULT ''")
        }
        if (oldVersion < 13) {
            addColumnIfMissing(db, "characters", "group_mode", "TEXT NOT NULL DEFAULT 'order'")
            createParticipantsTable(db)
        }
        if (oldVersion < 14) {
            addColumnIfMissing(db, "characters", "group_round_limit", "INTEGER NOT NULL DEFAULT 0")
            addColumnIfMissing(db, "messages", "speaker_id", "INTEGER NOT NULL DEFAULT 0")
            addColumnIfMissing(db, "messages", "speaker_name", "TEXT NOT NULL DEFAULT ''")
            addColumnIfMissing(db, "chat_participants", "note", "TEXT NOT NULL DEFAULT ''")
            addColumnIfMissing(db, "chat_participants", "in_queue", "INTEGER NOT NULL DEFAULT 1")
        }
    }

    /** Добавляет колонку в таблицу, только если её ещё нет. */
    private fun addColumnIfMissing(db: SQLiteDatabase, table: String, column: String, definition: String) {
        val existing = HashSet<String>()
        db.rawQuery("PRAGMA table_info($table)", null).use { cursor ->
            val nameIndex = cursor.getColumnIndex("name")
            while (cursor.moveToNext()) {
                if (nameIndex >= 0) existing.add(cursor.getString(nameIndex))
            }
        }
        if (column !in existing) {
            db.execSQL("ALTER TABLE $table ADD COLUMN $column $definition")
        }
    }

    /** Добавляет колонку начальной сцены чата в characters, если её ещё нет. */
    private fun ensureCharacterSceneColumn(db: SQLiteDatabase) {
        val existing = HashSet<String>()
        db.rawQuery("PRAGMA table_info(characters)", null).use { cursor ->
            val nameIndex = cursor.getColumnIndex("name")
            while (cursor.moveToNext()) {
                if (nameIndex >= 0) existing.add(cursor.getString(nameIndex))
            }
        }
        if ("scene" !in existing) {
            db.execSQL("ALTER TABLE characters ADD COLUMN scene TEXT NOT NULL DEFAULT ''")
        }
    }

    /** Добавляет колонку с оценкой ответа в messages, если её ещё нет. */
    private fun ensureMessageFeedbackColumn(db: SQLiteDatabase) {
        val existing = HashSet<String>()
        db.rawQuery("PRAGMA table_info(messages)", null).use { cursor ->
            val nameIndex = cursor.getColumnIndex("name")
            while (cursor.moveToNext()) {
                if (nameIndex >= 0) existing.add(cursor.getString(nameIndex))
            }
        }
        if ("feedback" !in existing) {
            db.execSQL("ALTER TABLE messages ADD COLUMN feedback INTEGER NOT NULL DEFAULT 0")
        }
    }

    /** Добавляет колонку «закреплено» в messages, если её ещё нет. */
    private fun ensureMessagePinnedColumn(db: SQLiteDatabase) {
        val existing = HashSet<String>()
        db.rawQuery("PRAGMA table_info(messages)", null).use { cursor ->
            val nameIndex = cursor.getColumnIndex("name")
            while (cursor.moveToNext()) {
                if (nameIndex >= 0) existing.add(cursor.getString(nameIndex))
            }
        }
        if ("pinned" !in existing) {
            db.execSQL("ALTER TABLE messages ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0")
        }
    }

    /** Добавляет колонки изображений в messages, если их ещё нет. */
    private fun ensureMessageImageColumns(db: SQLiteDatabase) {
        val existing = HashSet<String>()
        db.rawQuery("PRAGMA table_info(messages)", null).use { cursor ->
            val nameIndex = cursor.getColumnIndex("name")
            while (cursor.moveToNext()) {
                if (nameIndex >= 0) existing.add(cursor.getString(nameIndex))
            }
        }
        if ("image_path" !in existing) {
            db.execSQL("ALTER TABLE messages ADD COLUMN image_path TEXT NOT NULL DEFAULT ''")
        }
        if ("image_file_id" !in existing) {
            db.execSQL("ALTER TABLE messages ADD COLUMN image_file_id TEXT NOT NULL DEFAULT ''")
        }
    }

    private fun createLorebookTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS lorebook_entries (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                character_id INTEGER NOT NULL,
                title TEXT NOT NULL,
                keys TEXT NOT NULL,
                content TEXT NOT NULL,
                constant INTEGER NOT NULL DEFAULT 0,
                secondary_keys TEXT NOT NULL DEFAULT '[]',
                order_index INTEGER NOT NULL DEFAULT $DEFAULT_LOREBOOK_ORDER,
                scan_depth INTEGER NOT NULL DEFAULT $DEFAULT_LOREBOOK_SCAN_DEPTH,
                placement TEXT NOT NULL DEFAULT '$PLACEMENT_SYSTEM',
                created_at INTEGER NOT NULL,
                FOREIGN KEY(character_id) REFERENCES characters(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_lorebook_character ON lorebook_entries(character_id, id)")
    }

    fun getCharacters(): List<Character> {
        val result = ArrayList<Character>()
        readableDatabase.query(
            "characters",
            CHARACTER_COLUMNS,
            null,
            null,
            null,
            null,
            "id ASC",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(cursor.toCharacter())
            }
        }
        return result
    }

    fun getCharacter(id: Long): Character? {
        readableDatabase.query(
            "characters",
            CHARACTER_COLUMNS,
            "id = ?",
            arrayOf(id.toString()),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.toCharacter() else null
        }
    }

    fun getMessages(characterId: Long): List<ChatMessage> {
        val result = ArrayList<ChatMessage>()
        readableDatabase.query(
            "messages",
            MESSAGE_COLUMNS,
            "character_id = ?",
            arrayOf(characterId.toString()),
            null,
            null,
            "id ASC",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(cursor.toMessage())
            }
        }
        return result
    }

    fun insertMessage(
        characterId: Long,
        role: String,
        content: String,
        imagePath: String = "",
        speakerId: Long = 0L,
        speakerName: String = "",
    ): Long {
        val values = ContentValues().apply {
            put("character_id", characterId)
            put("role", role)
            put("content", content)
            put("image_path", imagePath)
            put("speaker_id", speakerId)
            put("speaker_name", speakerName)
            put("created_at", System.currentTimeMillis())
        }
        return writableDatabase.insertOrThrow("messages", null, values)
    }

    /** Сохраняет идентификатор изображения в хранилище Гигачат. */
    fun updateMessageImageFileId(messageId: Long, fileId: String): Boolean {
        val values = ContentValues().apply { put("image_file_id", fileId) }
        return writableDatabase.update("messages", values, "id = ?", arrayOf(messageId.toString())) > 0
    }

    /** Сохраняет вариант ответа для группы (если такого текста ещё нет). */
    fun addVariant(characterId: Long, groupId: Long, content: String) {
        val text = content.trim()
        if (text.isEmpty()) return
        val db = writableDatabase
        val exists = db.rawQuery(
            "SELECT 1 FROM message_variants WHERE character_id = ? AND group_id = ? AND content = ? LIMIT 1",
            arrayOf(characterId.toString(), groupId.toString(), text),
        ).use { it.moveToFirst() }
        if (exists) return
        val values = ContentValues().apply {
            put("character_id", characterId)
            put("group_id", groupId)
            put("content", text)
            put("created_at", System.currentTimeMillis())
        }
        db.insert("message_variants", null, values)
    }

    /** Возвращает сохранённые варианты ответа в порядке создания. */
    fun getVariants(characterId: Long, groupId: Long): List<String> {
        val result = ArrayList<String>()
        readableDatabase.query(
            "message_variants",
            arrayOf("content"),
            "character_id = ? AND group_id = ?",
            arrayOf(characterId.toString(), groupId.toString()),
            null,
            null,
            "id ASC",
        ).use { cursor ->
            while (cursor.moveToNext()) result.add(cursor.getString(0))
        }
        return result
    }

    private fun clearVariants(db: SQLiteDatabase, characterId: Long) {
        db.delete("message_variants", "character_id = ?", arrayOf(characterId.toString()))
    }

    /** Возвращает все пути к изображениям в базе (для чистки лишних файлов). */
    fun getAllImagePaths(): List<String> {
        val paths = ArrayList<String>()
        readableDatabase.query(
            "messages",
            arrayOf("image_path"),
            "image_path != ''",
            null,
            null,
            null,
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val path = cursor.getString(0)
                if (!path.isNullOrBlank()) paths.add(path)
            }
        }
        return paths
    }

    /** Восстанавливает удалённое сообщение с прежним идентификатором (отмена удаления). */
    fun restoreMessage(message: ChatMessage): Long {
        val values = ContentValues().apply {
            put("id", message.id)
            put("character_id", message.characterId)
            put("role", message.role)
            put("content", message.content)
            put("image_path", message.imagePath)
            put("image_file_id", message.imageFileId)
            put("pinned", if (message.pinned) 1 else 0)
            put("feedback", message.feedback)
            put("speaker_id", message.speakerId)
            put("speaker_name", message.speakerName)
            put("created_at", message.createdAt)
        }
        return writableDatabase.insertWithOnConflict(
            "messages",
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    /** Сохраняет оценку ответа: 1 — нравится, -1 — не нравится, 0 — без оценки. */
    fun updateMessageFeedback(messageId: Long, feedback: Int): Boolean {
        val values = ContentValues().apply { put("feedback", feedback.coerceIn(-1, 1)) }
        return writableDatabase.update("messages", values, "id = ?", arrayOf(messageId.toString())) > 0
    }

    fun getMessage(id: Long): ChatMessage? {
        readableDatabase.query(
            "messages",
            MESSAGE_COLUMNS,
            "id = ?",
            arrayOf(id.toString()),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.toMessage() else null
        }
    }

    fun deleteMessage(id: Long): Boolean =
        writableDatabase.delete("messages", "id = ?", arrayOf(id.toString())) > 0

    fun updateMessageContent(id: Long, content: String): Boolean {
        val values = ContentValues().apply { put("content", content) }
        return writableDatabase.update("messages", values, "id = ?", arrayOf(id.toString())) > 0
    }

    fun setMessagePinned(id: Long, pinned: Boolean): Boolean {
        val values = ContentValues().apply { put("pinned", if (pinned) 1 else 0) }
        return writableDatabase.update("messages", values, "id = ?", arrayOf(id.toString())) > 0
    }

    /** Удаляет все сообщения персонажа после указанного (перемотка назад). */
    fun deleteMessagesAfter(characterId: Long, messageId: Long): Int {
        val db = writableDatabase
        val args = arrayOf(characterId.toString(), messageId.toString())
        val paths = collectImagePaths(db, "character_id = ? AND id > ?", args)
        val deleted = db.delete("messages", "character_id = ? AND id > ?", args)
        deleteImageFiles(paths)
        clearVariants(db, characterId)
        return deleted
    }

    /**
     * Начинает новый чат с выбранного сообщения: удаляет все более ранние
     * сообщения и сбрасывает память диалога.
     */
    fun startNewChatFrom(characterId: Long, messageId: Long): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val exists = db.query(
                "messages",
                arrayOf("id"),
                "id = ? AND character_id = ?",
                arrayOf(messageId.toString(), characterId.toString()),
                null,
                null,
                null,
                "1",
            ).use { it.moveToFirst() }
            if (!exists) return false
            val earlierArgs = arrayOf(characterId.toString(), messageId.toString())
            val earlierPaths = collectImagePaths(db, "character_id = ? AND id < ?", earlierArgs)
            db.delete(
                "messages",
                "character_id = ? AND id < ?",
                earlierArgs,
            )
            deleteImageFiles(earlierPaths)
            clearVariants(db, characterId)
            val memoryValues = ContentValues().apply {
                put("memory", "")
                put("memory_covered", 0)
                put("facts_covered", 0)
                put("scene", "")
            }
            db.update("characters", memoryValues, "id = ?", arrayOf(characterId.toString()))
            db.setTransactionSuccessful()
            return true
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Добавляет персонажа из резервной копии. Если персонаж с тем же именем и
     * автором уже есть, его данные и переписка заменяются.
     * Возвращает 0 — добавлен, 1 — обновлён, -1 — ошибка.
     */
    fun importCharacterBackup(data: BackupCharacter): Int {
        if (data.name.isBlank()) return -1
        val author = data.author.ifBlank { BUILT_IN_AUTHOR }
        val avatar = if (AvatarStore.isLocalPath(data.avatar)) "✨" else data.avatar.ifBlank { "✨" }
        val db = writableDatabase
        db.beginTransaction()
        try {
            val existingId = db.rawQuery(
                "SELECT id FROM characters WHERE name = ? AND author = ? ORDER BY id LIMIT 1",
                arrayOf(data.name, author),
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else null }
            val id: Long
            val updated: Boolean
            if (existingId != null) {
                id = existingId
                val values = ContentValues().apply {
                    put("name", data.name)
                    put("slogan", data.slogan)
                    put("description", data.description)
                    put("greeting", data.greeting)
                    put("avatar", avatar)
                    put("author", author)
                    put("memory", data.memory)
                    put("memory_covered", data.memoryCovered.coerceAtLeast(0))
                    put("facts_covered", data.factsCovered.coerceAtLeast(0))
                    put("scene", data.scene)
                    put("examples", data.examples)
                    put("post_history", data.postHistory)
                    put("user_name", data.userName)
                    put("user_persona", data.userPersona)
                    put("alt_greetings", encodeKeys(data.altGreetings))
                    put("guest_name", data.guestName)
                    put("guest_aliases", encodeKeys(data.guestAliases))
                    put("guest_description", data.guestDescription)
                    put("group_mode", data.groupMode)
                    put("group_round_limit", data.groupRoundLimit.coerceIn(0, 12))
                }
                db.update("characters", values, "id = ?", arrayOf(id.toString()))
                val oldPaths = collectImagePaths(db, "character_id = ?", arrayOf(id.toString()))
                db.delete("messages", "character_id = ?", arrayOf(id.toString()))
                deleteImageFiles(oldPaths)
                clearVariants(db, id)
                db.delete("lorebook_entries", "character_id = ?", arrayOf(id.toString()))
                updated = true
            } else {
                id = insertCharacterRow(
                    db = db,
                    name = data.name,
                    slogan = data.slogan,
                    description = data.description,
                    greeting = data.greeting,
                    avatar = avatar,
                    author = author,
                    isBuiltin = false,
                    examples = data.examples,
                    postHistory = data.postHistory,
                    userName = data.userName,
                    userPersona = data.userPersona,
                    altGreetings = data.altGreetings,
                    guestName = data.guestName,
                    guestAliases = data.guestAliases,
                    guestDescription = data.guestDescription,
                )
                val values = ContentValues().apply {
                    put("memory", data.memory)
                    put("memory_covered", data.memoryCovered.coerceAtLeast(0))
                    put("facts_covered", data.factsCovered.coerceAtLeast(0))
                    put("scene", data.scene)
                    put("group_mode", data.groupMode)
                    put("group_round_limit", data.groupRoundLimit.coerceIn(0, 12))
                }
                db.update("characters", values, "id = ?", arrayOf(id.toString()))
                updated = false
            }
            data.lorebook.forEach { entry ->
                insertLorebookRow(db, id, entry)
            }
            data.messages.forEach { message ->
                insertMessageRow(
                    db = db,
                    characterId = id,
                    role = message.role.takeIf { it == ROLE_USER || it == ROLE_ASSISTANT } ?: ROLE_ASSISTANT,
                    content = message.content,
                    createdAt = message.createdAt,
                    pinned = message.pinned,
                    imagePath = message.imagePath,
                    speakerName = message.speakerName,
                )
            }
            db.setTransactionSuccessful()
            return if (updated) 1 else 0
        } catch (e: Exception) {
            return -1
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Начинает новый чат: удаляет переписку и снова добавляет приветствие.
     */
    fun clearChat(characterId: Long): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val character = getCharacter(characterId) ?: return false
            val oldPaths = collectImagePaths(db, "character_id = ?", arrayOf(characterId.toString()))
            db.delete("messages", "character_id = ?", arrayOf(characterId.toString()))
            deleteImageFiles(oldPaths)
            clearVariants(db, characterId)
            // Новый чат начинает память и сцену с чистого листа.
            val memoryValues = ContentValues().apply {
                put("memory", "")
                put("memory_covered", 0)
                put("facts_covered", 0)
                put("scene", "")
            }
            db.update("characters", memoryValues, "id = ?", arrayOf(characterId.toString()))
            // Приветствие выбирается случайно из основного и дополнительных.
            val greetings = (listOf(character.greeting) + character.altGreetings)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            val chosenGreeting = if (greetings.isEmpty()) "" else greetings.random()
            if (chosenGreeting.isNotEmpty()) {
                insertMessageRow(db, characterId, ROLE_ASSISTANT, chosenGreeting)
            }
            db.setTransactionSuccessful()
            return true
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Удаляет последний ответ персонажа, чтобы запросить новый вариант.
     */
    fun deleteLastAssistantMessage(characterId: Long): Boolean = deleteLastAssistantMessageInfo(characterId) != null

    /** Удаляет последний ответ персонажа и возвращает его (нужен для перегенерации). */
    fun deleteLastAssistantMessageInfo(characterId: Long): ChatMessage? {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val last = db.query(
                "messages",
                arrayOf("id", "role"),
                "character_id = ?",
                arrayOf(characterId.toString()),
                null,
                null,
                "id DESC",
                "1",
            ).use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(1) to cursor.getLong(0) else null
            }
            if (last == null || last.first != ROLE_ASSISTANT) return null
            val deleted = getMessage(last.second)
            val lastPaths = collectImagePaths(db, "id = ?", arrayOf(last.second.toString()))
            db.delete("messages", "id = ?", arrayOf(last.second.toString()))
            deleteImageFiles(lastPaths)
            db.setTransactionSuccessful()
            return deleted
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Создаёт своего персонажа, его записи Lorebook и приветствие в истории чата.
     */
    fun insertCustomCharacter(
        name: String,
        slogan: String,
        description: String,
        greeting: String,
        avatar: String,
        author: String,
        lorebook: List<LorebookEntryDraft> = emptyList(),
        examples: String = "",
        postHistory: String = "",
        userName: String = "",
        userPersona: String = "",
        altGreetings: List<String> = emptyList(),
        guestName: String = "",
        guestAliases: List<String> = emptyList(),
        guestDescription: String = "",
    ): Long {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val id = insertCharacterRow(
                db = db,
                name = name,
                slogan = slogan,
                description = description,
                greeting = greeting,
                avatar = avatar,
                author = author,
                isBuiltin = false,
                examples = examples,
                postHistory = postHistory,
                userName = userName,
                userPersona = userPersona,
                altGreetings = altGreetings,
                guestName = guestName,
                guestAliases = guestAliases,
                guestDescription = guestDescription,
            )
            lorebook.forEach { entry ->
                insertLorebookRow(db, id, entry)
            }
            if (greeting.isNotBlank()) {
                insertMessageRow(db, id, ROLE_ASSISTANT, greeting)
            }
            db.setTransactionSuccessful()
            return id
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Меняет данные своего персонажа. История уже начатого диалога сохраняется.
     * Если передан список записей Lorebook, он заменяет текущие записи.
     */
    fun updateCustomCharacter(
        id: Long,
        name: String,
        slogan: String,
        description: String,
        greeting: String,
        avatar: String,
        author: String,
        lorebook: List<LorebookEntryDraft>? = null,
        examples: String = "",
        postHistory: String = "",
        userName: String = "",
        userPersona: String = "",
        altGreetings: List<String>? = null,
        guestName: String = "",
        guestAliases: List<String> = emptyList(),
        guestDescription: String = "",
    ): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val values = ContentValues().apply {
                put("name", name)
                put("slogan", slogan)
                put("description", description)
                put("greeting", greeting)
                put("avatar", avatar)
                put("author", author)
                put("examples", examples)
                put("post_history", postHistory)
                put("user_name", userName)
                put("user_persona", userPersona)
                if (altGreetings != null) put("alt_greetings", encodeKeys(altGreetings))
                put("guest_name", guestName)
                put("guest_aliases", encodeKeys(guestAliases))
                put("guest_description", guestDescription)
            }
            val updated = db.update(
                "characters",
                values,
                "id = ? AND is_builtin = 0",
                arrayOf(id.toString()),
            )
            if (updated > 0 && lorebook != null) {
                db.delete("lorebook_entries", "character_id = ?", arrayOf(id.toString()))
                lorebook.forEach { entry ->
                    insertLorebookRow(db, id, entry)
                }
            }
            db.setTransactionSuccessful()
            return updated > 0
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Удаляет только своего персонажа вместе с историей диалога и Lorebook.
     */
    fun deleteCustomCharacter(id: Long): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val character = getCharacter(id) ?: return false
            if (character.isBuiltin) return false

            val paths = collectImagePaths(db, "character_id = ?", arrayOf(id.toString()))
            db.delete("lorebook_entries", "character_id = ?", arrayOf(id.toString()))
            db.delete("messages", "character_id = ?", arrayOf(id.toString()))
            deleteImageFiles(paths)
            clearVariants(db, id)
            val deleted = db.delete("characters", "id = ? AND is_builtin = 0", arrayOf(id.toString()))
            db.setTransactionSuccessful()
            return deleted > 0
        } finally {
            db.endTransaction()
        }
    }

    /** Сохраняет путь к файлу аватара персонажа. */
    fun updateAvatar(characterId: Long, avatar: String): Boolean {
        val values = ContentValues().apply { put("avatar", avatar) }
        return writableDatabase.update("characters", values, "id = ?", arrayOf(characterId.toString())) > 0
    }

    /** Сохраняет гостя сцены в карточке персонажа (имя, другие имена, описание). */
    fun updateGuest(
        characterId: Long,
        guestName: String,
        guestAliases: List<String> = emptyList(),
        guestDescription: String = "",
    ): Boolean {
        val values = ContentValues().apply {
            put("guest_name", guestName.trim())
            put("guest_aliases", encodeKeys(guestAliases))
            put("guest_description", guestDescription.trim())
        }
        return writableDatabase.update(
            "characters",
            values,
            "id = ?",
            arrayOf(characterId.toString()),
        ) > 0
    }

    /** Сохраняет начальную сцену чата (место, положение персонажей, время действия). */
    fun updateScene(characterId: Long, scene: String): Boolean {
        val values = ContentValues().apply { put("scene", scene.trim()) }
        return writableDatabase.update("characters", values, "id = ?", arrayOf(characterId.toString())) > 0
    }

    /**
     * Сохраняет сводку (память) диалога. Если передан covered, отмечает,
     * сколько сообщений уже учтено в сводке; factsCovered — в автосборе фактов.
     */
    fun updateMemory(
        characterId: Long,
        memory: String,
        covered: Int? = null,
        factsCovered: Int? = null,
    ): Boolean {
        val values = ContentValues().apply {
            put("memory", memory)
            if (covered != null) put("memory_covered", covered)
            if (factsCovered != null) put("facts_covered", factsCovered)
        }
        return writableDatabase.update("characters", values, "id = ?", arrayOf(characterId.toString())) > 0
    }

    /** Возвращает участников группового чата по порядку очереди. */
    fun getParticipants(chatId: Long): List<ChatParticipant> {
        val result = ArrayList<ChatParticipant>()
        readableDatabase.query(
            "chat_participants",
            arrayOf("id", "chat_id", "character_id", "position", "note", "in_queue"),
            "chat_id = ?",
            arrayOf(chatId.toString()),
            null,
            null,
            "position ASC, id ASC",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(
                    ChatParticipant(
                        id = cursor.getLong(0),
                        chatId = cursor.getLong(1),
                        characterId = cursor.getLong(2),
                        position = cursor.getInt(3),
                        note = cursor.getString(4).orEmpty(),
                        inQueue = cursor.getInt(5) != 0,
                    ),
                )
            }
        }
        return result
    }

    /** Карточки участников группового чата (без основного персонажа чата). */
    fun getParticipantCharacters(chatId: Long, queuedOnly: Boolean = false): List<Character> =
        getParticipants(chatId)
            .filter { !queuedOnly || it.inQueue }
            .mapNotNull { participant -> getCharacter(participant.characterId) }
            .filter { it.id != chatId }

    /** Личная заметка участника в этом чате. */
    fun getParticipantNote(chatId: Long, characterId: Long): String =
        getParticipants(chatId).firstOrNull { it.characterId == characterId }?.note.orEmpty()

    /** Заменяет список участников чата. Заметки и пауза старых участников сохраняются. */
    fun replaceParticipants(chatId: Long, characterIds: List<Long>): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val saved = HashMap<Long, Pair<String, Boolean>>()
            db.query(
                "chat_participants",
                arrayOf("character_id", "note", "in_queue"),
                "chat_id = ?",
                arrayOf(chatId.toString()),
                null,
                null,
                null,
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    saved[cursor.getLong(0)] = cursor.getString(1).orEmpty() to (cursor.getInt(2) != 0)
                }
            }
            db.delete("chat_participants", "chat_id = ?", arrayOf(chatId.toString()))
            val now = System.currentTimeMillis()
            characterIds.filter { it != chatId }.distinct().forEachIndexed { index, characterId ->
                val exists = db.rawQuery(
                    "SELECT 1 FROM characters WHERE id = ? LIMIT 1",
                    arrayOf(characterId.toString()),
                ).use { it.moveToFirst() }
                if (!exists) return@forEachIndexed
                val old = saved[characterId]
                val values = ContentValues().apply {
                    put("chat_id", chatId)
                    put("character_id", characterId)
                    put("position", index)
                    put("note", old?.first.orEmpty())
                    put("in_queue", if (old?.second == false) 0 else 1)
                    put("created_at", now)
                }
                db.insertWithOnConflict("chat_participants", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
            return true
        } catch (e: Exception) {
            return false
        } finally {
            db.endTransaction()
        }
    }

    /** Сохраняет личную заметку участника чата. */
    fun updateParticipantNote(chatId: Long, characterId: Long, note: String): Boolean {
        val values = ContentValues().apply { put("note", note.trim()) }
        return writableDatabase.update(
            "chat_participants",
            values,
            "chat_id = ? AND character_id = ?",
            arrayOf(chatId.toString(), characterId.toString()),
        ) > 0
    }

    /** Ставит участника в очередь ответов или на паузу. */
    fun setParticipantInQueue(chatId: Long, characterId: Long, inQueue: Boolean): Boolean {
        val values = ContentValues().apply { put("in_queue", if (inQueue) 1 else 0) }
        return writableDatabase.update(
            "chat_participants",
            values,
            "chat_id = ? AND character_id = ?",
            arrayOf(chatId.toString(), characterId.toString()),
        ) > 0
    }

    /** Сохраняет лимит участников, которые отвечают за один ход (0 — все). */
    fun updateGroupRoundLimit(chatId: Long, limit: Int): Boolean {
        val values = ContentValues().apply { put("group_round_limit", limit.coerceIn(0, 12)) }
        return writableDatabase.update("characters", values, "id = ?", arrayOf(chatId.toString())) > 0
    }

    /** Ищет карточку по имени и автору (для сопоставления при импорте). */
    fun findCharacterId(name: String, author: String): Long? {
        val safeName = name.trim()
        if (safeName.isEmpty()) return null
        val safeAuthor = author.ifBlank { BUILT_IN_AUTHOR }
        return readableDatabase.rawQuery(
            "SELECT id FROM characters WHERE name = ? AND author = ? ORDER BY id LIMIT 1",
            arrayOf(safeName, safeAuthor),
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else null }
    }

    /**
     * Заменяет участников чата по именам карточек. Имена, которых нет в базе,
     * пропускаются. Нужен после импорта, когда все карточки уже созданы.
     */
    fun replaceParticipantsByName(chatId: Long, names: List<String>): Boolean {
        val ids = ArrayList<Long>()
        names.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            .forEach { participantName ->
                val participantId = readableDatabase.rawQuery(
                    "SELECT id FROM characters WHERE name = ? AND id != ? ORDER BY id LIMIT 1",
                    arrayOf(participantName, chatId.toString()),
                ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else null }
                if (participantId != null && participantId !in ids) ids.add(participantId)
            }
        return replaceParticipants(chatId, ids)
    }

    /** Сохраняет режим группового чата: по очереди или по имени. */
    fun updateGroupMode(chatId: Long, mode: String): Boolean {
        val safe = if (mode == GROUP_MODE_ADDRESSED) GROUP_MODE_ADDRESSED else GROUP_MODE_ORDER
        val values = ContentValues().apply { put("group_mode", safe) }
        return writableDatabase.update("characters", values, "id = ?", arrayOf(chatId.toString())) > 0
    }

    fun getLorebook(characterId: Long): List<LorebookEntry> {
        val result = ArrayList<LorebookEntry>()
        readableDatabase.query(
            "lorebook_entries",
            LOREBOOK_COLUMNS,
            "character_id = ?",
            arrayOf(characterId.toString()),
            null,
            null,
            "id ASC",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(cursor.toLorebookEntry())
            }
        }
        return result
    }

    fun insertLorebookEntry(characterId: Long, draft: LorebookEntryDraft): Long =
        insertLorebookRow(writableDatabase, characterId, draft)

    fun updateLorebookEntry(id: Long, draft: LorebookEntryDraft): Boolean {
        val values = ContentValues().apply {
            put("title", draft.title)
            put("keys", encodeKeys(draft.keys))
            put("content", draft.content)
            put("constant", if (draft.constant) 1 else 0)
            put("secondary_keys", encodeKeys(draft.secondaryKeys))
            put("order_index", draft.order.coerceIn(MIN_LOREBOOK_ORDER, MAX_LOREBOOK_ORDER))
            put("scan_depth", draft.scanDepth.coerceIn(1, MAX_LOREBOOK_SCAN_DEPTH))
            put("placement", if (draft.placement == PLACEMENT_TAIL) PLACEMENT_TAIL else PLACEMENT_SYSTEM)
        }
        return writableDatabase.update("lorebook_entries", values, "id = ?", arrayOf(id.toString())) > 0
    }

    fun deleteLorebookEntry(id: Long): Boolean =
        writableDatabase.delete("lorebook_entries", "id = ?", arrayOf(id.toString())) > 0

    private fun encodeKeys(keys: List<String>): String {
        val array = JSONArray()
        keys.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.forEach { array.put(it) }
        return array.toString()
    }

    private fun decodeKeys(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                array.optString(index).trim().takeIf { it.isNotEmpty() }
            }
        } catch (_: Exception) {
            raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        }
    }

    private fun insertCharacterRow(
        db: SQLiteDatabase,
        name: String,
        slogan: String,
        description: String,
        greeting: String,
        avatar: String,
        author: String,
        isBuiltin: Boolean,
        createdAt: Long = System.currentTimeMillis(),
        examples: String = "",
        postHistory: String = "",
        userName: String = "",
        userPersona: String = "",
        altGreetings: List<String> = emptyList(),
        guestName: String = "",
        guestAliases: List<String> = emptyList(),
        guestDescription: String = "",
    ): Long {
        val values = ContentValues().apply {
            put("name", name)
            put("slogan", slogan)
            put("description", description)
            put("greeting", greeting)
            put("avatar", avatar)
            put("author", author.ifBlank { BUILT_IN_AUTHOR })
            put("is_builtin", if (isBuiltin) 1 else 0)
            put("created_at", createdAt)
            put("examples", examples)
            put("post_history", postHistory)
            put("user_name", userName)
            put("user_persona", userPersona)
            put("alt_greetings", encodeKeys(altGreetings))
            put("guest_name", guestName)
            put("guest_aliases", encodeKeys(guestAliases))
            put("guest_description", guestDescription)
        }
        return db.insertOrThrow("characters", null, values)
    }

    private fun insertLorebookRow(
        db: SQLiteDatabase,
        characterId: Long,
        draft: LorebookEntryDraft,
    ): Long {
        val values = ContentValues().apply {
            put("character_id", characterId)
            put("title", draft.title)
            put("keys", encodeKeys(draft.keys))
            put("content", draft.content)
            put("constant", if (draft.constant) 1 else 0)
            put("secondary_keys", encodeKeys(draft.secondaryKeys))
            put("order_index", draft.order.coerceIn(MIN_LOREBOOK_ORDER, MAX_LOREBOOK_ORDER))
            put("scan_depth", draft.scanDepth.coerceIn(1, MAX_LOREBOOK_SCAN_DEPTH))
            put("placement", if (draft.placement == PLACEMENT_TAIL) PLACEMENT_TAIL else PLACEMENT_SYSTEM)
            put("created_at", System.currentTimeMillis())
        }
        return db.insertOrThrow("lorebook_entries", null, values)
    }

    private fun insertMessageRow(
        db: SQLiteDatabase,
        characterId: Long,
        role: String,
        content: String,
        createdAt: Long = System.currentTimeMillis(),
        pinned: Boolean = false,
        imagePath: String = "",
        speakerId: Long = 0L,
        speakerName: String = "",
    ): Long {
        val values = ContentValues().apply {
            put("character_id", characterId)
            put("role", role)
            put("content", content)
            put("image_path", imagePath)
            put("pinned", if (pinned) 1 else 0)
            put("speaker_id", speakerId)
            put("speaker_name", speakerName)
            put("created_at", createdAt)
        }
        return db.insertOrThrow("messages", null, values)
    }

    /** Возвращает пути к файлам изображений сообщений по условию отбора. */
    private fun collectImagePaths(db: SQLiteDatabase, where: String, args: Array<String>): List<String> {
        val paths = ArrayList<String>()
        db.query("messages", arrayOf("image_path"), where, args, null, null, null).use { cursor ->
            while (cursor.moveToNext()) {
                val path = cursor.getString(0)
                if (!path.isNullOrBlank()) paths.add(path)
            }
        }
        return paths
    }

    /** Удаляет файлы изображений, которые больше не нужны после удаления сообщений. */
    private fun deleteImageFiles(paths: List<String>) {
        paths.forEach { path -> ChatImageStore.delete(path) }
    }

    private fun Cursor.toCharacter(): Character = Character(
        id = getLong(getColumnIndexOrThrow("id")),
        name = getString(getColumnIndexOrThrow("name")),
        slogan = getString(getColumnIndexOrThrow("slogan")),
        description = getString(getColumnIndexOrThrow("description")),
        greeting = getString(getColumnIndexOrThrow("greeting")),
        avatar = getString(getColumnIndexOrThrow("avatar")),
        author = getString(getColumnIndexOrThrow("author")),
        isBuiltin = getInt(getColumnIndexOrThrow("is_builtin")) == 1,
        lastMessageAt = getLong(getColumnIndexOrThrow("last_message_at")),
        messageCount = getInt(getColumnIndexOrThrow("message_count")),
        memory = getString(getColumnIndexOrThrow("memory")),
        memoryCovered = getInt(getColumnIndexOrThrow("memory_covered")),
        factsCovered = getInt(getColumnIndexOrThrow("facts_covered")),
        scene = getString(getColumnIndexOrThrow("scene")),
        examples = getString(getColumnIndexOrThrow("examples")),
        postHistory = getString(getColumnIndexOrThrow("post_history")),
        userName = getString(getColumnIndexOrThrow("user_name")),
        userPersona = getString(getColumnIndexOrThrow("user_persona")),
        altGreetings = decodeKeys(getString(getColumnIndexOrThrow("alt_greetings"))),
        guestName = getString(getColumnIndexOrThrow("guest_name")),
        guestAliases = decodeKeys(getString(getColumnIndexOrThrow("guest_aliases"))),
        guestDescription = getString(getColumnIndexOrThrow("guest_description")),
        groupMode = getString(getColumnIndexOrThrow("group_mode")).ifBlank { GROUP_MODE_ORDER },
        groupRoundLimit = getInt(getColumnIndexOrThrow("group_round_limit")).coerceAtLeast(0),
    )

    private fun Cursor.toMessage(): ChatMessage = ChatMessage(
        id = getLong(getColumnIndexOrThrow("id")),
        characterId = getLong(getColumnIndexOrThrow("character_id")),
        role = getString(getColumnIndexOrThrow("role")),
        content = getString(getColumnIndexOrThrow("content")),
        createdAt = getLong(getColumnIndexOrThrow("created_at")),
        imagePath = getString(getColumnIndexOrThrow("image_path")),
        imageFileId = getString(getColumnIndexOrThrow("image_file_id")),
        pinned = getInt(getColumnIndexOrThrow("pinned")) == 1,
        feedback = getInt(getColumnIndexOrThrow("feedback")),
        speakerId = getInt(getColumnIndexOrThrow("speaker_id")).toLong(),
        speakerName = getString(getColumnIndexOrThrow("speaker_name")),
    )

    private fun Cursor.toLorebookEntry(): LorebookEntry = LorebookEntry(
        id = getLong(getColumnIndexOrThrow("id")),
        characterId = getLong(getColumnIndexOrThrow("character_id")),
        title = getString(getColumnIndexOrThrow("title")),
        keys = decodeKeys(getString(getColumnIndexOrThrow("keys"))),
        content = getString(getColumnIndexOrThrow("content")),
        constant = getInt(getColumnIndexOrThrow("constant")) == 1,
        secondaryKeys = decodeKeys(getString(getColumnIndexOrThrow("secondary_keys"))),
        order = getInt(getColumnIndexOrThrow("order_index")),
        scanDepth = getInt(getColumnIndexOrThrow("scan_depth")),
        placement = getString(getColumnIndexOrThrow("placement")).ifBlank { PLACEMENT_SYSTEM },
    )

    companion object {
        private const val DB_NAME = "vlife.db"
        private const val DB_VERSION = 14

        private val CHARACTER_COLUMNS = arrayOf(
            "id",
            "name",
            "slogan",
            "description",
            "greeting",
            "avatar",
            "author",
            "is_builtin",
            "created_at",
            "(SELECT MAX(created_at) FROM messages m WHERE m.character_id = characters.id) AS last_message_at",
            "(SELECT COUNT(*) FROM messages m WHERE m.character_id = characters.id) AS message_count",
            "memory",
            "memory_covered",
            "facts_covered",
            "scene",
            "examples",
            "post_history",
            "user_name",
            "user_persona",
            "alt_greetings",
            "guest_name",
            "guest_aliases",
            "guest_description",
            "group_mode",
            "group_round_limit",
        )
        private val MESSAGE_COLUMNS = arrayOf(
            "id", "character_id", "role", "content", "created_at", "image_path", "image_file_id", "pinned", "feedback",
            "speaker_id", "speaker_name",
        )
        private val LOREBOOK_COLUMNS = arrayOf(
            "id", "character_id", "title", "keys", "content",
            "constant", "secondary_keys", "order_index", "scan_depth", "placement",
        )

    }
}
