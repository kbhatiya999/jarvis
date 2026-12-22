package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Core language detection, list validation/persistence, and prompt language rules. */
class LanguagesTest {
    @Test fun guessDetectsScriptsAndLatinWords() {
        val cases = listOf(
            "提醒我喝水" to "zh",
            "水を飲むように教えて" to "ja",
            "मुझे याद दिलाओ" to "hi",
            "напомни мне" to "ru",
            "Remind me to drink water" to "en",
            "Recuérdame que beba agua por favor, gracias" to "es",
            "zzz" to "?",
            "123 !!" to "?",
        )
        for ((text, expected) in cases) assertEquals(expected, Language.guess(text), text)
    }

    @Test fun addNormalizeMaxMinOneAndCorruptStoreFallback() {
        val store = MemStore()
        val l = Languages(store)
        assertNull(l.add("mr_in"))
        assertEquals("mr-IN", l.codes.value.last())
        assertNotNull(l.add("Hindi"))
        assertNotNull(l.add("HI-in"))
        assertNull(l.add("cmn-CN"))
        assertNotNull(l.add("ta-IN"), "capped at ${Languages.MAX}")

        l.moveUp("hi-IN")
        assertEquals("hi-IN", l.primary)
        for (c in l.codes.value.toList()) l.remove(c)
        assertEquals(1, l.codes.value.size, "never empty")

        store.set("codes", "not json")
        assertEquals(Languages.DEFAULT, Languages(store).codes.value)
    }

    @Test fun includesGuessAndPromptForbidsOtherLanguages() {
        val l = Languages(MemStore())
        assertTrue(l.includesGuess("hi") && l.includesGuess("en") && l.includesGuess("?"))
        assertFalse(l.includesGuess("zh") || l.includesGuess("es"))
        l.add("cmn-CN")
        assertTrue(l.includesGuess("zh"))

        val rules = Prompts.languageRules(listOf("en-IN", "hi-IN"))
        assertTrue("English (en-IN)" in rules && "Hindi (hi-IN)" in rules && "Never answer in any other language" in rules)
    }
}
