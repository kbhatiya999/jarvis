package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 22/4.2: a new voice talk is not given the whole chat. */
class ChatContextTest {
    private val min = 60_000L
    private val hour = 3_600_000L

    @Test fun nothingBeforeTheFirstChat() {
        assertEquals("", Chats(FakePlatform()).voiceContext())
    }

    @Test fun aTypedThreadWithinHalfAnHourIsGivenAsItsTail() {
        val p = FakePlatform()
        val chats = Chats(p)
        val a = chats.typedThread()
        chats.add(a, Message.USER, "what is on today"); chats.add(a, Message.JARVIS, "The dentist at 4.")
        chats.add(a, Message.ROUTE, "ran here on Gemini"); chats.add(a, Message.DECISION, "Saved: nothing")
        p.now += 20 * min
        assertEquals("User: what is on today", chats.voiceContext(), "their words only: no captions, decisions or old answers")
    }

    @Test fun theTailIsAtMost3000CharactersFromTheEnd() {
        val p = FakePlatform()
        val chats = Chats(p)
        val a = chats.typedThread()
        repeat(100) { chats.add(a, Message.USER, "line number $it " + "x".repeat(100)) }
        val ctx = chats.voiceContext()
        assertTrue(ctx.length <= Chats.MAX_TAIL, ctx.length.toString())
        assertTrue(ctx.endsWith("line number 99 " + "x".repeat(100)))
        assertFalse("line number 0 " in ctx)
        chats.add(a, Message.USER, "y".repeat(5_000))
        assertEquals(Chats.MAX_TAIL, chats.voiceContext().length, "one huge line is cut to fit")
    }

    @Test fun afterHalfAnHourItIsTheTitlesOfTheLastThreeChatsOfTheDay() {
        val p = FakePlatform()
        val chats = Chats(p)
        for (title in listOf("old chat from yesterday", "plan the week", "call the plumber", "gym at seven", "buy milk")) {
            if (title.startsWith("old")) { val a = chats.typedThread(); chats.add(a, Message.USER, title); p.now += 25 * hour; continue }
            val a = chats.typedThread(); chats.add(a, Message.USER, title); chats.add(a, Message.JARVIS, "secret answer for $title"); p.now += 2 * hour
        }
        val ctx = chats.voiceContext()
        assertEquals("Earlier chats today, titles only:\n- call the plumber\n- gym at seven\n- buy milk", ctx)
        assertFalse("secret answer" in ctx)
    }

    @Test fun titlesAreAtMost600Characters() {
        val p = FakePlatform()
        val chats = Chats(p)
        repeat(3) { val a = chats.typedThread(); chats.add(a, Message.USER, "t$it " + "w".repeat(200)); p.now += 2 * hour }
        assertTrue(chats.voiceContext().length <= Chats.MAX_TITLES)
    }

    @Test fun neverAFriendTheGeminiAppOrActivity() {
        val p = FakePlatform()
        val chats = Chats(p)
        chats.add(chats.contactThread("Priya"), Message.RECEIVED, "From Priya's Jarvis: secret relay")
        chats.add(chats.geminiThread(), Message.RECEIVED, "From the Gemini app: secret report")
        chats.note(Message.DECISION, "secret decision")
        assertEquals("", chats.voiceContext())
        val a = chats.typedThread(); chats.add(a, Message.USER, "hi")
        val ctx = chats.voiceContext()
        assertFalse("secret" in ctx, ctx)
    }

    @Test fun theSystemPromptCarriesItInsteadOfTheWholeChat() {
        val p = FakePlatform()
        val j = Jarvis.fresh(p)
        val old = j.chats.typedThread(); j.chats.add(old, Message.USER, "an old matter about taxes")
        p.now += 3 * hour
        val now = j.chats.typedThread(); j.chats.add(now, Message.USER, "the plumber question"); j.chats.add(now, Message.JARVIS, "Is Friday all right?")
        val prompt = j.systemPrompt()
        assertTrue("User: the plumber question\nJarvis: Is Friday all right?" in prompt)
        assertFalse("taxes" in prompt, "an older thread is not in the prompt in full")
    }
}
