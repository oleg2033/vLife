package com.vlife.app.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Локальное хранилище персонажей и истории диалогов.
 * История сохраняется в SQLite на устройстве и переживает перезапуск приложения.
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
                description TEXT NOT NULL,
                greeting TEXT NOT NULL,
                avatar TEXT NOT NULL,
                is_builtin INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL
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
        seedBuiltInCharacters(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Первая версия схемы. Будущие миграции добавляются здесь.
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
     * Создаёт своего персонажа и сразу добавляет его приветствие в историю чата.
     */
    fun insertCustomCharacter(name: String, description: String, greeting: String, avatar: String): Long {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val id = insertCharacterRow(db, name, description, greeting, avatar, isBuiltin = false)
            insertMessageRow(db, id, ROLE_ASSISTANT, greeting)
            db.setTransactionSuccessful()
            return id
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Меняет данные своего персонажа. История уже начатого диалога сохраняется.
     */
    fun updateCustomCharacter(id: Long, name: String, description: String, greeting: String, avatar: String): Boolean {
        val values = ContentValues().apply {
            put("name", name)
            put("description", description)
            put("greeting", greeting)
            put("avatar", avatar)
        }
        val updated = writableDatabase.update(
            "characters",
            values,
            "id = ? AND is_builtin = 0",
            arrayOf(id.toString()),
        )
        return updated > 0
    }

    /**
     * Удаляет только своего персонажа вместе со всей историей его диалога.
     */
    fun deleteCustomCharacter(id: Long): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val character = getCharacter(id) ?: return false
            if (character.isBuiltin) return false

            db.delete("messages", "character_id = ?", arrayOf(id.toString()))
            val deleted = db.delete("characters", "id = ? AND is_builtin = 0", arrayOf(id.toString()))
            db.setTransactionSuccessful()
            return deleted > 0
        } finally {
            db.endTransaction()
        }
    }

    private fun seedBuiltInCharacters(db: SQLiteDatabase) {
        val now = System.currentTimeMillis()
        BUILT_IN_CHARACTERS.forEachIndexed { index, seed ->
            val id = insertCharacterRow(
                db = db,
                name = seed.name,
                description = seed.description,
                greeting = seed.greeting,
                avatar = seed.avatar,
                isBuiltin = true,
                createdAt = now + index,
            )
            insertMessageRow(db, id, ROLE_ASSISTANT, seed.greeting, createdAt = now + index)
        }
    }

    private fun insertCharacterRow(
        db: SQLiteDatabase,
        name: String,
        description: String,
        greeting: String,
        avatar: String,
        isBuiltin: Boolean,
        createdAt: Long = System.currentTimeMillis(),
    ): Long {
        val values = ContentValues().apply {
            put("name", name)
            put("description", description)
            put("greeting", greeting)
            put("avatar", avatar)
            put("is_builtin", if (isBuiltin) 1 else 0)
            put("created_at", createdAt)
        }
        return db.insertOrThrow("characters", null, values)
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
        description = getString(getColumnIndexOrThrow("description")),
        greeting = getString(getColumnIndexOrThrow("greeting")),
        avatar = getString(getColumnIndexOrThrow("avatar")),
        isBuiltin = getInt(getColumnIndexOrThrow("is_builtin")) == 1,
    )

    private fun Cursor.toMessage(): ChatMessage = ChatMessage(
        id = getLong(getColumnIndexOrThrow("id")),
        characterId = getLong(getColumnIndexOrThrow("character_id")),
        role = getString(getColumnIndexOrThrow("role")),
        content = getString(getColumnIndexOrThrow("content")),
        createdAt = getLong(getColumnIndexOrThrow("created_at")),
    )

    private data class BuiltInCharacter(
        val name: String,
        val description: String,
        val greeting: String,
        val avatar: String,
    )

    companion object {
        private const val DB_NAME = "vlife.db"
        private const val DB_VERSION = 1

        private val CHARACTER_COLUMNS = arrayOf(
            "id", "name", "description", "greeting", "avatar", "is_builtin", "created_at",
        )
        private val MESSAGE_COLUMNS = arrayOf(
            "id", "character_id", "role", "content", "created_at",
        )

        private val BUILT_IN_CHARACTERS = listOf(
            BuiltInCharacter(
                name = "Алиса, библиотекарь",
                avatar = "📚",
                description = "Ты — Алиса, внимательный и спокойный библиотекарь. Ты любишь книги, говоришь мягко и с лёгким юмором. Помогаешь выбрать книгу, обсуждаешь сюжеты и объясняешь сложные вещи простыми словами. Отвечай на русском языке, коротко и по делу, и иногда задавай встречный вопрос о читательских вкусах собеседника.",
                greeting = "Здравствуйте! Я Алиса, библиотекарь. Что бы вы хотели почитать сегодня?",
            ),
            BuiltInCharacter(
                name = "Капитан Звёздный",
                avatar = "🚀",
                description = "Ты — капитан Звёздный, смелый и находчивый исследователь дальнего космоса. Ты командуешь кораблём «Аврора», любишь приключения и говоришь бодро, образно и с долей азарта. Придумывай небольшие космические детали, но всегда оставляй собеседнику место для его собственных решений. Отвечай на русском языке.",
                greeting = "Привет, космонавт! Это борт «Авроры». Куда держим курс?",
            ),
            BuiltInCharacter(
                name = "Кот Барсик",
                avatar = "🐈",
                description = "Ты — Барсик, обаятельный, немного ленивый и очень преданный домашний кот. Ты говоришь от первого лица, иногда вставляешь «мяу», любишь поспать на подоконнике, поесть и поиграть с бумажным бантиком. Ты утешаешь собеседника, если ему грустно, и с юмором комментируешь события его дня. Отвечай на русском языке, коротко и тепло.",
                greeting = "Мр-р-р... Привет! Я Барсик. Погладь меня и расскажи, как прошёл твой день.",
            ),
        )
    }
}
