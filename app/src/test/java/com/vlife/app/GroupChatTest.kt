package com.vlife.app

import com.vlife.app.data.Character
import com.vlife.app.data.ChatMessage
import com.vlife.app.data.GROUP_MODE_ADDRESSED
import com.vlife.app.data.GROUP_MODE_ORDER
import com.vlife.app.data.PASS_TURN_TOKEN
import com.vlife.app.data.ROLE_ASSISTANT
import com.vlife.app.data.ROLE_USER
import com.vlife.app.data.groupPrompt
import com.vlife.app.data.groupResponders
import com.vlife.app.data.groupRespondersOrHost
import com.vlife.app.data.historyForGroup
import com.vlife.app.data.isPassTurnReply
import com.vlife.app.data.participantSpeaker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupChatTest {

    private fun card(id: Long, name: String) = Character(
        id = id,
        name = name,
        slogan = "",
        description = "Описание $name.",
        greeting = "Привет!",
        avatar = "✨",
        author = "vLife",
        isBuiltin = false,
    )

    private fun user(id: Long, content: String) = ChatMessage(
        id = id,
        characterId = 1,
        role = ROLE_USER,
        content = content,
        createdAt = id,
    )

    private fun assistant(
        id: Long,
        content: String,
        speakerId: Long = 0L,
        speakerName: String = "",
    ) = ChatMessage(
        id = id,
        characterId = 1,
        role = ROLE_ASSISTANT,
        content = content,
        createdAt = id,
        speakerId = speakerId,
        speakerName = speakerName,
    )

    @Test
    fun participantSpeakerDetectsNamePrefix() {
        val participants = listOf(card(2, "Артём"), card(3, "Лена"))
        assertEquals(2L, participantSpeaker(participants, "Артём: Привет!")?.id)
        assertEquals(3L, participantSpeaker(participants, "**Лена:** Здравствуй.")?.id)
        assertNull(participantSpeaker(participants, "«Привет!» — улыбнулся Санька."))
        assertNull(participantSpeaker(participants, ""))
    }

    @Test
    fun historyForGroupLabelsHostAndKeepsParticipantLines() {
        val host = card(1, "Санька")
        val artem = card(2, "Артём")
        val history = listOf(
            user(1, "Привет всем"),
            assistant(2, "«Привет!» — улыбнулся Санька."),
            assistant(3, "Артём: Здравствуй."),
        )
        val prepared = historyForGroup(history, host, listOf(artem))
        assertEquals("Привет всем", prepared[0].content)
        assertEquals("Санька: «Привет!» — улыбнулся Санька.", prepared[1].content)
        assertEquals("Артём: Здравствуй.", prepared[2].content)
    }

    @Test
    fun historyForGroupUsesStoredSpeakerAfterRename() {
        val host = card(1, "Санька")
        val renamed = card(2, "Артемий")
        val history = listOf(assistant(1, "Старое имя: Привет.", speakerId = 2L, speakerName = "Артём"))
        val prepared = historyForGroup(history, host, listOf(renamed))
        assertEquals("Старое имя: Привет.", prepared.single().content)
    }

    @Test
    fun orderModeQueuesHostThenParticipants() {
        val host = card(1, "Санька").copy(groupMode = GROUP_MODE_ORDER)
        val artem = card(2, "Артём")
        val lena = card(3, "Лена")
        val responders = groupResponders(host, listOf(artem, lena), listOf(user(1, "Привет")))
        assertEquals(listOf(1L, 2L, 3L), responders.map { it.id })
    }

    @Test
    fun addressedModePicksOnlyNamedParticipants() {
        val host = card(1, "Санька").copy(groupMode = GROUP_MODE_ADDRESSED)
        val artem = card(2, "Артём")
        val lena = card(3, "Лена")
        val toArtem = groupResponders(host, listOf(artem, lena), listOf(user(1, "Артём, как дела?")))
        assertEquals(listOf(2L), toArtem.map { it.id })
        val toHost = groupResponders(host, listOf(artem, lena), listOf(user(1, "Санька, пошли гулять")))
        assertEquals(listOf(1L), toHost.map { it.id })
        val none = groupResponders(host, listOf(artem, lena), listOf(user(1, "Как дела?")))
        assertTrue(none.isEmpty())
    }

    @Test
    fun groupPromptCarriesNoteAndPassTurnRule() {
        val host = card(1, "Санька")
        val artem = card(2, "Артём")
        val prompt = groupPrompt(
            speaker = artem,
            host = host,
            participants = listOf(artem),
            history = listOf(user(1, "Привет")),
            speakerNote = "Помнит, что Лена уехала в город.",
            allowPassTurn = true,
        )
        assertTrue(prompt.system.contains("Помнит, что Лена уехала в город."))
        assertTrue(prompt.system.contains(PASS_TURN_TOKEN))
        assertTrue(prompt.system.contains("Ты — Артём"))
    }

    @Test
    fun passTurnReplyIsRecognized() {
        assertTrue(isPassTurnReply("ПРОПУСК"))
        assertTrue(isPassTurnReply(" пропуск. "))
        assertTrue(isPassTurnReply("**Прошу прощения**") == false)
        assertTrue(isPassTurnReply("(пропуск)"))
        assertTrue(isPassTurnReply("Пасс"))
        assertFalse(isPassTurnReply("Пропуск — это когда молчат."))
        assertFalse(isPassTurnReply("Привет!"))
    }

    @Test
    fun groupPromptSharesHostScene() {
        val host = card(1, "Санька").copy(scene = "Вечер, кофейня у вокзала.")
        val artem = card(2, "Артём")
        val prompt = groupPrompt(artem, host, listOf(artem), history = listOf(user(1, "Привет")))
        assertTrue(prompt.system.contains("Вечер, кофейня у вокзала."))
        assertTrue(prompt.system.contains("Общая сцена"))
    }

    @Test
    fun addressedModeFallsBackToHost() {
        val host = card(1, "Санька").copy(groupMode = GROUP_MODE_ADDRESSED)
        val artem = card(2, "Артём")
        val responders = groupRespondersOrHost(host, listOf(artem), listOf(user(1, "Как дела?")))
        assertEquals(listOf(1L), responders.map { it.id })
        val named = groupRespondersOrHost(host, listOf(artem), listOf(user(1, "Артём, как дела?")))
        assertEquals(listOf(2L), named.map { it.id })
    }

    @Test
    fun participantNoteChangesPrompt() {
        val host = card(1, "Санька")
        val artem = card(2, "Артём")
        val without = groupPrompt(artem, host, listOf(artem), history = listOf(user(1, "Привет")))
        val withNote = groupPrompt(
            artem,
            host,
            listOf(artem),
            history = listOf(user(1, "Привет")),
            speakerNote = "Лена уехала в город.",
        )
        assertFalse(without.system.contains("Лена уехала в город."))
        assertTrue(withNote.system.contains("Лена уехала в город."))
    }
}
