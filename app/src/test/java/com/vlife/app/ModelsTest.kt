package com.vlife.app

import com.vlife.app.data.Character
import com.vlife.app.data.ChatMessage
import com.vlife.app.data.LorebookEntry
import com.vlife.app.data.ROLE_ASSISTANT
import com.vlife.app.data.ROLE_USER
import com.vlife.app.data.activeLorebookEntries
import com.vlife.app.data.compactDescription
import com.vlife.app.data.messagesCountText
import com.vlife.app.data.systemInstruction
import com.vlife.app.network.drawCommandMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelsTest {

    @Test
    fun messagesCountTextDeclinesCorrectly() {
        assertEquals("0 сообщений", messagesCountText(0))
        assertEquals("1 сообщение", messagesCountText(1))
        assertEquals("2 сообщения", messagesCountText(2))
        assertEquals("5 сообщений", messagesCountText(5))
        assertEquals("11 сообщений", messagesCountText(11))
        assertEquals("14 сообщений", messagesCountText(14))
        assertEquals("21 сообщение", messagesCountText(21))
        assertEquals("24 сообщения", messagesCountText(24))
        assertEquals("111 сообщений", messagesCountText(111))
    }

    @Test
    fun compactDescriptionCutsLongTextAtSentence() {
        val short = "Короткое описание."
        assertEquals(short, compactDescription(short))

        val long = "Первое предложение. " + "Очень длинный текст без точек ".repeat(80)
        val compact = compactDescription(long)
        assertTrue(compact.length <= 1202)
        assertTrue(compact.endsWith("…"))
    }

    @Test
    fun activeLorebookEntriesUseKeysFromRecentMessages() {
        val entries = listOf(
            LorebookEntry(1, 10, "Лес", listOf("лес"), "В лесу живёт старый филин."),
            LorebookEntry(2, 10, "Море", listOf("море"), "Море шумит и зовёт."),
            LorebookEntry(3, 10, "Всегда", emptyList(), "Мир полон чудес."),
        )
        val history = listOf(
            userMessage(1, "Пойдём в лес гулять"),
            assistantMessage(2, "«Идём!» — ответил персонаж."),
        )
        val active = activeLorebookEntries(entries, history)
        assertTrue(active.any { it.title == "Лес" })
        assertFalse(active.any { it.title == "Море" })
        assertTrue(active.any { it.title == "Всегда" })
    }

    @Test
    fun systemInstructionIncludesMemoryAndActiveLorebook() {
        val character = Character(
            id = 1,
            name = "Тест",
            slogan = "Простой герой",
            description = "Описание персонажа.",
            greeting = "Привет!",
            avatar = "✨",
            author = "vLife",
            isBuiltin = false,
            memory = "Пользователь любит чай.",
        )
        val lorebook = listOf(
            LorebookEntry(1, 1, "Чай", listOf("чай"), "Персонаж заваривает крепкий чай."),
        )
        val history = listOf(userMessage(1, "Давай выпьем чай"))
        val prompt = character.systemInstruction(lorebook, history)
        assertTrue(prompt.contains("Тест"))
        assertTrue(prompt.contains("Пользователь любит чай."))
        assertTrue(prompt.contains("Персонаж заваривает крепкий чай."))
        assertTrue(prompt.contains("Пиши на русском языке"))
    }

    @Test
    fun drawCommandDetectsPhotoAndPic() {
        assertEquals("photo", drawCommandMode("((OOC: Make photo))"))
        assertEquals("pic", drawCommandMode("Смотри! ((ooc: make PIC))"))
        assertEquals(null, drawCommandMode("Просто сообщение"))
        assertEquals(null, drawCommandMode("((OOC: Make video))"))
    }

    @Test
    fun systemInstructionIncludesScene() {
        val character = Character(
            id = 1,
            name = "Тест",
            slogan = "",
            description = "Описание.",
            greeting = "Привет!",
            avatar = "✨",
            author = "vLife",
            isBuiltin = false,
            scene = "Вечер, кофейня у вокзала.",
        )
        val prompt = character.systemInstruction()
        assertTrue(prompt.contains("Начальная сцена"))
        assertTrue(prompt.contains("Вечер, кофейня у вокзала."))
    }

    @Test
    fun systemInstructionSkipsLorebookWithoutMatches() {
        val character = Character(
            id = 1,
            name = "Тест",
            slogan = "",
            description = "Описание.",
            greeting = "Привет!",
            avatar = "✨",
            author = "vLife",
            isBuiltin = false,
        )
        val lorebook = listOf(
            LorebookEntry(1, 1, "Море", listOf("море"), "Секрет про море."),
        )
        val prompt = character.systemInstruction(lorebook, listOf(userMessage(1, "Как дела?")))
        assertFalse(prompt.contains("Секрет про море."))
    }

    private fun userMessage(id: Long, content: String) = ChatMessage(
        id = id,
        characterId = 1,
        role = ROLE_USER,
        content = content,
        createdAt = id,
    )

    private fun assistantMessage(id: Long, content: String) = ChatMessage(
        id = id,
        characterId = 1,
        role = ROLE_ASSISTANT,
        content = content,
        createdAt = id,
    )
}
