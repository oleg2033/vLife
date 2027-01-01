package com.vlife.app

import com.vlife.app.data.Character
import com.vlife.app.data.ChatMessage
import com.vlife.app.data.LorebookEntry
import com.vlife.app.data.PLACEMENT_TAIL
import com.vlife.app.data.ROLE_ASSISTANT
import com.vlife.app.data.ROLE_USER
import com.vlife.app.data.activeLorebookEntries
import com.vlife.app.data.activeLorebookMatches
import com.vlife.app.data.appendFactsToMemory
import com.vlife.app.data.buildPrompt
import com.vlife.app.data.buildPromptPreview
import com.vlife.app.data.compactDescription
import com.vlife.app.data.GuestCommand
import com.vlife.app.data.ReplySegment
import com.vlife.app.data.SceneSpeaker
import com.vlife.app.data.cleanGuestReply
import com.vlife.app.data.findGuestCharacter
import com.vlife.app.data.guestAddressed
import com.vlife.app.data.guestPrompt
import com.vlife.app.data.guestSpeakerName
import com.vlife.app.data.historyForGuest
import com.vlife.app.data.parseGuestCommand
import com.vlife.app.data.replySpeaker
import com.vlife.app.data.splitGuestReply
import com.vlife.app.data.trimHistory
import com.vlife.app.data.messagesCountText
import com.vlife.app.data.parseDialogueExamples
import com.vlife.app.data.parseExtractedFacts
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

        val long = "Первое предложение. " + "Очень длинный текст без точек ".repeat(140)
        val compact = compactDescription(long)
        assertTrue(compact.length <= 3002)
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
    fun systemInstructionForbidsSpeakingForUser() {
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
        val prompt = character.systemInstruction()
        assertTrue(prompt.contains("Не пиши реплики, мысли и действия за пользователя"))
    }

    @Test
    fun extractedFactsFilterNoiseAndDuplicates() {
        val raw = "Факты:\n- Пользователь любит чай.\n2) У персонажа есть сестра Аня.\n— Пользователь любит чай.\nНЕТ\n- \n"
        val facts = parseExtractedFacts(raw, "Пользователь любит чай.")
        assertEquals(listOf("У персонажа есть сестра Аня."), facts)
    }

    @Test
    fun appendFactsToMemoryAddsSectionAndKeepsOldMemory() {
        val memory = "Отношения: друзья."
        val once = appendFactsToMemory(memory, listOf("Живёт у озера."))
        assertTrue(once.contains("Отношения: друзья."))
        assertTrue(once.contains("Факты:"))
        assertTrue(once.contains("— Живёт у озера."))
        val twice = appendFactsToMemory(once, listOf("Любит рыбалку."))
        assertEquals(1, Regex("Факты:").findAll(twice).count())
        assertTrue(twice.contains("— Живёт у озера."))
        assertTrue(twice.contains("— Любит рыбалку."))
        assertEquals(memory, appendFactsToMemory(memory, emptyList()))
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

    @Test
    fun dialogueExamplesAcceptV2AndRussianLabels() {
        val character = Character(
            id = 1,
            name = "Санька",
            slogan = "",
            description = "Описание.",
            greeting = "Привет!",
            avatar = "✨",
            author = "vLife",
            isBuiltin = false,
            userName = "Олег",
            examples = "<START>\n{{user}}: Привет!\n{{char}}: «Привет!» — улыбнулся он.\n<START>\nПользователь: Как дела?\nПерсонаж: Нормально.",
        )
        val messages = parseDialogueExamples(character.examples, character)
        assertEquals(4, messages.size)
        assertEquals(ROLE_USER, messages[0].role)
        assertEquals("Привет!", messages[0].content)
        assertEquals(ROLE_ASSISTANT, messages[1].role)
        assertEquals("«Привет!» — улыбнулся он.", messages[1].content)
        assertEquals("Как дела?", messages[2].content)
        assertEquals("Нормально.", messages[3].content)
    }

    @Test
    fun buildPromptAddsPostHistoryTailAndUserPersona() {
        val character = Character(
            id = 1,
            name = "Санька",
            slogan = "",
            description = "Описание.",
            greeting = "Привет!",
            avatar = "✨",
            author = "vLife",
            isBuiltin = false,
            userName = "Олег",
            userPersona = "Олег — старший брат.",
            postHistory = "{{char}} говорит кратко и называет собеседника по имени.",
            examples = "Пользователь: Привет!\nПерсонаж: Привет!",
        )
        val prompt = character.buildPrompt()
        assertTrue(prompt.system.contains("Олег"))
        assertTrue(prompt.system.contains("старший брат"))
        assertEquals(2, prompt.examples.size)
        assertTrue(prompt.tail.contains("Санька говорит кратко"))
    }

    @Test
    fun pinnedMessageGoesToSystemInstruction() {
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
        val pinned = userMessage(1, "Помни: меня зовут Олег").copy(pinned = true)
        val prompt = character.systemInstruction(history = listOf(pinned, userMessage(2, "Как дела?")))
        assertTrue(prompt.contains("Помни: меня зовут Олег"))
    }

    @Test
    fun lorebookWorldInfoRulesWork() {
        val entries = listOf(
            LorebookEntry(1, 1, "Постоянная", listOf("опека"), "Всегда в запросе.", constant = true),
            LorebookEntry(2, 1, "Пара", listOf("лес"), "Лес и море.", secondaryKeys = listOf("море")),
            LorebookEntry(3, 1, "Конец", listOf("ночь"), "Секрет ночи.", placement = PLACEMENT_TAIL),
        )
        val history = listOf(
            userMessage(1, "Пойдём в лес"),
            assistantMessage(2, "«Идём!»"),
            userMessage(3, "Уже ночь"),
        )
        val active = activeLorebookEntries(entries, history)
        assertTrue(active.any { it.title == "Постоянная" })
        assertFalse(active.any { it.title == "Пара" })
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
        val prompt = character.buildPrompt(entries, history)
        assertTrue(prompt.system.contains("Всегда в запросе."))
        assertFalse(prompt.system.contains("Секрет ночи."))
        assertTrue(prompt.tail.contains("Секрет ночи."))
    }

    @Test
    fun trimHistoryKeepsRecentWithinLimits() {
        val history = (1..30).map { index -> userMessage(index.toLong(), "Сообщение номер $index") }
        val trimmed = trimHistory(history)
        assertEquals(20, trimmed.size)
        assertEquals(11L, trimmed.first().id)
        assertEquals(30L, trimmed.last().id)

        val long = listOf(
            userMessage(1, "а".repeat(4000)),
            assistantMessage(2, "б".repeat(4000)),
            userMessage(3, "короткое"),
        )
        assertEquals(listOf(2L, 3L), trimHistory(long, maxMessages = 20, maxChars = 5000).map { it.id })
        // Последнее сообщение остаётся всегда, даже если лимит меньше его длины.
        assertEquals(listOf(3L), trimHistory(long, maxMessages = 20, maxChars = 10).map { it.id })
    }

    @Test
    fun activeLorebookMatchesExplainReason() {
        val entries = listOf(
            LorebookEntry(1, 1, "Постоянная", listOf("опека"), "Всегда.", constant = true),
            LorebookEntry(2, 1, "Лес", listOf("лес", "тропинка"), "Про лес."),
        )
        val matches = activeLorebookMatches(entries, listOf(userMessage(1, "Пойдём в лес, там тропинка")))
        val forest = matches.first { it.entry.title == "Лес" }
        assertEquals(listOf("лес", "тропинка"), forest.matchedKeys)
        assertTrue(forest.reason.startsWith("ключи:"))
        val always = matches.first { it.entry.title == "Постоянная" }
        assertEquals("постоянная запись", always.reason)
    }

    @Test
    fun promptPreviewShowsTailAndActiveLorebook() {
        val character = Character(
            id = 1,
            name = "Тест",
            slogan = "",
            description = "Описание.",
            greeting = "Привет!",
            avatar = "✨",
            author = "vLife",
            isBuiltin = false,
            postHistory = "Отвечай кратко.",
        )
        val lorebook = listOf(LorebookEntry(1, 1, "Чай", listOf("чай"), "Любит чай."))
        val history = listOf(userMessage(1, "Хочу чай"))
        val preview = character.buildPromptPreview(lorebook, history)
        assertTrue(preview.system.contains("Тест"))
        assertEquals(1, preview.history.size)
        assertTrue(preview.history.last().content.contains("Отвечай кратко."))
        assertEquals("Чай", preview.lorebook.single().entry.title)
    }

    @Test
    fun guestBlockExplainsRules() {
        val character = guestCharacter()
        val prompt = character.systemInstruction(history = listOf(userMessage(1, "Привет!")))
        assertTrue(prompt.contains("В сцене есть гость: Артём"))
        assertTrue(prompt.contains("Тёма"))
        assertTrue(prompt.contains("1–2 предложения"))
        assertTrue(prompt.contains("«Артём:»"))
        assertTrue(prompt.contains("Не меняй пол, имя и роль пользователя"))
        assertFalse(prompt.contains("Сейчас пользователь обращается к гостю"))
    }

    @Test
    fun guestActivatesWhenUserCallsGuestByName() {
        val character = guestCharacter()
        val history = listOf(
            assistantMessage(1, "«Привет!»"),
            userMessage(2, "Тёма, знакомься — это Санька."),
        )
        val prompt = character.systemInstruction(history = history)
        assertTrue(prompt.contains("Сейчас пользователь обращается к гостю Артём"))
        assertTrue(guestAddressed(character, history))
        assertFalse(guestAddressed(character, listOf(userMessage(1, "Как дела?"))))
    }

    @Test
    fun guestNamesMatchRussianCases() {
        val character = guestCharacter()
        assertTrue(guestAddressed(character, listOf(userMessage(1, "Артёму привет"))))
        assertTrue(guestAddressed(character, listOf(userMessage(1, "Поговори с Артёмом"))))
        assertFalse(guestAddressed(character, listOf(userMessage(1, "Какой тёмный вечер"))))
    }

    @Test
    fun noGuestBlockWithoutGuest() {
        val character = Character(
            id = 1,
            name = "Санька",
            slogan = "",
            description = "Описание.",
            greeting = "Привет!",
            avatar = "✨",
            author = "vLife",
            isBuiltin = false,
        )
        val prompt = character.systemInstruction()
        assertFalse(prompt.contains("В сцене есть гость"))
    }

    @Test
    fun guestCommandConnectAndDisconnect() {
        assertEquals(
            GuestCommand.Connect("Артемий"),
            parseGuestCommand("((OOC: подключить гостя Артемий))"),
        )
        assertEquals(
            GuestCommand.Connect("Артемий"),
            parseGuestCommand("((OOC: guest Артемий))"),
        )
        assertEquals(GuestCommand.Disconnect, parseGuestCommand("((OOC: отключить гостя))"))
        assertEquals(GuestCommand.Disconnect, parseGuestCommand("((OOC: guest off))"))
        assertEquals(null, parseGuestCommand("((OOC: make photo))"))
        assertEquals(null, parseGuestCommand("Привет, Артемий!"))
    }

    @Test
    fun guestCommandReplyAsGuestWithAlias() {
        assertEquals(
            GuestCommand.Connect("Артемия", aliases = listOf("Тёма"), replyNow = true),
            parseGuestCommand("((OOC: отвечай за Артемия, он же Тёма ))"),
        )
        assertEquals(
            GuestCommand.Connect("Артемий", aliases = listOf("Тёма"), replyNow = true),
            parseGuestCommand("((OOC: говори за Артемий он же Тёма))"),
        )
        assertEquals(
            GuestCommand.Connect("Артемий", aliases = emptyList(), replyNow = false),
            parseGuestCommand("((OOC: подключить гостя Артемий))"),
        )
    }

    @Test
    fun findGuestCharacterMatchesByNameAndCases() {
        val artemiy = Character(
            id = 2,
            name = "Артемий",
            slogan = "",
            description = "Старший брат Олега.",
            greeting = "",
            avatar = "✨",
            author = "vLife",
            isBuiltin = false,
        )
        val sanka = guestCharacter()
        val all = listOf(sanka, artemiy)
        assertEquals(artemiy.id, findGuestCharacter(all, "Артемий", excludeId = sanka.id)?.id)
        assertEquals(artemiy.id, findGuestCharacter(all, "Артемия", excludeId = sanka.id)?.id)
        assertEquals(null, findGuestCharacter(all, "Санька", excludeId = sanka.id))
    }

    @Test
    fun splitGuestReplyMakesSeparateMessages() {
        val character = guestCharacter()
        val parts = splitGuestReply(
            "«Привет!» — улыбнулся Санька.\nАртём: Здравствуй, Олег.",
            character,
        )
        assertEquals(
            listOf(
                ReplySegment(false, "«Привет!» — улыбнулся Санька."),
                ReplySegment(true, "Артём: Здравствуй, Олег."),
            ),
            parts,
        )
        val onlyGuest = splitGuestReply("Артём: Привет, Олег!", character)
        assertEquals(listOf(ReplySegment(true, "Артём: Привет, Олег!")), onlyGuest)
    }

    @Test
    fun guestPromptUsesGuestCardAndSharedScene() {
        val host = guestCharacter()
        val card = Character(
            id = 2,
            name = "Артём",
            slogan = "Серьёзный и заботливый.",
            description = "Старший брат Олега.",
            greeting = "Привет.",
            avatar = "✨",
            author = "vLife",
            isBuiltin = false,
            postHistory = "Говори отрывисто.",
        )
        val prompt = guestPrompt(card, host, history = listOf(userMessage(1, "Тёма, как дела?")))
        assertTrue(prompt.system.contains("персонаж по имени «Артём»"))
        assertTrue(prompt.system.contains("Старший брат Олега"))
        assertTrue(prompt.system.contains("Серьёзный и заботливый"))
        assertTrue(prompt.system.contains("Твой собеседник: Олег"))
        assertTrue(prompt.system.contains("Сейчас говоришь только ты"))
        assertTrue(prompt.system.contains("Не пиши реплики, мысли и действия за Санька"))
        assertTrue(prompt.system.contains("Говори отрывисто"))
        assertFalse(prompt.system.contains("В сцене есть гость"))
    }

    @Test
    fun guestReplyLosesNamePrefix() {
        assertEquals("Привет, Олег!", cleanGuestReply("Артём: Привет, Олег!", "Артём", listOf("Тёма")))
        assertEquals("Привет!", cleanGuestReply("**Тёма:** Привет!", "Артём", listOf("Тёма")))
        assertEquals("Просто текст", cleanGuestReply("Просто текст", "Артём"))
    }

    @Test
    fun guestPromptKeepsOwnVoiceAndCard() {
        val host = guestCharacter()
        val card = Character(
            id = 2,
            name = "Артемий",
            slogan = "Модельер из Милана, 41 год.",
            description = "Старший брат Саньки. Взрослый, ироничный, с лёгким итальянским акцентом.",
            greeting = "Привет.",
            avatar = "✨",
            author = "vLife",
            isBuiltin = false,
        )
        val prompt = guestPrompt(card, host, history = listOf(userMessage(1, "Артемий, как дела?")))
        assertTrue(prompt.system.contains("Твоя личность, возраст, характер и манера речи берутся только из твоей карточки"))
        assertTrue(prompt.system.contains("не перенимай детский или чужой тон"))
        assertTrue(prompt.system.contains("Ты не Санька"))
        assertTrue(prompt.system.contains("Модельер из Милана, 41 год"))
        assertTrue(prompt.system.contains("Взрослый, ироничный, с лёгким итальянским акцентом"))
    }

    @Test
    fun guestSpeakerNameDetectsGuestAndAlias() {
        val character = guestCharacter()
        assertEquals("Артём", guestSpeakerName(character, "Артём: Привет!"))
        assertEquals("Артём", guestSpeakerName(character, "**Тёма:** Привет!"))
        assertEquals(null, guestSpeakerName(character, "«Привет!» — улыбнулся Санька."))
    }

    @Test
    fun historyForGuestLabelsMainCharacterLines() {
        val character = guestCharacter()
        val history = listOf(
            userMessage(1, "Привет!"),
            assistantMessage(2, "«Привет!» — улыбнулся Санька."),
            assistantMessage(3, "Артём: Здравствуй."),
        )
        val prepared = historyForGuest(history, character)
        assertEquals("Привет!", prepared[0].content)
        assertEquals("Санька: «Привет!» — улыбнулся Санька.", prepared[1].content)
        assertEquals("Артём: Здравствуй.", prepared[2].content)
    }

    @Test
    fun mixedGuestReplyPutsMainCharacterFirst() {
        val character = guestCharacter()
        val parts = splitGuestReply(
            "Артём: Здравствуй, Олег.\nСанька: «Привет!» — улыбнулся Санька.",
            character,
        )
        assertEquals(
            listOf(
                ReplySegment(false, "«Привет!» — улыбнулся Санька."),
                ReplySegment(true, "Артём: Здравствуй, Олег."),
            ),
            parts,
        )
    }

    @Test
    fun guestAliasDiminutiveIsRecognized() {
        val character = guestCharacter()
        assertTrue(guestAddressed(character, listOf(userMessage(1, "Тёмка, ты где?"))))
        assertTrue(guestAddressed(character, listOf(userMessage(1, "да Тёма?"))))
    }

    @Test
    fun guestTurnAnswersOnlyWhenGuestIsAddressed() {
        val character = guestCharacter()
        val toGuest = listOf(userMessage(1, "Артём, как дела?"))
        assertEquals(SceneSpeaker.GUEST, replySpeaker(character, toGuest))
        val promptGuest = character.systemInstruction(history = toGuest)
        assertTrue(promptGuest.contains("Ответь только за гостя"))
        val toMain = listOf(userMessage(1, "Санька, пошли гулять!"))
        assertEquals(SceneSpeaker.MAIN, replySpeaker(character, toMain))
        val promptMain = character.systemInstruction(history = toMain)
        assertTrue(promptMain.contains("Сейчас отвечает Санька"))
        assertFalse(promptMain.contains("Сейчас пользователь обращается к гостю"))
    }

    private fun guestCharacter() = Character(
        id = 1,
        name = "Санька",
        slogan = "",
        description = "Описание.",
        greeting = "Привет!",
        avatar = "✨",
        author = "vLife",
        isBuiltin = false,
        userName = "Олег",
        userPersona = "Олег — мужчина 30+, старший друг Саньки.",
        guestName = "Артём",
        guestAliases = listOf("Тёма"),
        guestDescription = "Старший брат Олега, серьёзный, работает в журнале.",
    )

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
