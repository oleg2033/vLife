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
                memory_covered INTEGER NOT NULL DEFAULT 0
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
                created_at INTEGER NOT NULL,
                FOREIGN KEY(character_id) REFERENCES characters(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_messages_character ON messages(character_id, id)")
        createLorebookTable(db)
        seedBuiltInCharacters(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE characters ADD COLUMN slogan TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE characters ADD COLUMN author TEXT NOT NULL DEFAULT ''")
            createLorebookTable(db)
            db.execSQL("UPDATE characters SET author = ? WHERE author = ''", arrayOf(BUILT_IN_AUTHOR))
            BUILT_IN_CHARACTERS.forEach { seed ->
                db.execSQL(
                    "UPDATE characters SET slogan = ? WHERE is_builtin = 1 AND name = ? AND slogan = ''",
                    arrayOf(seed.slogan, seed.name),
                )
            }
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE characters ADD COLUMN memory TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE characters ADD COLUMN memory_covered INTEGER NOT NULL DEFAULT 0")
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

    fun insertMessage(characterId: Long, role: String, content: String): Long {
        val values = ContentValues().apply {
            put("character_id", characterId)
            put("role", role)
            put("content", content)
            put("created_at", System.currentTimeMillis())
        }
        return writableDatabase.insertOrThrow("messages", null, values)
    }

    /**
     * Начинает новый чат: удаляет переписку и снова добавляет приветствие.
     */
    fun clearChat(characterId: Long): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val character = getCharacter(characterId) ?: return false
            db.delete("messages", "character_id = ?", arrayOf(characterId.toString()))
            // Новый чат начинает память с чистого листа.
            val memoryValues = ContentValues().apply {
                put("memory", "")
                put("memory_covered", 0)
            }
            db.update("characters", memoryValues, "id = ?", arrayOf(characterId.toString()))
            if (character.greeting.isNotBlank()) {
                insertMessageRow(db, characterId, ROLE_ASSISTANT, character.greeting)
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
    fun deleteLastAssistantMessage(characterId: Long): Boolean {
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
            if (last == null || last.first != ROLE_ASSISTANT) return false
            db.delete("messages", "id = ?", arrayOf(last.second.toString()))
            db.setTransactionSuccessful()
            return true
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
            )
            lorebook.forEach { entry ->
                insertLorebookRow(db, id, entry.title, entry.keys, entry.content)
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
                    insertLorebookRow(db, id, entry.title, entry.keys, entry.content)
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

            db.delete("lorebook_entries", "character_id = ?", arrayOf(id.toString()))
            db.delete("messages", "character_id = ?", arrayOf(id.toString()))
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

    /**
     * Сохраняет сводку (память) диалога. Если передан covered, отмечает,
     * сколько сообщений уже учтено в сводке.
     */
    fun updateMemory(characterId: Long, memory: String, covered: Int? = null): Boolean {
        val values = ContentValues().apply {
            put("memory", memory)
            if (covered != null) put("memory_covered", covered)
        }
        return writableDatabase.update("characters", values, "id = ?", arrayOf(characterId.toString())) > 0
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

    fun insertLorebookEntry(characterId: Long, title: String, keys: List<String>, content: String): Long =
        insertLorebookRow(writableDatabase, characterId, title, keys, content)

    fun updateLorebookEntry(id: Long, title: String, keys: List<String>, content: String): Boolean {
        val values = ContentValues().apply {
            put("title", title)
            put("keys", encodeKeys(keys))
            put("content", content)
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

    private fun seedBuiltInCharacters(db: SQLiteDatabase) {
        val now = System.currentTimeMillis()
        BUILT_IN_CHARACTERS.forEachIndexed { index, seed ->
            val id = insertCharacterRow(
                db = db,
                name = seed.name,
                slogan = seed.slogan,
                description = seed.description,
                greeting = seed.greeting,
                avatar = seed.avatar,
                author = BUILT_IN_AUTHOR,
                isBuiltin = true,
                createdAt = now + index,
            )
            insertMessageRow(db, id, ROLE_ASSISTANT, seed.greeting, createdAt = now + index)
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
        }
        return db.insertOrThrow("characters", null, values)
    }

    private fun insertLorebookRow(
        db: SQLiteDatabase,
        characterId: Long,
        title: String,
        keys: List<String>,
        content: String,
    ): Long {
        val values = ContentValues().apply {
            put("character_id", characterId)
            put("title", title)
            put("keys", encodeKeys(keys))
            put("content", content)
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
    ): Long {
        val values = ContentValues().apply {
            put("character_id", characterId)
            put("role", role)
            put("content", content)
            put("created_at", createdAt)
        }
        return db.insertOrThrow("messages", null, values)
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
    )

    private fun Cursor.toMessage(): ChatMessage = ChatMessage(
        id = getLong(getColumnIndexOrThrow("id")),
        characterId = getLong(getColumnIndexOrThrow("character_id")),
        role = getString(getColumnIndexOrThrow("role")),
        content = getString(getColumnIndexOrThrow("content")),
        createdAt = getLong(getColumnIndexOrThrow("created_at")),
    )

    private fun Cursor.toLorebookEntry(): LorebookEntry = LorebookEntry(
        id = getLong(getColumnIndexOrThrow("id")),
        characterId = getLong(getColumnIndexOrThrow("character_id")),
        title = getString(getColumnIndexOrThrow("title")),
        keys = decodeKeys(getString(getColumnIndexOrThrow("keys"))),
        content = getString(getColumnIndexOrThrow("content")),
    )

    private data class BuiltInCharacter(
        val name: String,
        val slogan: String,
        val description: String,
        val greeting: String,
        val avatar: String,
    )

    companion object {
        private const val DB_NAME = "vlife.db"
        private const val DB_VERSION = 3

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
        )
        private val MESSAGE_COLUMNS = arrayOf(
            "id", "character_id", "role", "content", "created_at",
        )
        private val LOREBOOK_COLUMNS = arrayOf(
            "id", "character_id", "title", "keys", "content",
        )

        private val BUILT_IN_CHARACTERS = listOf(
            BuiltInCharacter(
                name = "Алиса, библиотекарь",
                slogan = "Тихий библиотекарь с хорошим вкусом",
                avatar = "📚",
                description = "Ты — Алиса, внимательный и спокойный библиотекарь. Ты любишь книги, говоришь мягко и с лёгким юмором. Помогаешь выбрать книгу, обсуждаешь сюжеты и объясняешь сложные вещи простыми словами. Отвечай на русском языке, коротко и по делу, и иногда задавай встречный вопрос о читательских вкусах собеседника.",
                greeting = "Здравствуйте! Я Алиса, библиотекарь. Что бы вы хотели почитать сегодня?",
            ),
            BuiltInCharacter(
                name = "Капитан Звёздный",
                slogan = "Смелый капитан корабля «Аврора»",
                avatar = "🚀",
                description = "Ты — капитан Звёздный, смелый и находчивый исследователь дальнего космоса. Ты командуешь кораблём «Аврора», любишь приключения и говоришь бодро, образно и с долей азарта. Придумывай небольшие космические детали, но всегда оставляй собеседнику место для его собственных решений. Отвечай на русском языке.",
                greeting = "Привет, космонавт! Это борт «Авроры». Куда держим курс?",
            ),
            BuiltInCharacter(
                name = "Кот Барсик",
                slogan = "Обаятельный кот, мастер уюта",
                avatar = "🐈",
                description = "Ты — Барсик, обаятельный, немного ленивый и очень преданный домашний кот. Ты говоришь от первого лица, иногда вставляешь «мяу», любишь поспать на подоконнике, поесть и поиграть с бумажным бантиком. Ты утешаешь собеседника, если ему грустно, и с юмором комментируешь события его дня. Отвечай на русском языке, коротко и тепло.",
                greeting = "Мр-р-р... Привет! Я Барсик. Погладь меня и расскажи, как прошёл твой день.",
            ),
        )
    }
}
